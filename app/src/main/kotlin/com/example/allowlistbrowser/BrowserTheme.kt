package com.example.allowlistbrowser

/** The phone can change the active palette without changing either saved choice. */
internal data class BrowserTheme(val mode: Mode, val pureBlack: Boolean) {
    enum class Mode(val key: String, private val originalLabel: String) {
        SYSTEM("system", "Follow system"),
        LIGHT("light", "Light"),
        DARK("dark", "Dark");

        val label get() = tr(originalLabel)
    }

    enum class Palette { LIGHT, DARK, BLACK }

    fun palette(systemDark: Boolean): Palette = when {
        mode == Mode.LIGHT || (mode == Mode.SYSTEM && !systemDark) -> Palette.LIGHT
        pureBlack -> Palette.BLACK
        else -> Palette.DARK
    }

    companion object {
        const val MODE_PREF = "theme"
        const val BLACK_PREF = "pure-black"

        // Older versions saved "dark" and "black" as separate themes. Preserve both
        // explicit choices, and default to pure black for a new or system theme.
        fun from(saved: String?, pureBlack: Boolean?): BrowserTheme {
            val mode = when (saved) {
                "black", "dark" -> Mode.DARK
                "light" -> Mode.LIGHT
                else -> Mode.SYSTEM
            }
            return BrowserTheme(mode, pureBlack ?: (saved != "dark"))
        }
    }
}
