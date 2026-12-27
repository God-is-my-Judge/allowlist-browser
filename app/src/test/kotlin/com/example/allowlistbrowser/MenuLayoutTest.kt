package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test

class MenuLayoutTest {
    @Test fun customRowsStayBalancedAfterPinningTools() {
        assertEquals(4, MenuLayout.split(6))
        assertEquals(4, MenuLayout.split(7))
        assertEquals(listOf(3, 2, 2), MenuLayout.rowSizes(7, 3))
        for (count in 1..MenuTool.entries.size + 1) for (columns in 1..4) {
            val rows = MenuLayout.rowSizes(count, columns)
            assertEquals(count, rows.sum())
            assertTrue(rows.all { it in 1..columns })
            assertTrue(rows.max() - rows.min() <= 1)
        }
    }

    @Test fun defaultsKeepTheOriginalCoreAndLeaveGroupsOutUntilChosen() {
        val layout = MenuLayout.read(null)
        assertEquals(listOf("Reader", "Share", "Print", "Blocked", "History", "Downloads"),
            layout.icons(MenuPlace.MAIN).map { it.label })
        assertTrue(MenuTool.rows.all { layout.place(it) == MenuPlace.MAIN })
        assertEquals(listOf(MenuTool.GROUPS), layout.icons(MenuPlace.OFF))
        assertFalse(MenuTool.entries.any { it.label == "Settings" || it.label == "Edit menu" })
        assertTrue(layout.icons(MenuPlace.MORE).containsAll(listOf(MenuTool.TRANSLATE, MenuTool.SAVE, MenuTool.SHRED,
            MenuTool.SHORTCUT)))
    }

    @Test fun allChoicesSurviveRestartWithoutChangingOrderOrDuplicatingIcons() {
        var layout = MenuLayout.default.move(MenuTool.TRANSLATE, 1)
        for (place in MenuPlace.entries) {
            for (tool in MenuTool.entries) {
                layout = layout.withPlace(tool, place)
                assertEquals(place, layout.place(tool))
                assertEquals(layout, MenuLayout.read(layout.encode()))
                assertEquals(MenuTool.TRANSLATE, layout.order[1])
            }
            assertEquals(layout.order, layout.icons(place))
            for (other in MenuPlace.entries - place) assertTrue(layout.icons(other).isEmpty())
        }
    }

    @Test fun movingToolsDoesNotDiscardHiddenPositionsOrAllowMovingFixedRows() {
        val layout = MenuLayout.default.move(MenuTool.GROUPS, 0)
        assertEquals(layout, layout.move(MenuTool.BOOKMARKS, 0))
        assertEquals(layout, layout.move(MenuTool.SHARE, -1))
        assertEquals(layout, layout.move(MenuTool.SHARE, layout.order.size))
        val restored = MenuLayout.read(layout.encode()).withPlace(MenuTool.GROUPS, MenuPlace.MORE)
        assertEquals(MenuTool.GROUPS, restored.icons(MenuPlace.MORE).first())
        assertEquals(layout.icons(MenuPlace.MAIN), restored.icons(MenuPlace.MAIN))
    }

    @Test fun previousCheckboxChoicesKeepTheirOrderAndBadEntriesCannotHideSettings() {
        assertEquals(MenuPlace.OFF, MenuLayout.read("+HISTORY -GROUPS -SAVE").place(MenuTool.GROUPS))
        val optIn = MenuLayout.default.withPlace(MenuTool.GROUPS, MenuPlace.MORE)
        assertEquals(MenuPlace.MORE, MenuLayout.read(optIn.encode()).place(MenuTool.GROUPS))
        val restored = MenuLayout.read("+SAVE -SAVE -SHARE +GROUPS -SETTINGS !EDIT +OLD ?READER")
        assertEquals(MenuTool.icons.size, restored.order.distinct().size)
        assertEquals(MenuTool.SAVE, restored.order.first())
        assertEquals(MenuPlace.MORE, restored.place(MenuTool.SHARE))
        assertEquals(MenuPlace.MAIN, restored.place(MenuTool.GROUPS))
        assertEquals(MenuPlace.MAIN, restored.place(MenuTool.SAVE))
        assertEquals(MenuPlace.MAIN, restored.place(MenuTool.READER))
        assertEquals(MenuPlace.MAIN, restored.place(MenuTool.FIND))
        assertEquals(MenuLayout.default, MenuLayout.read("bad !SETTINGS -EDIT"))
    }

    @Test fun primaryViewportRemainsFixedAndBothSectionsFitOnShortScreens() {
        for (height in -1..900) {
            val space = MenuSpace(349, 220, height, 76)
            assertTrue(space.mainHeight + space.moreHeight <= height.coerceAtLeast(0))
            assertTrue(space.mainHeight in 0..349)
            assertTrue(space.moreHeight in 0..220)
            if (height >= 228) assertTrue(space.moreHeight >= 76)
            if (height >= 425) assertEquals(349, space.mainHeight)
            if (height >= 569) assertEquals(220, space.moreHeight)
        }
        val noMore = MenuSpace(380, 0, 340, 76)
        assertEquals(340, noMore.mainHeight)
        assertEquals(0, noMore.moreHeight)
    }

    @Test fun shredScopeMatchesLabelsAndStaysWithinASharedHost() {
        val site = ShredSite.forUrl("https://shop.example.co.uk/cart")!!
        assertEquals("example.co.uk", site.host)
        assertTrue(site.contains("https://example.co.uk/"))
        assertTrue(site.contains("https://account.example.co.uk/home"))
        assertFalse(site.contains("https://notexample.co.uk/"))
        assertFalse(site.contains("https://example.co.uk.fake.org/"))
        val tenant = ShredSite.forUrl("https://one.github.io/")!!
        assertFalse(tenant.contains("https://two.github.io/"))
        assertFalse(tenant.subdomains)
        assertNull(ShredSite.forUrl("javascript:alert(1)"))
    }
}
