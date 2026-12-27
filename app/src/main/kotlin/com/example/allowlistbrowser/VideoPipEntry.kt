package com.example.allowlistbrowser

/** At most one handoff per departure from a full-screen video. Android normally handles Home. */
internal class VideoPipEntry {
    private var pending: Long? = null

    /** Only an explicit refusal on Android 12 or later can start the app-switch fallback. */
    fun onLeave(ready: Boolean, sdk: Int, requestId: Long, enterInPlace: () -> Boolean?): Long? {
        if (!ready || pending != null) return null
        if (enterInPlace() != false || sdk < 31) return null
        pending = requestId
        return requestId
    }

    fun matches(requestId: Long) = pending == requestId

    /** Called on pause of the player, return to the app, PiP entry, stop or failed launch. */
    fun cancel() { pending = null }
}
