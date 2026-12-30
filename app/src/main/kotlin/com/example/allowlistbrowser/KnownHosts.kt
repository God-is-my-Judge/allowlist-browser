package com.example.allowlistbrowser

/**
 * Plain words for hosts that pages commonly load parts from, so "Blocked on this page" can say
 * what each one is and whether a page needs it. A small table inside the app; nothing is looked
 * up online. Plain Kotlin, unit-tested.
 *
 * Unknown hosts get a neutral description: allow them only if the page needs them.
 */
object KnownHosts {

    enum class Kind(val needed: Boolean) {
        MEDIA(true),      // pictures, audio, video files the page shows
        CODE(true),       // shared scripts and styles the page runs on
        FONTS(true),      // lettering; pages usually still work without it
        VIDEO(true),      // embedded video players
        CAPTCHA(true),    // "prove you're not a robot": the CAPTCHA switches in Settings
        PAYMENTS(false),  // not needed just to read or listen
        TRACKER(false),   // analytics and tracking
        ADS(false),       // advertising
        ERRORS(false),    // error reports to the site's developers
        SOCIAL(false),    // like and share buttons, social logins
        CHAT(false),      // chat boxes and support widgets
        UNKNOWN(true),
    }

    data class Info(val label: String, val kind: Kind, val suggest: Allowlist.Entry)

    private class Row(val suffix: String, val label: String, val kind: Kind, val withSubdomains: Boolean)

    private val ROWS = listOf(
        // Media and file delivery
        Row("bcbits.com", "Bandcamp's artwork, audio and scripts", Kind.MEDIA, true),
        Row("cloudfront.net", "Amazon's file delivery: pictures and scripts for many sites", Kind.MEDIA, false),
        Row("akamaized.net", "Akamai's file delivery: pictures, video and scripts", Kind.MEDIA, false),
        Row("akamaihd.net", "Akamai's file delivery: pictures, video and scripts", Kind.MEDIA, false),
        Row("fastly.net", "Fastly's file delivery: pictures and scripts", Kind.MEDIA, false),
        Row("wp.com", "WordPress pictures and scripts", Kind.MEDIA, true),
        Row("squarespace-cdn.com", "Squarespace pictures and files", Kind.MEDIA, true),
        Row("sqspcdn.com", "Squarespace scripts", Kind.MEDIA, true),
        Row("cdn.shopify.com", "Shopify pictures and scripts", Kind.MEDIA, false),
        Row("gravatar.com", "Profile pictures", Kind.MEDIA, true),
        Row("imgur.com", "Pictures hosted on Imgur", Kind.MEDIA, true),
        // Shared code
        Row("cdnjs.cloudflare.com", "Shared code library (scripts and styles)", Kind.CODE, false),
        Row("cdn.jsdelivr.net", "Shared code library (scripts and styles)", Kind.CODE, false),
        Row("unpkg.com", "Shared code library (scripts)", Kind.CODE, false),
        Row("ajax.googleapis.com", "Shared code library, served by Google", Kind.CODE, false),
        Row("code.jquery.com", "The jQuery script library", Kind.CODE, false),
        // Fonts and icons
        Row("fonts.googleapis.com", "Google Fonts: lettering. Pages usually work without it", Kind.FONTS, false),
        Row("fonts.gstatic.com", "Google Fonts: lettering. Pages usually work without it", Kind.FONTS, false),
        Row("use.typekit.net", "Adobe Fonts: lettering", Kind.FONTS, false),
        Row("p.typekit.net", "Adobe Fonts: counts font use", Kind.TRACKER, false),
        Row("fontawesome.com", "Font Awesome icons", Kind.FONTS, true),
        // Video
        Row("youtube.com", "YouTube videos", Kind.VIDEO, true),
        Row("youtube-nocookie.com", "YouTube videos (privacy-enhanced)", Kind.VIDEO, true),
        Row("ytimg.com", "YouTube pictures", Kind.VIDEO, true),
        Row("googlevideo.com", "YouTube video streams", Kind.VIDEO, true),
        Row("vimeo.com", "Vimeo videos", Kind.VIDEO, true),
        Row("vimeocdn.com", "Vimeo video files", Kind.VIDEO, true),
        // CAPTCHA
        Row("challenges.cloudflare.com", "Cloudflare's robot check (Turnstile)", Kind.CAPTCHA, false),
        Row("hcaptcha.com", "hCaptcha's robot check", Kind.CAPTCHA, true),
        Row("recaptcha.net", "Google's robot check (reCAPTCHA)", Kind.CAPTCHA, true),
        // Payments
        Row("stripe.com", "Payments (Stripe)", Kind.PAYMENTS, true),
        Row("stripe.network", "Payments (Stripe)", Kind.PAYMENTS, true),
        Row("paypal.com", "Payments (PayPal)", Kind.PAYMENTS, true),
        Row("paypalobjects.com", "Payments (PayPal)", Kind.PAYMENTS, true),
        // Tracking, ads, error reports, social
        Row("googletagmanager.com", "Google's tracker", Kind.TRACKER, true),
        Row("google-analytics.com", "Google Analytics: tracking", Kind.TRACKER, true),
        Row("analytics.google.com", "Google Analytics: tracking", Kind.TRACKER, false),
        Row("doubleclick.net", "Google's advertising", Kind.ADS, true),
        Row("googlesyndication.com", "Google's advertising", Kind.ADS, true),
        Row("googleadservices.com", "Google's advertising", Kind.ADS, true),
        Row("adservice.google.com", "Google's advertising", Kind.ADS, false),
        Row("amazon-adsystem.com", "Amazon's advertising", Kind.ADS, true),
        Row("adnxs.com", "Advertising", Kind.ADS, true),
        Row("criteo.com", "Advertising", Kind.ADS, true),
        Row("taboola.com", "Advertising", Kind.ADS, true),
        Row("outbrain.com", "Advertising", Kind.ADS, true),
        Row("hotjar.com", "Hotjar: records how you use the page", Kind.TRACKER, true),
        Row("clarity.ms", "Microsoft Clarity: records how you use the page", Kind.TRACKER, true),
        Row("bat.bing.com", "Microsoft's advertising tracker", Kind.TRACKER, false),
        Row("scorecardresearch.com", "Tracking", Kind.TRACKER, true),
        Row("quantserve.com", "Tracking", Kind.TRACKER, true),
        Row("segment.com", "Tracking", Kind.TRACKER, true),
        Row("segment.io", "Tracking", Kind.TRACKER, true),
        Row("mixpanel.com", "Tracking", Kind.TRACKER, true),
        Row("amplitude.com", "Tracking", Kind.TRACKER, true),
        Row("fullstory.com", "Records how you use the page", Kind.TRACKER, true),
        Row("newrelic.com", "Performance tracking", Kind.TRACKER, true),
        Row("nr-data.net", "Performance tracking", Kind.TRACKER, true),
        Row("cloudflareinsights.com", "Cloudflare Web Analytics: tracking", Kind.TRACKER, true),
        Row("matomo.cloud", "Matomo analytics: tracking", Kind.TRACKER, true),
        Row("plausible.io", "Plausible analytics: counts visits", Kind.TRACKER, true),
        Row("intercom.io", "Chat box", Kind.CHAT, true),
        Row("intercomcdn.com", "Chat box", Kind.CHAT, true),
        Row("crisp.chat", "Chat box", Kind.CHAT, true),
        Row("tawk.to", "Chat box", Kind.CHAT, true),
        Row("respond.io", "Chat box", Kind.CHAT, true),
        Row("zdassets.com", "Zendesk chat and help box", Kind.CHAT, true),
        Row("sentry.io", "Error reports to the site's developers", Kind.ERRORS, true),
        Row("sentry-cdn.com", "Error reports to the site's developers", Kind.ERRORS, true),
        Row("facebook.net", "Facebook's tracker and buttons", Kind.SOCIAL, true),
        Row("facebook.com", "Facebook", Kind.SOCIAL, true),
        Row("twitter.com", "X (Twitter) buttons and posts", Kind.SOCIAL, true),
        Row("x.com", "X (Twitter) buttons and posts", Kind.SOCIAL, true),
        Row("tiktok.com", "TikTok", Kind.SOCIAL, true),
        Row("instagram.com", "Instagram", Kind.SOCIAL, true),
    )

    /**
     * Whether [host] only serves parts of other sites' pages (files, fonts, video streams, trackers,
     * ads), never a page someone opens: the address bar doesn't complete to it, even when it's on
     * the list for YouTube's sake (googlevideo.com) and "goo" was meant for something else.
     */
    fun partsOnly(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return PARTS_ONLY.any { h == it || h.endsWith(".$it") }
    }

    private val PARTS_ONLY = setOf(
        "bcbits.com", "cloudfront.net", "akamaized.net", "akamaihd.net", "fastly.net", "wp.com",
        "squarespace-cdn.com", "sqspcdn.com", "cdn.shopify.com", "cdnjs.cloudflare.com", "cdn.jsdelivr.net",
        "googleapis.com", "gstatic.com", "use.typekit.net", "p.typekit.net", "ytimg.com", "googlevideo.com",
        "ggpht.com", "vimeocdn.com", "stripe.network", "paypalobjects.com", "googletagmanager.com",
        "google-analytics.com", "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "amazon-adsystem.com", "adnxs.com", "scorecardresearch.com", "quantserve.com",
        "nr-data.net", "cloudflareinsights.com", "intercomcdn.com", "zdassets.com", "sentry-cdn.com", "facebook.net",
    )

    /** What the host of [url] is; Google's reCAPTCHA lives under /recaptcha/ on a few Google hosts. */
    fun describeUrl(url: String): Info {
        val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return describe(url)
        if (Captcha.RECAPTCHA_PAGES.allows(url)) return Info(tr("Google's robot check (reCAPTCHA)"), Kind.CAPTCHA, Allowlist.Entry(a.host))
        return describe(a.host)
    }

    /** What [host] is, by its longest matching known name. */
    fun describe(host: String): Info {
        val h = host.lowercase().trimEnd('.')
        val row = ROWS.filter { h == it.suffix || h.endsWith("." + it.suffix) }.maxByOrNull { it.suffix.length }
            ?: return Info(tr("Not in the browser's list of known sites. Allow it only if the page needs it."), Kind.UNKNOWN, Allowlist.Entry(h))
        val suggest = if (row.withSubdomains) Allowlist.Entry(row.suffix, true) else Allowlist.Entry(h)
        return Info(tr(row.label), row.kind, suggest)
    }
}
