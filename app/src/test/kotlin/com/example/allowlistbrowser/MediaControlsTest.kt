package com.example.allowlistbrowser

import com.example.allowlistbrowser.MediaButton.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mozilla.geckoview.MediaSession.Feature

class MediaControlsTest {
    private val player = MediaControls().apply { position(60.0, 180.0, 1.0, 0L) }

    @Test fun defaultReplaysAndTakesNextOnlyWhenOffered() {
        assertEquals(MediaControls.Buttons(BACK, FORWARD), player.buttons())
        player.features = Feature.NEXT_TRACK or Feature.PREVIOUS_TRACK
        assertEquals(MediaControls.Buttons(BACK, NEXT), player.buttons())
        player.features = Feature.PREVIOUS_TRACK
        assertEquals(MediaControls.Buttons(BACK, FORWARD), player.buttons())
    }

    @Test fun eachButtonCanPreferTracksOrTimeIndependently() {
        player.features = Feature.NEXT_TRACK or Feature.PREVIOUS_TRACK
        assertEquals(MediaControls.Buttons(PREVIOUS, NEXT), player.buttons(back = PREVIOUS))
        assertEquals(MediaControls.Buttons(BACK, FORWARD), player.buttons(forward = FORWARD))
        assertEquals(MediaControls.Buttons(PREVIOUS, FORWARD), player.buttons(PREVIOUS, FORWARD))
        player.features = Feature.SEEK_TO
        assertEquals(MediaControls.Buttons(BACK, FORWARD), player.buttons(PREVIOUS, NEXT))
    }

    @Test fun bothIntervalsWorkInBothDirectionsEvenWithTracksAvailable() {
        player.features = Feature.NEXT_TRACK or Feature.PREVIOUS_TRACK
        assertEquals(listOf(BACK, BACK_30, PREVIOUS), PlaybackSide.BACK.choices)
        assertEquals(listOf(FORWARD_15, FORWARD, NEXT), PlaybackSide.FORWARD.choices)
        assertEquals(MediaControls.Buttons(BACK_30, FORWARD_15), player.buttons(BACK_30, FORWARD_15))
        assertEquals(MediaControls.Buttons(PREVIOUS, FORWARD_15), player.buttons(PREVIOUS, FORWARD_15))
        assertEquals(30.0, player.jump(BACK_30.seconds, 0)!!, 0.001)
        assertEquals(45.0, player.jump(FORWARD_15.seconds, 0)!!, 0.001)
        assertEquals(MediaControls.Buttons(null, null), MediaControls().buttons(BACK_30, FORWARD_15))
    }

    @Test fun missingAndLiveTimelinesOfferOnlyAvailableTrackActions() {
        val live = MediaControls()
        assertEquals(MediaControls.Buttons(null, null), live.buttons())
        live.features = Feature.NEXT_TRACK or Feature.SEEK_TO
        live.position(60.0, Double.POSITIVE_INFINITY, 1.0, 200L)
        assertEquals(MediaControls.Buttons(null, NEXT), live.buttons())
        assertNull(live.jump(BACK.seconds, 300L))
        player.position(Double.NaN, 90.0, 1.0, 100L)
        assertNull(player.jump(FORWARD.seconds, 500L))
    }

    @Test fun jumpsCountFromPlaybackAtTheCurrentSpeedAndStopCountingWhilePaused() {
        player.position(60.0, 180.0, 1.5, 0L)
        player.playback(true, 1_000L)
        assertEquals(48.0, player.jump(BACK.seconds, 3_000L)!!, 0.001)
        player.playback(false, 5_000L)
        assertEquals(81.0, player.jump(FORWARD.seconds, 90_000L)!!, 0.001)
        player.playback(true, 110_000L)
        assertEquals(69.0, player.jump(BACK.seconds, 112_000L)!!, 0.001)
    }

    @Test fun aPausedJumpCanSuppressOneImmediateRestartButNeverAnExplicitPlay() {
        player.jump(BACK.seconds, 100L)
        assertEquals(true, player.shouldStayPaused(160L))
        assertEquals(false, player.shouldStayPaused(170L))
        player.jump(FORWARD.seconds, 200L)
        player.allowPlay()
        assertEquals(false, player.shouldStayPaused(210L))
        player.jump(BACK.seconds, 500L)
        assertEquals(false, player.shouldStayPaused(1_500L))
        player.playback(true, 1_600L)
        player.jump(BACK.seconds, 1_700L)
        assertEquals(false, player.shouldStayPaused(1_750L))
    }

    @Test fun repeatedTapsAddUpWithinTheTrackAndNewReportsTakePrecedence() {
        assertEquals(45.0, player.jump(BACK.seconds, 0L)!!, 0.001)
        assertEquals(30.0, player.jump(BACK.seconds, 0L)!!, 0.001)
        assertEquals(60.0, player.jump(FORWARD.seconds, 0L)!!, 0.001)
        player.position(5.5, 25.0, 1.0, 1_000L)
        assertEquals(0.0, player.jump(BACK.seconds, 1_000L)!!, 0.001)
        assertEquals(25.0, player.jump(FORWARD.seconds, 1_000L)!!, 0.001)
    }
}
