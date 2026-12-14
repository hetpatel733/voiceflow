package app.voiceflow

import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

class PolicyTest {
    private val server = MockWebServer()
    private val config =
        Config(
            "test-free",
            "test-paid",
            "live",
            "batch",
            "format",
            "AUTO_ROMAN",
            "rules",
            true,
            true,
            120,
            50,
            100,
            4,
            0,
        )
    private var spent = 0
    private val ledger =
        object : Ledger {
            override fun count(name: String, n: Int) = true

            override fun reserve(v: Config): Boolean {
                if (!v.allow || !permits(spent, v.price, v.cap)) return false
                spent += v.price
                return true
            }

            override fun succeeded(paid: Boolean) {}
        }
    private val data = ByteArray(6400) { (it % 128).toByte() }

    private fun router(v: Config = config, online: Boolean = true) =
        Router(ledger, v, server.url("/v1beta").toString()) { online }

    private fun reply(t: String) =
        MockResponse()
            .setBody(
                """{"steps":[{"type":"model_output","content":[{"type":"text","text":"$t"}]}]}"""
            )

    @Before
    fun before() {
        Health.until.clear()
        server.start()
    }

    @After
    fun after() {
        server.shutdown()
    }

    @Test
    fun fullRecovery() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router().finish(data, ""))
        assertEquals("test-free", server.takeRequest().getHeader("x-goog-api-key"))
        val paid = server.takeRequest()
        assertEquals("test-paid", paid.getHeader("x-goog-api-key"))
        val encoded =
            JSONObject(paid.body.readUtf8())
                .getJSONArray("input")
                .getJSONObject(0)
                .getString("data")
        assertArrayEquals(wav(data), Base64.getDecoder().decode(encoded))
        assertEquals(50, spent)
    }

    @Test
    fun malformedStops() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400))
        assertEquals(
            Fault.INVALID,
            (runCatching { router().finish(data, "") }.exceptionOrNull() as Failure).reason,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun offline() = runBlocking {
        assertTrue(runCatching { router(online = false).finish(data, "") }.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun limit() = runBlocking {
        spent = 100
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals(
            Fault.BUDGET,
            (runCatching { router().finish(data, "") }.exceptionOrNull() as Failure).reason,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cleanup() = runBlocking {
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router().finish(data, "કેમ છો"))
        assertEquals("Already Roman.", router().finish(data, "Already Roman."))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun failedFormat() = runBlocking {
        val r = router()
        server.enqueue(MockResponse().setResponseCode(400))
        assertTrue(runCatching { r.finish(data, "नमस्ते") }.isFailure)
        assertEquals("नमस्ते", r.raw)
    }

    @Test
    fun once() {
        val a = Gate()
        assertTrue(a.take(true))
        assertFalse(a.take(true))
        val b = Gate()
        assertFalse(b.take(false))
        assertFalse(b.take(true))
    }

    @Test
    fun audio() {
        assertFalse(voiced(ByteArray(32000)))
        assertTrue(voiced(data))
        assertEquals(data.size + 44, wav(data).size)
    }

    @Test
    fun budgets() {
        assertFalse(permits(1, 0, 20))
        assertFalse(permits(Int.MAX_VALUE, 2, 20))
        assertTrue(permits(90, 10, 100))
    }

    @Test
    fun modes() {
        assertFalse(needsFormat("ગુજરાતી", "NATIVE_SCRIPT"))
        assertTrue(needsFormat("आज office", "HINGLISH"))
    }

    @Test
    fun passwordInputTypes() {
        assertTrue(isPasswordInputType(129)) // textPassword
        assertTrue(isPasswordInputType(145)) // textVisiblePassword
        assertTrue(isPasswordInputType(225)) // textWebPassword
        assertTrue(isPasswordInputType(18)) // numberPassword
        assertTrue(isPasswordInputType(129 or 0x00080000)) // textPassword | noSuggestions
        assertFalse(isPasswordInputType(1)) // text
        assertFalse(isPasswordInputType(1 or 0x00020000)) // textMultiLine
        assertFalse(isPasswordInputType(33)) // textEmailAddress
        assertFalse(isPasswordInputType(2)) // number
    }

    @Test
    fun supportedEditors() {
        // Editable field works even when InputMethod EditorInfo is null
        assertTrue(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "com.google.android.apps.messaging",
                hasNode = true,
                nodeEditable = true,
                nodePassword = false,
                nodeInputType = 1,
                editorPackage = null,
                editorInputType = null,
            )
        )
        // Cross-package search/WebView field works
        assertTrue(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "com.android.chrome",
                hasNode = true,
                nodeEditable = true,
                nodePassword = false,
                nodeInputType = 1,
                editorPackage = "com.google.android.webview",
                editorInputType = 1,
            )
        )
        // Active non-password EditorInfo works even without an editable node
        assertTrue(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = null,
                hasNode = false,
                nodeEditable = false,
                nodePassword = false,
                nodeInputType = 0,
                editorPackage = "com.android.chrome",
                editorInputType = 1,
            )
        )
        // Password fields are always rejected (by flag, node inputType, or editor inputType)
        assertFalse(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "com.example.bank",
                hasNode = true,
                nodeEditable = true,
                nodePassword = true,
                nodeInputType = 1,
                editorPackage = "com.example.bank",
                editorInputType = 1,
            )
        )
        assertFalse(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "com.android.chrome",
                hasNode = true,
                nodeEditable = true,
                nodePassword = false,
                nodeInputType = 0,
                editorPackage = "com.android.chrome",
                editorInputType = 225,
            )
        )
        // VoiceFlow's own app and non-editable views are rejected
        assertFalse(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "app.voiceflow",
                hasNode = true,
                nodeEditable = true,
                nodePassword = false,
                nodeInputType = 1,
                editorPackage = "app.voiceflow",
                editorInputType = 1,
            )
        )
        assertFalse(
            isSupportedEditor(
                appPackage = "app.voiceflow",
                nodePackage = "com.android.settings",
                hasNode = true,
                nodeEditable = false,
                nodePassword = false,
                nodeInputType = 0,
                editorPackage = null,
                editorInputType = null,
            )
        )
    }

    @Test
    fun overlayPosition() {
        val (x, y) =
            computeOverlayPosition(
                screenWidth = 1080,
                screenHeight = 2400,
                minTop = 100,
                imeTop = 1500,
                size = 168,
                xRatio = 0.92f,
                yRatio = 1f,
            )
        assertTrue(x in 0..(1080 - 168))
        assertEquals(1500 - 168 - 16, y)

        // Fullscreen IME bounds (imeTop == 0) must not pin under status bar
        val (_, fallbackY) =
            computeOverlayPosition(
                screenWidth = 1080,
                screenHeight = 2400,
                minTop = 100,
                imeTop = 0,
                size = 168,
                xRatio = 0.92f,
                yRatio = 1f,
            )
        assertTrue(fallbackY > 100)
        assertTrue(fallbackY < 2400)
    }

    @Test
    fun firstLaunchSetup() {
        assertTrue(shouldShowFirstLaunchSetup(dismissed = false, micAllowed = false, accessibilityEnabled = false))
        assertTrue(shouldShowFirstLaunchSetup(dismissed = false, micAllowed = true, accessibilityEnabled = false))
        assertTrue(shouldShowFirstLaunchSetup(dismissed = false, micAllowed = false, accessibilityEnabled = true))
        assertFalse(shouldShowFirstLaunchSetup(dismissed = false, micAllowed = true, accessibilityEnabled = true))
        assertFalse(shouldShowFirstLaunchSetup(dismissed = true, micAllowed = false, accessibilityEnabled = false))
    }
}
