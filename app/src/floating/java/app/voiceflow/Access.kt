package app.voiceflow

import android.content.*
import android.provider.Settings as SystemSettings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** How this variant reaches other apps: a floating microphone that needs Accessibility. */
object Access {
    const val PAUSABLE = true
    const val SETUP_INTRO =
        "VoiceFlow needs microphone and accessibility access before you can dictate across apps. You can complete both steps now or skip and finish later on Home."
    const val STEP_NAME = "Accessibility"
    const val STEP_PURPOSE =
        "Used to detect when the keyboard and a text field are open, show the floating mic over other apps, and insert your transcript at the cursor."
    const val STEP_HELP =
        "In Android Accessibility Settings, select \"VoiceFlow dictation\" and turn it on, then return to VoiceFlow."
    const val STEP_ACTION = "Open Accessibility Settings"
    const val STEP_DONE = "VoiceFlow dictation enabled"
    const val HOME_TITLE = "Floating microphone"
    const val HOME_HELP = "Enable VoiceFlow in Android Accessibility to dictate into other apps."
    const val READY_HELP =
        "In another app, tap the floating mic to record. Tap it again to insert the transcript."

    fun open(context: Context) =
        context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))

    fun isEnabled(context: Context): Boolean {
        if (Status.service.value) return true
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val enabledList =
            am?.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ) ?: emptyList()
        if (
            enabledList.any {
                val si = it.resolveInfo?.serviceInfo
                si != null && si.packageName == context.packageName && si.name.endsWith("VoiceService")
            }
        ) {
            return true
        }
        val setting =
            SystemSettings.Secure.getString(
                context.contentResolver,
                SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
        return setting.split(':').any { entry ->
            entry.equals("${context.packageName}/${VoiceService::class.java.name}", ignoreCase = true) ||
                entry.equals("${context.packageName}/.VoiceService", ignoreCase = true)
        }
    }

    @Composable
    fun HomeExtras() {
        val context = LocalContext.current
        if (ServiceSwitch.canTurnOn(context))
            Button(onClick = { ServiceSwitch.turnOn(context) }) { Text("Turn on") }
    }

    @Composable
    fun VoiceSettings(s: Settings) {
        Text(
            "Floating microphone",
            style = MaterialTheme.typography.titleLarge,
        )
        var haptic by remember {
            mutableStateOf(s.p.getBoolean("haptic", true))
        }
        Toggle("Haptic feedback", haptic) {
            haptic = it
            s.p.edit().putBoolean("haptic", it).apply()
        }
        var size by remember {
            mutableFloatStateOf(s.p.getInt("size", 56).toFloat())
        }
        Text("Button size   " + size.toInt() + " dp")
        Slider(
            value = size,
            onValueChange = { size = it },
            valueRange = 48f..80f,
            onValueChangeFinished = {
                s.p.edit().putInt("size", size.toInt()).apply()
            },
        )
        TextButton(
            onClick = {
                s.p.edit().remove("x").remove("y").apply()
                Status.disable?.invoke()
            }
        ) {
            Text("Reset position")
        }
        PaymentAppSettings(s)
    }
}

@Composable
private fun PaymentAppSettings(s: Settings) {
    var guard by remember { mutableStateOf(s.paymentGuard()) }
    var choosing by remember { mutableStateOf(false) }
    Text("Payment apps", style = MaterialTheme.typography.titleLarge)
    Toggle("Turn off for payment apps", guard) {
        guard = it
        s.p.edit().putBoolean("payment_guard", it).apply()
    }
    Text(
        "Some payment apps refuse to open while VoiceFlow is on. VoiceFlow turns itself off when you open one. If the app still complains, close it and open it again. Turn VoiceFlow back on from its Quick Settings tile or Accessibility settings."
    )
    TextButton(onClick = { choosing = true }, enabled = guard) { Text("Choose payment apps") }
    if (choosing) PaymentAppDialog(s) { choosing = false }
}

@Composable
private fun PaymentAppDialog(s: Settings, onDone: () -> Unit) {
    val context = LocalContext.current
    val apps by
        produceState<List<InstalledApp>?>(null) {
            value =
                withContext(Dispatchers.IO) {
                    launchableApps(context).sortedByDescending { s.isPaymentApp(it.id) }
                }
        }
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        title = { Text("Payment apps") },
        text = {
            val list = apps
            if (list == null) Text("Loading apps")
            else
                LazyColumn {
                    items(list, key = { it.id }) { app ->
                        var checked by remember { mutableStateOf(s.isPaymentApp(app.id)) }
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(checked, role = Role.Checkbox) {
                                    checked = it
                                    s.setPaymentApp(app.id, it)
                                }
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, null)
                            Text(app.name, Modifier.padding(start = 12.dp))
                        }
                    }
                }
        },
    )
}

