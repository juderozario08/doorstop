package app.doorstop.core

import app.doorstop.core.Decision.Gate
import app.doorstop.core.Decision.NeedPlace
import app.doorstop.core.Decision.Status
import app.doorstop.core.RulesEngine.MINUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RulesEngineTest {
    private val day = LocalDate.of(2026, 3, 10)
    private val t0 = 1_000 * MINUTE

    private fun at(min: Long, boot: Int = 1, date: LocalDate = day, wall: Long = min * MINUTE) =
        Now(t0 + min * MINUTE, boot, wall, date)

    private fun add(s: GateState, pkg: String, preset: Preset) =
        preset.create(pkg).let { (app, group) -> RulesEngine.addApp(s, app, group) }

    /** The defaults leave apps open away from home, so these tests set waits there to cover that path too. */
    private val defaults = GateState()
        .let { add(it, "food1", Preset.FOOD) }
        .let { add(it, "food2", Preset.FOOD) }
        .let { add(it, "social", Preset.SOCIAL) }
    private val base = defaults.copy(
        apps = defaults.apps.mapValues { (pkg, app) ->
            app.copy(elsewhere = PlaceRule(Rule.WAIT, if (pkg == "social") 5 else 10))
        },
    )

    private fun home(min: Long) = PlaceFix(Place.HOME, t0 + min * MINUTE)
    private fun away(min: Long) = PlaceFix(Place.ELSEWHERE, t0 + min * MINUTE)
    private fun GateState.waiting(pkg: String, min: Long = 0) = copy(waits = waits + (pkg to Wait(pkg, t0 + min * MINUTE, 1)))
    private fun GateState.used(pkg: String, date: LocalDate = day): GateState {
        val g = apps.getValue(pkg).passGroup
        return copy(uses = uses + PassUse(g, pkg, RulesEngine.passUseDay(this, g, date)))
    }
    private fun GateState.unlocked(pkg: String, from: Long, to: Long) = copy(
        unlocks = unlocks + (pkg to Unlock(pkg, false, UnlockType.WAIT, t0 + from * MINUTE, t0 + to * MINUTE, 1)),
    )
    private fun gate(s: GateState, pkg: String, fix: PlaceFix?, now: Now) = RulesEngine.decide(s, pkg, fix, now) as Gate

    @Test fun ungatedAppsAreOpen() = assertEquals(Decision.Open, RulesEngine.decide(base, "other", null, at(0)))

    @Test fun locationIsNeededOnlyWhenRulesDiffer() {
        assertTrue(RulesEngine.decide(base, "food1", null, at(0)) is NeedPlace)
        val (custom, group) = Preset.CUSTOM.create("same")
        val same = RulesEngine.addApp(base, custom.copy(elsewhere = custom.home), group)
        assertEquals(Status.START_WAIT, gate(same, "same", null, at(0)).status)
    }

    @Test fun presetsGateOnlyAtHome() {
        for (preset in Preset.entries) {
            val s = add(GateState(), "app", preset)
            assertEquals(Decision.NoLimitHere, RulesEngine.decide(s, "app", away(0), at(0)))
            assertTrue(RulesEngine.decide(s, "app", home(0), at(0)) is Gate)
        }
    }

    @Test fun blockedAtHomeEvenWithAFinishedWait() {
        assertEquals(Status.BLOCKED, gate(base, "food1", home(0), at(0)).status)
        assertEquals(Status.BLOCKED, gate(base.waiting("food1"), "food1", home(11), at(11)).status)
    }

    @Test fun waitElsewhereTakesTenMinutesThenExpires() {
        val s = base.waiting("food1")
        assertEquals(Status.WAITING, gate(s, "food1", away(0), at(9)).status)
        assertEquals(Status.READY, gate(s, "food1", away(10), at(10)).status)
        assertEquals(Status.READY, gate(s, "food1", away(10), at(19)).status)
        assertEquals(Status.START_WAIT, gate(s, "food1", away(10), at(20)).status)
    }

    @Test fun placeIsCheckedAgainWhenTheWaitFinishes() {
        val d = RulesEngine.decide(base.waiting("food1"), "food1", away(9), at(10))
        assertEquals(NeedPlace(t0 + 10 * MINUTE), d)
    }

    @Test fun socialWaitDependsOnPlace() {
        val s = base.waiting("social")
        assertEquals(Status.READY, gate(s, "social", away(5), at(5)).status)
        assertEquals(Status.WAITING, gate(s, "social", home(5), at(5)).status)
        assertEquals(Status.READY, gate(s, "social", home(10), at(10)).status)
    }

    @Test fun rebootClearsWaitsAndUnlocks() {
        assertEquals(Status.START_WAIT, gate(base.waiting("food1"), "food1", away(5), at(5, boot = 2)).status)
        val s = base.unlocked("food1", 0, 15)
        assertTrue(RulesEngine.isOpen(s, "food1", at(5)))
        assertFalse(RulesEngine.isOpen(s, "food1", at(5, boot = 2)))
    }

    @Test fun wallClockDoesNotShortenAWait() {
        val s = base.waiting("food1")
        assertEquals(Status.WAITING, gate(s, "food1", away(0), at(1, wall = 999 * 24 * 60 * MINUTE)).status)
    }

    @Test fun unlockCoversOnlyItsOwnAppAndEnds() {
        val s = base.unlocked("food1", 0, 15)
        assertTrue(RulesEngine.isOpen(s, "food1", at(14)))
        assertFalse(RulesEngine.isOpen(s, "food1", at(15)))
        assertFalse(RulesEngine.isOpen(s, "food2", at(1)))
    }

    @Test fun peeksLastNinetyMinutesAfterTheUnlock() {
        val s = base.unlocked("food1", 0, 15).unlocked("social", 0, 15)
        assertEquals(t0 + 105 * MINUTE, gate(s, "food1", home(20), at(20)).peekUntil)
        assertNull(gate(s, "food1", home(105), at(105)).peekUntil)
        assertNull(gate(s, "social", home(20), at(20)).peekUntil)
    }

    @Test fun passesAreSharedAndReset() {
        val s = base.used("food1").used("food2")
        assertEquals(0, RulesEngine.passesLeft(s, "Food", day))
        assertEquals(0, RulesEngine.passesLeft(s, "Food", LocalDate.of(2026, 3, 31)))
        assertEquals(2, RulesEngine.passesLeft(s, "Food", LocalDate.of(2026, 4, 1)))
        assertEquals(3, RulesEngine.passesLeft(s, PassGroup.ownId("social"), day))
        val t = base.used("social")
        assertEquals(2, RulesEngine.passesLeft(t, PassGroup.ownId("social"), day))
        assertEquals(3, RulesEngine.passesLeft(t, PassGroup.ownId("social"), day.plusDays(1)))
    }

    @Test fun movingTheDateBackDoesNotResetPasses() {
        val s = base.used("food1").used("food1")
        assertEquals(0, RulesEngine.passesLeft(s, "Food", LocalDate.of(2026, 2, 1)))
        val oneLeft = base.used("food1")
        assertEquals(0, RulesEngine.passesLeft(oneLeft.used("food1", LocalDate.of(2026, 2, 1)), "Food", day))
    }

    @Test fun tighteningIsImmediateAndLooseningTakesADay() {
        val tighter = Change(Setting.ELSEWHERE_RULE, "food1", RulesEngine.encode(PlaceRule(Rule.WAIT, 20)))
        assertEquals(20, RulesEngine.submit(base, tighter, at(0)).apps.getValue("food1").elsewhere.waitMin)

        val looser = Change(Setting.HOME_RULE, "food1", RulesEngine.encode(PlaceRule(Rule.WAIT, 60)))
        val s = RulesEngine.submit(base, looser, at(0))
        assertEquals(Rule.BLOCKED, s.apps.getValue("food1").home.rule)
        assertEquals(s, RulesEngine.applyDue(s, at(24 * 60 - 1)))
        val done = RulesEngine.applyDue(s, at(24 * 60))
        assertEquals(PlaceRule(Rule.WAIT, 60), done.apps.getValue("food1").home)
        assertTrue(done.pending.isEmpty())
        assertEquals(base, RulesEngine.cancel(s, looser))
    }

    @Test fun movingTheClockForwardDoesNotSkipTheDelay() {
        val s = RulesEngine.submit(base, Change(Setting.REMOVE_APP, "food1"), at(0))
        assertEquals(s, RulesEngine.applyDue(s, at(1, wall = 48 * 60 * MINUTE)))
        assertFalse("food1" in RulesEngine.applyDue(s, at(24 * 60)).apps)
    }

    @Test fun looserAndTighterForEverySetting() {
        fun looser(setting: Setting, target: String, value: String) =
            RulesEngine.isLooser(base, Change(setting, target, value))
        assertTrue(looser(Setting.UNLOCK_LENGTH, "food1", "16"))
        assertFalse(looser(Setting.UNLOCK_LENGTH, "food1", "14"))
        assertTrue(looser(Setting.PASS_LENGTH, "food1", "16"))
        assertFalse(looser(Setting.PASS_LENGTH, "food1", "14"))
        assertTrue(looser(Setting.PEEKS, "social", "true"))
        assertFalse(looser(Setting.PEEKS, "food1", "false"))
        assertTrue(looser(Setting.GROUP_PASSES, "Food", "3,MONTH"))
        assertTrue(looser(Setting.GROUP_PASSES, "Food", "1,DAY"))
        assertFalse(looser(Setting.GROUP_PASSES, "Food", "1,MONTH"))
        val own = PassGroup.ownId("social")
        assertFalse(looser(Setting.GROUP_PASSES, own, "3,MONTH"))
        assertTrue(looser(Setting.GROUP_PASSES, own, "4,MONTH"))
        assertTrue(looser(Setting.PASS_GROUP, "food1", "0,DAY|x"))
        assertFalse(looser(Setting.HOME_LOCATION, "", "1.0,2.0,150"))
        val withHome = base.copy(home = HomeSpot(1.0, 2.0, 150))
        assertTrue(RulesEngine.isLooser(withHome, Change(Setting.HOME_LOCATION, "", "1.0,2.0,100")))
    }

    @Test fun addingAnAppDoesNotChangeASharedLimit() {
        val (app, _) = Preset.FOOD.create("food3")
        val s = RulesEngine.addApp(base, app, PassGroup("Food", 99, Period.DAY))
        assertEquals(PassGroup("Food", 2, Period.MONTH), s.groups["Food"])
    }

    @Test fun switchingGroupsKeepsNamesWithSeparators() {
        val c = Change(Setting.PASS_GROUP, "social", RulesEngine.encodeWithId(PassGroup("a,b|c", 1, Period.DAY)))
        val s = RulesEngine.apply(base, c)
        assertEquals("a,b|c", s.apps.getValue("social").passGroup)
        assertEquals(1, s.groups.getValue("a,b|c").max)
        assertFalse(PassGroup.ownId("social") in s.groups)
    }

    @Test fun placeUsesRadiusAndTreatsVagueFixesAsHome() {
        val h = HomeSpot(40.0, -74.0, 150)
        assertEquals(Place.HOME, RulesEngine.placeOf(h, 40.001, -74.0, 20f)) // 111 m
        assertEquals(Place.ELSEWHERE, RulesEngine.placeOf(h, 40.002, -74.0, 20f)) // 222 m
        assertEquals(Place.HOME, RulesEngine.placeOf(h, 40.002, -74.0, 2000f))
        assertEquals(Place.ELSEWHERE, RulesEngine.placeOf(h, 40.0135, -74.0, 2000f)) // 1.5 km
        assertEquals(Place.ELSEWHERE, RulesEngine.placeOf(h, 40.1, -74.0, 2000f)) // 11 km
    }
}
