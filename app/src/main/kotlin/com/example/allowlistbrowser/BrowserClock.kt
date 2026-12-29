package com.example.allowlistbrowser

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.net.URL
import java.time.ZoneId
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/** Android's network clock is independent of the user's date/time controls. Never fall back to
 * the user clock. Older devices (or no OS sample yet) can get an HTTPS Date without any page data.
 * All changes are made on the main thread, the guard reads an immutable sample without doing I/O. */
internal object BrowserClock {
    private fun prefs(context: Context) = context.getSharedPreferences("schedule-clock", Context.MODE_PRIVATE)
    private var initialized = false
    private var boot = -1
    @Volatile private var sample: TimeSample? = null
    /** The latest time known to be past, in any boot (UTC ms). 0: none yet. */
    private var latest = 0L
    private val listeners = mutableListOf<() -> Unit>()
    private var fetching = false
    private var retryAt = 0L

    fun initialize(context: Context) {
        if (initialized) return
        val now = context.waitingClock()
        boot = now.boot
        val saved = prefs(context)
        val zone = saved.getString("zone", null)
        // Pin once, including on upgrades. Later device zone changes are deliberately ignored.
        if (zone == null) {
            // Commit before loading any rules, including when a process is killed right away.
            if (!saved.edit().putString("zone", ScheduleTime.zone.id).commit()) ScheduleTime.zone = ZoneId.of("UTC")
        } else ScheduleTime.zone = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("UTC"))
        sample = TimeSample.restore(saved.getString("sample", null), now)
        latest = maxOf(saved.getLong("latest", 0L), TimeSample.utcOf(saved.getString("sample", null)))
        ScheduleTime.read = { sample?.read(Waiting.Clock(SystemClock.elapsedRealtime(), boot)) }
        initialized = true
        readAndroid(context)
    }

    private fun readAndroid(context: Context) {
        if (Build.VERSION.SDK_INT >= 33) {
            val utc = runCatching { SystemClock.currentNetworkTimeClock().millis() }.getOrNull() ?: return
            accept(context, TimeSample(utc, SystemClock.elapsedRealtime(), boot))
        }
    }

    /** [verified]: over HTTPS, from a server that proved who it is. Android's network time isn't:
     * a Wi-Fi network can answer for the time server. So after a restart, one from before the last
     * known time waits for [ensure] to ask over HTTPS, which settles it either way. */
    private fun accept(context: Context, fresh: TimeSample, verified: Boolean = false) {
        val now = context.waitingClock()
        val at = fresh.read(now) ?: return
        val old = sample?.read(now)
        if (old == null && !verified && TimeSample.wentBack(at.toEpochMilli(), latest)) return
        // Never allow a resync to move a saved day backwards or advance the clock abruptly.
        if (old != null && (at < old || at > old.plusSeconds(30))) return
        sample = fresh
        latest = at.toEpochMilli()
        val edit = prefs(context).edit().putLong("latest", latest)
        if (boot >= 0) edit.putString("sample", fresh.encode())
        edit.apply()
    }

    /** Called as time is counted and rules are checked, so the next start knows how late it was. */
    fun remember(context: Context) {
        val at = ScheduleTime.read()?.toEpochMilli() ?: return
        if (at - latest < 10_000L) return
        latest = at
        prefs(context).edit().putLong("latest", at).apply()
    }

    /** Only needed for schedules or when opening time/approval controls. Coalesce retries. */
    fun ensure(context: Context, done: () -> Unit) {
        val app = context.applicationContext
        if (ScheduleTime.read() == null) readAndroid(app)
        if (ScheduleTime.read() != null) return done()
        if (fetching) { listeners.add(done); return }
        if (SystemClock.elapsedRealtime() < retryAt) return done()
        fetching = true
        listeners.add(done)
        thread(name = "Schedule time") {
            val result = runCatching { httpsTime() }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                result?.let { accept(app, it, verified = true) }
                fetching = false
                retryAt = SystemClock.elapsedRealtime() + 30_000L
                val callbacks = listeners.toList()
                listeners.clear()
                callbacks.forEach { it() }
            }
        }
    }

    private fun httpsTime(): TimeSample? {
        val connection = URL("https://www.gstatic.com/generate_204").openConnection() as HttpsURLConnection
        return try {
            connection.requestMethod = "HEAD"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.setRequestProperty("Cache-Control", "no-cache")
            val sent = SystemClock.elapsedRealtime()
            if (connection.responseCode != 204 || connection.getHeaderFieldLong("Age", 0L) != 0L) return null
            val received = SystemClock.elapsedRealtime()
            if (received - sent > 8000) return null
            TimeSample(connection.date, sent + (received - sent) / 2, boot)
        } finally { connection.disconnect() }
    }

    fun followsLocation(context: Context) = prefs(context).getBoolean("travel", false)

    fun select(context: Context, zone: ZoneId, travel: Boolean): Boolean {
        if (!prefs(context).edit().putString("zone", zone.id).putBoolean("travel", travel).commit()) return false
        ScheduleTime.zone = zone
        return true
    }
}
