package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QuotedVersesTest {
    private val cards = Verses.parseMarkdown(File("src/main/assets/verses/verses.md").readText()).flatMap { it.verses }
    private val list = Settings(listOf(Entry("studycards.example.org", true)), home = "https://studycards.example.org/")

    /** Every reminder that shows a verse, in both editions and every situation. */
    private val boxes = (Reminders.install(false, personal = false) + Reminders.install(true, personal = true) +
        Reminders.Reading.entries.map { it.box } + Reminders.open(list) + Reminders.open(Settings.starter))
        .filter { it.verseRef.isNotEmpty() }

    /** "Galatians 3:2-3; 5:1, 4, 13-14" → the book, and each chapter and verse it names. */
    private fun verses(ref: String): Pair<String, Set<Pair<Int, Int>>> {
        val start = Regex("\\d+:").find(ref)!!.range.first
        val out = mutableSetOf<Pair<Int, Int>>()
        for (group in ref.substring(start).split(";")) {
            val (chapter, list) = group.trim().split(":")
            for (part in list.split(",")) {
                val (from, to) = part.trim().split("-").map { it.toInt() }.let { it.first() to it.last() }
                for (v in from..to) out.add(chapter.toInt() to v)
            }
        }
        return ref.substring(0, start).trim() to out
    }

    @Test fun eachReminderNamesTheVersesItQuotesWithinItsCard() {
        assertTrue(boxes.size >= 6)
        for (b in boxes) {
            val quoted = Reminders.QUOTED[b.verseRef]
            assertNotNull("a shorter reference for ${b.verseRef}", quoted)
            quoted!!
            val (book, shown) = verses(quoted)
            val (cardBook, all) = verses(b.verseRef)
            assertEquals(cardBook, book)
            assertTrue("$quoted lies within ${b.verseRef}", all.containsAll(shown))
            assertTrue("$quoted is shorter", shown.size < all.size)
        }
        assertEquals("Galatians" to setOf(5 to 1, 5 to 13), verses(Reminders.QUOTED.getValue("Galatians 3:2-3; 5:1, 4, 13-14")))
    }

    @Test fun eachQuoteIsReallyInItsCard() {
        for (b in boxes) {
            val card = cards.single { it.ref == b.verseRef }
            val from = Reminders.previewFrom(b)
            // Verses.sentence falls back to the first sentence when the marker isn't found, which
            // would quote different verses from the ones named.
            assertTrue("“$from” in ${b.verseRef}", card.text.contains(from))
            val quote = b.previewText ?: Verses.sentence(card.text, from)
            for (piece in quote.split(" … ").map { it.trim('…', ' ') }.filter { it.isNotEmpty() })
                assertTrue("“$piece” in ${b.verseRef}", card.text.contains(piece))
        }
    }
}
