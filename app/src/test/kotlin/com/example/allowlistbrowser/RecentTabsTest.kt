package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertNull
import org.junit.Test

class RecentTabsTest {
    @get:Rule val folder = TemporaryFolder()
    private val store get() = Store(folder.root)
    private val a = "https://example.org/a"
    private val b = "https://example.org/b"

    @Test fun newestTenStayAvailableAfterTheUndoButtonExpires() {
        val recent = RecentTabs(store)
        for (i in 1..12) recent.remember("https://example.org/$i", 10_000L + i, false)
        recent.refresh(10_011L) { true }
        assertEquals("https://example.org/12", recent.quickUndo?.url)
        recent.refresh(10_012L) { true }
        assertNull(recent.quickUndo)
        assertEquals((12 downTo 3).map { "https://example.org/$it" }, recent.newestFirst.map { it.url })
        val chosen = recent.newestFirst[3]
        assertTrue(recent.take(chosen))
        assertFalse(recent.take(chosen))
        recent.endSession()
        assertFalse(recent.hasRecent)
    }

    @Test fun blockedEntriesDisappearFromUndoThePickerAndSavedHistory() {
        val recent = RecentTabs(store)
        recent.remember(a, 10_000L, true)
        recent.remember(b, 11_000L, true)
        val oldChoice = recent.quickUndo!!
        val policy = Settings(sites = listOf(Allowlist.Entry("example.org")), home = "",
            blockedPages = listOf(Pages.Page.parse(b)!!)).policy()
        assertTrue(recent.refresh(200L, policy::allowsPage))
        assertNull(recent.quickUndo)
        assertFalse(recent.take(oldChoice))
        assertEquals(listOf(a), RecentTabs(store).newestFirst.map { it.url })
    }

    @Test fun savingStartsWithTheClosesYouOptIntoAndClearForgetsBothLists() {
        val recent = RecentTabs(store)
        recent.remember(a, 10_000L, false)
        recent.remember(b, 12_000L, true)
        recent.remember(a, 14_000L, false)
        assertEquals(listOf(b), RecentTabs(store).newestFirst.map { it.url })
        recent.clear()
        assertNull(recent.quickUndo)
        assertFalse(recent.hasRecent)
        assertFalse(RecentTabs(store).hasRecent)
    }

    @Test fun theQuickUndoEndsAtItsOwnTimeoutAndTheListKeepsTheClose() {
        val recent = RecentTabs(store)
        recent.remember(a, 30_000L, true)
        recent.refresh(29_999L) { true }
        assertEquals(a, recent.quickUndo?.url)
        recent.refresh(30_000L) { true }
        assertNull(recent.quickUndo)
        assertEquals(listOf(a), RecentTabs(store).newestFirst.map { it.url })
        recent.remember(b, 50_000L, false)
        assertTrue(recent.take(recent.quickUndo!!))
        assertNull(recent.quickUndo)
    }

    @Test fun duplicateUrlsRepresentSeparateClosesAndTakingOneIsPersisted() {
        val recent = RecentTabs(store)
        repeat(2) { recent.remember(a, 10_000L, true) }
        assertTrue(recent.take(recent.quickUndo!!))
        assertNull(recent.quickUndo)
        assertEquals(listOf(a), RecentTabs(store).newestFirst.map { it.url })
    }

    @Test fun aRestartReturnsToTheTabThatWasShowing() {
        val saved = listOf("https://example.com/", "https://example.net/", "https://example.org/?study=current", "https://example.org/")
        assertEquals(2, reopenedSelection(saved, 2) { true })
        // Duplicate addresses: the position decides, not the address.
        assertEquals(1, reopenedSelection(listOf("https://a.example/", "https://a.example/"), 1) { true })
        // The showing tab no longer opens: its nearest neighbour, the newer one on a tie.
        val notStudy = { url: String -> !url.contains("study") }
        assertEquals(2, reopenedSelection(saved, 2, notStudy))   // example.org/, third of the three that reopen
        // The oldest was showing and it and its neighbour are refused: the first of the two that reopen.
        assertEquals(0, reopenedSelection(saved, 0) { it != "https://example.com/" && it != "https://example.net/" })
        // Nothing recorded (an older version, or a new-tab page was showing): the newest.
        assertEquals(3, reopenedSelection(saved, -1) { true })
        assertNull(reopenedSelection(saved, 1) { false })
    }
}
