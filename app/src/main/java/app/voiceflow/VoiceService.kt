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
import android.widget.*
import kotlin.math.*

class VoiceService : AccessibilityService() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val settings by lazy { Settings(this) }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var mic: ImageButton? = null
    private var generation = 0L
    private var original: AccessibilityNodeInfo? = null
    private var dragging = false

    private val delayedRefresh = Runnable { refresh() }

    private data class Target(
        val node: AccessibilityNodeInfo,
        val epoch: Long,
        val pos: Int,
        val editor: String,
    )

    override fun onServiceConnected() {
        Status.service.value = true
        Status.disable = {
            if (!settings.p.getBoolean("enabled", true)) {
                Session.clear()
                hide()
            } else refresh()
        }
        Session.refresh = { refresh() }
        refresh()
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(delayedRefresh)
        handler.postDelayed(delayedRefresh, 180L)
        handler.postDelayed(delayedRefresh, 450L)
    }

    private fun findFocusedEditableInSubtree(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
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
            resolveEditableNode(direct)?.let { return it }
            if (direct.isPassword || isPasswordInputType(direct.inputType)) return direct
        }
        val activeRoot = rootInActiveWindow
        if (activeRoot != null && activeRoot.packageName?.toString() != packageName) {
            val focused = activeRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                resolveEditableNode(focused)?.let { return it }
                if (focused.isPassword || isPasswordInputType(focused.inputType)) return focused
            }
            findFocusedEditableInSubtree(activeRoot)?.let { return it }
        }
        val appWindows =
            windows
                .filter {
                    it.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                        it.type == AccessibilityWindowInfo.TYPE_SYSTEM
                }
                .sortedByDescending { (if (it.isFocused) 2 else 0) + (if (it.isActive) 1 else 0) }
        for (w in appWindows) {
            val root = w.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null) {
                resolveEditableNode(focused)?.let { return it }
                if (focused.isPassword || isPasswordInputType(focused.inputType)) return focused
            }
            findFocusedEditableInSubtree(root)?.let { return it }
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
                if (rb.width() > 0 && rb.height() > 0 && rb.top < screenBounds.bottom && rb.bottom > screenBounds.top) {
                    return rb
                }
            }
            val bounds = Rect()
            w.getBoundsInScreen(bounds)
            if (!bounds.isEmpty && bounds.top < screenBounds.bottom && bounds.bottom > screenBounds.top) {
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
        return null
    }

    private fun current(): Target? {
        if (getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) return null
        val n = findFocusedNode() ?: return null
        val supported =
            isSupportedEditor(
                appPackage = packageName,
                nodePackage = n.packageName?.toString(),
                hasNode = true,
                nodeEditable = n.isEditable,
                nodePassword = n.isPassword,
                nodeInputType = n.inputType,
                editorPackage = null,
                editorInputType = null,
            )
        if (!supported) return null
        val editorId =
            n.packageName?.toString().orEmpty() + "#" + (n.viewIdResourceName ?: n.hashCode())
        return Target(n, generation, n.textSelectionStart, editorId)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != packageName) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> generation++
                AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                    // Closing our non-focusable recorder may re-announce the same editor.
                    if (original == null || event.source != original) generation++
                    scheduleRefresh()
                }
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> scheduleRefresh()
            }
        }
        refresh()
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

    private fun insertText(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null || !node.isEditable || node.isPassword || isPasswordInputType(node.inputType)) {
            return false
        }
        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val hasSelection = node.textSelectionStart >= 0 && node.textSelectionEnd >= node.textSelectionStart
        val start = node.textSelectionStart.coerceIn(0, existing.length)
        val end = node.textSelectionEnd.coerceIn(start, existing.length)
        val (updated, cursor) =
            if (hasSelection) {
                (existing.substring(0, start) + text + existing.substring(end)) to (start + text.length)
            } else if (existing.isEmpty()) {
                text to text.length
            } else {
                "$existing $text" to (existing.length + 1 + text.length)
            }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
        return true
    }

    private fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { refresh() }
            return
        }
        if (!Session.active) original = null
        if (Session.active || !settings.p.getBoolean("enabled", true)) {
            hide()
            return
        }
        val metrics = wm.currentWindowMetrics
        val screenBounds = metrics.bounds
        val imeBounds = visibleImeBounds(screenBounds)
        if (imeBounds == null || current() == null) {
            hide()
            return
        }
        if (dragging && mic != null) return
        val statusBarTop =
            metrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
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
            if (imeBounds.top > minTop + size + 16 && imeBounds.top <= screenBounds.height()) imeBounds.top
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
                        val t = current() ?: return@setOnClickListener
                        val gate = Gate()
                        Session.start(this@VoiceService) { result ->
                            val now = current()
                            val imeVisible = visibleImeBounds(wm.currentWindowMetrics.bounds) != null
                            val sameSelection =
                                now != null &&
                                    (now.pos < 0 || now.node.textSelectionEnd == now.pos)
                            val ok =
                                now != null &&
                                    now.editor == t.editor &&
                                    now.epoch == t.epoch &&
                                    sameSelection &&
                                    imeVisible &&
                                    settings.p.getBoolean("enabled", true)
                            if (gate.take(ok)) {
                                insertText(now?.node, result)
                            } else false
                        }
                        if (Session.active) original = t.node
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
                            .putFloat("y", ((lp.y - minTop) / (maxY - minTop).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f))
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
        }.onFailure { Log.w("VoiceService", "Failed to show floating mic overlay", it) }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(delayedRefresh)
        Session.clear()
        hide()
    }

    override fun onDestroy() {
        handler.removeCallbacks(delayedRefresh)
        Status.service.value = false
        Status.disable = null
        Session.refresh = null
        onInterrupt()
        super.onDestroy()
    }
}
