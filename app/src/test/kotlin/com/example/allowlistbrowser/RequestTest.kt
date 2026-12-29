package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class RequestTest {
    private val album = "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"

    @Test fun whatSomeoneTyped() {
        assertEquals(Request.Site(Entry("example.org", true)), Request.parse("example.org"))
        assertEquals(Request.Site(Entry("example.org", true)), Request.parse(" https://Example.org/ "))
        assertEquals(Request.Site(Entry("example.org", true)), Request.parse("*.example.org"))
        assertEquals(Request.Page(Pages.Page.parse(album)!!), Request.parse(album))
        for (bad in listOf("", "not a site", "javascript:alert(1)", "https://example.org:8080/", "https://x.org/a/../b", "192.168.1.1"))
            assertNull(bad, Request.parse(bad))
    }

    @Test fun savedAndReadBack() {
        val list = listOf(Request.parse("example.org")!!, Request.parse(album)!!, Request.Site(Entry("cdn.example.net")))
        assertEquals(list, Request.decode(Request.encode(list)))
        assertEquals("unreadable lines are dropped", list.take(1), Request.decode(Request.encode(list.take(1)) + "site not a host!\npage https://x.org/a/../b\nfrob\n"))
    }

    @Test fun approvingAddsToTheList() {
        val s = Settings(sites = listOf(Entry("studycards.example.org", true)), home = "")
        val site = Request.parse("example.org")!!
        val page = Request.parse(album)!!
        assertFalse(s.covers(site))
        val after = s.adding(site).adding(page)
        assertTrue(after.covers(site))
        assertTrue(after.covers(page))
        assertTrue(after.policy().allowsPage("https://www.example.org/x"))
        assertTrue(after.policy().allowsPage(album))
        assertEquals("adding twice changes nothing", after, after.adding(site).adding(page))
        assertTrue("a subdomain of a listed site", s.covers(Request.parse("www.studycards.example.org")!!))
        assertFalse("with subdomains isn't covered by the bare host",
            Settings(sites = listOf(Entry("example.org")), home = "").covers(Request.parse("example.org")!!))
    }

    @Test fun storeKeepsRequestsAndSavesTheListWhereItBelongs() {
        val dir = Files.createTempDirectory("store").toFile()
        try {
            val store = Store(dir)
            store.upgrade(Waiting.Clock(0, 1))              // fresh install: the first 48 hours
            assertEquals(emptyList<Request>(), store.requests())
            store.saveRequests(listOf(Request.parse("example.org")!!, Request.parse("example.org")!!))
            assertEquals(1, store.requests().size)
            store.saveList(Settings.starter, Waiting.Clock(1000, 1))
            assertNull("waiting, not in effect", store.settings())
            assertEquals(Settings.starter, store.list())
            store.tick(Waiting.Clock(Waiting.MILLIS + 1000, 1))
            val trimmed = Settings.starter.copy(sites = Settings.starter.sites.drop(1)).keepingHomeValid()
            store.saveList(trimmed, Waiting.Clock(Waiting.MILLIS + 2000, 1))
            assertEquals("after the 48 hours: in effect", trimmed, store.settings())
            assertEquals(trimmed, store.list())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun addSiteAndAddPageFromARefusedAddress() {
        assertEquals(Request.Site(Entry("sovereigngracemusic.bandcamp.com", true)), Request.hostOf(album + "?from=x"))
        assertEquals(Request.Site(Entry("example.org", true)), Request.hostOf("https://www.example.org/a/b"))
        assertEquals(Request.Page(Pages.Page("sovereigngracemusic.bandcamp.com", "/album/prayers-of-the-saints-live")),
            Request.pageOf(album + "/?from=x#t=2"))
        assertNull("a front page is the whole site", Request.pageOf("https://example.org/"))
        assertNull("a front page is the whole site", Request.pageOf("https://example.org/?utm_source=x"))
        assertEquals("one item on the front page", Request.Page(Pages.Page("example.org", "/", "p=12")),
            Request.pageOf("https://example.org/?p=12"))
        val video = Request.pageOf("https://m.youtube.com/watch?v=abc123&t=42s&si=share")!!
        assertEquals("only /watch?v=abc123", video.note)
        assertEquals(listOf(video), Request.decode(Request.encode(listOf(video))))
        assertNull(Request.hostOf("https://example.org:8443/"))
    }

    @Test fun theWholeSiteIsOfferedOnlyWhenItIsWiderThanTheHost() {
        val csb = "https://read.csbible.com/?book=John&chapter=3&verse=16"
        assertEquals(Request.Site(Entry("read.csbible.com", true)), Request.hostOf(csb))
        assertEquals(Request.Site(Entry("csbible.com", true)), Request.siteOf(csb))
        assertEquals(Request.Site(Entry("google.com", true)), Request.siteOf("https://maps.google.com/"))
        assertNull("the host is the site", Request.siteOf("https://google.com/maps"))
        assertNull("www. is the site", Request.siteOf("https://www.example.org/a/b"))
        assertNull("each subdomain is someone's own", Request.siteOf(album))
        assertEquals(Request.Site(Entry("bbc.co.uk", true)), Request.siteOf("https://news.bbc.co.uk/x"))
        assertNull(Request.siteOf("https://www.bbc.co.uk/"))
        assertNull(Request.siteOf("https://example.org:8443/"))
    }

    @Test fun wholeSiteErrsNarrowNeverWiderThanOneOrganisation() {
        val cases = mapOf(
            "read.csbible.com" to "csbible.com", "a.b.example.org" to "example.org", "library.mit.edu" to "mit.edu",
            "news.bbc.co.uk" to "bbc.co.uk", "www.abc.net.au" to "abc.net.au", "shop.example.de" to "example.de",
            "docs.example.io" to "example.io", "x.example.on.ca" to "example.on.ca", "maps.google.co.uk" to "google.co.uk",
            // Can't tell safely, or there is nothing wider than the host:
            "me.github.io" to null, "me.blogspot.com" to null, "me.blogspot.co.uk" to null, "x.bandcamp.com" to null,
            "foo.tokyo.jp" to null, "a.uk.com" to null, "support.hp.com" to null, "co.uk" to null, "uk" to null,
            "localhost" to null, "192.168.1.10" to null, "[::1]" to null, "x.co" to null,
        )
        for ((host, site) in cases) assertEquals(host, site, WholeSite.of(host))
    }

    @Test fun whyARequestCantBeMade() {
        val list = Settings(sites = listOf(Entry("example.org", true)), home = "")
        val page = Request.pageOf(album)!!
        assertEquals("That's already on the list.", Request.problem(Request.hostOf("https://www.example.org/x")!!, emptyList(), list))
        assertEquals("You've already asked for that.", Request.problem(page, listOf(page), list))
        assertNull(Request.problem(page, emptyList(), list))
        val many = (1..Request.MAX).map { Request.Site(Entry("s$it.org", true)) }
        assertEquals("That's a lot of requests. Withdraw some first.", Request.problem(page, many, list))
    }

    @Test fun bandcampBringsItsMediaHost() {
        val bcbits = listOf(Entry("bcbits.com", true))
        assertEquals(bcbits, Request.helpers(Request.pageOf(album)!!))
        assertEquals(bcbits, Request.helpers(Request.hostOf(album)!!))
        assertEquals(emptyList<Entry>(), Request.helpers(Request.hostOf("https://example.org/")!!))
        // A whole Bandcamp site on the list loads its artwork and audio from bcbits.com, for parts only.
        val s = Settings(sites = listOf(Entry("sovereigngracemusic.bandcamp.com", true)), home = "")
        assertTrue(s.policy().allowsPart("https://f4.bcbits.com/img/a1_10.jpg", album))
        assertFalse(s.policy().allowsPage("https://bcbits.com/"))
        assertTrue(Entry("bcbits.com", true) in s.allHosts())
    }

    @Test fun youTubeBringsItsVideoStreams() {
        val streams = Entry("googlevideo.com", true)
        val stream = "https://rr3---sn-a5mlrnll.googlevideo.com/videoplayback?expire=1"
        val video = "https://m.youtube.com/watch?v=aqz-KE-bpKQ"
        assertEquals(listOf(streams), Request.helpers(Request.pageOf(video)!!))
        assertEquals(listOf(streams), Request.helpers(Request.siteOf(video)!!))
        assertEquals(emptyList<Entry>(), Request.helpers(Request.parse("notyoutube.com")!!))
        for (s in listOf(Settings(sites = listOf(Entry("youtube.com", true)), home = ""),
                         Settings(sites = listOf(Entry("m.youtube.com")), home = ""),
                         Settings(sites = emptyList(), home = "", pages = listOf(Pages.Page.parse(video)!!)))) {
            val p = s.policy()
            assertTrue(p.allowsPart(stream, video))
            assertFalse("never as a page", p.allowsPage(stream))
            assertFalse("never as a frame", p.allowsFrame(stream, video))
            assertTrue("the engine may connect to it", streams in s.allHosts())
            assertFalse("a block still wins", s.copy(blockedSites = listOf(streams)).policy().allowsPart(stream, video))
        }
        val noYouTube = Settings(sites = listOf(Entry("example.org", true)), home = "")
        assertFalse(noYouTube.policy().allowsPart(stream, "https://example.org/"))
        assertFalse(streams in noYouTube.allHosts())
    }

    @Test fun youTubeRunsGooglesWatchingCheckAndNothingElseOfGoogle() {
        val check = "https://www.google.com/js/th/Q7CpzE9Q6U_GxQJJIXImOSZigJcC3wnpAZVIVfECCbU.js"
        val video = "https://m.youtube.com/watch?v=aqz-KE-bpKQ"
        for (s in listOf(Settings(sites = listOf(Entry("youtube.com", true)), home = ""),
                         Settings(sites = emptyList(), home = "", pages = listOf(Pages.Page.parse(video)!!)))) {
            val p = s.policy()
            assertTrue(p.allowsPart(check, video))
            assertFalse("never as a page", p.allowsPage(check))
            assertFalse("never as a frame", p.allowsFrame(check, video))
            assertFalse("not the rest of google.com", p.allowsPart("https://www.google.com/search?q=x", video))
            assertFalse(p.allowsPart("https://www.google.com/js/other.js", video))
            // The same check, as a video inside another site's page makes it.
            val embedded = "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/GenerateIT"
            assertTrue(p.allowsPart(embedded, "https://example.org/post"))
            assertFalse(p.allowsPage(embedded))
            assertFalse(p.allowsFrame(embedded, video))
            assertFalse("nothing else there", p.allowsPart("https://jnn-pa.googleapis.com/v1/other", video))
            assertTrue(Entry("jnn-pa.googleapis.com") in s.allHosts())
            assertTrue(Entry("www.google.com") in s.allHosts())
            // Its buttons' icons, but not the fonts or anything else on gstatic.com.
            assertTrue(p.allowsPart("https://fonts.gstatic.com/s/i/youtube_fill_experimental/play/v7/24px.svg", video))
            assertTrue(p.allowsPart("https://www.gstatic.com/youtube/img/icons/mweb/youtube_fill/play_circle_shorts/v2/24px.svg", video))
            assertFalse(p.allowsPart("https://fonts.gstatic.com/s/roboto/v30/font.woff2", video))
            assertFalse(p.allowsPart("https://www.gstatic.com/recaptcha/releases/x/recaptcha__en.js", video))
            assertFalse(p.allowsPage("https://fonts.gstatic.com/s/i/youtube_fill_experimental/play/v7/24px.svg"))
        }
        val noYouTube = Settings(sites = listOf(Entry("example.org", true)), home = "")
        assertFalse(noYouTube.policy().allowsPart(check, "https://example.org/"))
        assertFalse(Entry("www.google.com") in noYouTube.allHosts())
    }
}
