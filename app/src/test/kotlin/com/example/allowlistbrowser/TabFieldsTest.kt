package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabFieldsTest {
    private fun match(term: String, options: FindOptions = FindOptions()) = TabFields.matching(
        "Readers’ Guide to Psalms · read", "https://read.example/books/psalms/23?lang=es",
        term, options, if (options.pattern) FindPattern.compile(term, options.matchCase, options.wholeWord) else null)

    @Test fun titleAndFullAddressUseOneFieldAndLiteralPunctuation() {
        assertEquals(TabFields.TITLE, match("guide"))
        assertEquals(TabFields.ADDRESS, match("?lang=es"))
        assertEquals(TabFields.BOTH, match("psalms"))
        assertNull(match("read.*"))
        assertNull(match("missing"))
    }

    @Test fun caseAndWordOptionsApplyToBothFields() {
        assertEquals(TabFields.TITLE, match("Psalms", FindOptions(matchCase = true)))
        assertEquals(TabFields.ADDRESS, match("psalms", FindOptions(matchCase = true)))
        assertNull(match("psalm", FindOptions(wholeWord = true)))
        assertEquals(TabFields.BOTH, match("read", FindOptions(wholeWord = true)))
    }

    @Test fun patternsRunOnEachFieldSeparately() {
        assertEquals(TabFields.BOTH, match("^Readers|/23[?]", FindOptions(pattern = true)))
        assertEquals(TabFields.ADDRESS, match("/[0-9]+", FindOptions(pattern = true)))
        assertNull(match("readhttps", FindOptions(pattern = true)))
    }
}
