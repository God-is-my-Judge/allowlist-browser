package com.example.allowlistbrowser

import java.util.Locale

/**
 * Other addresses for the page a block (or a page's hours) names. Used only to restrict, never to
 * allow: an approved page still opens at its own address and nowhere else. Plain Kotlin, unit-tested.
 *
 *  - a site's phone, desktop and older versions show the same pages: www.reddit.com/r/x is also at
 *    reddit.com/r/x and old.reddit.com/r/x
 *  - many servers ignore capitals in a path: /r/X is /r/x
 *  - a YouTube video opens at several addresses, all carrying the same ID
 */
internal object SamePage {
    private val VERSIONS = setOf("www", "m", "mobile", "touch", "amp", "old", "new", "np")

    /** [host] without the labels that only pick a version of the site; never shorter than the site itself. */
    fun host(host: String): String {
        val labels = host.split('.')
        // Where the site's own boundary is unclear (bandcamp.com, some country endings), drop only
        // leading ones and keep at least two labels.
        val own = WholeSite.of(host)?.count { it == '.' }?.plus(1)
        if (own == null) {
            var from = 0
            while (labels.size - from > 2 && labels[from] in VERSIONS) from++
            return labels.drop(from).joinToString(".")
        }
        // en.m.wikipedia.org is en.wikipedia.org's phone version.
        return (labels.dropLast(own).filterNot { it in VERSIONS } + labels.takeLast(own)).joinToString(".")
    }

    fun path(path: String): String = path.lowercase(Locale.ROOT)

    fun isYouTube(host: String) = YOUTUBE.any { host == it || host.endsWith(".$it") }

    /**
     * The IDs of the YouTube videos an address plays: the one in its path or its v, and any it lists
     * to play next to it. IDs differ by capitals. [path] is decoded, without a trailing slash.
     */
    fun videos(host: String, path: String, params: List<Pair<String, String>>): Set<String> {
        if (!isYouTube(host)) return emptySet()
        val parts = path.split('/').filter { it.isNotEmpty() }
        val inPath = when {
            host == "youtu.be" || host.endsWith(".youtu.be") -> parts.firstOrNull()
            parts.size >= 2 && parts[0].lowercase(Locale.ROOT) in PLAYERS -> parts[1]
            else -> null
        }
        return (listOfNotNull(inPath) + params.filter { it.first in NAMES }.flatMap { it.second.split(',') })
            .filterTo(mutableSetOf()) { ID.matches(it) }
    }

    private val YOUTUBE = listOf("youtube.com", "youtube-nocookie.com", "youtu.be")
    private val PLAYERS = setOf("watch", "embed", "live", "shorts", "v", "e")
    private val NAMES = setOf("v", "video_id", "video_ids", "playlist")
    private val ID = Regex("[A-Za-z0-9_-]{11}")
}
