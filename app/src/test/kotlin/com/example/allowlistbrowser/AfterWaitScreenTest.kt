package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** The partner's first test after the wait names a site that will really stay closed. */
class AfterWaitScreenTest {
    private val evenings = TimeGroup("Evenings", listOf(TimeWindow(setOf(DayOfWeek.MONDAY), LocalTime.of(18, 0), LocalTime.of(20, 0))))
    private val list = Settings(listOf(Entry("listed.example")), home = "")

    @Test fun allowlistOnlyTriesAnOffListSite() {
        assertEquals(" Try an off-list site too.", Reminders.tryClosedSite(list))
    }

    @Test fun generalAccessTriesABlockedSite() {
        val general = list.copy(timeGroups = listOf(evenings), generalAccessGroup = evenings.name)
            .withBlock(Request.Site(Entry("never.example")), move = false)
        assertEquals(" Try a site on your Block list too.", Reminders.tryClosedSite(general))
    }

    @Test fun generalAccessWithNothingBlockedNamesNoTest() {
        val general = list.copy(timeGroups = listOf(evenings), generalAccessGroup = evenings.name)
        assertEquals("", Reminders.tryClosedSite(general))
    }
}
