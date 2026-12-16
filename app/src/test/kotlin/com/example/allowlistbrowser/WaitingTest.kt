package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import com.example.allowlistbrowser.Waiting.Clock
import com.example.allowlistbrowser.Waiting.Counter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WaitingTest {
    private val h = 3_600_000L
    private val list = Settings(listOf(Entry("studycards.example.org", true)), home = "https://studycards.example.org/")

    private fun dir(test: (File) -> Unit) {
        val d = Files.createTempDirectory("wait").toFile()
        try { test(d) } finally { d.deleteRecursively() }
    }

    @Test fun countsTimeWithinOneStart() {
        var c = Counter.start(Clock(sinceBoot = 5 * h, boot = 3))
        c = c.tick(Clock(10 * h, 3))
        assertEquals(5 * h, c.counted)
        c = c.tick(Clock(53 * h - 1, 3))
        assertFalse(c.done)
        c = c.tick(Clock(53 * h, 3))
        assertTrue(c.done)
    }

    @Test fun afterARestartOnlyTheTimeSinceItCounts() {
        var c = Counter.start(Clock(5 * h, 3)).tick(Clock(20 * h, 3))     // 15 h
        c = c.tick(Clock(2 * h, 4))                                         // restarted 2 h ago: the gap is lost
        assertEquals(17 * h, c.counted)
        // Boot count unavailable (-1): a smaller time-since-start still means a restart.
        assertEquals(17 * h + 1 * h, c.copy(boot = -1, sinceBoot = 9 * h).tick(Clock(1 * h, -1)).counted)
    }

    @Test fun theClockDoesntMatter() {
        // Nothing here reads the date: only time-since-start can move the count.
        val c = Counter.start(Clock(5 * h, 3)).tick(Clock(5 * h, 3))
        assertEquals(0, c.counted)
    }

    @Test fun savedAndRead() {
        val c = Counter(7 * h, 4, 123)
        assertEquals(c, Counter.decode(c.encode()))
        assertNull(Counter.decode("counted -5\nat 1 2\n"))
        assertNull(Counter.decode("nonsense"))
    }

    @Test fun freshPublicSetupStartsListedAndAppliesEditsImmediately() = dir { d ->
        val store = Store(d)
        val now = Clock(h, 4)
        store.upgrade(now, waitOnFreshInstall = false)
        assertEquals(Settings.starter, store.settingsAt(now))
        assertNull(store.tick(now))
        assertFalse(store.settings()!!.policy().allowsPage("https://unlisted.example/"))
        store.saveList(list, now)
        assertEquals(list, store.settingsAt(now))
        assertNull(store.pending())
        store.upgrade(now, waitOnFreshInstall = false)
        assertEquals(list, store.settings())
    }

    @Test fun updatingDuringAnExistingWaitPreservesDeadlineAndPendingList() = dir { d ->
        val store = Store(d)
        val start = Clock(h, 1)
        store.upgrade(start, waitOnFreshInstall = true)
        store.saveList(list, start)
        val before = Clock(48 * h, 1)
        store.upgrade(before, waitOnFreshInstall = false)
        assertNull(store.settingsAt(before))
        assertEquals(list, store.pending())
        assertEquals(h, store.tick(before)!!.left)
        assertEquals(list, store.settingsAt(Clock(49 * h, 1)))
        assertNull(store.pending())
    }

    @Test fun completedSetupKeepsExistingListPinAndPauseOnUpdate() = dir { d ->
        val store = Store(d)
        val start = Clock(h, 1)
        store.upgrade(start, waitOnFreshInstall = true)
        store.saveList(list, start)
        store.settingsAt(Clock(49 * h, 1))
        val pin = Pin.create("2468")
        store.save(pin)
        store.setGeneralAccessPause(GeneralAccessPause.Manual)
        store.upgrade(Clock(50 * h, 1), waitOnFreshInstall = false)
        assertEquals(list, store.settings())
        assertEquals(pin, store.pin())
        assertEquals(GeneralAccessPause.Manual, store.generalAccessPause())
        assertNull(store.tick(Clock(50 * h, 1)))
    }

    @Test fun publicOpeningHasOnlyTwoPagesAndTwoSeparateAdminReadings() {
        val pages = Reminders.install(false, personal = false)
        assertEquals(listOf("Guard your eyes", "Set up your everyday browser"), pages.map { it.title })
        assertTrue(pages.all { it.scriptureLast })
        assertFalse(pages[1].details.any { it.first.contains("reset", true) || it.first.contains("48") })
        assertTrue(pages[0].lead.contains("what temptations to flee, and what distractions to eliminate"))
        val cards = Verses.parseMarkdown(File("src/main/assets/verses/verses.md").readText()).flatMap { it.verses }
        val readings = Reminders.Reading.entries
        for (box in pages + readings.map { it.box }) assertTrue(cards.any { it.ref == box.verseRef })
        val freedom = cards.single { it.ref == pages[0].verseRef }
        assertEquals("LSB", freedom.translation)
        for (excerpt in Reminders.FREEDOM_PREVIEW.split(" … ")) assertTrue(freedom.text.contains(excerpt))
        assertFalse(readings.any { it.applies(list) })
        val group = TimeGroup("Work", listOf(TimeWindow(java.time.DayOfWeek.values().toSet(), java.time.LocalTime.MIN, java.time.LocalTime.NOON)))
        val scheduled = list.copy(timeGroups = listOf(group))
        assertEquals(listOf(Reminders.Reading.GROUP), readings.filter { it.applies(scheduled) })
        assertEquals(readings.toList(), readings.filter { it.applies(scheduled.copy(generalAccessGroup = group.name)) })
        assertTrue(Reminders.install(true, personal = true)[1].details.any { it.first.contains("48") })
    }

    @Test fun recoveryQueuesTheExistingListAndPreservesPinPauseAndDeadline() = dir { d ->
        val store = Store(d)
        val start = Clock(h, 1)
        val pin = Pin.create("2468")
        store.upgrade(start, waitOnFreshInstall = false)
        store.saveList(list, start)
        store.save(pin)
        store.setGeneralAccessPause(GeneralAccessPause.Manual)
        store.noticeShown("install", 0)
        store.noticeShown("open", 0)
        store.beginResetWait(start)
        assertEquals(setOf("install"), store.notices())
        assertNull(store.settingsAt(start))
        assertEquals(list, store.pending())
        assertEquals(pin, store.pin())
        assertEquals(GeneralAccessPause.Manual, store.generalAccessPause())
        val tomorrow = Clock(25 * h, 1)
        store.beginResetWait(tomorrow)
        val counter = store.tick(tomorrow)!!
        assertTrue(counter.afterReset)
        assertEquals(24 * h, counter.left)
        assertEquals(list, store.settingsAt(Clock(49 * h, 1)))
        assertNull(store.pending())
    }

    @Test fun recoveryAfterTotalDataLossKeepsNewApprovalsPending() = dir { d ->
        val store = Store(d)
        val start = Clock(h, 1)
        store.beginResetWait(start)
        store.upgrade(start, waitOnFreshInstall = false)
        assertEquals(Settings.starter, store.pending())
        store.saveList(list, start)
        assertNull(store.settingsAt(Clock(49 * h - 1, 1)))
        assertEquals(list, store.settingsAt(Clock(49 * h, 1)))
    }

    @Test fun publicRecoveryExplainsAvailabilityOnlyWhenNeeded() {
        val recovery = Reminders.install(true, afterReset = true, personal = false)[1]
        assertTrue(recovery.details.any { it.first == Reminders.RESET_TITLE && "48 hours" in it.second })
        assertFalse(recovery.details.any { "reinstall" in it.second.toString().lowercase() })
        assertFalse(Reminders.install(false, personal = false)[1].details.any { it.first == Reminders.RESET_TITLE })
    }

    @Test fun upgradingAnUnconfiguredLegacyWaitOpensTheStarterListAtItsOriginalDeadline() = dir { d ->
        val store = Store(d)
        store.upgrade(Clock(h, 1))
        store.upgradePublic(Clock(48 * h, 1))
        assertEquals(Settings.starter, store.pending())
        assertNull(store.settingsAt(Clock(49 * h - 1, 1)))
        assertEquals(Settings.starter, store.settingsAt(Clock(49 * h, 1)))
        assertFalse(store.missingPublicSetup())
    }

    @Test fun lostOrMalformedActiveSettingsNeedRecoveryButPendingSettingsDoNot() = dir { d ->
        val store = Store(d)
        val start = Clock(h, 1)
        store.upgrade(start, waitOnFreshInstall = false)
        assertFalse(store.missingPublicSetup())
        val file = File(d, "settings.txt")
        file.delete()
        assertTrue(store.missingPublicSetup())
        file.writeText("invalid settings")
        assertTrue(store.missingPublicSetup())
        store.beginResetWait(start)
        assertFalse(store.missingPublicSetup())
        assertEquals(Settings.starter, store.pending())
        assertEquals(Settings.starter, store.settingsAt(Clock(49 * h, 1)))
        assertFalse(store.missingPublicSetup())
    }

    @Test fun freshInstallOpensNothingUntilTheCountIsUp() = dir { d ->
        val store = Store(d)
        store.upgrade(Clock(1 * h, 1))
        assertNull(store.settingsAt(Clock(2 * h, 1)))
        store.savePending(list)
        assertNull("saved during the wait: not open yet", store.settingsAt(Clock(48 * h, 1)))
        assertNotNull(store.tick(Clock(48 * h, 1)))
        assertEquals("48 hours on: open", list, store.settingsAt(Clock(49 * h, 1)))
        assertNull("the count is over", store.tick(Clock(50 * h, 1)))
        assertNull(store.pending())
    }

    @Test fun damagedCountStartsAgain() = dir { d ->
        val store = Store(d)
        store.upgrade(Clock(1 * h, 1))
        store.tick(Clock(40 * h, 1))
        File(d, "first-48-hours.txt").writeText("garbage")
        assertEquals("starts from zero, never sooner", 0, store.tick(Clock(41 * h, 1))!!.counted)
    }

    @Test fun updatesFromEarlierVersionsKeepTheirList() = dir { d ->
        val store = Store(d)
        store.save(list)
        store.upgrade(Clock(1 * h, 1))
        assertEquals(list, store.settingsAt(Clock(1 * h, 1)))
        assertNull("no count running", store.tick(Clock(2 * h, 1)))
    }

    @Test fun updateThatUsedTheStarterList() = dir { d ->
        val store = Store(d)
        store.saveTabs(listOf("https://studycards.example.org/"))
        store.upgrade(Clock(1 * h, 1))
        assertEquals(Settings.starter, store.settings())
        // Only once: later, tabs or a PIN don't open anything.
        store.save(null as Settings?)
        store.upgrade(Clock(2 * h, 1))
        assertNull(store.settings())
    }

    @Test fun from05StillWaiting() = dir { d ->
        File(d, "wait-rules.txt").writeText("x\n")
        File(d, "waiting.txt").writeText("due 99\nsaved 1 2 3\n" + list.encode())
        val store = Store(d)
        store.upgrade(Clock(1 * h, 1))
        assertNull(store.settings())
        assertEquals(list, store.pending())
        assertEquals(list, store.settingsAt(Clock(49 * h, 1)))
    }

    @Test fun from05WithChangesWaitingAppliesThem() = dir { d ->
        val more = list.copy(sites = list.sites + Entry("example.com"))
        val store = Store(d)
        store.save(list)
        File(d, "wait-rules.txt").writeText("x\n")
        File(d, "waiting.txt").writeText("due 99\nsaved 1 2 3\n" + more.encode())
        store.upgrade(Clock(1 * h, 1))
        assertEquals(more, store.settings())
        assertNull(store.pending())
    }

    @Test fun wordsForTimeLeft() {
        assertEquals("about 31 hours", Waiting.left(31 * h))
        assertEquals("about 1 hour", Waiting.left(h))
        assertEquals("about 20 minutes", Waiting.left(20 * 60_000))
        assertEquals("a moment", Waiting.left(0))
    }
}
