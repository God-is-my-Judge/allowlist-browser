package com.example.allowlistbrowser

/**
 * After a restart, which reopened tab to show: the one that was showing, if it can still open;
 * else its nearest neighbour that can (the newer one on a tie); else, with nothing recorded,
 * the newest. [saved] are the saved addresses in tab order (newest last), [selected] the
 * showing one's position in them (-1: unknown). Returns a position in the tabs that reopen,
 * which are [saved] less those [opens] refuses, or null if none reopen.
 */
internal fun reopenedSelection(saved: List<String>, selected: Int, opens: (String) -> Boolean): Int? {
    val kept = saved.indices.filter { opens(saved[it]) }
    if (kept.isEmpty()) return null
    if (selected !in saved.indices) return kept.lastIndex
    val nearest = kept.minWithOrNull(compareBy<Int> { Math.abs(it - selected) }.thenByDescending { it }) ?: return null
    return kept.indexOf(nearest)
}

/** Only addresses survive a close. The activity and Settings share this list on the main thread. */
internal class RecentTabs(private val store: Store) {
    class Entry(val url: String, val save: Boolean)

    private var savedUrls = store.closedTabUrls()
    private val entries = savedUrls.map { Entry(it, true) }.toMutableList()
    val newestFirst: List<Entry> get() = entries.toList()
    val hasRecent: Boolean get() = entries.isNotEmpty()

    var quickUndo: Entry? = null
        private set
    var undoUntil = 0L
        private set

    /** Kept across restarts only with browsing history on. Temporary site data doesn't change this. */
    fun remember(url: String, until: Long, saveHistory: Boolean) {
        val entry = Entry(url, saveHistory)
        quickUndo = entry
        undoUntil = until
        entries.add(0, entry)
        if (entries.size > LIMIT) entries.removeAt(entries.lastIndex)
        persistChanges()
    }

    /** Refresh before showing or taking any entry, including after a schedule changes. */
    fun refresh(now: Long, allows: (String) -> Boolean): Boolean {
        quickUndo?.let { if (now >= undoUntil || !allows(it.url)) quickUndo = null }
        val removed = entries.removeAll { !allows(it.url) }
        if (removed) persistChanges()
        return removed
    }

    fun take(entry: Entry): Boolean {
        val wasQuick = quickUndo === entry
        if (wasQuick) quickUndo = null
        val removed = entries.remove(entry)
        if (removed) persistChanges()
        return wasQuick || removed
    }

    fun clear() {
        quickUndo = null
        entries.clear()
        persistChanges()
    }

    fun endSession() {
        quickUndo = null
        entries.removeAll { !it.save }
    }

    private fun persistChanges() {
        val urls = entries.filter { it.save }.map { it.url }
        if (urls == savedUrls) return
        store.saveClosedTabUrls(urls)
        savedUrls = urls
    }

    companion object {
        const val LIMIT = 10
        const val UNDO_MS = 10_000
        private var browser: RecentTabs? = null

        fun forBrowser(store: Store): RecentTabs = browser ?: RecentTabs(store).also { browser = it }
    }
}
