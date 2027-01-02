package app.voiceflow

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import org.junit.*
import org.junit.Assert.*

/** Dictates into the Contacts app through the real keyboard, with a recording as microphone. */
class VoiceKeyboardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation
    private val voice = "${context.packageName}/app.voiceflow.VoiceKeyboard"
    private val microphone = Session.source
    private lateinit var usual: String

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use {
            it.readBytes().decodeToString().trim()
        }

    private fun selected() = shell("settings get secure default_input_method")

    private fun nodes(): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?) {
            node ?: return
            found += node
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        automation.windows.forEach { walk(it.root) }
        return found
    }

    private fun <T : Any> await(what: String, find: () -> T?): T {
        val end = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < end) {
            find()?.let {
                return it
            }
            SystemClock.sleep(100)
        }
        val texts = nodes().mapNotNull { (it.text ?: it.contentDescription)?.toString()?.take(40) }
        throw AssertionError(
            "Timed out waiting for $what. Status: ${Status.message.value}, result: " +
                "${Status.result.value.take(40)}, keyboard: ${selected()}, screen: $texts"
        )
    }

    private fun tap(description: String) {
        await(description) {
                nodes().find { it.contentDescription?.toString() == description && it.isEnabled }
            }
            .performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    @Before
    fun before() {
        automation.serviceInfo =
            automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        automation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        usual = selected()
        assertNotEquals(voice, usual)
        shell("ime enable $voice")
        shell("am force-stop com.android.contacts")
        shell("am start -W -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact")
        await("a text field") { nodes().find { it.isEditable } }
            .performAction(AccessibilityNodeInfo.ACTION_CLICK)
        await("the usual keyboard to open") {
            true.takeIf { "mInputShown=true" in shell("dumpsys input_method") }
        }
        // Android can leave a keyboard blank if it is switched while the last one is still sliding in.
        SystemClock.sleep(1000)
        shell("ime set $voice")
        await("VoiceFlow to be selected") { voice.takeIf { selected() == it } }
        // A shell switch does not always reopen a keyboard, so tap the field as a user would.
        await("the VoiceFlow keyboard") {
            val all = nodes()
            val open = all.any { it.contentDescription == "Dictate with VoiceFlow" }
            if (!open) {
                all.find { it.isEditable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                SystemClock.sleep(700)
            }
            true.takeIf { open }
        }
    }

    @After
    fun after() {
        Session.source = microphone
        instrumentation.runOnMainSync { Session.clear() }
        Settings(context).p.edit().clear().commit()
        shell("ime set $usual")
        shell("ime disable $voice")
        shell("input keyevent KEYCODE_HOME")
        shell("am force-stop com.android.contacts")
    }

    private fun speak(file: String) {
        val audio = instrumentation.context.assets.open(file).use { it.readBytes() }
        Session.source = { _, _ ->
            while (Session.recording) delay(20)
            audio
        }
    }

    @Test
    fun insertsTheTranscriptAndReturnsToTheUsualKeyboard() {
        speak("english.pcm")
        tap("Auto")
        tap("Dictate with VoiceFlow")
        tap("Stop and insert")
        await("the transcript in Contacts") {
            nodes().find { it.isEditable && it.text?.contains("Indian Ocean") == true }
        }
        await("the usual keyboard") { usual.takeIf { selected() == it } }
    }

    @Test
    fun closingTheKeyboardReturnsToTheUsualKeyboard() {
        await("the mic") { nodes().find { it.contentDescription == "Dictate with VoiceFlow" } }
        shell("input keyevent KEYCODE_BACK")
        await("the usual keyboard") { usual.takeIf { selected() == it } }
    }

    @Test
    fun realMicrophoneIsNotMutedForTheKeyboard() {
        tap("Dictate with VoiceFlow")
        await("recording") { true.takeIf { Session.recording } }
        SystemClock.sleep(1000)
        // A muted microphone ends the recording by itself.
        assertTrue(Status.message.value, Session.recording)
        tap("Stop and insert")
        await("the end") { true.takeIf { !Session.active } }
        assertFalse(Status.message.value, Status.message.value.startsWith("Android muted"))
    }
}
