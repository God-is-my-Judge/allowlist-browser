package com.example.allowlistbrowser

/**
 * A personal installation or public recovery can hold additional sites for 48 hours.
 * The starting list opens meanwhile. Settings prepared during the wait take effect at its end.
 *
 * The hours are counted with the phone's time-since-start, which nothing on the phone can set,
 * never with its clock: moving the date forward does nothing. Each time the browser runs (when
 * opened, and about once an hour in the background) it adds the time since its last count. After
 * a restart of the phone, the time since that restart is added.
 *
 * Time that can't be counted makes the wait longer, never shorter: while the phone is off,
 * and between the last count and a restart (at most about an hour when counting runs on time;
 * longer if Android delays it or the user's session was ended).
 */
object Waiting {
    const val HOURS = 48
    const val MILLIS = HOURS * 60 * 60 * 1000L

    /** A reading of the phone's time since start, and which start this is (Android's boot count). */
    data class Clock(val sinceBoot: Long, val boot: Int)

    /** Time counted so far, and the reading it was last counted at. */
    data class Counter(val counted: Long, val boot: Int, val sinceBoot: Long, val afterReset: Boolean = false) {
        val done: Boolean get() = counted >= MILLIS
        val left: Long get() = (MILLIS - counted).coerceAtLeast(0)

        /** Adds the time since the last count. After a restart, only the time since that restart can be known. */
        fun tick(now: Clock): Counter {
            val restarted = now.boot != boot || now.sinceBoot < sinceBoot
            val add = if (restarted) now.sinceBoot else now.sinceBoot - sinceBoot
            return copy(counted = counted + add.coerceAtLeast(0), boot = now.boot, sinceBoot = now.sinceBoot)
        }

        fun encode() = "counted $counted\nat $boot $sinceBoot\n" + if (afterReset) "reset\n" else ""

        companion object {
            fun start(now: Clock) = Counter(0, now.boot, now.sinceBoot)

            /** Null if unreadable; the caller then starts again from zero (longer, never shorter). */
            fun decode(text: String): Counter? {
                val l = text.lines()
                if (l.size < 2 || !l[0].startsWith("counted ") || !l[1].startsWith("at ")) return null
                val counted = l[0].removePrefix("counted ").toLongOrNull()?.takeIf { it >= 0 } ?: return null
                val at = l[1].removePrefix("at ").split(' ')
                if (at.size != 2) return null
                return Counter(counted, at[0].toIntOrNull() ?: return null, at[1].toLongOrNull() ?: return null, l.getOrNull(2) == "reset")
            }
        }
    }

    /** "about 31 hours", "about 40 minutes" */
    fun left(millis: Long): String {
        val h = (millis + 30 * 60_000) / 3_600_000
        return when {
            millis <= 0 -> tr("a moment")
            h >= 1 -> tr("about {0} {1}", h, if (h == 1L) tr("hour") else tr("hours"))
            else -> tr("about {0} minutes", maxOf(1, millis / 60_000))
        }
    }
}
