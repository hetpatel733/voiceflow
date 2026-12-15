package app.voiceflow

import java.text.Normalizer

private val indicWord = Regex("[\\u0900-\\u097F]+|[\\u0A80-\\u0AFF]+")
private val filler = Regex("(?i)\\b(?:um+|uh+)\\b(?:,? +|$)")
private val commonGujarati =
    mapOf(
        "\u0a95\u0ac7\u0aae" to "kem",
        "\u0a9b\u0acb" to "cho",
        "\u0a9b\u0ac7" to "chhe",
        "\u0a9b\u0ac1\u0a82" to "chhu",
        "\u0ab9\u0ac1\u0a82" to "hu",
        "\u0a86\u0a9c\u0ac7" to "aaje",
        "\u0aae\u0a9c\u0abe\u0aae\u0abe\u0a82" to "majama",
        "\u0aa4\u0aae\u0ac7" to "tame",
        "\u0aae\u0abe\u0ab0\u0ac7" to "mare",
        "\u0aa8\u0aa5\u0ac0" to "nathi",
    )

private val commonHindi = mapOf(
    "\u0922\u0940\u0915" to "theek",
    "\u0939\u0948" to "hai",
    "\u0939\u0948\u0902" to "hain",
    "\u092e\u0948\u0902" to "main",
    "\u0915\u094d\u092f\u093e" to "kya",
    "\u0915\u0948\u0938\u0947" to "kaise",
    "\u092e\u0941\u091d\u0947" to "mujhe",
    "\u0928\u0939\u0940\u0902" to "nahi",
)

private val consonants =
    listOf(
        "k",
        "kh",
        "g",
        "gh",
        "ng",
        "ch",
        "chh",
        "j",
        "jh",
        "ny",
        "t",
        "th",
        "d",
        "dh",
        "n",
        "t",
        "th",
        "d",
        "dh",
        "n",
        "n",
        "p",
        "ph",
        "b",
        "bh",
        "m",
        "y",
        "r",
        "r",
        "l",
        "l",
        "l",
        "v",
        "sh",
        "sh",
        "s",
        "h",
    )
private val vowels =
    mapOf(
        5 to "a",
        6 to "aa",
        7 to "i",
        8 to "ee",
        9 to "u",
        10 to "oo",
        11 to "ru",
        13 to "e",
        14 to "e",
        15 to "e",
        16 to "ai",
        17 to "o",
        18 to "o",
        19 to "o",
        20 to "au",
    )
private val vowelMarks =
    mapOf(
        0x3e to "a",
        0x3f to "i",
        0x40 to "i",
        0x41 to "u",
        0x42 to "u",
        0x43 to "ru",
        0x45 to "e",
        0x46 to "e",
        0x47 to "e",
        0x48 to "ai",
        0x49 to "o",
        0x4a to "o",
        0x4b to "o",
        0x4c to "au",
    )

private fun romanizeWord(word: String, language: DictationLanguage): String {
    val commonWords = if (language == DictationLanguage.GUJARATI) commonGujarati else commonHindi
    commonWords[word]?.let {
        return it
    }
    val base = if (word.first().code >= 0x0a80) 0x0a80 else 0x0900
    val offsets = Normalizer.normalize(word, Normalizer.Form.NFD).map { it.code - base }
    return buildString {
        offsets.forEachIndexed { index, offset ->
            val next = offsets.getOrNull(index + 1)
            when {
                offset in 0x15..0x39 -> {
                    val sound =
                        if (next == 0x3c)
                            when (offset) {
                                0x2b -> "f"
                                0x1c -> "z"
                                0x21 -> "r"
                                0x22 -> "rh"
                                else -> consonants[offset - 0x15]
                            }
                        else consonants[offset - 0x15]
                    append(sound)
                    val vowel = offsets.getOrNull(index + if (next == 0x3c) 2 else 1)
                    if (
                        vowel != null &&
                            vowel != 0x4d &&
                            vowel !in vowelMarks &&
                            vowel != 0x64 &&
                            vowel != 0x65
                    )
                        append('a')
                }
                offset in vowels -> append(vowels.getValue(offset))
                offset in vowelMarks -> append(vowelMarks.getValue(offset))
                offset in 0x66..0x6f -> append(offset - 0x66)
                offset == 1 || offset == 2 -> append(if (next in 0x2a..0x2d) "m" else "n")
                offset == 3 -> append('h')
                offset == 0x64 || offset == 0x65 -> append('.')
                offset == 0x50 -> append("om")
            }
        }
    }
}

fun localTranscript(
    text: String,
    language: DictationLanguage,
    clean: Boolean = false,
    punctuate: Boolean = true,
): String {
    val trimmed = text.trim()

    val result = indicWord.replace(trimmed) { match ->
        val roman = romanizeWord(match.value, language)
        var preceding = match.range.first - 1
        while (preceding >= 0 && trimmed[preceding].isWhitespace()) preceding--
        if (punctuate && (preceding < 0 || trimmed[preceding] in ".?!\u0964\u0965"))
            roman.replaceFirstChar { it.titlecase() }
        else roman
    }
    val cleaned = if (clean) filler.replace(result, "").trim() else result
    if (!punctuate || cleaned.isEmpty() || !indicWord.containsMatchIn(trimmed))
        return cleaned

    return if (cleaned.last().isLetterOrDigit()) "$cleaned." else cleaned
}
