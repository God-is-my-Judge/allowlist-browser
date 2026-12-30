package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class LanguagesTest {
    @Test fun allSelectorsResolveOnTheirOwnTerms() {
        assertEquals(36, Languages.names.size)
        for (tag in Languages.names.keys) assertEquals(tag, Messages.match(Locale.forLanguageTag(tag)))
        assertEquals("fil", Messages.match(Locale.forLanguageTag("tl-PH")))
        assertEquals("zh-Hant", Messages.match(Locale.forLanguageTag("zh-TW")))
        assertEquals("zh-Hant", Messages.match(Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals("pa", Messages.match(Locale.forLanguageTag("pa-IN")))
        assertEquals("pt", Messages.match(Locale.forLanguageTag("pt-BR")))
    }

    @Test fun chineseScriptOverridesTheRegionAndUrduDefaultsToArabic() {
        for (tag in listOf("zh", "zh-CN", "zh-SG", "zh-Hans-TW", "zh-Hans-HK"))
            assertEquals(tag, "zh-Hans", Messages.match(Locale.forLanguageTag(tag)))
        for (tag in listOf("zh-MO", "zh-HK", "zh-Hant-CN"))
            assertEquals(tag, "zh-Hant", Messages.match(Locale.forLanguageTag(tag)))
        for (tag in listOf("ur", "ur-IN", "ur-PK", "ur-Arab-IN"))
            assertEquals(tag, "ur-Arab", Messages.match(Locale.forLanguageTag(tag)))
        assertEquals("ur-Deva", Messages.match(Locale.forLanguageTag("ur-Deva-PK")))
        assertEquals(setOf("ar", "fa", "ur-Arab"), Languages.names.keys.filter(Messages::isRtl).toSet())
    }

    @Test fun newLanguageRegionAndScriptTags() {
        for ((locale, tag) in mapOf("am-Ethi-ET" to "am",
            "ja-Jpan-JP" to "ja", "ko-Kore-KR" to "ko", "yo-Latn-NG" to "yo"))
            assertEquals(locale, tag, Messages.match(Locale.forLanguageTag(locale)))
    }

    /** Indonesian waits until its Scripture is settled, under either of its codes. */
    @Test fun indonesianIsHeld() {
        for (tag in listOf("id-ID", "in-ID", "id-Latn-ID")) assertNull(tag, Messages.match(Locale.forLanguageTag(tag)))
    }

    /** Every translated file says on its own that AI made it, and nobody reviewed it. */
    @Test fun translatedFilesSayWhoTranslatedThem() {
        val files = java.io.File("src/main/assets/languages").listFiles()!!.filter { it.name != "en.json" }
        assertEquals(35, files.size)
        for (f in files) assertTrue(f.name, f.readText().startsWith("{\"about\":\"AI translated this app's interface from English."))
        assertTrue(java.io.File("src/main/assets/languages/en.json").readText().contains(Languages.note()))
    }

    /** The published list of Korean corrections has the words the cards really show. */
    @Test fun koreanCorrectionsMatchTheCards() {
        val cards = java.io.File("src/main/assets/languages/ko.json").readText()
        val list = java.io.File("src/main/assets/notices/korean-corrections.md").readText()
        val changes = Regex("(?m)^  이전: (.+)\n  수정: (.+)$").findAll(list).map { it.destructured.toList() }.toList()
        assertEquals(14, changes.size)
        for ((before, after) in changes) {
            assertTrue(after, after in cards)
            assertFalse(before, before in cards)
        }
        assertTrue(cards.contains("corrected as suggested by AI"))
    }

    /** A weak draft is used only when someone chooses it by name. */
    @Test fun weakDraftsWaitForAChoice() {
        assertEquals(8, Languages.weak.size)
        assertTrue(Languages.names.keys.containsAll(Languages.weak))
        for (tag in Languages.names.keys)
            assertEquals(tag, tag.takeIf { it !in Languages.weak }, Languages.forDevice(Locale.forLanguageTag(tag)))
        val offered = Regex("name=\"([^\"]+)\"").findAll(java.io.File("src/main/res/xml/browser_languages.xml").readText())
            .map { it.groupValues[1] }.toList()
        assertEquals(Languages.names.keys.filter { it !in Languages.weak }, offered)
    }

    @Test fun differentScriptsNeedAnExplicitChoice() {
        for (tag in listOf("zh-Latn", "ur-Latn", "id-Arab", "ja-Latn", "am-Latn", "pa-PK", "pa-Arab",
            "ha-Arab", "az", "fr-Cyrl")) assertNull(tag, Messages.match(Locale.forLanguageTag(tag)))
    }

    @Test fun substitutedValuesAreOpaque() {
        val untrusted = "a{1}\\path $5 {0}"
        assertEquals("2 – $untrusted", Messages.fill("{1} – {0}", arrayOf<Any>(untrusted, 2), false))
        assertEquals("\u2068$untrusted\u2069", Messages.fill("{0}", arrayOf(untrusted), true))
        assertEquals("In {3,2}", Messages.fill("In {{0},{1}}", arrayOf(3, 2), false))
        assertEquals("example.org", tr("{0}", "example.org"))
    }

    @Test fun repeatedArabicReferenceDoesNotDiscardASeparatePassageOnExport() {
        val verses = listOf(Verse("يعقوب ٤", "الأول", "SVD", "credit"), Verse("يعقوب ٤", "الثاني", "SVD", "credit"))
        val section = Verses.Section("SVD", "credit", verses)
        assertEquals(listOf(section), Verses.parseMarkdown(Verses.toMarkdown(listOf(section))))
    }

    @Test fun indonesianSourceLabelsSurviveExportAndImport() {
        val verses = listOf("Galatia 5:1 (TSI)", "Mazmur 16:1 (TL)").map { Verse(it, "body", "IDTSITL", "credit") }
        val section = Verses.Section("IDTSITL", "credit", verses)
        val back = Verses.parseMarkdown(Verses.toMarkdown(listOf(section))).single()
        assertEquals(verses.map { it.ref }, back.verses.map { it.displayRef() })
    }

    @Test fun localizedHeadingsKeepTheirOwnReferences() {
        val v = Verse("Juan 15 (RVR 1909)", "body", "RVR09", heading = "excerpt")
        assertEquals(v.ref, v.displayRef())
        assertEquals("John 15 (CSB)", Verse("John 15", "body").displayRef())
        assertEquals("SVD", Verse("مرجع", "body", "SVD", heading = "title").translation)
    }
}
