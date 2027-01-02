package app.voiceflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    private fun tone(sample: Int) =
        ByteArray(3200) { (if (it % 2 == 0) sample else sample shr 8).toByte() }

    @Test
    fun followsTheVolume() {
        assertEquals(0f, loudness(tone(0), 3200))
        assertEquals(0f, loudness(ByteArray(0), 0))
        assertEquals(1f, loudness(tone(-32768), 3200))
        val quiet = loudness(tone(300), 3200)
        val loud = loudness(tone(-3000), 3200)
        assertTrue(quiet in 0.1f..0.5f)
        assertTrue(loud > quiet && loud < 1f)
    }
}
