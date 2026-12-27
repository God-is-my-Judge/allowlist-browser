package com.example.allowlistbrowser

import com.example.allowlistbrowser.SettingsActivity.Screen.*
import org.junit.Assert.*
import org.junit.Test

class SettingsSearchTest {
    private val catalog = settingsIndex(safeBrowsing = true, previews = true)

    @Test fun everyBrowserResultRoutesDirectlyToItsDetailPage() {
        for (links in listOf(catalog, settingsIndex(false, false))) {
            assertTrue(links.all { (it.screen == BROWSER) == (it.page != null) })
            assertEquals(BrowserPage.entries.toSet(), links.mapNotNull { it.page }.toSet())
            for ((name, page) in mapOf(
                "Web text size" to BrowserPage.APPEARANCE, "Pull down to reload" to BrowserPage.ADDRESS_BAR,
                "Clear cookies and site data now" to BrowserPage.TABS, "New tab page" to BrowserPage.NEW_TAB,
                "Secure DNS" to BrowserPage.PRIVACY, "YouTube caption size" to BrowserPage.MEDIA,
                "Keep the same passage all day" to BrowserPage.VERSES,
            )) {
                val result = links.single { it.name == name }
                assertEquals(page, result.page)
                assertTrue(SettingsSearch(name, result = result).returnsFrom(BROWSER, HOME, false))
            }
        }
    }

    @Test fun revisitingAResultPreservesTheQueryAndPositionWithoutUsingPrivateData() {
        val query = "  bRoWser  "
        val results = catalog.matching(query)
        val position = SettingsSearch(query, 3, 5, 6, -12, results[8])
        val again = settingsIndex(true, true).matching(position.query)
        assertEquals(catalog.matching("browser"), again)
        assertEquals(results, again)
        assertEquals(query, position.query)
        assertEquals(3 to 5, position.start to position.end)
        assertEquals(6 to -12, position.first to position.offset)
        assertTrue(position.returnsFrom(BROWSER, HOME, false))
        assertFalse(position.returnsFrom(HOME, HOME, false))
        assertEquals(catalog, catalog.matching("  "))
        assertTrue(catalog.matching("no result like this").isEmpty())
    }

    @Test fun bothThePinPromptAndTheUnlockedDestinationReturnToTheSameSearch() {
        val result = catalog.matching("admin   shorts").single()
        val visit = SettingsSearch("admin shorts", result = result)
        assertTrue(visit.returnsFrom(ADMIN, RULES, false))
        assertTrue(visit.returnsFrom(RULES, HOME, true))
        assertFalse(visit.returnsFrom(ADMIN, MODE, false))
        assertFalse(visit.returnsFrom(ADMIN, HOME, true))
        assertFalse(SettingsSearch().returnsFrom(ADMIN, RULES, false))
    }

    @Test fun deeperPagesKeepTheirNormalParentUntilBackReachesTheChosenResult() {
        val visit = SettingsSearch("allowlist", result = catalog.single { it.screen == ALLOWLIST })
        assertTrue(visit.returnsFrom(ALLOWLIST, HOME, false))
        assertFalse(visit.returnsFrom(ASK, HOME, false))
        assertFalse(visit.returnsFrom(COPIES, HOME, true))
        assertFalse(visit.returnsFrom(ADMIN, ALLOWLIST, false))
        val shortcut = SettingsSearch("pause", result = catalog.single { it.name == "Pause general access" })
        assertTrue(shortcut.returnsFrom(HOME, HOME, false))
        assertFalse(shortcut.returnsFrom(HISTORY, HOME, false))
    }

    @Test fun pageCommandsMoveToTheMenuWhilePreferencesRemainSearchable() {
        assertEquals(BROWSER, catalog.matching("reader").single().screen)
        assertTrue(catalog.matching("print").any { it.screen == DOWNLOADS })
        assertFalse(catalog.any { it.screen == HOME && it.name in setOf("Reader", "Print", "Share", "Find tabs", "Blocked on this page") })
    }
}
