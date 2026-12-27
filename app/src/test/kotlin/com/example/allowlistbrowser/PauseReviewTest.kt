package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PauseReviewTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = ZonedDateTime.parse("2026-12-26T19:15-08:00[America/Los_Angeles]")
    private val end = now.plusDays(2).withHour(7).withMinute(0)
    private val youtube = Request.Site(Entry("youtube.com", true))
    private val host = Request.Site(Entry("www.youtube.com"))
    private val page = Request.Page(Pages.Page("www.youtube.com", "/watch", "v=sample"))
    private val base = Settings(sites = listOf(youtube.entry), home = "")
    private val hours = TimeGroup("Media", listOf(TimeWindow(
        setOf(DayOfWeek.SATURDAY, DayOfWeek.MONDAY), LocalTime.of(7, 0), LocalTime.of(21, 0))))

    @Test fun allowlistedPageCanPauseOnItsOwnAndBecomeAPinBlockWithoutMovingIt() {
        val rules = base.editingGroup(null, hours, setOf(youtube.listKey))
        val policy = rules.policy { now }
        val actions = rules.blockListActions(false, true, host.name, page.page.url + "&token=private#here") {
            policy.pauseEnd(page.page.url)
        }!!
        assertTrue(rules.userMayBlock)
        assertEquals(page, actions.page)
        assertEquals(end, actions.opening)
        assertNull(rules.currentPageTarget("other.org", page.page.url))
        assertNull(rules.currentPageTarget(host.name, "https://www.youtube.com/a%2fb"))
        val saved = rules.withTemporaryBlock(page, end.toInstant())
        assertEquals(saved, Settings.decode(saved.encode()))
        assertFalse(saved.policy { now }.allowsPage(page.page.url))
        assertTrue(saved.policy { now }.allowsPage("https://www.youtube.com/watch?v=another"))
        assertTrue(saved.policy { end }.allowsPage(page.page.url))
        assertEquals(saved, saved.withTemporaryBlock(page, now.plusMinutes(5).toInstant()))
        assertNull(saved.policy { now }.pauseEnd(page.page.url))
        val kept = saved.withBlock(page, move = false)
        assertTrue(kept.temporaryBlocks().isEmpty())
        assertFalse(kept.policy { end }.allowsPage(page.page.url))
        assertEquals(rules, kept.withoutBlock(page))
    }

    @Test fun continuousAccessUsesLocalMidnightAndNeverAnUnrelatedWindow() {
        val s = base.copy(timeGroups = listOf(hours), generalAccessGroup = hours.name)
        val policy = s.policy { now }
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        assertEquals(midnight, policy.pauseEnd(youtube.reviewUrl!!))
        assertEquals("Pause until midnight", midnight.pauseAction())
        assertEquals(end, policy.pauseEnd("https://other.org/"))
        assertEquals("Pause until next opening", end.pauseAction())
        assertNull(base.policy { now }.pauseEnd("https://other.org/"))
        assertNull(s.assigning(youtube.listKey, hours).policy { now.plusHours(3) }.pauseEnd(youtube.reviewUrl!!))
        val paused = base.withTemporaryBlock(youtube, midnight.toInstant())
        assertEquals(base, paused.withoutTemporaryBlock(youtube))
        assertFalse(paused.policy { now }.allowsPage(page.page.url))
    }

    @Test fun pausingAnExplicitItemKeepsItsSelectorAfterBackupRemovalAndExpiry() {
        val item = Request.Page(Pages.Page("example.org", "/lesson", "id=2"))
        val s = base.adding(item)
        val target = s.currentPageTarget(item.name, item.page.url + "&session=private")!!
        assertEquals(item, target)
        val paused = s.withTemporaryBlock(target, end.toInstant())
        val copy = ListFile.encode(paused, null, emptyList(), "today", "1")
        assertFalse(copy.contains("private"))
        assertEquals(paused, ListFile.decode(copy).lists.single().settings)
        val removed = paused.withoutAllow(item)
        assertEquals(removed, Settings.decode(removed.encode()))
        val whole = removed.adding(Request.Site(Entry(item.name)))
        assertFalse(whole.policy { now }.allowsPage(item.page.url))
        assertTrue(whole.policy { now }.allowsPage("https://example.org/lesson?id=3"))
        assertEquals(s, paused.withoutExpiredBlocks(end.toInstant()))
        assertNull(Settings.decode(s.encode() + "block-item-until 12\thttps://example.org/lesson\n"))
    }

    @Test fun adminVisitExplainsBlockedRedirectAfterAChangeToGeneralAccess() {
        val pending = Settings.closed.withTemporaryBlock(host, end.toInstant())
        val public = pending.copy(timeGroups = listOf(hours), generalAccessGroup = hours.name)
        val redirect = "https://www.youtube.com/"
        assertTrue(public.policy { now }.generalAccessOpen())
        for (s in listOf(pending, public)) {
            assertNull(youtube.visitProblem(youtube.reviewUrl!!, s, now))
            val problem = youtube.visitProblem(redirect, s, now)!!
            assertEquals(end.toInstant(), problem.until)
            assertTrue(problem.reason.contains(host.name))
            assertFalse(s.policy { now }.allowsPage(redirect))
            assertNull(youtube.visitProblem(redirect, s.withoutTemporaryBlock(host), now))
            assertNull(youtube.visitProblem(redirect, s, end))
            assertTrue(youtube.visitProblem("https://other.org/", s, now)!!.reason.contains("outside"))
        }
        val paused = base.editingGroup(null, hours, setOf(youtube.listKey))
            .withGroupPause(hours, GroupPause(end.toInstant()))
        assertEquals(end.toInstant(), youtube.visitProblem(redirect, paused, now)?.until)
        assertNotNull(youtube.visitProblem(redirect, paused.withBlock(host, move = false), end))
    }

    @Test fun currentOverlapsIncludeBothScopesAndIgnoreExpiredAndUnrelatedBlocks() {
        val s = base.copy(timeGroups = listOf(hours), pages = listOf(page.page))
            .withBlock(host, move = false).assigningBlock(host, hours)
            .withBlock(Request.Site(Entry("example.org")), move = false)
            .withTemporaryBlock(page, end.toInstant())
        assertEquals(listOf(AdminReview.Conflict(page, until = end.toInstant()),
            AdminReview.Conflict(host, during = hours.name)), AdminReview.conflicts(s, now.toInstant()))
        assertEquals(host, AdminReview.conflicts(s, end.toInstant()).single().target)
        val onlyPage = s.withoutAllow(youtube)
        assertTrue(AdminReview.conflicts(onlyPage, now.toInstant()).any { it.target == host })
        val blockedFirst = Settings.closed.withBlock(host, move = false)
        assertTrue(AdminReview.changes(blockedFirst, blockedFirst.adding(youtube)).any { it.contains("existing block") })
    }

    @Test fun itemConflictsIncludeCompatibleSelectorsAndExcludeDifferentVideos() {
        val allowed = Pages.Page("example.org", "/lesson", "id=2")
        val rules = Settings.closed.copy(pages = listOf(allowed, page.page))
        assertTrue(rules.overlapsAllowlist(Request.Page(allowed.copy(query = "part=1"))))
        assertFalse(rules.overlapsAllowlist(Request.Page(allowed.copy(query = "id=3"))))
        assertFalse(rules.overlapsAllowlist(Request.Page(page.page.copy(query = "v=other"))))
    }

    @Test fun oneChangePerDecisionAndNoPrivatePageDetailsInThePauseHistory() {
        val future = Instant.now().plusSeconds(3600)
        val paused = base.withTemporaryBlock(page, future)
        val history = AdminReview.changes(base, paused).single()
        assertTrue(history.contains("Allowlisted") && history.contains(page.name))
        assertFalse(history.contains("sample"))
        val kept = paused.withBlock(page, move = false)
        val upgrade = AdminReview.changes(paused, kept).single()
        assertTrue(upgrade.contains("changed to block") && upgrade.contains("allowlist"))
        assertFalse(upgrade.contains("sample"))
        assertTrue(AdminReview.conflicts(paused, future).isEmpty())
        val review = AdminReview(folder.root)
        review.changed(history)
        review.login(listOf(hours))
        val past = AdminReview(folder.root).report(emptyList(), previous = true)
        assertTrue(past.changes.single().contains(history))
        assertEquals(AdminReview.GroupTime(hours.name, "0 min", "0 min"), past.groups.single())
        assertTrue(review.report(emptyList(), previous = false).changes.isEmpty())
    }

    @Test fun frozenTotalsKeepSeparateGroupsAndDaysWithoutUse() {
        val review = AdminReview(folder.root)
        review.charge(setOf("Study", hours.name), 1_800_000L, now)
        review.charge(setOf(hours.name), 3_600_000L, now.plusDays(2))
        review.login(listOf(hours), end.toLocalDate())
        val report = AdminReview(folder.root).report(emptyList(), previous = true)
        assertEquals(3L, report.days)
        assertEquals(listOf(AdminReview.GroupTime("Media", "30 min", "1 h 0 min"),
            AdminReview.GroupTime("Study", "10 min", "30 min")), report.groups)
        val search = settingsIndex(true, true)
        assertEquals(SettingsActivity.Screen.BLOCK_LIST, search.matching("undo temporary block").single().screen)
        assertTrue(search.matching("allowlist conflicts").single().screen == SettingsActivity.Screen.REVIEW)
    }
}
