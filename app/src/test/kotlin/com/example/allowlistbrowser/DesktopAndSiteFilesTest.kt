package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test

class DesktopAndSiteFilesTest {
    @Test fun fitShowsEveryEdgeAndTwoFingerZoomKeepsItsFocalPoint() {
        val frame = DesktopTransform(1600, 720, 2560, 1440)
        assertEquals(160f, frame.x, .01f)
        assertEquals(0f, frame.y, .01f)
        assertEquals(.5f, frame.scale, .01f)
        val target = (600f - frame.x) / frame.scale
        frame.move(600f, 350f, 650f, 300f, 2f)
        assertEquals(target, (650f - frame.x) / frame.scale, .01f)
        frame.move(0f, 0f, 5000f, 5000f, 1f)
        assertEquals(0f, frame.x, .01f)
        assertEquals(0f, frame.y, .01f)
        frame.move(0f, 0f, -5000f, -5000f, .01f)
        assertEquals(160f, frame.x, .01f)
        assertEquals(0f, frame.y, .01f)
        val vertical = DesktopTransform(720, 1600, 2560, 1440)
        assertEquals(0f, vertical.x, .01f)
        assertEquals((1600f - 405f) / 2, vertical.y, .01f)
    }

    @Test fun suggestionsNeverGrantNavigationOrBroadenOtherSites() {
        val site = "github.com"
        val base = Settings(listOf(Allowlist.Entry(site), Allowlist.Entry("other.test")), home = "")
        val entry = SiteFiles.suggestions(base, site).single()
        val url = "https://github.githubassets.com/site.css"
        val page = "https://github.com/"
        assertFalse(base.policy().allowsPart(url, page))
        assertFalse(entry.subdomains)
        val allow = base.withExtra(site, entry)
        assertTrue(SiteFiles.suggestions(allow, site).isEmpty())
        val policy = allow.policy()
        assertTrue(policy.allowsPart(url, page))
        assertFalse(policy.allowsPart(url, "https://other.test/"))
        assertFalse(policy.allowsPart(url))
        assertFalse(policy.allowsPage(url))
        assertFalse(policy.allowsFrame(url, page))
        assertFalse(policy.allowsDownload(url))
        assertFalse(allow.copy(blockedSites = listOf(entry)).policy().allowsPart(url, page))
        assertTrue(SiteFiles.suggestions(base.copy(blockedSites = listOf(entry)), site).isEmpty())
        val trick = "notgithub.com"
        assertTrue(SiteFiles.suggestions(Settings(listOf(Allowlist.Entry(trick)), home = ""), trick).isEmpty())
        assertTrue(SiteFiles.suggestions(base, "luna.amazon.com").isEmpty())
    }
}
