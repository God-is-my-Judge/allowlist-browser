package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SettingsTest {
    private val s = Settings(
        sites = listOf(Entry("studycards.example.org", true), Entry("example.org")),
        alsoAllow = listOf(Entry("cdnjs.cloudflare.com")),
        home = "https://studycards.example.org/deckshuffle.html",
        blockOtherSites = true,
        allowFiles = false,
        pages = listOf(Pages.Page.parse("https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live")!!),
    )

    @Test fun roundTrip() {
        assertEquals(s, Settings.decode(s.encode()))
        assertEquals(Settings.starter, Settings.decode(Settings.starter.encode()))
    }

    @Test fun starterList() {
        assertNull(Settings.starter.problem())
        assertFalse("not on the public starting list", Settings.starter.sitesList().allowsHost("www.studycards.example.org"))
        assertEquals("no home page: start on a new tab", "", Settings.starter.home)
        assertTrue(Settings.starter.sitesList().allowsHost("www.blueletterbible.org"))
        assertFalse(Settings.starter.sitesList().allowsHost("en.wikipedia.org"))
        assertTrue(Settings.starter.allowFiles)
        assertTrue(Settings.starter.blockOtherSites)
    }

    @Test fun problemsInWords() {
        assertNull("an empty list is fine: nothing opens", s.copy(sites = emptyList(), pages = emptyList(), home = "").problem())
        assertNull("no home page: start on a new tab", s.copy(home = "").problem())
        assertEquals("The home page must be on one of the listed sites or pages.", s.copy(home = "https://example.com/").problem())
        assertNull("a single page as home", s.copy(home = "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live").problem())
        assertEquals("The home page must be on one of the listed sites or pages.",
            s.copy(home = "https://sovereigngracemusic.bandcamp.com/album/other").problem())
        assertEquals("The home page isn't a web address.", s.copy(home = "javascript:alert(1)").problem())
        assertNull("subdomain of a listed site", s.copy(home = "https://www.studycards.example.org/").problem())
    }

    @Test fun oldFilesWithoutPagesStillRead() {
        val old = "site *.studycards.example.org\nhome https://studycards.example.org/\nblock-other-sites true\nallow-files true\n"
        assertEquals(emptyList<Pages.Page>(), Settings.decode(old)!!.pages)
    }

    @Test fun newerLines() {
        val old = "site *.studycards.example.org\nhome https://studycards.example.org/\nblock-other-sites true\nallow-files true\n"
        assertTrue("files from before 0.7 allow removing", Settings.decode(old)!!.userMayRemove)
        val off = s.copy(userMayRemove = false, home = "")
        assertEquals(off, Settings.decode(off.encode()))
        assertNull(Settings.decode(s.encode().replace("user-may-remove true", "user-may-remove perhaps")))
        val empty = Settings(sites = emptyList(), home = "")
        assertEquals(empty, Settings.decode(empty.encode()))
    }

    @Test fun removingTheHomeSiteClearsHome() {
        assertEquals("another site removed: home stays", s.home, s.copy(sites = s.sites.dropLast(1)).keepingHomeValid().home)
        assertEquals("home's site removed: cleared", "", s.copy(sites = s.sites.drop(1)).keepingHomeValid().home)
        assertNull(s.copy(sites = s.sites.drop(1)).keepingHomeValid().problem())
    }

    @Test fun anythingUnreadableGivesNull() {
        val good = s.encode()
        assertNotNull(Settings.decode(good))
        for (bad in listOf(
            good + "site not a host!\n",
            good + "frobnicate yes\n",
            good + "page https://bandcamp.com/\n",
            good + "page https://x.bandcamp.com/a/../b\n",
            good.replace("allow-files false", "allow-files maybe"),
            good.replace("home https://studycards.example.org/deckshuffle.html", "home https://evil.com/"),
            good.replace("allow-files false\n", ""),
            "",
        )) assertNull(bad, Settings.decode(bad))
    }

    @Test fun storeClosedWhenNothingSavedOrDamaged() {
        val dir = Files.createTempDirectory("store").toFile()
        try {
            val store = Store(dir)
            store.upgrade(Waiting.Clock(0, 1))
            assertNull("fresh install: nothing open", store.settings())
            store.save(s)
            assertEquals(s, Store(dir).settings())
            File(dir, "settings.txt").writeText("site *.\n")          // damaged
            assertNull(store.settings())
            assertFalse(File(dir, "settings.txt.new").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun theStartingListOpensDuringTheWait() {
        val p = Settings.starter.policy()
        assert(p.allowsPage("https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"))
        assert(p.allowsPart("https://f4.bcbits.com/img/a1_10.jpg", "https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live"))
        assert(!p.allowsPage("https://sovereigngracemusic.bandcamp.com/album/another-album"))
        assertTrue(p.allowsPage("https://read.lsbible.org/?q=John+3%3A16"))
        assertTrue(p.allowsPage("https://www.lsbible.org/"))
        assertTrue(p.allowsPage("https://lsbible.org/"))
        val csbPassage = "https://read.csbible.com/?book=john&chapter=3&verse=16"
        assertTrue(p.allowsPage(csbPassage))
        assertTrue(p.allowsPart("https://read.csbible.com/style.css", csbPassage))
        for (host in listOf("csbible.com", "www.csbible.com", "extra.read.csbible.com")) {
            val url = "https://$host/"
            assertFalse(host, p.allowsPage(url))
            assertFalse(host, p.allowsPart(url, csbPassage))
        }
        assert(p.allowsPage("https://www.blueletterbible.org/"))
        assert(!p.allowsPage("https://www.example.com/"))
        assert(Settings.starter.problem() == null)
    }
}
