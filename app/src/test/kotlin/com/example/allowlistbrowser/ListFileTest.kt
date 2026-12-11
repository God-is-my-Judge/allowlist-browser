package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListFileTest {
    @Test fun importsReadOnlyThroughTheSizeLimit() {
        assertEquals("é", ListFile.readText("é".byteInputStream(), 2))
        val oversized = "abcdef".byteInputStream()
        org.junit.Assert.assertThrows(java.io.IOException::class.java) { ListFile.readText(oversized, 3) }
        assertEquals(2, oversized.available())
    }
    private val waiting = Settings.starter.copy(pages = listOf(Pages.Page.parse("https://x.bandcamp.com/album/a")!!), userMayRemove = false)
    private val requests = listOf(Request.parse("example.org")!!)

    @Test fun savedAndLoaded() {
        val text = ListFile.encode(Settings.starter, waiting, requests, "19 November 2026", "0.7.0")
        assertTrue(text.startsWith("# Allowlist Browser"))
        val c = ListFile.decode(text)
        assertEquals(listOf(ListFile.Part(ListFile.IN_EFFECT, Settings.starter), ListFile.Part(ListFile.WAITING, waiting)), c.lists)
        assertEquals(requests, c.requests)
        assertEquals(0, c.unreadable)
    }

    @Test fun editedByHand() {
        val text = "Notes\n\n## Mine\n\n```allowlist\nsite *.example.org\nhome\nblock-other-sites true\nallow-files false\n```\n" +
            "\n## Broken\n```allowlist\nsite not a host!\n```\n\n```allowlist\nsite x.org\n"
        val c = ListFile.decode(text)
        assertEquals(listOf("Mine"), c.lists.map { it.name })
        assertTrue(c.lists[0].settings.policy().allowsPage("https://www.example.org/"))
        assertEquals("a broken block and one never closed", 2, c.unreadable)
        assertEquals(ListFile.Contents(emptyList(), emptyList(), 0), ListFile.decode("just some text"))
    }

    @Test fun summary() {
        assertEquals("1 site", ListFile.summary(Settings(listOf(Allowlist.Entry("a.org")), home = "")))
        assertEquals("${Settings.starter.sites.size} sites, 1 page", ListFile.summary(waiting))
    }

    @Test fun bookmarksSavedAndLoaded() {
        val marks = listOf(Bookmark.of("https://www.blueletterbible.org/", "Blue Letter Bible")!!,
            Bookmark.of("https://read.lsbible.org/?q=Luke+2", "Luke 2  (LSB)")!!)
        val text = ListFile.encode(Settings.starter, null, emptyList(), "2 December 2026", "0.9.16", marks)
        assertTrue(text.contains("```bookmarks\nhttps://www.blueletterbible.org/ Blue Letter Bible\n"))
        val c = ListFile.decode(text)
        assertEquals(marks, c.bookmarks)
        assertEquals(listOf(ListFile.Part(ListFile.IN_EFFECT, Settings.starter)), c.lists)
        assertEquals(0, c.unreadable)
        // Left out, the file is as before.
        assertEquals(ListFile.encode(Settings.starter, null, emptyList(), "d", "v"),
            ListFile.encode(Settings.starter, null, emptyList(), "d", "v", emptyList()))
        assertEquals(emptyList<Bookmark>(), ListFile.decode(ListFile.encode(Settings.starter, null, emptyList(), "d", "v")).bookmarks)
    }

    @Test fun bookmarksEditedByHand() {
        val c = ListFile.decode("## Bookmarks\n\n```bookmarks\nhttps://csbible.com/   CSB\nnot an address\n\n" +
            "https://lsbible.org/\nhttps://csbible.com/ again\n```\n")
        assertEquals(listOf(Bookmark("https://csbible.com/", "CSB"), Bookmark("https://lsbible.org/", "lsbible.org")), c.bookmarks)
        assertEquals(0, c.unreadable)
    }
}
