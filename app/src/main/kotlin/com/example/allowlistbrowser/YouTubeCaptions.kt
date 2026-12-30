package com.example.allowlistbrowser

import android.content.SharedPreferences
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

internal enum class CaptionSize(private val originalLabel: String, val pixels: Int) {
    SMALL("Small", 14), MEDIUM("Medium", 18), LARGE("Large", 24), EXTRA_LARGE("Extra large", 34);

    val label get() = tr(originalLabel)

    companion object {
        const val PREF = "youtube-caption-size"
        fun from(value: String?) = entries.firstOrNull { it.name == value } ?: MEDIUM
        fun read(prefs: SharedPreferences) = from(prefs.getString(PREF, null))
    }
}

/** The same YouTube document can move between the tab, full screen and PiP. Keep its
 * size up to date even when Settings is opened while the video is in the small window. */
internal class YouTubeCaptions(private val prefs: SharedPreferences) : WebExtension.MessageDelegate {
    override fun onConnect(port: WebExtension.Port) {
        val listener = object : WebExtension.PortDelegate, SharedPreferences.OnSharedPreferenceChangeListener {
            fun send() {
                try {
                    port.postMessage(JSONObject().put("size", CaptionSize.read(prefs).pixels))
                } catch (_: IllegalStateException) {
                    prefs.unregisterOnSharedPreferenceChangeListener(this)
                }
            }

            override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
                if (key == CaptionSize.PREF || key == null) send()
            }

            override fun onDisconnect(port: WebExtension.Port) {
                prefs.unregisterOnSharedPreferenceChangeListener(this)
            }
        }
        port.setDelegate(listener)
        prefs.registerOnSharedPreferenceChangeListener(listener)
        listener.send()
    }
}
