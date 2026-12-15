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
    fun secureSettingsRoundTrip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val s = Settings(context)
        // Only exercise fresh test installs, never overwrite an existing configuration.
        org.junit.Assume.assumeTrue(s.p.all.isEmpty())
        val v = s.get().copy(free = "test-only-placeholder", paid = "secondary-test-placeholder")
        try {
            assertTrue(s.save(v))
            assertEquals(v, Settings(context).get())
            assertFalse(s.p.all.values.any { it.toString().contains("placeholder") })
            assertFalse(s.reserve(v))
            val paid = v.copy(allow = true, price = 60, cap = 100)
            assertTrue(s.count("Sessions"))
            assertTrue(s.reserve(paid))
            val reopened = Settings(context)
            val (day, month) = reopened.periods()
            assertEquals(1, reopened.p.getInt(day + "Sessions", 0))
            assertEquals(60, reopened.p.getInt(month + "Paid paise", 0))
            assertFalse(reopened.reserve(paid))
        } finally {
            s.p.edit().clear().commit()
        }
    }
}
