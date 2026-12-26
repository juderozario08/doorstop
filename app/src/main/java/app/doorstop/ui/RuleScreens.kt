package app.doorstop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import app.doorstop.core.AppRule
import app.doorstop.core.Change
import app.doorstop.core.GateState
import app.doorstop.core.PassGroup
import app.doorstop.core.Period
import app.doorstop.core.PlaceRule
import app.doorstop.core.Preset
import app.doorstop.core.Rule
import app.doorstop.core.RulesEngine
import app.doorstop.core.Setting
import app.doorstop.repository

/** What is typed into the form. Numbers stay as text until they are valid. */
private data class Draft(
    val pkg: String,
    val homeRule: Rule, val homeWait: String,
    val awayRule: Rule, val awayWait: String,
    val unlock: String, val passLength: String, val passes: String,
    val period: Period, val group: String, val peeks: Boolean,
) {
    constructor(app: AppRule, group: PassGroup) : this(
        app.pkg, app.home.rule, "${app.home.waitMin}", app.elsewhere.rule, "${app.elsewhere.waitMin}",
        "${app.unlockMin}", "${app.passMin}", "${group.max}", group.period, group.id, app.peeks,
    )

    fun build(): Pair<AppRule, PassGroup>? {
        val app = AppRule(
            pkg,
            PlaceRule(homeRule, minutes(homeWait) ?: return null),
            PlaceRule(awayRule, minutes(awayWait) ?: return null),
            minutes(unlock) ?: return null, minutes(passLength) ?: return null, group.trim(), peeks,
        )
        if (app.passGroup.isEmpty()) return null
        return app to PassGroup(app.passGroup, count(passes) ?: return null, period)
    }
}

private fun minutes(text: String) = text.toIntOrNull()?.takeIf { it in 1..1440 }
private fun count(text: String) = text.toIntOrNull()?.takeIf { it in 0..999 }

@Composable
fun AddScreen(state: GateState, pkg: String, onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val label = remember(pkg) { context.appLabel(pkg) }
    fun draftFor(preset: Preset): Draft {
        val (app, group) = preset.create(pkg)
        return Draft(app, state.groups[group.id] ?: group)
    }
    var preset by remember { mutableStateOf(Preset.SOCIAL) }
    var draft by remember { mutableStateOf(draftFor(preset)) }
    val built = draft.build()

    Page("Add $label", onBack, bottom = {
        SaveBar("Loosening these rules later takes 24 hours.", "Add $label", built != null) {
            built?.let { (app, group) -> context.repository.addApp(app, group) }
            onDone()
        }
    }) {
        item { Section("Start from") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(Preset.entries.map { it to it.title }, preset) { preset = it; draft = draftFor(it) }
                Note(preset.summary)
            }
        }
        ruleForm(state, draft, currentGroup = null) { draft = it }
    }
}

@Composable
fun EditScreen(state: GateState, app: AppRule, onBack: () -> Unit) {
    val context = LocalContext.current
    val label = remember(app.pkg) { context.appLabel(app.pkg) }
    val group = state.groups[app.passGroup] ?: PassGroup(app.passGroup, 0, Period.DAY)
    var draft by remember(app, group) { mutableStateOf(Draft(app, group)) }
    var removing by remember { mutableStateOf(false) }
    val built = draft.build()
    val changes = built?.let { (newApp, newGroup) -> changes(app, group, newApp, newGroup) }.orEmpty()
    val (later, now) = changes.partition { RulesEngine.isLooser(state, it) }
    val summary = when {
        built == null -> "Fix the highlighted numbers. Minutes go from 1 to 1440."
        changes.isEmpty() -> "Stricter changes apply right away. Looser ones take 24 hours."
        else -> listOfNotNull(
            now.takeIf { it.isNotEmpty() }?.let { list -> "Right away: " + list.joinToString("; ") { it.describe(state) { label } } },
            later.takeIf { it.isNotEmpty() }?.let { list -> "In 24 hours: " + list.joinToString("; ") { it.describe(state) { label } } },
        ).joinToString("\n")
    }

    Page(label, onBack, bottom = {
        SaveBar(summary, "Save", changes.isNotEmpty()) {
            context.repository.submit(changes)
            // Queued values are listed above, so the form goes back to what is in force.
            context.repository.state.value.let { s ->
                s.apps[app.pkg]?.let { a -> s.groups[a.passGroup]?.let { draft = Draft(a, it) } }
            }
        }
    }) {
        val pending = state.pending.filter { it.change.target == app.pkg || it.change.target == app.passGroup }
        if (pending.isNotEmpty()) item { PendingPanel(state, pending, context::appLabel, context.repository::cancel) }
        ruleForm(state, draft, currentGroup = group.id) { draft = it }
        item {
            TextButton({ removing = true }, Modifier.fillMaxWidth(), enabled = pending.none { it.change.setting == Setting.REMOVE_APP }) {
                Text("Remove $label")
            }
        }
    }

    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove $label?") },
        text = { Text("Its gate stays on for another 24 hours. You can cancel at any time before then.") },
        confirmButton = {
            TextButton({
                removing = false
                context.repository.submit(listOf(Change(Setting.REMOVE_APP, app.pkg)))
            }) { Text("Remove in 24 hours") }
        },
        dismissButton = { TextButton({ removing = false }) { Text("Keep it") } },
    )
}

private fun changes(old: AppRule, oldGroup: PassGroup, new: AppRule, newGroup: PassGroup) = buildList {
    if (new.home != old.home) add(Change(Setting.HOME_RULE, old.pkg, RulesEngine.encode(new.home)))
    if (new.elsewhere != old.elsewhere) add(Change(Setting.ELSEWHERE_RULE, old.pkg, RulesEngine.encode(new.elsewhere)))
    if (new.unlockMin != old.unlockMin) add(Change(Setting.UNLOCK_LENGTH, old.pkg, "${new.unlockMin}"))
    if (new.passMin != old.passMin) add(Change(Setting.PASS_LENGTH, old.pkg, "${new.passMin}"))
    if (new.peeks != old.peeks) add(Change(Setting.PEEKS, old.pkg, "${new.peeks}"))
    if (newGroup.id != oldGroup.id) add(Change(Setting.PASS_GROUP, old.pkg, RulesEngine.encodeWithId(newGroup)))
    else if (newGroup != oldGroup) add(Change(Setting.GROUP_PASSES, oldGroup.id, RulesEngine.encode(newGroup)))
}

@Composable
private fun SaveBar(note: String, action: String, enabled: Boolean, onSave: () -> Unit) = Surface(tonalElevation = 2.dp) {
    Column(Modifier.navigationBarsPadding().padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp)) {
        Note(note)
        Button(onSave, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled) { Text(action) }
    }
}

/** [currentGroup] is the group the app already belongs to, or null while adding it. */
private fun LazyListScope.ruleForm(state: GateState, d: Draft, currentGroup: String?, onChange: (Draft) -> Unit) {
    item { Section("At home") }
    item { PlaceForm(d.homeRule, d.homeWait, { onChange(d.copy(homeRule = it)) }, { onChange(d.copy(homeWait = it)) }) }
    item { Section("Anywhere else") }
    item { PlaceForm(d.awayRule, d.awayWait, { onChange(d.copy(awayRule = it)) }, { onChange(d.copy(awayWait = it)) }) }
    item { Section("After a wait") }
    item { Panel { NumberRow("App opens for", "min", d.unlock, minutes(d.unlock) != null) { onChange(d.copy(unlock = it)) } } }
    item { Section("Passes") }
    item { PassForm(state, d, currentGroup, onChange) }
    item { Section("Tracking") }
    item {
        Panel {
            SwitchRow("Tracking peeks", "For 90 minutes after an unlock ends, open the app for 2 minutes at a time.", d.peeks) {
                onChange(d.copy(peeks = it))
            }
        }
    }
}

@Composable
private fun PlaceForm(rule: Rule, wait: String, onRule: (Rule) -> Unit, onWait: (String) -> Unit) = Panel {
    Choice(listOf(Rule.BLOCKED to "Blocked", Rule.WAIT to "Wait", Rule.NO_LIMIT to "No limit"), rule, onSelect = onRule)
    if (rule == Rule.WAIT) NumberRow("Wait length", "min", wait, minutes(wait) != null, onChange = onWait)
}

@Composable
private fun PassForm(state: GateState, d: Draft, currentGroup: String?, onChange: (Draft) -> Unit) = Panel {
    val ownId = PassGroup.ownId(d.pkg)
    val shared = state.groups.values.filterNot { it.isOwn }
    // A shared group's limit belongs to all its apps, so it can only be edited from an app already in it.
    val locked = d.group in state.groups && d.group != ownId && d.group != currentGroup
    var naming by remember { mutableStateOf(false) }

    Column {
        GroupOption("Only for this app", d.group == ownId) { onChange(d.copy(group = ownId)) }
        val names = (shared.map { it.id } + listOf(d.group, currentGroup)).filterNotNull().distinct() - ownId
        names.forEach { id ->
            GroupOption("Shared: $id", d.group == id) {
                val group = state.groups[id]
                onChange(if (group == null) d.copy(group = id) else d.copy(group = id, passes = "${group.max}", period = group.period))
            }
        }
        TextButton({ naming = true }) { Text("New shared group") }
    }
    NumberRow("Passes", "", d.passes, count(d.passes) != null, enabled = !locked) { onChange(d.copy(passes = it)) }
    Choice(listOf(Period.DAY to "Per day", Period.MONTH to "Per month"), d.period, enabled = !locked) { onChange(d.copy(period = it)) }
    if (locked) Note("This limit is shared. Edit it from an app that is already in the group.")
    else if (d.group != ownId) Note("Every app in this group draws from the same passes.")
    NumberRow("A pass lasts", "min", d.passLength, minutes(d.passLength) != null) { onChange(d.copy(passLength = it)) }

    if (naming) {
        var name by remember { mutableStateOf("") }
        val clean = name.trim()
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("New shared group") },
            text = { OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = {
                TextButton(
                    { naming = false; onChange(d.copy(group = clean)) },
                    enabled = clean.isNotEmpty() && !clean.startsWith("app:") && clean !in state.groups,
                ) { Text("Create") }
            },
            dismissButton = { TextButton({ naming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GroupOption(text: String, selected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    RadioButton(selected, onClick = null)
    Text(text)
}
