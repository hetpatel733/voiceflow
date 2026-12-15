package app.voiceflow

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

@Composable
fun ApiKeyManager(
    settings: Settings,
    keys: List<ApiCredential>,
    saving: Boolean,
    onSave: (List<ApiCredential>, (Boolean) -> Unit) -> Unit,
) {
    var editing by remember { mutableStateOf<ApiCredential?>(null) }
    var checking by remember { mutableStateOf<String?>(null) }
    var paidCheck by remember { mutableStateOf<ApiCredential?>(null) }
    var checkResult by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val secureDialog = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)

    fun check(credential: ApiCredential) {
        checking = credential.id
        checkResult = ""
        scope.launch {
            checkResult =
                withContext(Dispatchers.IO) {
                    runCatching {
                            val request =
                                Request.Builder()
                                    .url("$api/models/$BATCH_TRANSCRIBE_MODEL")
                                    .header("x-goog-api-key", credential.secret)
                                    .build()
                            lookupClient.newCall(request).execute().use {
                                if (it.isSuccessful) "Model accessible"
                                else "Key check returned HTTP ${it.code}"
                            }
                        }
                        .getOrDefault("Could not check the key. Check your connection.")
                }
            checking = null
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Gemini API keys", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        FilledTonalButton(
            enabled = !saving,
            onClick = { editing = ApiCredential(UUID.randomUUID().toString(), "", "", false) },
        ) {
            Text("+ Add API key")
        }
    }
    Text(
        "Enabled free keys are tried first in the order added. Failed keys pause for five minutes. Use separate Google projects for independent quotas.",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (keys.isEmpty()) Text("No API keys added yet.")
    keys
        .sortedBy { it.paid }
        .forEach { credential ->
            key(credential.id) {
                val until = settings.cooldown(credential.id)
                val paused = until > System.currentTimeMillis()
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(credential.name, style = MaterialTheme.typography.titleMedium)
                                val state =
                                    when {
                                        !credential.enabled -> "Disabled"
                                        paused ->
                                            "Paused until " +
                                                DateFormat.getTimeInstance(DateFormat.SHORT)
                                                    .format(Date(until))
                                        else -> "Enabled"
                                    }
                                Text(
                                    (if (credential.paid) "Paid" else "Free") + " · " + state,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Switch(
                                checked = credential.enabled,
                                enabled = !saving,
                                modifier =
                                    Modifier.semantics {
                                        contentDescription = "Enable " + credential.name
                                    },
                                onCheckedChange = { enabled ->
                                    onSave(
                                        keys.map {
                                            if (it.id == credential.id) it.copy(enabled = enabled)
                                            else it
                                        }
                                    ) {}
                                },
                            )
                        }
                        Row {
                            TextButton(enabled = !saving, onClick = { editing = credential }) {
                                Text("Edit")
                            }
                            TextButton(
                                enabled = checking == null && credential.enabled && !paused,
                                onClick = {
                                    if (credential.paid) paidCheck = credential
                                    else check(credential)
                                },
                            ) {
                                Text(if (checking == credential.id) "Checking…" else "Check key")
                            }
                        }
                    }
                }
            }
        }
    if (checkResult.isNotEmpty()) Text(checkResult)

    val draft = editing
    if (draft != null) {
        val existing = keys.firstOrNull { it.id == draft.id }
        key(draft.id) {
            var name by remember { mutableStateOf(draft.name) }
            var secret by remember { mutableStateOf(draft.secret) }
            var paid by remember { mutableStateOf(draft.paid) }
            val duplicate = keys.any { it.id != draft.id && it.secret == secret.trim() }
            AlertDialog(
                onDismissRequest = { if (!saving) editing = null },
                properties = secureDialog,
                title = { Text(if (existing == null) "Add API key" else "Edit API key") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!paid, { paid = false }, { Text("Free") }, enabled = !saving)
                            FilterChip(paid, { paid = true }, { Text("Paid") }, enabled = !saving)
                        }
                        OutlinedTextField(
                            name,
                            { name = it.take(60) },
                            singleLine = true,
                            label = { Text("Name (optional)") },
                            enabled = !saving,
                        )
                        OutlinedTextField(
                            secret,
                            { secret = it },
                            singleLine = true,
                            enabled = !saving,
                            label = { Text("Gemini API key") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions =
                                KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    autoCorrectEnabled = false,
                                ),
                            isError = duplicate,
                            supportingText =
                                if (duplicate) ({ Text("This key has already been added.") })
                                else null,
                        )
                    }
                },
                dismissButton = {
                    TextButton(enabled = !saving, onClick = { editing = null }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = !saving && secret.isNotBlank() && !duplicate,
                        onClick = {
                            val kind = if (paid) "Paid" else "Free"
                            val updated =
                                draft.copy(
                                    id =
                                        if (existing != null && secret.trim() != existing.secret)
                                            UUID.randomUUID().toString()
                                        else draft.id,
                                    name = name.trim().ifBlank { "$kind key ${keys.size + 1}" },
                                    secret = secret.trim(),
                                    paid = paid,
                                )
                            val list =
                                if (existing == null) keys + updated
                                else keys.map { if (it.id == draft.id) updated else it }
                            onSave(list) { if (it) editing = null }
                        },
                    ) {
                        Text(if (saving) "Saving…" else "Save key")
                    }
                },
            )
        }
    }
    paidCheck?.let { credential ->
        AlertDialog(
            onDismissRequest = { paidCheck = null },
            properties = secureDialog,
            title = { Text("Check paid key?") },
            text = { Text("VoiceFlow will check Gemini model access without sending any audio.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        paidCheck = null
                        check(credential)
                    }
                ) {
                    Text("Check key")
                }
            },
            dismissButton = { TextButton(onClick = { paidCheck = null }) { Text("Cancel") } },
        )
    }
}

private val lookupClient =
    OkHttpClient.Builder().followRedirects(false).callTimeout(12, TimeUnit.SECONDS).build()
