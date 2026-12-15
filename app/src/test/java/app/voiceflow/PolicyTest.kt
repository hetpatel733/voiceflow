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
            listOf(free("test-free"), paid("test-paid")),
            DictationLanguage.GUJARATI,
            true,
            120,
            50,
            100,
            4,
        )
    private var now = 1_000_000L
    private val cooling = mutableMapOf<String, Long>()

    private fun free(id: String) = ApiCredential(id, id, id, false)

    private fun paid(id: String) = ApiCredential(id, id, id, true)

    private var spent = 0
    private val ledger =
        object : Ledger {
            override fun count(name: String, n: Int) = true

            override fun reserve(v: Config): Boolean {
                if (!v.allow || !permits(spent, v.price, v.cap)) return false
                spent += v.price
                return true
            }

            override fun cooldown(id: String) = cooling[id] ?: 0L

            override fun coolDown(id: String, until: Long) {
                cooling[id] = until
            }
        }
    private val data = ByteArray(6400) { (it % 128).toByte() }

    private fun router(v: Config = config, online: Boolean = true) =
        Router(ledger, v, server.url("/v1beta").toString(), now = { now }) { online }

    private fun reply(t: String) =
        MockResponse()
            .setBody(
                """{"steps":[{"type":"model_output","content":[{"type":"text","text":"$t"}]}]}"""
            )

    @Before
    fun before() {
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
        assertEquals("Kem cho?", router().finish(data))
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
            (runCatching { router().finish(data) }.exceptionOrNull() as Failure).reason,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun offline() = runBlocking {
        assertTrue(runCatching { router(online = false).finish(data) }.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun limit() = runBlocking {
        spent = 100
        server.enqueue(MockResponse().setResponseCode(429))
        assertEquals(
            Fault.BUDGET,
            (runCatching { router().finish(data) }.exceptionOrNull() as Failure).reason,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun languageSelectionSetsTranscribeHintAndRomanOutput() = runBlocking {
        server.enqueue(
            reply("\u0a95\u0ac7\u0aae \u0a9b\u0acb? \u0a86\u0a9c\u0ac7 meeting \u0a9b\u0ac7.")
        )
        server.enqueue(reply("\u0906\u092a \u0915\u0948\u0938\u0947 \u0939\u0948\u0902?"))
        assertEquals("Kem cho? Aaje meeting chhe.", router().finish(data))
        assertEquals(
            "Aap kaise hain?",
            router(config.copy(language = DictationLanguage.HINDI)).finish(data),
        )

        for (language in DictationLanguage.entries) {
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1beta/interactions", request.path)
            val body = JSONObject(request.body.readUtf8())
            assertEquals(BATCH_TRANSCRIBE_MODEL, body.getString("model"))
            val hints =
                body.getJSONObject("generation_config").getJSONObject("transcription_config")
            assertEquals(language.code, hints.getJSONArray("language_codes").getString(0))
            assertEquals("audio", body.getJSONArray("input").getJSONObject(0).getString("type"))
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun everyEnabledFreeKeyPrecedesPaidKeysAndFailureMovesOnImmediately() = runBlocking {
        val keys =
            listOf(
                paid("test-paid-one"),
                free("test-free-one"),
                free("disabled").copy(enabled = false),
                free("test-free-two"),
                paid("test-paid-two"),
            )
        val selected = config.copy(credentials = keys)
        server.enqueue(MockResponse().setResponseCode(409))
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router(selected).finish(data))
        assertEquals(4, server.requestCount)
        val calls = List(4) { server.takeRequest() }
        assertEquals(
            listOf("test-free-one", "test-free-two", "test-paid-one", "test-paid-two"),
            calls.map { it.getHeader("x-goog-api-key") },
        )
        assertEquals(1, calls.map { it.body.readUtf8() }.distinct().size)
        assertEquals(now + 300_000, cooling["test-free-one"])
        assertEquals(now + 300_000, cooling["test-free-two"])
        assertEquals(now + 300_000, cooling["test-paid-one"])
        assertFalse(cooling.containsKey("disabled"))
        assertFalse(cooling.containsKey("test-paid-two"))
        assertEquals(100, spent)
    }

    @Test
    fun badKeyCoolsDownAcrossRecordingsAndReturnsAfterFiveMinutes() = runBlocking {
        val selected = config.copy(credentials = listOf(free("first"), free("second")))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"details":[{"reason":"API_KEY_INVALID"}]}}""")
        )
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router(selected).finish(data))
        assertEquals("first", server.takeRequest().getHeader("x-goog-api-key"))
        assertEquals("second", server.takeRequest().getHeader("x-goog-api-key"))
        now += 299_999
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router(selected).finish(data))
        assertEquals("second", server.takeRequest().getHeader("x-goog-api-key"))
        now++
        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router(selected).finish(data))
        assertEquals("first", server.takeRequest().getHeader("x-goog-api-key"))
    }

    @Test
    fun paidOnlyWorksWhenOptedInAndWithinAllowance() = runBlocking {
        val selected = config.copy(credentials = listOf(paid("test-paid")))
        assertFalse(selected.copy(allow = false).hasCredential())
        assertEquals(
            Fault.AUTH,
            (runCatching { router(selected.copy(allow = false)).finish(data) }.exceptionOrNull()
                    as Failure)
                .reason,
        )
        assertEquals(0, server.requestCount)

        server.enqueue(reply("Kem cho?"))
        assertEquals("Kem cho?", router(selected).finish(data))
        assertEquals("test-paid", server.takeRequest().getHeader("x-goog-api-key"))
        assertEquals(50, spent)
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
    fun savedLanguageMigratesFromPreviousVersions() {
        assertEquals(DictationLanguage.HINDI, DictationLanguage.fromSettings("HINGLISH"))
        assertEquals(DictationLanguage.HINDI, DictationLanguage.fromSettings("HINDI"))
        assertEquals(DictationLanguage.GUJARATI, DictationLanguage.fromSettings("GUJLISH"))
        assertEquals(DictationLanguage.GUJARATI, DictationLanguage.fromSettings(null))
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
        assertTrue(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = false,
                accessibilityEnabled = false,
            )
        )
        assertTrue(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = true,
                accessibilityEnabled = false,
            )
        )
        assertTrue(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = false,
                accessibilityEnabled = true,
            )
        )
        assertFalse(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = true,
                accessibilityEnabled = true,
            )
        )
        assertFalse(
            shouldShowFirstLaunchSetup(
                dismissed = true,
                micAllowed = false,
                accessibilityEnabled = false,
            )
        )
    }

    @Test
    fun englishRemainsUnchanged() {
        assertEquals(
            "See you tomorrow.",
            localTranscript("See you tomorrow.", DictationLanguage.GUJARATI),
        )
        assertEquals(
            "See you tomorrow.",
            localTranscript("See you tomorrow.", DictationLanguage.HINDI),
        )
    }

    @Test
    fun prolongedBackoffAvoidsASecondRequest() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "600"))
        val r = router(config.copy(allow = false))
        val failure = runCatching { r.finish(data) }.exceptionOrNull() as Failure
        assertEquals(Fault.TEMPORARY, failure.reason)
        assertEquals(now + 600_000, cooling["test-free"])
        assertEquals(
            Fault.COOLDOWN,
            (runCatching { r.finish(data) }.exceptionOrNull() as Failure).reason,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun dictationRevisionsReplaceOnlyTheOriginalSelection() {
        val original = "Before old after"
        assertEquals("Before Kem after" to 10, dictationReplacement(original, 7, 10, "Kem"))
        assertEquals("ab Kem cho? cd" to 11, dictationReplacement("abcd", 2, 2, "Kem cho?"))
        assertEquals(
            "Before Kem cho? after" to 15,
            dictationReplacement(original, 7, 10, "Kem cho?"),
        )
    }

    @Test
    fun keyboardCommitUsesOnlyTheInsertionAndItsSpacing() {
        assertEquals(" Kem cho? ", dictationInsertion("abcd", 2, 2, "Kem cho?"))
        assertEquals("Kem cho?", dictationInsertion("Before old after", 7, 10, "Kem cho?"))
        assertEquals("Kem cho?", dictationInsertion("", -1, -1, "Kem cho?"))
    }
}
