package com.example.allowlistbrowser

import java.net.URLDecoder

/**
 * Cleaner links. Plain Kotlin, unit-tested.
 *
 * - **Copy clean link** ([clean], [cleaner]): a link without the parts that only tell a site who
 *   shared it, where it was clicked or which campaign led to it (utm_source, fbclid, YouTube's si
 *   and the like), and taken out of the redirect wrappers search engines and social sites put
 *   around links. What's left opens the same page.
 * - **Opening a link** ([forOpening], two Privacy switches): out of a redirect wrapper, and without
 *   the parts that identify the person who clicked or shared it. Campaign tags and referral codes
 *   stay, since they name a campaign or a referrer rather than the person, and a site may use them.
 */
object CleanLink {
    /** The cleaned link when [text] is one web address carrying something to remove; otherwise null. */
    fun cleaner(text: String): String? {
        val link = text.trim()
        if (link.isEmpty() || link.any { it.isWhitespace() } || hostOf(link) == null) return null
        return clean(link).takeIf { it != link }
    }

    /** [link] cleaned for copying; [link] itself when it isn't a web address or has nothing to remove. */
    fun clean(link: String): String {
        val url = unwrapAll(link.trim())
        return if (hostOf(url) == null) link else strip(url, everything = true)
    }

    /**
     * The address to open instead of [url]: out of a redirect wrapper when [skipRedirects], and
     * without identifying parts when [removeTracking]. Null when that changes nothing.
     */
    fun forOpening(url: String, skipRedirects: Boolean, removeTracking: Boolean): String? {
        if (hostOf(url) == null) return null
        var out = if (skipRedirects) unwrapAll(url) else url
        if (removeTracking) out = strip(out, everything = false)
        return out.takeIf { it != url }
    }

    private fun unwrapAll(url: String): String {
        var out = url
        repeat(3) { out = unwrap(out) ?: return out }
        return out
    }

    private fun strip(url: String, everything: Boolean): String {
        val host = hostOf(url) ?: return url
        val fragmentAt = url.indexOf('#').takeIf { it >= 0 } ?: url.length
        val queryAt = url.indexOf('?').takeIf { it in 0 until fragmentAt } ?: fragmentAt
        var base = url.substring(0, queryAt)
        val query = url.substring(queryAt, fragmentAt)
        val fragment = url.substring(fragmentAt)
        val amazon = everything && AMAZON.matches(host)
        if (amazon) base = base.replace(AMAZON_REF, "")
        val params = query.removePrefix("?").split('&').filter { it.isNotEmpty() }
        val kept = params.filter { !tracking(host, amazon, everything, key(it)) }
        if (kept.size == params.size && base.length == queryAt) return url   // nothing removed: exactly as it was
        return base + (if (kept.isEmpty()) "" else kept.joinToString("&", prefix = "?")) + fragment
    }

    /** True if [key] (lower case) in a link on [host] only says who shared it or which campaign led to it. */
    internal fun isTracking(host: String, key: String) = tracking(host, AMAZON.matches(host), everything = true, key)

    private fun tracking(host: String, amazon: Boolean, everything: Boolean, key: String): Boolean {
        fun on(sites: Map<String, Set<String>>) = sites.any { (site, keys) -> (host == site || host.endsWith(".$site")) && key in keys }
        if (key in IDENTIFIERS || on(SITE_IDENTIFIERS)) return true
        return everything && (key in CAMPAIGN || PREFIXES.any { key.startsWith(it) } || on(SITE_CAMPAIGN) ||
            (amazon && key in AMAZON_KEYS))
    }

    /** A redirect wrapper's destination: google.com/url?q=…, l.facebook.com/l.php?u=… and the like. */
    private fun unwrap(url: String): String? {
        val host = hostOf(url) ?: return null
        val path = url.substringAfter("://").substringBefore('#').substringBefore('?')
            .let { p -> p.indexOf('/').let { if (it < 0) "/" else p.substring(it) } }
        val names = when {
            GOOGLE.matches(host) && path == "/url" -> listOf("q", "url")
            host in setOf("l.facebook.com", "lm.facebook.com", "l.messenger.com") && path == "/l.php" -> listOf("u")
            host == "l.instagram.com" && path == "/" -> listOf("u")
            host == "l.threads.com" && path == "/" -> listOf("u")
            host in setOf("youtube.com", "www.youtube.com", "m.youtube.com") && path == "/redirect" -> listOf("q")
            host == "out.reddit.com" -> listOf("url")
            host == "duckduckgo.com" && path == "/l/" -> listOf("uddg")
            host == "slack-redir.net" && path == "/link" -> listOf("url")
            else -> return null
        }
        val params = url.substringBefore('#').substringAfter('?', "").split('&')
        for (name in names) {
            val value = params.firstOrNull { key(it) == name }?.substringAfter('=', "") ?: continue
            val target = decode(value) ?: continue
            if (hostOf(target) != null) return target
        }
        return null
    }

    /** The lower-case host of an http or https address, or null. */
    private fun hostOf(url: String): String? =
        WEB.find(url)?.groupValues?.get(1)?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun key(param: String) = (decode(param.substringBefore('=')) ?: param.substringBefore('=')).lowercase()

    private fun decode(s: String): String? = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrNull()

    private val WEB = Regex("^https?://(?:[^/?#@]*@)?([^/?#:]+)", RegexOption.IGNORE_CASE)
    private val GOOGLE = Regex("^(?:www\\.)?google\\.[a-z.]+$")
    private val AMAZON = Regex("^(?:[a-z0-9-]+\\.)*amazon\\.[a-z.]+$")
    private val AMAZON_REF = Regex("/ref=[^/]*$")

    /** Anywhere: the ids ad, email and social networks add to tell who clicked. */
    private val IDENTIFIERS = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid",
        "li_fat_id", "igshid", "igsh", "mibextid", "srsltid", "epik", "_ga", "_gl", "mc_cid", "mc_eid",
        "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsctatracking", "oly_anon_id",
        "oly_enc_id", "rb_clickid", "s_cid", "vero_conv", "vero_id", "wickedid", "_openstat",
        "ml_subscriber", "ml_subscriber_hash", "ref_src", "ref_url",
    )

    /** On these sites, the ids for who shared a link. */
    private val SITE_IDENTIFIERS = mapOf(
        "youtube.com" to setOf("si"),
        "youtu.be" to setOf("si"),
        "spotify.com" to setOf("si"),
        "x.com" to setOf("s", "t"),
        "twitter.com" to setOf("s", "t"),
        "reddit.com" to setOf("share_id", "rdt"),
        "tiktok.com" to setOf("_r", "_t", "is_from_webapp", "sender_device", "is_copy_url", "web_id"),
        "linkedin.com" to setOf("trk", "trackingid", "lipi", "lici", "refid"),
    )

    /** Copying only: campaign tags and the like. An email's unsubscribe page may need mkt_tok, so it stays when opening. */
    private val CAMPAIGN = setOf("mkt_tok")
    private val PREFIXES = listOf("utm_", "pk_", "mtm_", "hsa_", "oft_", "pf_rd_", "pd_rd_")
    private val SITE_CAMPAIGN = mapOf(
        "youtube.com" to setOf("feature", "pp"),
        "youtu.be" to setOf("feature"),
        "facebook.com" to setOf("rdid", "share_url"),
    )
    private val AMAZON_KEYS = setOf(
        "ref", "ref_", "qid", "sr", "crid", "sprefix", "keywords", "content-id", "dib", "dib_tag",
        "linkcode", "linkid", "tag", "_encoding",
    )
}
