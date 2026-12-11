package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PinTest {
    private val pin = Pin.create("4821")

    @Test fun rightAndWrong() {
        val right = pin.check("4821", Waiting.Clock(0, 1))
        assertTrue(right is Pin.Result.Right)
        val wrong = pin.check("1234", Waiting.Clock(0, 1))
        assertTrue(wrong is Pin.Result.Wrong)
        assertEquals(1, (wrong as Pin.Result.Wrong).pin.failures)
        assertFalse("not the PIN in the file", pin.encode().contains("4821"))
    }

    @Test fun onlyFourToEightDigits() {
        for (p in listOf("1234", "12345678")) assertTrue(p, Pin.valid(p))
        for (p in listOf("123", "123456789", "12a4", "", " 1234", "１２３４")) assertFalse(p, Pin.valid(p))
    }

    @Test fun waitsGrowAfterFiveWrongTries() {
        assertEquals(listOf(0L, 0L, 0L, 0L, 30_000L, 60_000L, 120_000L),
            (1..7).map { Pin.waitAfter(it) })
        assertEquals(3_600_000L, Pin.waitAfter(50))
        assertEquals(3_600_000L, Pin.waitAfter(Int.MAX_VALUE))

        var p = pin
        val now = Waiting.Clock(1_000_000, 1)
        repeat(5) { p = (p.check("0000", now) as Pin.Result.Wrong).pin }
        val wait = p.check("4821", now.copy(sinceBoot = now.sinceBoot + 1_000))
        assertTrue("even the right PIN waits", wait is Pin.Result.Wait)
        assertEquals(29_000L, (wait as Pin.Result.Wait).millis)
        val ok = p.check("4821", now.copy(sinceBoot = now.sinceBoot + 30_000))
        assertTrue(ok is Pin.Result.Right)
        assertEquals(0, (ok as Pin.Result.Right).pin.failures)
    }

    @Test fun savedAndRead() {
        val p = (pin.check("9999", Waiting.Clock(5, 1)) as Pin.Result.Wrong).pin
        assertEquals(p, Pin.decode(p.encode()))
        for (bad in listOf("", "x", p.encode().replace("pbkdf2-sha256", "md5"), p.encode().replace(" 1 ", " -1 "),
                           "pbkdf2-sha256 10 aa bb 0 0")) assertNull(bad, Pin.decode(bad))
    }

    @Test fun legacyLockoutSurvivesRebootAndProcessRestart() {
        val legacy = pin.encode().trim().split(' ').take(4).joinToString(" ") + " 5 1700000000000\n"
        val dir = Files.createTempDirectory("legacy-pin").toFile()
        try {
            File(dir, "pin.txt").writeText(legacy)
            val start = Store(dir).checkPin("4821") { Waiting.Clock(100_000, 3) } as Pin.Result.Wait
            assertEquals(30_000L, start.millis)
            val sameBoot = Store(dir).checkPin("4821") { Waiting.Clock(125_000, 3) } as Pin.Result.Wait
            assertEquals(5_000L, sameBoot.millis)
            val rebooted = Store(dir).checkPin("4821") { Waiting.Clock(140_000, 4) } as Pin.Result.Wait
            assertEquals(30_000L, rebooted.millis)
            assertTrue(Store(dir).checkPin("4821") { Waiting.Clock(170_000, 4) } is Pin.Result.Right)
            assertEquals(pin, Store(dir).pin())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun attemptsFromDifferentStoreInstancesAreSerialized() {
        val dir = Files.createTempDirectory("concurrent-pin").toFile()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(5)
        try {
            Store(dir).save(pin)
            val attempts = (1..5).map {
                pool.submit<Pin.Result?> { Store(dir).checkPin("9999") { Waiting.Clock(500, 1) } }
            }
            assertTrue(attempts.all { it.get() is Pin.Result.Wrong })
            assertEquals(5, Store(dir).pin()?.failures)
            assertTrue(Store(dir).checkPin("4821") { Waiting.Clock(600, 1) } is Pin.Result.Wait)
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test fun storeKeepsItAndNoticesDamage() {
        val dir = Files.createTempDirectory("pin").toFile()
        try {
            val store = Store(dir)
            assertNull(store.pin())
            assertFalse(store.pinDamaged())
            store.save(pin)
            assertEquals(pin, Store(dir).pin())
            File(dir, "pin.txt").writeText("garbage")
            assertNull(store.pin())
            assertTrue("damaged is not the same as never set", store.pinDamaged())
        } finally {
            dir.deleteRecursively()
        }
    }
}
