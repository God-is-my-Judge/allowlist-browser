package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import com.example.allowlistbrowser.Pages.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PagesTest {
    private val album = "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"
    private val page = Page.parse(album)!!
    private val pages = Pages(listOf(page))
    private val policy = Policy(
        Allowlist(listOf(Entry("studycards.example.org", true))),
        Allowlist(listOf(Entry("bcbits.com", true))),
        pages = pages,
    )

    @Test fun bandcampMediaComesWithTheAlbum() {
        // Only the page on the list: its artwork, scripts and audio on bcbits.com still load.
        val onlyPage = Policy(Allowlist(emptyList()), Allowlist(emptyList()), pages = pages)
        assertTrue(onlyPage.allowsPart("https://s4.bcbits.com/client-bundle/1/GlobalJS_1/bcapi.js"))
        assertTrue(onlyPage.allowsPart("https://f4.bcbits.com/img/0003613804_25.jpg"))
        assertTrue(onlyPage.allowsPart("https://t4.bcbits.com/stream/abc/mp3-128/123"))
        assertFalse("never as a page", onlyPage.allowsPage("https://f4.bcbits.com/img/0003613804_25.jpg"))
        assertFalse("other albums stay closed", onlyPage.allowsPage("https://sovereigngracemusic.bandcamp.com/album/other"))
        assertFalse(onlyPage.allowsPage("https://bandcamp.com/"))
        assertFalse("payments aren't needed to listen", onlyPage.allowsPart("https://js.stripe.com/v3/"))
        assertEquals(emptyList<Entry>(), Pages(listOf(Page.parse("https://example.org/a/b")!!)).companions())
        assertEquals(emptyList<Entry>(), Pages.companionsOf("notbandcamp.com"))
        val s = Settings(sites = emptyList(), home = "", pages = listOf(page))
        assertTrue("the engine may connect to it", s.allHosts().contains(Entry("bcbits.com", true)))
    }

    @Test fun parsing() {
        assertEquals(Page("sovereigngracemusic.bandcamp.com", "/album/prayers-of-the-saints-live"), page)
        assertEquals(page, Page.parse("sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live/?from=x#t1"))
        assertEquals(page, Page.parse("HTTPS://SovereignGraceMusic.Bandcamp.com/album/prayers-of-the-saints-live"))
        assertEquals(album, page.url)
        assertNull("whole site", Page.parse("https://bandcamp.com/"))
        assertNull("whole site", Page.parse("bandcamp.com"))
        assertNull(Page.parse("https://x.bandcamp.com:8443/album/a"))
        assertNull(Page.parse("javascript:alert(1)"))
        assertNull(Page.parse("https://x.bandcamp.com/album/a/../b"))
        assertNull(Page.parse("https://x.bandcamp.com/album/%2e%2e/b"))
    }

    @Test fun thatPageAndBelowOnly() {
        assertTrue(pages.allows(album))
        assertTrue(pages.allows("$album/"))
        assertTrue(pages.allows("$album?from=discover#t2"))
        assertTrue(pages.allows("$album/extra"))
        assertFalse(pages.allows("${album}-2"))
        assertFalse(pages.allows("https://sovereigngracemusic.bandcamp.com/album/other"))
        assertFalse(pages.allows("https://sovereigngracemusic.bandcamp.com/"))
        assertFalse(pages.allows("https://othermusic.bandcamp.com/album/prayers-of-the-saints-live"))
        assertFalse(pages.allows("https://bandcamp.com/album/prayers-of-the-saints-live"))
        assertFalse("case matters in paths", pages.allows(album.replace("prayers", "Prayers")))
    }

    @Test fun oneItemPickedOutByItsQuery() {
        val video = Page.parse("https://m.youtube.com/watch?v=abc123&t=42s&si=XYZ&list=PL1&pp=x")!!
        assertEquals(Page("m.youtube.com", "/watch", "v=abc123"), video)
        assertEquals("https://m.youtube.com/watch?v=abc123", video.url)
        assertEquals(video, Page.parse(video.url))
        val one = Pages(listOf(video))
        assertTrue(one.allows("https://m.youtube.com/watch?v=abc123"))
        assertTrue(one.allows("https://m.youtube.com/watch?t=5&v=abc123#x"))
        assertTrue(one.allows("https://m.youtube.com/watch/?v=abc123"))
        assertTrue("spelled another way", one.allows("https://m.youtube.com/watch?v=%61bc123"))
        assertFalse("another video", one.allows("https://m.youtube.com/watch?v=other"))
        assertFalse(one.allows("https://m.youtube.com/watch"))
        assertFalse("a server could read either", one.allows("https://m.youtube.com/watch?v=abc123&v=other"))
        assertFalse(one.allows("https://m.youtube.com/watch?v=abc123&x=%zz"))
        assertFalse(one.allows("https://m.youtube.com/watch/more?v=abc123"))
        assertFalse(one.allows("https://m.youtube.com/watchlater?v=abc123"))
        assertFalse(one.allows("https://www.youtube.com/watch?v=abc123"))
        assertFalse(one.allows("https://m.youtube.com/"))

        // Other sites keep the whole query, less who shared it.
        assertEquals(Page("example.org", "/article.php", "id=7&lang=en"),
            Page.parse("https://example.org/article.php?id=7&utm_source=x&fbclid=y&lang=en"))
        assertEquals("one item on the front page", Page("example.org", "/", "p=12"), Page.parse("https://example.org/?p=12"))
        assertTrue(Pages(listOf(Page("example.org", "/", "p=12"))).allows("https://example.org/?p=12"))
        assertFalse(Pages(listOf(Page("example.org", "/", "p=12"))).allows("https://example.org/about?p=12"))
        assertNull("only who shared it: the whole site", Page.parse("https://example.org/?utm_source=x"))
        assertNull("can't be read", Page.parse("https://example.org/a?x=%zz"))
        // Bandcamp's notes of where an album was found are left out: it's the album.
        assertEquals(page, Page.parse("$album?from=search&search_item_id=1&search_rank=2&label=3"))

        val s = Settings(sites = emptyList(), home = "", pages = listOf(video), blockedPages = listOf(Page.parse("https://example.org/a?id=1")!!))
        assertEquals("saved and read back", s, Settings.decode(s.encode()))
    }

    @Test fun blockingOneItem() {
        val p = Policy(Allowlist(listOf(Entry("youtube.com", true))), Allowlist(emptyList()),
            blockedPages = Pages(listOf(Page.parse("https://www.youtube.com/watch?v=bad")!!)))
        assertFalse(p.allowsPage("https://www.youtube.com/watch?v=bad"))
        assertFalse(p.allowsPage("https://www.youtube.com/watch?feature=x&v=bad"))
        assertFalse("either could be read", p.allowsPage("https://www.youtube.com/watch?v=good&v=bad"))
        assertFalse("can't be read: blocked", p.allowsPage("https://www.youtube.com/watch?v=good&x=%zz"))
        assertTrue(p.allowsPage("https://www.youtube.com/watch?v=good"))
        assertTrue(p.allowsPage("https://www.youtube.com/"))

        val s = Settings(sites = listOf(Entry("youtube.com", true)), home = "")
        assertEquals(Request.Page(Page("www.youtube.com", "/watch", "v=bad")), s.blockTarget("https://www.youtube.com/watch?v=bad&t=3"))
        assertEquals("a block covers the page whatever follows", Request.Page(Page("example.org", "/a")),
            s.blockTarget("https://example.org/a?id=1", requireAllowed = false))
        assertEquals("a front page's block is the host", Request.Site(Entry("example.org")),
            s.blockTarget("https://example.org/?p=12", requireAllowed = false))
    }

    @Test fun tricksRefused() {
        for (u in listOf("$album/../../other", "$album/%2e%2e/%2e%2e/other", "$album%2f..%2fother",
                         "$album/..%5c..%5cother", "$album\\..\\other", "$album/./x",
                         "https://sovereigngracemusic.bandcamp.com@evil.com/album/prayers-of-the-saints-live",
                         "https://sovereigngracemusic.bandcamp.com.evil.com/album/prayers-of-the-saints-live")) {
            assertFalse(u, pages.allows(u))
            assertFalse(u, policy.allowsPage(u))
        }
    }

    @Test fun policyWithPages() {
        assertTrue(policy.allowsPage(album))
        assertFalse(policy.allowsPage("https://sovereigngracemusic.bandcamp.com/album/other"))
        assertFalse(policy.allowsPage("https://bandcamp.com/"))
        assertTrue("the page's own scripts", policy.allowsPart("https://sovereigngracemusic.bandcamp.com/client.js"))
        assertTrue("its own blobs", policy.allowsPart("blob:https://sovereigngracemusic.bandcamp.com/1"))
        assertTrue("also allow", policy.allowsPart("https://t4.bcbits.com/stream/x.mp3"))
        assertFalse("other artists' parts", policy.allowsPart("https://othermusic.bandcamp.com/client.js"))
        assertFalse(policy.allowsPart("https://bandcamp.com/api/x"))
        assertTrue("sites still work", policy.allowsPage("https://studycards.example.org/deckshuffle.html"))
    }
}
