package app.voiceflow

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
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
        mic.setImageResource(if (recording) R.drawable.mic_listening else R.drawable.mic)
        mic.contentDescription = if (recording) "Stop and insert" else "Dictate with VoiceFlow"
        mic.isEnabled = !working && blocked == null
        mic.alpha = if (mic.isEnabled) 1f else 0.5f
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
            chip.background = key(if (chip.isSelected) R.color.key_selected else R.color.key_surface)
        }
        if (returnWhenDone && !Session.active) {
            returnWhenDone = false
            returnIfIdle()
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun key(color: Int) =
        GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(getColor(color))
        }

    private fun button(label: String, description: String, click: () -> Unit) =
        TextView(this).apply {
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            textSize = 16f
            minHeight = dp(48)
            minWidth = dp(56)
            setPadding(dp(14), 0, dp(14), 0)
            setTextColor(getColor(R.color.key_text))
            background = key(R.color.key_surface)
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

    private fun feedback(view: View) {
        if (settings.p.getBoolean("haptic", true))
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** Deletes once per tap and keeps deleting while held. */
    @SuppressLint("ClickableViewAccessibility")
    private fun deleteKey(): View {
        val delete = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
        val view = button("⌫", "Delete", delete)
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

    private fun row(vararg children: Pair<View, Float>) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            children.forEachIndexed { index, (view, weight) ->
                val width = if (weight > 0) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
                addView(
                    view,
                    LinearLayout.LayoutParams(width, dp(48), weight).apply {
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
        val chips = languages.values.map { it to 0f }.toTypedArray()
        status =
            TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(getColor(R.color.key_muted))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
        mic =
            ImageButton(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = null
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    feedback(it)
                    tapMic()
                }
            }
        val wide = ViewGroup.LayoutParams.MATCH_PARENT
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(getColor(R.color.key_background))
                addView(
                    row(*chips, Space(context) to 1f, button("⚙", "VoiceFlow settings", ::openApp) to 0f),
                    LinearLayout.LayoutParams(wide, dp(48)),
                )
                addView(status, LinearLayout.LayoutParams(wide, dp(36)))
                addView(mic, LinearLayout.LayoutParams(dp(84), dp(84)))
                addView(
                    row(
                        button("ABC", "Switch to my usual keyboard", ::switchKeyboard) to 0f,
                        button("Space", "Space") { currentInputConnection?.commitText(" ", 1) } to 1f,
                        deleteKey() to 0f,
                        button("⏎", "Enter") { sendKeyChar('\n') } to 0f,
                    ),
                    LinearLayout.LayoutParams(wide, dp(48)).apply { topMargin = dp(12) },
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
