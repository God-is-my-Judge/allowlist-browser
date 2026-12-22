package com.example.allowlistbrowser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabRecoveryTest {
    @Test fun onlyTheAffectedTabPausesAfterItsFirstAutomaticReload() {
        val tab = TabRecovery()
        assertTrue(tab.tryAutomaticReload(0))
        assertFalse(tab.tryAutomaticReload(1))
        assertFalse(tab.tryAutomaticReload(59_999))
        assertTrue(TabRecovery().tryAutomaticReload(59_999))
        assertTrue(tab.tryAutomaticReload(60_000))
        assertFalse(tab.tryAutomaticReload(60_001))
    }
}
