package com.example.allowlistbrowser

import java.io.IOException
import java.io.InputStream

/**
 * A Markdown copy exported or imported via Backup on either list screen. Importing requires the PIN.
 * Plain Kotlin, unit-tested.
 *
 * Each list is a fenced block under its own heading, in the same lines as settings.txt, so the
 * file reads well and can be edited by hand:
 *
 *     ## In effect
 *     ```allowlist
 *     site *.blueletterbible.org
 *     home https://www.blueletterbible.org/
 *     ...
 *     ```
 *
 * Reading is as strict as for settings.txt: a block that can't be read in full is left out.
 *
 * Bookmarks, if included, go in a ```bookmarks block, one per line: the address, a space, the
 * name. Versions before 0.9.16 skip that block without counting it as unreadable.
 */
object ListFile {

    /** Read one complete import. Refuse oversize input before parsing or changing anything. */
    internal fun readText(input: InputStream, maxBytes: Int): String {
        val bytes = ByteArray(maxBytes + 1)
        var n = 0
        while (n < bytes.size) {
            val count = input.read(bytes, n, bytes.size - n)
            if (count == -1) return String(bytes, 0, n, Charsets.UTF_8)
            n += count
        }
        throw IOException("Import exceeds $maxBytes bytes")
    }

    const val IN_EFFECT = "In effect"
    const val WAITING = "Waiting for the first 48 hours"
    const val REQUESTS = "Requests"
    const val BOOKMARKS = "Bookmarks"

    data class Part(val name: String, val settings: Settings)
    data class Contents(
        val lists: List<Part>, val requests: List<Request>, val unreadable: Int,
        val bookmarks: List<Bookmark> = emptyList(),
        val details: Map<Request, RequestInfo> = emptyMap(),
    )

    fun encode(
        inEffect: Settings?, waiting: Settings?, requests: List<Request>, date: String, version: String,
        bookmarks: List<Bookmark> = emptyList(),
        details: Map<Request, RequestInfo> = emptyMap(),
    ): String = buildString {
        append("# Allowlist Browser: a saved list\n\n")
        append("Saved on $date, from version $version.\n\n")
        append("To use it: open **Settings › Allowlist › Backup**, tap **Import a copy**, choose this file, and enter the PIN. ")
        append("Each list below can be edited by hand, one entry per line (`site`, `page`, `also`, `home` and the switches).")
        if (bookmarks.isNotEmpty()) append(" Bookmarks are one per line too: the address, a space, then the name.")
        append('\n')
        fun block(name: String, body: String, kind: String = "allowlist") {
            append("\n## ").append(name).append("\n\n```").append(kind).append('\n').append(body)
            if (!body.endsWith("\n")) append('\n')
            append("```\n")
        }
        // An old or edited backup must never resurrect a one-time permission.
        inEffect?.let { block(IN_EFFECT, it.copy(allowUntil = emptyMap()).encode()) }
        waiting?.let { block(WAITING, it.copy(allowUntil = emptyMap()).encode()) }
        if (requests.isNotEmpty()) block(REQUESTS, Request.encode(requests, details))
        if (bookmarks.isNotEmpty()) block(BOOKMARKS, encodeBookmarks(bookmarks), kind = "bookmarks")
    }

    /** One per line: the address (spaces as %20, so the first space ends it), a space, the name. */
    internal fun encodeBookmarks(list: List<Bookmark>): String =
        list.joinToString("") { "${it.url.replace(" ", "%20")} ${it.title}\n" }

    /** Lines that aren't a web address are skipped, as in bookmarks.txt. */
    internal fun decodeBookmarks(body: String): List<Bookmark> = body.lines().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@mapNotNull null
        val gap = line.indexOfFirst { it.isWhitespace() }
        if (gap < 0) Bookmark.of(line, null) else Bookmark.of(line.substring(0, gap), line.substring(gap + 1))
    }.distinctBy { it.url }

    fun decode(text: String): Contents {
        val lists = mutableListOf<Part>()
        val requests = mutableListOf<Request>()
        val details = linkedMapOf<Request, RequestInfo>()
        val bookmarks = mutableListOf<Bookmark>()
        var unreadable = 0
        var heading = ""
        var block: StringBuilder? = null
        var isBookmarks = false
        for (raw in text.lines()) {
            val line = if (block != null && raw.startsWith("detail ")) raw else raw.trimEnd()
            when {
                block == null && line.startsWith("## ") -> heading = line.removePrefix("## ").trim()
                block == null && line.trim() == "```allowlist" -> { block = StringBuilder(); isBookmarks = false }
                block == null && line.trim() == "```bookmarks" -> { block = StringBuilder(); isBookmarks = true }
                block != null && line.trim() == "```" -> {
                    val body = block.toString()
                    if (isBookmarks) bookmarks += decodeBookmarks(body)
                    else if (heading.equals(REQUESTS, ignoreCase = true)) {
                        requests += Request.decode(body)
                        details += RequestInfo.decode(body)
                    }
                    else Settings.decode(body)?.takeIf { it.allowUntil.isEmpty() }?.let { lists += Part(heading.ifEmpty { "List" }, it) } ?: unreadable++
                    block = null
                }
                block != null -> block.append(line).append('\n')
            }
        }
        if (block != null) unreadable++                    // a block that never ends
        return Contents(lists, requests.distinct(), unreadable, bookmarks.distinctBy { it.url }, details)
    }

    /** "5 sites, 1 page" */
    fun summary(s: Settings): String {
        fun n(count: Int, one: String) = "$count $one" + if (count == 1) "" else "s"
        return listOfNotNull(n(s.sites.size, "site"), s.pages.size.takeIf { it > 0 }?.let { n(it, "page") }).joinToString(", ")
    }
}
