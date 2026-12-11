package com.example.allowlistbrowser

import android.content.Context
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

/**
 * Settings › Browser › Privacy › Hide cookie notices, on unless switched off. Each page's consent.js
 * is told only whether it's on, and again when it changes; nothing about the page comes back.
 */
internal class CookieNotices(private val context: Context) : WebExtension.MessageDelegate {
    private val ports = mutableSetOf<WebExtension.Port>()
    private var on = enabled(context)

    private fun send(port: WebExtension.Port) {
        try {
            port.postMessage(JSONObject().put("hide", on))
        } catch (_: IllegalStateException) {
            ports.remove(port) // A page may have gone.
        }
    }

    override fun onConnect(port: WebExtension.Port) {
        ports.add(port)
        port.setDelegate(object : WebExtension.PortDelegate {
            override fun onDisconnect(port: WebExtension.Port) { ports.remove(port) }
        })
        send(port)
    }

    fun refresh() {
        val value = enabled(context)
        if (value == on) return
        on = value
        ports.toList().forEach(::send)
    }

    companion object {
        const val PREF = "hide-cookie-notices"
        fun enabled(context: Context) = Ui.prefs(context).getBoolean(PREF, true)
    }
}
