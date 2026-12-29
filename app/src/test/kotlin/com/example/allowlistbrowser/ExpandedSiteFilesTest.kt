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
