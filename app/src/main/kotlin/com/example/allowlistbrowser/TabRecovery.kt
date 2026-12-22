package com.example.allowlistbrowser

/** A renderer can die even after reporting a successful load. Limit reloads by elapsed time. */
internal class TabRecovery {
    private var lastAttempt: Long? = null

    fun tryAutomaticReload(now: Long): Boolean {
        val previous = lastAttempt
        if (previous != null && now - previous < 60_000L) return false
        lastAttempt = now
        return true
    }
}
