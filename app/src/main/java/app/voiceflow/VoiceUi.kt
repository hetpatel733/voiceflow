package app.voiceflow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView

/** A titled block of related content. */
@Composable
fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            content()
        }
    }
}

/** Secondary explanation under a title or a setting. */
@Composable
fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One choice out of a few. Same look as the language picker on the keyboard. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .padding(4.dp)
            .selectableGroup()
    ) {
        options.forEach { (option, label) ->
            val chosen = option == selected
            Box(
                Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(if (chosen) colors.primary else Color.Transparent)
                    .selectable(chosen, role = Role.RadioButton) { onSelect(option) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (chosen) colors.onPrimary else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun RecordingLanguagePicker(selected: DictationLanguage, onSelect: (DictationLanguage) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Recording language", style = MaterialTheme.typography.titleMedium)
        Segmented(DictationLanguage.entries.map { it to it.label }, selected, onSelect)
    }
}

@Composable
fun Wave(mode: WaveView.Mode, modifier: Modifier, gap: Dp = 0.dp) {
    val color = LocalContentColor.current.toArgb()
    val space = with(LocalDensity.current) { gap.toPx() }
    key(color) {
        AndroidView({ WaveView(it, color, space) }, modifier, update = { it.mode = mode })
    }
}

@Composable
fun VoiceFlowNavigation(page: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    NavigationBar(containerColor = colors.surface, windowInsets = WindowInsets(0)) {
        listOf(
                "Home" to R.drawable.nav_home,
                "Voice" to R.drawable.nav_voice,
                "Usage" to R.drawable.nav_usage,
            )
            .forEachIndexed { index, (label, icon) ->
                NavigationBarItem(
                    selected = index == page,
                    onClick = { onSelect(index) },
                    icon = { Icon(painterResource(icon), null) },
                    label = { Text(label) },
                    colors =
                        NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.onPrimary,
                            selectedTextColor = colors.onSurface,
                            indicatorColor = colors.primary,
                            unselectedIconColor = colors.onSurfaceVariant,
                            unselectedTextColor = colors.onSurfaceVariant,
                        ),
                )
            }
    }
}

@Composable
fun Field(name: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(name) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
    )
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

/** The whole row switches, so the target is easy to hit. */
@Composable
fun Toggle(name: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value, role = Role.Switch, onValueChange = change),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(value, null)
    }
}
