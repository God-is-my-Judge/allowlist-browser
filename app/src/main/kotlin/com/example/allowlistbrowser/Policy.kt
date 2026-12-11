package com.example.allowlistbrowser

import java.time.LocalDateTime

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
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
    private val timedBlocks: List<TimedEntries> = emptyList(),
    private val generalAccess: TimeGroup? = null,
    private val generalPaused: Boolean = false,
    /** The phone's time zone, for clock changes in [nextOpening]. */
    private val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    private val companions = Allowlist(pages.companions() + Pages.companionsOfSites(sites.entries))
    private val companionPages = Pages(pages.companionPages() + Pages.companionPagesOfSites(sites.entries))

    fun allowsPage(url: String) = pageProblem(url) == null

    fun pageProblem(url: String): String? {
        val address = Allowlist.parseAddress(url, assumeHttps = false)
            ?: return if (OtherApps.forAnotherApp(url)) OtherApps.REFUSED else "Not on the list."
        return pageProblem(address, time())
    }

    private fun pageProblem(address: Allowlist.Address, at: LocalDateTime?): String? {
        return restriction(address, at) ?: when {
            isListed(address) || generalIsOpen(at) -> null
            generalAccess != null && !generalPaused -> "Outside general access hours."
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

    private fun generalIsOpen(at: LocalDateTime?) = !generalPaused && at != null && generalAccess?.isOpen(at) == true

    fun generalAccessOpen() = generalIsOpen(time())

    /**
     * Try only boundaries where an applicable rule can change. All matching restrictions still win.
     * Times are the phone's wall clock in [zone]: a boundary inside the hour skipped when clocks go
     * forward is tried at the first minute after the jump instead (or the next week's, if the rules
     * are still closed then). In the hour repeated when clocks go back, the first one counts.
     */
    fun nextOpening(url: String): LocalDateTime? {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
        val at = time() ?: return null
        if (pageProblem(address, at) == null) return null
        val groups = (timed + timedBlocks).filter { it.matches(address) }.map { it.group } +
            listOfNotNull(generalAccess.takeUnless { generalPaused })
        val ahead = groups.flatMap { it.weekMinutes }.flatMap { listOf(it.first, it.last + 1) }
            .map { Math.floorMod(it - at.weekMinute() - 1, MINUTES_PER_WEEK) + 1 }
            .distinct().sorted()
        // Two weeks of boundaries, so one lost to a clock change still finds next week's.
        return (ahead + ahead.map { it + MINUTES_PER_WEEK }).asSequence()
            .map { realTime(at.withSecond(0).withNano(0).plusMinutes(it.toLong())) }
            .filter { it > at }
            .firstOrNull { pageProblem(address, it) == null }
    }

    /** [wall], or if the clocks skip it in [zone], the first wall time after the jump. */
    private fun realTime(wall: LocalDateTime): LocalDateTime =
        if (zone.rules.getValidOffsets(wall).isNotEmpty()) wall
        else zone.rules.getTransition(wall)?.dateTimeAfter ?: wall

    /** A restriction takes precedence over every matching allow rule. */
    fun restriction(url: String): String? =
        Allowlist.parseAddress(url, assumeHttps = false)?.let { restriction(it) }

    private fun restriction(address: Allowlist.Address, at: LocalDateTime? = time()): String? {
        if (blockedSites.allows(address) || blockedPages.restricts(address)) return "On the block list."
        if (at != null && timedBlocks.any { it.matches(address) && it.group.isOpen(at) }) return "On the block list during these hours."
        val closed = at?.let { t -> timed.firstOrNull { it.matches(address) && !it.group.isOpen(t) } }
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

    private fun topRestricted(top: String?, at: LocalDateTime?): Boolean {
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
