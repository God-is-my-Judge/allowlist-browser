package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPipEntryTest {
    @Test fun ineligibleWindowNeverRequestsPip() {
        val entry = VideoPipEntry()
        assertNull(entry.onLeave(false, 37, 1) { error("Unexpected PiP request") })
        assertFalse(entry.matches(1))
    }

    @Test fun earlierAndroidStillRequestsInPlaceButNeverLaunchesASecondWindow() {
        for (sdk in 26..30) {
            var calls = 0
            val entry = VideoPipEntry()
            assertNull(entry.onLeave(true, sdk, 1) { calls++; false })
            assertEquals(1, calls)
            assertFalse(entry.matches(1))
        }
    }

    @Test fun acceptedOrFailedNativeCallCannotCreateADuplicate() {
        for (result in listOf(true, null)) {
            val entry = VideoPipEntry()
            assertNull(entry.onLeave(true, 37, 1) { result })
            assertFalse(entry.matches(1))
        }
    }

    @Test fun android12AndLaterCanHandOffOnePlayingVideoOnTaskSwitch() {
        for (sdk in listOf(31, 33, 35, 37)) {
            val entry = VideoPipEntry()
            assertEquals(21L, entry.onLeave(true, sdk, 21) { false })
            assertTrue(entry.matches(21))
            assertFalse(entry.matches(99))
            assertNull(entry.onLeave(true, sdk, 22) { error("Duplicate leave hint") })
            assertTrue(entry.matches(21))
        }
    }

    @Test fun cancellationPreventsADelayedWindowFromTakingTheNextVideo() {
        val entry = VideoPipEntry()
        entry.onLeave(true, 37, 21) { false }
        entry.cancel()
        assertFalse(entry.matches(21))
        assertEquals(22L, entry.onLeave(true, 37, 22) { false })
        assertFalse(entry.matches(21))
        assertTrue(entry.matches(22))
    }
}
