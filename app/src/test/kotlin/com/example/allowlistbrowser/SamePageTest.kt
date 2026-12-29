package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

/** A block holds at the page's other addresses, and an approval never spreads to them. */
class SamePageTest {
    private val now = ZonedDateTime.parse("2026-12-28T14:00:00Z")
    private val id = "abcDEFghi_1"
    private val video = "https://www.youtube.com/watch?v=$id"
    private fun page(url: String) = Pages.Page.parse(url)!!
    private val open = Settings(listOf(Entry("reddit.com", true), Entry("youtube.com", true), Entry("youtu.be"),
        Entry("youtube-nocookie.com", true), Entry("example.org", true), Entry("wikipedia.org", true),
        Entry("artist.bandcamp.com")), home = "")
    private fun blocking(vararg urls: String) = open.copy(blockedPages = urls.map(::page)).also { assertNull(it.problem()) }.policy { now }

    @Test fun versionsOfASite() {
        for ((host, same) in mapOf("www.reddit.com" to "reddit.com", "old.reddit.com" to "reddit.com",
            "m.youtube.com" to "youtube.com", "en.m.wikipedia.org" to "en.wikipedia.org", "www.bbc.co.uk" to "bbc.co.uk",
            "music.youtube.com" to "music.youtube.com", "m.com" to "m.com", "www.com" to "www.com",
            "www.bandcamp.com" to "bandcamp.com", "artist.bandcamp.com" to "artist.bandcamp.com", "m.site.ru" to "site.ru",
            "news.example.org" to "news.example.org", "localhost" to "localhost"))
            assertEquals(host, same, SamePage.host(host))
    }

    @Test fun aBlockedPageStaysBlockedAtItsOtherAddresses() {
        val p = blocking("https://www.reddit.com/r/foo")
        for (u in listOf("https://www.reddit.com/r/foo", "https://www.reddit.com/r/FOO/top", "https://www.reddit.com/R/foo",
            "https://reddit.com/r/foo", "https://old.reddit.com/r/Foo/", "https://np.reddit.com/r/%66oo", "https://m.reddit.com:8443/r/foo?x=1")) {
            assertFalse(u, p.allowsPage(u))
            assertFalse(u, p.allowsFrame(u))
            assertFalse(u, p.allowsDownload(u))
        }
        for (u in listOf("https://www.reddit.com/r/food", "https://www.reddit.com/", "https://i.reddit.com/r/foo", "https://example.org/r/foo"))
            assertTrue(u, p.allowsPage(u))
        assertFalse(blocking("https://en.wikipedia.org/wiki/Topic").allowsPage("https://en.m.wikipedia.org/wiki/Topic"))
        assertTrue(blocking("https://en.wikipedia.org/wiki/Topic").allowsPage("https://de.wikipedia.org/wiki/Topic"))
    }

    @Test fun aBlockedVideoIsBlockedHoweverItWasWritten() {
        val addresses = listOf(video, "https://m.youtube.com/watch?v=$id&t=3", "https://youtu.be/$id", "https://www.youtube.com/embed/$id",
            "https://www.youtube-nocookie.com/embed/$id?rel=0", "https://www.youtube.com/live/$id", "https://www.youtube.com/v/$id",
            "https://www.youtube.com/watch/$id", "https://music.youtube.com/watch?v=$id")
        for (written in addresses) {
            val p = blocking(written)
            for (u in addresses + "https://www.youtube.com/embed/zzzzzzzzzzz?playlist=yyyyyyyyyyy,$id") {
                assertFalse("$written blocks $u", p.allowsPage(u))
                assertFalse("$written blocks $u in a page", p.allowsFrame(u, "https://example.org/"))
            }
            // IDs differ by capitals, and the rest of YouTube stays open.
            for (u in listOf("https://youtu.be/${id.uppercase()}", "https://www.youtube.com/watch?v=${id.lowercase()}",
                "https://www.youtube.com/embed/zzzzzzzzzzz", "https://www.youtube.com/", "https://www.youtube.com/@channel",
                "https://www.youtube.com/results?search_query=$id")) assertTrue("$written leaves $u", p.allowsPage(u))
        }
        assertFalse("can't be read", blocking(video).allowsPage("https://www.youtube.com/watch?v=good&x=%zz"))
    }

    @Test fun blockingAChannelOrTheHomepageIsNotAboutVideos() {
        val channel = blocking("https://www.youtube.com/@channel")
        assertFalse(channel.allowsPage("https://m.youtube.com/@Channel/videos"))
        assertTrue(channel.allowsPage(video))
        val home = open.copy(blockedPages = listOf(Pages.Page.currentForBlock("https://m.youtube.com/")!!)).policy { now }
        assertFalse(home.allowsPage("https://www.youtube.com/"))
        assertTrue(home.allowsPage(video))
    }

    @Test fun approvalsNeverSpread() {
        val s = Settings(emptyList(), home = "", pages = listOf(page(video), page("https://www.reddit.com/r/foo")))
        val p = s.policy { now }
        assertTrue(p.allowsPage(video))
        assertTrue(p.allowsPage("https://www.reddit.com/r/foo"))
        for (u in listOf("https://m.youtube.com/watch?v=$id", "https://youtu.be/$id", "https://www.youtube.com/embed/$id",
            "https://old.reddit.com/r/foo", "https://www.reddit.com/r/FOO")) assertFalse(u, p.allowsPage(u))
    }

    @Test fun hoursLimitsAndPausesHoldThereToo() {
        val evening = TimeGroup("Evening", listOf(TimeWindow(DayOfWeek.values().toSet(), LocalTime.of(18, 0), LocalTime.of(19, 0))))
        val hours = open.copy(pages = listOf(page(video))).editingGroup(null, evening, setOf(video))
        assertNull(hours.problem())
        for (u in listOf(video, "https://youtu.be/$id", "https://m.youtube.com/watch?v=$id")) {
            assertFalse(u, hours.policy { now }.allowsPage(u))
            assertTrue(u, hours.policy { now.withHour(18) }.allowsPage(u))
        }
        val daily = open.copy(pages = listOf(page(video))).editingGroup(null, TimeGroup("Video", emptyList(), DailyLimit(1, 0)), setOf(video))
        val clock = DailyLimits(daily, now.toLocalDate(), asOf = now)
        clock.update(listOf("https://m.youtube.com/watch?v=$id"), 0, now)
        clock.update(emptyList(), 60_000, now.plusMinutes(1))
        assertEquals(0, clock.remainingMinutes("Video"))
        assertFalse(daily.policy(limits = clock) { now }.allowsPage("https://youtu.be/$id"))
        val paused = open.copy(blockUntil = mapOf(page(video) to now.plusHours(1).toInstant()))
        assertFalse(paused.policy { now }.allowsPage("https://youtu.be/$id"))
        assertTrue(paused.policy { now.plusHours(1) }.allowsPage("https://youtu.be/$id"))
    }

    @Test fun theReviewSeesAnOverlapWithAnApprovedPageElsewhere() {
        val s = Settings(emptyList(), home = "", pages = listOf(page("https://youtu.be/$id")))
        assertTrue(s.overlapsAllowlist(Request.Page(page(video))))
        assertFalse(s.overlapsAllowlist(Request.Page(page("https://www.youtube.com/watch?v=zzzzzzzzzzz"))))
    }
}
