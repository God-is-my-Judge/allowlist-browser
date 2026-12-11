package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralAccessTest {
    private val general = group("After school", "15:00", "18:00")
    private val blockedHours = group("Quiet hour", "16:00", "17:00")
    private val homework = group("Homework", "17:00", "20:00")
    private val listed = Request.Site(Entry("listed.example"))
    private val timed = Request.Site(Entry("games.example", subdomains = true))
    private val blocked = Request.Site(Entry("never.example", subdomains = true))
    private val news = Request.Site(Entry("news.example"))
    private val page = Request.Page(Pages.Page.parse("https://listed.example/feed")!!)
    private val settings = Settings(listOf(listed.entry, timed.entry, news.entry), home = "",
        timeGroups = listOf(general, blockedHours, homework), generalAccessGroup = general.name)
        .assigning(timed.listKey, homework)
        .withBlock(blocked, move = false)
        .withBlock(news, move = false).assigningBlock(news, blockedHours)
        .withBlock(page, move = false).assigningBlock(page, blockedHours)

    @Test fun generalAccessStartsAndStopsWithTheWindow() {
        var time = at("14:59")
        val p = settings.policy { time }
        val offList = "https://new.example/"
        assertFalse(p.allowsPage(offList))
        assertTrue(p.allowsPage("https://listed.example/"))
        time = at("15:00")
        assertTrue(p.allowsPage(offList))
        assertTrue(p.allowsPart("https://assets.example/script", offList))
        assertTrue(p.allowsFrame("https://embed.example/", offList))
        time = at("18:00")
        assertEquals("Outside general access hours.", p.pageProblem(offList))
        assertFalse(p.allowsPart("https://listed.example/script", offList))
        assertFalse(p.allowsPart("https://assets.example/script", "https://listed.example/"))
        assertFalse(p.allowsFrame("about:srcdoc", offList))
        assertTrue(p.allowsPage("https://listed.example/"))
    }

    @Test fun timedBlocksAndAnEntryOwnHoursWinOverGeneralAccess() {
        var time = at("15:59")
        val p = settings.policy { time }
        assertTrue(p.allowsPage(page.page.url))
        assertTrue(p.allowsPage("https://news.example/"))
        assertFalse(p.allowsPage("https://foo.games.example/"))
        assertFalse(p.allowsPage("https://sub.never.example/"))
        time = at("16:00")
        assertFalse(p.allowsPage(page.page.url + "/item"))
        assertFalse(p.allowsFrame(page.page.url, "https://listed.example/"))
        assertFalse(p.allowsPart("https://listed.example/%66eed/part"))
        assertFalse(p.allowsPart("wss://news.example/stream"))
        assertTrue(p.allowsPage("https://listed.example/other"))
        time = at("17:00")
        assertTrue(p.allowsPage(page.page.url + "/item"))
        assertTrue(p.allowsPage("https://news.example/"))
        assertTrue(p.allowsPage("https://foo.games.example/"))
        time = at("18:01")
        assertTrue(p.allowsPage("https://news.example/"))
        assertFalse(p.allowsPage("https://new.example/"))
    }

    @Test fun pausingAndResumingOnlyAffectsThePreapprovedGeneralSchedule() {
        assertFalse(settings.policy(generalPaused = true) { at("15:30") }.allowsPage("https://new.example/"))
        assertTrue(settings.policy(generalPaused = true) { at("15:30") }.allowsPage("https://listed.example/"))
        assertFalse(settings.policy(generalPaused = true) { at("16:30") }.allowsPage(page.page.url))
        assertTrue(settings.policy(generalPaused = false) { at("15:30") }.allowsPage("https://new.example/"))
        assertFalse(settings.policy(generalPaused = false) { at("20:00") }.allowsPage("https://new.example/"))
    }

    @Test fun nextOpeningUsesTheFirstBoundaryWhereAllMatchingRulesAllowThePage() {
        val now = at("16:20").withSecond(42)
        val p = settings.policy { now }
        assertEquals(at("17:00"), p.nextOpening(page.page.url))
        assertEquals(at("17:00"), p.nextOpening("https://foo.games.example/"))
        assertNull(p.nextOpening("https://sub.never.example/"))
        assertNull(p.nextOpening("https://new.example/"))
        assertNull(settings.policy(generalPaused = true) { now }.nextOpening("https://new.example/"))
        assertEquals(at("15:00").plusWeeks(1), settings.policy { at("18:01") }.nextOpening("https://new.example/"))
    }

    @Test fun searchOnlyConvertsPlainQueriesDuringGeneralAccess() {
        val provider = AddressSearch.DUCKDUCKGO
        assertEquals("Bible study", provider.destination("Bible study", generalOpen = false))
        assertEquals("Bible study", AddressSearch.OFF.destination("Bible study", generalOpen = true))
        assertEquals("https://duckduckgo.com/?q=Bible+study", provider.destination("Bible study", generalOpen = true))
        assertEquals("https://duckduckgo.com/?q=John+3%3A16", provider.destination("John 3:16", generalOpen = true))
        for (address in listOf("example.org", "https://example.org/", "person@example.org", "file:/path", "line\nwrap")) {
            assertEquals(address, provider.destination(address, generalOpen = true))
        }
    }

    @Test fun downloadsComeOnlyFromListedAddressesEvenDuringGeneralAccess() {
        var time = at("15:30")
        val p = settings.policy { time }
        assertTrue(p.allowsPage("https://new.example/file.pdf"))
        assertFalse(p.allowsDownload("https://new.example/file.pdf"))
        assertTrue(p.allowsDownload("https://listed.example/file.pdf"))
        assertTrue(p.allowsDownload(page.page.url))
        assertFalse(p.allowsDownload("https://sub.never.example/file.pdf"))
        assertFalse(p.allowsDownload("https://foo.games.example/file.pdf"))   // its own hours start at 17:00
        time = at("16:30")
        assertFalse(p.allowsDownload("https://news.example/file.pdf"))        // blocked this hour
        time = at("17:30")
        assertTrue(p.allowsDownload("https://foo.games.example/file.pdf"))
        assertTrue(p.allowsDownload("https://news.example/file.pdf"))
        assertFalse(settings.policy(generalPaused = true) { at("15:30") }.allowsDownload("https://new.example/file.pdf"))
        assertFalse(p.allowsDownload("not an address"))
    }

    @Test fun resumingNeedsThePinAndDownloadsAreOnUntilSomeoneChangesThem() {
        val folder = Files.createTempDirectory("allowlist-defaults").toFile()
        try {
            val store = Store(folder)
            assertTrue(store.requireResumePin())
            assertTrue(store.webDownloadsEnabled())
            store.setRequireResumePin(false)
            store.setWebDownloadsEnabled(false)
            assertFalse(Store(folder).requireResumePin())
            assertFalse(Store(folder).webDownloadsEnabled())
            store.setRequireResumePin(true)
            store.setWebDownloadsEnabled(true)
            assertTrue(Store(folder).requireResumePin())
            assertTrue(Store(folder).webDownloadsEnabled())
            // A damaged file counts as the stricter choice: the PIN to resume, downloads off.
            java.io.File(folder, "require-resume-pin.txt").writeText("?")
            java.io.File(folder, "web-downloads-enabled.txt").writeText("?")
            assertTrue(Store(folder).requireResumePin())
            assertFalse(Store(folder).webDownloadsEnabled())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun pauseSurvivesReloadingSettingsAndOpeningAStoreAgain() {
        val folder = Files.createTempDirectory("allowlist-pause").toFile()
        try {
            val first = Store(folder)
            assertFalse(first.generalAccessPaused())
            first.setGeneralAccessPaused(true)
            first.save(settings)
            val next = Store(folder)
            assertTrue(next.generalAccessPaused())
            assertFalse(next.settings()!!.policy(next.generalAccessPaused()) { at("15:30") }.allowsPage("https://new.example/"))
            next.setGeneralAccessPaused(false)
            assertFalse(Store(folder).generalAccessPaused())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun olderListsStayAllowlistOnlyAndPendingSettingsCanOnlyNarrowTheStarterList() {
        val old = Settings.decode("site listed.example\nhome\nblock-other-sites true\nallow-files true\n")!!
        assertNull(old.generalAccessGroup)
        assertFalse(old.policy { at("15:30") }.allowsPage("https://new.example/"))
        val startingSite = Request.Site(Entry("blueletterbible.org", subdomains = true))
        val pending = settings.withBlock(startingSite).assigningBlock(startingSite, blockedHours)
        val starter = Settings.starter.withPendingBlocks(pending)
        assertFalse(starter.policy { at("15:30") }.allowsPage("https://new.example/"))
        assertTrue(starter.policy { at("15:30") }.allowsPage("https://www.blueletterbible.org/"))
        assertFalse(starter.policy { at("16:30") }.allowsPage("https://www.blueletterbible.org/"))
    }

    @Test fun timedEntriesCoexistAndAnImmediateBlockCanHardenAnExistingTimedBlock() {
        assertTrue(settings.covers(news))
        assertFalse(settings.explicitlyBlocks(news))
        val hardened = settings.withBlock(news, move = false)
        assertTrue(hardened.covers(news))
        assertTrue(hardened.explicitlyBlocks(news))
        assertFalse(hardened.policy { at("15:30") }.allowsPage("https://news.example/"))
        assertTrue(hardened.withoutBlock(news).policy { at("15:30") }.allowsPage("https://news.example/"))
        val moved = settings.withBlock(news).assigningBlock(news, blockedHours)
        assertFalse(moved.covers(news))
        assertTrue(moved.policy { at("15:30") }.allowsPage("https://news.example/"))
        assertFalse(moved.policy { at("20:00") }.allowsPage("https://news.example/"))
    }

    @Test fun groupsAndMixedListOrderRoundTripAndRenameTogether() {
        val extraPage = Request.Page(Pages.Page.parse("https://aardvark.example/docs")!!)
        val withOrder = settings.adding(extraPage).recordingAdditions(settings)
        val extraSite = Request.Site(Entry("zebra.example"))
        val newer = withOrder.adding(extraSite).recordingAdditions(withOrder)
        assertEquals(listOf(extraSite, extraPage, listed, timed, news), newer.orderedEntries(false, false))
        assertEquals(listOf(extraPage, timed, listed, news, extraSite), newer.orderedEntries(false, true))
        val renamed = newer.replacingGroup(general, general.copy(name = "After class"))
            .replacingGroup(blockedHours, blockedHours.copy(name = "Quiet"))
        assertEquals("After class", renamed.generalAccessGroup)
        assertEquals("Quiet", renamed.blockHours[page.listKey])
        assertTrue(renamed.usesGroup("Quiet"))
        assertEquals(renamed, Settings.decode(renamed.encode()))
        val restored = ListFile.decode(ListFile.encode(renamed, null, emptyList(), "2026-11-28", "0.9.1"))
        assertEquals(renamed, restored.lists.single().settings)
        assertNull(Settings.decode(renamed.encode().replace("general-access After class", "general-access Missing")))
        assertNull(Settings.decode(renamed.encode().replace("block-during ${page.listKey}\tQuiet", "block-during absent.example\tQuiet")))
        assertFalse(extraPage.listKey in renamed.withoutAllow(extraPage).recentAllowed)
        val newBlock = renamed.withBlock(extraSite, move = false).recordingAdditions(renamed)
        assertEquals(extraSite, newBlock.orderedEntries(true, false).first())
    }

    @Test fun nextOpeningSkipsAWindowLostWhenClocksGoForward() {
        // Sunday 14 March 2027, Los Angeles: 02:00 jumps to 03:00, so a 02:10-02:20 window never opens that day.
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        val night = TimeGroup("Night", listOf(TimeWindow(setOf(DayOfWeek.SUNDAY), LocalTime.parse("02:10"), LocalTime.parse("02:20"))))
        val s = Settings(listOf(listed.entry), home = "", timeGroups = listOf(night), generalAccessGroup = night.name)
        val before = LocalDateTime.parse("2027-03-14T01:55")
        assertEquals(LocalDateTime.parse("2027-03-21T02:10"), s.policy(zone = zone) { before }.nextOpening("https://new.example/"))
        // A window that spans the jump opens at the first minute after it.
        val early = TimeGroup("Early", listOf(TimeWindow(setOf(DayOfWeek.SUNDAY), LocalTime.parse("02:10"), LocalTime.parse("04:00"))))
        val spans = s.copy(timeGroups = listOf(early), generalAccessGroup = early.name)
        assertEquals(LocalDateTime.parse("2027-03-14T03:00"), spans.policy(zone = zone) { before }.nextOpening("https://new.example/"))
        // Sunday 7 November 2027: 01:00-02:00 happens twice; the first 01:10 is the opening.
        val repeated = TimeGroup("Repeated", listOf(TimeWindow(setOf(DayOfWeek.SUNDAY), LocalTime.parse("01:10"), LocalTime.parse("01:20"))))
        val autumn = s.copy(timeGroups = listOf(repeated), generalAccessGroup = repeated.name)
        assertEquals(LocalDateTime.parse("2027-11-07T01:10"),
            autumn.policy(zone = zone) { LocalDateTime.parse("2027-11-07T00:30") }.nextOpening("https://new.example/"))
    }

    private fun group(name: String, start: String, stop: String) = TimeGroup(
        name, listOf(TimeWindow(setOf(DayOfWeek.MONDAY), LocalTime.parse(start), LocalTime.parse(stop))),
    )

    private fun at(time: String) = LocalDateTime.parse("2026-11-23T$time")
}
