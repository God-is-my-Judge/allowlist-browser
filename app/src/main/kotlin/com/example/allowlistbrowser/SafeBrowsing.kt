package com.example.allowlistbrowser

/**
 * Google Safe Browsing. Each browser mode has its own switch in Settings & More › Browser ›
 * Privacy ([pref]). By default it's off with Allowlist only (every site is one the list chose) and
 * on with general access (sites off the list can open then); a mode's saved choice wins ([on]).
 * Before the switch was split, one choice covered both modes; if it was used, both start from it.
 * Plain Kotlin, unit-tested; MainActivity hands the provider to the engine.
 *
 * - **Its notice comes first.** Google asks that people see what it shares before it's on, so
 *   the general access confirmation shows it, with a ticked box to leave it off.
 *
 * - **Our own key.** The engine has Mozilla's key built in, but a Google API key identifies the
 *   app using it, and its owner must keep other apps from using it (Google APIs Terms 4.b.1). So
 *   this browser uses the makers' key, read at build time from outside the repository
 *   (~/.allowlist-release/safebrowsing-key; open-source projects may not embed keys). A build
 *   without one never offers the setting and never contacts Google.
 * - **Local-list mode (v5).** The engine downloads Google's lists of address hashes and checks
 *   pages on the phone. Only when an address's hash matches a list does it send Google the first
 *   few bytes of that hash to confirm. No real-time lookups, no global cache (it exists only to
 *   serve real-time lookups), no download checks, no data sharing. Google ends support for v4 on
 *   2027-03-31; Firefox moved to v5 local lists in Mozilla bug 1999969, and this follows it.
 * - **Our list stays in charge.** Safe Browsing can only stop a page the list would open; it
 *   never opens anything. Its warnings follow Google's rules: hedged wording, "Advisory provided
 *   by Google" linked to the advisory, and a notice that the information can't be guaranteed.
 */
object SafeBrowsing {
    /** The single switch from before it was split by mode: both modes start from its choice ([saved]). */
    const val PREF = "safe-browsing"
    const val PREF_ALLOWLIST_ONLY = "safe-browsing-allowlist-only"
    const val PREF_GENERAL_ACCESS = "safe-browsing-general-access"
    /** The one host the engine needs: list downloads and hash checks (v5 hashLists:batchGet, hashes:search). */
    const val HOST = "safebrowsing.googleapis.com"
    const val ADVISORY = "https://developers.google.com/safe-browsing/v4/advisory"
    const val ATTRIBUTION = "Advisory provided by Google"
    private const val KEY_PLACEHOLDER = "%GOOGLE_SAFEBROWSING_API_KEY%"

    // The engine's error codes (WebRequestError.ERROR_SAFEBROWSING_*).
    const val MALWARE = 39
    const val UNWANTED = 55
    const val HARMFUL = 71
    const val PHISHING = 87

    /** A Google API key: "AIza" and 35 more letters, digits, "-" or "_". */
    fun validKey(key: String?): Boolean = key != null && Regex("AIza[0-9A-Za-z_-]{35}").matches(key)

    /** [template] (one of the engine's provider addresses) with our key in place of Mozilla's. */
    fun withKey(template: String, key: String): String {
        require(validKey(key)) { "not a Google API key" }
        return template.replace(KEY_PLACEHOLDER, key)
    }

    /**
     * The engine's preferences: the lists download only while Safe Browsing is on, through v5
     * only while it's on. (The engine's own defaults keep downloading the phishing and malware
     * lists even with the warnings off.)
     */
    fun enginePrefs(on: Boolean): Map<String, Any> = mapOf(
        "browser.safebrowsing.phishing.enabled" to on,
        "browser.safebrowsing.malware.enabled" to on,
        "browser.safebrowsing.features.phishing.update" to on,
        "browser.safebrowsing.features.malware.update" to on,
        "browser.safebrowsing.downloads.enabled" to false,
        "browser.safebrowsing.downloads.remote.enabled" to false,
        "browser.safebrowsing.features.downloads.update" to false,
        "browser.safebrowsing.provider.google5.enabled" to on,
        "browser.safebrowsing.globalCache.enabled" to false,
        "browser.safebrowsing.features.globalCache.update" to false,
        "browser.safebrowsing.provider.google4.dataSharing.enabled" to false,
    )

    /** The switch for one browser mode: general access set or not ([generalAccess]). */
    fun pref(generalAccess: Boolean) = if (generalAccess) PREF_GENERAL_ACCESS else PREF_ALLOWLIST_ONLY

    /**
     * The choice saved for [generalAccess]'s mode, else the old single switch's, else null (never
     * used). [get] reads one saved switch, null if it was never set.
     */
    fun saved(get: (String) -> Boolean?, generalAccess: Boolean): Boolean? = get(pref(generalAccess)) ?: get(PREF)

    /** On or off in a mode: its saved choice ([saved]) if there is one, else on exactly while general access is set. */
    fun on(saved: Boolean?, generalAccess: Boolean): Boolean = saved ?: generalAccess

    /** What Settings says next to the switch, before it's turned on (Google asks for this). */
    const val SETTING = "Check sites with Google Safe Browsing"
    /** The two switches under [SETTING], one per browser mode. */
    const val SWITCH_ALLOWLIST_ONLY = "With Allowlist only"
    const val SWITCH_GENERAL_ACCESS = "With general access"
    const val SETTING_NOTE = "Shares limited information with Google, to warn before a page Google has reported as " +
        "deceptive or harmful, even one on your list. It can only stop a page, never open one. Each browser mode has " +
        "its own switch. Unless you change them, it's off with Allowlist only, where every site is one you chose, " +
        "and on with general access, when sites off your list can open.\n\n" +
        "The browser downloads Google's lists every so often and checks addresses on this phone. When an address " +
        "matches, it sends Google a short piece of a scrambled form of the address (never the address) to " +
        "confirm. Google sees your IP address when the browser connects.\n\n" +
        "Google can't guarantee its information is complete and error-free: some risky sites aren't reported, " +
        "and some safe ones are reported by mistake."

    /** In the general access confirmation, above a ticked box, before it turns on with general access. */
    const val WITH_GENERAL_ACCESS = "General access opens sites that aren't on the list, so a deceptive or harmful " +
        "one is more likely. Google Safe Browsing comes on with it, to warn before pages Google has reported. Untick " +
        "to leave it off. Either way, it can be changed any time in Settings & More › Browser › Privacy."

    /** The warning shown instead of a page Safe Browsing stopped. */
    fun warning(code: Int): String {
        val what = when (code) {
            PHISHING -> "Suspected deceptive site. Google Safe Browsing reports that this page may try to " +
                "trick you into giving away passwords or other personal information, or into installing software."
            MALWARE -> "This page may harm your phone. Google Safe Browsing reports that it may try to install " +
                "malicious software that can steal or delete personal information."
            UNWANTED -> "This page may try to install unwanted software. Google Safe Browsing reports that it " +
                "may offer programs that make changes you didn't ask for."
            HARMFUL -> "This page may harm your phone. Google Safe Browsing reports that it may offer " +
                "potentially harmful apps."
            else -> "This page may be unsafe. Google Safe Browsing reported it."
        }
        return "$what The browser didn't open it.\n\n" +
            "Google can't guarantee its information is complete and error-free: some safe pages are reported by " +
            "mistake. If you're sure this one is safe, Safe Browsing can be turned off in ⋮ › Settings & More › " +
            "Browser › Privacy."
    }
}
