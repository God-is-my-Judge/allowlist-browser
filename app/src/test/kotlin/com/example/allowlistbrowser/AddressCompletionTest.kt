package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressCompletionTest {
    private val known = listOf("youtube.com", "biblegateway.com", "blueletterbible.org", "m.youtube.com/watch?v=aqz-KE-bpKQ")

    @Test fun completesFromTheStartOfAKnownAddressKeepingWhatWasTyped() {
        assertEquals("youtube.com", AddressCompletion.complete("y", known))
        assertEquals("YOUtube.com", AddressCompletion.complete("YOU", known))
        assertEquals("the likelier first", "biblegateway.com", AddressCompletion.complete("b", known))
        assertEquals("blueletterbible.org", AddressCompletion.complete("bl", known))
        assertEquals("https://youtube.com", AddressCompletion.complete("https://yo", known))
        assertEquals("www.youtube.com", AddressCompletion.complete("www.y", known))
        assertEquals("m.youtube.com/watch?v=aqz-KE-bpKQ", AddressCompletion.complete("m.y", known))
    }

    @Test fun leavesAloneWhatItCantAddTo() {
        assertNull(AddressCompletion.complete("", known))
        assertNull("nothing left to add", AddressCompletion.complete("youtube.com", known))
        assertNull("only from the start", AddressCompletion.complete("tube", known))
        assertNull("words: a search", AddressCompletion.complete("you tube", known))
        assertNull(AddressCompletion.complete("https://", known))
        assertNull(AddressCompletion.complete("x", known))
        assertNull(AddressCompletion.complete("ww", known))
    }

    @Test fun aPathsCapitalsMatterAndAHostsDont() {
        val guide = listOf("example.org/Guide")
        assertNull("/guide isn't on the list", AddressCompletion.complete("example.org/gu", guide))
        assertEquals("example.org/Guide", AddressCompletion.complete("example.org/Gu", guide))
        assertEquals("EXAMPLE.org/Guide", AddressCompletion.complete("EXAMPLE.org/G", guide))
        assertEquals("Example.org/Guide", AddressCompletion.complete("Example.o", guide))
    }

    @Test fun offersOnlyWhatOpensEachOnceWithoutWwwWhereItOpensWithout() {
        val opens = { url: String ->
            url.startsWith("https://youtube.com/") || url.startsWith("https://www.example.org/") ||
                url == "https://m.youtube.com/watch?v=aqz-KE-bpKQ" || url == "https://m.youtube.com/watch?v=other"
        }
        val list = AddressCompletion.known(
            hosts = sequenceOf("www.youtube.com", "YouTube.com", "www.example.org", "blocked.example", "", "a b"),
            pages = sequenceOf("m.youtube.com/watch?v=aqz-KE-bpKQ", "m.youtube.com/watch?v=not-on-the-list"),
            opens = opens)
        assertEquals(listOf("youtube.com", "www.example.org", "m.youtube.com/watch?v=aqz-KE-bpKQ"), list)
    }

    @Test fun aVisitedHostBringsItsWholeSiteWhenThatOpens() {
        // General access opens everything except csbible.com itself.
        val opens = { url: String -> !url.startsWith("https://csbible.com/") }
        val list = AddressCompletion.known(
            hosts = sequenceOf("m.youtube.com", "read.csbible.com", "sovereigngracemusic.bandcamp.com",
                "rr3---sn-abc.googlevideo.com", "googlevideo.com", "fonts.gstatic.com", "youtube.com"),
            pages = emptySequence(), opens = opens)
        assertEquals(listOf("m.youtube.com", "youtube.com", "read.csbible.com", "sovereigngracemusic.bandcamp.com"), list)
        assertEquals("phones are sent to m.youtube.com, but the site is youtube.com", "youtube.com", AddressCompletion.complete("you", list))
        assertEquals("m.youtube.com", AddressCompletion.complete("m.y", list))
        assertEquals("www.youtube.com", AddressCompletion.complete("www.yo", list))
        assertNull("csbible.com doesn't open", AddressCompletion.complete("cs", list))
        assertNull("not bandcamp.com: everyone's site is under it", AddressCompletion.complete("band", list))
        assertNull("googlevideo.com only streams YouTube's video", AddressCompletion.complete("goo", list))
    }
}
