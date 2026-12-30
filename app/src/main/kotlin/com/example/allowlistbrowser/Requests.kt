package com.example.allowlistbrowser

/**
 * A site or page someone asked to have added. It waits in Settings until the PIN approves
 * it (one tap) or turns it down; the person who asked can withdraw it. Plain Kotlin, unit-tested.
 *
 * Saved one per line, like the settings (requests.txt):
 *
 *     site *.example.org
 *     page https://x.bandcamp.com/album/name
 *     with https://x.bandcamp.com/album/name *.bcbits.com    (a host for one page's parts, from "Blocked on this page")
 */
sealed class Request {
    abstract val name: String
    abstract val note: String
    abstract fun encode(): String
    val listKey: String get() = encode().substringAfter(' ')

    data class Site(val entry: Allowlist.Entry) : Request() {
        override val name get() = entry.host
        override val note get() = if (entry.subdomains) tr("and its subdomains") else ""
        override fun encode() = "site " + Settings.show(entry)
    }

    data class Page(val page: Pages.Page) : Request() {
        override val name get() = page.host
        override val note get() = tr("only {0}", page.shown)
        override fun encode() = "page " + page.url
    }

    /** A host for the pictures, scripts or sound of one listed site or page ([owner], as in [Settings.extras]). */
    data class Extra(val owner: String, val entry: Allowlist.Entry) : Request() {
        override val name get() = Settings.show(entry)
        override val note get() = tr("for {0} (pictures, scripts and sound only)", Settings.ownerName(owner))
        override fun encode() = "with " + owner + " " + Settings.show(entry)
    }

    companion object {
        const val MAX = 50

        /**
         * What someone typed: "example.org" (a site, with its subdomains), "*.example.org",
         * or a page's address. A whole-site address ("https://example.org/") is a site.
         */
        fun parse(text: String): Request? {
            val t = text.trim()
            if (t.startsWith("*.")) return Allowlist.Entry.parse(t)?.let { Site(it) }
            Pages.Page.parse(t)?.let { return Page(it) }
            val a = Allowlist.parseAddress(t) ?: return null
            if (a.port != null) return null
            if (Pages.pathOf(a.rest)?.trimEnd('/')?.isEmpty() != true) return null
            return Site(Allowlist.Entry(a.host, subdomains = true))
        }

        fun decode(text: String): List<Request> = text.lines().mapNotNull { raw ->
            val line = raw.trim()
            val value = line.substringAfter(' ', "").trim()
            when (line.substringBefore(' ')) {
                "site" -> Allowlist.Entry.parse(value)?.let { Site(it) }
                "page" -> Pages.Page.parse(value)?.takeIf { it.url == value }?.let { Page(it) }
                "with" -> Allowlist.Entry.parse(value.substringAfter(' ', ""))?.let { Extra(value.substringBefore(' '), it) }
                else -> null
            }
        }.distinct().take(MAX)

        fun encode(list: List<Request>, details: Map<Request, RequestInfo> = emptyMap()) = buildString {
            for (r in list) {
                append(r.encode()).append('\n')
                val note = details[r] ?: continue
                if (note.title.isNotEmpty() || note.reason.isNotEmpty())
                    append("detail ").append(r.encode()).append('\t').append(note.title).append('\t').append(note.reason).append('\n')
            }
        }

        /**
         * Under "Not on the list": the address's host, subdomains too, without "www.". "Ask for
         * host" when [siteOf] is wider, else "Ask for site", since then the host is the whole site.
         */
        fun hostOf(url: String): Site? {
            val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
            if (a.port != null) return null
            return Site(Allowlist.Entry(a.host.removePrefix("www."), subdomains = true))
        }

        /**
         * "Ask for site": the whole site the host belongs to, subdomains too (csbible.com for
         * read.csbible.com). Null when that's the host itself or can't be told safely ([WholeSite]).
         */
        fun siteOf(url: String): Site? {
            val host = hostOf(url)?.entry?.host ?: return null
            val site = WholeSite.of(host) ?: return null
            return if (site != host && host.endsWith(".$site")) Site(Allowlist.Entry(site, subdomains = true)) else null
        }

        /**
         * "Ask for page": that page (and pages under it), or the one item its address picks out
         * (one video at youtube.com/watch?v=…); null for a site's front page, which would be the whole site.
         */
        fun pageOf(url: String): Page? = Pages.Page.parse(url)?.let { Page(it) }

        /**
         * For a page shown inside a page (a video player, a map): that page by its path, since a
         * player's address carries settings that change from visit to visit. What follows "?" is kept
         * only where it names the item (one video at youtube.com/watch?v=…). Its host when it's a
         * front page. Helpers never load embedded pages ([Policy]), so this is what's asked for.
         */
        fun embeddedPageOf(url: String): Request? =
            Pages.Page.parseForBlock(url)?.let { Page(it) } ?: hostOf(url)

        /** Why [r] can't be asked for now, or null if it can. [list] is the list in effect or waiting. */
        fun problem(r: Request, asked: List<Request>, list: Settings?): String? = when {
            list?.explicitlyBlocks(r) == true -> tr("That's on the block list.")
            list?.covers(r) == true -> tr("That's already on the list.")
            r in asked -> tr("You've already asked for that.")
            asked.size >= MAX -> tr("That's a lot of requests. Withdraw some first.")
            else -> null
        }

        /**
         * Hosts approving [r] also lets load, for pictures, scripts and sound only: a Bandcamp site
         * or page brings bcbits.com. Shown with an asterisk where requests are listed.
         */
        fun helpers(r: Request): List<Allowlist.Entry> = when (r) {
            is Site -> Pages.companionsOf(r.entry.host)
            is Page -> Pages.companionsOf(r.page.host)
            is Extra -> emptyList()
        }
    }
}
