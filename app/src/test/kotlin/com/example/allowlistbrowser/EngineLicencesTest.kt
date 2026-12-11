package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineLicencesTest {
    @Test fun indexPreservesTheBundledMozillaLicenceTexts() {
        val asset = File("src/main/assets/${EngineLicences.ASSET}").readText()
        val mozilla = asset.substringAfter("\nLicenses\n").substringBefore("\nAdditional bundled engine notice: ")
        val index = EngineLicences.mozillaIndex(mozilla)
        assertEquals("Mozilla Public License 2.0", index[1].title)
        assertEquals("Trademarks", index.last().title)

        val original = mozilla.substringAfter("          License\n").trim()
        val fromIndex = index.drop(1).joinToString("\n") { it.title + "\n" + it.text }
        val whitespace = Regex("\\s+")
        assertEquals(original.replace(whitespace, " "), fromIndex.replace(whitespace, " "))
    }

    @Test fun anIncompleteIndexFallsBackToTheCompleteText() {
        val incomplete = """
            Licenses

            Mozilla Public License 2.0

            Another License
                      Name
                      Paths
                      License

            Mozilla Public License 2.0

            The original notice.
        """.trimIndent()
        assertTrue(EngineLicences.mozillaIndex(incomplete).isEmpty())
    }
}
