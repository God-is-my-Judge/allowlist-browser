package com.example.allowlistbrowser

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime

internal fun Allowlist.Address.isYouTubeShort() =
    (host == "youtube.com" || host.endsWith(".youtube.com")) &&
        rest.substringBefore('?').substringBefore('#').trimStart('/').substringBefore('/') == "shorts"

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
    private val now: () -> ZonedDateTime? = { ScheduleTime.now() },
    private val timedBlocks: List<TimedEntries> = emptyList(),
    private val generalAccess: TimeGroup? = null,
    private val pause: GeneralAccessPause = GeneralAccessPause.None,
    private val limits: DailyLimits? = null,
    private val youtubeFocus: Boolean = YouTubeFocus.DEFAULT,
    blockUntil: Map<Pages.Page, Instant> = emptyMap(),
    siteBlockUntil: Map<Allowlist.Entry, Instant> = emptyMap(),
) {
    private val temporary = buildList<Pair<Instant, (Allowlist.Address) -> Boolean>> {
        for ((end, entries) in blockUntil.entries.groupBy({ it.value }, { it.key }))
            add(end to Pages(entries)::restricts)
        for ((end, entries) in siteBlockUntil.entries.groupBy({ it.value }, { it.key }))
            add(end to Allowlist(entries)::allows)
    }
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
            generalAccess != null && at == null -> ScheduleTime.UNAVAILABLE
            generalAccess != null && at != null && (pause.activeAt(at.toInstant()) || generalAccess.pausedAt(at)) ->
                "General access is paused."
            generalLimitReached(at) -> "Daily time limit reached."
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

    private fun generalLimitReached(at: ZonedDateTime?) =
        generalAccess != null && at != null && limits?.generalReached(at.toLocalDate()) == true

    private fun generalIsOpen(at: ZonedDateTime?) = at != null &&
        generalAccess?.grantsAccess(at) == true && !pause.activeAt(at.toInstant()) && !generalLimitReached(at)

    fun generalAccessOpen() = generalIsOpen(time())

    /**
     * Try only boundaries where an applicable rule can change. All matching restrictions still win.
     */
    fun nextOpening(url: String): LocalDateTime? {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
        val at = time() ?: return null
        if (pageProblem(address, at) == null) return null
        return boundaries(address, at).firstOrNull { pageProblem(address, it) == null }?.toLocalDateTime()
    }

    /** A missing network sample cannot tell us when a saved tab will reopen. Keep its address
     * with a refusal screen, so a reboot offline does not discard it. Never keep a permanent block. */
    internal fun keepClosedTab(url: String): Boolean {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return false
        if (time() != null) return nextOpening(url) != null
        if (pageProblem(address, null) != ScheduleTime.UNAVAILABLE) return false
        return isListed(address) || generalAccess != null &&
            pause != GeneralAccessPause.Manual && pause != GeneralAccessPause.UntilPin
    }

    /** End a one-time block only at a real reopening of this page. An unrelated general
     * access window, or a second window overlapping the current one, is not a reopening. */
    fun nextScheduledOpening(url: String): ZonedDateTime? = pauseEnd(url, midnightForListed = false)

    /** A listed page with uninterrupted access can still take a break for the rest of today.
     * Never borrow an unrelated general access window or replace a live restriction. */
    internal fun pauseEnd(url: String, midnightForListed: Boolean = true): ZonedDateTime? {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
        val at = now() ?: return null
        if (pageProblem(address, at) != null) return null
        return boundaries(address, at).firstOrNull {
            pageProblem(address, it.minusNanos(1)) != null && pageProblem(address, it) == null
        } ?: if (midnightForListed && isListed(address)) at.toLocalDate().plusDays(1).atStartOfDay(at.zone) else null
    }

    private fun boundaries(address: Allowlist.Address, at: ZonedDateTime): List<ZonedDateTime> {
        val groups = (timed + timedBlocks).filter { it.matches(address) }.map { it.group } +
            listOfNotNull(generalAccess.takeUnless { isListed(address) || pause == GeneralAccessPause.Manual || pause == GeneralAccessPause.UntilPin })
        val opening = (pause as? GeneralAccessPause.UntilOpening)?.opening?.atZone(at.zone)
        val outOfTime = limits?.reached(address, at.toLocalDate()) == true || (!isListed(address) && generalLimitReached(at))
        val reset = if (outOfTime) at.toLocalDate().plusDays(1).atStartOfDay(at.zone) else null
        val expiries = temporary.mapNotNull { (end, matches) ->
            if (end > at.toInstant() && matches(address)) end.atZone(at.zone) else null
        }
        val resumes = groups.mapNotNull { it.pause?.until?.atZone(at.zone) }.filter { it.isAfter(at) }
        return (scheduleBoundaries(groups, at) + listOfNotNull(opening?.takeIf { it.isAfter(at) }, reset) + expiries + resumes).sorted()
    }

    /** A restriction takes precedence over every matching allow rule. */
    fun restriction(url: String): String? {
        val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return null
        val at = time()
        return restriction(address, at) ?: "Daily time limit reached.".takeIf { generalLimitReached(at) && !isListed(address) }
    }

    private fun restriction(address: Allowlist.Address, at: ZonedDateTime? = time()): String? {
        if (youtubeFocus && address.isYouTubeShort()) {
            return "YouTube Shorts are hidden in Admin › Site rules."
        }
        if (blockedSites.allows(address) || blockedPages.restricts(address)) return "On the block list."
        if (at == null) {
            // Unknown after reboot: only the rules which need a clock stay closed.
            return ScheduleTime.UNAVAILABLE.takeIf {
                timed.any { it.matches(address) } || timedBlocks.any { it.matches(address) } ||
                    temporary.any { (_, matches) -> matches(address) }
            }
        }
        val wall = at.toLocalDateTime()
        if (temporary.any { (end, matches) -> at.toInstant() < end && matches(address) })
            return "Temporarily on the block list."
        if (limits?.reached(address, wall.toLocalDate()) == true) return "Daily time limit reached."
        if (timedBlocks.any { it.matches(address) && it.group.isOpen(wall) }) return "On the block list during these hours."
        val closed = timed.firstOrNull { it.matches(address) && !it.group.grantsAccess(at) }?.group ?: return null
        return if (closed.pausedAt(at)) "${closed.name} is paused." else "Outside the hours for ${closed.name}."
    }

    private fun time() = if (timed.isEmpty() && timedBlocks.isEmpty() && generalAccess == null && limits == null &&
        temporary.isEmpty()) null else now()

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
        if (blockedSites.entries.isEmpty() && blockedPages.entries.isEmpty() && at == null &&
            timed.isEmpty() && timedBlocks.isEmpty() && temporary.isEmpty() && generalAccess == null) return false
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
