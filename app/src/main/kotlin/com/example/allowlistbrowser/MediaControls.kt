package com.example.allowlistbrowser

import android.content.SharedPreferences
import android.media.session.PlaybackState
import org.mozilla.geckoview.MediaSession.Feature

internal enum class MediaButton(private val originalLabel: String, val icon: Int, val transport: Long, val seconds: Int = 0) {
    BACK("Back 15 seconds", R.drawable.ic_back_15, PlaybackState.ACTION_REWIND, -15),
    BACK_30("Back 30 seconds", R.drawable.ic_back_30, PlaybackState.ACTION_REWIND, -30),
    FORWARD_15("Forward 15 seconds", R.drawable.ic_forward_15, PlaybackState.ACTION_FAST_FORWARD, 15),
    FORWARD("Forward 30 seconds", R.drawable.ic_forward_30, PlaybackState.ACTION_FAST_FORWARD, 30),
    PREVIOUS("Previous", android.R.drawable.ic_media_previous, PlaybackState.ACTION_SKIP_TO_PREVIOUS),
    NEXT("Next", android.R.drawable.ic_media_next, PlaybackState.ACTION_SKIP_TO_NEXT);

    val label get() = tr(originalLabel)

    val action = "com.example.allowlistbrowser.$name"
}

/** Keep the original track preference. A time jump can now select either interval. */
internal enum class PlaybackSide(
    private val originalTitle: String, private val key: String, val track: MediaButton, val fallback: MediaButton,
    val alternate: MediaButton, private val preferTrack: Boolean,
) {
    BACK("Back button", "media-prefer-previous", MediaButton.PREVIOUS, MediaButton.BACK, MediaButton.BACK_30, false),
    FORWARD("Forward button", "media-prefer-next", MediaButton.NEXT, MediaButton.FORWARD, MediaButton.FORWARD_15, true);

    val title get() = tr(originalTitle)

    val choices = listOf(fallback, alternate).sortedBy { kotlin.math.abs(it.seconds) } + track

    fun read(prefs: SharedPreferences): MediaButton = when {
        prefs.getBoolean(key, preferTrack) -> track
        prefs.getBoolean("$key-alternate", false) -> alternate
        else -> fallback
    }

    fun save(prefs: SharedPreferences, button: MediaButton) {
        prefs.edit().putBoolean(key, button == track).putBoolean("$key-alternate", button == alternate).apply()
    }

    fun jump(choice: MediaButton) = if (choice == alternate) alternate else fallback
}

/** One per page's media delegate. Its position and track actions can arrive before it starts playing. */
internal class MediaControls {
    data class Buttons(val back: MediaButton?, val forward: MediaButton?)

    var features = 0L
    private var position = 0.0
    private var duration = 0.0
    private var rate = 1.0
    private var playing = false
    private var measuredAt = 0L
    private var pausedJumpUntil = 0L

    // Gecko includes seekTo among its default keys. A plain HTML player may never send a
    // supported-keys change, so use its finite timeline to distinguish it from a live stream.
    val canSeek get() = duration > 0.0

    fun buttons(back: MediaButton = MediaButton.BACK, forward: MediaButton = MediaButton.NEXT) = Buttons(
        when {
            back == MediaButton.PREVIOUS && features and Feature.PREVIOUS_TRACK != 0L -> back
            canSeek -> PlaybackSide.BACK.jump(back)
            else -> null
        },
        when {
            forward == MediaButton.NEXT && features and Feature.NEXT_TRACK != 0L -> forward
            canSeek -> PlaybackSide.FORWARD.jump(forward)
            else -> null
        },
    )

    fun position(seconds: Double, length: Double, speed: Double, now: Long) {
        if (!seconds.isFinite() || seconds < 0 || !length.isFinite() || length <= 0) {
            duration = 0.0
            return
        }
        position = seconds.coerceAtMost(length)
        duration = length
        rate = speed.takeIf { it.isFinite() && it != 0.0 } ?: 1.0
        measuredAt = now
    }

    // Gecko reports changes, not every tick. Only count elapsed time while playing.
    private fun current(now: Long): Double {
        val elapsed = if (playing) (now - measuredAt).coerceAtLeast(0L) / 1000.0 else 0.0
        return (position + elapsed * rate).coerceIn(0.0, duration)
    }

    fun playback(started: Boolean, now: Long) {
        position = current(now)
        measuredAt = now
        playing = started
    }

    // Some players (including Bandcamp) call play() as a seek finishes. Ignore only that
    // immediate restart after jumping while paused. A Play or track command always wins.
    fun allowPlay() { pausedJumpUntil = 0L }

    fun shouldStayPaused(now: Long): Boolean {
        val automatic = now < pausedJumpUntil
        allowPlay()
        return automatic
    }

    fun jump(seconds: Int, now: Long): Double? {
        if (!canSeek) return null
        if (!playing) pausedJumpUntil = now + 500L
        // Count a second tap from the first target even before Gecko reports the seek.
        position = (current(now) + seconds).coerceIn(0.0, duration)
        measuredAt = now
        return position
    }
}
