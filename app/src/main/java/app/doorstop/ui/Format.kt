package app.doorstop.ui

import app.doorstop.core.Change
import app.doorstop.core.GateState
import app.doorstop.core.PassGroup
import app.doorstop.core.Period
import app.doorstop.core.PlaceRule
import app.doorstop.core.Rule
import app.doorstop.core.RulesEngine
import app.doorstop.core.Setting

fun PlaceRule.text() = when (rule) {
    Rule.NO_LIMIT -> "No limit"
    Rule.WAIT -> "$waitMin min wait"
    Rule.BLOCKED -> "Blocked"
}

fun PassGroup.text() = "$max per ${if (period == Period.DAY) "day" else "month"}"

/** The group name people see. An app's own group has no name. */
fun PassGroup.title() = if (isOwn) "Own passes" else "$id group"

/** Rounded up, so a wait never shows 0:00 while it is still running. */
fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun Change.describe(state: GateState, label: (String) -> String): String = when (setting) {
    Setting.HOME_RULE -> "${label(target)} at home: ${RulesEngine.decodeRule(value).text()}"
    Setting.ELSEWHERE_RULE -> "${label(target)} elsewhere: ${RulesEngine.decodeRule(value).text()}"
    Setting.UNLOCK_LENGTH -> "${label(target)} opens for $value min after a wait"
    Setting.PASS_LENGTH -> "${label(target)} passes last $value min"
    Setting.PASS_GROUP -> {
        val (passes, id) = value.split('|', limit = 2)
        val group = state.groups[id] ?: RulesEngine.decodeGroup(id, passes)
        "${label(target)} uses ${group.title().replaceFirstChar { if (group.isOwn) it.lowercase() else "$it" }}, ${group.text()}"
    }
    Setting.PEEKS -> "${label(target)} tracking peeks: ${if (value.toBoolean()) "on" else "off"}"
    Setting.REMOVE_APP -> "Remove ${label(target)}"
    Setting.GROUP_PASSES -> {
        val group = RulesEngine.decodeGroup(target, value)
        val owner = if (group.isOwn) state.apps.values.find { it.passGroup == target }?.pkg?.let(label) ?: "App" else group.title()
        "$owner passes: ${group.text()}"
    }
    Setting.HOME_LOCATION -> "New home location, ${RulesEngine.decodeHome(value).radiusM} m radius"
}
