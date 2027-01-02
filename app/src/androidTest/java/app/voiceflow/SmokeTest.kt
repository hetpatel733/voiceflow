package app.voiceflow

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SmokeTest {
    @Test
    fun dashboardLaunch() {
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            screen.onActivity {
                assertFalse(it.isFinishing)
                assertFalse(Session.active)
            }
        }
    }

    @Test
    fun settingsRoundTripAndOldGeminiDataIsDeleted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val s = Settings(context)
        // Only exercise fresh test installs, never overwrite an existing configuration.
        org.junit.Assume.assumeTrue(s.p.all.isEmpty())
        try {
            s.p.edit().putString("api_credentials", "old").putLong("cooldown-x", 1L).commit()
            s.forgetGemini()
            assertTrue(s.p.all.isEmpty())
            val v = Config(DictationLanguage.ENGLISH, seconds = 60, clean = true, punctuate = false)
            s.selectLanguage(v.language)
            assertTrue(s.save(v))
            s.count("Sessions")
            val reopened = Settings(context)
            assertEquals(v, reopened.get())
            assertEquals(1, reopened.p.getInt(reopened.periods()[0] + "Sessions", 0))
        } finally {
            s.p.edit().clear().commit()
        }
    }
}
