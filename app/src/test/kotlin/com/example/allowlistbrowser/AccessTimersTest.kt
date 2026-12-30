package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class AccessTimersTest {
    private val base = Settings(emptyList(), home = "")
    private val now = ZonedDateTime.parse("2026-12-28T14:48:23.123Z")
    private val start = now.toInstant()
    private val end = now.plusMinutes(15).toInstant()
    private val host = Request.Site(Allowlist.Entry("news.example.org"))
    private val site = Request.Site(Allowlist.Entry("example.org", true))
    private val url = "https://news.example.org/story"
    private val page = Request.pageOf(url)!!
    private val hours = TimeGroup("Class", listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.NOON, LocalTime.of(15, 0))))
    private fun allow(r: Request = host, s: Settings = base, minutes: Int = 15) =
        AccessTimers.allow(s, r, minutes, true, false, start)!!
    private fun block(r: Request = host, s: Settings = base, minutes: Int = 15) =
        AccessTimers.block(s, r, minutes, false, start)!!

    @Test fun noUntrustedTimeNoApprovalAndNeverDuringFirstWait() {
        assertNull(AccessTimers.allow(base, host, 5, false, false, start))
        assertNull(AccessTimers.allow(base, host, 5, true, true, start))
        assertNull(AccessTimers.allow(base, host, 5, true, false, null))
        assertNull(AccessTimers.block(base, host, 5, true, null))
        assertNull(AccessTimers.block(base, host, -2, false, start))
        assertNull(AccessTimers.allow(base, host, 0, true, false, start))
        assertNull(AccessTimers.allow(base.adding(host), page, 1, true, false, start))
        assertNull(AccessTimers.allow(base.withBlock(site), host, 1, true, false, start))
        assertNull(AccessTimers.allow(block(), host, 1, true, false, start))
        assertNull(AccessTimers.allow(base, Request.Extra(host.listKey, site.entry), 2, true, false, start))
        assertTrue(base.withPendingBlocks(allow()).allowUntil.isEmpty())
        assertFalse(base.adding(site).withPendingBlocks(block()).policy { now }.allowsPage(url))
    }

    @Test fun blockStartsWithoutPinButCannotBeShortenedOrRemoved() {
        val s = block(s = base.adding(host))
        assertNull(AccessTimers.block(base.copy(userMayBlock = false), host, 5, false, start))
        assertNotNull(AccessTimers.block(base.copy(userMayBlock = false), host, 5, true, start))
        assertNull(AccessTimers.block(s, host, 14, false, start))
        assertNull(AccessTimers.end(s, host, end, block = true, admin = false))
        assertNotNull(AccessTimers.end(s, host, end, block = true, admin = true))
        val extended = block(host, s, 20)
        assertNull(AccessTimers.end(extended, host, end, block = true, admin = true))
        assertFalse(extended.policy { now.plusMinutes(15) }.allowsPage(url))
        assertTrue(extended.policy { now.plusMinutes(20) }.allowsPage(url))
        assertFalse(s.withoutExpiredBlocks(end).temporaryBlocks().containsKey(host))
    }

    @Test fun quickPinAndCodeBothEndOnlyThePauseEvenOnAnUnlistedAddress() {
        for (original in listOf(base, allow(site), allow(host), base.adding(site))) {
            val paused = block(host, original)
            val action = paused.quickAllow(host)!!
            assertFalse(action.addsToList)
            assertFalse(action.canSetTimer)
            assertEquals(original, action.applyTo(paused))
            assertEquals(original, TimerApproval.Resume(host, end).applyTo(paused, start, false))
            assertNull(action.applyTo(block(host, paused, 20)))
        }
    }

    @Test fun strongerRulesSurviveTimersAndWeakerRulesDoNotRevive() {
        val first = allow()
        val locked = first.withBlock(site, move = false)
        assertTrue(locked.allowUntil.isEmpty())
        assertFalse(locked.withoutBlock(site).policy { now }.allowsPage(url))
        val narrower = first.withBlock(page, move = false)
        assertFalse(narrower.policy { now }.allowsPage(url))
        assertTrue(narrower.policy { now }.allowsPage("https://news.example.org/else"))
        val kept = first.adding(host)
        assertTrue(kept.allowUntil.isEmpty())
        assertTrue(kept.policy { now.plusDays(1) }.allowsPage(url))
        val upgraded = block(s = kept).withBlock(host, move = false)
        assertTrue(upgraded.temporaryBlocks().isEmpty())
        assertFalse(upgraded.withoutExpiredBlocks(end).policy { now.plusDays(1) }.allowsPage(url))
        assertFalse(block(s = kept).withBlock(site, move = false).withoutExpiredBlocks(end).policy { now.plusDays(1) }.allowsPage(url))
        assertFalse(block(s = kept).withoutAllow(host).withoutExpiredBlocks(end).policy { now.plusDays(1) }.allowsPage(url))
        assertNull(AccessTimers.end(first.copy(userMayRemove = false), host, end, false, false))
        assertEquals(base, AccessTimers.end(first, host, end, false, false))
    }

    @Test fun pageScopeAndOpenContentCloseAtTheExactDeadline() {
        var at = now
        val s = allow(page)
        val p = s.policy { at }
        val opened = OpenPageAccess { p }
        assertTrue(s.needsFreshDecisions())
        assertEquals(36_877L, AccessTimers.nextCheck(s, start))
        assertEquals(123L, AccessTimers.nextCheck(s, end.minusMillis(123)))
        assertTrue(p.allowsPage("$url/read"))
        assertFalse(p.allowsPage("https://news.example.org/else"))
        assertFalse(p.allowsPage("https://m.news.example.org/story"))
        assertFalse(opened.allowsFrame("https://news.example.org/frame", url))
        assertTrue(opened.allowsPart("https://news.example.org/picture.jpg", url))
        assertTrue(opened.allowsFrame(url, url))
        at = now.plusMinutes(15).minusNanos(1)
        assertTrue(opened.allowsDownload(url))
        assertNull(opened.pageProblem(url))
        at = now.plusMinutes(15).withZoneSameInstant(ZoneId.of("Asia/Taipei"))
        assertEquals("Temporary access has ended.", opened.pageProblem(url))
        assertFalse(opened.allowsDownload(url))
        assertFalse(opened.allowsPart("https://news.example.org/picture.jpg", url))
        assertFalse(opened.allowsFrame("about:blank", url))
        assertFalse(opened.allowsFrame(url, url))
        assertEquals(base, s.withoutExpiredBlocks(end))
    }

    @Test fun blockedNoticeWaitsForTheLastMatchingPauseAndChecksOtherRulesAgain() {
        var at = now
        val s = block(page, block(site, base.adding(site), 5), 15)
        val p = s.policy { at }
        assertEquals(end, p.temporaryBlockEnd(url))
        assertEquals(start.plusSeconds(300), p.temporaryBlockEnd("https://example.org/other"))
        assertNull(p.temporaryBlockEnd("https://other.example.net"))
        at = now.plusMinutes(5)
        assertFalse(p.allowsPage(url))
        assertTrue(p.allowsPage("https://example.org/other"))
        at = now.plusMinutes(15)
        assertNull(p.temporaryBlockEnd(url))
        assertTrue(p.allowsPage(url))
        assertFalse(s.withBlock(host, move = false).policy { at }.allowsPage(url))
    }

    @Test fun networkTimeUnavailableClosesOnlyAffectedPermissions() {
        val normal = "https://example.net/"
        val s = allow(s = base.adding(Request.parse(normal)!!))
        val p = s.policy { null }
        assertTrue(p.allowsPage(normal))
        assertEquals(ScheduleTime.UNAVAILABLE, p.pageProblem(url))
        assertTrue(p.keepClosedTab(url))
        assertFalse(p.allowsDownload(url))
        assertFalse(p.allowsPart(url, normal))
        assertFalse(block(s = base.adding(host)).policy { null }.allowsPage(url))
        assertEquals(s, s.withoutExpiredBlocks(null))
        assertTrue(s.policy { now }.allowsPage(url))
    }

    @Test fun helpersExpireAndProxyTestsBlocksBeforePermissions() {
        val video = Request.pageOf("https://www.youtube.com/watch?v=ABC123")!!
        val s = allow(video)
        val media = "https://test.googlevideo.com/file"
        assertTrue(s.policy { now }.allowsPart(media, video.listKey))
        assertFalse(s.policy { now }.allowsFrame(media, video.listKey))
        assertFalse(s.policy { now.plusMinutes(15) }.allowsPart(media, video.listKey))
        assertFalse(s.withBlock(Request.parse("googlevideo.com")!!).policy { now }.allowsPart(media))
        val hosts = TemporaryAccess(s.allowUntil).hosts()
        val script = GeckoConfig.pac(emptyList(), blocked = listOf(host.entry), temporaryHosts = hosts, clock = ProxyTime(now, 0))
        assertTrue(script.contains("t.getTime()<${end.toEpochMilli()}"))
        assertTrue(script.indexOf(host.name) in 0 until script.indexOf("googlevideo.com"))
        assertFalse(GeckoConfig.pac(emptyList(), temporaryHosts = hosts, clock = null).contains("googlevideo.com"))
        assertTrue(s.allHosts().none { it.host.contains("youtube") || it.host.contains("googlevideo") })
    }

    @Test fun scheduledRestrictionsAndDailyMinutesStillWinOverBroaderGrant() {
        val limited = hours.copy(limit = DailyLimit(1, 0))
        val s = allow(site, base.adding(page).copy(timeGroups = listOf(limited)).assigning(page.listKey, limited))
        assertFalse(s.canRemoveWithoutPin(page))
        assertFalse(s.policy { now.plusMinutes(13) }.allowsPage(url))
        assertTrue(s.policy { now.plusMinutes(13) }.allowsPage("https://example.org/"))
        assertFalse(s.withGroupPause(limited, GroupPause(null)).policy { now }.allowsPage(url))
        val meter = DailyLimits(s, now.toLocalDate())
        meter.update(listOf(url), 0, now)
        meter.update(listOf(url), 60_000, now.plusMinutes(1))
        assertFalse(s.policy(limits = meter) { now.plusMinutes(1) }.allowsPage(url))
        val denied = allow(site).withBlock(host).copy(timeGroups = listOf(hours)).assigningBlock(host, hours)
        assertFalse(denied.policy { now }.allowsPage(url))
        assertTrue(denied.policy { now.plusMinutes(13) }.allowsPage(url))
    }

    @Test fun generalAccessCanRemainOpenButDoesNotGrantADownload() {
        val group = hours.copy(limit = DailyLimit(2, 0))
        val s = allow(host, base.copy(timeGroups = listOf(group), generalAccessGroup = group.name), 1)
        val m = DailyLimits(s, now.toLocalDate())
        m.update(listOf(url), 1_000L, now)
        m.update(listOf(url), 61_000L, now.plusMinutes(1))
        assertEquals(2, m.remainingMinutes(group.name))
        val p = s.policy(limits = m) { now.plusMinutes(1) }
        assertTrue(p.allowsPage(url))
        assertFalse(p.allowsDownload(url))
        m.update(listOf(url), 121_000L, now.plusMinutes(2))
        assertEquals(1, m.remainingMinutes(group.name))
        assertFalse(s.policy(GeneralAccessPause.UntilPin) { now.plusMinutes(1) }.allowsPage(url))
    }

    @Test fun backupsCannotReplayTimedGrantsAndLocalRestorePreservesAbsoluteExpiry() {
        val s = block(site, allow(page))
        assertEquals(s, Settings.decode(s.encode()))
        val copy = ListFile.encode(s, null, emptyList(), "today", "test")
        assertFalse(copy.contains("allow-until"))
        val restored = ListFile.decode(copy).lists.single().settings
        assertTrue(restored.allowUntil.isEmpty())
        assertEquals(s.temporaryBlocks(), restored.temporaryBlocks())
        assertTrue(ListFile.decode(copy.replace("home ", "allow-until 9000000000000\tsite other.example\nhome ")).lists.isEmpty())
        assertNull(Settings.decode(s.encode()+"allow-until 123\tpage ${page.listKey}\n"))
        assertNull(Settings.decode(base.encode()+"allow-until 123\twith fake.org cdn.org\n"))
        assertNull(Settings.decode(base.encode()+"allow-until -1\tsite *.bad.org\n"))
        assertEquals(base, s.withoutExpiredBlocks(end))
    }

    @Test fun oneCodeActionIsBoundToTheAddressScopeTimeAndPriorRule() {
        val grant = TimerApproval.Allow(host, 15)
        val resume = TimerApproval.Resume(host, end)
        val actions = listOf(grant, resume, TimerApproval.Allow(host, 16), TimerApproval.Allow(site, 15),
            TimerApproval.Allow(host, 15, end), TimerApproval.Resume(host, end.plusSeconds(1)), TimerApproval.Allow(page, 15))
        assertEquals(actions.size, actions.map { it.reservation() }.distinct().size)
        assertFalse(actions.any { it.reservation().contains("example") })
        assertFalse(Totp.canReserve(35, 34, 35, grant.reservation(), resume.reservation()))
        assertNull(grant.applyTo(base, start, true))
        assertNull(grant.applyTo(base, null, false))
        assertEquals(allow(), grant.applyTo(base, start, false))
        assertNull(grant.applyTo(allow(), start, false))
        assertNull(resume.applyTo(block(minutes = 16), start, false))
        assertNull(resume.applyTo(block().withBlock(host), start, false))
        assertNull(resume.applyTo(block(), end, false))
        val other = block(site, block())
        assertEquals(block(site), resume.applyTo(other, start, false))
        assertFalse(allow(host).withBlock(site).quickAllow(site)!!.canSetTimer)
    }
}
