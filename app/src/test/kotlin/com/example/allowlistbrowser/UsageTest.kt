package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class UsageTest {
    private val items = listOf("a", "b", "c", "d")

    @Test fun listOrderWhenNothingUsed() {
        assertEquals(items, Usage().sort(items) { it })
    }

    @Test fun mostUsedFirstThenMostRecent() {
        val u = Usage()
            .visit("c", 10).visit("c", 11)          // 2 visits
            .visit("b", 5).visit("b", 20)           // 2 visits, more recent
            .visit("d", 30)                         // 1 visit
        assertEquals(listOf("b", "c", "d", "a"), u.sort(items) { it })
    }

    @Test fun justAddedGoesAheadOfUnused() {
        val u = Usage().visit("a", 10).added("d", 50)
        assertEquals(listOf("a", "d", "b", "c"), u.sort(items) { it })
        assertEquals("adding again keeps the count", u, u.added("a", 99))
    }

    @Test fun savedAndRead() {
        val u = Usage().visit("site *.studycards.example.org", 1).visit("page https://x.bandcamp.com/album/a b", 2)
        assertEquals(u, Usage.decode(u.encode()))
        assertEquals("bad lines skipped", u, Usage.decode(u.encode() + "x y z\n-1 3 k\nnonsense\n"))
        val dir = Files.createTempDirectory("usage").toFile()
        try {
            val store = Store(dir)
            store.updateUsage { it.visit("k", 5) }
            store.updateUsage { it.visit("k", 6) }
            assertEquals(Usage.Stat(2, 6), Store(dir).usage().stats["k"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun keepsTheMostRecent() {
        var u = Usage()
        for (i in 0 until Usage.MAX + 10) u = u.visit("k$i", i.toLong())
        assertEquals(Usage.MAX, u.stats.size)
        assertEquals(null, u.stats["k0"])
    }

    @Test fun startOrderMostUsedAToZOrNewest() {
        val books = listOf("Psalms", "acts", "Genesis", "Matthew")       // listed oldest first
        val usage = Usage().visit("Matthew", 1).visit("Matthew", 2).visit("Genesis", 3)
        assertEquals(listOf("Matthew", "Genesis", "Psalms", "acts"), StartOrder.MOST_USED.sort(books, usage, { it }, { it }))
        assertEquals(listOf("acts", "Genesis", "Matthew", "Psalms"), StartOrder.A_TO_Z.sort(books, usage, { it }, { it }))
        assertEquals(listOf("Matthew", "Genesis", "acts", "Psalms"), StartOrder.NEWEST.sort(books, usage, { it }, { it }))
        // Recorded additions come first, newest first; the rest by their place in the list.
        assertEquals(listOf("acts", "Psalms", "Matthew", "Genesis"),
            StartOrder.NEWEST.sort(books, usage, { it }, { it }, recent = listOf("acts", "Psalms")))
        assertEquals(StartOrder.MOST_USED, StartOrder.of(null))
        assertEquals(StartOrder.A_TO_Z, StartOrder.of("az"))
        assertEquals(StartOrder.MOST_USED, StartOrder.of("junk"))
    }
}
