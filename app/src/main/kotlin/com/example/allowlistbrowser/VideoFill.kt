package com.example.allowlistbrowser

import android.content.Context
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Zoom to fill: a full-screen video covers the whole screen, its edges trimmed, instead of showing
 * black bars. A pinch in full screen switches it ([MainActivity]); the choice is remembered for the
 * next video. Only documents that are full screen connect (assets/guard/fill.js); the app tells
 * them whether to fill, and fill.css does the rest. The same documents are told when the video is
 * in the picture-in-picture window ([pip]), which then shows only the video, and they tell the app
 * that video's picture size, so the window can take its shape. Not zoomed, on an upright screen, the
 * video is centred, or a wide one put at the top ([TOP]).
 */
internal class VideoFill(
    private val context: Context,
    /** The page's shown video has this picture size and black bars of its own ([VideoWindow]) (its own session's page). */
    private val videoSize: (GeckoSession?, Int, Int, Double) -> Unit,
) : WebExtension.MessageDelegate {
    private val ports = mutableSetOf<WebExtension.Port>()

    val on: Boolean get() = FullScreenVideo.lent?.fitted != true && Ui.prefs(context).getBoolean(PREF, false)

    /** The page is in the picture-in-picture window, or about to be: it shows only its video. Not remembered. */
    var pip = false
        set(value) {
            if (field == value) return
            field = value
            refresh()
        }

    override fun onConnect(port: WebExtension.Port) {
        ports.add(port)
        port.setDelegate(object : WebExtension.PortDelegate {
            override fun onDisconnect(port: WebExtension.Port) { ports.remove(port) }
            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                val json = message as? JSONObject ?: return
                val size = json.optJSONArray("size") ?: return
                val w = size.optInt(0)
                val h = size.optInt(1)
                if (w in 1..16384 && h in 1..16384) videoSize(port.sender.session, w, h, VideoWindow.cut(json.optDouble("bars", 0.0)))
            }
        })
        send(port)
    }

    fun set(fill: Boolean) {
        Ui.prefs(context).edit().putBoolean(PREF, fill).apply()
        refresh()
    }

    fun refresh() = ports.toList().forEach(::send)

    private fun send(port: WebExtension.Port) {
        try {
            val prefs = Ui.prefs(context)
            port.postMessage(JSONObject().put("fill", on).put("pip", pip)
                .put("top", prefs.getBoolean(TOP, false))
                .put("back", PlaybackSide.BACK.read(prefs).seconds)
                .put("forward", PlaybackSide.FORWARD.read(prefs).seconds))
        } catch (_: IllegalStateException) {
            ports.remove(port) // The document left full screen or went away.
        }
    }

    companion object {
        private const val PREF = "video-fill"
        /** Settings › Browser › Video: a wide video at the top of an upright screen, not centred. */
        const val TOP = "video-top"
    }
}
