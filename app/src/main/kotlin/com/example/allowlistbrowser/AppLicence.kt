package com.example.allowlistbrowser

/** The app's own licence text (notices/app-licence.txt), shaped for a phone screen. */
internal object AppLicence {
    /** Joins each paragraph's hard-wrapped lines; blank lines still separate paragraphs. */
    fun reflow(text: String): String =
        text.trim().split(Regex("\n[ \t]*\n")).joinToString("\n\n") { it.trim().replace(Regex("[ \t]*\n[ \t]*"), " ") }
}
