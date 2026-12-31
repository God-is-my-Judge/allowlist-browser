package com.example.allowlistbrowser

import java.time.LocalDate

/**
 * Films, shows and music that a streaming service protects against copying. The engine plays them
 * with Widevine, a Google part of Android, and asks the browser each time a page wants it.
 *
 * Refused unless the PIN allowed it for that site. It never opens an address: the list, blocks,
 * hours and daily limits decide that first. The PIN is asked for because a site approved for
 * something else (a shop) can have a whole film catalogue behind the same address.
 *
 * Saved with the settings, one line per site and the day it was allowed:
 *
 *     protected-video *.example.org	2026-12-29
 */
internal object ProtectedVideo {
    /** The whole site, as people know it (amazon.com for www.amazon.com), or the host alone when that can't be told. */
    fun siteOf(url: String?): Allowlist.Entry? {
        val address = url?.let { Allowlist.parseAddress(it, assumeHttps = false) } ?: return null
        if (address.scheme != "https" || address.port != null) return null
        return WholeSite.of(address.host)?.let { Allowlist.Entry(it, subdomains = true) } ?: Allowlist.Entry(address.host)
    }

    /** A site typed in Settings with its subdomains means the whole site, as the question on a page does. */
    fun typed(e: Allowlist.Entry) = if (e.subdomains) e.copy(host = e.host.removePrefix("www.")) else e

    /** The PIN screen gets the site only, never the page's address. */
    fun decode(value: String?): Allowlist.Entry? =
        value?.takeIf { it.length <= 300 }?.let { Allowlist.Entry.parse(it) }?.takeIf { Settings.show(it) == value }

    /** What allowing a site sends, and to whom. In plain sight wherever a site can be allowed: PIN screen, Site rules, Replace. */
    val notice get() = tr("Playing uses Widevine, a Google part of Android. An allowed site gets its own random playback " +
        "identifier. To set up Widevine, Android may contact Google, which then receives your IP address and technical details of this phone.")

    /** The notice under a list of changes, when they allow a site that wasn't allowed before. */
    fun noticeFor(old: Settings, new: Settings) =
        if ((new.protectedVideo.keys - old.protectedVideo.keys).isEmpty()) "" else "\n\n" + notice

    fun encode(site: Allowlist.Entry, day: LocalDate) = Settings.show(site) + "\t" + day

    fun decodeLine(value: String): Pair<Allowlist.Entry, LocalDate>? {
        val site = decode(value.substringBefore('\t')) ?: return null
        val day = runCatching { LocalDate.parse(value.substringAfter('\t', "")) }.getOrNull() ?: return null
        return site to day
    }

    /** One site, allowed with the PIN from the page that asked. */
    data class Approval(val site: Allowlist.Entry, val day: LocalDate) : PinChange {
        override val label get() = tr("Protected video and music")
        override val scope get() = site.host + if (site.subdomains) tr("\nIncludes subdomains.") else tr("\nThis host only.")
        override val description get() = tr("Let this site play films, shows and music that are protected against copying. " +
            "That can include everything in its catalogue, so check the site’s own maturity settings first.")
        override val note get() = notice
        override fun applyTo(current: Settings) =
            if (site in current.protectedVideo) null else current.allowingProtectedVideo(site, day)
    }
}

/** Sites the person chose not to be asked about again. A choice about a reminder, so it isn't behind the PIN. */
internal class ProtectedVideoReminders(private val prefs: android.content.SharedPreferences) {
    private val asked = HashSet<String>()

    /** Once per site while the browser stays open: many players check for support on every page. */
    fun shouldAsk(site: Allowlist.Entry): Boolean {
        val key = Settings.show(site)
        return key !in prefs.getStringSet(KEY, null).orEmpty() && asked.add(key)
    }

    /** The question went away without an answer, because its page did. */
    fun askAgain(site: Allowlist.Entry) { asked -= Settings.show(site) }

    fun silence(site: Allowlist.Entry) {
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, null).orEmpty() + Settings.show(site)).apply()
    }

    fun clear() = prefs.edit().remove(KEY).apply()

    companion object { private const val KEY = "protected-video-silenced" }
}
