package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.8: hosts allowed for one site or page, CAPTCHA switches, "Show pictures", known hosts. */
class ScopedTest {
    private val album = "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"
    private val s = Settings(
        sites = listOf(Entry("example.org", true), Entry("blueletterbible.org", true)),
        home = "",
        pages = listOf(Pages.Page.parse(album)!!),
        extras = mapOf("*.example.org" to listOf(Entry("cdn.fonts.net")), album to listOf(Entry("vimeocdn.com", true))),
    )
    private val p = s.policy()

    @Test fun extrasCountOnlyOnTheirOwnPage() {
        assertTrue(p.allowsPart("https://cdn.fonts.net/a.woff2", "https://www.example.org/page"))
        assertFalse("not on another listed site", p.allowsPart("https://cdn.fonts.net/a.woff2", "https://www.blueletterbible.org/"))
        assertFalse("not when the page is unknown", p.allowsPart("https://cdn.fonts.net/a.woff2"))
        assertFalse("never as a page", p.allowsPage("https://cdn.fonts.net/"))
        assertTrue(p.allowsPart("https://f.vimeocdn.com/v.mp4", "$album?from=x"))
        assertFalse(p.allowsPart("https://f.vimeocdn.com/v.mp4", "https://sovereigngracemusic.bandcamp.com/album/other"))
        assertFalse("a frame on an unlisted page doesn't count", p.allowsPart("https://cdn.fonts.net/x", "https://evil.example.com.attacker.net/"))
        assertFalse("a helper is for parts, not a page inside the page", p.allowsFrame("https://cdn.fonts.net/embed", "https://example.org/"))
    }

    /** Admin says helpers are for pictures, scripts and sound: a page shown inside a page needs the list. */
    @Test fun helpersNeverLoadPagesInsidePages() {
        val top = "https://www.example.org/sermons"
        val embed = "https://player.vimeo.com/video/76979871?h=abc&autoplay=1"
        val helper = s.copy(
            extras = mapOf("*.example.org" to listOf(Entry("vimeo.com", true))),
            alsoAllow = listOf(Entry("maps.example.net")),
        ).policy()
        assertTrue("a part from a page's helper", helper.allowsPart("https://player.vimeo.com/api/player.js", top))
        assertFalse("not a frame from it", helper.allowsFrame(embed, top))
        assertTrue("a part from Also allow", helper.allowsPart("https://maps.example.net/tile.png", top))
        assertFalse("not a frame from it", helper.allowsFrame("https://maps.example.net/embed", top))
        assertTrue("Bandcamp's media host, for parts", p.allowsPart("https://f4.bcbits.com/img/a1.jpg", album))
        assertFalse("not as a frame", p.allowsFrame("https://bcbits.com/player", album))
        val open = s.copy(blockOtherSites = false).policy()
        assertTrue("with other sites unblocked, any part", open.allowsPart("https://ads.example.com/a.js", top))
        assertFalse("but not any page inside a page", open.allowsFrame(embed, top))

        // What "Blocked on this page" asks for instead: the embedded page itself, by its path.
        val asked = Request.embeddedPageOf(embed) as Request.Page
        assertEquals("https://player.vimeo.com/video/76979871", asked.page.url)
        val approved = s.copy(pages = s.pages + asked.page).policy()
        assertTrue(approved.allowsFrame(embed, top))
        assertTrue("its settings can change", approved.allowsFrame("https://player.vimeo.com/video/76979871?h=abc&autoplay=0", top))
        assertFalse("not another video", approved.allowsFrame("https://player.vimeo.com/video/1", top))
        assertTrue("a YouTube video keeps its v", (Request.embeddedPageOf("https://www.youtube.com/watch?v=abc&t=3") as Request.Page).page.query == "v=abc")
        assertEquals("a front page: its host", Request.Site(Entry("widget.example.net", true)), Request.embeddedPageOf("https://widget.example.net/?id=3"))
    }

    @Test fun captchaChecksStillLoadAsFrames() {
        val on = s.copy(captcha = setOf(Captcha.RECAPTCHA, Captcha.HCAPTCHA)).policy()
        assertTrue(on.allowsFrame("https://www.google.com/recaptcha/api2/anchor?k=x", "https://www.example.org/form"))
        assertTrue(on.allowsFrame("https://newassets.hcaptcha.com/captcha/v1/x/static/hcaptcha.html", "https://www.example.org/form"))
        assertFalse(p.allowsFrame("https://www.google.com/recaptcha/api2/anchor?k=x", "https://www.example.org/form"))
    }

    @Test fun savedAndRead() {
        val full = s.copy(captcha = setOf(Captcha.HCAPTCHA, Captcha.TURNSTILE), loadPictures = false)
        assertEquals(full, Settings.decode(full.encode()))
        assertTrue(full.encode().contains("captcha turnstile hcaptcha\n"))
        val old = "site *.example.org\nhome \nblock-other-sites true\nallow-files true\n"
        assertTrue("files from before 0.8 show pictures", Settings.decode(old)!!.loadPictures)
        assertNull("a host for a site that isn't listed", Settings.decode(old + "with *.nothere.org cdn.x.net\n"))
        assertNull(Settings.decode(old + "captcha everything\n"))
        // removing a site drops its extras when saved
        val without = s.copy(sites = s.sites.drop(1)) // drops example.org
        assertEquals(listOf(album), Settings.decode(without.encode())!!.extras.keys.toList())
    }

    @Test fun ownersAndRequests() {
        assertEquals(album, s.ownerOf("$album/"))
        assertEquals("*.example.org", s.ownerOf("https://www.example.org/x"))
        assertNull(s.ownerOf("https://other.net/"))
        val r = Request.Extra("*.example.org", Entry("cdnjs.cloudflare.com"))
        assertEquals(listOf(r), Request.decode(Request.encode(listOf(r))))
        assertFalse(s.covers(r))
        val after = s.adding(r)
        assertTrue(after.covers(r))
        assertTrue(after.policy().allowsPart("https://cdnjs.cloudflare.com/x.js", "https://example.org/"))
        assertEquals("approving for a site no longer listed does nothing", s, s.adding(Request.Extra("*.gone.org", Entry("a.net"))))
        assertTrue("the engine may connect to extras", s.allHosts().containsAll(listOf(Entry("cdn.fonts.net"), Entry("vimeocdn.com", true))))
    }

    @Test fun captchaSwitches() {
        val off = s.policy()
        val on = s.copy(captcha = Captcha.values().toSet()).policy()
        for (u in listOf("https://challenges.cloudflare.com/turnstile/v0/api.js", "https://js.hcaptcha.com/1/api.js",
            "https://www.google.com/recaptcha/api.js", "https://www.gstatic.com/recaptcha/releases/x/recaptcha__en.js")) {
            assertFalse(u, off.allowsPart(u, "https://example.org/"))
            assertTrue(u, on.allowsPart(u, "https://example.org/"))
            assertFalse("never a page: $u", on.allowsPage(u))
        }
        assertFalse("only /recaptcha/ on google.com", on.allowsPart("https://www.google.com/search?q=x", "https://example.org/"))
        assertFalse(on.allowsPart("https://www.google.com/recaptchaX/", "https://example.org/"))
        val one = s.copy(captcha = setOf(Captcha.TURNSTILE)).policy()
        assertFalse(one.allowsPart("https://js.hcaptcha.com/1/api.js"))
        assertTrue(s.copy(captcha = setOf(Captcha.RECAPTCHA)).allHosts().contains(Entry("www.google.com")))
    }

    @Test fun knownHosts() {
        assertEquals(KnownHosts.Kind.MEDIA, KnownHosts.describe("s4.bcbits.com").kind)
        assertEquals(Entry("bcbits.com", true), KnownHosts.describe("s4.bcbits.com").suggest)
        assertEquals(KnownHosts.Kind.TRACKER, KnownHosts.describe("www.googletagmanager.com").kind)
        assertEquals(KnownHosts.Kind.ERRORS, KnownHosts.describe("o363271.ingest.us.sentry.io").kind)
        assertEquals(KnownHosts.Kind.PAYMENTS, KnownHosts.describe("js.stripe.com").kind)
        assertEquals(Entry("cdnjs.cloudflare.com"), KnownHosts.describe("cdnjs.cloudflare.com").suggest)
        assertEquals(KnownHosts.Kind.CAPTCHA, KnownHosts.describeUrl("https://www.google.com/recaptcha/api2/anchor").kind)
        assertEquals(KnownHosts.Kind.UNKNOWN, KnownHosts.describeUrl("https://www.google.com/maps").kind)
        assertEquals(KnownHosts.Kind.UNKNOWN, KnownHosts.describe("notbcbits.com").kind)
        assertFalse(KnownHosts.Kind.TRACKER.needed)
        assertEquals(KnownHosts.Kind.TRACKER, KnownHosts.describe("static.cloudflareinsights.com").kind)
        assertEquals(KnownHosts.Kind.TRACKER, KnownHosts.describe("cdn.matomo.cloud").kind)
        assertFalse(KnownHosts.describe("cdn.respond.io").kind.needed)
    }

    @Test fun engineSettingsGoInTheConfig() {
        val y = GeckoConfig.yaml(null, mapOf("permissions.default.image" to 2, "privacy.globalprivacycontrol.enabled" to true))
        assertTrue(y.contains("permissions.default.image: 2"))
        assertTrue(y.contains("privacy.globalprivacycontrol.enabled: true"))
        assertTrue(y.contains("network.http.referer.XOriginTrimmingPolicy: 2"))
    }
}
