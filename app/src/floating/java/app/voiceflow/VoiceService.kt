package app.voiceflow

import android.accessibilityservice.*
import android.content.*
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.*
import android.view.accessibility.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import kotlin.math.*

class VoiceService : AccessibilityService() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val settings by lazy { Settings(this) }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var mic: ImageButton? = null
    private var generation = 0L
    private var inputGeneration = 0L
    private var editRevision = 0L
    private var original: Target? = null
    private var dragging = false

    private var refreshPending = false
    private val delayedRefresh = Runnable {
        refreshPending = false
        refresh()
    }

    private data class Target(
        val node: AccessibilityNodeInfo?,
        val generation: Long,
        val inputGeneration: Long?,
        val editorPackage: String,
        val fieldId: Int?,
    )

    private data class EditorSnapshot(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val offset: Int,
    )

    override fun onCreateInputMethod(): InputMethod =
        object : InputMethod(this) {
            override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
                // A restart can bind a different document even when package and field ID agree.
                inputGeneration++
                editRevision++
                scheduleRefresh()
            }

            override fun onFinishInput() {
                inputGeneration++
                editRevision++
                scheduleRefresh()
            }

            override fun onUpdateSelection(
                oldSelStart: Int,
                oldSelEnd: Int,
                newSelStart: Int,
                newSelEnd: Int,
                candidatesStart: Int,
                candidatesEnd: Int,
            ) {
                if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) editRevision++
            }
        }

    override fun onServiceConnected() {
        Status.service.value = true
        Status.disable = {
            if (!settings.p.getBoolean("enabled", true)) {
                Session.clear()
                hide()
            } else refresh()
        }
        Status.turnOff = { turnOff() }
        Session.refresh = { refresh() }
        refresh()
    }

    /** Fully disables the service. Hiding the mic is not enough for payment apps. */
    private fun turnOff() {
        handler.removeCallbacks(delayedRefresh)
        refreshPending = false
        Session.clear()
        hide()
        disableSelf()
    }

    private fun scheduleRefresh() {
        if (refreshPending) return
        refreshPending = true
        handler.postDelayed(delayedRefresh, 80L)
    }

    private fun findFocusedEditableInSubtree(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 12) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val found = findFocusedEditableInSubtree(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun resolveEditableNode(candidate: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (candidate == null) return null
        if (candidate.isEditable) return candidate
        return findFocusedEditableInSubtree(candidate)
    }

    private fun findFocusedNode(): AccessibilityNodeInfo? {
        val direct = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (direct != null && direct.packageName?.toString() != packageName) {
            resolveEditableNode(direct)?.let {
                return it
            }
            if (direct.isPassword || isPasswordInputType(direct.inputType)) return direct
        }
        val activeRoot = rootInActiveWindow
        if (activeRoot != null && activeRoot.packageName?.toString() != packageName) {
            val focused = activeRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                resolveEditableNode(focused)?.let {
                    return it
                }
                if (focused.isPassword || isPasswordInputType(focused.inputType)) return focused
            }
            findFocusedEditableInSubtree(activeRoot)?.let {
                return it
            }
        }
        val appWindows =
            windows
                .filter {
                    (it.isFocused || it.isActive) &&
                        it.type == AccessibilityWindowInfo.TYPE_APPLICATION
                }
                .sortedByDescending { (if (it.isFocused) 2 else 0) + (if (it.isActive) 1 else 0) }
        for (w in appWindows) {
            val root = w.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                resolveEditableNode(focused)?.let {
                    return it
                }
                if (focused.isPassword || isPasswordInputType(focused.inputType)) return focused
            }
            findFocusedEditableInSubtree(root)?.let {
                return it
            }
        }
        return direct
    }

    private fun visibleImeBounds(screenBounds: Rect): Rect? {
        val imeWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        for (w in imeWindows) {
            val region = Region()
            w.getRegionInScreen(region)
            if (!region.isEmpty) {
                val rb = region.bounds
                if (
                    rb.width() > 0 &&
                        rb.height() > 0 &&
                        rb.top < screenBounds.bottom &&
                        rb.bottom > screenBounds.top
                ) {
                    return rb
                }
            }
            val bounds = Rect()
            w.getBoundsInScreen(bounds)
            if (
                !bounds.isEmpty &&
                    bounds.top < screenBounds.bottom &&
                    bounds.bottom > screenBounds.top
            ) {
                val root = w.root
                if (root != null && root.isVisibleToUser) {
                    val rootRect = Rect()
                    root.getBoundsInScreen(rootRect)
                    if (
                        !rootRect.isEmpty &&
                            rootRect.height() > 0 &&
                            rootRect.top < screenBounds.bottom &&
                            rootRect.bottom > screenBounds.top
                    ) {
                        return rootRect
                    }
                } else if (
                    root == null &&
                        bounds.top > screenBounds.top &&
                        bounds.height() in 100..(screenBounds.height() * 85 / 100)
                ) {
                    return bounds
                }
            }
        }
        val insets = mic?.rootWindowInsets ?: wm.currentWindowMetrics.windowInsets
        val visibleBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
        if (insets.isVisible(WindowInsets.Type.ime()) && visibleBottom > 0) {
            return Rect(
                screenBounds.left,
                screenBounds.bottom - visibleBottom,
                screenBounds.right,
                screenBounds.bottom,
            )
        }
        return null
    }

    private fun current(): Target? {
        if (getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) return null
        val ime = inputMethod
        val info = ime?.currentInputEditorInfo
        if (
            info != null && (info.packageName == packageName || isPasswordInputType(info.inputType))
        )
            return null

        val connected = info != null && info.inputType != 0 && ime.currentInputConnection != null
        val focused =
            if (connected) findFocus(AccessibilityNodeInfo.FOCUS_INPUT) else findFocusedNode()
        val node =
            focused?.takeIf {
                it.isFocused &&
                    it.isVisibleToUser &&
                    (info == null || it.packageName?.toString() == info.packageName)
            }
        if (node?.let { it.isPassword || isPasswordInputType(it.inputType) } == true) return null
        if (
            focused?.isPassword == true ||
                focused?.let { isPasswordInputType(it.inputType) } == true
        )
            return null

        if (connected && info != null) {
            val editorPackage = info.packageName?.takeIf { it.isNotBlank() } ?: return null
            return Target(node, generation, inputGeneration, editorPackage, info.fieldId)
        }
        val editorPackage = node?.packageName?.toString() ?: return null
        if (editorPackage == packageName || !node.isEditable) return null
        return Target(node, generation, null, editorPackage, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val fromVoiceFlow = event.packageName?.toString() == packageName
        if (
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                !fromVoiceFlow &&
                settings.paymentGuard() &&
                event.packageName?.toString()?.let(settings::isPaymentApp) == true
        ) {
            turnOff()
            Toast.makeText(this, "VoiceFlow is off for this payment app", Toast.LENGTH_SHORT).show()
            return
        }
        if (
            event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED &&
                event.packageName?.toString() == original?.editorPackage &&
                (original?.node == null || event.source == original?.node)
        )
            editRevision++
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED ->
                if (!fromVoiceFlow) {
                    if (event.source != original?.node) generation++
                    refresh()
                    scheduleRefresh()
                }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                refresh()
                scheduleRefresh()
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> if (!fromVoiceFlow) scheduleRefresh()
        }
    }

    private fun hide() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { hide() }
            return
        }
        dragging = false
        mic?.let { runCatching { wm.removeView(it) } }
        mic = null
    }

    private fun editorText(node: AccessibilityNodeInfo): String =
        if (node.isShowingHintText) "" else node.text?.toString().orEmpty()

    private fun sameEditor(now: Target?, target: Target): Boolean {
        if (now == null || now.editorPackage != target.editorPackage) return false
        if (target.inputGeneration != null) {
            return now.inputGeneration == target.inputGeneration &&
                now.fieldId == target.fieldId &&
                (target.node == null || now.node == null || target.node == now.node)
        }
        return now.generation == target.generation && now.node == target.node
    }

    private fun surroundingSnapshot(): EditorSnapshot? {
        val text = inputMethod?.currentInputConnection?.getSurroundingText(64, 64, 0) ?: return null
        return EditorSnapshot(
            text.text.toString(),
            text.selectionStart,
            text.selectionEnd,
            text.offset,
        )
    }

    private fun nodeSnapshot(
        node: AccessibilityNodeInfo?,
        allowEmptyCursor: Boolean,
    ): EditorSnapshot? {
        node ?: return null
        val text = editorText(node)
        val start =
            if (allowEmptyCursor && text.isEmpty() && node.textSelectionStart < 0) 0
            else node.textSelectionStart
        val end =
            if (allowEmptyCursor && text.isEmpty() && node.textSelectionEnd < 0) 0
            else node.textSelectionEnd
        if (start !in 0..text.length || end !in start..text.length) return null
        return EditorSnapshot(text, start, end, 0)
    }

    private fun startInline(target: Target) {
        val usesInputConnection = target.inputGeneration != null
        val originalSurrounding = if (usesInputConnection) surroundingSnapshot() else null
        val originalNode =
            if (originalSurrounding == null) nodeSnapshot(target.node, true) else null
        val initialRevision = editRevision
        if (!usesInputConnection && originalNode == null) {
            Toast.makeText(this, "Put the cursor in the text field first", Toast.LENGTH_SHORT)
                .show()
            return
        }

        fun applyTranscript(words: String): Boolean {
            if (words.isBlank()) return false
            val now = current()
            if (
                !sameEditor(now, target) ||
                    editRevision != initialRevision ||
                    visibleImeBounds(wm.currentWindowMetrics.bounds) == null
            )
                return false

            if (originalSurrounding != null && surroundingSnapshot() != originalSurrounding)
                return false
            if (originalNode != null && nodeSnapshot(now?.node, true) != originalNode) return false

            if (usesInputConnection) {
                val connection = inputMethod?.currentInputConnection ?: return false
                val snapshot = originalSurrounding ?: originalNode
                val insertion =
                    snapshot?.let {
                        dictationInsertion(it.text, it.selectionStart, it.selectionEnd, words)
                    } ?: words
                // commitText has no success result. Never issue a second insertion after
                // committing.
                connection.commitText(insertion, 1, null)
                return true
            }

            val node = now?.node ?: return false
            val snapshot = originalNode ?: return false
            val (updated, cursor) =
                dictationReplacement(
                    snapshot.text,
                    snapshot.selectionStart,
                    snapshot.selectionEnd,
                    words,
                )
            val args =
                Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        updated,
                    )
                }
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
            val selection =
                Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
                }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
            return true
        }

        Session.start(this, target = ::applyTranscript)
        if (Session.active && Session.inline) original = target
    }

    private fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { refresh() }
            return
        }
        if (!Session.active) original = null
        if ((Session.active && !Session.inline) || !settings.p.getBoolean("enabled", true)) {
            hide()
            return
        }
        val metrics = wm.currentWindowMetrics
        val screenBounds = metrics.bounds
        val imeBounds = visibleImeBounds(screenBounds)
        val target = current()
        val previous = original
        if (
            Session.inline &&
                previous != null &&
                (imeBounds == null || !sameEditor(target, previous))
        ) {
            original = null
            generation++
            Session.stopInline()
            hide()
            return
        }
        if (imeBounds == null || target == null) {
            hide()
            return
        }
        if (dragging && mic != null) return
        val statusBarTop =
            metrics.windowInsets
                .getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                )
                .top
        val density = resources.displayMetrics.density
        val size = (settings.p.getInt("size", 56) * density).toInt()
        val minTop = statusBarTop + (8 * density).toInt()
        val (posX, posY) =
            computeOverlayPosition(
                screenWidth = screenBounds.width(),
                screenHeight = screenBounds.height(),
                minTop = minTop,
                imeTop = imeBounds.top,
                size = size,
                xRatio = settings.p.getFloat("x", 0.92f),
                yRatio = settings.p.getFloat("y", 1f),
            )
        val maxX = (screenBounds.width() - size).coerceAtLeast(0)
        val effectiveImeTop =
            if (imeBounds.top > minTop + size + 16 && imeBounds.top <= screenBounds.height())
                imeBounds.top
            else (screenBounds.height() * 0.58f).toInt().coerceAtLeast(minTop + size + 16)
        val maxY = (effectiveImeTop - size - 16).coerceAtLeast(minTop)
        val lp =
            WindowManager.LayoutParams(
                    size,
                    size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    x = posX
                    y = posY
                }
        val button =
            mic
                ?: ImageButton(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setImageResource(R.drawable.mic)
                    setBackgroundColor(Color.TRANSPARENT)
                    setPadding(0, 0, 0, 0)
                    contentDescription = "Dictate with VoiceFlow"
                    setOnClickListener {
                        if (settings.p.getBoolean("haptic", true))
                            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        if (Session.active) {
                            Session.stopInline()
                        } else {
                            current()?.let(::startInline)
                        }
                    }
                }
        button.apply {
            when {
                Session.inline && Session.recording -> {
                    setImageResource(R.drawable.mic_listening)
                    contentDescription = "Listening. Tap to stop VoiceFlow"
                    alpha = 1f
                }
                Session.inline && Session.active -> {
                    setImageResource(R.drawable.mic)
                    contentDescription = "Finishing dictation"
                    alpha = 0.55f
                }
                else -> {
                    setImageResource(R.drawable.mic)
                    contentDescription = "Dictate with VoiceFlow"
                    alpha = 1f
                }
            }
        }
        var dx = 0f
        var dy = 0f
        var moved = false
        button.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX - lp.x
                    dy = e.rawY - lp.y
                    moved = false
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - dx - lp.x) > 12 || abs(e.rawY - dy - lp.y) > 12) {
                        moved = true
                        dragging = true
                    }
                    if (moved) {
                        lp.x = (e.rawX - dx).toInt().coerceIn(0, maxX)
                        lp.y = (e.rawY - dy).toInt().coerceIn(minTop, maxY)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    if (!moved && e.action == MotionEvent.ACTION_UP) v.performClick()
                    else if (moved)
                        settings.p
                            .edit()
                            .putFloat("x", lp.x / maxX.coerceAtLeast(1).toFloat())
                            .putFloat(
                                "y",
                                ((lp.y - minTop) / (maxY - minTop).coerceAtLeast(1).toFloat())
                                    .coerceIn(0f, 1f),
                            )
                            .apply()
                }
            }
            true
        }
        runCatching {
                if (mic == null) {
                    wm.addView(button, lp)
                    mic = button
                } else wm.updateViewLayout(button, lp)
            }
            .onFailure { Log.w("VoiceService", "Failed to show floating mic overlay", it) }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(delayedRefresh)
        refreshPending = false
        Session.clear()
        hide()
    }

    override fun onDestroy() {
        handler.removeCallbacks(delayedRefresh)
        Status.service.value = false
        Status.disable = null
        Status.turnOff = null
        Session.refresh = null
        onInterrupt()
        super.onDestroy()
    }
}
