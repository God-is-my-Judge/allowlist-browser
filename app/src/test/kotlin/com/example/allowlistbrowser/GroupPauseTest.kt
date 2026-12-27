package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class GroupPauseTest {
    private val now = ZonedDateTime.parse("2026-12-24T15:15:00-08:00[America/Los_Angeles]")
    private fun window(start: Int, stop: Int) =
        TimeWindow(DayOfWeek.values().toSet(), LocalTime.of(start, 0), LocalTime.of(stop, 0))
    private val videos = TimeGroup("Videos", listOf(window(15, 17), window(16, 18), window(20, 21)))
    private val video = "https://m.video.example/player"
    private val listed = "https://other.example/"
    private val offList = "https://news.example/"
    private val reading = Pages.Page("other.example", "/reading")
    private val rules = Settings(listOf(Entry("video.example", true), Entry("other.example")), home = "",
        pages = listOf(reading), timeGroups = listOf(videos), generalAccessGroup = videos.name)
        .assigning("*.video.example", videos).assigning(reading.url, videos)

    @Test fun pausingAGroupAlsoSuspendsItsGeneralAccessButLeavesScheduledBlocksInForce() {
        val end = videos.pauseEnd(now)!!
        assertEquals(now.withHour(20).withMinute(0), end)
        val blocked = Request.Site(Entry("blocked.example"))
        val before = rules.withBlock(blocked, move = false).assigningBlock(blocked, videos)
        val paused = before.withGroupPause(videos, GroupPause(end.toInstant()))
        assertEquals(paused, Settings.decode(paused.encode()))
        var at = now
        val policy = paused.policy { at }
        for (url in listOf(video, reading.url, offList)) {
            assertFalse(policy.allowsPage(url))
            assertFalse(policy.allowsFrame(url, listed))
            assertFalse(policy.allowsPart(listed, url))
            assertFalse(policy.allowsDownload(url))
            assertEquals(end.toLocalDateTime(), policy.nextOpening(url))
        }
        assertTrue(policy.allowsPage(listed))
        assertEquals("On the block list during these hours.", policy.pageProblem("https://blocked.example/"))
        at = end
        assertTrue(policy.allowsPage(video))
        assertTrue(policy.allowsPage(offList))
        assertFalse(policy.allowsPage("https://blocked.example/"))
        assertEquals(before, paused.withoutExpiredBlocks(at.toInstant()))
    }

    @Test fun anAdminPauseSurvivesRenameAndSeparateGeneralAccessControls() {
        val paused = rules.withGroupPause(videos, GroupPause(null))
        val saved = Settings.decode(paused.encode())!!
        val renamed = saved.replacingGroup(saved.timeGroups.single(), videos.copy(name = "Watch"))
        val group = renamed.timeGroups.single()
        val later = now.plusWeeks(2)
        assertTrue(group.pausedAt(later))
        assertNull(renamed.policy { later }.nextOpening(video))
        assertFalse(renamed.policy { later }.allowsPage(offList))
        assertFalse(renamed.canRemoveWithoutPin(Request.Page(reading)))
        val resumed = renamed.withGroupPause(group, null).policy(GeneralAccessPause.UntilPin) { later }
        assertTrue(resumed.allowsPage(video))
        assertFalse(resumed.allowsPage(offList))
        assertNull(Settings.decode(paused.encode() + "group-pause admin\tVideos\n"))
        assertNull(Settings.decode(paused.encode() + "group-pause admin\tUnknown\n"))
    }

    @Test fun aMinutesOnlyPauseEndsAtLocalMidnightAndDoesNotConsumeOrRestoreTime() {
        val group = TimeGroup("Videos", emptyList(), DailyLimit(30, 0))
        val base = rules.copy(generalAccessGroup = null, timeGroups = listOf(group))
        val clock = DailyLimits(base, now.toLocalDate())
        clock.update(listOf(video), 0, now)
        clock.update(emptyList(), 60_000, now.plusMinutes(1))
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        assertEquals(midnight, group.pauseEnd(now))
        val paused = base.withGroupPause(group, GroupPause(midnight.toInstant()))
        val held = DailyLimits(paused, now.toLocalDate(), clock.encode())
        held.update(listOf(video), 0, now.plusMinutes(2))
        held.update(emptyList(), 60_000, now.plusMinutes(3))
        assertEquals(clock.encode(), held.encode())
        assertEquals(29, held.remainingMinutes(group.name))
        assertEquals(midnight.toLocalDateTime(), paused.policy { now }.nextOpening(video))
        assertTrue(paused.policy { midnight }.allowsPage(video))
        assertTrue(paused.scheduledAllowedSites().isNotEmpty())
    }
}
