package com.example.allowlistbrowser

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Checks the data layer after an authorized list import. Each folder represents one installation. */
class RestoreContinuityTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = ZonedDateTime.parse("2026-12-28T13:00:00-08:00[America/Los_Angeles]")
    private val tick = Waiting.Clock(42_000L, 5)
    private val movie = "https://media.test/view"
    private val group = TimeGroup("Media", emptyList(), DailyLimit(1, 0))
    private val paused = TimeGroup("Games", emptyList(), DailyLimit(2, 0), GroupPause(null))
    private val rules = Settings(listOf(Allowlist.Entry("media.test"), Allowlist.Entry("games.test")), home = "",
        timeGroups = listOf(group, paused), hours = mapOf("media.test" to group.name, "games.test" to paused.name),
        blockedSites = listOf(Allowlist.Entry("private.test")))
    private fun copy(s: Settings): Settings {
        assertNull(s.problem())
        val text = ListFile.encode(s, null, emptyList(), "Dec 28", "test")
        val contents = ListFile.decode(ListFile.readText(text.byteInputStream(), 1_000_000))
        assertEquals(0, contents.unreadable)
        return contents.lists.single().settings
    }

    private fun atTestTime(run: () -> Unit) {
        val read = ScheduleTime.read
        val zone = ScheduleTime.zone
        try {
            ScheduleTime.read = { now.toInstant() }
            ScheduleTime.zone = now.zone
            run()
        } finally {
            ScheduleTime.read = read
            ScheduleTime.zone = zone
        }
    }

    @Test fun copyOnSameInstallationPreservesSpentMinutesAndLocalPin() = atTestTime {
        val dir = temp.newFolder()
        val store = Store(dir)
        store.upgradePublic(tick)
        store.saveList(rules, tick)
        store.save(Pin.create("4725"))
        val before = store.pin()!!.encode()
        val list = copy(rules)
        val clock = store.dailyLimits(rules)!!
        clock.update(listOf(movie), 0, now.minusMinutes(1))
        clock.update(emptyList(), 60_000L, now)
        store.saveDailyTime(clock)
        store.saveList(list, tick)
        val reopened = Store(dir)
        assertEquals(before, reopened.pin()!!.encode())
        assertFalse(list.policy(limits = reopened.dailyLimits(list, starting = true)).allowsPage(movie))
    }

    @Test fun newProfileGetsRulesButHasItsOwnUsageAndPin() = atTestTime {
        val source = Store(temp.newFolder())
        source.upgradePublic(tick)
        source.saveList(rules, tick)
        source.save(Pin.create("3825"))
        val clock = source.dailyLimits(rules)!!
        clock.update(listOf(movie), 0, now.minusMinutes(1))
        clock.update(emptyList(), 60_000L, now)
        source.saveDailyTime(clock)
        assertEquals(0, source.dailyLimits(rules)!!.remainingMinutes(group.name))
        val destination = Store(temp.newFolder())
        destination.upgradePublic(tick)
        destination.save(Pin.create("5832"))
        val before = destination.pin()!!.encode()
        destination.saveList(copy(source.settings()!!), tick)
        val restored = destination.settings()!!
        assertEquals(rules, restored)
        assertEquals(before, destination.pin()!!.encode())
        assertEquals(1, destination.dailyLimits(restored)!!.remainingMinutes(group.name))
        assertFalse(restored.policy().allowsPage("https://games.test/"))
        assertEquals("On the block list.", restored.policy().pageProblem("https://private.test/"))
    }

    @Test fun personalInstallKeepsItsWaitingPeriodWhenAListIsRestored() {
        val store = Store(temp.newFolder())
        store.upgrade(tick, waitOnFreshInstall = true)
        store.saveList(copy(rules), tick)
        assertNotNull(store.tick(tick))
        assertNull(store.settingsAt(tick))
        assertEquals(rules, store.pending())
    }

    @Test fun selectingAdditionsKeepsTheCurrentRestrictions() {
        val simple = Settings(listOf(Allowlist.Entry("media.test"), Allowlist.Entry("games.test"),
            Allowlist.Entry("private.test"), Allowlist.Entry("new.test")), home = "")
        val added = rules.addingFrom(copy(simple), simple.allowedEntries().map { it.listKey }.toSet())
        assertEquals(rules.timeGroups, added.timeGroups)
        assertEquals(rules.hours, added.hours)
        assertEquals(rules.blockedSites, added.blockedSites)
        assertFalse(added.sitesList().allowsHost("private.test"))
        assertTrue(added.sitesList().allowsHost("new.test"))
        assertFalse(added.policy { now }.allowsPage("https://games.test/"))
    }

    @Test fun aCopyWithAnotherLimitIdKeepsTodaysMinutes() = atTestTime {
        val store = Store(temp.newFolder())
        store.upgradePublic(tick)
        store.saveList(rules, tick)
        val clock = store.dailyLimits(rules)!!
        clock.update(listOf(movie), 0, now.minusMinutes(1))
        clock.update(emptyList(), 60_000L, now)
        store.saveDailyTime(clock)
        val edited = copy(rules.copy(timeGroups = listOf(group.copy(limit = DailyLimit(1, 0)), paused)))
        assertNotEquals(rules, edited)
        val replaced = edited.keepingLimitIds(rules)
        assertEquals(rules, replaced)
        store.saveList(replaced, tick)
        assertEquals(0, store.dailyLimits(replaced, starting = true)!!.remainingMinutes(group.name))
    }

    @Test fun limitIdsStayDifferentWhenACopySwapsNames() {
        val swapped = rules.copy(timeGroups = listOf(group.copy(limit = paused.limit), paused.copy(limit = group.limit)))
        val kept = swapped.keepingLimitIds(rules)
        assertNull(kept.problem())
        assertEquals(2, kept.timeGroups.map { it.limit!!.id }.distinct().size)
    }

    @Test fun twoGroupsSharingOneLimitIdAreRefused() {
        val text = ListFile.encode(rules, null, emptyList(), "Dec 28", "test")
            .replace(paused.limit!!.id.toString(), group.limit!!.id.toString())
        val contents = ListFile.decode(text)
        assertTrue(contents.lists.isEmpty())
        assertEquals(1, contents.unreadable)
    }

    @Test fun whatACopyLoosensIsListedBeforeItReplacesAnything() = atTestTime {
        val looser = rules.copy(timeGroups = listOf(group.copy(limit = group.limit!!.copy(minutes = 600)), paused.copy(pause = null)),
            blockedSites = emptyList())
        val changes = AdminReview.changes(rules, copy(looser))
        assertTrue("$changes", changes.any { "Block removed" in it && "private.test" in it })
        assertTrue("$changes", "Media · 600 min/day, warning 0 min" in changes)
        assertTrue("$changes", "Games · Resumed" in changes)
        assertEquals(emptyList<String>(), AdminReview.changes(rules, copy(rules)))
    }
}
