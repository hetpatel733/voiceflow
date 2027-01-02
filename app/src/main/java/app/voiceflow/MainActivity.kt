package app.voiceflow

import android.Manifest
import android.content.*
import android.os.Bundle
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
            enableEdgeToEdge()
            Session.dismiss = { finish() }
            setContent {
                VoiceFlowTheme { Surface(Modifier.fillMaxSize()) { RecordingScreen() } }
            }
            return
        }
        enableEdgeToEdge()
        refreshPermissions()
        val settings = Settings(this).apply { forgetGemini() }
        setContent { VoiceFlowTheme { Surface(Modifier.fillMaxSize()) { Root(settings) } } }
    }

    @Composable
    private fun RecordingScreen() {
        val status by Status.message.collectAsState()
        var elapsed by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(1000)
                elapsed++
            }
        }
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Text(status, style = MaterialTheme.typography.titleMedium)
            Text(
                DateUtils.formatElapsedTime(elapsed.toLong()),
                style = MaterialTheme.typography.displayLarge,
            )
            Spacer(Modifier.weight(1f))
            RecordButton("Stop", WaveView.Mode.LISTENING, enabled = true) {
                Session.recording = false
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { Session.clear() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Cancel")
            }
        }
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
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .systemBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Mark(56.dp)
            Text("Set up VoiceFlow", style = MaterialTheme.typography.displaySmall)
            Hint(Access.SETUP_INTRO)
            Group("1. Microphone · " + if (micAllowed) "Allowed" else "Required") {
                Hint(
                    "Used to record your voice when you tap dictate. The recording stays on your phone."
                )
                StepButton(
                    if (micAllowed) "Microphone allowed" else "Allow microphone",
                    micAllowed,
                    onRequestMic,
                )
            }
            Group("2. ${Access.STEP_NAME} · " + if (accessEnabled) "Enabled" else "Required") {
                Hint(Access.STEP_PURPOSE)
                Hint(Access.STEP_HELP)
                StepButton(
                    if (accessEnabled) Access.STEP_DONE else Access.STEP_ACTION,
                    accessEnabled,
                    onOpenAccess,
                )
            }
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Skip for now")
            }
        }
    }

    @Composable
    private fun StepButton(label: String, done: Boolean, onClick: () -> Unit) {
        Button(
            onClick = onClick,
            enabled = !done,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (done) {
                Icon(painterResource(R.drawable.done_mark), null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label)
        }
    }

    @Composable
    private fun Mark(size: Dp) {
        Surface(
            shape = RoundedCornerShape(size * 0.3f),
            color = MaterialTheme.colorScheme.primary,
        ) {
            Icon(painterResource(R.drawable.voiceflow_mark), null, Modifier.size(size))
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
                Mark(36.dp)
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
                    Row(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Voice", style = MaterialTheme.typography.headlineLarge)
                            if (notice.isNotEmpty()) Hint(notice)
                        }
                        Button(onClick = ::save, enabled = !saving) {
                            Text(if (saving) "Saving" else "Save")
                        }
                    }
                key(page) {
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (page) {
                            0 -> {
                                val idle = enabled && !Session.active && !retry && result.isEmpty()
                                val cardTitle =
                                    when {
                                        !enabled -> "Paused"
                                        !idle || message != "Ready" && allowed -> message
                                        !allowed -> "Microphone required"
                                        else -> "Ready to listen"
                                    }
                                val cardDetail =
                                    when {
                                        idle && !allowed -> "Allow microphone access to start recording."
                                        else -> v.language.output
                                    }
                                val ctaLabel =
                                    when {
                                        Session.active -> "Cancel"
                                        !allowed -> "Allow microphone"
                                        else -> "Record a note"
                                    }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(cardTitle, style = MaterialTheme.typography.displaySmall)
                                    Hint(cardDetail)
                                }
                                RecordButton(
                                    label = ctaLabel,
                                    mode =
                                        if (Session.active) WaveView.Mode.WRITING
                                        else WaveView.Mode.IDLE,
                                    enabled = enabled && !retry,
                                ) {
                                    when {
                                        Session.active -> Session.clear()
                                        !allowed -> onRequestMic()
                                        else -> Session.start(this@MainActivity)
                                    }
                                }
                                if (retry || result.isNotEmpty())
                                    Group(if (retry) "Recording kept" else "Transcript") {
                                        if (result.isNotEmpty())
                                            Text(result, style = MaterialTheme.typography.bodyLarge)
                                        Hint("Kept in memory for five minutes or until cleared.")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (result.isNotEmpty())
                                                Button(
                                                    onClick = {
                                                        getSystemService(
                                                                ClipboardManager::class.java
                                                            )
                                                            .setPrimaryClip(
                                                                ClipData.newPlainText(
                                                                    "Dictation",
                                                                    result,
                                                                )
                                                            )
                                                    }
                                                ) {
                                                    Text("Copy transcript")
                                                }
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
                                RecordingLanguagePicker(v.language, ::chooseLanguage)
                                if (!serviceEnabled)
                                    Group(Access.HOME_TITLE) {
                                        Hint(Access.HOME_HELP)
                                        OutlinedButton(
                                            onClick = { Access.open(this@MainActivity) }
                                        ) {
                                            Text(Access.STEP_ACTION)
                                        }
                                        Access.HomeExtras()
                                    }
                                else if (allowed) Group("In other apps") { Hint(Access.READY_HELP) }
                                Text(
                                    "VoiceFlow transcribes on your phone. It has no internet access, so recordings are not sent anywhere.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            1 -> {
                                RecordingLanguagePicker(v.language, ::chooseLanguage)
                                Group("Transcript") {
                                    Hint(
                                        "The transcript appears in English letters after you stop recording. These options apply on your phone."
                                    )
                                    Num("Recording limit in seconds", v.seconds, 120) {
                                        v = v.copy(seconds = it.coerceAtLeast(1))
                                    }
                                    Toggle("Remove filler words", v.clean) {
                                        v = v.copy(clean = it)
                                    }
                                    Toggle("Add punctuation", v.punctuate) {
                                        v = v.copy(punctuate = it)
                                    }
                                }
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

    @Composable
    private fun RecordButton(
        label: String,
        mode: WaveView.Mode,
        enabled: Boolean,
        onClick: () -> Unit,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Wave(
                    mode,
                    Modifier.fillMaxWidth().height(80.dp),
                    gap = 76.dp,
                )
                Surface(
                    onClick = onClick,
                    enabled = enabled,
                    modifier =
                        Modifier.size(120.dp).alpha(if (enabled) 1f else 0.38f).semantics {
                            contentDescription = label
                            role = Role.Button
                        },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(
                        painterResource(
                            if (mode == WaveView.Mode.IDLE) R.drawable.record_mark
                            else R.drawable.stop_mark
                        ),
                        null,
                        Modifier.padding(38.dp),
                    )
                }
            }
            // The button already carries this label for screen readers.
            Text(
                label,
                Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
