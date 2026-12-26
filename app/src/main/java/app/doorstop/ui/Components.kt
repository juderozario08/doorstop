package app.doorstop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.doorstop.core.Change
import app.doorstop.core.GateState
import app.doorstop.core.PendingChange
import app.doorstop.core.RulesEngine
import app.doorstop.repository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: (() -> Unit)? = null, bottom: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Scaffold(
        Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { if (onBack != null) TextButton(onBack) { Text("Back") } },
            )
        },
        bottomBar = bottom,
    ) { insets ->
        LazyColumn(
            Modifier.padding(insets).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
fun Section(text: String) = Text(
    text,
    Modifier.padding(top = 16.dp, bottom = 2.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

@Composable
fun Note(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Panel(highlight: Boolean = false, content: @Composable ColumnScope.() -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.run { if (highlight) tertiaryContainer else surfaceContainer },
        contentColor = MaterialTheme.colorScheme.run { if (highlight) onTertiaryContainer else onSurface },
    ),
) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), content = content) }

@Composable
fun AppRow(pkg: String, label: String, detail: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    AppIcon(pkg)
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        detail?.let { Note(it) }
    }
}

@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, text) ->
            SegmentedButton(
                selected = value == selected, onClick = { onSelect(value) }, enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(i, options.size), icon = {},
            ) { Text(text, maxLines = 1) }
        }
    }

@Composable
fun NumberRow(label: String, unit: String, value: String, valid: Boolean, enabled: Boolean = true, onChange: (String) -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(label, Modifier.weight(1f))
    OutlinedTextField(
        value, { text -> onChange(text.filter(Char::isDigit).take(4)) }, Modifier.width(124.dp),
        enabled = enabled, isError = !valid, singleLine = true, suffix = { Text(unit) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
fun SwitchRow(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(label)
        Note(detail)
    }
    Switch(checked, onCheckedChange = null)
}

/** Queued changes with their time left. */
@Composable
fun PendingPanel(state: GateState, pending: List<PendingChange>, label: (String) -> String, onCancel: (Change) -> Unit) {
    val now = androidx.compose.ui.platform.LocalContext.current.repository.now()
    Panel(highlight = true) {
        pending.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.change.describe(state, label))
                    Text("Takes effect ${inAbout(RulesEngine.timeLeft(p, now))}", style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ onCancel(p.change) }) { Text("Cancel") }
            }
        }
    }
}

private fun inAbout(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) + 59_999) / 60_000
    val time = java.time.LocalDateTime.now().plusMinutes(minutes)
        .format(java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm"))
    return "$time (in ${minutes / 60} h ${minutes % 60} min)"
}

@Composable
fun AppRowStatic(pkg: String, label: String, detail: String) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    AppIcon(pkg)
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Note(detail)
    }
}
