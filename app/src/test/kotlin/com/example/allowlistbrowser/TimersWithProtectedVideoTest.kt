package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Address timers and the protected video permission are separate decisions about the same site. */
class TimersWithProtectedVideoTest {
    private val start = ZonedDateTime.of(2026, 12, 30, 12, 0, 0, 0, ZoneOffset.UTC)
    private val shop = Allowlist.Entry("shop.test", true)
    private val site = Request.Site(shop)
    private val film = "https://www.shop.test/film/1"
    private val day = LocalDate.of(2026, 12, 30)
    private val empty = Settings(emptyList(), home = "")
    private fun Settings.timed(minutes: Int) =
        AccessTimers.allow(this, site, minutes, admin = true, waiting = false, at = start.toInstant())!!

    @Test fun aTimerNeverAllowsProtectedVideoByItself() {
        val policy = empty.timed(30).policy(now = { start })
        assertTrue(policy.allowsPage(film))
        assertFalse(policy.allowsProtectedVideo(film))
    }

    @Test fun protectedVideoEndsWithTheTimer() {
        val s = empty.timed(30).allowingProtectedVideo(shop, day)
        assertTrue(s.policy(now = { start.plusMinutes(29) }).allowsProtectedVideo(film))
        assertFalse(s.policy(now = { start.plusMinutes(30) }).allowsProtectedVideo(film))
        assertFalse(s.policy(now = { null }).allowsProtectedVideo(film))
    }

    @Test fun aTimedBlockStopsProtectedVideo() {
        val listed = empty.copy(sites = listOf(shop)).allowingProtectedVideo(shop, day)
        val blocked = AccessTimers.block(listed, site, 15, admin = false, at = start.toInstant())!!
        assertFalse(blocked.policy(now = { start }).allowsProtectedVideo(film))
        assertTrue(blocked.policy(now = { start.plusMinutes(15) }).allowsProtectedVideo(film))
    }

    @Test fun bothAreSavedAndEndingOneKeepsTheOther() {
        val s = empty.timed(30).allowingProtectedVideo(shop, day).copy(youtubeFiles = setOf(YouTubeFile.STREAM))
        assertEquals(s, Settings.decode(s.encode()))
        val ended = AccessTimers.end(s, site, s.allowUntil.getValue(site), block = false, admin = true)!!
        assertEquals(setOf(shop), ended.protectedVideo.keys)
        assertEquals(s.allowUntil, s.withoutProtectedVideo(shop).allowUntil)
        assertEquals(s.protectedVideo, s.withoutExpiredBlocks(start.plusHours(1).toInstant()).protectedVideo)
    }

    @Test fun theChecklistOffersPrimeVideosWholeFilmDomainOnce() {
        val owner = "*.primevideo.com"
        val rules = Settings(listOf(Allowlist.Entry("primevideo.com", true)), home = "")
        val review = FileReview(rules, owner, listOf("abc1.main.amazon.pv-cdn.net", "m.media-amazon.com", "ads.other.test"))
        assertEquals(5, review.entries.size)
        assertEquals(listOf("ads.other.test"), review.entries.filterNot(review::checked).map { it.host })
        val saved = review.applyTo(rules, review.entries.filter(review::checked).toSet())
        assertTrue(Allowlist.Entry("pv-cdn.net", true) in saved.extras.getValue(owner))
        assertFalse(saved.extras.getValue(owner).any { it.host == "ads.other.test" })
    }
}
