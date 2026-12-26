package app.doorstop.core

enum class Preset(val title: String, val summary: String) {
    FOOD("Food", "Blocked at home, 10 minute wait elsewhere. 2 shared passes a month."),
    SOCIAL("Social", "10 minute wait at home, 5 elsewhere. 3 short passes a day."),
    CUSTOM("Custom", "Start with a 10 minute wait everywhere and set the rest yourself.");

    fun create(pkg: String): Pair<AppRule, PassGroup> = when (this) {
        FOOD -> AppRule(
            pkg, PlaceRule(Rule.BLOCKED, 10), PlaceRule(Rule.WAIT, 10),
            unlockMin = 15, passMin = 15, passGroup = "Food", peeks = true,
        ) to PassGroup("Food", 2, Period.MONTH)
        SOCIAL -> own(pkg, PlaceRule(Rule.WAIT, 10), PlaceRule(Rule.WAIT, 5), 2, 3)
        CUSTOM -> own(pkg, PlaceRule(Rule.WAIT, 10), PlaceRule(Rule.WAIT, 10), 5, 1)
    }

    private fun own(pkg: String, home: PlaceRule, elsewhere: PlaceRule, passMin: Int, passes: Int): Pair<AppRule, PassGroup> {
        val id = PassGroup.ownId(pkg)
        return AppRule(pkg, home, elsewhere, 15, passMin, id, peeks = false) to PassGroup(id, passes, Period.DAY)
    }
}
