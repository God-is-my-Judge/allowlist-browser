package com.example.allowlistbrowser

import java.text.Collator

/**
 * How often each site, page and bookmark on the new-tab page is used, so the most used
 * come first. Plain Kotlin, unit-tested. Not behind the PIN: it only changes the order.
 *
 * Order: most visits first; on a tie, the one used (or added) most recently; then the order
 * they were listed in. A visit is counted when a tab arrives at the site from somewhere
 * else, not for every page clicked within it.
 *
 * Saved one per line: the count, the time (ms), the key ("site *.x.org", "page https://...",
 * "bookmark https://...").
 */
data class Usage(val stats: Map<String, Stat> = emptyMap()) {

    data class Stat(val count: Int, val last: Long)

    /** One more visit to [key], at [now]. */
    fun visit(key: String, now: Long): Usage {
        val old = stats[key]
        return Usage(stats + (key to Stat((old?.count ?: 0) + 1, now))).trimmed()
    }

    /** [key] was just added to a list: it goes ahead of others with as few visits. Kept if already known. */
    fun added(key: String, now: Long): Usage =
        if (key in stats) this else Usage(stats + (key to Stat(0, now))).trimmed()

    /** [items] in use order; [key] gives each one's key. */
    fun <T> sort(items: List<T>, key: (T) -> String): List<T> =
        items.withIndex().sortedWith(
            compareByDescending<IndexedValue<T>> { stats[key(it.value)]?.count ?: 0 }
                .thenByDescending { stats[key(it.value)]?.last ?: 0L }
                .thenBy { it.index }
        ).map { it.value }

    fun encode(): String = stats.entries.joinToString("") { (k, s) -> "${s.count} ${s.last} ${k.replace("\n", "")}\n" }

    /** Keeps the most recently used [MAX] (removed sites and bookmarks fall off in time). */
    private fun trimmed(): Usage =
        if (stats.size <= MAX) this else Usage(stats.entries.sortedByDescending { it.value.last }.take(MAX).associate { it.key to it.value })

    companion object {
        const val MAX = 300

        fun site(e: Allowlist.Entry) = "site " + Settings.show(e)
        fun page(p: Pages.Page) = "page " + p.url
        fun bookmark(b: Bookmark) = "bookmark " + b.url

        /** Unreadable lines are skipped: a damaged file only costs the order. */
        fun decode(text: String): Usage = Usage(text.lines().mapNotNull { line ->
            val parts = line.split(' ', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val count = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val last = parts[1].toLongOrNull() ?: return@mapNotNull null
            parts[2] to Stat(count, last)
        }.toMap())
    }
}

/**
 * The new-tab page's order for bookmarks and the sites chosen (Reorder; not behind the PIN).
 * Plain Kotlin, unit-tested.
 */
enum class StartOrder(val pref: String, private val originalLabel: String) {
    MOST_USED("used", "Most used first"),
    A_TO_Z("az", "A to Z"),
    NEWEST("new", "Newest first");

    val label get() = tr(originalLabel)

    /**
     * [items], listed oldest first, in this order. [key]: each one's [Usage] key; [name]: what
     * A to Z goes by; [recent]: the latest additions' list keys ([listKey]), newest first.
     * Items not among them count as older, the later in [items] the newer.
     */
    fun <T> sort(
        items: List<T>, usage: Usage, key: (T) -> String, name: (T) -> String,
        recent: List<String> = emptyList(), listKey: (T) -> String = key,
    ): List<T> = when (this) {
        MOST_USED -> usage.sort(items, key)
        A_TO_Z -> Collator.getInstance().let { c -> items.sortedWith { a, b -> c.compare(name(a), name(b)) } }
        NEWEST -> {
            val rank = recent.withIndex().associate { it.value to it.index }
            items.withIndex().sortedWith(
                compareBy<IndexedValue<T>> { rank[listKey(it.value)] ?: Int.MAX_VALUE }.thenByDescending { it.index }
            ).map { it.value }
        }
    }

    companion object {
        const val PREF = "start-order"
        fun of(pref: String?) = entries.firstOrNull { it.pref == pref } ?: MOST_USED
    }
}
