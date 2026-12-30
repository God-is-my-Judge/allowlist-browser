package com.example.allowlistbrowser

import com.example.allowlistbrowser.BrowserPage.*
import com.example.allowlistbrowser.SettingsActivity.Screen
import com.example.allowlistbrowser.SettingsActivity.Screen.*

/** Search links and the Browser directory open the same detail pages. */
internal enum class BrowserPage(private val originalLabel: String) {
    APPEARANCE("Appearance"), ADDRESS_BAR("Address bar"), TABS("Tabs and site data"),
    NEW_TAB("New tab page"), PRIVACY("Privacy"), MEDIA("Music and video"), VERSES("Verses");

    val label get() = tr(originalLabel)
}

/** Only the position in the catalog travels with a result. Never retain a view, a PIN or a list entry. */
internal data class SettingsSearch(
    val query: String = "",
    val start: Int = query.length,
    val end: Int = start,
    val first: Int = 0,
    val offset: Int = 0,
    val result: SettingLink? = null,
) {
    fun returnsFrom(screen: Screen, pinReturn: Screen, unlocked: Boolean): Boolean {
        val destination = result?.screen ?: return false
        return screen == destination ||
            (screen == ADMIN && !unlocked && destination.admin && pinReturn == destination)
    }
}

private val whitespace = Regex("\\s+")
private fun words(query: String) = query.trim().lowercase().split(whitespace)

/** A catalog of controls, independent of private list contents and of the current PIN session. */
internal data class SettingLink(
    val screen: Screen, val name: String, val anchor: String, val hint: String, val aliases: String,
    val page: BrowserPage? = null,
) {
    private val terms = listOf(name, screen.label, page?.label.orEmpty(), aliases, if (screen.isAdminPage) "admin" else "")
        .joinToString(" ").lowercase()
    fun matches(query: String) = matches(words(query))
    fun matches(words: List<String>) = words.all { it in terms }
}

internal fun List<SettingLink>.matching(query: String): List<SettingLink> {
    if (query.isBlank()) return this
    val terms = words(query)
    return filter { it.matches(terms) }
}

internal fun settingsIndex(safeBrowsing: Boolean, previews: Boolean) = buildList {
    fun item(screen: Screen, name: String, anchor: String = name, hint: String = "", aliases: String = "") {
        add(SettingLink(screen, name, anchor, hint, aliases))
    }
    fun browser(page: BrowserPage, name: String, anchor: String = name, hint: String = "", aliases: String = "") {
        add(SettingLink(BROWSER, name, anchor, hint, aliases, page))
    }
    item(HOME, tr("Browser language"), aliases = "language languages locale")
    item(ADMIN, tr("Admin"), aliases = "unlock lock setup choose pin")
    item(REVIEW, tr("Since last Admin login"), aliases = "time groups report daily average hours max changes usage allowlist conflicts site permissions protected video")
    item(MODE, tr("Browser mode"), aliases = "allowlist only scheduled general access off list")
    item(MODE, tr("Check an address"))
    item(MODE, tr("General access schedule"), tr("Scheduled general access"), aliases = "time group hours")
    item(MODE, tr("Require the PIN for a manual resume"), tr("Scheduled general access"), tr("Enable scheduled general access first"))
    item(HOME, tr("Pause general access"), tr("Pause"), tr("Available with scheduled general access"), "resume pin next opening")
    item(REQUESTS, tr("Requests"), aliases = "approve decline visit review reason title pending")
    item(BLOCK_LIST, tr("Block with a timer"), tr("Block list"), tr("Block › choose an address › Set timer."),
        aliases = "temporary block pause minutes timer site page host")
    item(BLOCK_LIST, tr("Resume a pause"), tr("Block list"), tr("Unlock with the PIN, then tap Resume beside the pause."),
        aliases = "undo temporary block unpause unblock site page group")
    item(GROUPS, tr("Time groups"), aliases = "days windows hours access schedule")
    item(GROUPS, tr("Schedule time zone"), tr("Time groups"), aliases = "clock network time location travel automatic fixed")
    item(GROUPS, tr("Shared daily limit"), tr("Time groups"), tr("Add or edit a time group"), "minutes budget timer cumulative")
    item(GROUPS, tr("Time remaining warning"), tr("Time groups"), tr("Enable a shared daily limit in a group"), "minutes reminder alert")
    item(RULES, tr("YouTube without the pull"), tr("YouTube permissions"), tr("Review visibility and site files"),
        aliases = "focus hide show disable enable youtube shorts comments recommendations related videos search results permissions dependencies thumbnails profile pictures icons playback")
    item(RULES, tr("Helper hosts"), tr("Also allow"), aliases = "extras add pictures scripts styles")
    item(RULES, tr("Protected video and music"), hint = tr("Films and music on sites you choose"),
        aliases = "widevine drm eme prime amazon netflix spotify streaming movies films shows permission")
    item(RULES, tr("Block pictures, scripts and styles from other sites"), aliases = "third party")
    item(RULES, tr("Let listed sites open files you choose"), aliases = "upload picker")
    item(RULES, tr("Allow web downloads"), aliases = "pdf print")
    item(RULES, tr("Allow removing sites without the PIN"))
    item(RULES, tr("Allow blocking sites and pausing groups without the PIN"), aliases = "pause time group allowlisted pages")
    item(RULES, tr("Show pictures"), aliases = "images")
    for (provider in Captcha.entries) item(RULES, provider.label, tr("CAPTCHA checks"), aliases = "captcha robot checks")
    item(PIN, tr("Change PIN"), tr("PIN"), aliases = "password reset")
    item(PIN, tr("Authenticator for site requests"), aliases = "pair setup totp authentication code approval timers remove")
    item(ALLOWLIST, tr("Allowlist"), hint = tr("Allow an address › Duration for timed access. Use the menu beside an entry to pause it."),
        aliases = "add remove list sites pages hours groups order pause allowed temporary allow timer minutes duration block until next opening midnight")
    item(BLOCK_LIST, tr("Block list"), hint = tr("Permanent blocks require the PIN"), aliases = "blocklist add remove sites pages hours")
    item(BLOCK_LIST, tr("Pause a time group"), tr("Pause"), tr("Pause › A time group. Assign it to sites or general access first."),
        aliases = "pause resume stop hours block group scheduled opening")
    item(BLOCK_LIST, tr("Pause this site or host"), tr("Pause"), tr("Use an open site, or the menu beside an allowlist entry."),
        aliases = "temporary block until next opening midnight")
    item(BLOCK_LIST, tr("Pause a page"), tr("Pause"), tr("Pause › This page. Open the page first."),
        aliases = "current video until next opening midnight")
    item(BLOCK_LIST, tr("Block instead"), tr("Paused sites and pages"), tr("Keep a paused address blocked until removed with the PIN."),
        aliases = "temporary permanent pause keep pin")
    item(BLOCK_LIST, tr("Block this site"), tr("Block list"), tr("Block › This site. Open a site first. Includes subdomains."),
        aliases = "block current domain until next scheduled opening temporary permanent")
    item(BLOCK_LIST, tr("Block this host"), tr("Block list"), tr("Block › This host. Only the current host."),
        aliases = "block current exact hostname until next scheduled opening temporary permanent")
    item(BLOCK_LIST, tr("Block an address"), tr("Block list"), tr("Block › Enter an address. Your trusted partner can require the PIN."),
        aliases = "block this page manual URL path video")
    item(ASK, tr("Ask for a site"), aliases = "request reason title pending withdraw")
    item(COPIES, tr("Export a copy"), hint = tr("Include bookmarks if available"), aliases = "backup save lists")
    item(COPIES, tr("Import a copy"), hint = tr("PIN to add or replace"), aliases = "backup shared list merge restore")
    item(HISTORY, tr("Save browsing history"), aliases = "clear delete recent tabs")
    item(DOWNLOADS, tr("Downloads"), hint = tr("Enable web downloads for Print in the menu"), aliases = "files print pdf")
    browser(APPEARANCE, tr("Theme"), aliases = "appearance light dark system")
    browser(APPEARANCE, tr("Use pure black in dark mode"), tr("Theme"), tr("Select System or Dark"), "amoled oled")
    browser(APPEARANCE, tr("Blacken dark website backgrounds"), tr("Theme"), tr("Use pure black in dark mode"), "oled cutoff threshold darken black backgrounds on websites")
    browser(ADDRESS_BAR, tr("Address bar"), aliases = "position top bottom toolbar")
    browser(ADDRESS_BAR, tr("Edit menu"), aliases = "customize reorder hide main more off chevron tools shortcut translate shred save pdf tab groups")
    browser(ADDRESS_BAR, DefaultBrowser.TITLE, aliases = "default apps links")
    browser(ADDRESS_BAR, tr("Hide address bar when scrolling"), aliases = "fullscreen controls auto hide")
    browser(ADDRESS_BAR, tr("Pull down to reload"), aliases = "swipe refresh")
    browser(ADDRESS_BAR, tr("Switch tabs with a swipe"), aliases = "gesture disable swipe left right")
    browser(ADDRESS_BAR, tr("Reverse swipe direction"), hint = tr("Turn on Switch tabs with a swipe"), aliases = "gesture left right")
    browser(ADDRESS_BAR, tr("Complete addresses as you type"), aliases = "autocomplete suggestions")
    browser(ADDRESS_BAR, tr("Address bar search"), hint = tr("Search runs during general access"), aliases = "engine provider brave google duckduckgo")
    browser(APPEARANCE, tr("Web text size"), aliases = "zoom font scale")
    browser(TABS, tr("Reopen tabs from last time"), aliases = "restore startup")
    browser(TABS, tr("Tab groups"), hint = tr("Hold the tab count to group a tab."), aliases = "color filter organize")
    browser(TABS, tr("Open all new tabs in Reader view"), hint = tr("Hold Reader in the menu for this switch"), aliases = "automatic reader mode articles speech audio tts read aloud")
    if (previews) {
        browser(TABS, tr("Tab previews"))
        browser(TABS, tr(SavedPreviews.LABEL), tr("Tab previews"),
            tr("Enable Tab previews and Reopen tabs. Use regular site data without clearing it at startup."),
            "save tab preview pictures images snapshots encrypted restart week")
    }
    browser(TABS, tr("Show temporary tab option"), aliases = "private session")
    browser(TABS, tr("Copy URLs button in Tabs"), aliases = "links markdown")
    browser(TABS, tr("Clear cookies and site data each time"), aliases = "startup delete")
    browser(TABS, tr("Clear cookies and site data now"), aliases = "delete sign out")
    browser(NEW_TAB, tr("New tab page"), aliases = "show first frequent bookmarks order sort")
    browser(NEW_TAB, tr("Reset most-used counts"))
    browser(PRIVACY, tr("Secure DNS"), aliases = "privacy encrypted doh resolver cloudflare google quad9")
    browser(PRIVACY, tr("Skip tracking redirects"), aliases = "privacy")
    browser(PRIVACY, tr("Remove tracking from links you open"), aliases = "privacy")
    browser(PRIVACY, tr("Hide cookie notices"), aliases = "privacy consent")
    browser(PRIVACY, tr("Global Privacy Control"), tr("Ask sites not to sell"), aliases = "gpc share data")
    browser(PRIVACY, tr("Block WebRTC"), aliases = "privacy")
    browser(PRIVACY, tr("Block autoplay"), aliases = "privacy")
    browser(PRIVACY, tr("Stronger fingerprint protection"), aliases = "privacy")
    browser(PRIVACY, tr("Use temporary site data"), aliases = "privacy private cookies")
    browser(PRIVACY, tr("Allow desktop mode"), hint = tr("Open the menu and hold Reload to change this tab."),
        aliases = "mobile user agent this tab long press hold reload per tab")
    browser(PRIVACY, tr("Fit 16:9 game"), tr("Allow desktop mode"), tr("Hold Reload on a desktop tab."), "zoom pinch pan rotation landscape portrait")
    browser(PRIVACY, tr("Ask for desktop sites in new tabs"), tr("Allow desktop mode"), hint = tr("Enable Allow desktop mode first."),
        aliases = "mobile user agent desktop versions of sites")
    if (safeBrowsing) browser(PRIVACY, tr("Google Safe Browsing"), SafeBrowsing.SETTING, aliases = "privacy general access allowlist only")
    browser(MEDIA, tr("Keep playing with the screen locked"), aliases = "music background audio")
    browser(MEDIA, tr("Playback buttons"), aliases = "music video youtube back forward next previous seconds seek skip picture in picture pip")
    browser(MEDIA, tr("Video quality"), aliases = "resolution data")
    browser(MEDIA, tr("YouTube caption size"), aliases = "video cc closed captions subtitles font text")
    browser(MEDIA, tr("Wide videos at the top in full screen"), aliases = "landscape youtube portrait")
    browser(VERSES, tr("Verses"), aliases = "export import markdown bible built in reset")
    browser(VERSES, tr("Keep the same passage all day"), aliases = "daily scripture verse rotation pin new tab bible")
    item(ABOUT, tr("About and licences"), aliases = "information introduction help engine privacy policy licenses")
    item(ABOUT, tr("Copy build details"), aliases = "version signing")
    item(ABOUT, tr("Copy bug report details"), aliases = "crash diagnostics android engine")
}
