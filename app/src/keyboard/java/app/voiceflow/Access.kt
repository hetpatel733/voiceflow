package app.voiceflow

import android.content.*
import android.provider.Settings as SystemSettings
import android.view.inputmethod.InputMethodManager
import androidx.compose.material3.*
import androidx.compose.runtime.*

/** Whether the keyboard hands over to the user's usual keyboard by itself. */
var Settings.autoReturn: Boolean
    get() = p.getBoolean("auto_return", true)
    set(value) = p.edit().putBoolean("auto_return", value).apply()

/** How this variant reaches other apps: as a voice keyboard, without Accessibility. */
object Access {
    const val PAUSABLE = false
    const val SETUP_INTRO =
        "VoiceFlow is a voice keyboard. Allow the microphone and turn the keyboard on to dictate in any app. You can complete both steps now or skip and finish later on Home."
    const val STEP_NAME = "Keyboard"
    const val STEP_PURPOSE =
        "Lets you switch to VoiceFlow in any text field, speak, and insert the transcript at the cursor. Your usual keyboard stays installed."
    const val STEP_HELP =
        "Turn on \"VoiceFlow\" in the keyboard list, then return here. Android shows a standard warning for every added keyboard. VoiceFlow has no internet access, so nothing you say or type can leave your phone."
    const val STEP_ACTION = "Open keyboard settings"
    const val STEP_DONE = "VoiceFlow keyboard turned on"
    const val HOME_TITLE = "Voice keyboard"
    const val HOME_HELP = "Turn on the VoiceFlow keyboard to dictate into other apps."
    const val READY_HELP =
        "In another app, tap a text field, tap the keyboard icon at the bottom of the screen and choose VoiceFlow. Tap the mic, speak, and tap again to insert."

    fun open(context: Context) =
        context.startActivity(Intent(SystemSettings.ACTION_INPUT_METHOD_SETTINGS))

    fun isEnabled(context: Context): Boolean =
        context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any {
            it.packageName == context.packageName
        }

    @Composable fun HomeExtras() = Unit

    @Composable
    fun VoiceSettings(s: Settings) {
        Text("Voice keyboard", style = MaterialTheme.typography.titleLarge)
        var autoReturn by remember { mutableStateOf(s.autoReturn) }
        Toggle("Return to my usual keyboard", autoReturn) {
            autoReturn = it
            s.autoReturn = it
        }
        Text(
            "After inserting text or closing the keyboard, VoiceFlow switches back. Payment apps then see only your usual keyboard."
        )
        var haptic by remember { mutableStateOf(s.p.getBoolean("haptic", true)) }
        Toggle("Haptic feedback", haptic) {
            haptic = it
            s.p.edit().putBoolean("haptic", it).apply()
        }
    }
}
