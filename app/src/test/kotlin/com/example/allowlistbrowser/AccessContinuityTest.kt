package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Isolated policy and storage checks. No Android profile, device clock or network needed. */
class AccessContinuityTest {
    @get:Rule val temp = TemporaryFolder()
    private val base = ZonedDateTime.parse("2026-12-21T14:00:00-08:00[America/Los_Angeles]")
    private val media = Request.Site(Allowlist.Entry("media.test", subdomains = true))
    private val member = "https://video.media.test/watch"
    private val sibling = "https://radio.media.test/play"
    private val library = "https://library.test/"
    private val outside = "https://outside.test/"
    private val image = "https://assets.test/picture"
    private val budget = TimeGroup("Media", emptyList(), DailyLimit(1, 0))
    private fun window(start: String, end: String, days: Set<DayOfWeek> = DayOfWeek.values().toSet()) =
        TimeWindow(days, LocalTime.parse(start), LocalTime.parse(end))
    private val general = TimeGroup("Free hours", listOf(window("08:00", "23:00")))
    private val plain = Settings(listOf(media.entry, Allowlist.Entry("library.test")), home = "")
        .withExtra(media.listKey, Allowlist.Entry("assets.test"))
    private val rules = plain.copy(timeGroups = listOf(budget, general), generalAccessGroup = general.name)
        .assigning(media.listKey, budget)
    private fun checked(s: Settings): Settings {
        assertNull(s.problem())
        return requireNotNull(Settings.decode(s.encode()))
    }

    private fun withTestTime(action: () -> Unit) {
        val previousRead = ScheduleTime.read
        val previousZone = ScheduleTime.zone
        try {
            ScheduleTime.zone = base.zone
            ScheduleTime.read = { base.toInstant() }
            action()
        } finally {
            ScheduleTime.read = previousRead
            ScheduleTime.zone = previousZone
        }
    }

    @Test fun aWholeWeekOfOverlappingRulesMatchesTheExpectedMinutes() {
        val nights = TimeGroup("Weeknights", listOf(window("22:00","01:00", TimeWindow.weekdays)))
        val quiet = TimeGroup("Quiet", listOf(window("22:30","22:45")))
        val s = checked(plain.copy(timeGroups = listOf(nights, quiet, general), generalAccessGroup = general.name)
            .assigning(media.listKey, nights).withBlock(media, move = false).assigningBlock(media, quiet))
        val monday = base.toLocalDate().atStartOfDay(base.zone)
        assertEquals(DayOfWeek.MONDAY, monday.dayOfWeek)
        var now = monday
        val policy = s.policy { now }
        repeat(7 * 1440) { i ->
            now = monday.plusMinutes(i.toLong())
            val day = i / 1440
            val minute = i % 1440
            val inWindow = (day in 0..4 && minute >= 1320) || (day in 1..5 && minute < 60)
            val open = inWindow && minute !in 1350 until 1365
            val stamp = now.toString()
            assertEquals(stamp, open, policy.allowsPage(member))
            assertEquals(stamp, open, policy.allowsFrame(member, library))
            assertEquals(stamp, open, policy.allowsDownload(member))
            assertEquals(stamp, open, policy.allowsPart(image, member))
            assertEquals(stamp, minute in 480 until 1380, policy.allowsPage(outside))
            assertFalse(stamp, policy.allowsDownload(outside))
            assertTrue(stamp, policy.allowsPage(library))
        }
    }

    @Test fun oneSharedCapClosesPagesFramesAndFilesWhileGeneralAccessIsOpen() {
        val s = checked(rules)
        var now = base
        val clock = DailyLimits(s, now.toLocalDate(), asOf = now)
        val p = s.policy(limits = clock) { now }
        val active = listOf(member, sibling, member)
        clock.update(active, 0, now)
        now = base.plusSeconds(59)
        clock.update(active, 59_000, now)
        assertTrue(p.allowsPage(sibling))
        assertTrue(p.allowsDownload(member))
        now = base.plusMinutes(1)
        val cutoff = clock.update(active, 60_000, now)
        assertTrue(cutoff.recheck && cutoff.save)
        assertTrue(p.generalAccessOpen() && p.allowsPage(outside) && p.allowsPage(library))
        for (url in active.distinct()) {
            assertFalse(p.allowsPage(url))
            assertFalse(p.allowsFrame(url, library))
            assertFalse(p.allowsFrame(library, url))
            assertFalse(p.allowsPart(image, url))
            assertFalse(p.allowsDownload(url))
        }
    }

    @Test fun restartWithNoTimeThenRestoreSameListAndBothTabModes() = withTestTime {
        val s = checked(rules)
        val dir = temp.newFolder()
        val store = Store(dir)
        val clock = store.dailyLimits(s, starting = true)!!
        clock.update(listOf(member), 0, base)
        val end = base.plusMinutes(1)
        val update = clock.update(listOf(member), 60_000, end)
        assertTrue(update.save)
        store.saveDailyTime(clock)
        store.saveTabs(listOf(member, sibling, library), selected = 1, desktop = listOf(false, true, false))
        store.recordHistory(member, "Test")
        store.clearHistory()
        store.clearUsage()
        val restored = Store(dir)
        val backup = ListFile.encode(s, null, emptyList(), base.toLocalDate().toString(), "test")
        val list = ListFile.decode(backup).lists.single().settings
        assertEquals(s, list)
        assertEquals(listOf(false, true, false), restored.tabDesktopModes(3))
        assertEquals(listOf(member, sibling, library), restored.tabs())
        assertEquals(1, restored.selectedTab())
        ScheduleTime.read = { null }
        assertNull(restored.dailyLimits(list, starting = true))
        val waiting = list.policy()
        assertFalse(waiting.generalAccessOpen())
        assertEquals(listOf(false, false, true), restored.tabs().map(waiting::allowsPage))
        ScheduleTime.read = { end.plusSeconds(22).toInstant() }
        val recovered = restored.dailyLimits(list, starting = true)!!
        val policy = list.policy(limits = recovered)
        assertEquals(0, recovered.remainingMinutes(budget.name))
        assertTrue(policy.generalAccessOpen())
        assertEquals(listOf(false, false, true), restored.tabs().map(policy::allowsPage))
        assertFalse(policy.allowsDownload(member))
    }

    @Test fun helperCanSupplyImagesOnlyForTheApprovedSiteOutsideFreeHours() {
        val s = checked(rules)
        val p = s.policy { base.withHour(7) }
        assertTrue(p.allowsPage(member))
        assertTrue(p.allowsPart(image, member))
        assertFalse(p.allowsPart(image, library))
        assertFalse(p.allowsFrame(image, member))
        assertFalse(p.allowsPage(image))
        assertFalse(p.allowsDownload(image))
    }

    @Test fun pausedSiteStaysClosedEvenIfGeneralAccessIsOpen() {
        val until = base.plusMinutes(10)
        val s = checked(rules.withTemporaryBlock(media, until.toInstant()))
        var now: ZonedDateTime? = base
        val p = s.policy { now }
        assertTrue(p.generalAccessOpen())
        assertFalse(p.allowsPage(member))
        assertFalse(p.allowsFrame(sibling, library))
        assertFalse(p.allowsPart(image, member))
        assertFalse(p.allowsDownload(member))
        now = null
        assertFalse(p.allowsPage(sibling))
        assertTrue(p.allowsPage(library))
        now = until.minusNanos(1)
        assertFalse(p.allowsPage(sibling))
        now = until
        assertTrue(p.allowsPage(sibling))
    }

    @Test fun reviewDestinationChecksAreIndependentOfGeneralOpeningAndRespectPauses() {
        val review = Request.Site(Allowlist.Entry("review.test", subdomains = true))
        val within = "https://chapter.review.test/index"
        val s = checked(rules)
        assertTrue(s.policy { base }.allowsPage(outside))
        assertNull(review.visitProblem(within, s, base))
        assertNotNull(review.visitProblem(outside, s, base))
        assertNotNull(review.visitProblem(within, s.withBlock(review, move = false), base))
        assertNotNull(review.visitProblem(within, s.withTemporaryBlock(review, base.plusHours(1).toInstant()), base))
        assertFalse(s.policy { base.withHour(7) }.allowsPage(within))
    }

    @Test fun repeatedHourRespectsSharedDailyMinutes() {
        val local = LocalDateTime.of(2026, 11, 1, 1, 15)
        val first = local.atZone(base.zone).withEarlierOffsetAtOverlap()
        val second = local.atZone(base.zone).withLaterOffsetAtOverlap()
        assertEquals(first.plusHours(1), second)
        val repeated = budget.copy(windows = listOf(window("01:10", "01:30")))
        val s = checked(plain.copy(timeGroups = listOf(repeated)).assigning(media.listKey, repeated))
        assertTrue(repeated.grantsAccess(first))
        assertFalse(repeated.grantsAccess(first.plusMinutes(20)))
        assertTrue(repeated.grantsAccess(second))
        val clock = DailyLimits(s, first.toLocalDate(), asOf = first)
        clock.update(listOf(member), 0, first)
        clock.update(emptyList(), 60_000, first.plusMinutes(1))
        val after = DailyLimits(s, second.toLocalDate(), clock.encode(), asOf = second)
        assertFalse(s.policy(limits = after) { second }.allowsPage(member))
    }

    @Test fun springForwardDoesNotChargeAnExtraHour() {
        val before = LocalDateTime.of(2026, 3, 8, 1, 59, 30).atZone(base.zone)
        val s = checked(rules)
        val clock = DailyLimits(s, before.toLocalDate(), asOf = before)
        clock.update(listOf(member), 0, before)
        val after = before.plusSeconds(30)
        assertEquals(LocalTime.of(3, 0), after.toLocalTime())
        clock.update(listOf(member), 30_000, after)
        assertTrue(s.policy(limits = clock) { after }.allowsPage(member))
        clock.update(emptyList(), 60_000, after.plusSeconds(30))
        assertFalse(s.policy(limits = clock) { after.plusSeconds(30) }.allowsPage(member))
    }

    @Test fun approvedTripCarriesTheBudgetUntilTheNextLocalMidnight() {
        val s = checked(rules)
        val clock = DailyLimits(s, base.toLocalDate(), asOf = base)
        clock.update(listOf(member), 0, base)
        clock.update(emptyList(), 60_000, base.plusMinutes(1))
        val east = base.plusHours(4).withZoneSameInstant(ZoneId.of("America/New_York"))
        clock.update(emptyList(), 14_400_000, east)
        assertEquals(0, clock.remainingMinutes(budget.name))
        val midnight = east.toLocalDate().plusDays(1).atStartOfDay(east.zone)
        assertEquals(base.toLocalDate(), midnight.withZoneSameInstant(base.zone).toLocalDate())
        fun restored(now: ZonedDateTime): Policy {
            val loaded = DailyLimits(s, now.toLocalDate(), clock.encode(), asOf = now)
            return s.policy(limits = loaded) { now }
        }
        assertFalse(restored(midnight.minusSeconds(1)).allowsPage(member))
        assertTrue(restored(midnight).allowsPage(member))
    }

    /** Report the durability gap separately from the assertions about orderly departure. */
    @Test fun compareAnInterruptedSaveWithAnOrderlyExit() = withTestTime {
        val s = checked(rules)
        val dir = temp.newFolder()
        val store = Store(dir)
        val clock = store.dailyLimits(s, starting = true)!!
        val delta = 22_000L
        fun now(elapsed: Long) = base.plusNanos(elapsed * 1_000_000L)
        fun tick(elapsed: Long, active: List<String>) {
            val result = clock.update(active, elapsed, now(elapsed))
            if (result.save) store.saveDailyTime(clock)
        }
        fun diskTotal(): Long {
            val stored = Store(dir).dailyLimits(s, starting = true)!!
            val row = stored.encode().lineSequence().firstOrNull { it.startsWith(budget.limit!!.id.toString() + "\t") }
            return row?.split('\t')?.get(1)?.toLong() ?: 0L
        }
        for (elapsed in 0L..delta step 1000L) tick(elapsed, listOf(member))
        ScheduleTime.read = { now(delta).toInstant() }
        val persisted = diskTotal()
        tick(delta, emptyList())
        val whenClosed = diskTotal()
        assertEquals(delta, whenClosed)
        assertTrue(persisted in 0..whenClosed)
        println("Elapsed ms $delta, recovered from periodic save $persisted, recovered on normal close $whenClosed")
    }
}
