package com.example.allowlistbrowser

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

/** A page inside another page answers to its own site's rules. */
class EmbeddedPageTest {
    private val now = ZonedDateTime.parse("2026-12-28T14:00:00-08:00[America/Los_Angeles]")
    private val blog = "https://blog.org/post"
    private val inner = "https://www.youtube.com/embed/abcdefghijk"
    private val still = EmbeddedPage(inner)
    private val group = TimeGroup("Videos", emptyList(), DailyLimit(2, 0))
    private val settings = Settings(listOf(Allowlist.Entry("youtube.com", true), Allowlist.Entry("blog.org")), home = "")
        .editingGroup(null, group, setOf("*.youtube.com"))

    @Test fun onlyAnInnerPageInUseSpends() {
        fun spending(page: EmbeddedPage, visible: Boolean = true, playing: Boolean = false) =
            EmbeddedPage.spending(listOf(page), visible, playing).isNotEmpty()
        assertFalse("just part of the article", spending(still))
        assertTrue(spending(still.copy(playing = true)))
        assertTrue("without sound", spending(still.copy(playing = true), playing = false))
        assertTrue(spending(still.copy(used = true, touched = true)))
        assertFalse("used a while ago", spending(still.copy(touched = true)))
        assertTrue("in the background", spending(still.copy(playing = true), visible = false, playing = true))
        assertFalse(spending(still.copy(used = true, touched = true, playing = true), visible = false))
        assertTrue("its player is out of sight", spending(still.copy(touched = true), playing = true))
        assertFalse("something else plays", spending(still, playing = true))
        val other = EmbeddedPage("https://other.org/player", playing = true)
        assertEquals(listOf(other.url), EmbeddedPage.spending(listOf(still.copy(touched = true), other), true, true))
    }

    @Test fun anInnerPageCannotClaimToBeAnotherSite() {
        assertEquals(inner + "x", still.updated(inner + "x", true, true, true).url)
        for (claim in listOf("https://blog.org/", "", "about:blank", "javascript:0")) assertEquals(inner, still.updated(claim, true, false, false).url)
    }

    @Test fun watchingInsideAnArticleSpendsTheVideosOwnMinutesAndThenCloses() {
        val clock = DailyLimits(settings, now.toLocalDate(), asOf = now)
        val policy = settings.policy(limits = clock) { now }
        assertNull("reading costs nothing", clock.update(listOf(blog), 0, now).delay)
        val watching = listOf(blog, inner)
        assertNotNull(clock.update(watching, 600_000, now).delay)
        assertFalse(clock.update(watching, 719_999, now).recheck)
        assertTrue(policy.allowsFrame(inner, blog))
        assertTrue(clock.update(watching, 720_000, now).recheck)
        assertFalse(policy.allowsFrame(inner, blog))
        assertTrue("the article stays", policy.allowsPage(blog))
        assertEquals("Daily time limit reached.", policy.restriction(inner))
        assertEquals(0, clock.remainingMinutes(group.name))
    }
}
