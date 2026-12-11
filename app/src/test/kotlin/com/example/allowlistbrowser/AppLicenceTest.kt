package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppLicenceTest {
    private fun project(path: String) = listOf(File(path), File("../$path")).first { it.exists() }.readText()

    @Test fun theAppShowsNoticesTermsAndTheGplItself() {
        val shown = project("app/src/main/assets/notices/app-licence.txt")
        val terms = project("NOTICE").substringBefore("Not covered by that licence:").trim()
        assertTrue("the app's licence must start with NOTICE's terms", shown.startsWith(terms))
        assertTrue(shown.contains("The original Allowlist Browser is at https://github.com/God-is-my-Judge/allowlist-browser"))
        assertTrue(shown.contains("GNU GENERAL PUBLIC LICENSE") && shown.contains("Version 3, 29 June 2007"))
        assertTrue(shown.contains("END OF TERMS AND CONDITIONS"))
    }

    @Test fun reflowJoinsWrappedLinesButKeepsParagraphs() {
        assertEquals("One two three.\n\nFour five.", AppLicence.reflow("  One two\n   three.\n\n  Four\nfive.\n"))
    }
}
