package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BookmarkTest {
    @Test fun madeFromThePageAddress() {
        assertEquals(Bookmark("https://studycards.example.org/deckshuffle.html", "Deck shuffle"),
            Bookmark.of("https://StudyCards.example.org/deckshuffle.html", "  Deck \t shuffle\n"))
        assertEquals("the host when there's no title", "www.blueletterbible.org",
            Bookmark.of("https://www.blueletterbible.org/", null)!!.title)
        for (bad in listOf("javascript:alert(1)", "about:blank", "file:///sdcard/x.html", "blob:https://x.org/1")) {
            assertNull(bad, Bookmark.of(bad, "x"))
        }
    }

    @Test fun savedAndRead() {
        val list = listOf(Bookmark("https://a.org/", "A"), Bookmark("https://b.org/x?y=1#z", "B: with a title"))
        assertEquals(list, Bookmark.decode(Bookmark.encode(list)))
        assertEquals("bad lines are skipped", list.take(1),
            Bookmark.decode("https://a.org/\tA\nno tab here\njavascript:x\tevil\nhttps://a.org/\tduplicate\n"))
    }

    @Test fun toggle() {
        val a = Bookmark("https://a.org/", "A")
        assertEquals(listOf(a), Bookmark.toggle(emptyList(), a))
        assertEquals(emptyList<Bookmark>(), Bookmark.toggle(listOf(a), a.copy(title = "other title")))
    }

    @Test fun renameKeepsTheAddressAndPosition() {
        val original = Bookmark("https://b.org/path?x=1#part", "Old title")
        val other = Bookmark("https://a.org/", "Other")
        val list = listOf(original, other)
        assertEquals(listOf(original.copy(title = "New title"), other),
            Bookmark.rename(list, original, " New\t title "))
        assertEquals("b.org", Bookmark.rename(list, original, " ").first().title)
        assertEquals(listOf(other), Bookmark.rename(listOf(other), original, "New title"))
    }

    @Test fun storeKeepsBookmarksAndTabs() {
        val dir = Files.createTempDirectory("bm").toFile()
        try {
            val store = Store(dir)
            assertEquals(emptyList<Bookmark>(), store.bookmarks())
            store.saveBookmarks(listOf(Bookmark("https://a.org/", "A")))
            assertEquals("A", Store(dir).bookmarks().single().title)
            store.saveTabs(List(Store.MAX_TABS + 1) { "https://a.org/$it" } + "https://b.org/\nevil")
            assertEquals(Store.MAX_TABS, store.tabs().size)
            assertEquals("https://a.org/0", store.tabs().first())
            File(dir, "bookmarks.txt").writeText("\u0000\u0001garbage")
            assertEquals(emptyList<Bookmark>(), store.bookmarks())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun mergeAddsOnlyNewOnesAndRemovesNothing() {
        val a = Bookmark("https://a.example/", "A")
        val b = Bookmark("https://b.example/", "B")
        val c = Bookmark("https://c.example/", "C")
        assertEquals(listOf(a, b, c), Bookmark.merge(listOf(a, b), listOf(b.copy(title = "Other name"), c, c)))
        assertEquals(listOf(a), Bookmark.merge(listOf(a), emptyList()))
    }
}
