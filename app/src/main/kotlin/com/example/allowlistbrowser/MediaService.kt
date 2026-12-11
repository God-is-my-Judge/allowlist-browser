package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Keeps a page's music playing with the screen locked or another app open: a foreground media
 * service with Android's standard media notification, so the controls also show on the lock
 * screen and in the pull-down, and headphone buttons work.
 *
 * The page's player is GeckoView's [org.mozilla.geckoview.MediaSession] ([gecko]); the browser
 * tells this service what it's doing through [update]. Another app taking the audio pauses the
 * music; a short interruption (a notification sound, directions) resumes it afterwards.
 * Nothing here can load anything: it only plays, pauses and skips what a listed page is playing.
 */
class MediaService : Service() {

    companion object {
        private const val TAG = "AllowlistMedia"
        private const val CHANNEL = "playback"
        private const val NOTE = 48
        private const val PLAY = "com.example.allowlistbrowser.PLAY"
        private const val PAUSE = "com.example.allowlistbrowser.PAUSE"
        private const val NEXT = "com.example.allowlistbrowser.NEXT"
        private const val PREVIOUS = "com.example.allowlistbrowser.PREVIOUS"
        /** How long a paused player keeps the service in the foreground before Android may close it. */
        private const val PAUSED_GRACE = 10 * 60 * 1000L

        @Volatile var gecko: org.mozilla.geckoview.MediaSession? = null
        @Volatile var title = ""
        @Volatile var artist = ""
        @Volatile var site = ""
        /** The player is in a temporary tab: the controls show "Temporary tab", not what's playing or where. */
        @Volatile var private = false
        @Volatile var playing = false
        /** What the page's player supports ([org.mozilla.geckoview.MediaSession.Feature]); next/previous only show when it does. */
        @Volatile var features = 0L

        private fun can(flag: Long) = features and flag != 0L
        private val canNext get() = can(org.mozilla.geckoview.MediaSession.Feature.NEXT_TRACK)
        private val canPrevious get() = can(org.mozilla.geckoview.MediaSession.Feature.PREVIOUS_TRACK)

        // A live tab owns its Android media session even after the paused foreground service times out.
        // Keep only an ordinary binding then. Killing the browser also disposes of the player.
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        private var bound = false
        private var mayResume: (() -> Boolean)? = null
        val hasPlayed get() = mayResume != null

        fun played(c: Context, allowed: () -> Boolean) {
            keep()
            mayResume = allowed
            val app = c.applicationContext
            if (!bound) {
                bound = app.bindService(Intent(app, MediaService::class.java), connection, Context.BIND_AUTO_CREATE)
            }
        }

        /** The browser's news: start, refresh or end the notification. */
        fun update(c: Context) {
            val intent = Intent(c, MediaService::class.java)
            if (gecko == null) { c.stopService(intent); return }
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(intent) else c.startService(intent)
            } catch (e: Exception) {
                // Android refuses to start it from the background in a few cases; the music still plays.
                Log.w(TAG, "couldn't start the media notification: $e")
            }
        }

        /** How long the service outlives a page's player, for the next song's player to take over. */
        private const val ENDED_GRACE = 60 * 1000L
        private val main = Handler(Looper.getMainLooper())
        private var ending: Runnable? = null

        /**
         * The page's player went away, as it does between songs on an album. Keep the service a
         * while instead of stopping it: Android (17 on) mutes sound from an app in the background
         * unless its media service was started while the app was on screen, so a service
         * restarted for the next song would play it silently.
         */
        fun ended(c: Context, media: org.mozilla.geckoview.MediaSession) {
            if (gecko !== media) return
            mayResume = null
            playing = false
            update(c)
            val app = c.applicationContext
            keep()
            ending = Runnable { ending = null; clear(app) }.also { main.postDelayed(it, ENDED_GRACE) }
        }

        /** A player is active again: the service carries on. */
        fun keep() {
            ending?.let { main.removeCallbacks(it) }
            ending = null
        }

        fun clear(c: Context) {
            keep()
            mayResume = null
            gecko = null; playing = false; title = ""; artist = ""; site = ""; private = false; features = 0L
            if (bound) {
                c.applicationContext.unbindService(connection)
                bound = false
            }
            c.stopService(Intent(c, MediaService::class.java))
        }
    }

    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null
    private var pausedByInterruption = false
    private val handler = Handler(Looper.getMainLooper())

    private val binder = Binder()
    override fun onBind(intent: Intent): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Music playing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Controls for music a page is playing"
                    setShowBadge(false)
                })
        }
        session = MediaSession(this, "AllowlistBrowser").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { requestPlay() }
                override fun onPause() { gecko?.pause() }
                override fun onStop() { gecko?.pause() }
                override fun onSkipToNext() { gecko?.nextTrack() }
                override fun onSkipToPrevious() { gecko?.previousTrack() }
            })
            setSessionActivity(openBrowser())
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Regain foreground playback privileges before asking an idle tab to produce audio.
        refresh()
        when (intent?.action) {
            PLAY -> if (mayResume?.invoke() == true) gecko?.play()
            PAUSE -> gecko?.pause()
            NEXT -> gecko?.nextTrack()
            PREVIOUS -> gecko?.previousTrack()
        }
        // The player went away before this started: the foreground start is still answered (refresh),
        // then it stops, since a service stopped before that would end the app too.
        if (gecko == null) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun requestPlay() {
        if (!hasPlayed) return
        try {
            startForegroundService(Intent(this, MediaService::class.java).setAction(PLAY))
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Android declined the playback start", e)
        }
    }

    // MediaStyle notifications with a MediaSession are exempt from POST_NOTIFICATIONS:
    // https://developer.android.com/develop/ui/views/notifications/notification-permission#exemptions
    @SuppressLint("NotificationPermission")
    private fun refresh() {
        // A temporary tab's music: the lock screen and the pull-down say only that, as browsers do
        // for private tabs, since anyone holding the phone can see them.
        val name = if (private) "Temporary tab" else title.ifBlank { site.ifBlank { "Music" } }
        val by = if (private) "" else listOf(artist, site).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, name)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, if (private) "" else artist.ifBlank { site })
            .build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or (if (canNext) PlaybackState.ACTION_SKIP_TO_NEXT else 0L) or
                (if (canPrevious) PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L))
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        val note = notification(name, by)
        // Every start ([update] starts it as a foreground service) is answered with startForeground,
        // paused or not: otherwise Android ends the whole app 10 seconds later. A page sends its title
        // while its player is paused too, after this service has left the foreground.
        handler.removeCallbacksAndMessages(null)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTE, note)
        } catch (e: Exception) {
            Log.w(TAG, "couldn't keep playing in the foreground: $e")
        }
        if (playing) takeFocus()
        else {
            // The live tab keeps the session token bound. Release foreground status and the started
            // service until the user presses Play, including when Android stops idle services.
            handler.postDelayed({
                if (!playing) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    pausedByInterruption = false
                    dropFocus()
                    stopSelf()
                }
            }, PAUSED_GRACE)
        }
    }

    private fun notification(name: String, by: String): Notification {
        fun action(icon: Int, label: String, what: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getForegroundService(this, what.hashCode(), Intent(this, MediaService::class.java).setAction(what),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        val actions = listOfNotNull(
            if (canPrevious) action(android.R.drawable.ic_media_previous, "Previous", PREVIOUS) else null,
            if (playing) action(android.R.drawable.ic_media_pause, "Pause", PAUSE) else action(android.R.drawable.ic_media_play, "Play", PLAY),
            if (canNext) action(android.R.drawable.ic_media_next, "Next", NEXT) else null,
        )
        return b.setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(name)
            .setContentText(by)
            .setContentIntent(openBrowser())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .setActions(*actions.toTypedArray())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(*actions.indices.toList().toIntArray()))
            .build()
    }

    private fun openBrowser() = PendingIntent.getActivity(this, 0,
        MainActivity.launcherIntent(this).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        ),
        PendingIntent.FLAG_IMMUTABLE)

    /** Ask Android for the audio, so another app's music pauses this one, and a short interruption resumes it. */
    private fun takeFocus() {
        if (Build.VERSION.SDK_INT < 26 || focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> { pausedByInterruption = false; gecko?.pause(); dropFocus() }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) { pausedByInterruption = true; gecko?.pause() }
                    AudioManager.AUDIOFOCUS_GAIN -> if (pausedByInterruption) { pausedByInterruption = false; requestPlay() }
                }
            }
            .build()
        if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = request
    }

    private fun dropFocus() {
        if (Build.VERSION.SDK_INT >= 26) focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        dropFocus()
        session.isActive = false
        session.release()
        getSystemService(NotificationManager::class.java).cancel(NOTE)
        super.onDestroy()
    }
}
