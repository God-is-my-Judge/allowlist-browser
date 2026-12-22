package com.example.allowlistbrowser

import com.example.allowlistbrowser.BrowserTheme.Mode
import com.example.allowlistbrowser.BrowserTheme.Palette
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserThemeTest {
    @Test fun defaultFollowsThePhoneWithPureBlackAtNight() {
        for (saved in listOf(null, "system", "unknown")) {
            val theme = BrowserTheme.from(saved, null)
            assertEquals(Mode.SYSTEM, theme.mode)
            assertEquals(Palette.LIGHT, theme.palette(systemDark = false))
            assertEquals(Palette.BLACK, theme.palette(systemDark = true))
        }
    }

    @Test fun regularDarkAlsoFollowsThePhone() {
        val theme = BrowserTheme.from("system", false)
        assertEquals(Palette.LIGHT, theme.palette(systemDark = false))
        assertEquals(Palette.DARK, theme.palette(systemDark = true))
    }

    @Test fun fixedThemesIgnoreThePhoneAndLightKeepsTheDarkPreference() {
        for (black in listOf(true, false)) {
            val light = BrowserTheme.from("light", black)
            val dark = light.copy(mode = Mode.DARK)
            for (night in listOf(true, false)) {
                assertEquals(Palette.LIGHT, light.palette(night))
                assertEquals(if (black) Palette.BLACK else Palette.DARK, dark.palette(night))
            }
            assertEquals(dark, BrowserTheme.from(dark.mode.key, dark.pureBlack))
        }
    }

    @Test fun previousExplicitThemesKeepTheirBackgrounds() {
        assertEquals(BrowserTheme(Mode.DARK, false), BrowserTheme.from("dark", null))
        assertEquals(BrowserTheme(Mode.DARK, true), BrowserTheme.from("black", null))
        assertEquals(BrowserTheme(Mode.LIGHT, true), BrowserTheme.from("light", null))
    }
}
