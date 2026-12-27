package com.example.allowlistbrowser

/** Only tabs with an engine session, oldest use first. Dragging a row never changes this order. */
internal class LoadedTabs<T : Any> {
    private val recent = linkedSetOf<T>()
    val overLimit get() = recent.size > LIMIT

    fun touch(tab: T) {
        recent.remove(tab)
        recent.add(tab)
    }

    fun remove(tab: T) { recent.remove(tab) }

    /** Keep the current page and players even if that temporarily puts us over budget.
     * Prefer a page we can reload to losing work in a form or interrupting a load. */
    fun toUnload(limit: Int, keep: (T) -> Boolean, preferKeeping: (T) -> Boolean): List<T> {
        val excess = recent.size - limit
        if (excess <= 0) return emptyList()
        val (later, first) = recent.filterNot(keep).partition(preferKeeping)
        return (first + later).take(excess)
    }

    companion object {
        const val LIMIT = 12
        const val LOW_MEMORY = 3
    }
}
