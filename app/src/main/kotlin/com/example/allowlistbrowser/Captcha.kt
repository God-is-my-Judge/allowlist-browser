package com.example.allowlistbrowser

/**
 * "Prove you're not a robot" checks some sites need before you can sign in or send a form. Each
 * provider is a separate switch in Settings (PIN), off by default. A switch lets only that check
 * load, as part of a listed page, never as a page of its own. Plain Kotlin, unit-tested.
 */
enum class Captcha(val key: String, val label: String, val company: String) {
    TURNSTILE("turnstile", "Cloudflare Turnstile", "Cloudflare"),
    HCAPTCHA("hcaptcha", "hCaptcha", "hCaptcha (Intuitive Machines)"),
    RECAPTCHA("recaptcha", "Google reCAPTCHA", "Google");

    /** Whether [url] is part of this check. */
    fun allows(url: String): Boolean = when (this) {
        TURNSTILE -> Allowlist(listOf(Allowlist.Entry("challenges.cloudflare.com"))).allows(url)
        HCAPTCHA -> Allowlist(listOf(Allowlist.Entry("hcaptcha.com", true))).allows(url)
        RECAPTCHA -> RECAPTCHA_PAGES.allows(url)
    }

    /** The hosts the engine may connect to for this check (for the proxy script). */
    val hosts: List<Allowlist.Entry> get() = when (this) {
        TURNSTILE -> listOf(Allowlist.Entry("challenges.cloudflare.com"))
        HCAPTCHA -> listOf(Allowlist.Entry("hcaptcha.com", true))
        RECAPTCHA -> RECAPTCHA_PAGES.entries.map { Allowlist.Entry(it.host) }.distinct()
    }

    companion object {
        /** reCAPTCHA only: /recaptcha/ on Google's hosts, not the rest of google.com. */
        val RECAPTCHA_PAGES = Pages(listOf("www.google.com", "www.gstatic.com", "www.recaptcha.net", "recaptcha.net")
            .map { Pages.Page(it, "/recaptcha") })

        fun of(key: String): Captcha? = values().firstOrNull { it.key == key }
    }
}
