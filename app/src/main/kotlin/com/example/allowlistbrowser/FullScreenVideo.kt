package com.example.allowlistbrowser

import org.mozilla.geckoview.GeckoSession
import java.lang.ref.WeakReference

/**
 * A page's full-screen video, lent by the browser ([MainActivity]) to a window of its own
 * ([VideoActivity]) for as long as it's full screen. Only that window becomes the
 * picture-in-picture window: Android gives it a task of its own then, so the browser stays in
 * recent apps and its other tabs can be used while the video plays. One page at a time. The page
 * goes back to the browser when it leaves full screen, when the small window is closed, or when
 * its tab is chosen in the browser.
 */
internal object FullScreenVideo {
    /**
     * Keeps [session]'s page running as though on screen even when its view goes, or stops that.
     * GeckoView marks it experimental (its picture-in-picture API), so every use goes through here.
     */
    @androidx.annotation.OptIn(markerClass = [org.mozilla.geckoview.ExperimentalGeckoViewApi::class])
    fun keepActive(session: GeckoSession, keep: Boolean) = session.sessionPictureInPicture.setKeepActive(keep)

    class Lent(
        val session: GeckoSession,
        /** A temporary tab's page: kept out of the recent-apps screen, as the browser keeps the tab. */
        val temporary: Boolean,
        /** Zoom to fill, and the page's video-only view for the small window. */
        val fill: VideoFill,
        /** Its video's picture size, once the page has said. */
        var size: Pair<Int, Int>?,
        /** Its player is playing. */
        var playing: Boolean,
        val fitted: Boolean,
        val rotation: DesktopRotation,
        /** The small window's playback buttons and its close button follow this player. */
        val media: () -> org.mozilla.geckoview.MediaSession?,
        val visibilityChanged: () -> Unit,
        /** The window is laid out: the browser lets go of the page, for the window to show it. */
        val handOver: () -> Unit,
        /**
         * The window let go of the page by itself: the small window was closed, Android closed the
         * window, or the page didn't leave full screen when asked. [shown]: it was in front, full screen.
         */
        val returned: (shown: Boolean) -> Unit,
    ) {
        /** The window turned the screen sideways for the video: the browser turns back as it closes. */
        /** The black bars its picture carries, as a share of its height ([VideoWindow]); 0 until the page says. */
        var bars = 0.0
        var visible = false
            set(value) {
                field = value
                visibilityChanged()
            }
        var turned = false
        var window: WeakReference<VideoActivity>? = null
        fun window(): VideoActivity? = window?.get()
    }

    /** The page now in the video window, or on its way there. */
    var lent: Lent? = null
}
