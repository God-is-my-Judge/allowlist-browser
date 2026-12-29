package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

/** A list edit available without Admin must only narrow access. */
class RemovalPolicyTest {
    private val schedule = TimeGroup("Study", listOf(TimeWindow(
        DayOfWeek.values().toSet(), LocalTime.of(18, 0), LocalTime.of(19, 0))))
    private val broad = TimeGroup("Open hours", listOf(TimeWindow(
        DayOfWeek.values().toSet(), LocalTime.of(10, 0), LocalTime.of(20, 0))))
    private val school = Allowlist.Entry("school.test", subdomains = true)
    private val sub = Request.Site(Allowlist.Entry("library.school.test"))
    private val page = Request.Page(Pages.Page.parse("https://library.school.test/book")!!)
    private val settings = Settings(listOf(sub.entry), home = "", timeGroups = listOf(schedule, broad))
        .assigning(sub.listKey, schedule)
    private val at = ZonedDateTime.parse("2026-12-21T14:00:00Z")
    private fun checkPermission(s: Settings, entry: Request) {
        assertNull(s.problem())
        assertFalse(s.policy { at }.allowsPage(page.page.url))
        assertFalse("An overlapping schedule requires Admin approval", s.canRemoveWithoutPin(entry))
    }

    @Test fun respectsHoursWithGeneralAccess() {
        checkPermission(settings.copy(generalAccessGroup = broad.name), sub)
    }

    @Test fun respectsHoursForSpecificSiteCoveredByBroaderSite() {
        checkPermission(settings.copy(sites = listOf(school, sub.entry)), sub)
    }

    @Test fun respectsHoursForSpecificPageCoveredBySite() {
        val list = settings.copy(pages = listOf(page.page)).assigning(sub.listKey, null)
        checkPermission(list.assigning(page.listKey, schedule), page)
    }

    @Test fun turningOffMinutesPreservesWeeklyHours() {
        val hoursOnly = schedule.copy(limit = DailyLimit(30, 0, enabled = false))
        checkPermission(settings.copy(timeGroups = listOf(hoursOnly, broad), generalAccessGroup = broad.name), sub)
    }

    @Test fun unrelatedOrdinaryRemovalsRemainAvailable() {
        assertTrue(settings.canRemoveWithoutPin(sub))
        val untimed = settings.assigning(sub.listKey, null).copy(generalAccessGroup = broad.name)
        assertTrue(untimed.canRemoveWithoutPin(sub))
        assertFalse(untimed.copy(userMayRemove = false).canRemoveWithoutPin(sub))
    }

    @Test fun disabledDailyOnlyLimitDoesNotRestrictAnOtherwiseOrdinaryEntry() {
        val disabled = TimeGroup(schedule.name, emptyList(), DailyLimit(30, 0, enabled = false))
        val s = settings.copy(timeGroups = listOf(disabled, broad), generalAccessGroup = broad.name)
        assertNull(s.problem())
        assertTrue(s.canRemoveWithoutPin(sub))
    }

    @Test fun eachPermittedEditOnlyNarrowsTheSetOfAccessiblePages() {
        val overlapping = settings.copy(sites = listOf(school, sub.entry), pages = listOf(page.page))
        val configurations = listOf(settings, overlapping, overlapping.assigning(page.listKey, schedule),
            settings.copy(generalAccessGroup = broad.name),
            overlapping.assigning(sub.listKey, null).assigning(page.listKey, schedule))
        val addresses = listOf(page.page.url, "https://library.school.test/", "https://school.test/",
            "https://other.school.test/", "https://unlisted.test/")
        for (s in configurations) {
            assertNull(s.problem())
            for (entry in s.allowedEntries().filter(s::canRemoveWithoutPin)) {
                val after = s.withoutAllow(entry)
                assertNull(after.problem())
                for (hour in 0..23) {
                    val beforePolicy = s.policy { at.withHour(hour) }
                    val afterPolicy = after.policy { at.withHour(hour) }
                    for (address in addresses) {
                        if (afterPolicy.allowsPage(address)) assertTrue(beforePolicy.allowsPage(address))
                        if (afterPolicy.allowsDownload(address)) assertTrue(beforePolicy.allowsDownload(address))
                    }
                }
            }
        }
    }
}
