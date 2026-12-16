package com.example.allowlistbrowser

import java.time.LocalDateTime
import java.time.ZonedDateTime

class TimedEntries(val group: TimeGroup, private val sites: Allowlist, private val pages: Pages) {
    fun matches(address: Allowlist.Address) = sites.allows(address) || pages.restricts(address)
}

/**
 * What may load. Plain Kotlin (unit-tested); used for page loads (MainActivity) and for
 * every other request the engine makes (the built-in guard in assets/guard).
 *
 *  - a page (top-level address, link, redirect, new-window request): its host must be on
 *    [sites], or the address must be one of the single [pages]
 *  - a frame (a page shown inside a page): its host must be on [sites], or the address must be one
 *    of the [pages], or a CAPTCHA check that's switched on. Helper hosts never count for frames:
 *    an embedded page can be browsed, so it's a page, and they're for parts only.
 *  - anything else (pictures, scripts, styles, fetch, WebSockets...): on [sites], the host of one
 *    of the [pages], a CAPTCHA check that's switched on, or a helper: [resourcesToo], the media
 *    host of a listed site or page ([Pages.companionsOf], such as bcbits.com for Bandcamp), or a
 *    host allowed for the page it's part of ([scoped]: only when that page is the one showing);
 *    with [blockOtherSites] off, any web address
 *
 * WebSocket addresses (ws:, wss:) are judged as the matching http:, https: address.
 * A blob: address (data a page made itself, such as a file it opened and turned into a
 * picture or a frame) is judged by the site that made it; it is never allowed as a page.
 */
class Policy(
    private val sites: Allowlist,
    private val resourcesToo: Allowlist,
    private val blockOtherSites: Boolean = true,
    private val pages: Pages = Pages(emptyList()),
    /** Hosts allowed only as parts of particular pages: (is this the page?, its extra hosts). */
    private val scoped: List<Pair<(String) -> Boolean, Allowlist>> = emptyList(),
    private val captcha: Set<Captcha> = emptySet(),
    private val blockedSites: Allowlist = Allowlist(emptyList()),
    private val blockedPages: Pages = Pages(emptyList()),
    private val timed: List<TimedEntries> = emptyList(),
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val timedBlocks: List<TimedEntries> = emptyList(),
    private val generalAccess: TimeGroup? = null,
    private val pause: GeneralAccessPause = GeneralAccessPause.None,
) {
    private val companions = Allowlist(pages.companions() + Pages.companionsOfSites(sites.entries))
    private val companionPages = Pages(pages.companionPages() + Pages.companionPagesOfSites(sites.entries))

    fun allowsPage(url: String) = pageProblem(url) == null

    fun pageProblem(url: String): String? {
        val address = Allowlist.parseAddress(url, assumeHttps = false)
            ?: return if (OtherApps.forAnotherApp(url)) OtherApps.REFUSED else "Not on the list."
        return pageProblem(address, time())
    }

    private fun pageProblem(address: Allowlist.Address, at: ZonedDateTime?): String? {
        return restriction(address, at) ?: when {
            isListed(address) || generalIsOpen(at) -> null
            generalAccess != null && at != null && pause.activeAt(at.toInstant()) -> "General access is paused."
            generalAccess != null -> "Outside general access hours."
            else -> "Not on the list."
        }
    }

    private fun isListed(address: Allowlist.Address) = sites.allows(address) || pages.allows(address)

    /**
     * Where a download may come from: an address that opens now because it's on the list (its
     * blocks and hours still apply). Never one that opens only because general access is open.
     */
    fun allowsDownload(url: String): Boolean {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return false
        return isListed(address) && restriction(address, time()) == null
    }

    private fun generalIsOpen(at: ZonedDateTime?) = at != null &&
        generalAccess?.isOpen(at.toLocalDateTime()) == true && !pause.activeAt(at.toInstant())

    fun generalAccessOpen() = generalIsOpen(time())

    /**
     * Try only boundaries where an applicable rule can change. All matching restrictions still win.
     */
    fun nextOpening(url: String): LocalDateTime? {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
        val at = time() ?: return null
        if (pageProblem(address, at) == null) return null
        val groups = (timed + timedBlocks).filter { it.matches(address) }.map { it.group } +
            listOfNotNull(generalAccess.takeUnless { pause == GeneralAccessPause.Manual || pause == GeneralAccessPause.UntilPin })
        val opening = (pause as? GeneralAccessPause.UntilOpening)?.opening?.atZone(at.zone)
        val candidates = scheduleBoundaries(groups, at) + listOfNotNull(opening?.takeIf { it.isAfter(at) })
        return candidates.sorted().firstOrNull { pageProblem(address, it) == null }?.toLocalDateTime()
    }

    /** A restriction takes precedence over every matching allow rule. */
    fun restriction(url: String): String? =
        Allowlist.parseAddress(url, assumeHttps = false)?.let { restriction(it) }

    private fun restriction(address: Allowlist.Address, at: ZonedDateTime? = time()): String? {
        if (blockedSites.allows(address) || blockedPages.restricts(address)) return "On the block list."
        val wall = at?.toLocalDateTime() ?: return null
        if (timedBlocks.any { it.matches(address) && it.group.isOpen(wall) }) return "On the block list during these hours."
        val closed = timed.firstOrNull { it.matches(address) && !it.group.isOpen(wall) }
        return closed?.let { "Outside the hours for ${it.group.name}." }
    }

    private fun time() = if (timed.isEmpty() && timedBlocks.isEmpty() && generalAccess == null) null else now()

    /**
     * A part of a page. [top] is the address of the page in the tab, when known: hosts allowed for
     * one page count only there. Unknown (null): only the rules for every page apply.
     */
    fun allowsPart(url: String, top: String? = null): Boolean = allowsEmbedded(url, top, frame = false)

    private fun allowsEmbedded(url: String, top: String?, frame: Boolean): Boolean {
        val blob = isBlob(url)
        val u = web(if (blob) url.substring(5) else url)
        val a = Allowlist.parseAddress(u, assumeHttps = false) ?: return false
        val at = time()
        if (restriction(a, at) != null || topRestricted(top, at)) return false
        if (generalIsOpen(at)) return true
        if (sites.allows(a) || captcha.any { it.allows(u) }) return true
        // Same-site assets can live anywhere on the host. An embedded page still needs its path.
        if (if (frame && !blob) pages.allows(a) else pages.hasHost(a)) return true
        // Helpers are for pictures, scripts and sound. A page shown inside a page can be browsed, so
        // it needs the list, as Admin says.
        if (frame) return false
        if (resourcesToo.allows(a) || companions.allows(a) || companionPages.allows(a)) return true
        if (top != null && scoped.isNotEmpty() && allowsPage(top) && scoped.any { (owns, hosts) -> owns(top) && hosts.allows(a) }) return true
        return !blob && !blockOtherSites
    }

    /** A frame inside a page: an empty or inline one, or a part this policy allows. */
    fun allowsFrame(url: String, top: String? = null): Boolean =
        if (url == "about:blank" || url == "about:srcdoc") !topRestricted(top, time())
        else allowsEmbedded(url, top, frame = true)

    private fun topRestricted(top: String?, at: ZonedDateTime?): Boolean {
        if (blockedSites.entries.isEmpty() && blockedPages.entries.isEmpty() && at == null) return false
        val address = top?.let { Allowlist.parseAddress(it, assumeHttps = false) } ?: return false
        return restriction(address, at) != null ||
            (generalAccess != null && !generalIsOpen(at) && !isListed(address))
    }

    private fun isBlob(url: String) = url.regionMatches(0, "blob:", 0, 5, ignoreCase = true)

    private fun web(url: String): String = when {
        url.regionMatches(0, "wss://", 0, 6, ignoreCase = true) -> "https://" + url.substring(6)
        url.regionMatches(0, "ws://", 0, 5, ignoreCase = true) -> "http://" + url.substring(5)
        else -> url
    }
}
