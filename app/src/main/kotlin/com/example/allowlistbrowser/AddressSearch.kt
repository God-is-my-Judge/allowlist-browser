package com.example.allowlistbrowser

import java.net.URLEncoder

internal enum class AddressSearch(private val originalLabel: String, private val endpoint: String?) {
    // Listed in this order in Settings; saved by name, so the order can change.
    OFF("Address only", null),
    BRAVE("Brave Search", "https://search.brave.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q="),
    GOOGLE("Google", "https://www.google.com/search?q=");

    val label get() = tr(originalLabel)

    /** Send ordinary text to the chosen provider only when general access is open. */
    fun destination(input: String, generalOpen: Boolean): String {
        if (endpoint == null || !generalOpen) return input
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isISOControl() || it in "/@\\" } ||
            (text.none(Char::isWhitespace) && text.any { it == '.' || it == ':' })
        ) return input
        return endpoint + URLEncoder.encode(text, "UTF-8")
    }

    companion object {
        const val PREF = "address-search"
        fun from(saved: String?) = if (saved == null) BRAVE else entries.firstOrNull { it.name == saved } ?: OFF
    }
}
