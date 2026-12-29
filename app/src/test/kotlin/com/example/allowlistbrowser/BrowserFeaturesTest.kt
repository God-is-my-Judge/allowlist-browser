package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowserFeaturesTest {
    @get:Rule val folder = TemporaryFolder()
    private val example = Request.parse("example.org") as Request.Site
    private val page = Request.parse("https://example.org/lesson") as Request.Page
    private val base = Settings(sites = listOf(Entry("youtube.com", true)), home = "")
    private val day = LocalDate.of(2026, 12, 21)

    @Test fun youtubeFocusDefaultsOnAndAnExplicitOptOutSurvivesSavingAndBackup() {
        assertTrue(Settings.starter.youtubeFocus)
        assertTrue(base.youtubeFocus)
        val legacy = base.encode().lines().filterNot { it.startsWith("youtube-focus ") }.joinToString("\n")
        assertEquals(base, Settings.decode(legacy))
        assertEquals(base, Settings.decode(base.encode()))
        val off = base.copy(youtubeFocus = false)
        assertEquals(off, Settings.decode(off.encode()))
        val store = Store(folder.root)
        store.save(off)
        assertEquals(off, Store(folder.root).settings())
        val copy = ListFile.encode(off, null, emptyList(), "2026-12-26", "test")
        assertEquals(off, ListFile.decode(copy).lists.single().settings)
        assertFalse(off.addingFrom(base.adding(example), setOf(example.listKey)).youtubeFocus)
    }

    @Test fun youtubeNoticeRecognizesOnlyTheHomepage() {
        for (url in listOf("https://youtube.com", "https://www.youtube.com/", "https://m.youtube.com/?app=m",
            "https://WWW.YOUTUBE.COM:443/?hl=en#top")) assertTrue(url, YouTubeFocus.isHome(url))
        for (url in listOf("https://youtube.com/watch?v=a", "https://www.youtube.com/shorts/a",
            "https://m.youtube.com/results?search_query=study", "https://youtube.com/@channel",
            "https://www.youtube.com/feed/subscriptions", "https://youtube.com/playlist?list=a",
            "https://www.youtube.com/embed/id", "https://m.youtube.com/#/watch?v=a",
            "https://music.youtube.com/", "https://youtu.be/", "https://youtube.com.example.org/",
            "https://notyoutube.com/", "https://www.youtube.com:8080/", "http://youtube.com/", "about:blank"))
            assertFalse(url, YouTubeFocus.isHome(url))
        assertFalse(YouTubeFocus.isHome(null))
    }

    @Test fun youtubeFocusBlocksShortsByDefaultAndDoesNotRestrictOrdinaryVideos() {
        val shorts = "https://m.youtube.com/shorts/abc?feature=share"
        assertTrue(base.copy(youtubeFocus = false).policy().allowsPage(shorts))
        assertTrue(Allowlist.parseAddress(shorts)!!.isYouTubeShort())
        assertFalse(Allowlist.parseAddress("https://notyoutube.com/shorts/123")!!.isYouTubeShort())
        assertFalse(Allowlist.parseAddress("https://youtube.com/watch?next=/shorts/123")!!.isYouTubeShort())
        assertNull(Settings.decode(base.encode() + "youtube-focus invalid\n"))
        val policy = base.policy()
        assertFalse(policy.allowsPage(shorts))
        assertFalse(policy.allowsPage("https://youtube.com/shorts?x=1"))
        assertTrue(policy.allowsPage("https://m.youtube.com/watch?v=abc"))
        assertTrue(policy.allowsPage("https://youtube.com/results?search_query=shorts"))
    }

    @Test fun addIsSelectiveAndPreservesLocalPolicies() {
        val blocked = Request.parse("bad.org")!!
        val local = base.copy(blockedSites = listOf(Entry("bad.org", true)), youtubeFocus = true)
        val other = base.adding(blocked).adding(example).adding(page)
            .copy(blockOtherSites = false, alsoAllow = listOf(Entry("images.org")))
        val merged = local.addingFrom(other, setOf(page.listKey, blocked.listKey))
        assertEquals(local.adding(page), merged)
        assertEquals(merged, merged.addingFrom(other, setOf(page.listKey)))
        assertFalse(merged.policy().allowsPage("https://example.org/private"))
        assertEquals(local, local.addingFrom(other, emptySet()))
    }

    @Test fun contextIsBoundedAndCannotAddPermissionsOrNewLines() {
        val note = RequestInfo.of("T".repeat(1023) + "😊", " study\nsite x.org\t\u202e" + "a".repeat(500))
        assertEquals(1023, note.title.length)
        assertEquals(320, note.reason.length)
        assertTrue(note.reason.startsWith("study site x.org "))
        val encoded = Request.encode(listOf(example), mapOf(example to note))
        assertEquals(listOf(example), Request.decode(encoded))
        assertEquals(mapOf(example to note), RequestInfo.decode(encoded))
        assertTrue(RequestInfo.decode("detail ${page.encode()}\tFake\tOther\n").isEmpty())
    }

    @Test fun backupAndWithdrawalKeepOnlyDetailsOnPendingRequests() {
        val store = Store(folder.root)
        val notes = mapOf(example to RequestInfo.of("Title", ""), page to RequestInfo.of("", "Reason"))
        store.saveRequests(listOf(example, page), notes)
        val copy = ListFile.decode(ListFile.encode(base, null, store.requests(), "2026", "1", details = store.requestInfo()))
        assertEquals(notes, copy.details)
        store.saveRequests(listOf(example))
        assertEquals(mapOf(example to notes[example]), store.requestInfo())
        store.saveRequests(emptyList())
        assertTrue(store.requestInfo().isEmpty())
    }

    @Test fun eachVisitAndRedirectMustBeInScopeAndOffTheBlockList() {
        assertTrue(example.canVisit("https://www.example.org/page", base))
        assertFalse(example.canVisit("https://example.org.other.com/", base))
        assertFalse(example.canVisit("http://example.org/", base))
        assertFalse(example.canVisit("https://example.org:8080/", base))
        assertTrue(page.canVisit(page.reviewUrl!!, base))
        assertFalse(page.canVisit("https://example.org/lesson2", base))
        assertFalse(example.canVisit("https://example.org/lesson/more", base.copy(blockedPages = listOf(page.page))))
        assertFalse(page.canVisit(page.reviewUrl!!, base.copy(blockedSites = listOf(example.entry))))
        assertNull(Request.Extra("example.org", Entry("media.org")).reviewUrl)
    }

    @Test fun authenticatorMatchesRfc6238AndStandardManualKey() {
        val raw = "12345678901234567890".toByteArray()
        val key = SecretKeySpec(raw, Totp.MAC)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32(raw))
        assertTrue(Totp.valid(key, "287082", Totp.step(59000)))
        assertTrue(Totp.valid(key, "081804", Totp.step(1111111109000L)))
        assertFalse(Totp.valid(key, "287082", Totp.step(60000)))
        assertFalse(Totp.valid(key, "94287082", 1))
        assertFalse(Totp.valid(key, " 287082", 1))
    }

    @Test fun codeCanOnlyGrantOnePendingHost() {
        val pending = listOf(example, page)
        val exact = Totp.exact(example, pending, base)!!
        assertFalse(exact.entry.subdomains)
        assertEquals("example.org", exact.name)
        assertNull(Totp.exact(example, emptyList(), base))
        assertNull(Totp.exact(page, pending, base))
        assertNull(Totp.exact(example, pending, base.adding(exact)))
        assertNull(Totp.exact(example, pending, base.copy(blockedSites = listOf(example.entry))))
        val media = Request.parse("album.bandcamp.com")!!
        assertNull(Totp.exact(media, listOf(media), base))
        // YouTube brings only its video streams, so a code still works for it.
        val youTube = Request.parse("m.youtube.com")!!
        assertEquals("m.youtube.com", Totp.exact(youTube, listOf(youTube), base.copy(sites = emptyList()))?.name)
        assertTrue(Totp.canReserve(2, 1, 1, "other.org", exact.name))
        assertTrue(Totp.canReserve(2, 1, 2, exact.name, exact.name))
        assertFalse(Totp.canReserve(2, 1, 2, "other.org", exact.name))
        assertFalse(Totp.canReserve(2, 2, 2, exact.name, exact.name))
        assertFalse(Totp.canReserve(1, 2, 2, exact.name, exact.name))
        val change = AdminReview.changes(base, base.adding(exact), authenticator = true).single()
        assertTrue(change.contains("authenticator") && change.contains(exact.name))
    }

    @Test fun reviewIncludesZeroDaysAndPreservesPreviousSummary() {
        val period = AdminReview.Period(day)
        period.charge(setOf("Reading"), day, 3600000)
        period.charge(setOf("Reading"), day.plusDays(2), 300000)
        period.charge(setOf("Reading"), day.plusDays(2), 900000)
        assertTrue(period.summary(day.plusDays(2), emptyList()).contains("26 min · 1 h 0 min"))
        val store = Store(folder.root)
        store.setWebDownloadsEnabled(false)
        store.setGeneralAccessPause(GeneralAccessPause.UntilPin)
        store.review.login(emptyList())
        val previous = Store(folder.root).review.summary(emptyList(), true)
        assertTrue(previous.contains("Downloads disabled"))
        assertTrue(previous.contains("paused until PIN"))
        assertFalse(store.review.summary(emptyList(), false).contains("paused"))
    }

    @Test fun groupTimeCountsWithoutACapAndWithoutRecordingBrowsing() {
        val window = TimeWindow(DayOfWeek.entries.toSet(), LocalTime.NOON, LocalTime.of(16, 0))
        val group = TimeGroup("Study", listOf(window))
        val s = base.editingGroup(null, group, setOf("*.youtube.com")).copy(generalAccessGroup = group.name)
        val time = ZonedDateTime.now().withHour(13).withMinute(0)
        val store = Store(folder.root)
        val clock = store.dailyLimits(s, starting = true)!!
        val off = "https://elsewhere.org/private"
        val listed = "https://youtube.com/watch?v=private"
        clock.update(listOf(off, listed), 0, time)
        clock.update(listOf(listed), 60000, time.plusMinutes(1), GeneralAccessPause.UntilPin)
        clock.update(listOf(off), 120000, time.plusMinutes(2), GeneralAccessPause.UntilPin)
        clock.update(emptyList(), 180000, time.plusMinutes(3))
        val review = store.review.summary(listOf(group), false)
        assertTrue(review, review.contains("Study\n2 min · 2 min"))
        assertFalse(review.contains("private"))
        assertFalse(review.contains("youtube"))
        assertFalse(review.contains("elsewhere"))
    }

    @Test fun reviewSplitsMidnightAndShowsRuleChanges() {
        val review = AdminReview(folder.root)
        val now = ZonedDateTime.parse("2026-12-22T00:01:00Z")
        review.charge(setOf("Study"), 240000, now)
        review.login(emptyList(), now.toLocalDate())
        assertTrue(review.summary(emptyList(), true).contains("2 min · 3 min"))
        val changes = AdminReview.changes(base, base.adding(example).copy(youtubeFocus = false))
        assertTrue(changes.any { "example.org" in it })
        assertTrue(changes.any { "YouTube" in it })
    }

    @Test fun searchIncludesProtectedSettingsAndFiltersUnavailableBuildOptions() {
        val items = settingsIndex(safeBrowsing = false, previews = false)
        assertTrue(items.single { it.matches("admin shorts") }.screen.admin)
        assertTrue(items.matching("youtube").any { it.screen.admin && it.name == "YouTube without the pull" })
        assertTrue(items.single { it.matches("disable youtube shorts") }.screen.admin)
        assertTrue(items.single { it.matches("AUTHENTICATOR") }.screen.admin)
        assertTrue(items.single { it.matches("daily limit") }.hint.contains("time group"))
        assertTrue(items.none { it.matches("safe browsing") || it.matches("tab previews") })
        assertTrue(settingsIndex(true, true).any { it.matches("safe browsing") })
        assertTrue(items.any { it.matches("encrypted DNS") })
    }

    @Test fun captionSizeDefaultsToTheSecondOfFourChoicesAndIsSearchableWithoutAdmin() {
        assertEquals(listOf(14, 18, 24, 34), CaptionSize.entries.map { it.pixels })
        assertEquals(CaptionSize.entries[1], CaptionSize.from(null))
        assertEquals(CaptionSize.MEDIUM, CaptionSize.from("unknown"))
        for (size in CaptionSize.entries) assertEquals(size, CaptionSize.from(size.name))
        val link = settingsIndex(false, false).single { it.name == "YouTube caption size" }
        assertEquals(SettingsActivity.Screen.BROWSER, link.screen)
        for (query in listOf("CC", "subtitles", "closed captions", "video font size")) assertTrue(link.matches(query))
    }

    @Test fun secureDnsIsOptInWithFixedResolvers() {
        assertTrue(SecureDns.from(null).prefs().isEmpty())
        assertTrue(SecureDns.from("invalid").prefs().isEmpty())
        for (provider in SecureDns.entries.drop(1)) {
            assertEquals(3, provider.prefs()["network.trr.mode"])
            assertEquals("https://${provider.host}/dns-query", provider.prefs()["network.trr.uri"])
            assertFalse(base.policy().allowsPage(provider.uri))
        }
    }

    @Test fun cancellingPdfStopsTheCopyAndRemovesTheStagingFolder() {
        val files = DownloadFiles(folder.root)
        val source = ByteArray(32768).inputStream()
        var reads = 0
        assertThrows(java.io.InterruptedIOException::class.java) {
            files.stage(source, "example.pdf", "application/pdf", "https://example.org/") { ++reads > 1 }
        }
        assertTrue(source.available() in 1..32767)
        assertTrue(folder.root.resolve("web-downloads").listFiles().orEmpty().isEmpty())
    }

    @Test fun offlineSpeechChunksDoNotSplitSurrogatesAndPreferPunctuation() {
        assertEquals(7, speechEnd("A line. Next", 0, 10))
        assertEquals(4, speechEnd("abcd😊ef", 0, 5))
        assertEquals(9, speechEnd("say this next", 4, 8))
    }

    @Test fun readFromHereKeepsOffsetsThroughSelectionWhitespaceAndResume() {
        val text = "First line.\n  The orchard is quiet. Next line."
        val start = text.indexOf("orchard")
        val part = speechPart(text, start, 140)!!
        assertEquals("orchard is quiet.", text.substring(part))
        val word = speechRange(part, 11, 16)!!
        assertEquals("quiet", text.substring(word))
        assertEquals("quiet.", text.substring(speechPart(text, word.first, 140)!!))
        val next = speechPart(text, part.last + 1, 140)!!
        assertEquals("Next line.", text.substring(next))
        assertNull(speechPart(text, next.last + 1, 140))
    }

    @Test fun speechSkipsBlankLinesAndRejectsInvalidEnginePositions() {
        val text = "  \n😊 hello"
        val part = speechPart(text, 0, 140)!!
        assertEquals(3 until text.length, part)
        assertEquals(part, speechPart(text, 4, 140))
        assertEquals("hello", text.substring(speechRange(part, 3, 8)!!))
        assertNull(speechRange(part, -1, 2))
        assertNull(speechRange(part, 3, 3))
        assertNull(speechRange(part, 3, Int.MAX_VALUE))
        assertNull(speechPart(" \n ", 0, 140))
    }
}
