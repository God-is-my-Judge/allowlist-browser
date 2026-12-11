package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FindPatternTest {
    private fun find(pattern: String, text: String, matchCase: Boolean = false, wholeWord: Boolean = false): List<String> =
        FindPattern.compile(pattern, matchCase, wholeWord)
            .findAll(text, 10_000, System.nanoTime() + 5_000_000_000L)!!
            .map { text.substring(it.first, it.last + 1) }

    private fun invalid(pattern: String): String = try {
        FindPattern.compile(pattern, matchCase = false, wholeWord = false)
        fail("expected $pattern to be refused"); ""
    } catch (e: FindPattern.Invalid) { e.message!! }

    private val psalm = "The LORD is my shepherd; I shall not want.\nHe makes me lie down in green pastures.\n" +
        "He leads me beside still waters. He restores my soul."

    @Test fun lettersIgnoreCaseUnlessMatchCase() {
        assertEquals(listOf("he", "he", "he", "He", "He", "He"), find("he", psalm))   // The, s-he-p-he-rd, He ×3
        assertEquals(listOf("He", "He", "He"), find("He", psalm, matchCase = true))
        assertEquals(listOf("LORD"), find("lord", psalm))
        assertEquals(emptyList<String>(), find("lord", psalm, matchCase = true))
    }

    @Test fun wholeWordNeedsNoLetterOnEitherSide() {
        assertEquals(listOf("He", "He", "He"), find("he", psalm, wholeWord = true))
        assertEquals(listOf("me", "me"), find("me", psalm, wholeWord = true))
        // A pattern ending in a symbol is still a whole word when nothing touches it.
        assertEquals(listOf("#tag"), find("#tag", "a #tag, not x#tag", wholeWord = true))
    }

    @Test fun classesRangesAndShorthands() {
        assertEquals(listOf("23", "1"), find("\\d+", "Psalm 23:1"))
        assertEquals(listOf("Psalm", "23", "1"), find("\\w+", "Psalm 23:1"))
        assertEquals(listOf("23:1"), find("[0-9:]+", "Psalm 23:1"))
        assertEquals(listOf(" ", ":"), find("[^a-z0-9]", "Psalm 23:1"))
        // A negated class with case ignored leaves out both cases.
        assertEquals(listOf("b", "B"), find("[^a]", "aAbB"))
        assertEquals(listOf("Ä", "ö"), find("[äö]", "Äpfel und öl"))
        assertEquals(listOf("café", "naïve"), find("\\w+", "café naïve"))
    }

    @Test fun repeatsGreedyAndLazy() {
        assertEquals(listOf("<b>x</b><b>y</b>"), find("<b>.*</b>", "<b>x</b><b>y</b>"))
        assertEquals(listOf("<b>x</b>", "<b>y</b>"), find("<b>.*?</b>", "<b>x</b><b>y</b>"))
        assertEquals(listOf("aaa", "aa"), find("a{2,3}", "aaaaa"))
        assertEquals(listOf("aaaaa"), find("a{2,}", "aaaaa"))
        assertEquals(listOf("aa", "aa"), find("a{2}", "aaaaa"))
        assertEquals(listOf("colour", "color"), find("colou?r", "colour color"))
        assertEquals(listOf("{x}"), find("{x}", "a {x}"))
    }

    @Test fun alternativesTakeTheFirstThatFits() {
        assertEquals(listOf("a"), find("a|ab", "ab"))
        assertEquals(listOf("ab"), find("ab|a", "ab"))
        assertEquals(listOf("green pastures", "still waters"), find("(green|still) (pastures|waters)", psalm))
        assertEquals(listOf("shepherd", "soul"), find("s(?:hepherd|oul)", psalm))
    }

    @Test fun linesAndWordEdges() {
        assertEquals(listOf("The", "He", "He"), find("^\\w+", psalm))
        assertEquals(listOf("want.", "pastures.", "soul."), find("\\w+\\.$", psalm))
        assertEquals(listOf("in"), find("\\bin\\b", "within in"))
        assertEquals(listOf("in"), find("\\Bin", "within"))
    }

    @Test fun emptyMatchesAreSkipped() {
        assertEquals(listOf("aa", "a"), find("a*", "baab a"))
        assertEquals(emptyList<String>(), find("x?", "abc"))
    }

    @Test fun escapes() {
        assertEquals(listOf("1.5"), find("1\\.5", "1x5 1.5"))
        assertEquals(listOf("(a)"), find("\\(a\\)", "(a)"))
        assertEquals(listOf("é"), find("\\u00e9", "café"))
        assertEquals(listOf("A"), find("\\x41", "xAx", matchCase = true))
        assertEquals(listOf("a\tb"), find("a\\tb", "a\tb"))
    }

    @Test fun samePlacesAsJavaRegexForEverydayPatterns() {
        val text = "In the beginning God created the heavens and the earth. 2 Now the earth was formless and empty, " +
            "darkness covered the surface of the watery depths, and the Spirit of God was hovering over the surface of the waters."
        for (p in listOf("the", "God|Spirit", "\\b\\w{5,}\\b", "[A-Z]\\w*", "w\\w+s", "\\d+ \\w+", "s.*?f", "(the )+",
            "e[ar]", "[^\\w\\s]", "of (God|the)", "a.c", "\\w+,", "t?h?e", "(?:wa)+ter", "o{2}|r{1,2}")) {
            val java = Regex(p, RegexOption.IGNORE_CASE).findAll(text).filter { it.value.isNotEmpty() }.map { it.value }.toList()
            assertEquals(p, java, find(p, text))
        }
    }

    @Test fun patternsThatHangOtherEnginesFinishQuickly() {
        val text = "a".repeat(20_000) + "!"
        val began = System.nanoTime()
        for (p in listOf("(a+)+$", "(a|a)*b", "(a*)*b", "(a|aa)+c", "(.*a){12}")) {
            assertNotNull(p, FindPattern.compile(p, false, false).findAll(text, 10, System.nanoTime() + 10_000_000_000L))
        }
        assertTrue("took ${(System.nanoTime() - began) / 1_000_000} ms", System.nanoTime() - began < 8_000_000_000L)
    }

    @Test fun aDeadlineStopsTheSearch() {
        val text = "ab".repeat(400_000)
        val pattern = FindPattern.compile("(a|b|ab|ba){1,40}x", false, false)
        assertEquals(null, pattern.findAll(text, 10, System.nanoTime() + 20_000_000L))
    }

    @Test fun refusesWithAReason() {
        assertTrue(invalid("(a)\\1").contains("Back-references"))
        assertTrue(invalid("a(?=b)").contains("Look-ahead"))
        assertTrue(invalid("(?<n>a)").contains("Named groups"))
        assertTrue(invalid("(ab").contains("missing its )"))
        assertTrue(invalid("ab)").contains(") without"))
        assertTrue(invalid("[ab").contains("missing its ]"))
        assertTrue(invalid("*a").contains("Nothing to repeat"))
        assertTrue(invalid("a**").contains("Two repeats"))
        assertTrue(invalid("a{3,1}").contains("at least"))
        assertTrue(invalid("[z-a]").contains("backwards"))
        assertTrue(invalid("\\q").contains("isn’t a supported"))
        assertTrue(invalid("").contains("Enter"))
        assertTrue(invalid("(a{1000}){1000}").contains("too long"))
    }
}
