package com.example.allowlistbrowser

import java.io.ByteArrayInputStream
import java.io.InterruptedIOException
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadAccessTest {
    @get:Rule val temp = TemporaryFolder()
    private val at = ZonedDateTime.parse("2026-12-28T20:00:00Z")
    private val host = Allowlist.Entry("library.test")
    private val url = "https://library.test/chapter.txt"
    private val hours = TimeGroup("Reading", listOf(TimeWindow(DayOfWeek.values().toSet(),
        LocalTime.of(12, 0), LocalTime.of(20, 0))), DailyLimit(1, 0))
    private val rules = Settings(listOf(host), home = "", timeGroups = listOf(hours)).assigning(host.host, hours)

    @Test fun oldPromptCannotBeAcceptedInANewWindow() {
        var now = at.minusSeconds(1)
        val policy = rules.policy { now }
        val request = DownloadAccess(url)
        assertTrue(request.check(policy::allowsDownload))
        now = at
        assertFalse(request.check(policy::allowsDownload))
        now = at.plusDays(1).withHour(13)
        assertFalse(request.check(policy::allowsDownload))
        assertTrue(DownloadAccess(url).check(policy::allowsDownload))
    }

    @Test fun cutoffDuringAReadLeavesNoPartialFile() {
        val now = at.minusHours(2)
        val time = DailyLimits(rules, now.toLocalDate(), asOf = now)
        val policy = rules.policy(limits = time) { now }
        val request = DownloadAccess(url)
        assertTrue(request.check(policy::allowsDownload))
        time.update(listOf(url), 0, now)
        val stream = object : ByteArrayInputStream(ByteArray(48_000)) {
            var reads = 0
            override fun read(data: ByteArray, offset: Int, len: Int): Int {
                val n = super.read(data, offset, len)
                if (++reads == 2) {
                    time.update(emptyList(), 60_000, now.plusMinutes(1))
                    assertFalse(request.check(policy::allowsDownload))
                }
                return n
            }
        }
        val dir = temp.newFolder()
        val files = DownloadFiles(dir)
        assertThrows(InterruptedIOException::class.java) {
            files.stage(stream, "file.txt", "text/plain", url, request::cancelled)
        }
        assertEquals(2, stream.reads)
        assertTrue(dir.resolve("web-downloads").listFiles()!!.isEmpty())
    }

    @Test fun onlyTheAffectedDownloadIsCancelled() {
        val other = Allowlist.Entry("other.test")
        val s = rules.copy(sites = listOf(host, other))
        val request = DownloadAccess(url)
        assertTrue(request.check(s.withBlock(Request.Site(other)).policy { at.minusHours(1) }::allowsDownload))
        assertFalse(request.check(s.withBlock(Request.Site(host)).policy { at.minusHours(1) }::allowsDownload))
        assertTrue(request.cancelled())
    }

    @Test fun onlyStagingFoldersFromThePreviousProcessAreCleanedUp() {
        val dir = temp.newFolder()
        val downloads = dir.resolve("web-downloads")
        fun create(name: String) = downloads.resolve(name).apply {
            mkdirs()
            resolve("body").writeText("partial")
            resolve("info").writeText("metadata")
        }
        val interrupted = create("." + java.util.UUID.randomUUID())
        val completed = create(java.util.UUID.randomUUID().toString())
        val unrelated = create(".other")
        DownloadFiles(dir)
        assertFalse(interrupted.exists())
        val active = create("." + java.util.UUID.randomUUID())
        DownloadFiles(dir)
        assertTrue(active.resolve("body").isFile)
        assertTrue(completed.resolve("body").isFile)
        assertTrue(unrelated.resolve("body").isFile)
    }
}
