package app.voiceflow

import org.junit.Assert.*
import org.junit.Test

class OfflineTest {
    @Test
    fun offlineWordsAreJoinedAcrossPieces() {
        val output =
            """
            [{"text":"Hello,","start":0.1,"end":0.4},{"text":"world","start":0.5,"end":0.9}]
            [{"text":"wide","start":1.0,"end":1.2},{"text":"!","start":1.2,"end":1.3,"join":true}]

            """
                .trimIndent()
        assertEquals("Hello, world wide!", offlineWords(output))
        assertEquals("", offlineWords(""))
    }

    @Test
    fun englishStaysAsSpoken() {
        assertEquals(
            "The meeting is at five.",
            localTranscript("um, The meeting is at five.", clean = true),
        )
    }

    @Test
    fun autoFollowsTheDetectorExceptForShortDoubtfulEnglish() {
        val gujarati = DictationLanguage.GUJARATI
        val english = DictationLanguage.ENGLISH
        assertEquals(english, autoLanguage("en 0.970", 8f, gujarati))
        assertEquals(gujarati, autoLanguage("gu 0.110", 8f, english))
        assertEquals(english, autoLanguage("en 0.050", 8f, gujarati))
        assertEquals(gujarati, autoLanguage("en 0.050", 1.5f, gujarati))
        assertEquals(english, autoLanguage("en 0.050", 1.5f, english))
        assertEquals(gujarati, autoLanguage("gu 0.050", 1.5f, english))
        assertEquals(gujarati, autoLanguage(null, 1.5f, gujarati))
    }
}
