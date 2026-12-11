package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTextTest {
    @Test fun sizesKeepThePagesProportions() {
        // Body text at 16 px on the page, 18 here: a 12 px verse number is 13.5, a 24 px heading 27.
        assertEquals(18f, ReaderText.sp(16f, 16f, 18), 0.01f)
        assertEquals(13.5f, ReaderText.sp(12f, 16f, 18), 0.01f)
        assertEquals(27f, ReaderText.sp(24f, 16f, 18), 0.01f)
    }

    @Test fun nothingUnderEightAndHeadingsAtMostHalfAgainTheText() {
        assertEquals(8f, ReaderText.sp(8f, 16f, 12), 0.01f)          // would be 6
        assertEquals(27f, ReaderText.sp(48f, 16f, 18), 0.01f)        // would be 54
        assertEquals(40f, ReaderText.sp(48f, 16f, 30), 0.01f)        // never over 40
        assertEquals(18f, ReaderText.sp(14f, 0f, 18), 0.01f)         // no body size known: as the body
    }

    @Test fun smallerAndLargerStopAtTheEnds() {
        assertEquals(16, ReaderText.step(18, -1))
        assertEquals(20, ReaderText.step(18, +1))
        assertEquals(ReaderText.MIN_SP, ReaderText.step(ReaderText.MIN_SP, -1))
        assertEquals(ReaderText.MAX_SP, ReaderText.step(ReaderText.MAX_SP, +1))
    }

    @Test fun blankLinesWhereThePageLeavesSpace() {
        val r = { t: String -> ReaderText.Run(t, 16f, 0) }
        val blocks = listOf(
            ReaderText.Block("h", listOf(r("Psalm 23"))),
            ReaderText.Block("p", listOf(ReaderText.Run("1", 11f, ReaderText.SUP), r("The LORD is my shepherd;"))),
            ReaderText.Block("p", listOf(r("I have what I need.")), spaced = false),
            ReaderText.Block("li", listOf(r("• one"))),
            ReaderText.Block("li", listOf(r("• two")), spaced = false),
        )
        assertEquals("Psalm 23\n\n1The LORD is my shepherd;\nI have what I need.\n\n• one\n• two", ReaderText.plain(blocks))
    }
}
