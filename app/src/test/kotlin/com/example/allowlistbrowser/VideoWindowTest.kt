package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWindowTest {
    @Test fun theWindowTakesTheVideosShapeWithinWhatAndroidAccepts() {
        assertEquals(1920 to 1080, VideoWindow.ratio(VideoWindow.size(1920, 1080)))
        assertEquals("a Short, upright", 1080 to 1920, VideoWindow.ratio(VideoWindow.size(1080, 1920)))
        assertEquals("unknown size", 16 to 9, VideoWindow.ratio(null))
        assertEquals("wider than Android allows", 238 to 100, VideoWindow.ratio(3000 to 1000))
        assertEquals("taller than Android allows", 100 to 238, VideoWindow.ratio(1000 to 3000))
        for ((w, h) in listOf(VideoWindow.ratio(3000 to 1000), VideoWindow.ratio(1000 to 3000))) {
            val r = w.toFloat() / h
            assertTrue("$w:$h", r < 2.39f && r > 1 / 2.39f)
        }
    }

    @Test fun onlyARealSizeCounts() {
        assertNull(VideoWindow.size(0, 1080))
        assertNull(VideoWindow.size(1920, -1))
        assertNull(VideoWindow.size(Long.MAX_VALUE, 1080))
        assertTrue(VideoWindow.landscape(1920 to 1080))
        assertFalse(VideoWindow.landscape(1080 to 1920))
        assertFalse(VideoWindow.landscape(null))
    }

    @Test fun appSwitchCanReportPipWhileTheWindowStillFillsTheScreen() {
        // The first layout after entering PiP can still be the size of the outgoing player.
        assertTrue(VideoWindow.isFullSize(864, 1728, 864, 1728))
        assertTrue("system bars visible", VideoWindow.isFullSize(864, 1560, 864, 1728))
        assertTrue("rotated", VideoWindow.isFullSize(1728, 864, 864, 1728))
        assertFalse("first small layout", VideoWindow.isFullSize(505, 284, 864, 1728))
        assertFalse("upright video", VideoWindow.isFullSize(284, 505, 864, 1728))
    }

    @Test fun aVideoShownWholeSitsCentredInThePage() {
        assertEquals("a 16:9 video in a wide phone screen: bars at the sides",
            VideoWindow.Box(240, 0, 2160, 1080), VideoWindow.videoInPage(2400 to 1080, 1920 to 1080))
        assertEquals("the same video on an upright screen: bars above and below",
            VideoWindow.Box(0, 896, 1080, 1504), VideoWindow.videoInPage(1080 to 2400, 1920 to 1080))
        assertEquals("unknown: the whole page", VideoWindow.Box(0, 0, 2400, 1080), VideoWindow.videoInPage(2400 to 1080, null))
    }

    @Test fun aPicturesOwnBlackBarsAreLeftOutOfTheSmallWindow() {
        // A film letterboxed inside a 16:9 frame: 12.5% black at the top and at the bottom.
        assertEquals(1920 to 810, VideoWindow.ratio(1920 to 1080, 0.125))
        assertEquals("the picture between the bars", VideoWindow.Box(0, 972, 1080, 1428),
            VideoWindow.videoInPage(1080 to 2400, 1920 to 1080, 0.125))
        // The film, 640 by 270, covers the window: the page is laid out larger, its bars outside the window.
        assertEquals(800 to 360, VideoWindow.pageInWindow(2400 to 1080, 1920 to 1080, 640 to 360))
        assertEquals(800 to 360, VideoWindow.pageInWindow(2400 to 1080, 1920 to 1080, 640 to 270, 0.125))
        // A share too large to be bars, or no number at all, is no bars.
        assertEquals(1920 to 1080, VideoWindow.ratio(1920 to 1080, 0.45))
        assertEquals(1920 to 1080, VideoWindow.ratio(1920 to 1080, Double.NaN))
        assertEquals("very wide once trimmed: Android's widest", 238 to 100, VideoWindow.ratio(1920 to 1080, 0.2))
    }

    @Test fun inTheSmallWindowThePageIsScaledEvenlySoItsVideoCoversTheWindow() {
        // A 16:9 window, 640 by 360: the page's 1920-wide video becomes 640 wide.
        assertEquals(800 to 360, VideoWindow.pageInWindow(2400 to 1080, 1920 to 1080, 640 to 360))
        // Upright screen, wide video: the 1080-wide video becomes 640 wide, the page far taller than the window.
        assertEquals(640 to 1422, VideoWindow.pageInWindow(1080 to 2400, 1920 to 1080, 640 to 360))
        // A window Android made a little narrower than the video: covered, never barred.
        val (w, h) = VideoWindow.pageInWindow(2400 to 1080, 1920 to 1080, 600 to 360)
        assertTrue(w * 1920 / 2400 >= 600 && h >= 360)
        assertEquals("same shape both ways", 2400.0 / 1080, w.toDouble() / h, 0.01)
    }
}
