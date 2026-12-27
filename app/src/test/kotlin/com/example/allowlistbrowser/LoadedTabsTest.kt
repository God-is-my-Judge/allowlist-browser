package com.example.allowlistbrowser

import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LoadedTabsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun desktopChoiceFollowsEachSavedTabEvenWithTheSameAddressAndNoPreview() {
        val store = Store(folder.root)
        val urls = List(3) { "https://example.org/" }
        val ids = List(3) { UUID.randomUUID().toString() }
        val modes = listOf(true, false, true)
        store.saveTabs(urls, 1, ids)
        assertTrue(store.tabDesktopModes(3).isEmpty())
        store.saveTabs(urls, 1, ids, modes)
        val reopened = Store(folder.root)
        assertEquals(modes, reopened.tabDesktopModes(3))
        assertEquals(1, reopened.selectedTab())
        assertEquals(ids, reopened.tabPreviewIds(3))
        assertTrue(reopened.tabDesktopModes(2).isEmpty())
        store.saveTabs(urls, 2, desktop = modes)
        assertEquals(modes, reopened.tabDesktopModes(3))
        assertTrue(reopened.tabPreviewIds(3).isEmpty())
        java.io.File(folder.root, "selected-tab.txt").writeText("2\ndesktop 10x")
        assertTrue(reopened.tabDesktopModes(3).isEmpty())
        assertEquals(BrowserPage.PRIVACY, settingsIndex(true, true).matching("desktop site").single().page)
        assertEquals("Allow desktop mode", settingsIndex(true, true).matching("hold reload").single().name)
    }

    @Test fun oneHundredAddressesKeepTheirOrderSelectionAndPreviewIds() {
        val urls = List(101) { "https://example.org/read/$it" }
        val ids = List(101) { UUID.randomUUID().toString() }
        val store = Store(folder.root)
        store.saveTabs(urls, 99, ids)
        val reopened = Store(folder.root)
        assertEquals(urls.take(100), reopened.tabs())
        assertEquals(99, reopened.selectedTab())
        assertEquals(ids.take(100), reopened.tabPreviewIds(100))
        store.saveTabs(urls, 100, ids)
        assertEquals(-1, reopened.selectedTab())
    }

    @Test fun onlyTheTwelveMostRecentlyUsedPagesStayLoaded() {
        val loaded = LoadedTabs<Int>()
        for (i in 1..100) {
            loaded.touch(i)
            val removed = loaded.toUnload(LoadedTabs.LIMIT, { it == i }, { false })
            assertEquals(if (i <= 12) emptyList() else listOf(i - 12), removed)
            removed.forEach(loaded::remove)
        }
        loaded.touch(89)
        loaded.remove(99)
        loaded.touch(101)
        assertEquals(emptyList<Int>(), loaded.toUnload(12, { false }, { false }))
        assertEquals((90..97).toList(), loaded.toUnload(4, { false }, { false }))
    }

    @Test fun currentPageAndPlayersSurvivePressureAndFormsArePreferred() {
        val loaded = LoadedTabs<String>()
        listOf("video", "audio", "form", "article", "current").forEach(loaded::touch)
        val keep = setOf("video", "audio", "current")
        assertEquals(listOf("article"), loaded.toUnload(4, keep::contains) { it == "form" })
        assertEquals(listOf("article", "form"), loaded.toUnload(LoadedTabs.LOW_MEMORY, keep::contains) { it == "form" })
        assertEquals(listOf("article", "form"), loaded.toUnload(1, keep::contains) { it == "form" })
    }
}
