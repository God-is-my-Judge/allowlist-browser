package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test

class ExpandedSiteFilesTest {
    private fun suggestions(host: String, children: Boolean = false): List<String> {
        val e = Allowlist.Entry(host, children)
        val rules = Settings(listOf(e), home = "")
        return SiteFiles.suggestions(rules, Settings.show(e)).map { Settings.show(it) }
    }

    @Test fun signInResourcesOnlyAppearForOwnersThatIncludeTheSignInHost() {
        val login = suggestions("login.live.com")
        assertEquals(3, login.size)
        assertEquals(login, suggestions("live.com", true))
        assertTrue(suggestions("outlook.live.com").isEmpty())
        assertTrue(suggestions("live.com").isEmpty())
        assertEquals(listOf("appleid.cdn-apple.com"), suggestions("account.apple.com"))
        assertEquals(listOf("is1-ssl.mzstatic.com"), suggestions("podcasts.apple.com"))
        assertEquals(2, suggestions("apple.com", true).size)
        assertTrue(suggestions("apple.com.other.test").isEmpty())
    }

    @Test fun primeVideoOffersItsFilmFilesAndAmazonShoppingDoesNot() {
        val prime = suggestions("primevideo.com", true)
        assertEquals(prime, suggestions("www.primevideo.com"))
        assertEquals(listOf("m.media-amazon.com", "images-na.ssl-images-amazon.com",
            "cloudfront.xp-assets.aiv-cdn.net", "*.pv-cdn.net"), prime)
        assertFalse(suggestions("amazon.com", true).any { "pv-cdn" in it || "aiv-cdn" in it })
        val owner = "*.primevideo.com"
        val rules = Settings(listOf(Allowlist.Entry("primevideo.com", true)), home = "")
        val all = SiteFiles.suggestions(rules, owner).fold(rules) { s, e -> s.withExtra(owner, e) }
        assertTrue(SiteFiles.suggestions(all, owner).isEmpty())
        val film = "https://abc1.ta.vod-dash.main.amazon.pv-cdn.net/film.mp4"
        assertTrue(all.policy().allowsPart(film, "https://www.primevideo.com/detail/1"))
        assertFalse(all.policy().allowsPage(film))
        assertFalse(all.policy().allowsPart(film, "https://www.amazon.com/"))
        val blocked = rules.copy(blockedSites = listOf(Allowlist.Entry("pv-cdn.net", true)))
        assertFalse("*.pv-cdn.net" in SiteFiles.suggestions(blocked, owner).map { Settings.show(it) })
    }

    @Test fun approvingOneSuggestedHostOnlyProvidesFilesForTheSelectedOwner() {
        val owner = "*.dropbox.com"
        val rules = Settings(listOf(Allowlist.Entry("dropbox.com", true), Allowlist.Entry("other.test")), home = "")
        val choices = SiteFiles.suggestions(rules, owner)
        assertEquals(listOf("cfl.dropboxstatic.com", "fjord.dropboxstatic.com"), choices.map { Settings.show(it) })
        val url = "https://cfl.dropboxstatic.com/site.css"
        val page = "https://www.dropbox.com/"
        assertFalse(rules.policy().allowsPart(url, page))
        val selected = rules.withExtra(owner, choices.first())
        val policy = selected.policy()
        assertTrue(policy.allowsPart(url, page))
        assertFalse(policy.allowsPart("https://fjord.dropboxstatic.com/site.css", page))
        assertFalse(policy.allowsPart(url, "https://other.test/"))
        assertFalse(policy.allowsPage(url))
        assertFalse(policy.allowsFrame(url, page))
        assertFalse(policy.allowsDownload(url))
        val blocked = selected.copy(blockedSites = listOf(choices.last()))
        assertTrue(SiteFiles.suggestions(blocked, owner).isEmpty())
        assertTrue(SiteFiles.suggestions(rules.copy(blockOtherSites = false), owner).isEmpty())
    }
}
