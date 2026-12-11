package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeBrowsingTest {
    private val hosts = Allowlist(listOf(Entry("wikipedia.org", subdomains = true))).entries
    private val key = "AIza" + "a".repeat(35)   // shaped like a Google key; not a real one

    private fun pref(yaml: String, name: String) = yaml.lines().first { it.trim().startsWith("$name:") }.substringAfter(": ")
    private fun decodedPac(yaml: String) =
        java.net.URLDecoder.decode(pref(yaml, "network.proxy.autoconfig_url").trim('"').substringAfter(","), "UTF-8")

    @Test fun offMeansNoListsAndNoGoogleHost() {
        val y = GeckoConfig.yaml(hosts)
        for (p in listOf("phishing.enabled", "malware.enabled", "features.phishing.update", "features.malware.update"))
            assertEquals("browser.safebrowsing.$p", "false", pref(y, "browser.safebrowsing.$p"))
        assertFalse(decodedPac(y).contains(SafeBrowsing.HOST))
    }

    @Test fun onDownloadsListsAndLetsTheEngineReachOnlyGooglesListHost() {
        val y = GeckoConfig.yaml(hosts, safeBrowsing = true)
        for (p in listOf("phishing.enabled", "malware.enabled", "features.phishing.update", "features.malware.update"))
            assertEquals("browser.safebrowsing.$p", "true", pref(y, "browser.safebrowsing.$p"))
        val pac = decodedPac(y)
        assertTrue(pac.contains("e=['${SafeBrowsing.HOST}']"))
        assertTrue(pac.endsWith("return 'PROXY 127.0.0.1:9';}"))
        assertFalse("no other Google host", pac.contains("safebrowsing.google.com"))
    }

    @Test fun neverDownloadChecksDataSharingOrGlobalCache() {
        for (on in listOf(false, true)) {
            val y = GeckoConfig.yaml(hosts, safeBrowsing = on)
            assertEquals("false", pref(y, "browser.safebrowsing.downloads.enabled"))
            assertEquals("false", pref(y, "browser.safebrowsing.downloads.remote.enabled"))
            assertEquals("false", pref(y, "browser.safebrowsing.provider.google4.dataSharing.enabled"))
            assertEquals("false", pref(y, "browser.safebrowsing.globalCache.enabled"))
            assertEquals("false", pref(y, "browser.safebrowsing.features.globalCache.update"))
        }
    }

    @Test fun v5OnlyWhileOn() {
        assertEquals("false", pref(GeckoConfig.yaml(hosts), "browser.safebrowsing.provider.google5.enabled"))
        assertEquals("true", pref(GeckoConfig.yaml(hosts, safeBrowsing = true), "browser.safebrowsing.provider.google5.enabled"))
    }

    @Test fun blocksStillWinOverGooglesHost() {
        val pac = GeckoConfig.pac(hosts + Entry(SafeBrowsing.HOST), listOf(Entry("googleapis.com", subdomains = true)))
        assertTrue(pac.indexOf("return 'PROXY 127.0.0.1:9';") < pac.indexOf("return 'DIRECT';"))
    }

    @Test fun ourKeyReplacesTheEnginesPlaceholder() {
        // The engine's v5 provider addresses (GeckoView 161), list downloads and hash checks.
        for (url in listOf(
            "https://safebrowsing.googleapis.com/v5/hashLists:batchGet?key=%GOOGLE_SAFEBROWSING_API_KEY%",
            "https://safebrowsing.googleapis.com/v5/hashes:search?key=%GOOGLE_SAFEBROWSING_API_KEY%",
        )) {
            val keyed = SafeBrowsing.withKey(url, key)
            assertTrue(keyed.endsWith("?key=$key"))
            assertTrue(keyed.startsWith("https://${SafeBrowsing.HOST}/v5/"))
            assertFalse(keyed.contains("%GOOGLE_SAFEBROWSING_API_KEY%"))
        }
    }

    @Test fun onlyAKeyShapedLikeGooglesCounts() {
        assertTrue(SafeBrowsing.validKey(key))
        for (bad in listOf(null, "", "no-google-safebrowsing-api-key", "AIza" + "a".repeat(34), "$key ", "AIza" + "a".repeat(34) + "&"))
            assertFalse("“$bad”", SafeBrowsing.validKey(bad))
    }

    @Test fun warningsFollowGooglesRules() {
        for (code in listOf(SafeBrowsing.PHISHING, SafeBrowsing.MALWARE, SafeBrowsing.UNWANTED, SafeBrowsing.HARMFUL, 0)) {
            val w = SafeBrowsing.warning(code)
            assertTrue("hedged: $w", Regex("\\b(may|Suspected)\\b").containsMatchIn(w))
            assertTrue("no guarantee: $w", w.contains("can't guarantee"))
            assertTrue("names Google: $w", w.contains("Google Safe Browsing"))
        }
        assertTrue(SafeBrowsing.SETTING_NOTE.contains("can't guarantee"))
        assertTrue(SafeBrowsing.SETTING_NOTE.contains("reported by mistake"))
        assertEquals("https://developers.google.com/safe-browsing/v4/advisory", SafeBrowsing.ADVISORY)
    }

    @Test fun onByDefaultOnlyWithGeneralAccessUntilTheSwitchIsUsed() {
        assertEquals(false, SafeBrowsing.on(saved = null, generalAccess = false))
        assertEquals(true, SafeBrowsing.on(saved = null, generalAccess = true))
        // A mode's saved choice wins over its default.
        assertEquals(false, SafeBrowsing.on(saved = false, generalAccess = true))
        assertEquals(true, SafeBrowsing.on(saved = true, generalAccess = false))
    }

    /** Each mode's switch, as MainActivity reads it: [saved] holds what has been saved. */
    private fun onIn(saved: Map<String, Boolean>, generalAccess: Boolean) =
        SafeBrowsing.on(SafeBrowsing.saved({ saved[it] }, generalAccess), generalAccess)

    @Test fun eachModeHasItsOwnSwitch() {
        assertEquals("safe-browsing-allowlist-only", SafeBrowsing.pref(generalAccess = false))
        assertEquals("safe-browsing-general-access", SafeBrowsing.pref(generalAccess = true))
        // Nothing saved: off with Allowlist only, on with general access.
        assertFalse(onIn(emptyMap(), generalAccess = false))
        assertTrue(onIn(emptyMap(), generalAccess = true))
        // On with Allowlist only leaves general access at its default, and the other way round.
        val allowlistOn = mapOf(SafeBrowsing.PREF_ALLOWLIST_ONLY to true)
        assertTrue(onIn(allowlistOn, generalAccess = false)); assertTrue(onIn(allowlistOn, generalAccess = true))
        val generalOff = mapOf(SafeBrowsing.PREF_GENERAL_ACCESS to false)
        assertFalse(onIn(generalOff, generalAccess = true)); assertFalse(onIn(generalOff, generalAccess = false))
        // The case this exists for: on during general access, off again with Allowlist only.
        val split = mapOf(SafeBrowsing.PREF_ALLOWLIST_ONLY to false, SafeBrowsing.PREF_GENERAL_ACCESS to true)
        assertFalse(onIn(split, generalAccess = false)); assertTrue(onIn(split, generalAccess = true))
    }

    @Test fun theOldSingleSwitchCarriesIntoBothUntilEachIsChanged() {
        for (old in listOf(false, true)) {
            val legacy = mapOf(SafeBrowsing.PREF to old)
            assertEquals(old, onIn(legacy, generalAccess = false))
            assertEquals(old, onIn(legacy, generalAccess = true))
            // A mode's own switch wins over the old one; the other mode keeps the old choice.
            val changed = legacy + (SafeBrowsing.pref(generalAccess = false) to !old)
            assertEquals(!old, onIn(changed, generalAccess = false))
            assertEquals(old, onIn(changed, generalAccess = true))
        }
        assertEquals(null, SafeBrowsing.saved({ null }, generalAccess = true))
    }
}
