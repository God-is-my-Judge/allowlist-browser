package com.example.allowlistbrowser

import android.content.Context
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

/**
 * Video quality (Settings › Browser): the highest a video player is told the browser can play.
 * Each page's guard script (assets/guard/quality.js) connects as the page starts and is told; players that
 * ask the browser which sizes it can play, as YouTube's does, then pick the best at or below it.
 * Not behind the PIN.
 */
internal class VideoQuality(private val context: Context) : WebExtension.MessageDelegate {
    override fun onConnect(port: WebExtension.Port) {
        try {
            port.postMessage(JSONObject().put("cap", cap(context)))
        } catch (_: IllegalStateException) { /* the page went away */ }
    }

    companion object {
        const val PREF = "video-quality"
        const val DEFAULT = 360

        /** The choices, as picture heights; 0 is no limit. */
        val CHOICES = listOf(240, 360, 480, 720, 1080, 0)

        fun cap(c: Context): Int = Ui.prefs(c).getInt(PREF, DEFAULT).takeIf { it in CHOICES } ?: DEFAULT

        fun label(cap: Int) = if (cap == 0) tr("No limit") else "${cap}p"
    }
}
