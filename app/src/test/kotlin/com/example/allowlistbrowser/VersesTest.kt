package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class VersesTest {
    @Test fun eachTranslationHasItsOwnEditableNoticeLine() {
        val sections = Verses.parseMarkdown("## ABC\n### John 1:5\nLight\n## XYZ\nNotice: © Second\n### John 1:1\nWord")
        val exported = Verses.toMarkdown(sections)
        assertEquals(listOf("Notice:", "Notice: © Second"), exported.lines().filter { it.startsWith("Notice:") })
        val edited = Verses.parseMarkdown(exported.replace("Notice:\n", "Notice: © First. Used with permission.\n"))
        assertEquals(listOf("© First. Used with permission.", "© Second"), edited.map { it.verses.single().notice })
        assertEquals(edited, Verses.parseMarkdown(Verses.toMarkdown(edited)))
    }

    @Test fun parsing() {
        val v = Verses.parse("# note\n\nJohn 3:16\nFor God loved\nthe world\n\nPsalm 27:4\n\n# trailing\n")
        assertEquals(listOf(Verse("John 3:16", "For God loved the world")), v)
    }

    @Test fun piecesForBlueLetterBible() {
        assertEquals(listOf("Jhn 14:6", "Jhn 14:9", "Jhn 14:19", "Jhn 10:9-11"), Verses.pieces("John 14:6, 9, 19; 10:9-11"))
        assertEquals(listOf("1Co 3:5-7", "1Co 3:21-23"), Verses.pieces("1st Corinthians 3:5-7, 21-23"))
        assertEquals(listOf("Gal 5:16-17", "Gal 5:19-24"), Verses.pieces("Galatians 5:16-17,19-24"))
        assertEquals(listOf("Jhn 11:35-36", "Jhn 11:38", "Mar 14:33-36"), Verses.pieces("John 11:35-36, 38; Mark 14:33-36"))
        assertEquals(listOf("Sng 8:6-7"), Verses.pieces("Song of Songs 8:6-7"))
        assertEquals(listOf("Psa 16:1-5", "Psa 16:7-11"), Verses.pieces("Psalm 16:1-5, 7-11"))
        assertEquals(listOf("1Th 4:3-8"), Verses.pieces("1 Thessalonians 4:3-8"))
        assertEquals(listOf("Jos 2:11", "Heb 11:31", "Jas 2:22-23", "Jas 2:25-26"), Verses.pieces("Josh. 2:11; Heb. 11:31; Jam. 2:22-23, 25-26"))
        assertEquals(listOf("Phl 4:8"), Verses.pieces("Phil. 4:8"))
        assertEquals(listOf("1Th 5:11"), Verses.pieces("1 Thess. 5:11"))
        assertNull(Verses.pieces("Hezekiah 1:1"))
        assertNull("too short to tell", Verses.pieces("J 1:1"))
    }

    @Test fun translations() {
        val v = Verses.parse("Psalm 27:4\nOne thing\n", "LSB").single()
        assertEquals("LSB", v.translation)
        assertEquals(Verse.LSB_NOTICE, v.notice)
        assertEquals(Verse.NOTICE, Verse("John 3:16", "x").notice)
        assertEquals("https://www.blueletterbible.org/tools/MultiVerse.cfm?mvText=Psa%2027%3A4&t=LSB", v.link)
        val c = listOf(Verse("a 1:1", "x"), Verse("b 1:1", "x"), Verse("c 1:1", "x"))
        val l = listOf(Verse("d 1:1", "x", "LSB"))
        assertEquals(listOf("a 1:1", "d 1:1", "b 1:1", "c 1:1"), Verses.alternate(c, l).map { it.ref })
    }

    @Test fun reminderPreviewsAreOneWholeSentence() {
        val cards = Verses.parseMarkdown(File("src/main/assets/verses/verses.md").readText()).flatMap { it.verses }
        val galatians = cards.first { it.ref == "Galatians 5:16-17,19-24" }.text
        val james = cards.first { it.ref == "James 4:4, 6-8, 10, 12" }.text
        assertEquals("I say, then, walk by the Spirit and you will certainly not carry out the desire of the flesh.",
            Verses.sentence(galatians))
        assertEquals("But he gives greater grace.", Verses.sentence(james, "But he gives greater grace."))
        assertEquals("Who is he? Asked twice.".substringBefore(" Asked"), Verses.sentence("Who is he? Asked twice."))
        assertEquals("“Come,” he said. Then went.".substringBefore(" Then"), Verses.sentence("“Come,” he said. Then went."))
        assertEquals("No full stop", Verses.sentence("No full stop"))
    }

    @Test fun links() {
        assertEquals("https://www.blueletterbible.org/tools/MultiVerse.cfm?mvText=Psa%2016%3A1-5%3B%20Psa%2016%3A7-11&t=CSB",
            Verses.blbUrl("Psalm 16:1-5, 7-11"))
        assertEquals("https://www.blueletterbible.org/search/preSearch.cfm?Criteria=Hezekiah%201%3A1&t=CSB", Verses.blbUrl("Hezekiah 1:1"))
    }

    @Test fun booksWithOneChapterNeedNoChapterNumber() {
        assertEquals(listOf("Jde 1:3-5", "Jde 1:22-23"), Verses.pieces("Jude 3-5, 22-23"))
        assertEquals(listOf("Jde 1:3"), Verses.pieces("Jude 1:3"))
        assertEquals(listOf("Jhn 3:16", "Jde 1:3"), Verses.pieces("John 3:16; Jude 3"))
        assertNull(Verses.pieces("John 3"))
    }

    @Test fun everyBundledVerseReadsAndLinks() {
        val sections = Verses.parseMarkdown(File("src/main/assets/verses/verses.md").readText())
        assertEquals(listOf("CSB", "LSB"), sections.map { it.translation })
        val (csb, lsb) = sections.map { it.verses }
        assert(csb.size >= 39) { "only ${csb.size} CSB verses" }
        assert(lsb.size >= 43) { "only ${lsb.size} LSB verses" }
        assertEquals(Verse.NOTICE, sections[0].notice)
        assertEquals(Verse.LSB_NOTICE, sections[1].notice)
        assert(csb.all { it.translation == "CSB" && it.notice == Verse.NOTICE })
        assert(lsb.all { it.translation == "LSB" && it.notice == Verse.LSB_NOTICE && it.readLink != null })
        val all = csb + lsb
        for (v in all) {
            assert(Verses.pieces(v.ref) != null) { "can't link ${v.ref}" }
            assert(v.text.length > 20) { "no text for ${v.ref}" }
        }
        assert(all.any { it.ref == "Galatians 5:16-17,19-24" } && all.any { it.ref == "James 4:4, 6-8, 10, 12" }) { "reminder verses missing" }
    }

    @Test fun theVersesSurviveAMarkdownRoundTrip() {
        val sections = Verses.parseMarkdown(File("src/main/assets/verses/verses.md").readText())
        val back = Verses.parseMarkdown(Verses.toMarkdown(sections))
        assertEquals(listOf("CSB", "LSB"), back.map { it.translation })
        for ((a, b) in sections.zip(back)) {
            assertEquals(a.verses.map { Triple(it.ref, it.text, it.translation) }, b.verses.map { Triple(it.ref, it.text, it.translation) })
            assertEquals(a.notice, b.notice)
            b.verses.forEach { assertEquals(a.notice, it.notice) }
        }
    }

    @Test fun anotherTranslationFromAFile() {
        val md = """
            # My verses

            ## KJV (King James Version)

            ### Psalm 119:105
            Thy word is a lamp unto my feet,
            and a light unto my path.

            ### Psalm 1:1

            ## ESV
            Notice: Scripture quotations are from the ESV® Bible.

            ### John 1:5
            The light shines in the darkness.
        """.trimIndent()
        val s = Verses.parseMarkdown(md)
        assertEquals(listOf("KJV", "ESV"), s.map { it.translation })
        assertEquals(listOf("Psalm 119:105"), s[0].verses.map { it.ref })   // no text: skipped
        assertEquals("Thy word is a lamp unto my feet, and a light unto my path.", s[0].verses[0].text)
        assertEquals("", s[0].verses[0].notice)
        assertEquals("Scripture quotations are from the ESV® Bible.", s[1].verses[0].notice)
        assertEquals(listOf("Psalm 119:105", "John 1:5"), Verses.takeTurns(s.map { it.verses }).map { it.ref })
        assertEquals(emptyList<Verses.Section>(), Verses.parseMarkdown("just some notes\n\n### no translation\ntext"))
    }

    @Test fun fullNoticesWithWorkingLinks() {
        val (plain, links) = Verses.links(Verse.LSB_NOTICE)
        assert(plain.startsWith("Scripture quotations taken from the (LSB®) Legacy Standard Bible®, Copyright © 2021 by The Lockman Foundation."))
        assert(plain.endsWith("Three Sixteen Publishing Inc. LSBible.org and 316publishing.com")) { plain }
        assertEquals(listOf("https://www.lsbible.org/"), links.map { it.third })
        assertEquals("LSBible.org", plain.substring(links[0].first, links[0].second))
        val (csb, csbLinks) = Verses.links(Verse.NOTICE)
        assert(csb.contains("Christian Standard Bible® and CSB® are federally registered trademarks of Holman Bible Publishers."))
        assertEquals(listOf("https://read.csbible.com/"), csbLinks.map { it.third })
    }

    @Test fun csbReaderStartsOneContiguousPassageAndLeavesGapsToBlueLetterBible() {
        assertEquals("https://read.csbible.com/?book=john&chapter=3&verse=16", Verse("John 3:16", "x").readLink)
        assertEquals("https://read.csbible.com/?book=1+corinthians&chapter=3&verse=10",
            Verse("1st Corinthians 3:10-12, 13-15", "x").readLink)
        assertEquals("https://read.csbible.com/?book=psalm&chapter=15&verse=1", Verse("Psalms 15:1-5", "x").readLink)
        assertNull(Verse("Galatians 5:16-17, 19-24", "x").readLink)
        assertNull(Verse("John 7:24; Mark 4:14-20", "x").readLink)
        assertNull(Verse("John 7:39-37", "x").readLink)
    }

    @Test fun theLsbReaderOpensTheWholeReference() {
        assertEquals("https://read.lsbible.org/?q=John+11%3A35-36%2C+38%3B+Mark+14%3A33-36",
            Verse("John 11:35-36, 38; Mark 14:33-36", "x", "LSB").readLink)
        val s = Verses.parseMarkdown("## ESV\nRead: https://example.org/read?q={ref}\n\n### John 1:5\nThe light shines.")
        assertEquals("https://example.org/read?q=John+1%3A5", s[0].verses[0].readLink)
        assertEquals("https://example.org/read?q={ref}", s[0].read)
        assertEquals(s, Verses.parseMarkdown(Verses.toMarkdown(s)))
    }
}
