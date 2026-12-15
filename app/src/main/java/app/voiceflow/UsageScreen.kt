package app.voiceflow

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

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
    val paid = total("Paid paise")
    val currency = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")) }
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
            Metric("Est. paid spend", currency.format(paid / 100.0)),
        )
    Text("Usage", style = MaterialTheme.typography.headlineMedium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!monthly, { monthly = false }, SegmentedButtonDefaults.itemShape(0, 2)) {
            Text("Today")
        }
        SegmentedButton(monthly, { monthly = true }, SegmentedButtonDefaults.itemShape(1, 2)) {
            Text("This month")
        }
    }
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
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Dictation diagnostics", style = MaterialTheme.typography.titleMedium)
                Text("Success rate covers completed attempts, including retries.")
                Text("Paid estimates include reserved request costs, even when an attempt fails.")
                Diagnostic("Successful", successes.toString())
                Diagnostic("Failed", failures.toString())
                Diagnostic("Free requests", total("Free Batch").toString())
                Diagnostic("Paid requests", total("Paid Batch").toString())
                Diagnostic(
                    "Avg. processing",
                    if (successes <= 0) "\u2014" else "${total("Processing ms") / successes} ms",
                )
                Diagnostic("Last route", prefs.getString("route", "\u2014") ?: "\u2014")
                Diagnostic("Android API", android.os.Build.VERSION.SDK_INT.toString())
                Diagnostic("Status", status)
                Health.blockedUntil()
                    .filterValues { it > System.currentTimeMillis() }
                    .forEach { (route, time) -> Diagnostic(route, "Paused until " + Date(time)) }
            }
        }
    }
}

@Composable
private fun MetricCard(metric: Metric, modifier: Modifier) {
    Card(
        modifier = modifier.heightIn(min = 114.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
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
