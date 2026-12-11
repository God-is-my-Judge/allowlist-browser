package com.example.allowlistbrowser

/**
 * Saved pages for the new-tab page. Plain Kotlin, unit-tested.
 *
 * Bookmarks aren't behind the PIN: they can only point at listed sites, and one whose
 * site is later taken off the list is hidden (not deleted), so it can't open anything.
 * Saved one per line: the address, a tab, the title.
 */
data class Bookmark(val url: String, val title: String) {
    companion object {
        /** A bookmark for [url] (rebuilt from its parts), or null if it isn't a web address. */
        fun of(url: String, title: String?): Bookmark? {
            val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
            val t = (title ?: "").replace(Regex("\\s+"), " ").trim().take(200)
            return Bookmark(a.url, t.ifEmpty { a.host })
        }

        fun encode(list: List<Bookmark>): String = list.joinToString("") { "${it.url}\t${it.title}\n" }

        /** Unreadable lines are skipped: a damaged file costs bookmarks, not the browser. */
        fun decode(text: String): List<Bookmark> = text.lines().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab < 0) null else of(line.substring(0, tab), line.substring(tab + 1))
        }.distinctBy { it.url }

        /** Adds or removes [b] (matched by address). */
        fun toggle(list: List<Bookmark>, b: Bookmark): List<Bookmark> =
            if (list.any { it.url == b.url }) list.filter { it.url != b.url } else list + b

        /** [list] with each of [more] not already in it (by address) added at the end. Nothing is removed. */
        fun merge(list: List<Bookmark>, more: List<Bookmark>): List<Bookmark> {
            val have = list.mapTo(HashSet()) { it.url }
            return list + more.filter { have.add(it.url) }
        }

        /** Preserve the saved address and its position when the display name changes. */
        fun rename(list: List<Bookmark>, bookmark: Bookmark, name: String): List<Bookmark> {
            val title = of(bookmark.url, name)?.title ?: return list
            return list.map { if (it.url == bookmark.url) it.copy(title = title) else it }
        }
    }
}
