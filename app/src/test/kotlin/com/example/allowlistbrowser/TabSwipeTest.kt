package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSwipeTest {
    private val swipe = TabSwipe(slop = 8, minDistance = 36)

    private fun start(y: Float = 12f, enabled: Boolean = true) = swipe.start(100f, y, enabled)

    @Test fun reversingChangesThePreviewAndTargetButNeverEnablesDisabledSwipes() {
        swipe.start(100f, 12f, enabled = true, reversed = true)
        assertTrue(swipe.claim(118f, 12f, false))
        assertEquals(.5f, swipe.progress(118f, 12f))
        assertEquals(1, swipe.finish(136f, 12f))
        swipe.start(100f, 12f, enabled = true, reversed = true)
        assertTrue(swipe.claim(82f, 12f, false))
        assertEquals(-1, swipe.finish(64f, 12f))
        swipe.start(100f, 12f, enabled = false, reversed = true)
        assertFalse(swipe.claim(136f, 12f, false))
        assertEquals(0, swipe.finish(136f, 12f))
    }

    @Test fun useTheFullTopBarAndClearTheHomeAndBackGestures() {
        fun safe(x: Float, y: Float, gap: Int = 6) =
            insideSwipeArea(x, y, 400, 800, left = 24, right = 24, bottom = 24, bottomGap = gap)
        assertTrue(safe(100f, 24f, 0))
        assertTrue(safe(100f, 99f, 0))
        assertTrue(safe(100f, 769f))
        assertFalse(safe(100f, 770f))
        assertFalse(safe(100f, 777f))
        assertFalse(safe(23f, 72f))
        assertFalse(safe(376f, 750f))
        assertTrue(safe(100f, 430f)) // bottom bar above the keyboard
    }

    @Test fun emptyFocusedNewTabCanSwipeWithoutRiskingTypedOrSelectedText() {
        assertTrue(canSwipeAddress(focused = true, startPage = true, empty = true))
        assertTrue(canSwipeAddress(focused = false, startPage = false, empty = false))
        assertFalse(canSwipeAddress(focused = true, startPage = true, empty = false))
        assertFalse(canSwipeAddress(focused = true, startPage = false, empty = false))
        assertFalse(canSwipeAddress(focused = true, startPage = false, empty = true))
    }

    @Test fun previewAndReleaseAgreeOnTheThresholdAndOnReversing() {
        start()
        assertTrue(swipe.claim(120f, 24f, held = false))
        assertEquals(-.5f, swipe.progress(118f, 12f))
        assertEquals(-1f, swipe.progress(136f, 12f))
        assertEquals(0f, swipe.progress(105f, 12f))
        assertEquals(1f, swipe.progress(46f, 12f))
        assertEquals(1, swipe.finish(46f, 12f))
        assertEquals(0f, swipe.progress(46f, 12f))
    }

    @Test fun pullsUseStoredOrderAfterReorderingAndAtEitherEndOfTheScreen() {
        val tabs = mutableListOf("first", "second", "third")
        fun checkOrder(previous: String, current: String, next: String) {
            for (bottom in listOf(true, false)) {
                val y = if (bottom) 12f else 36f
                fun release(x: Float): Int {
                    start(y)
                    swipe.claim(x, y, held = false)
                    return swipe.finish(x, y)
                }
                val left = release(0f)
                val right = release(200f)
                val index = tabs.indexOf(current)
                assertEquals(previous, tabs[index + right])
                assertEquals(next, tabs[index + left])
                val rows = tabs.inTabListOrder(bottom)
                val away = if (bottom) -1 else 1
                assertEquals(previous, rows[rows.indexOf(current) + away])
                assertEquals(next, rows[rows.indexOf(current) - away])
                assertNull(tabs.getOrNull(right))
                assertNull(tabs.getOrNull(tabs.lastIndex + left))
            }
        }
        checkOrder("first", "second", "third")
        tabs.add(0, tabs.removeAt(2))
        checkOrder("third", "first", "second")
    }

    @Test fun tapsHoldsAndEditingStayWithTheAddressField() {
        start()
        assertFalse(swipe.claim(105f, 9f, held = false))
        assertEquals(0, swipe.finish(105f, 9f))
        start()
        assertFalse(swipe.claim(170f, 12f, held = true))
        assertEquals(0, swipe.finish(170f, 12f))
        start(enabled = false)
        assertFalse(swipe.claim(170f, 12f, held = false))
        assertEquals(0, swipe.finish(170f, 12f))
    }

    @Test fun verticalMovementAndDiagonalReleasesDoNotSwitchTabs() {
        start()
        assertFalse(swipe.claim(103f, 28f, held = false))
        assertFalse(swipe.claim(180f, 31f, held = false))
        assertEquals(0, swipe.finish(180f, 31f))
        start()
        assertTrue(swipe.claim(117f, 13f, held = false))
        assertEquals(0, swipe.finish(150f, 48f))
    }

    @Test fun shortDragsAndPullingBackToCancelDoNotChangeTabs() {
        start()
        assertTrue(swipe.claim(115f, 12f, held = false))
        assertEquals(0, swipe.finish(135f, 12f))
        start()
        assertTrue(swipe.claim(40f, 12f, held = false))
        assertEquals(0, swipe.finish(95f, 12f))
    }

    @Test fun cancelOrAnotherFingerAbortsTheDragUntilTheNextTouch() {
        start()
        assertTrue(swipe.claim(120f, 12f, held = false))
        swipe.cancel()
        assertTrue(swipe.claimed)
        assertEquals(0, swipe.finish(180f, 12f))
        start()
        assertFalse(swipe.claimed)
        assertTrue(swipe.claim(82f, 12f, held = false))
        assertFalse(swipe.claim(60f, 12f, held = true))
        assertEquals(1, swipe.finish(60f, 12f))
        assertEquals(0, swipe.finish(60f, 12f))
    }
}
