package app.voiceflow

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.*
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Voice-only keyboard. It types through the normal keyboard connection, without Accessibility. */
class VoiceKeyboard : InputMethodService() {
    private val settings by lazy { Settings(this) }
    private val handler = Handler(Looper.getMainLooper())
    private var mic: ImageButton? = null
    private var status: TextView? = null
    private var wave: WaveView? = null
    private var languages = emptyMap<DictationLanguage, TextView>()
    /** Changes whenever Android binds another field, so text never lands in the wrong one. */
    private var field = 0L
    /** Set when the keyboard is closed while a transcript is still being written. */
    private var returnWhenDone = false
    /** Delayed because Android briefly hides and shows the keyboard when windows change. */
    private val closed = Runnable { returnIfIdle() }

    override fun onCreate() {
        super.onCreate()
        Session.refresh = ::render
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (Session.inline) Session.clear()
        Session.refresh = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        field++
    }

    override fun onFinishInput() {
        field++
        super.onFinishInput()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        render()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        handler.removeCallbacks(closed)
        returnWhenDone = false
        render()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        // Never keep listening while the keyboard is out of sight.
        Session.stopInline()
        returnWhenDone = Session.inline
        handler.postDelayed(closed, 400)
    }

    /** Payment apps can look at the selected keyboard, so VoiceFlow is selected only while in use. */
    private fun returnIfIdle() {
        if (settings.autoReturn && !Session.active) switchToPreviousInputMethod()
    }

    private fun switchKeyboard() {
        if (!switchToPreviousInputMethod())
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    private fun blocked(): String? =
        when {
            getSystemService(KeyguardManager::class.java).isDeviceLocked -> "Unlock your phone first"
            isPasswordInputType(currentInputEditorInfo?.inputType ?: 0) ->
                "Password field. Use your usual keyboard."
            Session.active && !Session.inline -> "VoiceFlow is already recording"
            else -> null
        }

    private fun tapMic() {
        when {
            blocked() != null -> render()
            Session.active -> Session.stopInline()
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED -> openApp()
            else -> {
                val target = field
                Session.start(this) { insert(it, target) }
            }
        }
    }

    private fun insert(words: String, target: Long): Boolean {
        val connection = currentInputConnection ?: return false
        if (words.isBlank() || field != target || blocked() != null) return false
        val around = connection.getSurroundingText(64, 64, 0)
        val insertion =
            around?.let {
                dictationInsertion(it.text.toString(), it.selectionStart, it.selectionEnd, words)
            } ?: words
        if (!connection.commitText(insertion, 1)) return false
        // Wait until the app has handled the text. Switching earlier would drop it.
        connection.getTextBeforeCursor(1, 0)
        handler.post(::returnIfIdle)
        return true
    }

    private fun openApp() {
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun render() {
        val mic = mic ?: return
        val recording = Session.inline && Session.recording
        val working = Session.inline && Session.active && !recording
        val blocked = blocked()
        mic.setImageResource(if (recording) R.drawable.stop_mark else R.drawable.record_mark)
        wave?.mode =
            when {
                recording -> WaveView.Mode.LISTENING
                working -> WaveView.Mode.WRITING
                else -> WaveView.Mode.IDLE
            }
        mic.contentDescription = if (recording) "Stop and insert" else "Dictate with VoiceFlow"
        mic.isEnabled = !working && blocked == null
        mic.alpha = if (mic.isEnabled) 1f else 0.4f
        val message = Status.message.value
        status?.text =
            when {
                blocked != null -> blocked
                recording -> "Listening. Tap to insert."
                working -> "Writing…"
                message in setOf("Ready", "Insertion requested") -> "Tap and speak"
                else -> message
            }
        val selected = settings.get().language
        for ((language, chip) in languages) {
            chip.isSelected = language == selected
            chip.isEnabled = !Session.active
            chip.setTextColor(
                getColor(if (chip.isSelected) R.color.key_on_accent else R.color.key_muted)
            )
            chip.background =
                if (chip.isSelected) InsetDrawable(shape(R.color.key_accent, 20), 0, dp(4), 0, dp(4))
                else null
        }
        if (returnWhenDone && !Session.active) {
            returnWhenDone = false
            returnIfIdle()
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, radius: Int) =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(getColor(color))
        }

    private fun pressable(color: Int, radius: Int) =
        RippleDrawable(
            ColorStateList.valueOf(getColor(R.color.key_press)),
            shape(color, radius),
            null,
        )

    /** Gives a view the look, feedback and screen reader role of a key. */
    private fun <T : View> T.asKey(description: String, click: () -> Unit): T = apply {
        contentDescription = description
        minimumHeight = dp(48)
        background = pressable(R.color.key_surface, 14)
        accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
        setOnClickListener {
            feedback(it)
            click()
        }
    }

    private fun button(label: String, description: String, click: () -> Unit) =
        TextView(this)
            .apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                maxLines = 1
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(getColor(R.color.key_text))
            }
            .asKey(description, click)

    private fun iconButton(icon: Int, description: String, click: () -> Unit) =
        ImageView(this)
            .apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(getColor(R.color.key_text))
                scaleType = ImageView.ScaleType.CENTER
            }
            .asKey(description, click)

    private fun feedback(view: View) {
        if (settings.p.getBoolean("haptic", true))
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Deletes once per tap and keeps deleting while held. */
    @SuppressLint("ClickableViewAccessibility")
    private fun deleteKey(): View {
        val delete = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
        val view = iconButton(R.drawable.key_delete, "Delete", delete)
        val repeat =
            object : Runnable {
                override fun run() {
                    delete()
                    handler.postDelayed(this, 60)
                }
            }
        view.setOnLongClickListener {
            repeat.run()
            true
        }
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL)
                handler.removeCallbacks(repeat)
            false
        }
        return view
    }

    /** Keys side by side. A key without a weight is 56dp wide. */
    private fun row(vararg children: Pair<View, Float>) =
        LinearLayout(this).apply {
            children.forEachIndexed { index, (view, weight) ->
                addView(
                    view,
                    LinearLayout.LayoutParams(if (weight > 0) 0 else dp(56), dp(48), weight).apply {
                        if (index > 0) marginStart = dp(6)
                    },
                )
            }
        }

    override fun onCreateInputView(): View {
        languages =
            DictationLanguage.entries.associateWith { language ->
                button(language.label, language.label) {
                    settings.selectLanguage(language)
                    render()
                }
            }
        val picker =
            LinearLayout(this).apply {
                background = shape(R.color.key_surface, 24)
                setPadding(dp(4), 0, dp(4), 0)
                languages.values.forEach { addView(it, LinearLayout.LayoutParams(0, dp(48), 1f)) }
            }
        status =
            TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 14f
                setTextColor(getColor(R.color.key_muted))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        mic =
            ImageButton(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = pressable(R.color.key_accent, 36)
                imageTintList = ColorStateList.valueOf(getColor(R.color.key_on_accent))
                setPadding(dp(20), dp(20), dp(20), dp(20))
                setOnClickListener {
                    feedback(it)
                    tapMic()
                }
            }
        val wide = ViewGroup.LayoutParams.MATCH_PARENT
        wave = WaveView(this, getColor(R.color.key_text), gap = dp(48).toFloat())
        val stage =
            FrameLayout(this).apply {
                addView(wave, FrameLayout.LayoutParams(wide, dp(56), Gravity.CENTER))
                addView(mic, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))
            }
        val settingsKey = iconButton(R.drawable.key_settings, "VoiceFlow settings", ::openApp)
        settingsKey.background = pressable(R.color.key_surface, 24)
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(getColor(R.color.key_background))
                addView(
                    LinearLayout(context).apply {
                        addView(picker, LinearLayout.LayoutParams(0, dp(48), 1f))
                        addView(
                            settingsKey,
                            LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) },
                        )
                    },
                    LinearLayout.LayoutParams(wide, dp(48)),
                )
                addView(stage, LinearLayout.LayoutParams(wide, dp(72)).apply { topMargin = dp(18) })
                addView(status, LinearLayout.LayoutParams(wide, dp(40)))
                addView(
                    row(
                        button("ABC", "Switch to my usual keyboard", ::switchKeyboard) to 0f,
                        button("Space", "Space") { currentInputConnection?.commitText(" ", 1) } to 1f,
                        deleteKey() to 0f,
                        iconButton(R.drawable.key_enter, "Enter") { sendKeyChar('\n') } to 0f,
                    ),
                    LinearLayout.LayoutParams(wide, dp(48)).apply { topMargin = dp(8) },
                )
            }
        root.setPadding(dp(10), dp(10), dp(10), dp(10))
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(dp(10) + bars.left, dp(10), dp(10) + bars.right, dp(10) + bars.bottom)
            insets
        }
        render()
        return root
    }
}
