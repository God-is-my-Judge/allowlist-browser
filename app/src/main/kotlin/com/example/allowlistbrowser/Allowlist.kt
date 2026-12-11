package com.example.allowlistbrowser

import java.net.IDN

/**
 * The part of the app that must not be wrong: deciding whether an address is on the list.
 *
 * Plain Kotlin, no Android imports, so it is unit-tested on the desktop (app/src/test).
 * Immutable, so it is safe to call from WebView's background threads.
 *
 * Rules (from PROJECTS.md):
 *  - only http and https; everything else (file:, content:, intent:, data:, javascript:,
 *    about:, ...) is refused
 *  - matching is on the host name in the address itself; IP addresses are refused
 *  - an entry matches its exact host, or also its subdomains if marked so
 *  - when in doubt, refuse: anything this parser can't read unambiguously is blocked
 */
class Allowlist(entries: Collection<Entry>) {

    /** One line of the list. [subdomains] = "and its subdomains" (www.x.org, en.x.org...). */
    data class Entry(val host: String, val subdomains: Boolean = false) {
        companion object {
            /** "example.org" or "*.example.org" (= with subdomains). Null if not a valid host. */
            fun parse(text: String): Entry? {
                val t = text.trim()
                val sub = t.startsWith("*.")
                val host = normalizeHost(if (sub) t.substring(2) else t) ?: return null
                return Entry(host, sub)
            }
        }
    }

    /** A parsed, normalized address. [url] is rebuilt from the parts: load this, not the input. */
    data class Address(val scheme: String, val host: String, val port: Int?, val rest: String) {
        val url: String get() = "$scheme://$host${port?.let { ":$it" } ?: ""}$rest"
    }

    /** The entries, normalized (lower case, xn-- form). */
    val entries: List<Entry> = entries.map { e ->
        Entry(requireNotNull(normalizeHost(e.host)) { "not a valid host: ${e.host}" }, e.subdomains)
    }
    private val exact = this.entries.mapTo(HashSet()) { it.host }
    private val withSubdomains = this.entries.filter { it.subdomains }.map { ".${it.host}" }

    fun allowsHost(host: String): Boolean {
        val h = normalizeHost(host) ?: return false
        return matchesHost(h)
    }

    private fun matchesHost(host: String) = host in exact || withSubdomains.any { host.endsWith(it) }

    internal fun allows(address: Address) = matchesHost(address.host)

    /** For addresses coming from the WebView (links, redirects, page resources). */
    fun allows(url: String): Boolean {
        val a = parseAddress(url, assumeHttps = false) ?: return false
        return allows(a)
    }

    companion object {
        private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
        private val HOST_CHARS = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)*$")
        private val NUMERIC_LABEL = Regex("^(0x[0-9a-f]*|[0-9]+)$")

        /**
         * Parses what someone typed, or a URL from the WebView. Returns null (= refuse) for
         * anything that isn't a plain http(s) address with a host name.
         * With [assumeHttps], "example.org/page" means "https://example.org/page".
         */
        fun parseAddress(input: String, assumeHttps: Boolean = true): Address? {
            val s = input.trim()
            if (s.isEmpty()) return null
            // Browsers silently drop tabs and newlines anywhere in an address. Refuse instead.
            if (s.any { it.code < 0x20 || it.code == 0x7F }) return null

            val scheme: String
            val rest: String
            val m = SCHEME.find(s)
            if (m != null && s.startsWith("//", m.range.last + 1)) {
                scheme = m.groupValues[1].lowercase()
                if (scheme != "http" && scheme != "https") return null
                rest = s.substring(m.range.last + 3)
            } else {
                // "javascript:...", "data:...", "intent:...", "https:evil.org" have no dot
                // before the colon; "example.org:8080/x" does.
                if (m != null && !m.groupValues[1].contains('.')) return null
                if (!assumeHttps) return null
                scheme = "https"
                rest = s
            }

            val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, end)
            var tail = rest.substring(end)
            // Browsers treat "\" as "/", which is how "good.org\@bad.org" tricks work.
            if (authority.any { it == ' ' || it == '\\' }) return null
            if (authority.contains('@')) return null          // no "user@host" at all
            if (authority.startsWith('[')) return null        // IPv6 literal

            var hostPart = authority
            var port: Int? = null
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                hostPart = authority.substring(0, colon)
                val p = authority.substring(colon + 1)
                if (p.isEmpty() || p.length > 5 || !p.all { it in '0'..'9' }) return null
                port = p.toInt()
                if (port !in 1..65535) return null
                if ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) port = null
            }
            val host = normalizeHost(hostPart) ?: return null
            if (!tail.startsWith('/')) tail = "/$tail"
            return Address(scheme, host, port, tail)
        }

        /**
         * Lower case, one trailing dot removed, international names converted to their
         * xn-- form. Null for IP addresses, percent-escapes, empty labels and the like.
         */
        fun normalizeHost(raw: String): String? {
            var h = raw
            if (h.isEmpty() || h.contains('%')) return null
            if (h.endsWith('.')) h = h.dropLast(1)
            if (h.isEmpty() || h.split('.').any { it.isEmpty() }) return null
            h = try {
                IDN.toASCII(h, IDN.USE_STD3_ASCII_RULES).lowercase()
            } catch (e: IllegalArgumentException) {
                return null
            }
            if (h.length > 253 || !HOST_CHARS.matches(h)) return null
            // A numeric last label makes browsers read the whole thing as an IPv4
            // address (93.184.215.14, 2130706433, 0x7f.1). Hosts on the list are names.
            if (NUMERIC_LABEL.matches(h.substringAfterLast('.'))) return null
            return h
        }
    }
}
