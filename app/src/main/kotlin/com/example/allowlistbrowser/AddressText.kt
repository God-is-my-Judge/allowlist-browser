package com.example.allowlistbrowser

/**
 * How the address bar shows an address too long to fit, even in its smaller font: the clean link
 * (the site and the page, without "https://" and "www."), with "…" for the middle of the path, and a
 * second "…" when more follows the clean link (a ?search or #part). For example
 * "sovereigngracemusic.bandcamp.com/…/prayers-of-the-saints-live…". The site's own name is the
 * last thing to be cut, and then from the front, so its ".com" end still shows.
 *
 * Only for showing: tapping the bar puts the full address back to copy or edit.
 * Plain Kotlin, unit-tested; [fits] measures a candidate in the bar's font.
 */
object AddressText {

    private const val CUT = "…"
    private val WEB = Regex("^(https?)://([^/?#]*)([^?#]*)(.*)$", RegexOption.IGNORE_CASE)

    /** A tab label only. Keep the original address for opening and copying. */
    fun tabPreview(url: String): String {
        val match = WEB.matchEntire(url) ?: return url
        val (_, host, path, more) = match.destructured
        val page = path.trimEnd('/')
        val shortened = page.removeSuffix(".cfm")
        val site = host.removePrefix("www.")
        return site + shortened + if (more.length > 1 || page != shortened) CUT else ""
    }

    fun shorten(url: String, fits: (String) -> Boolean): String {
        if (fits(url)) return url
        val m = WEB.matchEntire(url) ?: return cutEnd(url, fits)
        val (scheme, host, path, more) = m.destructured
        val site = (if (scheme.equals("http", true)) "http://" else "") + host.lowercase().removePrefix("www.")
        val page = path.trimEnd('/')
        val parts = page.split('/').filter { it.isNotEmpty() }
        val after = if (more.length > 1) CUT else ""   // a bare "?" or "#" isn't more

        // 1. The whole clean link.
        val clean = if (page.isEmpty()) site + (if (after.isEmpty()) "" else "/$CUT") else site + page + after
        if (fits(clean)) return clean
        if (parts.isEmpty()) return cutStart(clean, fits)
        // 2. The site and the page name, the path between them as "…".
        val between = if (parts.size > 1) "/$CUT/" else "/"
        val named = site + between + parts.last() + after
        if (parts.size > 1 && fits(named)) return named
        // 3. The page name cut short (one "…" covers it and anything after).
        val name = parts.last()
        for (n in name.length - 1 downTo 1) {
            val s = site + between + name.take(n) + CUT
            if (fits(s)) return s
        }
        // 4. Just the site, then the site cut from the front.
        return cutStart("$site/$CUT", fits)
    }

    /** The longest start of [s] that fits, ending in "…". */
    private fun cutEnd(s: String, fits: (String) -> Boolean): String {
        for (n in s.length - 1 downTo 1) if (fits(s.take(n) + CUT)) return s.take(n) + CUT
        return CUT
    }

    /** [s] if it fits, else the longest end of it that fits, starting with "…" (keeps the ".com/…"). */
    private fun cutStart(s: String, fits: (String) -> Boolean): String {
        if (fits(s)) return s
        // Keep the red scheme on long subdomains when there is room for a recognizable host.
        // In a very narrow bar the warning icon stays, and the host gets the available space.
        val rest = s.removePrefix("http://")
        var prefix = CUT
        if (rest != s) {
            val host = rest.substringBefore('/').substringBefore(':')
            val site = WholeSite.of(host)
            if (site != null && host.endsWith(".$site") && fits("http://$CUT$site" + rest.drop(host.length))) {
                prefix = "http://$CUT"
            } else if (fits(rest)) return rest
        }
        for (n in rest.length - 1 downTo 1) {
            val candidate = prefix + rest.takeLast(n)
            if (fits(candidate)) return candidate
        }
        return CUT
    }
}
