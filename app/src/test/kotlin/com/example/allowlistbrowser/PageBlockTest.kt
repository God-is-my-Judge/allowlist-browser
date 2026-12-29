package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class PageBlockTest {
    private val now = ZonedDateTime.parse("2026-11-23T16:15Z")
    private fun window(start: String, end: String) =
        TimeWindow(DayOfWeek.values().toSet(), LocalTime.parse(start), LocalTime.parse(end))

    private val general = TimeGroup("Free time", listOf(window("15:00", "17:00"), window("18:00", "20:00")))
    private val hours = TimeGroup("Study", listOf(window("16:00", "17:00"), window("16:30", "19:00")))
    private val quiet = TimeGroup("Dinner", listOf(window("17:00", "18:30")))
    private val page = Pages.Page("www.example.org", "/notes")
    private val saved = Settings(listOf(Entry("example.org", true)), home = "",
        timeGroups = listOf(general, hours, quiet), generalAccessGroup = general.name)
    private val timed = saved.assigning("*.example.org", hours)

    @Test fun onlyAnActualReopeningOfTheCurrentPageQualifies() {
        val p = timed.policy { now }
        assertNull(p.nextOpening(page.url))
        assertEquals(now.plusDays(1).withMinute(0), p.nextScheduledOpening(page.url))
        assertEquals(now.withHour(18).withMinute(0), p.nextScheduledOpening("https://other.org/"))
        assertNull(saved.policy { now }.nextScheduledOpening(page.url))
        assertNull(saved.policy(GeneralAccessPause.UntilPin) { now }.nextScheduledOpening("https://other.org/"))
        assertNull(timed.policy { now.withHour(20) }.nextScheduledOpening(page.url))
        val nights = TimeGroup("Late", listOf(window("22:30", "01:30")))
        val late = saved.copy(timeGroups = saved.timeGroups + nights).assigning("*.example.org", nights)
        assertEquals(now.withHour(22).withMinute(30), late.policy { now.withHour(0) }.nextScheduledOpening(page.url))
    }

    @Test fun temporaryBlockPersistsAndExpiresWithoutTouchingRecurringRulesOrOtherPages() {
        val r = Request.Page(page)
        val weekly = timed.withBlock(r, move = false).assigningBlock(r, quiet)
        val opening = weekly.policy { now }.nextScheduledOpening(page.url)!!
        assertEquals(now.withHour(18).withMinute(30), opening)
        val settings = weekly.copy(blockUntil = mapOf(page to opening.toInstant()))
        val read = Settings.decode(settings.encode())!!
        assertEquals(settings, read)
        var at = now
        val p = read.policy { at }
        assertEquals(opening.toLocalDateTime(), p.nextOpening(page.url))
        assertFalse(p.allowsPage(page.url + "?source=x"))
        assertFalse(p.allowsFrame(page.url))
        assertFalse(p.allowsPart("https://example.org/pic", page.url))
        assertFalse(p.allowsDownload(page.url))
        assertTrue(p.allowsPage("https://www.example.org/other"))
        assertTrue(p.allowsPage("https://other.org/"))
        at = opening.minusNanos(1)
        assertFalse(p.allowsPage(page.url))
        at = opening
        assertTrue(p.allowsPage(page.url))
        assertEquals(weekly, read.withoutExpiredBlocks(at.toInstant()))
        at = now.plusDays(1)
        assertTrue(p.allowsPage(page.url))
        at = at.withHour(17)
        assertFalse(p.allowsPage(page.url))
        assertTrue(read.withBlock(r, move = false).blockUntil.isEmpty())
    }

    @Test fun homepageBlockRoundTripsWithoutBecomingAWholeSiteBlock() {
        val root = Pages.Page.currentForBlock("https://example.org/?token=secret#fragment")!!
        val r = Request.Page(root)
        assertEquals("https://example.org/", root.url)
        assertNull(Pages.Page.parse(root.url))
        assertTrue(saved.overlapsAllowlist(r))
        val blocked = saved.withBlock(r, move = false).recordingAdditions(saved)
        val read = Settings.decode(blocked.encode())!!
        assertEquals(blocked, read)
        assertEquals(saved.sites, read.sites)
        val p = read.policy { now }
        assertFalse(p.allowsPage("http://example.org"))
        assertFalse(p.allowsPage(root.url + "?x=1"))
        assertTrue(p.allowsPage(root.url + "study"))
        assertFalse("the same homepage", p.allowsPage("https://www.example.org/"))
        assertTrue("another part of the site", p.allowsPage("https://news.example.org/"))
        val during = read.assigningBlock(r, quiet).policy { now.withHour(17) }
        assertFalse(during.allowsPage(root.url))
        assertTrue(during.allowsPage(root.url + "study"))
        assertTrue(read.withoutBlock(r).policy { now }.allowsPage(root.url))
    }

    @Test fun blockTargetOmitsPrivateParametersAndPreservesIndividualYouTubeItems() {
        assertEquals(page.url, saved.pageForBlocking(page.url + "?token=private#note"))
        assertNull(saved.pageForBlocking("https://example.org/unsafe%2fpath"))
        assertNull(saved.pageForBlocking("https://example.org/unsafe%25path"))
        assertNull(saved.pageForBlocking("about:blank"))
        assertNull(saved.pageForBlocking("https://example.org:8443/path"))
        val video = "https://m.youtube.com/watch?v=abcdefghijk"
        assertEquals(video, saved.pageForBlocking("$video&t=30&session=private"))
        val block = Request.Page(Pages.Page.currentForBlock(video)!!)
        assertFalse(saved.overlapsAllowlist(block))
        val p = saved.withBlock(block, move = false).policy { now }
        assertFalse(p.allowsPage("$video&t=60"))
        assertTrue(p.allowsPage("https://m.youtube.com/watch?v=other"))
        val item = Pages.Page("other.org", "/study", "id=2")
        val specific = saved.copy(pages = listOf(item)).assigning(item.url, hours)
        assertEquals(item.url, specific.pageForBlocking(item.url + "&token=private"))
        assertTrue(specific.overlapsAllowlist(Request.Page(Pages.Page.currentForBlock(item.url)!!)))
        assertTrue(specific.overlapsAllowlist(Request.Site(Entry("other.org"))))
    }

    @Test fun temporaryBlocksRemainEffectiveWithoutTheirOriginalGroupAndFailClosedOnBadData() {
        val until = now.plusHours(2).toInstant()
        val pending = saved.copy(blockUntil = mapOf(page to until))
        val rules = Settings(listOf(Entry(page.host)), home = "").withPendingBlocks(pending)
        assertTrue(rules.hasSchedules() && rules.needsFreshDecisions())
        assertFalse(rules.policy { now }.allowsPage(page.url))
        assertEquals(now.plusHours(2).toLocalDateTime(), rules.policy { now }.nextOpening(page.url))
        assertFalse(rules.withoutExpiredBlocks(until).hasSchedules())
        assertNull(Settings.decode(pending.encode() + "block-until 12\t${page.url}\n"))
        assertNull(Settings.decode(saved.encode() + "block-until nope\t${page.url}\n"))
        assertNull(Settings.decode(saved.encode() + "block-until 12\t${page.url}?token=private\n"))
    }
}
