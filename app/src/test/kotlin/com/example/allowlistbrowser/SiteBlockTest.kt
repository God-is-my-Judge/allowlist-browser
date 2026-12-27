package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class SiteBlockTest {
    private val host = Request.Site(Entry("www.example.org"))
    private val site = Request.Site(Entry("example.org", subdomains = true))
    private val page = Pages.Page(host.name, "/notes")
    private val base = Settings(listOf(site.entry), home = "")
    private val now = ZonedDateTime.parse("2026-12-25T15:30Z")
    private val until = now.plusHours(1).toInstant()
    private val hours = TimeGroup("Reading", listOf(
        TimeWindow(DayOfWeek.values().toSet(), LocalTime.of(15, 0), LocalTime.of(17, 0))))

    @Test fun theAdminRuleGatesBothPauseAndBlockBeforeLookingUpHours() {
        val locked = base.copy(userMayBlock = false, timeGroups = listOf(hours), generalAccessGroup = hours.name)
        assertNull(locked.blockListActions(false, true, host.name) { error("No lookup when locked") })
        val actions = locked.blockListActions(true, true, host.name) { now }!!
        assertEquals(listOf(site, host), actions.targets)
        assertEquals(listOf(hours), actions.groups)
        assertTrue(actions.canPause)
    }

    @Test fun pauseUsesOnlyEligibleTargetsWithARealOpening() {
        val regular = base.blockListActions(false, true, host.name) { null }!!
        assertEquals(listOf(site, host), regular.targets)
        assertFalse(regular.canPause)
        val partial = base.withBlock(host, move = false).blockListActions(false, true, host.name) { now }!!
        assertEquals(listOf(site), partial.targets)
        assertEquals(now, partial.opening)
        assertTrue(partial.canPause)
        val absent = base.blockListActions(false, true, null) { error("No current page") }!!
        assertTrue(absent.targets.isEmpty())
        assertFalse(absent.canPause)
    }

    @Test fun onlySavedAssignedUnpausedGroupsAreOfferedWithoutAnOpenPage() {
        val unused = hours.copy(name = "Unused")
        val timed = base.copy(timeGroups = listOf(unused, hours)).assigning(site.listKey, hours)
        fun choices(s: Settings, saved: Boolean = true) = s.blockListActions(false, saved, null) { null }!!
        assertEquals(listOf(hours), choices(timed).groups)
        assertFalse(choices(timed, saved = false).canPause)
        assertFalse(choices(timed.withGroupPause(hours, GroupPause(null))).canPause)
        assertEquals(listOf(unused, hours), choices(timed.copy(generalAccessGroup = unused.name)).groups)
    }

    @Test fun siteAndExactHostStayDistinctEvenAtTheRootAndOnWww() {
        assertEquals(listOf(site, host), base.currentBlockTargets("WWW.Example.org."))
        assertEquals(listOf(site, Request.Site(Entry("example.org"))), base.currentBlockTargets("example.org"))
        assertEquals(listOf(Request.Site(Entry("bbc.co.uk", true)), Request.Site(Entry("news.bbc.co.uk"))),
            base.currentBlockTargets("news.bbc.co.uk"))
        assertEquals(listOf(Request.Site(Entry("author.github.io"))), base.currentBlockTargets("author.github.io"))
        for (bad in listOf(null, "https://example.org/path", "*.example.org", "127.0.0.1", "user@example.org"))
            assertTrue(base.currentBlockTargets(bad).isEmpty())
    }

    @Test fun permanentBlocksKeepTheAllowlistAndRespectUserChosenScope() {
        val timed = base.copy(timeGroups = listOf(hours)).assigning(site.listKey, hours)
        val exact = timed.withBlock(host, move = false)
        assertEquals(timed.hours, exact.hours)
        assertEquals(timed.sites, exact.sites)
        assertEquals(listOf(site), exact.currentBlockTargets(host.name))
        val p = exact.policy { now }
        assertFalse(p.allowsPage(page.url))
        assertFalse(p.allowsPage("http://www.example.org/elsewhere"))
        assertTrue(p.allowsPage("https://example.org/"))
        assertTrue(p.allowsPage("https://child.www.example.org/"))
        assertTrue(p.allowsPage("https://m.example.org/"))
        val whole = timed.withBlock(site, move = false)
        assertTrue(whole.currentBlockTargets(host.name).isEmpty())
        assertFalse(whole.policy { now }.allowsPage("https://m.example.org/"))
        assertTrue(timed.overlapsAllowlist(host))
        val onlyPage = Settings(emptyList(), home = "", pages = listOf(page))
        assertTrue(onlyPage.overlapsAllowlist(site))
        assertTrue(onlyPage.overlapsAllowlist(host))
        assertFalse(onlyPage.overlapsAllowlist(Request.Site(Entry("example.org"))))
        assertEquals(Request.Page(page), base.blockTarget(page.url + "?ref=search"))
    }

    @Test fun temporarySiteFollowsTheCurrentPagesOpeningAndSurvivesBackup() {
        val rules = base.copy(timeGroups = listOf(hours), pages = listOf(page), alsoAllow = listOf(Entry("other.org")))
            .assigning(page.url, hours)
        val end = rules.policy { now }.nextScheduledOpening(page.url)!!
        assertEquals(now.plusDays(1).withMinute(0), end)
        val blocked = rules.copy(siteBlockUntil = mapOf(site.entry to end.toInstant()))
        val read = ListFile.decode(ListFile.encode(blocked, null, emptyList(), "today", "test")).lists.single().settings
        assertEquals(blocked, read)
        val p = read.policy { now }
        assertEquals(end.toLocalDateTime(), p.nextOpening("https://m.example.org/news"))
        assertFalse(p.allowsPage("https://example.org/"))
        assertFalse(p.allowsDownload(page.url))
        assertFalse(p.allowsFrame("https://m.example.org/embed"))
        assertFalse(p.allowsPart("https://www.example.org/pic"))
        assertTrue(p.allowsPart("https://other.org/pic"))
        assertFalse(p.allowsPart("https://other.org/pic", page.url))
        assertTrue(read.policy { end }.allowsPage(page.url))
        assertEquals(rules, read.withoutExpiredBlocks(end.toInstant()))
        assertEquals(rules, read.withoutTemporaryBlock(site))
        assertTrue(read.withBlock(site, move = false).siteBlockUntil.isEmpty())
    }

    @Test fun generalAccessAndIndependentOverlappingBlocksNeverShortenABlock() {
        val free = base.copy(timeGroups = listOf(hours), generalAccessGroup = hours.name)
        val old = free.copy(blockUntil = mapOf(page to until.plusSeconds(120)),
            siteBlockUntil = mapOf(site.entry to until, host.entry to until.plusSeconds(60)))
        val r = Settings.decode(old.encode())!!
        assertEquals(3, r.temporaryBlocks().size)
        assertTrue(r.policy { now }.allowsPage("https://notexample.org/"))
        assertFalse(r.policy { now }.allowsPage("https://sub.example.org/"))
        val firstEnd = until.atZone(now.zone)
        val p = r.policy { firstEnd }
        assertTrue(p.allowsPage("https://m.example.org/"))
        assertFalse(p.allowsPage("https://www.example.org/"))
        assertEquals(firstEnd.plusMinutes(2).toLocalDateTime(), p.nextOpening(page.url))
        assertEquals(2, r.withoutExpiredBlocks(until).temporaryBlocks().size)
        assertEquals(free, r.withoutTemporaryBlock(site).withoutTemporaryBlock(host).withoutTemporaryBlock(Request.Page(page)))
        val pending = base.withPendingBlocks(r)
        assertTrue(pending.needsFreshDecisions())
        assertFalse(pending.policy { now }.allowsPage("https://example.org/"))
        assertTrue(pending.withoutExpiredBlocks(until.plusSeconds(120)).temporaryBlocks().isEmpty())
    }

    @Test fun temporaryHostRestrictsOffListVisitsAndAdminPreviewsUntilExpiry() {
        val free = Settings(emptyList(), home = "", timeGroups = listOf(hours), generalAccessGroup = hours.name)
        val opening = free.policy { now }.nextScheduledOpening(page.url)!!
        val blocked = free.copy(siteBlockUntil = mapOf(host.entry to opening.toInstant()))
        assertFalse(blocked.policy { now }.allowsPage(page.url))
        assertTrue(blocked.policy { now }.allowsPage("https://m.example.org/"))
        assertTrue(blocked.policy { opening }.allowsPage(page.url))
        val future = base.copy(siteBlockUntil = mapOf(host.entry to Instant.now().plusSeconds(3600)))
        assertFalse(site.canVisit(page.url, future))
        assertTrue(site.canVisit("https://m.example.org/", future))
        assertTrue(site.canVisit(page.url, base.copy(siteBlockUntil = mapOf(host.entry to Instant.EPOCH))))
    }

    @Test fun aTemporaryHostBlockDoesNotReplaceWeeklyBlockedHours() {
        val weekly = base.copy(timeGroups = listOf(hours)).withBlock(host, move = false).assigningBlock(host, hours)
        val rules = weekly.copy(siteBlockUntil = mapOf(host.entry to until))
        assertNull(rules.problem())
        assertEquals(listOf(site), rules.currentBlockTargets(host.name))
        assertFalse(rules.policy { until.atZone(now.zone) }.allowsPage(page.url))
        assertTrue(rules.policy { now.withHour(17) }.allowsPage(page.url))
        assertEquals(weekly, rules.withoutTemporaryBlock(host))
        assertEquals(weekly, rules.withoutExpiredBlocks(until))
        assertEquals(listOf(site, host), weekly.currentBlockTargets(host.name))
    }

    @Test fun invalidOrDuplicateSavedSiteBlocksAreRejected() {
        for (value in listOf("abc\texample.org", "0\texample.org", "1\t*.", "1\thttps://example.org/",
            "1\twww.example.org/path", "1\t*.example.org\nblock-site-until 2\t*.example.org"))
            assertNull(Settings.decode(base.encode() + "block-site-until $value\n"))
    }

    @Test fun engineBlocksBeforeGeneralAccessAndHonorsTheSameExpiry() {
        val blocks = mapOf(site.entry to until, Entry("other.org") to until)
        for (hosts in listOf(null, listOf(site.entry))) {
            val pac = GeckoConfig.pac(hosts, generalAccess = hours, siteBlockUntil = blocks)
            val check = "if(t.getTime()<${until.toEpochMilli()}){var e=['other.org'],s=['example.org']"
            assertTrue(pac.indexOf(check) in 1 until pac.indexOf("return 'DIRECT'"))
        }
    }

    @Test fun searchFindsBothShortcutsAndManualPageBlocking() {
        val index = settingsIndex(true, true)
        for (name in listOf("Block this site", "Block this host", "Block an address")) {
            assertTrue(index.matching(name).any { it.name == name && it.screen == SettingsActivity.Screen.BLOCK_LIST })
        }
        assertEquals("Block an address", index.matching("block this page").single().name)
    }
}
