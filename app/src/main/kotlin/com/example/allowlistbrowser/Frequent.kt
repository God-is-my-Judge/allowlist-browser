package com.example.allowlistbrowser

/**
 * The new-tab page's Frequent section: the sites someone comes back to, each named for the site
 * and opening its front page; where the list opens only some of a site's pages, the page visited
 * most there, under its own title. Plain Kotlin, unit-tested. Recorded only while history is
 * saved, and cleared with it.
 *
 * A site's score counts the days it was visited in the last four weeks ([WINDOW]), recent days
 * weighing more (a day four weeks ago counts a quarter of today): something played once a day
 * rises to the top, and a single day of many visits fades within a couple of weeks. The number
 * of visits only breaks ties, then the latest visit. Each site keeps its [PAGES] most recently
 * visited pages with their counts, so a page used often stays and one visited once falls off.
 *
 * Saved one site per line, its pages on the lines after it:
 * "site <host> <last day> <days> <visits> <last ms>" and "page <count> <last ms> <url>\t<title>".
 * Days are counted from 1970 in the phone's time zone; <days> has bit n set for a visit n days
 * before <last day>. A site taken off the section ([hide]) is a line "hide <host>": its visits are
 * still counted, so Undo puts it back where it was, and it stays off until history is cleared.
 */
data class Frequent(val sites: Map<String, Site> = emptyMap(), val hidden: List<String> = emptyList()) {

    data class Page(val url: String, val title: String, val count: Int, val last: Long)
    data class Site(val lastDay: Long, val days: Int, val visits: Int, val last: Long, val pages: List<Page>)

    /** One line on the new-tab page: the site, and the page it opens. */
    data class Item(val host: String, val url: String, val title: String)

    /** A visit to [url] (titled [title]) on [day], at [now]. */
    fun visit(url: String, title: String, day: Long, now: Long): Frequent {
        val host = host(url) ?: return this
        val old = sites[host]
        val days = when {
            old == null -> 1
            day >= old.lastDay -> shifted(old.days, day - old.lastDay) or 1
            old.lastDay - day < WINDOW -> old.days or (1 shl (old.lastDay - day).toInt())   // the clock went back
            else -> old.days
        }
        val pages = old?.pages.orEmpty()
        val page = pages.firstOrNull { it.url == url }
        val visited = Page(url, clean(title).ifBlank { page?.title.orEmpty() }, (page?.count ?: 0) + 1, now)
        val site = Site(maxOf(day, old?.lastDay ?: day), days, (old?.visits ?: 0) + 1, now,
            (listOf(visited) + pages.filterNot { it.url == url }).take(PAGES))
        return copy(sites = sites + (host to site)).trimmed()
    }

    /** [url]'s page now has the title [title] (a page that changed its title after arriving). */
    fun retitle(url: String, title: String): Frequent {
        val host = host(url) ?: return this
        val site = sites[host] ?: return this
        val name = clean(title).takeIf { it.isNotBlank() } ?: return this
        if (site.pages.none { it.url == url && it.title != name }) return this
        return copy(sites = sites + (host to site.copy(pages = site.pages.map { if (it.url == url) it.copy(title = name) else it })))
    }

    /** [host] off the section, until history is cleared or [unhide]; the latest [MAX_HIDDEN] are kept. */
    fun hide(host: String): Frequent = copy(hidden = (hidden - host + host).takeLast(MAX_HIDDEN))

    /** [host] back in the section (Undo). */
    fun unhide(host: String): Frequent = copy(hidden = hidden - host)

    /** How much [host] has been come back to, as of [today]: 0 when not in the last four weeks. */
    fun score(host: String, today: Long): Double {
        val site = sites[host] ?: return 0.0
        val offset = (today - site.lastDay).coerceAtLeast(0)
        var score = 0.0
        for (n in 0 until WINDOW) {
            if (site.days and (1 shl n) == 0) continue
            val age = offset + n
            if (age < WINDOW) score += 1.0 - 0.75 * age / WINDOW
        }
        return score
    }

    /**
     * Up to [limit] sites, most come back to first. Each opens its front page, named for the site
     * ([name]), when [allowed] lets that open; otherwise the page visited most that it lets open,
     * under that page's title (a site with neither is left out). A row named for a video someone
     * watched most hid YouTube: it's a site, so it opens and reads as one.
     */
    fun top(today: Long, limit: Int = 10, allowed: (String) -> Boolean = { true }): List<Item> =
        sites.entries.asSequence()
            .filter { it.key !in hidden }
            .map { (host, site) -> Triple(host, site, score(host, today)) }
            .filter { it.third > 0 }
            .sortedWith(compareByDescending<Triple<String, Site, Double>> { it.third }
                .thenByDescending { it.second.visits }.thenByDescending { it.second.last })
            .mapNotNull { (host, site, _) ->
                site.pages.firstOrNull()?.url?.let(::frontPage)?.takeIf(allowed)?.let { front -> Item(host, front, name(site.pages, front)) }
                    ?: site.pages.filter { allowed(it.url) }.maxWithOrNull(compareBy<Page> { it.count }.thenBy { it.last })
                        ?.let { Item(host, it.url, it.title) }
            }
            .take(limit).toList()

    fun encode(): String = buildString {
        for ((host, s) in sites) {
            append("site ").append(host).append(' ').append(s.lastDay).append(' ').append(s.days).append(' ')
                .append(s.visits).append(' ').append(s.last).append('\n')
            for (p in s.pages) append("page ").append(p.count).append(' ').append(p.last).append(' ')
                .append(p.url).append('\t').append(p.title).append('\n')
        }
        for (host in hidden) append("hide ").append(host).append('\n')
    }

    /** Keeps the [MAX_SITES] visited most recently. */
    private fun trimmed(): Frequent =
        if (sites.size <= MAX_SITES) this
        else copy(sites = sites.entries.sortedByDescending { it.value.last }.take(MAX_SITES).associate { it.key to it.value })

    companion object {
        const val WINDOW = 28
        const val PAGES = 8
        const val MAX_SITES = 40
        const val MAX_HIDDEN = 100
        private const val MASK = (1 shl WINDOW) - 1

        private fun shifted(days: Int, by: Long) = if (by >= WINDOW) 0 else (days shl by.toInt()) and MASK

        private fun clean(text: String) = text.replace(Regex("[\\t\\r\\n]+"), " ").trim()

        /** The front page of the site [url] is on, as it was visited: "https://m.youtube.com/" for a video there. */
        fun frontPage(url: String): String? = try {
            val u = java.net.URI(url)
            val scheme = u.scheme?.lowercase()?.takeIf { it == "https" || it == "http" }
            val host = u.host?.lowercase()?.takeIf { it.isNotEmpty() }
            if (scheme == null || host == null) null else "$scheme://$host${if (u.port >= 0) ":${u.port}" else ""}/"
        } catch (e: Exception) { null }

        // " - ", " | ", " · " and the like, between a page's own name and its site's.
        private val SEPARATOR = Regex("\\s+[-\u2013\u2014|\u00b7\u2022]\\s+")

        /**
         * What a site calls itself: the end its pages' titles share ("… - YouTube", and the front
         * page's own "YouTube") when two or more differing titles share it; otherwise the title of
         * [front], if it was visited; otherwise "" (the row shows the host).
         */
        fun name(pages: List<Page>, front: String): String {
            val titles = pages.map { it.title.trim() }.filter { it.isNotEmpty() }.distinct()
            titles.map { it.split(SEPARATOR).last().trim() }.filter { it.isNotEmpty() }
                .groupingBy { it }.eachCount().filter { it.value >= 2 }
                .maxByOrNull { it.value }?.let { return it.key }
            return pages.firstOrNull { it.url == front }?.title?.trim().orEmpty()
        }

        /** The site a page belongs to, without a leading "www.". */
        fun host(url: String): String? = try {
            java.net.URI(url).takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) }
                ?.host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }

        /** Unreadable lines are skipped: a damaged file only costs the section's order. */
        fun decode(text: String): Frequent {
            val sites = LinkedHashMap<String, Site>()
            val hidden = LinkedHashSet<String>()
            var host: String? = null
            for (line in text.lines()) {
                val parts = line.split(' ', limit = 6)
                when (parts.firstOrNull()) {
                    "hide" -> parts.getOrNull(1)?.takeIf { parts.size == 2 && it.isNotEmpty() }?.let { hidden += it }
                    "site" -> {
                        host = null
                        if (parts.size < 6) continue
                        val lastDay = parts[2].toLongOrNull() ?: continue
                        val days = parts[3].toIntOrNull()?.and(MASK) ?: continue
                        val visits = parts[4].toIntOrNull()?.takeIf { it >= 0 } ?: continue
                        val last = parts[5].toLongOrNull() ?: continue
                        host = parts[1]
                        sites[parts[1]] = Site(lastDay, days, visits, last, emptyList())
                    }
                    "page" -> {
                        val site = host?.let { sites[it] } ?: continue
                        val rest = line.split(' ', limit = 4)
                        if (rest.size < 4) continue
                        val count = rest[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
                        val last = rest[2].toLongOrNull() ?: continue
                        val url = rest[3].substringBefore('\t')
                        if (host(url) != host || site.pages.size >= PAGES) continue
                        sites[host] = site.copy(pages = site.pages + Page(url, rest[3].substringAfter('\t', ""), count, last))
                    }
                }
            }
            return Frequent(sites, hidden.toList().takeLast(MAX_HIDDEN))
        }
    }
}

/** The new-tab page's sections, and which comes first (Settings › Browser; not behind the PIN). */
enum class StartFirst(val pref: String, private val originalLabel: String) {
    BOOKMARKS("bookmarks", "Bookmarks"),
    SITES("sites", "Sites you chose"),
    FREQUENT("frequent", "Frequent");

    val label get() = tr(originalLabel)

    /** All three sections, this one first and the others in their usual order. */
    fun order(): List<StartFirst> = listOf(this) + entries.filter { it != this }

    companion object {
        const val PREF = "start-first"
        fun of(pref: String?) = entries.firstOrNull { it.pref == pref } ?: FREQUENT
    }
}
