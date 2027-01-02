package app.voiceflow

import android.Manifest
import android.content.*
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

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
    private var accessEnabled by mutableStateOf(false)

    private fun refreshPermissions() {
        allowed =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        accessEnabled = Access.isEnabled(this)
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
        enableEdgeToEdge()
        refreshPermissions()
        val settings = Settings(this).apply { forgetGemini() }
        setContent { VoiceFlowTheme { Surface(Modifier.fillMaxSize()) { Root(settings) } } }
    }

    @Composable
    fun Root(s: Settings) {
        val serviceConnected by Status.service.collectAsState()
        val serviceEnabled = serviceConnected || accessEnabled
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
                accessEnabled = serviceEnabled,
                onRequestMic = { requestMic.launch(Manifest.permission.RECORD_AUDIO) },
                onOpenAccess = { Access.open(this@MainActivity) },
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
        accessEnabled: Boolean,
        onRequestMic: () -> Unit,
        onOpenAccess: () -> Unit,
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
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("Set up VoiceFlow", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        Access.SETUP_INTRO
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
                                "Used to record your voice when you tap dictate. The recording stays on your phone."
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
                                "2. ${Access.STEP_NAME} · " +
                                    if (accessEnabled) "Enabled" else "Required",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(Access.STEP_PURPOSE)
                            Text(Access.STEP_HELP, fontSize = 13.sp)
                            Button(onClick = onOpenAccess, enabled = !accessEnabled) {
                                Text(if (accessEnabled) Access.STEP_DONE else Access.STEP_ACTION)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onSkip) { Text("Skip for now") }
                    }
                }
            }
        }
    }

    @Composable
    fun Dashboard(s: Settings, serviceEnabled: Boolean, onRequestMic: () -> Unit) {
        var page by remember { mutableIntStateOf(0) }
        var v by remember { mutableStateOf(s.get()) }
        var saving by remember { mutableStateOf(false) }
        var enabled by remember { mutableStateOf(s.p.getBoolean("enabled", true)) }
        val message by Status.message.collectAsState()
        val result by Status.result.collectAsState()
        val retry by Status.retry.collectAsState()
        var notice by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val protect = page == 0 && result.isNotEmpty()
        SideEffect {
            val flag = WindowManager.LayoutParams.FLAG_SECURE
            val secure = window.attributes.flags and flag != 0
            if (protect && !secure) window.addFlags(flag)
            if (!protect && secure) window.clearFlags(flag)
        }
        fun chooseLanguage(language: DictationLanguage) {
            s.selectLanguage(language)
            v = v.copy(language = language)
        }

        fun save() {
            if (saving) return
            saving = true
            val draft = v
            scope.launch {
                val success =
                    withContext(Dispatchers.IO) {
                        runCatching { s.save(draft) }.getOrDefault(false)
                    }
                if (success) {
                    notice = "Settings saved"
                } else notice = "Could not save"
                saving = false
            }
        }

        fun selectPage(index: Int) {
            page = index
            notice = ""
        }

        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        painterResource(R.drawable.voiceflow_mark),
                        null,
                        Modifier.padding(9.dp).size(23.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text("VoiceFlow", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (Access.PAUSABLE) Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        s.p.edit().putBoolean("enabled", it).apply()
                        if (!it) Session.clear()
                        Status.disable?.invoke()
                    },
                    modifier = Modifier.semantics { contentDescription = "Enable dictation" },
                )
            }

            Column(Modifier.weight(1f).padding(horizontal = 20.dp)) {
                if (page == 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(notice, Modifier.weight(1f))
                        Button(onClick = ::save, enabled = !saving) {
                            Text(if (saving) "Saving" else "Save")
                        }
                    }
                key(page) {
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (page) {
                            0 -> {
                                val idle = enabled && !Session.active && !retry && result.isEmpty()
                                val cardTitle =
                                    when {
                                        !enabled -> "Paused"
                                        !idle -> message
                                        !allowed -> "Microphone required"
                                        else -> message
                                    }
                                val cardDetail =
                                    when {
                                        !idle -> null
                                        !allowed -> "Allow microphone access to start recording."
                                        else -> null
                                    }
                                val ctaLabel =
                                    when {
                                        Session.active -> "Cancel"
                                        !allowed -> "Allow microphone"
                                        else -> "Record a note"
                                    }
                                Text("Dictation", style = MaterialTheme.typography.headlineLarge)
                                RecordingLanguagePicker(v.language, ::chooseLanguage)
                                Card(
                                    colors =
                                        CardDefaults.cardColors(
                                            containerColor =
                                                MaterialTheme.colorScheme.primaryContainer
                                        ),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                ) {
                                    Column(
                                        Modifier.padding(22.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(
                                            v.language.output,
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(
                                            cardTitle,
                                            style = MaterialTheme.typography.headlineMedium,
                                        )
                                        if (cardDetail != null)
                                            Text(
                                                cardDetail,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                        Button(
                                            onClick = {
                                                when {
                                                    Session.active -> Session.clear()
                                                    !allowed -> onRequestMic()
                                                    else -> Session.start(this@MainActivity)
                                                }
                                            },
                                            enabled = enabled && !retry,
                                        ) {
                                            if (idle && allowed) {
                                                Icon(
                                                    painterResource(R.drawable.record_mark),
                                                    null,
                                                    Modifier.size(18.dp),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                            }
                                            Text(ctaLabel)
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
                                        TextButton(onClick = { Session.clear() }) {
                                            Text("Discard")
                                        }
                                    }
                                }
                                if (!serviceEnabled) {
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(
                                            Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                Access.HOME_TITLE,
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Text(Access.HOME_HELP)
                                            TextButton(
                                                onClick = { Access.open(this@MainActivity) }
                                            ) {
                                                Text(Access.STEP_ACTION)
                                            }
                                            Access.HomeExtras()
                                        }
                                    }
                                } else if (allowed) {
                                    Text(
                                        Access.READY_HELP,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    "VoiceFlow transcribes on your phone. It has no internet access, so recordings are not sent anywhere.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            1 -> {
                                RecordingLanguagePicker(v.language, ::chooseLanguage)
                                Text(
                                    "The transcript appears in English letters after you stop recording."
                                )
                                Num("Recording limit in seconds", v.seconds, 120) {
                                    v = v.copy(seconds = it.coerceAtLeast(1))
                                }
                                Toggle("Remove filler words", v.clean) { v = v.copy(clean = it) }
                                Toggle("Add punctuation", v.punctuate) {
                                    v = v.copy(punctuate = it)
                                }
                                Text("These options apply on your phone.")
                                Access.VoiceSettings(s)
                            }
                            else -> UsageScreen(s, message)
                        }
                    }
                }
            }
            if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                VoiceFlowNavigation(page, ::selectPage)
            }
        }
    }
}

@Composable
private fun VoiceFlowNavigation(page: Int, onSelect: (Int) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(vertical = 8.dp)) {
            listOf(
                    0 to ("Home" to R.drawable.nav_home),
                    1 to ("Voice" to R.drawable.nav_voice),
                    2 to ("Usage" to R.drawable.nav_usage),
                )
                .forEach { (index, item) ->
                    val selected = index == page
                    val tint =
                        if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        Modifier.weight(1f)
                            .heightIn(min = 58.dp)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onSelect(index) },
                            )
                            .padding(vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color =
                                if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else Color.Transparent,
                        ) {
                            Icon(
                                painterResource(item.second),
                                contentDescription = null,
                                modifier =
                                    Modifier.padding(horizontal = 17.dp, vertical = 4.dp)
                                        .size(22.dp),
                                tint = tint,
                            )
                        }
                        Text(item.first, color = tint, style = MaterialTheme.typography.labelMedium)
                    }
                }
        }
    }
}

@Composable
private fun RecordingLanguagePicker(
    selected: DictationLanguage,
    onSelect: (DictationLanguage) -> Unit,
) {
    Column {
        Text("Recording language", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DictationLanguage.entries.forEach { language ->
                FilterChip(
                    selected = selected == language,
                    onClick = { onSelect(language) },
                    label = { Text(language.label) },
                )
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
