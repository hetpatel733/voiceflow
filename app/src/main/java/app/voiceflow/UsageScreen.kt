package app.voiceflow

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

private data class Metric(val label: String, val value: String)

@Composable
fun UsageScreen(settings: Settings, status: String) {
    var monthly by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    val period = settings.periods()[if (monthly) 1 else 0]
    val prefs = settings.p
    fun total(metric: String): Int = prefs.getInt(period + metric, 0)
    val sessions = total("Sessions")
    val successes = total("Successes")
    val failures = total("Failures")
    val attempts = successes.toLong() + failures
    val seconds = total("Audio seconds")
    val minutes = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 } }
    val metrics =
        listOf(
            Metric("Dictations", sessions.toString()),
            Metric(
                "Success rate",
                if (attempts == 0L) "\u2014" else "${(100L * successes + attempts / 2) / attempts}%",
            ),
            Metric(
                "Audio minutes",
                if (seconds in 1..5) "< " + minutes.format(0.1) else minutes.format(seconds / 60.0),
            ),
            Metric(
                "Avg. processing",
                if (successes <= 0) "\u2014" else "${total("Processing ms") / successes} ms",
            ),
        )
    Text("Usage", style = MaterialTheme.typography.headlineLarge)
    Segmented(listOf(false to "Today", true to "This month"), monthly) { monthly = it }
    if (LocalDensity.current.fontScale >= 1.35f) {
        metrics.forEach { MetricCard(it, Modifier.fillMaxWidth()) }
    } else {
        for (pair in metrics.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { MetricCard(it, Modifier.weight(1f)) }
            }
        }
    }
    TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
        Text(if (showDiagnostics) "Hide diagnostics" else "Diagnostics")
    }
    if (showDiagnostics) {
        Group("Dictation diagnostics") {
            Hint("Success rate covers completed attempts, including retries.")
            Diagnostic("Successful", successes.toString())
            Diagnostic("Failed", failures.toString())
            Diagnostic("Android API", android.os.Build.VERSION.SDK_INT.toString())
            Diagnostic("Status", status)
        }
    }
}

@Composable
private fun MetricCard(metric: Metric, modifier: Modifier) {
    Surface(
        modifier.heightIn(min = 124.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                metric.label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(metric.value, style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun Diagnostic(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
