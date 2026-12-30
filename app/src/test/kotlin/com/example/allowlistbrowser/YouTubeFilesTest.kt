package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class YouTubeFilesTest {
    private val youtube = Request.Site(Entry("youtube.com", true))
    private val site = Settings(listOf(youtube.entry, Entry("example.org")), home = "")
    private val full = site.copy(youtubeFiles = YouTubeFile.recommended, youtubeFocus = false)
    private val watch = "https://m.youtube.com/watch?v=M7lc1UVf-VE"
    private val results = "https://www.youtube.com/results?search_query=cooking"
    private val short = "https://m.youtube.com/shorts/123"
    private val image = "https://i.ytimg.com/vi/123/hqdefault.jpg"
    private val avatar = "https://yt3.ggpht.com/channel-picture"
    private val button = "https://fonts.gstatic.com/s/i/youtube_fill/play.svg"
    private val sound = "https://r2.googlevideo.com/videoplayback"
    private val ad = "https://googleads.g.doubleclick.net/pagead/id"
    private val now = ZonedDateTime.parse("2026-12-29T06:25:00Z")

    @Test fun reviewRestoresDetailsForShortsSearchAndWatchWithoutAllowingNavigation() {
        for (source in listOf(short, results, watch)) {
            val p = full.policy()
            assertTrue(p.allowsPage(source))
            for (resource in listOf(image, avatar, button, sound, "https://lh3.googleusercontent.com/photo",
                    "https://www.google.com/images/branding/product/1.png", "https://gstatic.com/youtube/img/1")) {
                assertTrue(resource, p.allowsPart(resource, source))
                assertTrue(resource, Allowlist(full.allHosts()).allows(resource))
                assertFalse(resource, p.allowsPage(resource))
                assertFalse(resource, p.allowsFrame(resource, source))
                assertFalse(resource, p.allowsDownload(resource))
            }
            assertFalse(p.allowsPart(ad, source))
            assertFalse(p.allowsPart("https://www.google.com/search?q=video", source))
            assertFalse(p.allowsPart("https://fonts.gstatic.com/s/roboto/v6/b.woff2", source))
            assertFalse(p.allowsPart("https://www.gstatic.com/youtube/img-other/pic", source))
        }
        val focus = full.copy(youtubeFocus = true).policy()
        assertFalse(focus.allowsPage(short))
        assertFalse(focus.allowsPart(avatar, short))
        assertTrue(focus.allowsPart(image, results))
        assertTrue(focus.allowsPart(avatar, watch))
    }

    @Test fun wholeSiteShortcutNeverPromotesAnExistingException() {
        val base = Settings.starter
        assertTrue(base.canOfferYouTubeSite())
        assertFalse(base.adding(Request.Site(Entry("m.youtube.com"))).canOfferYouTubeSite())
        assertFalse(base.adding(Request.pageOf(watch)!!).canOfferYouTubeSite())
        assertFalse(base.withBlock(Request.pageOf(short)!!).canOfferYouTubeSite())
        assertFalse(base.withTemporaryBlock(youtube, now.toInstant()).canOfferYouTubeSite())
        assertFalse(base.copy(allowUntil = mapOf(youtube to now.toInstant())).canOfferYouTubeSite())
        assertFalse(base.copy(generalAccessGroup = "Weekends").canOfferYouTubeSite())
    }

    @Test fun noAutomaticNewHostsOnUpgradeAndNoPermissionsWithoutYouTube() {
        val old = Settings.decode(site.copy(youtubeFocus = false).encode())!!
        assertNull(old.youtubeFiles)
        assertTrue(old.policy().allowsPart(sound, watch))
        assertTrue(old.policy().allowsPart(button, watch))
        assertFalse(old.policy().allowsPart(image, watch))
        assertFalse(old.policy().allowsPart(ad, watch))
        val absent = full.withoutAllow(youtube)
        assertFalse(absent.policy().allowsPart(sound, watch))
        assertFalse(absent.policy().allowsPart(image, watch))
        assertEquals(listOf(Entry("example.org")), absent.allHosts())
        assertFalse(full.policy().allowsPart(image, "https://example.org/"))
        assertFalse(full.policy().allowsPart(image, "https://youtube.com.evil.example/"))
        assertFalse(full.policy().allowsPart(image))
        assertFalse(full.policy().allowsPart("https://i.ytimg.com.evil.example/a", watch))
        assertFalse(full.policy().allowsPart("https://r.i.ytimg.com/a", watch))
    }

    @Test fun everyPermissionCanBeTurnedOffAndTheDisplayedScopeAndNetworkPolicyAgree() {
        val all = YouTubeFile.entries.toSet()
        for (file in all) {
            val address = "https://" + file.address.replace("*.", "media.") + "/file"
            val included = site.copy(youtubeFiles = setOf(file))
            val removed = site.copy(youtubeFiles = all - file)
            assertEquals(listOf(file.address), included.resourcesFor(youtube))
            assertTrue(file.key, included.policy().allowsPart(address, watch))
            assertTrue(file.key, Allowlist(included.allHosts()).allows(address))
            assertFalse(file.key, removed.policy().allowsPart(address, watch))
            assertFalse(file.key, included.policy().allowsFrame(address, watch))
            if (file.optional) assertFalse(file.key, full.policy().allowsPart(address, watch))
        }
        assertFalse(site.copy(youtubeFiles = setOf(YouTubeFile.AD_ID)).policy()
            .allowsPart("https://googleads.g.doubleclick.net/pagead/another", watch))
        assertFalse(full.policy().allowsFrame("https://accounts.google.com/ServiceLogin", watch))
    }

    @Test fun singleVideoAndTimedAccessKeepTheSameBoundaryIncludingHelpers() {
        val one = Request.pageOf(watch)!!
        val base = full.withoutAllow(youtube)
        val onePage = base.adding(one).policy()
        assertTrue(onePage.allowsPart(image, watch))
        assertFalse(onePage.allowsPage(results))
        assertFalse(onePage.allowsPage(short))
        assertFalse(onePage.allowsPart(image, "https://m.youtube.com/watch?v=different"))
        val grant = AccessTimers.allow(base, one, 1, true, false, now.toInstant())!!
        val after = grant.policy { now.plusMinutes(1) }
        assertTrue(grant.policy { now }.allowsPart(avatar, watch))
        assertFalse(grant.policy { null }.allowsPart(avatar, watch))
        assertFalse(after.allowsPage(watch))
        assertFalse(after.allowsPart(avatar, watch))
        assertFalse(after.allowsPart(sound, watch))
        assertFalse(grant.policy { now }.allowsPart(ad, watch))
        assertFalse(Allowlist(grant.allHosts()).allows(image))
        val connections = TemporaryAccess(grant.allowUntil, grant.activeYouTubeFiles).hosts()
        assertTrue(Allowlist(connections.getValue(now.plusMinutes(1).toInstant())).allows(image))
        assertFalse(Allowlist(connections.values.flatten()).allows(ad))
    }

    @Test fun neitherOwnerNorResourceBlocksCanBeOverriddenByTheChecklist() {
        val active = full.copy(youtubeFiles = YouTubeFile.entries.toSet())
        assertFalse(active.withBlock(Request.parse("ytimg.com")!!).policy().allowsPart(image, results))
        assertFalse(active.withBlock(Request.pageOf(watch)!!).policy().allowsPart(avatar, watch))
        val paused = active.withTemporaryBlock(Request.parse("yt3.ggpht.com")!!, now.plusMinutes(3).toInstant())
        assertFalse(paused.policy { now }.allowsPart(avatar, watch))
        assertTrue(paused.policy { now.plusMinutes(3) }.allowsPart(avatar, watch))
    }

    @Test fun backupRoundTripsAnEmptyOrCustomSetAndRejectsUnknownOrDuplicatePermissions() {
        for (selection in listOf(emptySet(), YouTubeFile.entries.toSet(), setOf(YouTubeFile.THUMBNAILS))) {
            val saved = full.copy(youtubeFiles = selection)
            assertEquals(saved, Settings.decode(saved.encode()))
            val copy = ListFile.encode(saved, null, emptyList(), "today", "test")
            assertEquals(saved, ListFile.decode(copy).lists.single().settings)
            assertNull(Settings.decode(saved.encode() + "youtube-files none\n"))
        }
        for (value in listOf("*.example.com", "thumbnails thumbnails", "streams unknown", "", "none icons"))
            assertNull(Settings.decode(site.encode() + "youtube-files $value\n"))
        assertNull(site.addingFrom(full, setOf(youtube.listKey)).youtubeFiles)
        assertTrue(AdminReview.changes(site, full).any { "i.ytimg.com" in it })
        assertTrue(settingsIndex(true, true).matching("youtube dependencies").single().screen.admin)
    }

    @Test fun reportExtrasRequireSpecificOptInAndNeverPromoteRestrictedPathsToWholeHosts() {
        val key = youtube.listKey
        val hosts = listOf("unfamiliar.example", "doubleclick.net", "fonts.gstatic.com", "www.google.com",
            "www.gstatic.com", "r5.googlevideo.com", "not a host", "i.ytimg.com", "doubleclick.net", "*.example.org")
        val review = FileReview(full, key, hosts)
        assertEquals(listOf(Entry("unfamiliar.example"), Entry("doubleclick.net")), review.entries)
        assertTrue(review.entries.none { review.checked(it) })
        val chosen = review.applyTo(full, setOf(Entry("unfamiliar.example"), Entry("forged.example")))
        val p = chosen.policy()
        val url = "https://unfamiliar.example/image"
        assertTrue(p.allowsPart(url, results))
        assertFalse(p.allowsFrame(url, results))
        assertFalse(p.allowsPage(url))
        assertFalse(p.allowsPart(url, "https://example.org/"))
        assertFalse(p.allowsPart("https://forged.example/extra", results))
        val edit = FileReview(chosen, key, emptyList())
        assertTrue(edit.checked(Entry("unfamiliar.example")))
        assertFalse(edit.applyTo(chosen, emptySet()).policy().allowsPart(url, results))
        assertTrue(FileReview(full.withoutAllow(youtube), key, hosts).entries.isEmpty())
    }
}
