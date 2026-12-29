package com.example.allowlistbrowser

/**
 * Single pages allowed without the rest of their site, such as one album on
 * sovereigngracemusic.bandcamp.com and nothing else there. Plain Kotlin, unit-tested.
 *
 *  - an entry is a host plus a path; an address matches when its host is the same and its
 *    path is the entry's path or one below it ("/album/x" matches "/album/x", "/album/x/" and
 *    "/album/x?from=y", not "/album/xyz" or "/album/other")
 *  - or a host, a path and what follows "?", for one item a site picks out that way, such as one
 *    video at youtube.com/watch?v=…: then the path must be the same, and the address must carry
 *    each of the entry's values, once ("/watch?v=a" matches "/watch?v=a&t=30", not "/watch?v=b"
 *    or "/watch?v=a&v=b"). Parts that only say where a link came from are left out ([Page.parse]).
 *  - the page's own pictures, scripts and data come from its host, so that host is allowed
 *    for parts (see [Policy]); pages elsewhere on it still aren't
 *  - paths that could mean something else once a server reads them ("..", "%2e", "%2f",
 *    a backslash) never match: refuse when in doubt
 */
class Pages(entries: Collection<Page>) {

    data class Page(val host: String, val path: String, val query: String = "") {
        /** How it's saved and shown: an https address. */
        val url: String get() = "https://$host$shown"

        /** After the host: "/album/x", or "/watch?v=…" for one item. */
        val shown: String get() = if (query.isEmpty()) path else "$path?$query"

        /** The values an address must carry ([query], read); empty for a path entry. */
        internal val params: List<Pair<String, String>> by lazy { paramsOf(query).orEmpty() }

        companion object {
            /** A page from what someone typed or pasted, or null if it isn't one (or is a whole site). */
            fun parse(text: String): Page? {
                val a = Allowlist.parseAddress(text) ?: return null
                if (a.port != null) return null
                val raw = pathOf(a.rest) ?: return null
                val query = itemQuery(a.host, raw, a.rest) ?: return null
                val path = raw.trimEnd('/').ifEmpty {
                    if (query.isEmpty()) return null     // the whole site: that's a "site" entry
                    "/"                                  // one item picked out on the front page (?p=12)
                }
                return Page(a.host, path, query)
            }

            /**
             * The page to block for what someone typed: as [parse], but keeping the query only where
             * it's known to name the item (one YouTube video). Elsewhere the block covers the page
             * whatever follows "?", since a part that only says where a link was found would leave the
             * page itself open. Null when that leaves a site's front page.
             */
            fun parseForBlock(text: String): Page? {
                val p = parse(text) ?: return null
                if (p.query.isEmpty() || keepOnly(p.host, p.path) != null) return p
                return if (p.path == "/") null else p.copy(query = "")
            }

            /** A current page can be the homepage itself. Never promote it to a whole site. */
            fun currentForBlock(url: String): Page? {
                val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
                if (a.port != null) return null
                val path = pathOf(a.rest) ?: return null
                if (path.trimEnd('/').isEmpty()) return Page(a.host, "/")
                if (normalizedRestrictionPath(path).isNullOrEmpty()) return null
                return parseForBlock(url)
            }

            /** Also accepts a saved homepage block, which is never an allowlist entry. */
            internal fun readBlock(url: String): Page? =
                (parse(url) ?: currentForBlock(url))?.takeIf { it.url == url }
        }
    }

    val entries: List<Page> = entries.distinct()
    private val byHost = this.entries.groupBy { it.host }
    private val restrictedPaths by lazy {
        this.entries.groupBy { SamePage.host(it.host) }
            .mapValues { (_, pages) -> pages.map { normalizedRestrictionPath(it.path)?.let(SamePage::path) to it } }
    }
    /** The YouTube videos these entries name, whichever of their addresses was written down. */
    private val restrictedVideos by lazy { this.entries.mapNotNullTo(mutableSetOf(), ::videoOf) }

    fun allows(url: String): Boolean {
        val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return false
        return allows(a)
    }

    internal fun allows(a: Allowlist.Address): Boolean {
        if (a.port != null) return false
        val candidates = byHost[a.host] ?: return false
        val path = pathOf(a.rest) ?: return false
        return candidates.any { p ->
            if (p.query.isEmpty()) path == p.path || path.startsWith(p.path + "/")
            else path.trimEnd('/').ifEmpty { "/" } == p.path && carries(a.rest, p.params)
        }
    }

    /**
     * Deny matching paths across ports and spellings that common servers treat as equivalent, and at
     * the page's other addresses ([SamePage]).
     */
    internal fun restricts(a: Allowlist.Address): Boolean {
        val given by lazy { paramsOf(queryPart(a.rest)) }
        val written = a.rest.substringBefore('?').substringBefore('#')
        if (restrictedVideos.isNotEmpty() && SamePage.isYouTube(a.host)) {
            val path = normalizedRestrictionPath(written) ?: return true
            if (SamePage.videos(a.host, path, given.orEmpty()).any { it in restrictedVideos }) return true
        }
        val paths = restrictedPaths[SamePage.host(a.host)] ?: return false
        val path = normalizedRestrictionPath(written)?.let(SamePage::path) ?: return true
        // One item blocked: its values anywhere in the address, or an address that can't be read, is it.
        return paths.any { (it, page) ->
            if (it == null) return@any true
            // A video in the path is matched by its ID above: another one's can differ by capitals alone.
            if (page.query.isEmpty() && videoOf(page) != null) return@any false
            if (page.path == "/" && page.query.isEmpty()) return@any path.isEmpty()
            if (page.query.isEmpty()) return@any path == it || path.startsWith("$it/")
            path.ifEmpty { "/" } == it.ifEmpty { "/" } && given.let { g -> g == null || page.params.all { p -> p in g } }
        }
    }

    /**
     * Hosts the listed pages' sites keep their pictures, scripts and sound on, allowed for those
     * parts only, never as pages. A Bandcamp album needs bcbits.com for its artwork and audio.
     */
    fun companions(): List<Allowlist.Entry> = entries.flatMap { companionsOf(it.host) }.distinct()

    /** Single paths on another host the listed pages' sites run, for parts only ([companionPagesOf]). */
    fun companionPages(): List<Page> = entries.flatMap { companionPagesOf(it.host) }.distinct()

    /** True if some page on the list is on [host] (its parts may load). */
    fun hasHost(host: String): Boolean {
        val h = Allowlist.normalizeHost(host) ?: return false
        return h in byHost
    }

    internal fun hasHost(a: Allowlist.Address) = a.host in byHost

    companion object {
        /**
         * The address's values the page entry keeps: [rest]'s query without what CleanLink takes out of
         * a link (who shared it, which campaign) and without a few sites' notes of where it was found,
         * such as YouTube's start time. "" when nothing's left; null when the query can't be read.
         */
        internal fun itemQuery(host: String, path: String, rest: String): String? {
            val raw = queryPart(rest).split('&').filter { it.isNotEmpty() }
            val read = paramsOf(raw.joinToString("&")) ?: return null
            val keepOnly = keepOnly(host, path)
            return raw.filterIndexed { i, _ ->
                val key = read[i].first.lowercase()
                if (keepOnly != null) key in keepOnly
                else !CleanLink.isTracking(host, key) && !NOT_THE_ITEM.any { (site, keys) ->
                    (host == site || host.endsWith(".$site")) && keys.any { k -> if (k.endsWith('*')) key.startsWith(k.dropLast(1)) else key == k }
                }
            }.joinToString("&")
        }

        /** The one YouTube video [page] names, or null: a channel, a playlist, a page elsewhere. */
        internal fun videoOf(page: Page): String? = normalizedRestrictionPath(page.path)
            ?.let { SamePage.videos(page.host, it, page.params) }?.singleOrNull()

        private fun keepOnly(host: String, path: String) = KEEP_ONLY.entries
            .firstOrNull { (site, _) -> (host == site.first || host.endsWith("." + site.first)) && path.trimEnd('/') == site.second }?.value

        /** Where an address only says one thing: YouTube's watch page is the video named by v. */
        private val KEEP_ONLY = mapOf(("youtube.com" to "/watch") to setOf("v"))

        /** On these sites, values that say how a link was found rather than which page it is. */
        private val NOT_THE_ITEM = mapOf(
            "bandcamp.com" to listOf("from", "label", "tab", "search_*"),
            "youtube.com" to listOf("t", "start", "index", "ab_channel"),
            "youtu.be" to listOf("t", "start"),
        )

        private fun queryPart(rest: String) = rest.substringBefore('#').substringAfter('?', "")

        /** The name and value of each part of [query], decoded; null if any can't be. */
        private fun paramsOf(query: String): List<Pair<String, String>>? =
            query.split('&').filter { it.isNotEmpty() }.map { part ->
                val name = decode(part.substringBefore('=')) ?: return null
                val value = decode(part.substringAfter('=', "")) ?: return null
                name to value
            }

        private fun decode(s: String): String? = try {
            java.net.URLDecoder.decode(s, "UTF-8").takeUnless { d -> d.any { it == '\uFFFD' || it.isISOControl() } }
        } catch (_: IllegalArgumentException) { null }

        /** Each of [need] in [rest]'s query, and no other value under its name: a server could read either. */
        private fun carries(rest: String, need: List<Pair<String, String>>): Boolean {
            val given = paramsOf(queryPart(rest)) ?: return false
            return need.all { (name, value) ->
                val values = given.filter { it.first == name }.map { it.second }
                values.isNotEmpty() && values.all { it == value }
            }
        }

        private val UNSAFE = Regex("%2e|%2f|%5c", RegexOption.IGNORE_CASE)
        private val REPEATED_SLASH = Regex("/+")

        /** Null means the server could read this path in a way we cannot predict. */
        private fun normalizedRestrictionPath(path: String): String? {
            val decoded = try {
                java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (decoded.any { it == '%' || it == '\\' || it == '\uFFFD' || it.isISOControl() }) return null
            val normalized = decoded.split('/').joinToString("/") { it.substringBefore(';') }
            if (normalized.split('/').any { it == "." || it == ".." }) return null
            return normalized.replace(REPEATED_SLASH, "/").trimEnd('/')
        }

        /** Where YouTube streams its videos from. Without it a video on an approved page only spins. */
        internal val YOUTUBE_VIDEO = Allowlist.Entry("googlevideo.com", subdomains = true)

        /** Sites whose pages load their parts from another host of the same company. */
        private val COMPANIONS = mapOf(
            "bandcamp.com" to listOf(Allowlist.Entry("bcbits.com", subdomains = true)),
            "youtube.com" to listOf(YOUTUBE_VIDEO),
        )

        /**
         * Paths on other hosts that a site's pages run, allowed as parts only, never as pages, and not
         * the rest of those hosts. YouTube's player loads Google's check that a person, not a program,
         * is watching from www.google.com/js/th/; refused, it stopped each video after about a minute
         * with "Something went wrong. Refresh or try again later." Its buttons' icons (play, full
         * screen, a pop-up's close) come from Google's icon service and YouTube's image folder on
         * gstatic.com; refused, the buttons were there but blank. A video embedded in another site makes
         * that check at jnn-pa.googleapis.com instead; refused, it stopped after 45 seconds.
         */
        private val COMPANION_PAGES = mapOf(
            "youtube.com" to listOf(
                Page("www.google.com", "/js/th"),
                Page("jnn-pa.googleapis.com", "/\$rpc/google.internal.waa.v1.Waa"),
                Page("fonts.gstatic.com", "/s/i"),
                Page("www.gstatic.com", "/youtube/img"),
            ),
        )

        /** The companion paths for a page on [host] (empty for most sites). */
        fun companionPagesOf(host: String): List<Page> =
            COMPANION_PAGES.filterKeys { host == it || host.endsWith(".$it") }.values.flatten()

        /** The companion paths for whole sites on the list. */
        fun companionPagesOfSites(sites: Collection<Allowlist.Entry>): List<Page> =
            sites.flatMap { companionPagesOf(it.host) }.distinct()

        /** The companion hosts for a page on [host] (empty for most sites). */
        fun companionsOf(host: String): List<Allowlist.Entry> =
            COMPANIONS.filterKeys { host == it || host.endsWith(".$it") }.values.flatten()

        /** The companion hosts for whole sites on the list: a listed Bandcamp site needs bcbits.com too. */
        fun companionsOfSites(sites: Collection<Allowlist.Entry>): List<Allowlist.Entry> =
            sites.flatMap { companionsOf(it.host) }.distinct()

        /** The path part of "/path?query#fragment", or null if it's one that could be read two ways. */
        fun pathOf(rest: String): String? {
            val end = rest.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
            val path = rest.substring(0, end).ifEmpty { "/" }
            if (!path.startsWith('/') || path.contains('\\') || UNSAFE.containsMatchIn(path)) return null
            if (path.split('/').any { it == "." || it == ".." }) return null
            return path
        }
    }
}
