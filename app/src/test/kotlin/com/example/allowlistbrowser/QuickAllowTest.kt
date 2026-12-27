package com.example.allowlistbrowser

import java.nio.file.Files
import java.time.Instant
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class QuickAllowTest {
    private val list = Settings(emptyList(), home = "")
    private val url = "https://read.example.org/book/chapter"
    private val page = Request.pageOf(url)!!
    private val site = Request.Site(Allowlist.Entry("example.org", true))
    private val tomorrow = Instant.now().plusSeconds(86_400)

    @Test fun scopeIsNarrowestFirstAndHomepageNeverBecomesAPageRule() {
        val choices = list.allowChoices(url, list.policy())
        assertEquals(listOf("Page", "Host", "Site"), choices.map { it.label })
        val one = choices.first().applyTo(list)!!
        assertTrue(one.policy().allowsPage(url))
        assertFalse(one.policy().allowsPage("https://read.example.org/another"))
        assertFalse(choices[1].applyTo(list)!!.policy().allowsPage("https://other.example.org/"))
        assertTrue(choices.last().applyTo(list)!!.policy().allowsPage("https://other.example.org/"))
        assertEquals(listOf(site), list.allowChoices("https://example.org/", list.policy()).map { it.target })
        assertEquals(listOf("Host"), list.allowChoices("https://name.github.io/", list.policy()).map { it.label })
        assertTrue(list.allowChoices("javascript:alert(1)", list.policy()).isEmpty())
        assertTrue(list.allowChoices("https://example.org:1234/", list.policy()).isEmpty())
        assertNull(QuickAllow.decode("site example.org\nsite other.example.org"))
    }

    @Test fun removingOneMatchingBlockNeverRemovesAParentOrAnotherPause() {
        val blocked = list.withBlock(site)
        val action = blocked.allowChoices(url, blocked.policy()).single()
        assertTrue(action.unblock)
        assertEquals(site, action.target)
        assertNull(blocked.quickAllow(page))
        assertTrue(action.applyTo(blocked)!!.policy().allowsPage(url))
        val paused = list.adding(site).withTemporaryBlock(page, tomorrow)
        val end = paused.allowChoices(url, paused.policy()).single()
        assertFalse(end.addsToList)
        assertEquals(tomorrow, end.resume)
        assertEquals(list.adding(site), end.applyTo(paused))
        assertNull(end.applyTo(paused.withTemporaryBlock(page, tomorrow.plusSeconds(1))))
        val both = blocked.withTemporaryBlock(page, tomorrow)
        assertTrue(both.allowChoices(url, both.policy()).isEmpty())
    }

    @Test fun newOrScheduledBlocksCannotBeRemovedByAnEarlierApproval() {
        val add = list.quickAllow(page)!!
        val blocked = list.withBlock(page)
        assertNull(add.applyTo(blocked))
        val group = TimeGroup("Evenings", listOf(TimeWindow(TimeWindow.weekdays, LocalTime.NOON, LocalTime.MAX)))
        val scheduled = blocked.copy(timeGroups = listOf(group)).assigningBlock(page, group)
        assertNull(scheduled.quickAllow(page))
        assertNull(blocked.quickAllow(page)!!.applyTo(scheduled))
        val focus = list.copy(youtubeFocus = true)
        assertTrue(focus.allowChoices("https://www.youtube.com/shorts/demo", focus.policy()).isEmpty())
    }

    @Test fun resourcePermissionStaysWithItsOwnerAndOmitsQueryTokens() {
        val original = list.adding(page)
        val extra = Request.Extra(page.listKey, Allowlist.Entry("media.example.net"))
        val src = "https://media.example.net/image?token=secret"
        val options = original.allowChoices(src, original.policy(), part = extra, embedded = true)
        assertEquals(extra, options.first().target)
        assertTrue(options.none { it.scope.contains("secret") || it.target is Request.Page })
        val after = options.first().applyTo(original)!!
        assertTrue(after.policy().allowsPart(src, url))
        assertFalse(after.policy().allowsPage(src))
        assertFalse(after.policy().allowsFrame(src, url))
        assertNull(options.first().applyTo(list))
        val frame = original.allowChoices(src, original.policy(), embedded = true, frame = true)
        assertEquals("https://media.example.net/image", frame.first().target.listKey)
    }

    @Test fun approvalSharesRetryStateWithAdminButDoesNotResumeGeneralAccessOrEndTheWait() {
        val dir = Files.createTempDirectory("allow-one").toFile()
        try {
            val clock = { Waiting.Clock(1000L, 1) }
            val store = Store(dir)
            store.upgrade(clock(), waitOnFreshInstall = true)
            store.save(Pin.create("2468"))
            store.setGeneralAccessPause(GeneralAccessPause.UntilPin)
            assertTrue(store.checkApprovalPin("1234", clock) is Pin.Result.Wrong)
            assertEquals(1, Store(dir).pin()!!.failures)
            assertTrue(store.checkApprovalPin("2468", clock) is Pin.Result.Right)
            store.saveList(list.quickAllow(page)!!.applyTo(list)!!, clock())
            assertEquals(GeneralAccessPause.UntilPin, Store(dir).generalAccessPause())
            assertNotNull(store.tick(clock()))
            assertTrue(store.pending()!!.covers(page))
            assertNull(store.settings())
        } finally { dir.deleteRecursively() }
    }
}
