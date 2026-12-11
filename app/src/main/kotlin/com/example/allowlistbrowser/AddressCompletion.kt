package com.example.allowlistbrowser

/**
 * Completing the address being typed, as Firefox's address bar does: the rest of an address the
 * phone already knows is filled in after the cursor, selected, so typing on replaces it, Backspace
 * takes it away and Go opens it ([AddressField]). The addresses come from the list, open tabs,
 * bookmarks and, with history on, the sites visited, and only those that open now are offered.
 * Nothing typed is sent anywhere. Settings › Browser › Complete addresses as you type, on unless
 * switched off.
 *
 * It completes to the least that opens: a site rather than a page, and the whole site as well as
 * the host visited, so "you" finds youtube.com when only m.youtube.com was visited (phones are sent
 * there). A page only for a list item whose site doesn't open. Hosts that only serve parts of
 * pages (googlevideo.com, fonts) aren't offered: nobody types them to open a page.
 */
internal object AddressCompletion {
    const val PREF = "complete-addresses"
    private val SCHEMES = listOf("https://", "http://")
    private const val WWW = "www."

    /**
     * The whole address [typed] completes to from [known] (most likely first; hosts such as
     * "example.org", or a host and path such as "m.youtube.com/watch?v=…", without "https://"), or
     * null. Compared from the start, ignoring a typed "https://" or "http://"; "www." only when
     * typed. The host's capitals don't matter, but after its "/" they must match: a page's address
     * can tell them apart, and the list allows /Guide, not /guide. What was typed is kept as typed.
     */
    fun complete(typed: String, known: List<String>): String? {
        if (typed.isEmpty() || typed.any { it.isWhitespace() || it.isISOControl() }) return null
        val scheme = SCHEMES.firstOrNull { typed.startsWith(it, ignoreCase = true) }?.length ?: 0
        val rest = typed.substring(scheme)
        if (rest.isEmpty()) return null
        val www = rest.startsWith(WWW, ignoreCase = true)
        for (address in known) {
            val shown = if (www && !address.startsWith(WWW)) WWW + address else address
            if (shown.length > rest.length && begins(shown, rest)) return typed + shown.substring(rest.length)
        }
        return null
    }

    /** [address] starts with [typed]: its host in any capitals, the rest exactly. */
    private fun begins(address: String, typed: String): Boolean {
        val host = typed.indexOf('/').let { if (it < 0) typed.length else it }
        return address.regionMatches(0, typed, 0, host, ignoreCase = true) &&
            address.regionMatches(host, typed, host, typed.length - host)
    }

    /**
     * [hosts] and [pages] (most likely first, hosts before pages) as [complete] takes them: lower
     * case, without "www." where the address opens without it, each once, and only those [opens]
     * lets open. Each host brings its whole site after it ([WholeSite]: youtube.com after
     * m.youtube.com) when that opens. Hosts that only serve parts of pages are left out
     * ([KnownHosts.partsOnly]). A page ("m.youtube.com/watch?v=…") is for an item on the list
     * whose host isn't.
     */
    fun known(hosts: Sequence<String>, pages: Sequence<String>, opens: (String) -> Boolean): List<String> {
        val seen = LinkedHashSet<String>()
        for (raw in hosts) {
            val host = raw.trim().lowercase().trimEnd('.')
            if (host.isEmpty() || host.any { it == '/' || it.isWhitespace() } || KnownHosts.partsOnly(host)) continue
            val bare = host.removePrefix(WWW)
            when {
                bare.isNotEmpty() && (bare in seen || opens("https://$bare/")) -> seen.add(bare)
                host != bare && opens("https://$host/") -> seen.add(host)
            }
            WholeSite.of(bare)?.takeIf { it != bare && it !in seen && opens("https://$it/") }?.let(seen::add)
        }
        for (raw in pages) {
            val page = raw.trim()
            if (page.isNotEmpty() && page !in seen && opens("https://$page")) seen.add(page)
        }
        return seen.toList()
    }
}
