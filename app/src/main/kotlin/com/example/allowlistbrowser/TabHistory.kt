package com.example.allowlistbrowser

/** Only the active Gecko session supplies these rows. Never mix with the optional saved History. */
internal class TabHistory(val current: Int, private val pages: List<Page>) {
    data class Page(val url: String, val title: String)
    data class Entry(val index: Int, val page: Page)

    /** Nearest page first, retaining the real index even for repeated addresses and omitted rows. */
    fun choices(forward: Boolean, covered: Boolean, policy: Policy): List<Entry> {
        if (current !in pages.indices) return emptyList()
        val step = if (covered) 0 else 1
        val indices = if (forward) current + step..pages.lastIndex else current - step downTo 0
        return indices.mapNotNull { index ->
            val page = pages[index]
            if (policy.allowsPage(page.url)) Entry(index, page) else null
        }
    }

    fun at(entry: Entry) = TabHistory(entry.index, pages)

    /** A redirect, replacement or change of hours can invalidate a row while the picker is open. */
    fun canJump(entry: Entry, policy: Policy) =
        pages.getOrNull(entry.index)?.url == entry.page.url && policy.allowsPage(entry.page.url)
}
