package com.example.allowlistbrowser

import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/** A page shown inside a tab's page, as its script last described it (assets/guard/embed.js). */
internal data class EmbeddedPage(
    val url: String,
    /** A video or sound in it plays. */
    val playing: Boolean = false,
    /** Tapped, scrolled or typed in within the last minute. */
    val used: Boolean = false,
    /** ...or at any time since it opened. */
    val touched: Boolean = false,
) {
    /** What the inner page says now. Its address can change without a load, but never its site. */
    fun updated(url: String, playing: Boolean, used: Boolean, touched: Boolean): EmbeddedPage {
        val host = Allowlist.parseAddress(this.url, assumeHttps = false)?.host
        val same = host != null && Allowlist.parseAddress(url, assumeHttps = false)?.host == host
        return EmbeddedPage(if (same) url else this.url, playing, used, touched)
    }

    companion object {
        /**
         * The inner pages that spend their own site's time now. One just sitting in an article being
         * read doesn't. If the tab plays something that no inner page owns up to (a player can be out
         * of its page's sight), the ones that were touched count.
         */
        fun spending(pages: List<EmbeddedPage>, visible: Boolean, tabPlaying: Boolean): List<String> {
            if (!visible && !tabPlaying) return emptyList()
            val unseen = tabPlaying && pages.none { it.playing }
            return pages.filter { it.playing || visible && it.used || unseen && it.touched }.map { it.url }.distinct()
        }
    }
}

/**
 * The pages inside each tab's page, while hours or a daily limit apply. They connect as they open and
 * go when they do. Everything runs on the main thread, as GeckoView calls it.
 */
internal class EmbeddedPages(
    private val wanted: () -> Boolean,
    /** A page opened inside this session's page, or what it's doing changed. */
    private val changed: (GeckoSession) -> Unit,
) {
    private val open = HashMap<GeckoSession, MutableMap<WebExtension.Port, EmbeddedPage>>()

    fun delegate(session: GeckoSession) = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            if (!wanted()) return port.disconnect()
            val pages = open.getOrPut(session) { LinkedHashMap() }
            pages[port] = EmbeddedPage(port.sender.url)
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val m = message as? JSONObject ?: return
                    val page = pages[port] ?: return
                    pages[port] = page.updated(m.optString("url"), m.optBoolean("playing"), m.optBoolean("used"), m.optBoolean("touched"))
                    changed(session)
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    if (pages.remove(port) != null) changed(session)
                }
            })
            changed(session)
        }
    }

    fun forget(session: GeckoSession) { open.remove(session) }

    fun spending(session: GeckoSession?, visible: Boolean, tabPlaying: Boolean): List<String> =
        EmbeddedPage.spending(open[session]?.values?.toList().orEmpty(), visible, tabPlaying)

    fun refused(session: GeckoSession, allowed: (String) -> Boolean): List<String> =
        open[session]?.values.orEmpty().map { it.url }.filterNot(allowed).distinct()

    /** Tells every inner page that isn't [allowed] any more to close. */
    fun close(session: GeckoSession, allowed: (String) -> Boolean) {
        for ((port, page) in open[session].orEmpty().toList()) if (!allowed(page.url)) try {
            port.postMessage(JSONObject().put("close", true))
        } catch (_: IllegalStateException) {
            open[session]?.remove(port)     // it went away by itself
        }
    }
}
