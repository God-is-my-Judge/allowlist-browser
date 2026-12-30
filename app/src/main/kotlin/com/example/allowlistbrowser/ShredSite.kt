package com.example.allowlistbrowser

/** Keep a single shared-hosting tenant narrow and use label boundaries for related tabs. */
internal data class ShredSite(val host: String, val subdomains: Boolean) {
    val scope get() = if (subdomains) tr("{0} and its subdomains", host) else host

    fun contains(url: String?): Boolean {
        val candidate = url?.let { Allowlist.parseAddress(it, false)?.host } ?: return false
        return candidate == host || (subdomains && candidate.endsWith(".$host"))
    }

    companion object {
        fun forUrl(url: String): ShredSite? {
            val host = Allowlist.parseAddress(url, false)?.host ?: return null
            val site = WholeSite.of(host)
            return ShredSite(site ?: host, site != null)
        }
    }
}
