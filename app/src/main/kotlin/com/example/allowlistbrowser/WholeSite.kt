package com.example.allowlistbrowser

/**
 * The whole site a host belongs to, for "Ask for site": csbible.com for read.csbible.com.
 *
 * The exact answer needs the public suffix list, which this app doesn't carry, so this is a careful
 * approximation that errs narrow. When it can't tell, it answers null and only the host is offered.
 * It must never offer something wider than one organisation's site, such as all of co.uk or all of
 * github.io:
 *  - Generic endings (.com, .org, .app...): the last two labels, unless the second-to-last is
 *    one or two letters (uk.com and the like are sold as endings of their own).
 *  - Country endings: three labels under a second level such as co.uk, com.au or on.ca; two
 *    labels where names are registered directly (.de, .io...); for other countries, null.
 *  - Shared hosting, where each subdomain is someone else's site (github.io, blogspot.com,
 *    bandcamp.com...): null, since there the host already is the whole site.
 *  - IP addresses and one-label hosts: null.
 * Plain Kotlin, unit-tested.
 */
object WholeSite {
    fun of(host: String): String? {
        val h = host.lowercase().trimEnd('.')
        if (h.startsWith("[") || h.all { it.isDigit() || it == '.' }) return null
        val labels = h.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return null
        val tld = labels.last()
        val second = labels[labels.size - 2]
        val take = when {
            tld.length > 2 -> if (second.length <= 2) return null else 2
            second.length <= 2 || second in SECOND_LEVEL -> 3
            tld in DIRECT -> 2
            else -> return null
        }
        if (labels.size < take) return null
        val site = labels.takeLast(take).joinToString(".")
        return site.takeUnless { it in SHARED || "blogspot" in labels }
    }

    /** Second levels under a country ending, below which names are registered (bbc.co.uk). */
    private val SECOND_LEVEL = setOf(
        "ac", "co", "com", "edu", "gov", "govt", "gob", "gouv", "mil", "net", "org", "or", "ne", "go",
        "nic", "sch", "ltd", "plc", "nhs", "nom", "info", "biz", "int", "res", "mod", "police", "web",
        "firm", "gen", "ind", "mus", "k12", "med", "law", "art", "pro", "tur", "blog",
    )

    /** Country endings where names are registered directly under the country (example.de). */
    private val DIRECT = setOf(
        "ag", "ai", "at", "au", "be", "ca", "cc", "ch", "co", "cz", "de", "dk", "es", "eu", "fi", "fm",
        "fr", "gg", "ie", "in", "io", "is", "it", "la", "li", "lu", "ly", "me", "nl", "no", "nz", "pl",
        "pt", "se", "sh", "sk", "so", "to", "tv", "uk", "us", "vc", "ws",
    )

    /** Hosting where each subdomain is a different person's or company's site. */
    private val SHARED = setOf(
        "amazonaws.com", "appspot.com", "azurewebsites.net", "bandcamp.com", "carrd.co", "cloudfront.net",
        "firebaseapp.com", "fly.dev", "ghost.io", "github.io", "githubusercontent.com", "gitlab.io",
        "glitch.me", "googleusercontent.com", "herokuapp.com", "medium.com", "myshopify.com",
        "neocities.org", "netlify.app", "notion.site", "onrender.com", "pages.dev", "readthedocs.io",
        "repl.co", "replit.app", "sharepoint.com", "squarespace.com", "substack.com", "surge.sh",
        "tumblr.com", "vercel.app", "web.app", "webflow.io", "weebly.com", "wixsite.com",
        "wordpress.com", "workers.dev",
    )
}
