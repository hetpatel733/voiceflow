package app.voiceflow

import android.Manifest
import android.content.*
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import java.util.Date
import kotlinx.coroutines.*
import okhttp3.*

class MainActivity : ComponentActivity() {
    private var capture = false
    private var began = false
    private val token by lazy { intent.getStringExtra("token") }

    override fun onStop() {
        if (capture && token == Session.id && Session.recording) Session.clear()
        super.onStop()
    }

    override fun onDestroy() {
        if (capture && (token == Session.id || Session.id.isEmpty())) Session.dismiss = null
        super.onDestroy()
    }

    private var allowed by mutableStateOf(false)
    private var accessibilityEnabled by mutableStateOf(false)

    private fun isAccessibilityEnabled(): Boolean {
        if (Status.service.value) return true
        val am = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val enabledList =
            am?.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            ) ?: emptyList()
        if (
            enabledList.any {
                val si = it.resolveInfo?.serviceInfo
                si != null && si.packageName == packageName && si.name.endsWith("VoiceService")
            }
        ) {
            return true
        }
        val setting =
            SystemSettings.Secure.getString(
                contentResolver,
                SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
        return setting.split(':').any { entry ->
            entry.equals("$packageName/${VoiceService::class.java.name}", ignoreCase = true) ||
                entry.equals("$packageName/.VoiceService", ignoreCase = true)
        }
    }

    private fun refreshPermissions() {
        allowed =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        accessibilityEnabled = isAccessibilityEnabled()
    }

    override fun onResume() {
        super.onResume()
        if (capture && !began && Session.id == token) {
            began = true
            Session.begin(applicationContext)
        }
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        capture = token != null
        if (capture) setTheme(android.R.style.Theme_Material_Dialog_NoActionBar)
        super.onCreate(savedInstanceState)
        if (capture) {
            if (Session.id != token || !Session.active || savedInstanceState != null) {
                finish()
                return
            }
            window.addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_SECURE
            )
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setGravity(android.view.Gravity.TOP)
            Session.dismiss = { finish() }
            setContent {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Surface {
                        Column(Modifier.padding(12.dp)) {
                            val status by Status.message.collectAsState()
                            var elapsed by remember { mutableIntStateOf(0) }
                            LaunchedEffect(Unit) {
                                while (true) {
                                    delay(1000)
                                    elapsed++
                                }
                            }
                            Text(status + "   " + elapsed + " s")
                            val partial by Status.partial.collectAsState()
                            if (partial.isNotEmpty())
                                Text(
                                    partial.takeLast(80),
                                    Modifier.widthIn(max = 290.dp),
                                    maxLines = 2,
                                )
                            Row {
                                Button(onClick = { Session.recording = false }) { Text("Stop") }
                                TextButton(onClick = { Session.clear() }) { Text("Cancel") }
                            }
                        }
                    }
                }
            }
            return
        }
        refreshPermissions()
        val settings = Settings(this)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme =
                    if (dark) darkColorScheme(primary = Color(0xFF82DFBC))
                    else
                        lightColorScheme(
                            primary = Color(0xFF11634F),
                            background = Color(0xFFF6F8F4),
                        )
            ) {
                Surface(color = MaterialTheme.colorScheme.background) { Root(settings) }
            }
        }
    }

    @Composable
    fun Root(s: Settings) {
        val serviceConnected by Status.service.collectAsState()
        val serviceEnabled = serviceConnected || accessibilityEnabled
        var setupDismissed by remember { mutableStateOf(s.p.getBoolean("setup_dismissed", false)) }
        val requestMic =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted
                ->
                allowed = granted
            }
        LaunchedEffect(allowed, serviceEnabled) {
            if (!setupDismissed && allowed && serviceEnabled) {
                s.p.edit().putBoolean("setup_dismissed", true).apply()
                setupDismissed = true
            }
        }
        val showSetup = shouldShowFirstLaunchSetup(setupDismissed, allowed, serviceEnabled)
        if (showSetup) {
            SideEffect { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
            FirstLaunchSetupDialog(
                micAllowed = allowed,
                accessibilityEnabled = serviceEnabled,
                onRequestMic = { requestMic.launch(Manifest.permission.RECORD_AUDIO) },
                onOpenAccessibility = {
                    startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))
                },
                onSkip = {
                    s.p.edit().putBoolean("setup_dismissed", true).apply()
                    setupDismissed = true
                },
            )
        } else {
            Dashboard(
                s = s,
                serviceEnabled = serviceEnabled,
                onRequestMic = { requestMic.launch(Manifest.permission.RECORD_AUDIO) },
            )
        }
    }

    @Composable
    fun FirstLaunchSetupDialog(
        micAllowed: Boolean,
        accessibilityEnabled: Boolean,
        onRequestMic: () -> Unit,
        onOpenAccessibility: () -> Unit,
        onSkip: () -> Unit,
    ) {
        Box(
            Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("Set up VoiceFlow", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "VoiceFlow needs microphone and accessibility access before you can dictate across apps. You can complete both steps now or skip and finish later on Home."
                    )
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "1. Microphone · " + if (micAllowed) "Allowed" else "Required",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "Used to record your voice when you tap dictate. Audio is sent to Google Gemini only after you start recording."
                            )
                            Button(onClick = onRequestMic, enabled = !micAllowed) {
                                Text(if (micAllowed) "Microphone allowed" else "Allow microphone")
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "2. Accessibility · " +
                                    if (accessibilityEnabled) "Enabled" else "Required",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "Used to detect when the keyboard and a text field are open, show the floating mic over other apps, and insert your transcript at the cursor."
                            )
                            Text(
                                "In Android Accessibility Settings, select \"VoiceFlow dictation\" and turn it on, then return to VoiceFlow.",
                                fontSize = 13.sp,
                            )
                            Button(onClick = onOpenAccessibility, enabled = !accessibilityEnabled) {
                                Text(
                                    if (accessibilityEnabled) "VoiceFlow dictation enabled"
                                    else "Open Accessibility Settings"
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onSkip) { Text("Skip for now") }
                    }
                }
            }
        }
    }

    @Composable
    fun Dashboard(
        s: Settings,
        serviceEnabled: Boolean,
        onRequestMic: () -> Unit,
    ) {
        var page by remember { mutableIntStateOf(0) }
        var apiEditor by remember { mutableStateOf(false) }
        var v by remember { mutableStateOf(s.get()) }
        var enabled by remember { mutableStateOf(s.p.getBoolean("enabled", true)) }
        val message by Status.message.collectAsState()
        val result by Status.result.collectAsState()
        val retry by Status.retry.collectAsState()
        var notice by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        BackHandler(enabled = page == 1 && apiEditor) {
            apiEditor = false
            notice = ""
        }
        val protect = (page == 1 && apiEditor) || (page == 0 && result.isNotEmpty())
        SideEffect {
            if (protect) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        fun save() {
            if (runCatching { s.save(v) }.getOrDefault(false)) {
                Health.until.clear()
                notice = "Settings saved"
            } else notice = "Could not save securely"
        }
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 20.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "VoiceFlow",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Switch(
                    enabled,
                    {
                        enabled = it
                        s.p.edit().putBoolean("enabled", it).apply()
                        if (!it) Session.clear()
                        Status.disable?.invoke()
                    },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("Home", "API", "Voice", "Usage").forEachIndexed { i, title ->
                    if (page == i)
                        FilledTonalButton(
                            onClick = {
                                if (i == 1 && apiEditor) {
                                    apiEditor = false
                                    notice = ""
                                }
                            }
                        ) {
                            Text(title)
                        }
                    else
                        TextButton(
                            onClick = {
                                page = i
                                apiEditor = false
                                notice = ""
                            }
                        ) {
                            Text(title)
                        }
                }
            }
            if ((page == 1 && apiEditor) || page == 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, Modifier.weight(1f))
                    Button(onClick = { save() }) { Text("Save") }
                }
            key(page, apiEditor) {
                Column(
                    Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (page) {
                        0 -> {
                            val saved = s.get()
                            val hasKey = saved.free.isNotBlank()
                            val idle =
                                enabled && !Session.active && !retry && result.isEmpty()
                            val cardTitle =
                                when {
                                    !enabled -> "Paused"
                                    !idle -> message
                                    !allowed && !hasKey -> "Finish setup"
                                    !allowed -> "Microphone required"
                                    !hasKey -> "Gemini key required"
                                    else -> message
                                }
                            val cardDetail =
                                when {
                                    !idle -> null
                                    !allowed && !hasKey ->
                                        "Allow microphone access and add a Gemini key before recording."
                                    !allowed -> "Allow microphone access to start recording."
                                    !hasKey -> "Add your Gemini API key in API setup to start recording."
                                    else -> null
                                }
                            val ctaLabel =
                                when {
                                    Session.active -> "Cancel"
                                    !allowed -> "Allow microphone"
                                    !hasKey -> "Open API setup"
                                    else -> "Record a note"
                                }
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(Color(0xFF103F36), RoundedCornerShape(26.dp))
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    "DICTATION   /   " + saved.mode.replace('_', ' '),
                                    color = Color(0xFF9EEACB),
                                    fontSize = 12.sp,
                                )
                                Text(
                                    cardTitle,
                                    color = Color.White,
                                    fontSize = 26.sp,
                                )
                                if (cardDetail != null) {
                                    Text(
                                        cardDetail,
                                        color = Color(0xFFD5F5E7),
                                        fontSize = 14.sp,
                                    )
                                }
                                Button(
                                    onClick = {
                                        when {
                                            Session.active -> Session.clear()
                                            !allowed -> onRequestMic()
                                            !hasKey -> {
                                                apiEditor = false
                                                page = 1
                                                notice = ""
                                            }
                                            else -> Session.start(this@MainActivity)
                                        }
                                    },
                                    enabled = enabled && !retry,
                                    colors =
                                        ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFAEF3CE),
                                            contentColor = Color(0xFF103F36),
                                        ),
                                ) {
                                    Text(ctaLabel)
                                }
                            }
                            if (!allowed || !serviceEnabled || !hasKey) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            "Missing setup steps",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        if (!allowed) {
                                            Text("• Microphone permission is required to record dictation.")
                                        }
                                        if (!serviceEnabled) {
                                            Text("• VoiceFlow dictation accessibility service is off — turn it on to show the floating mic over other apps.")
                                        }
                                        if (!hasKey) {
                                            Text("• Gemini API key is not configured yet.")
                                        }
                                    }
                                }
                            }
                            if (result.isNotEmpty()) {
                                Text(result, style = MaterialTheme.typography.titleMedium)
                                Button(
                                    onClick = {
                                        getSystemService(ClipboardManager::class.java)
                                            .setPrimaryClip(
                                                ClipData.newPlainText("Dictation", result)
                                            )
                                    }
                                ) {
                                    Text("Copy transcript")
                                }
                            }
                            if (retry || result.isNotEmpty()) {
                                Text("Kept in memory for five minutes or until cleared.")
                                Row {
                                    if (retry)
                                        Button(
                                            onClick = {
                                                if (!Session.active)
                                                    Session.begin(applicationContext, true)
                                            }
                                        ) {
                                            Text("Retry")
                                        }
                                    TextButton(onClick = { Session.clear() }) { Text("Discard") }
                                }
                            }
                            Text(
                                "Today · " +
                                    s.p.getInt(s.periods().first() + "Sessions", 0) +
                                    " recordings · " +
                                    s.p.getInt(s.periods().first() + "Audio seconds", 0) +
                                    " s"
                            )
                            Text("Set up dictation", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "VoiceFlow sends recordings to Google Gemini. Free-tier data may be used to improve Google products. Avoid sensitive speech."
                            )
                            OutlinedButton(
                                onClick = {
                                    apiEditor = false
                                    page = 1
                                    notice = ""
                                }
                            ) {
                                Text(
                                    if (!hasKey) "1   Add a Gemini key"
                                    else "1   Key configured"
                                )
                            }
                            OutlinedButton(onClick = onRequestMic) {
                                Text(
                                    if (allowed) "2   Microphone allowed"
                                    else "2   Allow microphone"
                                )
                            }
                            Text(
                                "Accessibility lets VoiceFlow inspect focused editors and keyboard visibility and insert text at your cursor. Turn it on for dictation across apps."
                            )
                            OutlinedButton(
                                onClick = {
                                    startActivity(
                                        Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)
                                    )
                                }
                            ) {
                                Text(
                                    if (serviceEnabled) "3   Accessibility connected"
                                    else "3   Open accessibility settings"
                                )
                            }
                            Text(
                                "Open a text field with Gboard. Drag the green mic to move it. Tap to speak, then stop. VoiceFlow never sends messages."
                            )
                        }
                        1 -> if (!apiEditor) {
                            val saved = s.get()
                            Text("API setup", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "API keys are edited inside a protected screen that blocks screenshots and screen sharing. Because of this protection, the key editor is hidden in streamed previews and should be opened on a physical device."
                            )
                            Text(
                                "Free key: " +
                                    (if (saved.free.isNotBlank()) "Configured" else "Not set") +
                                    " · Paid fallback: " +
                                    (if (saved.paid.isNotBlank()) "Configured" else "Not set")
                            )
                            Button(
                                onClick = {
                                    v = s.get()
                                    notice = ""
                                    apiEditor = true
                                }
                            ) {
                                Text("Open protected key editor")
                            }
                            OutlinedButton(
                                onClick = {
                                    apiEditor = false
                                    page = 0
                                    notice = ""
                                }
                            ) {
                                Text("Go Home")
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    apiEditor = false
                                    notice = ""
                                }
                            ) {
                                Text("Back to API setup")
                            }
                            Text("Gemini projects", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Use separate projects. Check billing in Google AI Studio. Project labels here cannot verify billing status."
                            )
                            for (paid in listOf(false, true)) {
                                val label = if (paid) "Paid" else "Free"
                                val value = if (paid) v.paid else v.free
                                var show by remember { mutableStateOf(false) }
                                var confirm by remember { mutableStateOf(false) }
                                OutlinedTextField(
                                    value,
                                    {
                                        v =
                                            if (paid) v.copy(paid = it.trim())
                                            else v.copy(free = it.trim())
                                    },
                                    Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    label = { Text("$label API key") },
                                    visualTransformation =
                                        if (show) VisualTransformation.None
                                        else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        TextButton(onClick = { show = !show }) {
                                            Text(if (show) "Hide" else "Show")
                                        }
                                    },
                                )
                                val last = s.p.getLong("$label ok", 0)
                                Text(
                                    (if (s.p.contains(label.lowercase())) "Local override"
                                    else "Build default") +
                                        " · Last REST success " +
                                        if (last > 0) Date(last).toString() else "—",
                                    fontSize = 12.sp,
                                )
                                TextButton(
                                    enabled = value.isNotBlank(),
                                    onClick = {
                                        if (paid && !confirm) {
                                            confirm = true
                                            return@TextButton
                                        }
                                        confirm = false
                                        val model = v.batch
                                        scope.launch {
                                            notice = "Checking…"
                                            notice =
                                                withContext(Dispatchers.IO) {
                                                    runCatching {
                                                            require(
                                                                model.matches(
                                                                    Regex("[a-zA-Z0-9.-]+")
                                                                )
                                                            )
                                                            OkHttpClient.Builder()
                                                                .followRedirects(false)
                                                                .build()
                                                                .newCall(
                                                                    Request.Builder()
                                                                        .url("$api/models/$model")
                                                                        .header(
                                                                            "x-goog-api-key",
                                                                            value,
                                                                        )
                                                                        .build()
                                                                )
                                                                .execute()
                                                                .use {
                                                                    if (it.isSuccessful)
                                                                        "Model visible"
                                                                    else "HTTP " + it.code
                                                                }
                                                        }
                                                        .getOrDefault("Check key or network")
                                                }
                                        }
                                    },
                                ) {
                                    Text(
                                        if (confirm) "Confirm paid model lookup"
                                        else "Check $label batch model"
                                    )
                                }
                            }
                            Toggle("Automatic paid fallback", v.allow) { v = v.copy(allow = it) }
                            Text(
                                "Set a conservative estimate per paid attempt. Zero blocks paid inference. Local estimates cannot cap your Google bill."
                            )
                            Num("Paise per attempt", v.price, 100000) { v = v.copy(price = it) }
                            Num("Monthly limit in paise", v.cap, 10000000) { v = v.copy(cap = it) }
                            Toggle("Batch recovery", v.recover) { v = v.copy(recover = it) }
                            Field("Live model · empty for batch only", v.live) {
                                v = v.copy(live = it.trim())
                            }
                            Field("Batch model", v.batch) { v = v.copy(batch = it.trim()) }
                            Field("Formatting model", v.format) { v = v.copy(format = it.trim()) }
                            Num("Retries per REST route", v.retries, 2) { v = v.copy(retries = it) }
                            Num("REST timeout in seconds", v.timeout, 60) {
                                v = v.copy(timeout = it.coerceAtLeast(1))
                            }
                            TextButton(
                                onClick = {
                                    v = v.copy(free = "", paid = "", allow = false)
                                    save()
                                }
                            ) {
                                Text("Clear both keys")
                            }
                            TextButton(
                                onClick = {
                                    s.p
                                        .edit()
                                        .remove("free")
                                        .remove("paid")
                                        .putBoolean("allow", false)
                                        .apply()
                                    v = s.get()
                                    notice = "Keys restored"
                                }
                            ) {
                                Text("Restore build keys")
                            }
                        }
                        2 -> {
                            Text("Output language", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Auto preserves code-switching. English mode requests translation. Native keeps Gemini’s original transcript."
                            )
                            modes.forEach { mode ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(v.mode == mode, { v = v.copy(mode = mode) })
                                    Text(mode.replace('_', ' '))
                                }
                            }
                            Num("Recording limit in seconds", v.seconds, 120) {
                                v = v.copy(seconds = it.coerceAtLeast(1))
                            }
                            Toggle("Remove filler words", v.clean) { v = v.copy(clean = it) }
                            Toggle("Add punctuation", v.punctuate) { v = v.copy(punctuate = it) }
                            Text(
                                "These options apply to Roman and English output. Extra formatting may use another request."
                            )
                            Field("Formatting instructions", v.instructions) {
                                v = v.copy(instructions = it)
                            }
                            TextButton(onClick = { v = v.copy(instructions = prompt) }) {
                                Text("Restore instructions")
                            }
                            Text("Floating microphone", style = MaterialTheme.typography.titleLarge)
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
                        }
                        else -> {
                            Text("Last route   " + s.p.getString("route", "—"))
                            Text(
                                "Paid amounts are estimated reservations, including failed attempts."
                            )
                            for (period in s.periods()) {
                                Text(period, style = MaterialTheme.typography.titleLarge)
                                fun total(k: String) = s.p.getInt(period + k, 0)
                                for (name in
                                    listOf(
                                        "Sessions",
                                        "Successes",
                                        "Failures",
                                        "Audio seconds",
                                        "Free Live",
                                        "Free Batch",
                                        "Paid Live",
                                        "Paid Batch",
                                        "Free Format",
                                        "Paid Format",
                                        "Batch recoveries",
                                        "Paid paise",
                                        "Mean processing ms",
                                    )) {
                                    Row {
                                        Text(name, Modifier.weight(1f))
                                        Text(
                                            (if (name.startsWith("Mean"))
                                                    total("Processing ms") /
                                                        maxOf(1, total("Successes"))
                                                else total(name))
                                                .toString()
                                        )
                                    }
                                }
                            }
                            Text(
                                "Diagnostics • Android " +
                                    android.os.Build.VERSION.SDK_INT +
                                    " • " +
                                    message
                            )
                            Health.until
                                .filterValues { it > System.currentTimeMillis() }
                                .forEach { (k, t) -> Text("$k paused until " + Date(t)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Field(name: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(name) })
}

@Composable
fun Num(name: String, value: Int, max: Int, change: (Int) -> Unit) {
    var draft by remember { mutableStateOf(value.toString()) }
    Field("$name (≤ $max)", draft) {
        if (it.all(Char::isDigit)) {
            draft = it.take(8)
            change((draft.toIntOrNull() ?: 0).coerceAtMost(max))
        }
    }
}

@Composable
fun Toggle(name: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        Switch(value, change)
    }
}
