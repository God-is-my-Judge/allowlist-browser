package com.example.allowlistbrowser

import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ProtectedVideoTest {
    private val day = LocalDate.parse("2026-12-29")
    private val shop = Allowlist.Entry("shop.test", subdomains = true)
    private val other = Allowlist.Entry("other.test", subdomains = true)
    private val list = Settings(listOf(shop, other), home = "")
    private val allowed = list.allowingProtectedVideo(shop, day)
    private val film = "https://www.shop.test/video/1?autoplay=1"

    @Test fun isOffUntilThePinAllowsTheSite() {
        assertTrue(list.policy().allowsPage(film))
        assertFalse(list.policy().allowsProtectedVideo(film))
        assertTrue(allowed.policy().allowsProtectedVideo(film))
        assertFalse(allowed.policy().allowsProtectedVideo("https://www.other.test/"))
        assertFalse(allowed.policy().allowsProtectedVideo("https://notshop.test/"))
        assertFalse(allowed.withoutProtectedVideo(shop).policy().allowsProtectedVideo(film))
    }

    @Test fun neverOpensAnAddress() {
        val alone = Settings(emptyList(), home = "").allowingProtectedVideo(shop, day)
        assertFalse(alone.policy().allowsPage(film))
        assertFalse(alone.policy().allowsPart(film))
        assertFalse(alone.policy().allowsFrame(film))
        assertFalse(alone.policy().allowsDownload(film))
        assertFalse(alone.policy().allowsProtectedVideo(film))
        assertTrue(alone.allHosts().isEmpty())
        assertEquals(alone.copy(protectedVideo = emptyMap()).policy().pageProblem(film), alone.policy().pageProblem(film))
    }

    @Test fun blocksHoursAndLimitsStillWin() {
        val blocked = allowed.withBlock(Request.Site(shop), move = false)
        assertFalse(blocked.policy().allowsProtectedVideo(film))
        val evening = TimeGroup("Evening", listOf(TimeWindow.decode("1,2,3,4,5,6,7\t18:00\t20:00")!!))
        val timed = allowed.copy(timeGroups = listOf(evening), hours = mapOf("*.shop.test" to "Evening"))
        val at = ZonedDateTime.parse("2026-12-29T19:00:00Z")
        assertTrue(timed.policy { at }.allowsProtectedVideo(film))
        assertFalse(timed.policy { at.plusHours(2) }.allowsProtectedVideo(film))
        assertFalse(timed.policy { null }.allowsProtectedVideo(film))
    }

    @Test fun generalAccessDoesNotAllowItForEverySite() {
        val always = TimeGroup("All", listOf(TimeWindow.decode("1,2,3,4,5,6,7\t08:00\t20:00")!!))
        val general = allowed.copy(timeGroups = listOf(always), generalAccessGroup = "All")
        val policy = general.policy { ZonedDateTime.parse("2026-12-29T12:00:00Z") }
        assertTrue(policy.allowsPage("https://films.test/"))
        assertFalse(policy.allowsProtectedVideo("https://films.test/"))
        assertTrue(policy.allowsProtectedVideo(film))
    }

    @Test fun takingItBackReachesAnOpenPageBeforeTheRestart() {
        val access = OpenPageAccess { allowed.policy() }
        assertTrue(access.allowsProtectedVideo(film))
        access.saved = list.policy()
        assertFalse(access.allowsProtectedVideo(film))
        assertNull(access.pageProblem(film))
        val before = OpenPageAccess { list.policy() }
        before.saved = allowed.policy()
        assertFalse(before.allowsProtectedVideo(film))
    }

    @Test fun theSiteIsTheWholeSiteOrTheHostAlone() {
        assertEquals(Allowlist.Entry("amazon.com", true), ProtectedVideo.siteOf("https://www.amazon.com/gp/video/detail/1"))
        assertEquals(Allowlist.Entry("amazon.co.uk", true), ProtectedVideo.siteOf("https://www.amazon.co.uk/"))
        assertEquals(Allowlist.Entry("someone.github.io"), ProtectedVideo.siteOf("https://someone.github.io/player"))
        for (url in listOf(null, "http://www.amazon.com/", "https://www.amazon.com:8443/", "about:blank", "blob:https://www.amazon.com/1"))
            assertNull(url, ProtectedVideo.siteOf(url))
    }

    /** Google's consent rule: say what is sent, and to whom, wherever a site can be allowed. */
    @Test fun saysWhatGoogleReceivesWhereverASiteIsAllowed() {
        val notice = ProtectedVideo.notice
        for (part in listOf("Widevine", "Google", "IP address", "identifier")) assertTrue(part, part in notice)
        assertEquals(notice, ProtectedVideo.Approval(shop, day).note)
        assertEquals("\n\n" + notice, ProtectedVideo.noticeFor(list, allowed))
        assertEquals("", ProtectedVideo.noticeFor(allowed, allowed))
        assertEquals("", ProtectedVideo.noticeFor(allowed, list))
    }

    @Test fun savesAndReadsStrictly() {
        val text = allowed.encode()
        assertTrue(text.contains("protected-video *.shop.test\t2026-12-29\n"))
        assertEquals(allowed, Settings.decode(text))
        assertFalse(list.encode().contains("protected-video"))
        for (line in listOf("protected-video", "protected-video *.shop.test", "protected-video *.shop.test\tsoon",
            "protected-video *.\t2026-12-29", "protected-video https://shop.test/\t2026-12-29",
            "protected-video *.shop.test\t2026-12-29\nprotected-video *.shop.test\t2026-12-30"))
            assertNull(line, Settings.decode(list.encode() + line + "\n"))
    }

    @Test fun thePinScreenShowsAndSavesOneSiteOnly() {
        assertEquals(shop, ProtectedVideo.decode("*.shop.test"))
        for (value in listOf(null, "", "https://shop.test/", "SHOP.test", " *.shop.test", "*.shop.test\n*.other.test")) assertNull(ProtectedVideo.decode(value))
        val change = ProtectedVideo.Approval(shop, day)
        assertEquals(allowed, change.applyTo(list))
        assertNull(change.applyTo(allowed))
        assertTrue(change.scope.startsWith("shop.test"))
    }

    @Test fun aTypedAddressMeansTheWholeSiteOnlyWithItsSubdomains() {
        assertEquals(shop, ProtectedVideo.typed(Allowlist.Entry("www.shop.test", true)))
        assertEquals(shop, ProtectedVideo.typed(shop))
        assertEquals(Allowlist.Entry("www.shop.test"), ProtectedVideo.typed(Allowlist.Entry("www.shop.test")))
    }

    @Test fun addingFromAListLeavesThePermissionBehindAndReplacingShowsIt() {
        val friend = Settings(listOf(shop), home = "").allowingProtectedVideo(shop, day)
        assertTrue(Settings(emptyList(), home = "").addingFrom(friend, setOf("*.shop.test")).protectedVideo.isEmpty())
        assertEquals(listOf("Protected video allowed · *.shop.test"), AdminReview.changes(list, allowed))
        assertEquals(listOf("Protected video removed · *.shop.test"), AdminReview.changes(allowed, list))
        assertEquals(emptyList<String>(), AdminReview.changes(allowed, list.allowingProtectedVideo(shop, day.plusDays(1))))
    }

    @Test fun theReviewNamesEachSiteRuleThatChanged() {
        val host = Allowlist.Entry("cdn.test")
        assertEquals(listOf("Helper host added · cdn.test for shop.test"), AdminReview.changes(list, list.withExtra("*.shop.test", host)))
        assertEquals(listOf("Helper host removed · cdn.test"), AdminReview.changes(list.copy(alsoAllow = listOf(host)), list))
        assertEquals(listOf("Google reCAPTCHA · On", "Show pictures · Off"),
            AdminReview.changes(list, list.copy(captcha = setOf(Captcha.RECAPTCHA), loadPictures = false)))
        // Removing the site is one decision, even though its helper hosts go with it.
        val helped = list.withExtra("*.shop.test", host)
        assertEquals(listOf("Allowlist removed · *.shop.test"),
            AdminReview.changes(helped, helped.withoutAllow(Request.Site(shop)).keepingHomeValid()))
    }
}
