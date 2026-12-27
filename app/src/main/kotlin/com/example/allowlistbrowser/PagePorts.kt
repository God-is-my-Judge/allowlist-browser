package com.example.allowlistbrowser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * The page script (assets/guard/page.js) in each tab: it connects when a page has loaded, and
 * the app can then ask it to read the page (Reader view, or the page's text for Find across
 * tabs with "Pattern"). One connection per tab, the latest page's. Only the app asks; the page
 * itself can't reach the script. Everything runs on the main thread, as GeckoView calls it.
 */
internal class PagePorts {
    private val ports = HashMap<GeckoSession, WebExtension.Port>()
    private val waiting = HashMap<Int, (JSONObject?) -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private var nextId = 1

    /** Set on each new tab's session (see [MainActivity]), before it loads anything. */
    fun delegate(session: GeckoSession) = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            ports[session] = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    if (ports[session] !== port) return
                    val m = message as? JSONObject ?: return
                    waiting.remove(m.optInt("id", -1))?.invoke(m)
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    if (ports[session] === port) ports.remove(session)
                }
            })
        }
    }

    fun forget(session: GeckoSession) { ports.remove(session) }

    /** Load completion, the document_idle port and a site's rendered article can arrive in any
     * order. Retry briefly, only for this same document. Never retry an explicit refusal. */
    fun afterLoad(
        session: GeckoSession, url: String, what: String, current: () -> Boolean,
        ready: () -> Boolean = { true }, done: (JSONObject) -> Unit,
    ) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        val delays = longArrayOf(if (what == "automaticReader") 140 else 0, 200, 400, 800, 1_500, 2_500)
        fun valid() = current() && SystemClock.elapsedRealtime() < deadline
        fun attempt(index: Int) {
            if (index >= delays.size || !valid()) return
            handler.postDelayed({
                if (!valid()) return@postDelayed
                if (!ready()) {
                    attempt(index + 1)
                    return@postDelayed
                }
                ask(session, what, 1_500) { reply ->
                    if (!valid()) return@ask
                    if (reply == null || !from(reply, url) || !ready() || reply.optBoolean("pending")) {
                        attempt(index + 1)
                    } else done(reply)
                }
            }, delays[index])
        }
        attempt(0)
    }

    /**
     * Ask the page in [session] for [what] ("reader" or "text"). [done] hears the answer, or
     * null when there's no script on the page (it hasn't loaded yet, or can't run there), it
     * fails, or it's slower than [timeoutMs].
     */
    fun ask(session: GeckoSession, what: String, timeoutMs: Long, link: String? = null, done: (JSONObject?) -> Unit) {
        val port = ports[session] ?: return done(null)
        val id = nextId++
        val timeout = Runnable { waiting.remove(id)?.invoke(null) }
        waiting[id] = { answer ->
            handler.removeCallbacks(timeout)
            done(answer?.takeUnless { it.has("error") })
        }
        handler.postDelayed(timeout, timeoutMs)
        try {
            port.postMessage(JSONObject().put("id", id).put("ask", what).put("link", link))
        } catch (e: Exception) {
            waiting.remove(id)
            handler.removeCallbacks(timeout)
            done(null)
        }
    }

    companion object {
        /** Whether [answer] is from the page at [url] (the same document, whatever its #part). */
        fun from(answer: JSONObject, url: String) = answer.optString("url").substringBefore('#') == url.substringBefore('#')
    }
}
