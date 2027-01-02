package app.voiceflow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Loudness of 16-bit little-endian audio, from 0 (quiet room) to 1 (loud speech). */
internal fun loudness(audio: ByteArray, size: Int): Float {
    val samples = size / 2
    if (samples == 0) return 0f
    var sum = 0.0
    for (i in 0 until samples) {
        val sample = (audio[2 * i].toInt() and 0xFF) or (audio[2 * i + 1].toInt() shl 8)
        sum += sample.toDouble() * sample
    }
    val decibels = 20 * log10(sqrt(sum / samples).coerceAtLeast(1.0) / 32768)
    return ((decibels + 55) / 40).toFloat().coerceIn(0f, 1f)
}

/** Sound bars that start in the middle and travel outwards. A row of dots while idle. */
class WaveView(context: Context, color: Int, private val gap: Float = 0f) : View(context) {
    enum class Mode {
        IDLE,
        LISTENING,
        WRITING,
    }

    var mode = Mode.IDLE
        set(value) {
            if (field == value) return
            field = value
            levels.fill(0f)
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val bar = 3 * density
    private val step = 7 * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val levels = FloatArray(64)
    private var shifted = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (now - shifted >= SHIFT_MS) {
            levels.copyInto(levels, 1, 0, levels.size - 1)
            levels[0] = if (mode == Mode.LISTENING) Session.level else 0f
            shifted = now
        }
        val moved = (now - shifted) / SHIFT_MS.toFloat()
        val reach = width / 2f - gap
        val count = (reach / step).toInt().coerceAtMost(levels.size - 1)
        for (i in 0 until count) {
            val level =
                when (mode) {
                    Mode.IDLE -> 0f
                    Mode.LISTENING -> levels[i + 1] + (levels[i] - levels[i + 1]) * moved
                    Mode.WRITING -> 0.12f + 0.12f * sin(now / 160f - i * 0.7f)
                }
            val half = (bar + (height - bar) * level) / 2
            // Fade towards the edges.
            paint.alpha = (255 * (1 - 0.85f * i / count)).toInt()
            val x = gap + step * (i + 0.5f)
            for (center in floatArrayOf(width / 2f - x, width / 2f + x))
                canvas.drawRoundRect(
                    center - bar / 2,
                    height / 2f - half,
                    center + bar / 2,
                    height / 2f + half,
                    bar / 2,
                    bar / 2,
                    paint,
                )
        }
        if (mode != Mode.IDLE) postInvalidateOnAnimation()
    }

    private companion object {
        const val SHIFT_MS = 80L
    }
}
