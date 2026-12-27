package com.example.allowlistbrowser

import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TabGroupsTest {
    @get:Rule val folder = TemporaryFolder()
    private val groups = TabGroups<Int>()
    private val tabs = mutableListOf(1, 2, 3, 4, 5)

    @Test fun oneLiveTabCanBeInTwoFiltersWithoutDuplicatingIt() {
        val a = groups.add("Study", 0, 1)
        val b = groups.add("Reading", 1, 1)
        a.members.addAll(listOf(5, 3))
        b.members.add(2)
        assertEquals(listOf(0, 1), groups.forTab(1).map { it.color })
        groups.choose(a)
        assertEquals(listOf(1, 3, 5), groups.visible(tabs))
        groups.choose(b)
        assertEquals(listOf(1, 2), groups.visible(tabs))
        groups.delete(b)
        assertNull(groups.active)
        assertSame(tabs, groups.visible(tabs))
        assertEquals(listOf(a), groups.forTab(1))
        groups.remove(1)
        assertTrue(groups.forTab(1).isEmpty())
    }

    @Test fun filteredReorderLeavesHiddenTabsAloneInBothToolbarOrders() {
        val a = groups.add("A", 0, 1)
        a.members.addAll(listOf(3, 5))
        groups.choose(a)
        groups.move(tabs, 5, 1)
        assertEquals(listOf(5, 2, 1, 4, 3), tabs)
        assertEquals(listOf(3, 1, 5), groups.visible(tabs).inTabListOrder(false))
        groups.move(tabs, 5, 2)
        assertEquals(listOf(5, 1, 3), groups.visible(tabs).inTabListOrder(true))
    }

    @Test fun filteredRestoreKeepsDuplicateAddressesIndependentAlongWithPicturesAndDesktopChoices() {
        val a = groups.add("Morning reading", 1, 1)
        val b = groups.add("Evening", 3, 2)
        a.members.addAll(listOf(2, 3))
        b.members.add(4)
        groups.choose(b)
        groups.add("Unsaved", 1, 5)
        val saved = listOf(1, 2, 3, 4)
        val ids = saved.map { UUID.randomUUID().toString() }
        val modes = listOf(true, false, false, true)
        val store = Store(folder.root)
        store.saveTabs(saved.map { "https://example.org" }, 3, ids, modes, groups.snapshot(saved))
        val reopened = Store(folder.root)
        assertEquals(3, reopened.selectedTab())
        assertEquals(ids, reopened.tabPreviewIds(4))
        assertEquals(modes, reopened.tabDesktopModes(4))
        assertFalse(reopened.tabGroups().any { it.contains("Unsaved") })
        val restored = TabGroups<Int>()
        restored.restore(reopened.tabGroups(), listOf(10, 20, null, 40))
        assertEquals(listOf("Morning reading", "Evening"), restored.forTab(20).map { it.name })
        assertEquals(listOf(20, 40), restored.visible(listOf(10, 20, 40)))
        assertEquals(listOf(3), restored.forTab(40).map { it.color })
        assertEquals(listOf(1), restored.forTab(10).map { it.color })
    }

    @Test fun invalidOrInconsistentRecordsAreIgnored() {
        groups.restore(listOf("group 2 1 11 Wrong count", "group 6 0 101 Color", "group 1 1 10x Invalid",
            "group 1 1 010 Hidden", "group 1 1 100 My tabs", "group 2 0 101 My TABS"), listOf(1, null, 3))
        assertEquals("My tabs", groups.groups.single().name)
        assertFalse(groups.validName(" my Tabs "))
        assertFalse(groups.validName("All"))
        assertFalse(groups.validName("a\ndesktop 101"))
        assertTrue(groups.validName("My tabs", groups.active))
    }
}
