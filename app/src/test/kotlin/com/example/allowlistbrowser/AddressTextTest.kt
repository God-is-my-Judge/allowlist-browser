package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTextTest {
    private val album = "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"
    private val search = "https://www.blueletterbible.org/search/search.cfm?Criteria=love&t=CSB"

    /** Room for [n] characters. */
    private fun shorten(url: String, n: Int) = AddressText.shorten(url) { it.length <= n }

    @Test fun compactTabLabelLeavesTheAddressItselfAlone() {
        assertEquals("blueletterbible.org/tools/MultiVerse…",
            AddressText.tabPreview("https://www.blueletterbible.org/tools/MultiVerse.cfm?s=00Lh3d"))
        assertEquals("example.org/reading…", AddressText.tabPreview("https://example.org/reading#chapter"))
        assertEquals("example.org/reading", AddressText.tabPreview("https://example.org/reading"))
        assertEquals("example.org", AddressText.tabPreview("https://www.example.org/"))
    }

    @Test fun anAddressThatFitsIsShownWhole() {
        assertEquals(album, shorten(album, 100))
    }

    @Test fun nextTheCleanLinkWithoutHttpsOrWww() {
        assertEquals("sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live", shorten(album, 70))
    }

    @Test fun thenTheSiteAndPageNameWithTheMiddleCut() {
        assertEquals("sovereigngracemusic.bandcamp.com/…/prayers-of-the-saints-live", shorten(album, 62))
    }

    @Test fun thenThePageNameCutShort() {
        assertEquals("sovereigngracemusic.bandcamp.com/…/prayers-o…", shorten(album, 45))
    }

    @Test fun moreAfterTheCleanLinkGetsASecondEllipsis() {
        assertEquals("blueletterbible.org/search/search.cfm…", shorten(search, 40))
        assertEquals("blueletterbible.org/…/search.cfm…", shorten(search, 35))
    }

    @Test fun theFrontPage() {
        assertEquals("blueletterbible.org/…", shorten("https://www.blueletterbible.org/?t=1", 30))
        assertEquals("blueletterbible.org", shorten("https://www.blueletterbible.org/", 25))
    }

    @Test fun onePageUnderTheSite() {
        assertEquals("example.com/averyveryver…", shorten("https://example.com/averyveryverylongpagename", 25))
    }

    @Test fun plainHttpKeepsItsWarning() {
        assertEquals("http://example.com/a/b", shorten("http://www.example.com/a/b", 22))
    }

    @Test fun longHttpAddressesKeepTheSchemeWhenTheHostStillFits() {
        val url = "http://very-long-subdomain.example.org"
        assertEquals("http://…example.org", shorten(url, 19))
        assertEquals("…example.org", shorten(url, 12))
        assertEquals("example.org", shorten("http://example.org", 12))
    }

    @Test fun keepTheSiteNameBeforeTheSchemeOnCountryAndSharedDomains() {
        assertEquals("example.co.uk", shorten("http://example.co.uk", 15))
        assertEquals("user.github.io", shorten("http://user.github.io", 16))
        assertEquals("http://…example.co.uk", shorten("http://news.example.co.uk", 21))
    }

    @Test fun aVeryNarrowBarKeepsTheEndOfTheSite() {
        val s = shorten(album, 14)
        assertTrue(s, s.startsWith("…") && s.endsWith(".com/…") && s.length <= 14)
    }

    @Test fun otherAddressesAreCutAtTheEnd() {
        assertEquals("file:///storage/emu…", shorten("file:///storage/emulated/0/Download/deck.pdf", 20))
    }
}
