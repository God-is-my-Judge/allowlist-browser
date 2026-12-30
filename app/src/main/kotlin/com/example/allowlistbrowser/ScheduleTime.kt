package com.example.allowlistbrowser

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** A sample is usable only within one boot. elapsedRealtime includes sleep. */
internal data class TimeSample(val utc: Long, val elapsed: Long, val boot: Int) {
    fun read(now: Waiting.Clock): Instant? {
        if (boot != now.boot || now.sinceBoot < elapsed || elapsed < 0 || utc !in MIN..MAX) return null
        val delta = now.sinceBoot - elapsed
        if (delta > MAX - utc) return null
        return Instant.ofEpochMilli(utc + delta)
    }

    fun encode() = "$utc $elapsed $boot"

    companion object {
        private const val MIN = 1_577_836_800_000L // 2020
        private const val MAX = 7_258_118_400_000L // 2200
        private const val SLACK = 120_000L      // time servers and the phone's own count can differ a little

        /** Whether a new boot's first reading is from before a time already known to be past. */
        fun wentBack(utc: Long, latest: Long) = utc < latest - SLACK

        /** The time in a saved sample, whichever boot it was from. 0: none. */
        fun utcOf(text: String?): Long = text?.substringBefore(' ')?.toLongOrNull()?.takeIf { it in MIN..MAX } ?: 0L

        fun restore(text: String?, clock: Waiting.Clock): TimeSample? {
            if (clock.boot < 0) return null // Without a boot count keep only the in-process sample.
            val fields = text?.split(' ')?.takeIf { it.size == 3 } ?: return null
            return TimeSample(fields[0].toLongOrNull() ?: return null, fields[1].toLongOrNull() ?: return null,
                fields[2].toIntOrNull() ?: return null).takeIf { it.read(clock) != null }
        }
    }
}

/** The Android entry points install a boot-based source before opening any rules.
 * Pure Kotlin callers can supply their own clock to Policy. */
internal object ScheduleTime {
    @Volatile var zone: ZoneId = ZoneId.systemDefault()
    @Volatile var read: () -> Instant? = { Instant.now() }
    fun now(zone: ZoneId = this.zone): ZonedDateTime? = read()?.atZone(zone)
    val UNAVAILABLE get() = tr("Waiting for network time. Connect to the internet and try again.")
}

/** Gecko's startup-only proxy has Date but no elapsedRealtime. Correct its epoch and use UTC
 * fields with the pinned zone's real offset transitions. A clock/zone change rebuilds the proxy.
 * The navigation and request checks always use the independent elapsed-time source above. */
data class ProxyTime(val at: ZonedDateTime, val correction: Long) {
    fun matches(other: ProxyTime) = at.zone == other.at.zone &&
        kotlin.math.abs(correction - other.correction) < 5_000L && other.at < at.plusYears(1)

    internal fun script() = buildString {
        append("var t=new Date(Date.now()+($correction)),o=${at.offset.totalSeconds};")
        val rules = at.zone.rules
        val end = at.plusYears(2).toInstant()
        var instant = at.toInstant()
        while (true) {
            val change = rules.nextTransition(instant) ?: break
            if (change.instant > end) break
            instant = change.instant
            append("if(t.getTime()>=${instant.toEpochMilli()})o=${change.offsetAfter.totalSeconds};")
        }
        append("var z=new Date(t.getTime()+o*1000),m=((z.getUTCDay()+6)%7)*1440+z.getUTCHours()*60+z.getUTCMinutes();")
    }

    companion object {
        fun current() = ScheduleTime.now()?.let { ProxyTime(it, it.toInstant().toEpochMilli() - System.currentTimeMillis()) }
    }
}
