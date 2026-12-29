package com.example.allowlistbrowser

import com.example.allowlistbrowser.BrowserPage.*
import com.example.allowlistbrowser.SettingsActivity.Screen
import com.example.allowlistbrowser.SettingsActivity.Screen.*

/** Search links and the Browser directory open the same detail pages. */
internal enum class BrowserPage(val label: String) {
    APPEARANCE("Appearance"), ADDRESS_BAR("Address bar"), TABS("Tabs and site data"),
    NEW_TAB("New tab page"), PRIVACY("Privacy"), MEDIA("Music and video"), VERSES("Verses"),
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
    item(ADMIN, "Admin", aliases = "unlock lock setup choose pin")
    item(REVIEW, "Since last Admin login", aliases = "time groups report daily average hours max changes usage allowlist conflicts")
    item(MODE, "Browser mode", aliases = "allowlist only scheduled general access off list")
    item(MODE, "Check an address")
    item(MODE, "General access schedule", "Scheduled general access", aliases = "time group hours")
    item(MODE, "Require the PIN for a manual resume", "Scheduled general access", "Enable scheduled general access first")
    item(HOME, "Pause general access", "Pause", "Available with scheduled general access", "resume pin next opening")
    item(REQUESTS, "Requests", aliases = "approve decline visit review reason title pending")
    item(BLOCK_LIST, "Resume a pause", "Block list", "Unlock with the PIN, then tap Resume beside the pause.",
        aliases = "undo temporary block unpause unblock site page group")
    item(GROUPS, "Time groups", aliases = "days windows hours access schedule")
    item(GROUPS, "Schedule time zone", "Time groups", aliases = "clock network time location travel automatic fixed")
    item(GROUPS, "Shared daily limit", "Time groups", "Add or edit a time group", "minutes budget timer cumulative")
    item(GROUPS, "Time remaining warning", "Time groups", "Enable a shared daily limit in a group", "minutes reminder alert")
    item(RULES, "YouTube without the pull", "YouTube", aliases = "focus hide disable youtube shorts comments recommendations related videos")
    item(RULES, "Helper hosts", "Also allow", aliases = "extras add pictures scripts styles")
    item(RULES, "Block pictures, scripts and styles from other sites", aliases = "third party")
    item(RULES, "Let listed sites open files you choose", aliases = "upload picker")
    item(RULES, "Allow web downloads", aliases = "pdf print")
    item(RULES, "Allow removing sites without the PIN")
    item(RULES, "Allow blocking sites and pausing groups without the PIN", aliases = "pause time group allowlisted pages")
    item(RULES, "Show pictures", aliases = "images")
    for (provider in Captcha.entries) item(RULES, provider.label, "CAPTCHA checks", aliases = "captcha robot checks")
    item(PIN, "Change PIN", "PIN", aliases = "password reset")
    item(PIN, "Authenticator for site requests", aliases = "pair setup totp authentication code approval remove")
    item(ALLOWLIST, "Allowlist", hint = "Use the menu beside an allowed entry to pause it. Adding access requires approval.",
        aliases = "add remove list sites pages hours groups order pause allowed temporary block until next opening midnight")
    item(BLOCK_LIST, "Block list", hint = "PIN to remove blocks", aliases = "blocklist add remove sites pages hours")
    item(BLOCK_LIST, "Pause a time group", "Pause", "Pause › A time group. Assign it to sites or general access first.",
        aliases = "pause resume stop hours block group scheduled opening")
    item(BLOCK_LIST, "Pause this site or host", "Pause", "Use an open site, or the menu beside an allowlist entry.",
        aliases = "temporary block until next opening midnight")
    item(BLOCK_LIST, "Pause a page", "Pause", "Pause › This page. Open the page first.",
        aliases = "current video until next opening midnight")
    item(BLOCK_LIST, "Block instead", "Paused sites and pages", "Keep a paused address blocked until removed with the PIN.",
        aliases = "temporary permanent pause keep pin")
    item(BLOCK_LIST, "Block this site", "Block list", "Block › This site. Open a site first. Includes subdomains.",
        aliases = "block current domain until next scheduled opening temporary permanent")
    item(BLOCK_LIST, "Block this host", "Block list", "Block › This host. Only the current host.",
        aliases = "block current exact hostname until next scheduled opening temporary permanent")
    item(BLOCK_LIST, "Block an address", "Block list", "Block › Enter an address. Your trusted partner can require the PIN.",
        aliases = "block this page manual URL path video")
    item(ASK, "Ask for a site", aliases = "request reason title pending withdraw")
    item(COPIES, "Export a copy", hint = "Include bookmarks if available", aliases = "backup save lists")
    item(COPIES, "Import a copy", hint = "PIN to add or replace", aliases = "backup shared list merge restore")
    item(HISTORY, "Save browsing history", aliases = "clear delete recent tabs")
    item(DOWNLOADS, "Downloads", hint = "Enable web downloads for Print in the menu", aliases = "files print pdf")
    browser(APPEARANCE, "Theme", aliases = "appearance light dark system")
    browser(APPEARANCE, "Use pure black in dark mode", "Theme", "Select System or Dark", "amoled oled")
    browser(APPEARANCE, "Blacken dark website backgrounds", "Theme", "Use pure black in dark mode", "oled cutoff threshold darken black backgrounds on websites")
    browser(ADDRESS_BAR, "Address bar", aliases = "position top bottom toolbar")
    browser(ADDRESS_BAR, "Edit menu", aliases = "customize reorder hide main more off chevron tools shortcut translate shred save pdf tab groups")
    browser(ADDRESS_BAR, DefaultBrowser.TITLE, aliases = "default apps links")
    browser(ADDRESS_BAR, "Hide address bar when scrolling", aliases = "fullscreen controls auto hide")
    browser(ADDRESS_BAR, "Pull down to reload", aliases = "swipe refresh")
    browser(ADDRESS_BAR, "Switch tabs with a swipe", aliases = "gesture disable swipe left right")
    browser(ADDRESS_BAR, "Reverse swipe direction", hint = "Turn on Switch tabs with a swipe", aliases = "gesture left right")
    browser(ADDRESS_BAR, "Complete addresses as you type", aliases = "autocomplete suggestions")
    browser(ADDRESS_BAR, "Address bar search", hint = "Search runs during general access", aliases = "engine provider brave google duckduckgo")
    browser(APPEARANCE, "Web text size", aliases = "zoom font scale")
    browser(TABS, "Reopen tabs from last time", aliases = "restore startup")
    browser(TABS, "Tab groups", hint = "Hold the tab count to group a tab.", aliases = "color filter organize")
    browser(TABS, "Open all new tabs in Reader view", hint = "Hold Reader in the menu for this switch", aliases = "automatic reader mode articles speech audio tts read aloud")
    if (previews) {
        browser(TABS, "Tab previews")
        browser(TABS, SavedPreviews.LABEL, "Tab previews",
            "Enable Tab previews and Reopen tabs. Use regular site data without clearing it at startup.",
            "save tab preview pictures images snapshots encrypted restart week")
    }
    browser(TABS, "Show temporary tab option", aliases = "private session")
    browser(TABS, "Copy URLs button in Tabs", aliases = "links markdown")
    browser(TABS, "Clear cookies and site data each time", aliases = "startup delete")
    browser(TABS, "Clear cookies and site data now", aliases = "delete sign out")
    browser(NEW_TAB, "New tab page", aliases = "show first frequent bookmarks order sort")
    browser(NEW_TAB, "Reset most-used counts")
    browser(PRIVACY, "Secure DNS", aliases = "privacy encrypted doh resolver cloudflare google quad9")
    browser(PRIVACY, "Skip tracking redirects", aliases = "privacy")
    browser(PRIVACY, "Remove tracking from links you open", aliases = "privacy")
    browser(PRIVACY, "Hide cookie notices", aliases = "privacy consent")
    browser(PRIVACY, "Global Privacy Control", "Ask sites not to sell", aliases = "gpc share data")
    browser(PRIVACY, "Block WebRTC", aliases = "privacy")
    browser(PRIVACY, "Block autoplay", aliases = "privacy")
    browser(PRIVACY, "Stronger fingerprint protection", aliases = "privacy")
    browser(PRIVACY, "Use temporary site data", aliases = "privacy private cookies")
    browser(PRIVACY, "Allow desktop mode", hint = "Open the menu and hold Reload to change this tab.",
        aliases = "mobile user agent this tab long press hold reload per tab")
    browser(PRIVACY, "Fit 16:9 game", "Allow desktop mode", "Hold Reload on a desktop tab.", "zoom pinch pan rotation landscape portrait")
    browser(PRIVACY, "Ask for desktop sites in new tabs", "Allow desktop mode", hint = "Enable Allow desktop mode first.",
        aliases = "mobile user agent desktop versions of sites")
    if (safeBrowsing) browser(PRIVACY, "Google Safe Browsing", SafeBrowsing.SETTING, aliases = "privacy general access allowlist only")
    browser(MEDIA, "Keep playing with the screen locked", aliases = "music background audio")
    browser(MEDIA, "Playback buttons", aliases = "music video youtube back forward next previous seconds seek skip picture in picture pip")
    browser(MEDIA, "Video quality", aliases = "resolution data")
    browser(MEDIA, "YouTube caption size", aliases = "video cc closed captions subtitles font text")
    browser(MEDIA, "Wide videos at the top in full screen", aliases = "landscape youtube portrait")
    browser(VERSES, "Verses", aliases = "export import markdown bible built in reset")
    browser(VERSES, "Keep the same passage all day", aliases = "daily scripture verse rotation pin new tab bible")
    item(ABOUT, "About and licences", aliases = "information introduction help engine privacy policy licenses")
    item(ABOUT, "Copy build details", aliases = "version signing")
    item(ABOUT, "Copy bug report details", aliases = "crash diagnostics android engine")
}
