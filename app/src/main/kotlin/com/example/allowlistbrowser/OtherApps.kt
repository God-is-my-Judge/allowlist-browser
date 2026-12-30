package com.example.allowlistbrowser

import java.net.URLDecoder

/**
 * Links a page hands to another app on the phone: a phone number, an email address, a text
 * message or a place. A tap opens the phone's own Phone, email, Messages or Maps app with the
 * number, message or place filled in, and nothing is called or sent until the person does it there.
 *
 * Only these. Every other kind of address stays refused like any address off the list. That
 * includes `intent:` links and app-store links, which could open another browser or an app
 * installer: ways around the list.
 *
 * Plain Kotlin, unit-tested.
 */
object OtherApps {

    enum class Kind(private val originalApp: String, private val originalThings: String, private val originalCopy: String) {
        PHONE("phone app", "phone numbers", "Copy number"),
        EMAIL("email app", "email addresses", "Copy email address"),
        MESSAGE("messages app", "text messages", "Copy number"),
        PLACE("maps app", "places", "Copy place");

        val app get() = tr(originalApp)
        val things get() = tr(originalThings)
        val copy get() = tr(originalCopy)
    }

    private val KINDS = mapOf(
        "tel" to Kind.PHONE,
        "mailto" to Kind.EMAIL,
        "sms" to Kind.MESSAGE, "smsto" to Kind.MESSAGE, "mms" to Kind.MESSAGE, "mmsto" to Kind.MESSAGE,
        "geo" to Kind.PLACE,
    )

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

    /** Longer than any real number, address or place: such a link stays refused. */
    private const val MAX_LENGTH = 2000

    /** Schemes of the web and of the engine itself. A link with any other scheme is meant for an app. */
    private val NOT_APPS = setOf(
        "http", "https", "ws", "wss", "ftp", "file", "content", "data", "javascript", "blob",
        "about", "resource", "chrome", "jar", "moz-extension", "view-source",
    )

    /** Why a link for any other app is refused (an `intent:` link, an app store, an app's own scheme). */
    val REFUSED get() = tr("This link is for another app. From this browser, only phone, email, " +
        "text-message and map links open other apps.")

    /** True when [url] is meant for an app other than these: refused, with [REFUSED] as the reason. */
    fun forAnotherApp(url: String): Boolean {
        val scheme = SCHEME.find(url)?.groupValues?.get(1)?.lowercase() ?: return false
        return scheme !in NOT_APPS && scheme !in KINDS
    }

    /** The app [url] is for, or null when it isn't one of these links. */
    fun kind(url: String): Kind? {
        if (url.length > MAX_LENGTH || url.any { it.isISOControl() }) return null
        val scheme = SCHEME.find(url)?.groupValues?.get(1)?.lowercase() ?: return null
        return KINDS[scheme]
    }

    /**
     * What the link is for, to show and to copy: the number, the address or the place, without
     * the scheme or the message, subject or body. Empty when the link names none.
     */
    fun target(url: String): String {
        val kind = kind(url) ?: return ""
        val rest = url.substringAfter(':').removePrefix("//")
        val main = decode(rest.substringBefore('?'))
        val query = rest.substringAfter('?', "")
        return when (kind) {
            // geo:0,0?q=Golden+Gate+Bridge names a place by its words; geo:37.8,-122.5 by where it is.
            Kind.PLACE -> param(query, "q")?.takeIf { it.isNotBlank() }
                ?: main.substringBefore(';').takeUnless { it == "0,0" }.orEmpty()
            Kind.EMAIL -> main.ifBlank { param(query, "to").orEmpty() }
            else -> main
        }.trim()
    }

    private fun param(query: String, name: String): String? = query.split('&')
        .firstOrNull { it.substringBefore('=').equals(name, ignoreCase = true) }
        ?.substringAfter('=', "")?.let { decode(it.replace('+', ' ')) }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }
}
