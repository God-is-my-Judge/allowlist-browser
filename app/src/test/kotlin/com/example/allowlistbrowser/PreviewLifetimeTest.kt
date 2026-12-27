package com.example.allowlistbrowser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewLifetimeTest {
    @Test fun aShortSwitchKeepsPreviewsAndStartsNoTimerWhileReading() {
        val life = PreviewLifetime()
        assertTrue(life.visible)
        life.hide(100)
        assertFalse(life.visible)
        assertTrue(life.returnInTime(100 + PreviewLifetime.AWAY_MS - 1))
        assertTrue(life.visible)
        assertTrue(life.returnInTime(3 * PreviewLifetime.AWAY_MS))
    }

    @Test fun repeatedNotificationsCannotExtendTheDeadline() {
        val life = PreviewLifetime()
        life.hide(0)
        life.hide(PreviewLifetime.AWAY_MS - 1)
        assertFalse(life.returnInTime(15 * 60_000L))
        assertTrue(life.visible)
    }

    @Test fun aSuspendedProcessMustExpireBeforeReuseAndTheNextSwitchStartsFresh() {
        val life = PreviewLifetime()
        life.hide(1)
        assertFalse(life.returnInTime(10 * PreviewLifetime.AWAY_MS))
        life.hide(11 * PreviewLifetime.AWAY_MS)
        assertTrue(life.returnInTime(11 * PreviewLifetime.AWAY_MS + 500))
    }
}
