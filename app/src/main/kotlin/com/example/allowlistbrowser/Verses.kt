package com.example.allowlistbrowser

/**
 * Bible verses for the new-tab page and the reminders, from the Scripture
 * cards, CSB and LSB, in one combined Markdown file (assets/verses/verses.md). Plain Kotlin, unit-tested.
 * Each verse shows its translation code and provides access to its publisher's notice.
 *
 * File format: a reference line, the text on the next line, a blank line between verses.
 * Lines starting with # are notes. A reference with no text yet is skipped.
 */
data class Verse(
    val ref: String, val text: String, val translation: String = "CSB",
    private val givenNotice: String? = null,
    /** From a verse file's "Read:" line: an address with {ref} where the reference goes. */
    private val givenRead: String? = null,
    /** Supplied card heading, which can be an editorial excerpt. Never synthesize a quotation. */
    val heading: String? = null,
) {
    fun displayRef(reference: String = ref): String =
        if (heading != null && (reference.endsWith(")") || reference.endsWith("）"))) reference
        else if (translation == "IDTSITL" && (reference.endsWith(" (TSI)") || reference.endsWith(" (TL)"))) reference
        else "$reference ($translation)"


    /** The full passage on Blue Letter Bible, in the same translation. */
    val link: String get() = Verses.blbUrl(ref, translation)

    /** The publisher's notice for this verse's translation: from its verse file, else the known one. */
    val notice: String get() = givenNotice?.takeIf { it.isNotBlank() } ?: Verses.notice(translation)

    /** This passage in the translation's own reader, without notes or other translations (null: none). */
    val readLink: String? get() {
        val template = givenRead?.takeIf { it.isNotBlank() } ?: Verses.readTemplate(translation)
        return template?.replace("{ref}", java.net.URLEncoder.encode(ref, "UTF-8"))
            ?: if (translation == "CSB") Verses.csbReaderUrl(ref) else null
    }

    companion object {
        /**
         * The publishers' full notices for use with the verses and in About and licences.
         * [label](address) is a link. The LSB's terms ask apps for the full notice
         * with www.LSBible.org as a working link. The CSB reader can jump to a start verse.
         * Blue Letter Bible can open quotations assembled from several separate passages.
         */
        const val NOTICE = "Scripture quotations marked CSB have been taken from the Christian Standard Bible®, " +
            "Copyright © 2017 by Holman Bible Publishers. Used by permission. Christian Standard Bible® and CSB® " +
            "are federally registered trademarks of Holman Bible Publishers. " +
            "Read the CSB at [read.csbible.com](https://read.csbible.com/)."
        const val LSB_NOTICE = "Scripture quotations taken from the (LSB®) Legacy Standard Bible®, Copyright © 2021 " +
            "by The Lockman Foundation. Used by permission. All rights reserved. Managed in partnership with " +
            "Three Sixteen Publishing Inc. [LSBible.org](https://www.lsbible.org/) and 316publishing.com"

        /** The LSB's reader opens any reference, even "John 11:35-36, 38; Mark 14:33-36". */
        const val LSB_READ = "https://read.lsbible.org/?q={ref}"
    }
}

object Verses {

    /** The publisher's full notice for a translation the app knows ("" for others). */
    fun notice(translation: String): String = when (translation) {
        "CSB" -> Verse.NOTICE
        "LSB" -> Verse.LSB_NOTICE
        else -> ""
    }

    /** The translation's own reader for one passage, with {ref} for the reference (null: none known). */
    fun readTemplate(translation: String): String? = if (translation == "LSB") Verse.LSB_READ else null

    private val LINK = Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)")

    /** [text] with its [label](address) links as plain labels, and where each one is: (start, end, address). */
    fun links(text: String): Pair<String, List<Triple<Int, Int, String>>> {
        val out = StringBuilder()
        val found = mutableListOf<Triple<Int, Int, String>>()
        var at = 0
        for (m in LINK.findAll(text)) {
            out.append(text, at, m.range.first)
            val start = out.length
            out.append(m.groupValues[1])
            found += Triple(start, out.length, m.groupValues[2])
            at = m.range.last + 1
        }
        out.append(text.substring(at))
        return out.toString() to found
    }

    private val SENTENCE = Regex("^.*?[.?!][”’\"]?(?=\\s|$)", RegexOption.DOT_MATCHES_ALL)

    /**
     * One whole sentence of [text], starting at [from] (or the start, if [from] is empty or not
     * found) and ending at its full stop, question or exclamation mark. A reminder's preview.
     */
    fun sentence(text: String, from: String = ""): String {
        val start = if (from.isEmpty()) 0 else text.indexOf(from).coerceAtLeast(0)
        val rest = text.substring(start)
        return SENTENCE.find(rest)?.value ?: rest
    }

    /** Takes turns between the lists (CSB, LSB, CSB…), so about half the verses shown are each. */
    fun alternate(a: List<Verse>, b: List<Verse>): List<Verse> = takeTurns(listOf(a, b))

    /** Takes turns between any number of lists: the first of each, then the second of each… */
    fun takeTurns(lists: List<List<Verse>>): List<Verse> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }

    // ---- the verses as a Markdown file (Settings › Verses: save, edit, load) ----------------------

    /** One translation's verses in a verse file, with the notice its publisher asks for and its reader. */
    data class Section(val translation: String, val notice: String, val verses: List<Verse>, val read: String = "")

    /**
     * Reads a verse file: "## CSB" starts a translation (its code, as Blue Letter Bible uses it),
     * a "Notice:" line under it is shown with its verses, and each "### reference" is a verse with
     * its text on the lines under it. Anything else (the title, notes) is ignored. A reference
     * with no text is skipped.
     */
    fun parseMarkdown(text: String): List<Section> {
        val out = mutableListOf<Section>()
        var translation: String? = null
        var notice = ""
        var read = ""
        val verses = mutableListOf<Verse>()
        var ref: String? = null
        val body = StringBuilder()
        fun endVerse() {
            val r = ref ?: return
            val t = body.toString().trim().replace(Regex("\\s+"), " ")
            if (t.isNotEmpty() && translation != null) verses += Verse(r, t, translation!!, notice.ifBlank { null })
            ref = null; body.clear()
        }
        fun endSection() {
            endVerse()
            translation?.let { t ->
                out += Section(t, notice, verses.distinctBy { it.ref to if (t == "SVD") it.text else "" }
                    .map { it.copy(givenNotice = notice.ifBlank { null }, givenRead = read.ifBlank { null }) }, read)
            }
            verses.clear(); notice = ""; read = ""
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("### ") -> { endVerse(); ref = line.removePrefix("### ").trim().ifEmpty { null } }
                line.startsWith("## ") -> {
                    endSection()
                    translation = Regex("^[A-Za-z][A-Za-z0-9]{0,11}").find(line.removePrefix("## ").trim())?.value?.uppercase()
                }
                line.startsWith("# ") -> endVerse()
                ref == null && translation != null && line.startsWith("Notice:", ignoreCase = true) ->
                    notice = line.substringAfter(':').trim()
                ref == null && translation != null && line.startsWith("Read:", ignoreCase = true) ->
                    read = line.substringAfter(':').trim().takeIf { it.startsWith("https://") && "{ref}" in it }.orEmpty()
                ref != null && line.isNotEmpty() && !line.startsWith("<!--") -> body.append(line).append(' ')
            }
        }
        endSection()
        return out.filter { it.verses.isNotEmpty() }
    }

    /** The verses as a file to edit and load back. */
    fun toMarkdown(sections: List<Section>): String = buildString {
        append("# Verses for Allowlist Browser\n\n")
        append("The new-tab page and the reminders show these, taking turns between the translations.\n")
        append("Use this file as a template for the passages you want to display. Import your selection from Settings › Browser.\n")
        append("Quote the published wording and follow each publisher’s quotation terms.\n\n")
        append("- `## CSB` starts a translation: its code as Blue Letter Bible uses it (CSB, LSB, KJV, ESV…).\n")
        append("- Put the copyright and permissions notice on one line after `Notice:` under each translation, before its first verse.\n")
        append("  Keep the publisher’s wording. Readers can open it under © Permissions.\n")
        append("  `[label](https://…)` in it is a link.\n")
        append("- `Read:` (optional) is the translation's own reader, with `{ref}` where the reference goes.\n")
        append("- `### reference` is a verse, with its text on the lines under it.\n")
        for (s in sections) {
            append("\n## ").append(s.translation).append("\n\n")
            append("Notice:")
            if (s.notice.isNotBlank()) append(" ").append(s.notice)
            append("\n")
            if (s.read.isNotBlank()) append("Read: ").append(s.read).append("\n")
            append("\n")
            for (v in s.verses) append("### ").append(v.ref).append("\n").append(v.text).append("\n\n")
        }
    }.trimEnd() + "\n"

    fun parse(text: String, translation: String = "CSB"): List<Verse> {
        val out = mutableListOf<Verse>()
        for (block in text.split(Regex("\\n\\s*\\n"))) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            if (lines.size < 2) continue
            out += Verse(lines[0], lines.drop(1).joinToString(" "), translation)
        }
        return out.distinctBy { it.ref }
    }

    /** Blue Letter Bible's book codes (the ones the Verse Opener extension checked against the site). */
    private val CODES = mapOf(
        "genesis" to "Gen", "exodus" to "Exo", "leviticus" to "Lev", "numbers" to "Num", "deuteronomy" to "Deu",
        "joshua" to "Jos", "judges" to "Jdg", "ruth" to "Rth", "1 samuel" to "1Sa", "2 samuel" to "2Sa",
        "1 kings" to "1Ki", "2 kings" to "2Ki", "1 chronicles" to "1Ch", "2 chronicles" to "2Ch", "ezra" to "Ezr",
        "nehemiah" to "Neh", "esther" to "Est", "job" to "Job", "psalm" to "Psa", "psalms" to "Psa",
        "proverbs" to "Pro", "ecclesiastes" to "Ecc", "song of songs" to "Sng", "song of solomon" to "Sng",
        "isaiah" to "Isa", "jeremiah" to "Jer", "lamentations" to "Lam", "ezekiel" to "Eze", "daniel" to "Dan",
        "hosea" to "Hos", "joel" to "Joe", "amos" to "Amo", "obadiah" to "Oba", "jonah" to "Jon", "micah" to "Mic",
        "nahum" to "Nah", "habakkuk" to "Hab", "zephaniah" to "Zep", "haggai" to "Hag", "zechariah" to "Zec",
        "malachi" to "Mal", "matthew" to "Mat", "mark" to "Mar", "luke" to "Luk", "john" to "Jhn", "acts" to "Act",
        "romans" to "Rom", "1 corinthians" to "1Co", "2 corinthians" to "2Co", "galatians" to "Gal",
        "ephesians" to "Eph", "philippians" to "Phl", "colossians" to "Col", "1 thessalonians" to "1Th",
        "2 thessalonians" to "2Th", "1 timothy" to "1Ti", "2 timothy" to "2Ti", "titus" to "Tit",
        "philemon" to "Phm", "hebrews" to "Heb", "james" to "Jas", "1 peter" to "1Pe", "2 peter" to "2Pe",
        "1 john" to "1Jo", "2 john" to "2Jo", "3 john" to "3Jo", "jude" to "Jde", "revelation" to "Rev",
    )

    private val ONE_CHAPTER = setOf("Oba", "Phm", "2Jo", "3Jo", "Jde")

    private val BOOK_AND_REST = Regex("^((?:[1-3](?:st|nd|rd)?\\s*)?[A-Za-z]+\\.?(?:\\s+of\\s+[A-Za-z]+)?)\\s+(\\d.*)$")

    /** A book name or a plain abbreviation of one ("Josh.", "Heb", "1 Thess"). */
    private fun code(raw: String): String? {
        val name = raw.lowercase().removeSuffix(".").replace(Regex("^([1-3])(st|nd|rd)?\\s*"), "$1 ").replace(Regex("\\s+"), " ").trim()
        CODES[name]?.let { return it }
        if (name == "phil") return "Phl"
        val found = CODES.filterKeys { it.startsWith(name) && name.length >= 2 }.values.distinct()
        return found.singleOrNull()
    }

    /**
     * "John 14:6, 9, 19; 10:9-11" as Blue Letter Bible pieces: "Jhn 14:6", "Jhn 14:9", "Jhn 14:19",
     * "Jhn 10:9-11". A verse list carries its chapter; a "c:v" piece starts a new chapter; a
     * "Book c:v" piece a new book. Null if any piece can't be read.
     */
    fun pieces(ref: String): List<String>? {
        val out = mutableListOf<String>()
        var code: String? = null
        var chapter: String? = null
        for (raw in ref.split(',', ';')) {
            var p = raw.trim()
            if (p.isEmpty()) continue
            BOOK_AND_REST.find(p)?.let { m ->
                code = code(m.groupValues[1]) ?: return null
                p = m.groupValues[2].trim()
                if (code in ONE_CHAPTER) chapter = "1"   // "Jude 3-5"
            }
            val c = code ?: return null
            when {
                Regex("\\d+:\\d+(-\\d+)?").matches(p) -> { chapter = p.substringBefore(':'); out += "$c $p" }
                Regex("\\d+(-\\d+)?").matches(p) && chapter != null -> out += "$c $chapter:$p"
                else -> return null
            }
        }
        return out.ifEmpty { null }
    }

    private val PIECE = Regex("^(\\S+) (\\d+):(\\d+)(?:-(\\d+))?$")

    /** The official reader scrolls to one verse. Use it for a single run in one chapter. */
    fun csbReaderUrl(ref: String): String? {
        val parts = pieces(ref) ?: return null
        val first = PIECE.matchEntire(parts.first()) ?: return null
        val (code, chapter, start) = first.destructured
        if (chapter.toIntOrNull()?.let { it > 0 } != true) return null
        var expected = start.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE } ?: return null
        for (part in parts) {
            val (book, c, from, to) = (PIECE.matchEntire(part) ?: return null).destructured
            if (book != code || c != chapter || from.toLongOrNull() != expected) return null
            val end = to.ifEmpty { from }.toIntOrNull()?.takeIf { it >= expected } ?: return null
            expected = end.toLong() + 1
        }
        val book = CODES.entries.firstOrNull { it.value == code }?.key ?: return null
        return "https://read.csbible.com/?book=${java.net.URLEncoder.encode(book, "UTF-8")}&chapter=$chapter&verse=$start"
    }

    fun blbUrl(ref: String, translation: String = "CSB"): String {
        val p = pieces(ref)
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        val t = if (translation == "LSB") "LSB" else "CSB"
        return if (p == null) "https://www.blueletterbible.org/search/preSearch.cfm?Criteria=${enc(ref)}&t=$t"
        else "https://www.blueletterbible.org/tools/MultiVerse.cfm?mvText=${enc(p.joinToString("; "))}&t=$t"
    }
}
