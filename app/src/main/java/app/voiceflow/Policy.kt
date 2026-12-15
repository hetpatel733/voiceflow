package app.voiceflow

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class Fault {
    MICROPHONE,
    AUTH,
    LIMIT,
    MODEL,
    INVALID,
    TEMPORARY,
    OFFLINE,
    EMPTY,
    BUDGET,
    COOLDOWN,
}

fun classify(code: Int) =
    when (code) {
        401,
        403 -> Fault.AUTH
        429 -> Fault.LIMIT
        404 -> Fault.MODEL
        408,
        409,
        499,
        in 500..599 -> Fault.TEMPORARY
        else -> Fault.INVALID
    }

fun eligible(f: Fault) = f in listOf(Fault.AUTH, Fault.LIMIT, Fault.MODEL, Fault.TEMPORARY)

fun permits(spent: Int, price: Int, cap: Int) =
    price > 0 && spent >= 0 && spent.toLong() + price <= cap

fun voiced(data: ByteArray): Boolean {
    val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    var count = 0
    while (b.remaining() >= 2) if (kotlin.math.abs(b.short.toInt()) > 96 && ++count >= 160)
        return true
    return false
}

fun wav(data: ByteArray): ByteArray =
    ByteBuffer.allocate(44 + data.size)
        .order(ByteOrder.LITTLE_ENDIAN)
        .apply {
            put("RIFF".toByteArray())
            putInt(36 + data.size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(16000)
            putInt(32000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(data.size)
            put(data)
        }
        .array()

class Gate {
    private var open = true

    @Synchronized
    fun take(same: Boolean): Boolean {
        val ok = open && same
        open = false
        return ok
    }
}

fun isPasswordInputType(inputType: Int): Boolean {
    val typeClass = inputType and 0x0000000F
    val variation = inputType and 0x00000FF0
    return (typeClass == 0x00000001 &&
        (variation == 0x00000080 || variation == 0x00000090 || variation == 0x000000E0)) ||
        (typeClass == 0x00000002 && variation == 0x00000010)
}

fun isSupportedEditor(
    appPackage: String,
    nodePackage: String?,
    hasNode: Boolean,
    nodeEditable: Boolean,
    nodePassword: Boolean,
    nodeInputType: Int,
    editorPackage: String?,
    editorInputType: Int?,
): Boolean {
    if (nodePackage == appPackage) return false
    if (!hasNode && editorPackage == appPackage) return false
    if (hasNode && (nodePassword || isPasswordInputType(nodeInputType))) return false
    if (editorInputType != null && isPasswordInputType(editorInputType)) return false
    val editorActive = editorInputType != null && editorInputType != 0
    if (hasNode) return nodeEditable || editorActive
    return editorActive
}

fun computeOverlayPosition(
    screenWidth: Int,
    screenHeight: Int,
    minTop: Int,
    imeTop: Int,
    size: Int,
    xRatio: Float,
    yRatio: Float,
): Pair<Int, Int> {
    val safeMinTop = minTop.coerceAtLeast(0)
    val effectiveImeTop =
        if (imeTop > safeMinTop + size + 16 && imeTop <= screenHeight) imeTop
        else (screenHeight * 0.58f).toInt().coerceAtLeast(safeMinTop + size + 16)
    val maxX = (screenWidth - size).coerceAtLeast(0)
    val maxY = (effectiveImeTop - size - 16).coerceAtLeast(safeMinTop)
    val x = (xRatio.coerceIn(0f, 1f) * maxX).toInt().coerceIn(0, maxX)
    val y =
        (safeMinTop + yRatio.coerceIn(0f, 1f) * (maxY - safeMinTop))
            .toInt()
            .coerceIn(safeMinTop, maxY)
    return x to y
}

fun shouldShowFirstLaunchSetup(
    dismissed: Boolean,
    micAllowed: Boolean,
    accessibilityEnabled: Boolean,
): Boolean = !dismissed && (!micAllowed || !accessibilityEnabled)

private fun spacedDictation(
    original: String,
    start: Int,
    end: Int,
    words: String,
): Pair<String, Int> {
    val leading =
        if (
            original.getOrNull(start - 1)?.isLetterOrDigit() == true &&
                words.firstOrNull()?.isLetterOrDigit() == true
        )
            " "
        else ""
    val trailing =
        if (
            words.lastOrNull()?.isWhitespace() == false &&
                original.getOrNull(end)?.isLetterOrDigit() == true
        )
            " "
        else ""
    return (leading + words + trailing) to (leading.length + words.length)
}

fun dictationInsertion(original: String, start: Int, end: Int, words: String): String =
    if (start !in 0..original.length || end !in start..original.length) words
    else spacedDictation(original, start, end, words).first

fun dictationReplacement(original: String, start: Int, end: Int, words: String): Pair<String, Int> {
    val (insertion, cursorOffset) = spacedDictation(original, start, end, words)
    return (original.substring(0, start) + insertion + original.substring(end)) to
        (start + cursorOffset)
}
