package com.example.allowlistbrowser

import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val id = UUID.randomUUID().toString()
    private val other = UUID.randomUUID().toString()
    private val url = "https://example.org/article?chapter=1#text"
    private val image = "synthetic preview pixels for a sample page".toByteArray()
    private val now = 1_800_000_000_000L
    private fun files() = PreviewFiles(folder.root) { key }

    @Test fun encryptedPictureSurvivesReopeningUntilSevenDaysAfterCapture() {
        files().save(id, url, image, now)
        val bytes = File(folder.root, id).readBytes()
        assertFalse(bytes.decodeToString().contains(url))
        assertFalse(bytes.decodeToString().contains(image.decodeToString()))
        assertArrayEquals(image, files().read(id, url, now + PreviewFiles.WEEK - 1)!!.bytes)
        assertNull(files().read(id, url, now + 7 * 86_400_000L))
        assertFalse(File(folder.root, id).exists())
    }

    @Test fun exactAddressAndOriginalTabAreRequired() {
        files().save(id, url, image, now)
        File(folder.root, id).copyTo(File(folder.root, other))
        assertNull(files().read(other, url, now))
        assertNull(files().read(id, url.replace("chapter=1", "chapter=2"), now))
        assertNull(files().read(id, url, now))
    }

    @Test fun unavailableKeyAndClockRollbackDiscardOnlyThePreview() {
        files().save(id, url, image, now)
        assertNull(PreviewFiles(folder.root) { error("unavailable") }.read(id, url, now))
        files().save(id, url, image, now)
        assertNull(files().read(id, url, now - 1))
    }

    @Test fun pruningAndExplicitRemovalForgetUnrestoredTabsAndPartialWrites() {
        val files = files()
        files.save(id, url, image, now)
        files.save(other, url, image, now)
        File(folder.root, "$other.new").writeText("partial")
        files.prune(setOf(id), now)
        assertEquals(listOf(id), folder.root.list()!!.toList())
        files.remove(id)
        assertNull(files.read(id, url, now))
        files.save(other, url, image, now)
        files.prune(emptySet(), now)
        assertTrue(folder.root.list()!!.isEmpty())
    }

    @Test fun startupKeepsTheOriginalTimestampEvenWhenTheTabReopensEveryDay() {
        files().save(id, url, image, now)
        for (day in 1..7) {
            val today = now + day * 86_400_000L
            val restored = files()
            restored.prune(setOf(id), today)
            assertEquals(day < 7, restored.contains(id))
            if (day < 7) assertEquals(now, restored.read(id, url, today)!!.taken)
        }
    }

    @Test fun onlyTheTwentyMostRecentPicturesSurviveAndRevisitingDoesNotRenewThem() {
        val ids = List(25) { UUID.randomUUID().toString() }
        for ((i, tab) in ids.withIndex()) {
            val evicted = files().save(tab, url, image, now + i)
            assertEquals(if (i < 20) emptySet() else setOf(ids[i - 20]), evicted)
            assertTrue(folder.root.list()!!.size <= 20)
        }
        assertEquals(ids.takeLast(20).toSet(), folder.root.list()!!.toSet())
        assertEquals("a late write cannot displace a newer picture", setOf(ids[0]),
            files().save(ids[0], url, image, now))
        assertEquals(ids.takeLast(20).toSet(), folder.root.list()!!.toSet())
        assertEquals(now + 5, files().read(ids[5], url, now + 30)!!.taken)
        files().save(ids[0], url, image, now + 31)
        assertFalse(files().contains(ids[5]))
        assertTrue(files().contains(ids[0]))
        files().prune(ids.toSet(), now + PreviewFiles.WEEK + 25)
        assertEquals(listOf(ids[0]), folder.root.list()!!.toList())
    }

    @Test fun duplicateAddressesKeepSeparateIdsWhenReorderedAndOldTabFilesStillOpen() {
        val store = Store(folder.root)
        val addresses = listOf(url, url)
        store.saveTabs(addresses, 1)
        assertEquals(1, store.selectedTab())
        assertTrue(store.tabPreviewIds(2).isEmpty())
        store.saveTabs(addresses, 0, listOf(other, id))
        val reopened = Store(folder.root)
        assertEquals(addresses, reopened.tabs())
        assertEquals(0, reopened.selectedTab())
        assertEquals(listOf(other, id), reopened.tabPreviewIds(2))
        assertTrue(reopened.tabPreviewIds(1).isEmpty())
        store.saveTabs(addresses, 0, listOf(id, id))
        assertTrue(reopened.tabPreviewIds(2).isEmpty())
    }
}
