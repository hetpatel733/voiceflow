package app.voiceflow

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Runs the bundled speech packs on real recordings. */
class OfflineTranscriptionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun transcribe(recording: String, language: DictationLanguage): String {
        val audio = instrumentation.context.assets.open(recording).use { it.readBytes() }
        val start = SystemClock.elapsedRealtime()
        val text = runBlocking {
            transcribe(instrumentation.targetContext, Config(language), audio)
        }
        Log.i("OfflineTest", "$recording ${SystemClock.elapsedRealtime() - start} ms: $text")
        return text
    }

    @Test
    fun englishRecording() {
        val text = transcribe("english.pcm", DictationLanguage.ENGLISH).lowercase()
        for (word in listOf("islands", "indian ocean", "coast of africa")) assertTrue(text, word in text)
    }

    @Test
    fun gujaratiRecordingInEnglishLetters() {
        val text = transcribe("gujarati.pcm", DictationLanguage.GUJARATI)
        assertTrue(text, text.split(' ').size > 8)
        assertTrue(text, text.none { it in '\u0A80'..'\u0AFF' })
        assertTrue(text, "tame" in text.lowercase())
    }

    @Test
    fun autoFollowsTheSpokenLanguage() {
        val settings = Settings(instrumentation.targetContext)
        val before = settings.lastSpoken
        try {
            // Each recording starts from the other language, so the speech pack has to change.
            settings.lastSpoken = DictationLanguage.GUJARATI
            val english = transcribe("english.pcm", DictationLanguage.AUTO).lowercase()
            assertTrue(english, "indian ocean" in english)
            assertEquals(DictationLanguage.ENGLISH, settings.lastSpoken)
            val gujarati = transcribe("gujarati.pcm", DictationLanguage.AUTO).lowercase()
            assertTrue(gujarati, "tame" in gujarati)
            assertEquals(DictationLanguage.GUJARATI, settings.lastSpoken)
        } finally {
            settings.p.edit().remove("last_spoken").commit()
            if (before != DictationLanguage.GUJARATI) settings.lastSpoken = before
        }
    }

    @Test
    fun silenceIsReportedAsNoSpeech() {
        val error =
            runCatching {
                    runBlocking {
                        transcribe(
                            instrumentation.targetContext,
                            Config(DictationLanguage.ENGLISH),
                            ByteArray(64000),
                        )
                    }
                }
                .exceptionOrNull()
        assertEquals(Fault.EMPTY, (error as Failure).reason)
    }
}
