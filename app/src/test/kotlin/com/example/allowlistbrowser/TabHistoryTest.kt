package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabHistoryTest {
    private val a = TabHistory.Page("https://listed.example/a", "First")
    private val b = TabHistory.Page("https://listed.example/b", "Second")
    private val other = TabHistory.Page("https://other.example/", "Other")
    private val list = Settings(listOf(Allowlist.Entry("listed.example")), home = "").policy()

    @Test fun bothDirectionsKeepRealIndicesAndSkipUnavailablePages() {
        val history = TabHistory(3, listOf(a, other, a, b, other, b, a))
        assertEquals(listOf(2, 0), history.choices(false, false, list).map { it.index })
        assertEquals(listOf(5, 6), history.choices(true, false, list).map { it.index })
        assertEquals(listOf(3, 5, 6), history.choices(true, true, list).map { it.index })
        assertTrue(TabHistory(0, listOf(a)).choices(false, false, list).isEmpty())
        assertTrue(TabHistory(-1, emptyList()).choices(true, true, list).isEmpty())
    }

    @Test fun jumpingBackImmediatelyOffersForwardEvenBeforeTheNextEngineReport() {
        val history = TabHistory(2, listOf(a, b, a))
        val jump = history.choices(false, false, list).last()
        assertEquals(listOf(1, 2), history.at(jump).choices(true, false, list).map { it.index })
    }

    @Test fun anotherSessionOrAnEntryReplacedWhileReadingCannotReuseAnIndex() {
        val original = TabHistory(1, listOf(a, b))
        val entry = original.choices(false, false, list).single()
        assertTrue(original.canJump(entry, list))
        assertFalse(TabHistory(1, listOf(b, b)).canJump(entry, list))
        assertFalse(TabHistory(-1, emptyList()).canJump(entry, list))
    }

    @Test fun hoursAndPauseAreCheckedAgainWhenPicking() {
        val hours = TimeGroup("Hour", listOf(TimeWindow(setOf(DayOfWeek.MONDAY), LocalTime.NOON, LocalTime.of(13, 0))))
        var now = ZonedDateTime.parse("2026-12-14T12:59:59Z")
        val settings = Settings(listOf(Allowlist.Entry("listed.example")), home = "",
            timeGroups = listOf(hours), generalAccessGroup = hours.name)
        val policy = settings.policy { now }
        val history = TabHistory(1, listOf(other, a))
        val entry = history.choices(false, false, policy).single()
        assertTrue(history.canJump(entry, policy))
        assertFalse(history.canJump(entry, settings.policy(GeneralAccessPause.UntilPin) { now }))
        now = now.plusSeconds(1)
        assertFalse(history.canJump(entry, policy))
    }
}
