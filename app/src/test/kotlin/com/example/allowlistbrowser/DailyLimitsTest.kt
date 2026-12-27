package com.example.allowlistbrowser

import java.nio.file.Files
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class DailyLimitsTest {
    private val now = ZonedDateTime.parse("2026-12-21T14:00:00-08:00[America/Los_Angeles]")
    private val day = now.toLocalDate()
    private val owner = "*.example.org"
    private val url = "https://m.example.org/watch?v=private"
    private val site = Allowlist.Entry.parse(owner)!!
    private val page = Pages.Page.parse("example.org/read")!!
    private val base = Settings(sites = listOf(site), home = "", pages = listOf(page))
    private val media = TimeGroup("Videos", emptyList(), DailyLimit(2, 1))
    private val configured = base.editingGroup(null, media, setOf(owner))
    private fun clock(settings: Settings = configured, saved: String = "") = DailyLimits(settings, day, saved)

    @Test fun offByDefaultAndStrictWhenPresent() {
        assertFalse(base.needsFreshDecisions())
        assertEquals(base, Settings.decode(base.encode()))
        assertFalse(base.encode().contains("daily-limit"))
        assertTrue(configured.needsFreshDecisions())
        assertEquals(configured, Settings.decode(configured.encode()))
        assertTrue(configured.scheduledAllowedSites().isEmpty())
        assertTrue(media.isOpen(now.toLocalDateTime()))
        assertNull(Settings.decode(configured.encode() + "general-access Videos\n"))
        assertNotNull(configured.copy(blockHours = mapOf("other.org" to media.name),
            blockedSites = listOf(Allowlist.Entry("other.org"))).problem())
        assertNull(Settings.decode(configured.encode().replace(media.limit!!.id.toString(), "invalid")))
        assertNull(Settings.decode(configured.encode() + "group-limit Other\t2\t1\t${media.limit.id}\n"))
        assertNull(Settings.decode(configured.encode().replace("\t2\t1\t", "\t2\t2\t")))
        for (row in listOf("other.org\t30\t5", "$owner\t1\t1", "$owner\t0\t0", "$owner\t1441\t0",
            "$owner\t30\t-1", "$owner\t1", "$owner\tabc\t0")) {
            assertNull(Settings.decode(base.encode() + "daily-limit $row\n"))
        }
        assertNull(Settings.decode(configured.encode() + "daily-limit $owner\t1\t0\n"))
        assertNull(DailyLimit(1440, 0).problem())
        assertNull(DailyLimit(1, 0).problem())
        assertTrue(configured.withoutAllow(Request.Site(site)).hours.isEmpty())
        assertTrue(configured.withBlock(Request.Site(site)).hours.isEmpty())
        val backup = ListFile.encode(configured, null, emptyList(), day.toString(), "test")
        assertEquals(configured, ListFile.decode(backup).lists.single().settings)
    }

    @Test fun disablingADailyOnlyGroupKeepsItsMembershipAndAllowsItsSitesAllDay() {
        val off = media.copy(limit = media.limit!!.copy(enabled = false))
        val settings = configured.replacingGroup(media, off)
        assertNull(settings.problem())
        assertEquals(settings, Settings.decode(settings.encode()))
        assertEquals(media.name, settings.hours[owner])
        assertNull(clock(settings).remainingMinutes(media.name))
        assertTrue(settings.policy(limits = clock(settings)) { now }.allowsPage(url))
        assertTrue(settings.scheduledAllowedSites().isEmpty())
        assertNotNull(settings.copy(generalAccessGroup = off.name).problem())
    }

    @Test fun takingASiteOffTheListCannotLiftALimitOnAnOverlappingRule() {
        val request = Request.Site(site)
        assertTrue(base.canRemoveWithoutPin(request))
        assertFalse(configured.canRemoveWithoutPin(request))
        val only = configured.copy(pages = emptyList())
        assertTrue(only.canRemoveWithoutPin(request))
        assertFalse(only.copy(generalAccessGroup = "General").canRemoveWithoutPin(request))
        assertFalse(only.copy(userMayRemove = false).canRemoveWithoutPin(request))
        assertFalse(base.editingGroup(null, media, setOf(page.url)).canRemoveWithoutPin(Request.Page(page)))
    }

    @Test fun sitesAndPagesShareMinutesOnceAndOnlyMembersClose() {
        val extra = Pages.Page.parse("other.org/watch")!!
        val other = Allowlist.Entry("elsewhere.org")
        val s = configured.copy(pages = listOf(page, extra), sites = listOf(site, other))
            .editingGroup(media, media, setOf(owner, extra.url, page.url))
        assertEquals(s, Settings.decode(s.encode()))
        val clock = clock(s)
        val policy = s.policy(limits = clock) { now }
        val unrelated = "https://elsewhere.org"
        clock.update(listOf(unrelated), 0, now)
        clock.update(listOf(url), 300_000, now)
        clock.update(listOf(extra.url), 335_000, now)
        val together = listOf(page.url, extra.url, url)
        assertEquals(1, clock.update(together, 360_000, now).warnings.size)
        assertFalse(clock.update(together, 419_999, now).recheck)
        assertTrue(clock.update(together, 420_000, now).recheck)
        together.forEach { assertFalse(policy.allowsPage(it)) }
        assertTrue(policy.allowsPage(unrelated))
        assertFalse(clock.encode().contains("example.org"))
        val renamed = s.editingGroup(media, media.copy(name = "Watch"), setOf(owner, extra.url))
        assertEquals(0, clock(renamed, clock.encode()).remainingMinutes("Watch"))
        assertNull(renamed.hours[page.url])
        assertEquals("Watch", renamed.hours[extra.url])
    }

    @Test fun movingAMemberBetweenGroupsKeepsEachGroupsUsage() {
        val reading = TimeGroup("Reading", emptyList(), DailyLimit(3, 0))
        val s = configured.editingGroup(null, reading, setOf(page.url))
        val clock = clock(s)
        clock.update(listOf(url), 0, now)
        clock.update(emptyList(), 60_000, now)
        val changed = s.editingGroup(reading, reading, setOf(owner, page.url))
        val next = clock(changed, clock.encode())
        assertEquals(1, next.remainingMinutes(media.name))
        assertEquals(3, next.remainingMinutes(reading.name))
        next.update(listOf(url), 60_000, now)
        next.update(emptyList(), 120_000, now)
        assertEquals(1, next.remainingMinutes(media.name))
        assertEquals(2, next.remainingMinutes(reading.name))
    }

    @Test fun offListAndAssignedSitesShareGeneralMinutesEvenAcrossAPause() {
        val window = TimeWindow(DayOfWeek.values().toSet(), LocalTime.NOON, LocalTime.of(16, 0))
        val scheduled = media.copy(windows = listOf(window))
        val other = "https://other.org/"
        val offList = "https://off-list.org/"
        val helper = "https://static.org/image.png"
        val s = configured.replacingGroup(media, scheduled).copy(generalAccessGroup = media.name,
            sites = listOf(site, Allowlist.Entry("other.org")), alsoAllow = listOf(Allowlist.Entry("static.org")))
        val clock = clock(s)
        val policy = s.policy(limits = clock) { now }
        val pause = GeneralAccessPause.UntilPin
        val paused = s.policy(pause, limits = clock) { now }
        assertTrue(policy.generalAccessOpen())
        assertTrue(paused.allowsPage(url))
        assertFalse(paused.allowsPage(offList))
        assertNull(clock.update(listOf(other), 0, now).delay)
        assertNull(clock.update(listOf(offList), 30_000, now, pause).delay)
        assertNull(clock.update(listOf(offList), 60_000, now.minusHours(4)).delay)
        clock.update(listOf(offList), 90_000, now)
        clock.update(listOf(url, offList), 120_000, now)
        assertEquals(1, clock.update(listOf(url), 150_000, now, pause).warnings.size)
        assertFalse(clock.update(listOf(url), 209_999, now, pause).recheck)
        assertTrue(clock.update(emptyList(), 210_000, now, pause).recheck)
        assertFalse(policy.generalAccessOpen())
        assertFalse(paused.allowsPage(url))
        assertEquals("Daily time limit reached.", policy.pageProblem(offList))
        assertEquals("Daily time limit reached.", policy.restriction(offList))
        assertNull(policy.restriction(other))
        assertFalse(policy.allowsPage("https://new.org"))
        assertTrue(policy.allowsPage(other))
        assertTrue(policy.allowsPart(helper, other))
        assertFalse(policy.allowsPart(helper, offList))
        assertFalse(policy.allowsFrame(offList, other))
        assertEquals(day.plusDays(1).atTime(12, 0), policy.nextOpening(offList))
        assertTrue(s.policy(limits = clock) { now.plusDays(1) }.generalAccessOpen())
        assertTrue(s.accessStatus(GeneralAccessPause.None, now, clock).contains("daily limit reached"))
    }

    @Test fun groupCanLimitGeneralAccessAloneAndListedPagesDoNotSpendItsTime() {
        val schedule = media.copy(windows = listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.NOON, LocalTime.of(16, 0))))
        val s = base.copy(sites = emptyList(), timeGroups = listOf(schedule), generalAccessGroup = schedule.name)
        val clock = clock(s)
        val policy = s.policy(limits = clock) { now }
        assertNull(clock.update(listOf(page.url), 0, now).delay)
        clock.update(listOf("https://example.org/elsewhere"), 180_000, now)
        clock.update(emptyList(), 300_000, now)
        assertTrue(policy.allowsPage(page.url))
        assertFalse(policy.allowsPage("https://example.org/elsewhere"))
        assertFalse(clock(s, clock.encode()).let { s.policy(limits = it) { now }.generalAccessOpen() })
    }

    @Test fun oldLimitsKeepHoursAndTimeWithoutSpreadingToOtherMembers() {
        val other = Allowlist.Entry("other.org")
        val hours = TimeGroup("Afternoon", listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.NOON, LocalTime.of(16, 0))))
        val s = base.copy(sites = listOf(site, other)).editingGroup(null, hours, setOf(owner, other.host))
        val legacy = s.encode() + "daily-limit $owner\t2\t1\n"
        val migrated = Settings.decode(legacy)!!
        assertEquals(migrated, Settings.decode(legacy))
        assertEquals(migrated, Settings.decode(migrated.encode()))
        val solo = migrated.group(migrated.hours[owner])!!
        assertEquals(hours.windows, solo.windows)
        assertNull(migrated.group(hours.name)!!.limit)
        val restored = clock(migrated, "$day\n$owner\t120000\t60000\n")
        assertEquals(0, restored.remainingMinutes(solo.name))
        val policy = migrated.policy(limits = restored) { now }
        assertFalse(policy.allowsPage(url))
        assertTrue(policy.allowsPage("https://other.org"))
        assertFalse(restored.encode().contains(owner))
        assertFalse(migrated.encode().contains("daily-limit "))
        assertTrue(Settings.decode(base.encode() + "daily-limit $owner\t1\t0\n")!!.timeGroups.single().windows.isEmpty())
        val mixed = base.editingGroup(null, hours, setOf(owner)).copy(generalAccessGroup = hours.name)
        val general = Settings.decode(mixed.encode() + "daily-limit $owner\t2\t1\n")!!
        assertNull(general.group(general.generalAccessGroup)!!.limit)
        assertNotNull(general.group(general.hours[owner])!!.limit)
    }

    @Test fun multipleTabsShareOneClockAndInactiveTimeIsFree() {
        val clock = clock()
        val two = listOf(url, "https://example.org/", url)
        clock.update(two, 0, now)
        assertTrue(clock.update(two, 30_000, now).warnings.isEmpty())
        val leave = clock.update(listOf("https://other.org/"), 40_000, now)
        assertTrue(leave.save)
        assertNull(leave.delay)
        assertTrue(clock.update(two, 4_000_000, now).warnings.isEmpty())
        assertEquals(1L, clock.update(two, 4_019_999, now).delay)
        val warning = clock.update(two, 4_020_000, now)
        assertEquals(listOf("1 minute left today in Videos."), warning.warnings)
        assertTrue(warning.save)
        assertFalse(clock.encode().contains("private"))
        val restored = clock(saved = clock.encode())
        assertEquals(1, restored.remainingMinutes(media.name))
        assertTrue(restored.update(two, 700, now).warnings.isEmpty())
        assertFalse(restored.update(two, 60_699, now).recheck)
        val stop = restored.update(two, 60_700, now)
        assertTrue(stop.recheck)
        assertTrue(stop.save)
        assertNull(stop.delay)
        assertTrue(stop.warnings.isEmpty())
        assertEquals(0, restored.remainingMinutes(media.name))
    }

    @Test fun atTheLimitAllMatchingPagesCloseEvenDuringGeneralAccess() {
        val daily = clock()
        val all = TimeGroup("General", listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.MIN, LocalTime.of(23, 59))))
        val settings = configured.copy(timeGroups = listOf(media, all), generalAccessGroup = all.name)
        val policy = settings.policy(limits = daily) { now }
        assertTrue(policy.allowsPage(url))
        daily.update(listOf(url), 10, now)
        daily.update(listOf(url), 120_010, now)
        assertEquals("Daily time limit reached.", policy.pageProblem(url))
        assertFalse(policy.allowsPage(page.url))
        assertFalse(policy.allowsPage("http://example.org"))
        assertFalse(policy.allowsDownload(url))
        assertFalse(policy.allowsFrame(url, "https://other.org"))
        assertFalse(policy.allowsPart("https://other.org/a.js", url))
        assertTrue(policy.allowsPage("https://anotherexample.org/"))
        assertEquals(day.plusDays(1).atStartOfDay(), policy.nextOpening(url))
        assertTrue(settings.policy(limits = daily) { now.plusDays(1) }.allowsPage(url))
    }

    @Test fun overlappingPageAndSiteHaveIndependentTotalsAndDisabledWarningsStaySilent() {
        val settings = base.editingGroup(null, media.copy(limit = DailyLimit(3, 0)), setOf(owner))
            .editingGroup(null, TimeGroup("Reading", emptyList(), DailyLimit(1, 0)), setOf(page.url))
        val clock = clock(settings)
        val policy = settings.policy(limits = clock) { now }
        clock.update(listOf(page.url + "/story", url), 0, now)
        val update = clock.update(listOf(page.url, url), 60_000, now)
        assertTrue(update.warnings.isEmpty())
        assertTrue(update.recheck)
        assertEquals(2, clock.remainingMinutes(media.name))
        assertFalse(policy.allowsPage(page.url + "/details"))
        assertTrue(policy.allowsPage("https://example.org/reading"))
        assertTrue(policy.allowsPage(url))
    }

    @Test fun changingSitesChargesTheOldOneUntilTheSwitch() {
        val other = "other.org"
        val s = configured.copy(sites = listOf(site, Allowlist.Entry(other)))
            .editingGroup(null, TimeGroup(other, emptyList(), DailyLimit(10, 0)), setOf(other))
        val clock = clock(s)
        clock.update(listOf(url), 0, now)
        clock.update(listOf("https://other.org"), 60_000, now)
        clock.update(emptyList(), 180_000, now)
        assertEquals(1, clock.remainingMinutes(media.name))
        assertEquals(8, clock.remainingMinutes(other))
    }

    @Test fun crossingMidnightWhileWatchingChargesOnlyTheNewDaysPortion() {
        val clock = clock()
        val midnight = day.plusDays(1).atStartOfDay(now.zone)
        assertEquals(5_000L, clock.update(listOf(url), 0, midnight.minusSeconds(5)).delay)
        val result = clock.update(listOf(url), 10_000, midnight.plusSeconds(5))
        assertTrue(result.recheck)
        assertTrue(result.save)
        assertEquals(2, clock.remainingMinutes(media.name))
        assertTrue(clock.update(listOf(url), 64_999, midnight.plusSeconds(59)).warnings.isEmpty())
        assertEquals(1, clock.update(listOf(url), 65_000, midnight.plusMinutes(1)).warnings.size)
    }

    @Test fun nextOpeningAlsoObservesTheScheduleAndPermanentBlocks() {
        val group = TimeGroup("Afternoon", listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.of(12, 0), LocalTime.of(16, 0))))
        val s = configured.replacingGroup(media, group.copy(limit = media.limit))
        val clock = clock(s)
        clock.update(listOf(url), 0, now)
        clock.update(emptyList(), 120_000, now)
        assertEquals(day.plusDays(1).atTime(12, 0), s.policy(limits = clock) { now }.nextOpening(url))
        val blocked = s.withBlock(Request.Site(site), move = false).policy(limits = clock) { now }
        assertEquals("On the block list.", blocked.pageProblem(url))
        assertNull(blocked.nextOpening(url))
    }

    @Test fun persistsSeparatelyFromVisitCountsAndStartsFreshTheNextDay() {
        val dir = Files.createTempDirectory("daily-limit").toFile()
        try {
            val store = Store(dir)
            assertNull(store.dailyLimits(base))
            val local = ZonedDateTime.now()
            val clock = store.dailyLimits(configured)!!
            clock.update(listOf(url), 0, local)
            clock.update(emptyList(), 120_000, local)
            store.saveDailyTime(clock)
            store.clearUsage()
            assertEquals(0, store.dailyLimits(configured)!!.remainingMinutes(media.name))
            val longer = configured.replacingGroup(media, media.copy(limit = media.limit!!.copy(minutes = 10)))
            assertEquals(8, store.dailyLimits(longer)!!.remainingMinutes(media.name))
            val tomorrow = DailyLimits(configured, local.toLocalDate().plusDays(1), clock.encode())
            assertEquals(2, tomorrow.remainingMinutes(media.name))
            assertNull(store.dailyLimits(base, starting = true))
            assertEquals(2, store.dailyLimits(configured)!!.remainingMinutes(media.name))
        } finally { dir.deleteRecursively() }
    }
}
