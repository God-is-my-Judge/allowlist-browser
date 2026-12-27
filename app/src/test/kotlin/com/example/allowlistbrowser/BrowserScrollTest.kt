package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserScrollTest {
    @Test fun topBarMovesWithThePageAndKeepsTheBottomCoveredInBothDirections() {
        val height = 177
        val screen = 2268
        for (hidden in (0..height) + (height downTo 0)) {
            val frame = ToolbarPosition(height, hidden, bottom = false)
            assertEquals(-hidden, frame.clipping)
            assertEquals(height + frame.barY, frame.pageY)
            val visiblePage = screen - height - frame.clipping
            assertEquals(screen, frame.pageY + visiblePage)
        }
    }

    @Test fun bottomBarKeepsThePageAtTheTopAndSlidesOutWithTheGestureInset() {
        val height = 177 + 64
        val screen = 2268
        for (hidden in 0..height) {
            val frame = ToolbarPosition(height, hidden, bottom = true)
            assertEquals(0, frame.pageY)
            assertEquals(hidden, frame.barY)
            assertEquals(screen - height + frame.barY, screen - height - frame.clipping)
        }
    }

    @Test fun changingHeightOrEnteringFullScreenCannotLeaveAnOffset() {
        val shorter = ToolbarPosition(112, 170, bottom = true)
        assertEquals(-112, shorter.clipping)
        assertEquals(112, shorter.barY)
        for (bottom in listOf(true, false)) {
            val fullScreen = ToolbarPosition(0, 170, bottom)
            assertEquals(0, fullScreen.barY)
            assertEquals(0, fullScreen.pageY)
            assertEquals(0, fullScreen.clipping)
        }
    }

    @Test fun pageCanExtendUnderGesturesButNotButtonsKeyboardOrCutouts() {
        assertEquals(64, gestureOverlap(navigation = 64, tappable = 0, safeBottom = 0))
        assertEquals(0, gestureOverlap(navigation = 126, tappable = 126, safeBottom = 0))
        assertEquals(0, gestureOverlap(navigation = 64, tappable = 0, safeBottom = 770))
        assertEquals(40, gestureOverlap(navigation = 64, tappable = 0, safeBottom = 24))
        assertEquals(0, gestureOverlap(navigation = 0, tappable = 0, safeBottom = 0))
    }
}
