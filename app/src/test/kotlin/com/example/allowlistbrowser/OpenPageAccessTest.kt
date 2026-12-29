package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class OpenPageAccessTest {
    private val now = ZonedDateTime.parse("2026-12-28T13:00:00Z")
    private val page = "https://read.test/story"
    private val clip = "https://video.test/play"
    private val site = Allowlist.Entry("video.test")
    private val group = TimeGroup("Video", listOf(TimeWindow(DayOfWeek.values().toSet(),
        LocalTime.of(8, 0), LocalTime.of(20, 0))))
    private val rules = Settings(listOf(site, Allowlist.Entry("read.test")), home = "",
        timeGroups = listOf(group), generalAccessGroup = group.name, hours = mapOf(site.host to group.name))
    private val access = OpenPageAccess { rules.policy { now } }

    @Test fun pausingAPlayingGroupRestrictsOnlyItsPlayersAndGeneralAccess() {
        val outside = "https://outside.test/"
        assertNull(access.pageProblem(outside))
        assertTrue(access.allowsFrame(clip, page))
        assertTrue(access.allowsDownload(clip))
        access.saved = rules.withGroupPause(group, GroupPause(null)).policy { now }
        assertNotNull(access.pageProblem(clip))
        assertNotNull(access.pageProblem(outside))
        assertFalse(access.allowsFrame(clip, page))
        assertFalse(access.allowsPart(clip, page))
        assertFalse(access.allowsDownload(clip))
        assertNull(access.pageProblem(page))
        assertTrue(access.allowsDownload(page))
    }

    @Test fun blockingTheParentClosesTheFramesToo() {
        access.saved = rules.withBlock(Request.Site(Allowlist.Entry("read.test")), move = false).policy { now }
        assertNotNull(access.pageProblem(page))
        assertFalse(access.allowsFrame(clip, page))
        assertFalse(access.allowsPart(clip, page))
        assertNull(access.pageProblem(clip))
    }

    @Test fun generalPauseLeavesListedSitesAlone() {
        access.saved = rules.policy(GeneralAccessPause.UntilPin) { now }
        assertNull(access.pageProblem(clip))
        assertNotNull(access.pageProblem("https://other.test/"))
    }

    @Test fun aMorePermissiveSavedListCannotGrantNewAccessBeforeReload() {
        val original = rules.withBlock(Request.Site(site), move = false).policy { now }
        val beforeReload = OpenPageAccess { original }
        beforeReload.saved = rules.policy { now }
        assertNotNull(beforeReload.pageProblem(clip))
        assertFalse(beforeReload.allowsFrame(clip, page))
        assertFalse(beforeReload.allowsDownload(clip))
        assertFalse(beforeReload.allowsPart(clip, page))
    }
}
