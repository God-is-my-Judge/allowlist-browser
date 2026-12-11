package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {
    private val sites = Allowlist(listOf(Entry("wikipedia.org", subdomains = true)))
    private val also = Allowlist(listOf(Entry("wikimedia.org", subdomains = true)))
    private val strict = Policy(sites, also)
    private val loose = Policy(sites, also, blockOtherSites = false)

    @Test fun pagesOnlyFromTheList() {
        assertTrue(strict.allowsPage("https://en.wikipedia.org/wiki/Cell"))
        assertFalse("also-allow hosts are never pages", strict.allowsPage("https://upload.wikimedia.org/x.png"))
        assertFalse(strict.allowsPage("https://example.com/"))
        assertFalse("blockOtherSites doesn't open pages", loose.allowsPage("https://example.com/"))
    }

    @Test fun partsFromTheListOrAlsoAllow() {
        assertTrue(strict.allowsPart("https://en.wikipedia.org/static/a.js"))
        assertTrue(strict.allowsPart("https://upload.wikimedia.org/x.png"))
        assertFalse(strict.allowsPart("https://ads.example.com/pixel.gif"))
        assertTrue("block-other-sites off", loose.allowsPart("https://ads.example.com/pixel.gif"))
    }

    @Test fun framesOnlyFromTheList() {
        assertTrue(strict.allowsFrame("https://en.wikipedia.org/wiki/Cell"))
        assertFalse("also-allow hosts are never pages, inside a page either", strict.allowsFrame("https://upload.wikimedia.org/x.html"))
        assertFalse("not with block-other-sites off", loose.allowsFrame("https://example.com/"))
    }

    @Test fun webSocketsJudgedLikeTheirHost() {
        assertTrue(strict.allowsPart("wss://en.wikipedia.org/socket"))
        assertTrue(strict.allowsPart("WSS://en.wikipedia.org/socket"))
        assertFalse(strict.allowsPart("wss://chat.example.com/socket"))
        assertFalse(strict.allowsPart("ws://chat.example.com/socket"))
    }

    @Test fun blobsJudgedByTheSiteThatMadeThem() {
        assertTrue(strict.allowsPart("blob:https://en.wikipedia.org/0b1c-22"))
        assertTrue(strict.allowsFrame("blob:https://en.wikipedia.org/0b1c-22"))
        assertFalse("never a page", strict.allowsPage("blob:https://en.wikipedia.org/0b1c-22"))
        assertFalse(strict.allowsPart("blob:https://example.com/1"))
        assertFalse("not even with block-other-sites off", loose.allowsPart("blob:https://example.com/1"))
        assertFalse(strict.allowsPart("blob:null/1"))
    }

    @Test fun frames() {
        assertTrue(strict.allowsFrame("about:blank"))
        assertTrue(strict.allowsFrame("about:srcdoc"))
        assertTrue(strict.allowsFrame("https://en.wikipedia.org/embed"))
        assertFalse(strict.allowsFrame("https://www.youtube.com/embed/x"))
        assertFalse(strict.allowsFrame("data:text/html,hi"))
        assertFalse(strict.allowsFrame("about:config"))
    }

    @Test fun approvedPageHostDoesNotApproveOtherEmbeddedPages() {
        val allowed = "https://music.example.org/album/approved"
        val other = "https://music.example.org/artist"
        val scoped = Policy(sites, also, pages = Pages(listOf(Pages.Page.parse(allowed)!!)))
        assertTrue(scoped.allowsPage(allowed))
        assertTrue(scoped.allowsFrame(allowed, allowed))
        assertTrue(scoped.allowsPart(other, allowed))
        assertFalse(scoped.allowsFrame(other, allowed))
        assertFalse(scoped.allowsPage("https://music.example.org:444/album/approved"))
        assertFalse(scoped.allowsFrame("https://music.example.org:444/album/approved", allowed))
        assertFalse(strict.allowsPage("wss://en.wikipedia.org/socket"))
    }

    @Test fun otherSchemesRefused() {
        for (u in listOf("javascript:alert(1)", "data:text/html,hi", "file:///sdcard/x", "intent://x#Intent;end",
                         "about:config", "moz-extension://x/y", "blob:https://example.com/1", "ftp://wikipedia.org/")) {
            assertFalse(u, strict.allowsPage(u))
            assertFalse(u, strict.allowsPart(u))
            assertFalse(u, loose.allowsPart(u))
        }
        // A link meant for an app says so; the engine's own and the web's other schemes don't.
        assertEquals(OtherApps.REFUSED, strict.pageProblem("intent://x#Intent;end"))
        assertEquals(OtherApps.REFUSED, strict.pageProblem("market://details?id=x"))
        assertEquals("Not on the list.", strict.pageProblem("javascript:alert(1)"))
        assertEquals("Not on the list.", strict.pageProblem("https://127.0.0.1/"))
    }

    @Test fun tricksStillRefused() {
        assertFalse(strict.allowsPage("https://en.wikipedia.org@evil.com/"))
        assertFalse(strict.allowsPart("wss://en.wikipedia.org@evil.com/"))
        assertFalse(strict.allowsPage("https://wikipedia.org.evil.com/"))
    }
}
