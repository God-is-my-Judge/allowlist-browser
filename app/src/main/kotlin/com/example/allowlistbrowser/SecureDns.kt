package com.example.allowlistbrowser

/** Fixed resolver endpoints. Never add a provider to page, frame or helper permissions. */
internal enum class SecureDns(private val originalLabel: String, val host: String, val bootstrap: String) {
    SYSTEM("Use phone settings", "", ""),
    CLOUDFLARE("Cloudflare", "cloudflare-dns.com", "1.1.1.1"),
    GOOGLE("Google", "dns.google", "8.8.8.8"),
    QUAD9("Quad9", "dns.quad9.net", "9.9.9.9");

    val label get() = tr(originalLabel)

    val uri get() = "https://$host/dns-query"
    fun prefs(): Map<String, Any> = if (this == SYSTEM) emptyMap() else mapOf(
        "network.trr.mode" to 3, "network.trr.uri" to uri, "network.trr.bootstrapAddress" to bootstrap,
        "network.trr.confirmationNS" to "skip", "network.trr.allow-rfc1918" to false,
    )
    companion object {
        const val KEY = "secure-dns"
        fun from(value: String?) = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}
