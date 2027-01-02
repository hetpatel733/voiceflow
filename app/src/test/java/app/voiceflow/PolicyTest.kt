package app.voiceflow

import org.junit.*
import org.junit.Assert.*

class PolicyTest {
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
                accessEnabled = false,
            )
        )
        assertTrue(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = true,
                accessEnabled = false,
            )
        )
        assertTrue(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = false,
                accessEnabled = true,
            )
        )
        assertFalse(
            shouldShowFirstLaunchSetup(
                dismissed = false,
                micAllowed = true,
                accessEnabled = true,
            )
        )
        assertFalse(
            shouldShowFirstLaunchSetup(
                dismissed = true,
                micAllowed = false,
                accessEnabled = false,
            )
        )
    }

    @Test
    fun savedLanguageFallsBackToAuto() {
        assertEquals(DictationLanguage.ENGLISH, DictationLanguage.fromSettings("ENGLISH"))
        assertEquals(DictationLanguage.GUJARATI, DictationLanguage.fromSettings("GUJARATI"))
        assertEquals(DictationLanguage.AUTO, DictationLanguage.fromSettings("HINDI"))
        assertEquals(DictationLanguage.AUTO, DictationLanguage.fromSettings(null))
    }

    @Test
    fun indianScriptsBecomeEnglishLetters() {
        assertEquals(
            "Kem cho? Aaje meeting chhe.",
            localTranscript(
                "\u0a95\u0ac7\u0aae \u0a9b\u0acb? \u0a86\u0a9c\u0ac7 meeting \u0a9b\u0ac7."
            ),
        )
        assertEquals(
            "Aap kaise hain?",
            localTranscript("\u0906\u092a \u0915\u0948\u0938\u0947 \u0939\u0948\u0902?"),
        )
        assertEquals("See you tomorrow.", localTranscript("See you tomorrow."))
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
