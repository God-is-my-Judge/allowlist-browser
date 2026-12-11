package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanLinkTest {
    private fun clean(s: String) = CleanLink.clean(s)

    @Test fun campaignAndClickMarkersGoAndTheRestStaysInOrder() {
        assertEquals("https://example.org/article?id=7&page=2#notes",
            clean("https://example.org/article?utm_source=news&id=7&fbclid=Ab1&page=2&utm_medium=email#notes"))
        assertEquals("https://shop.example/item", clean("https://shop.example/item?gclid=x&utm_campaign=y"))
        assertEquals("https://example.org/a?q=%20b", clean("https://example.org/a?q=%20b&mc_eid=1&_hsenc=2"))
    }

    @Test fun youTubeKeepsTheVideoAndTimeButNotTheShareMarker() {
        assertEquals("https://youtu.be/aqz-KE-bpKQ?t=42", clean("https://youtu.be/aqz-KE-bpKQ?si=Xy12&t=42"))
        assertEquals("https://m.youtube.com/watch?v=aqz-KE-bpKQ&list=PL1",
            clean("https://m.youtube.com/watch?v=aqz-KE-bpKQ&pp=ygUD&list=PL1&feature=shared"))
    }

    @Test fun siteNamesAreRemovedOnlyWhereTheyMeanTracking() {
        assertEquals("https://x.com/user/status/1", clean("https://x.com/user/status/1?s=20&t=abc"))
        assertEquals("https://example.org/search?s=20&t=abc&si=1", clean("https://example.org/search?s=20&t=abc&si=1"))
        assertEquals("https://open.spotify.com/track/1", clean("https://open.spotify.com/track/1?si=a1"))
    }

    @Test fun amazonLosesItsReferralPathAndSearchMarkers() {
        assertEquals("https://www.amazon.com/Study-Bible/dp/B000?th=1",
            clean("https://www.amazon.com/Study-Bible/dp/B000/ref=sr_1_1?crid=2&keywords=bible&qid=17&sr=8-1&th=1"))
        assertEquals("https://www.amazon.co.uk/dp/B000", clean("https://www.amazon.co.uk/dp/B000?tag=aff-21&pd_rd_w=1"))
        assertEquals("https://example.org/doc?ref=main", clean("https://example.org/doc?ref=main"))
    }

    @Test fun redirectWrappersGiveTheirDestinationCleaned() {
        assertEquals("https://example.org/page",
            clean("https://www.google.com/url?sa=t&q=https%3A%2F%2Fexample.org%2Fpage%3Futm_source%3Dg&usg=x"))
        assertEquals("https://example.org/a?b=1",
            clean("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.org%2Fa%3Fb%3D1%26fbclid%3Dz&h=AT0"))
        assertEquals("https://example.org/", clean("https://www.youtube.com/redirect?event=video&q=https%3A%2F%2Fexample.org%2F"))
        assertEquals("only web addresses are unwrapped", "https://www.google.com/url?q=javascript%3Aalert(1)",
            clean("https://www.google.com/url?q=javascript%3Aalert(1)"))
    }

    @Test fun nothingToRemoveMeansNoCleanerLink() {
        assertNull(CleanLink.cleaner("https://example.org/a?id=1"))
        assertNull("one address, nothing else", CleanLink.cleaner("see https://example.org/?utm_source=x"))
        assertNull(CleanLink.cleaner("mailto:someone@example.org?utm_source=x"))
        assertEquals("https://example.org/", CleanLink.cleaner("  https://example.org/?utm_source=x \n"))
    }

    private fun open(url: String, skip: Boolean = true, remove: Boolean = true) = CleanLink.forOpening(url, skip, remove)

    @Test fun openingDropsWhoClickedButKeepsCampaignsAndReferrers() {
        assertEquals("https://example.org/a?utm_source=news&id=7", open("https://example.org/a?utm_source=news&fbclid=Ab&id=7&gclid=Cd"))
        assertEquals("https://m.youtube.com/watch?v=aqz-KE-bpKQ&pp=ygUD", open("https://m.youtube.com/watch?v=aqz-KE-bpKQ&si=Xy&pp=ygUD"))
        assertNull("an affiliate code names the referrer, not you", open("https://www.amazon.com/dp/B000/ref=x?tag=ministry-20"))
        assertNull("an email's unsubscribe page may need it", open("https://example.org/unsubscribe?mkt_tok=abc"))
        assertEquals("https://example.org/unsubscribe", CleanLink.clean("https://example.org/unsubscribe?mkt_tok=abc"))
    }

    @Test fun openingSkipsRedirectWrappers() {
        assertEquals("https://example.org/page?utm_source=g",
            open("https://www.google.com/url?sa=t&q=https%3A%2F%2Fexample.org%2Fpage%3Futm_source%3Dg&usg=x"))
        assertEquals("https://example.org/a?b=1",
            open("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.org%2Fa%3Fb%3D1%26fbclid%3Dz&h=AT0"))
        assertEquals("https://example.org/", open("https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2F&rut=1"))
        assertEquals("https://example.org/", open("https://out.reddit.com/t3_1?url=https%3A%2F%2Fexample.org%2F&token=z"))
    }

    @Test fun eachSwitchDoesOnlyItsOwnPart() {
        val wrapped = "https://www.youtube.com/redirect?q=https%3A%2F%2Fexample.org%2Fa%3Ffbclid%3Dz&redir_token=t"
        assertEquals("https://example.org/a?fbclid=z", open(wrapped, skip = true, remove = false))
        assertNull("a wrapper keeps its own parameters", open(wrapped, skip = false, remove = true))
        assertEquals("https://example.org/a", open("https://example.org/a?fbclid=z", skip = false, remove = true))
        assertNull(open("https://example.org/a?fbclid=z", skip = false, remove = false))
    }

    @Test fun nothingToChangeIsLeftExactlyAsItWas() {
        assertNull(open("https://example.org/a?id=1&utm_source=x"))
        assertNull(open("https://example.org/a?"))
        assertNull(open("about:blank"))
        assertNull(CleanLink.cleaner("https://example.org/a?"))
    }
}
