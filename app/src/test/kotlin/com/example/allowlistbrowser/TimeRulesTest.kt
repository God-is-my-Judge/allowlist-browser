package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeRulesTest {
    private val afterSchool = TimeGroup("After school", listOf(
        window("15:00", "18:00", DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
        window("16:00", "19:00", DayOfWeek.THURSDAY),
        window("17:00", "20:00", DayOfWeek.MONDAY),
    ))
    private val weekend = TimeGroup("Weekend night", listOf(window("22:30", "01:15", DayOfWeek.SUNDAY)))
    private val site = Entry("example.org", subdomains = true)
    private val page = Pages.Page.parse("https://www.example.org/lessons")!!
    private val saved = Settings(listOf(site), home = "", pages = listOf(page), timeGroups = listOf(afterSchool, weekend))

    @Test fun windowsUseStartInclusiveStopExclusiveAndTheirOwnDays() {
        assertFalse(afterSchool.isOpen(at("2026-11-23T14:59:59")))
        assertTrue(afterSchool.isOpen(at("2026-11-23T15:00")))
        assertTrue(afterSchool.isOpen(at("2026-11-23T19:59")))
        assertFalse(afterSchool.isOpen(at("2026-11-23T20:00")))
        assertFalse(afterSchool.isOpen(at("2026-11-24T16:30")))
        assertTrue(afterSchool.isOpen(at("2026-11-25T17:00")))
        assertFalse(afterSchool.isOpen(at("2026-11-26T15:55")))
        assertTrue(afterSchool.isOpen(at("2026-11-26T18:59")))
    }

    @Test fun overnightUsesStartDayAcrossTheWeekBoundary() {
        assertFalse(weekend.isOpen(at("2026-11-29T00:45")))
        assertFalse(weekend.isOpen(at("2026-11-29T22:29")))
        assertTrue(weekend.isOpen(at("2026-11-29T22:30")))
        assertTrue(weekend.isOpen(at("2026-11-30T00:00")))
        assertTrue(weekend.isOpen(at("2026-11-30T01:14:59")))
        assertFalse(weekend.isOpen(at("2026-11-30T01:15")))
        assertFalse(weekend.isOpen(at("2026-11-30T22:35")))
    }

    @Test fun allMatchingGroupAssignmentsMustBeOpenAndTheClockIsReadOnEveryDecision() {
        val late = TimeGroup("Late", listOf(window("17:00", "21:00", DayOfWeek.MONDAY)))
        var now = at("2026-11-23T15:30")
        val policy = saved.copy(timeGroups = saved.timeGroups + late)
            .assigning(Settings.show(site), afterSchool).assigning(page.url, late).policy { now.atZone(java.time.ZoneOffset.UTC) }
        assertTrue(policy.allowsPage("https://www.example.org/"))
        assertFalse(policy.allowsPage(page.url))
        assertEquals("Outside the hours for Late.", policy.restriction(page.url))
        now = at("2026-11-23T17:00")
        assertTrue(policy.allowsPage(page.url + "/one"))
        now = at("2026-11-23T20:00")
        assertFalse(policy.allowsPage(page.url + "/one"))
        assertFalse(policy.allowsFrame(page.url))
        assertFalse(policy.allowsPart(page.url))
    }

    @Test fun aScheduledPageStaysRestrictedUnderAnAlwaysAllowedSite() {
        val policy = saved.assigning(page.url, weekend).policy { at("2026-11-23T16:00").atZone(java.time.ZoneOffset.UTC) }
        assertFalse(policy.allowsPage(page.url + "/one?view=summary"))
        assertFalse(policy.allowsPage("https://www.example.org/%6cessons"))
        assertFalse(policy.allowsPart("https://www.example.org:8443//lessons;view=one"))
        assertTrue(policy.allowsPage("https://www.example.org/lessons-new"))
        assertTrue(policy.allowsPage("https://www.example.org/"))
        assertTrue(policy.allowsPart("https://www.example.org/assets"))
    }

    @Test fun closedTimeRulesApplyToWebSocketsAndPartsFromAClosedTopPage() {
        val policy = saved.assigning(Settings.show(site), afterSchool).copy(blockOtherSites = false)
            .policy { at("2026-11-23T20:00").atZone(java.time.ZoneOffset.UTC) }
        assertFalse(policy.allowsPart("wss://www.example.org/socket"))
        assertFalse(policy.allowsPart("https://media.example.net/file", top = page.url))
        assertFalse(policy.allowsFrame("about:srcdoc", top = page.url))
        assertTrue(policy.allowsPart("https://media.example.net/file"))
    }

    @Test fun movingAnEntryCreatesADenyThatSurvivesAnOverlappingAllowAndARequest() {
        val exact = Entry("www.example.org")
        val request = Request.Site(exact)
        val before = saved.copy(sites = saved.sites + exact, alsoAllow = listOf(exact),
            extras = mapOf(exact.host to listOf(Entry("media.example.net"))), blockOtherSites = false)
            .assigning(exact.host, afterSchool)
        val blocked = before.withBlock(request)
        assertEquals(listOf(site), blocked.sites)
        assertFalse(exact.host in blocked.hours)
        assertFalse(exact.host in blocked.extras)
        assertEquals("That's on the block list.", Request.problem(request, emptyList(), blocked))
        assertEquals("On the block list.", blocked.policy().restriction(page.url))
        assertFalse(blocked.policy().allowsFrame(page.url))
        assertFalse(blocked.policy().allowsPart("wss://www.example.org/socket", "https://example.org"))
        assertFalse(blocked.policy().allowsPart("blob:https://www.example.org/id"))
        assertTrue(blocked.policy().allowsPage("https://other.example.org/"))
        assertTrue(blocked.withoutBlock(request).policy().allowsPage(page.url))
        assertFalse(exact in blocked.withoutBlock(request).sites)
    }

    @Test fun pathBlocksAreCheckedAcrossResourcesAndAlternativeUrlSpellings() {
        val blocked = saved.copy(blockOtherSites = false).withBlock(Request.Page(page))
        assertFalse(page in blocked.pages)
        val policy = blocked.policy()
        assertFalse(policy.allowsPage(page.url + "/one?view=summary"))
        assertFalse(policy.allowsPart("https://www.example.org:8443/%6cessons%2fone"))
        assertFalse(policy.allowsFrame("https://www.example.org/lessons;mode=one"))
        assertFalse(policy.allowsPage("https://www.example.org/else/%252e%252e/lessons"))
        assertTrue(policy.allowsPart("https://www.example.org/lessonship"))
        assertTrue(policy.allowsFrame("https://www.example.org/library"))
        val removed = saved.copy(sites = emptyList()).withBlock(Request.Page(page)).withoutBlock(Request.Page(page))
        assertFalse(removed.policy().allowsPage(page.url))
    }

    @Test fun manualBlockCanChooseAnExactHostAWholeWildcardOrASinglePath() {
        assertEquals(Request.Site(Entry("news.example.org")), saved.blockTarget("news.example.org"))
        assertEquals(Request.Site(site), saved.blockTarget("*.example.org"))
        assertEquals(Request.Page(page), saved.blockTarget(page.url + "?from=me"))
        assertNull(saved.blockTarget("www.somewhere-else.org"))
        assertNull(saved.blockTarget("javascript:alert(1)"))
        assertNull(saved.withBlock(Request.Site(site)).blockTarget(page.url))
    }

    @Test fun settingsAndMarkdownRetainRestrictionsAndAnIndependentPinSwitch() {
        val s = saved.assigning(Settings.show(site), afterSchool).copy(userMayBlock = false)
            .withBlock(Request.Page(page)).withBlock(Request.Site(Entry("news.example.org")))
        assertTrue(s.userMayRemove)
        assertEquals(s, Settings.decode(s.encode()))
        val copy = ListFile.decode(ListFile.encode(s, saved, emptyList(), "2026-11-27", "0.9.0"))
        assertEquals(0, copy.unreadable)
        assertEquals(listOf(s, saved), copy.lists.map { it.settings })
        val old = Settings.decode("site *.example.org\nhome\nblock-other-sites true\nallow-files true\n")!!
        assertTrue(old.userMayBlock)
        assertTrue(old.policy().allowsPage(page.url))
    }

    @Test fun renamePreservesAssignmentsAndInvalidOrDanglingRulesAreRejected() {
        val s = saved.assigning(page.url, afterSchool)
        val renamed = s.replacingGroup(afterSchool, afterSchool.copy(name = "Evening"))
        assertEquals("Evening", renamed.hours[page.url])
        assertNull(renamed.problem())
        assertFalse(s.copy(timeGroups = listOf(weekend)).problem().isNullOrEmpty())
        assertNull(Settings.decode(s.encode().replace("during ${page.url}\tAfter school", "during ${page.url}\tNo group")))
        assertNull(Settings.decode(s.encode().replace("15:00\t18:00", "15:00\t15:00")))
        assertNull(Settings.decode(s.encode().replace("1,3\t15:00", "8\t15:00")))
        assertNull(Settings.decode(s.encode().replace(page.url + "\tAfter school", "else.example\tAfter school")))
        assertFalse(saved.copy(timeGroups = saved.timeGroups + afterSchool.copy(name = "AFTER SCHOOL")).problem().isNullOrEmpty())
        assertFalse(saved.copy(timeGroups = listOf(TimeGroup("Empty", emptyList()))).problem().isNullOrEmpty())
        assertFalse(saved.copy(timeGroups = listOf(TimeGroup("Tab\tname", afterSchool.windows))).problem().isNullOrEmpty())
        assertFalse(TimeWindow(emptySet(), LocalTime.NOON, LocalTime.MIDNIGHT).problem().isNullOrEmpty())
        assertTrue(s.copy(pages = emptyList()).keepingHomeValid().hours.isEmpty())
    }

    @Test fun pendingSettingsCanBlockAStarterHostWithoutOpeningPendingSites() {
        val starter = Settings.starter
        val target = Request.Site(Entry("www.blueletterbible.org"))
        val pending = saved.withBlock(target).assigning(page.url, afterSchool)
        val active = starter.withPendingBlocks(pending)
        assertFalse(active.policy().allowsPage("https://www.blueletterbible.org/"))
        assertFalse(active.policy().allowsPage(page.url))
        assertTrue(active.hours.isEmpty())
        assertEquals(starter.sites, active.sites)
    }

    private fun window(start: String, stop: String, vararg days: DayOfWeek) =
        TimeWindow(days.toSet(), LocalTime.parse(start), LocalTime.parse(stop))

    private fun at(time: String) = LocalDateTime.parse(time)
}
