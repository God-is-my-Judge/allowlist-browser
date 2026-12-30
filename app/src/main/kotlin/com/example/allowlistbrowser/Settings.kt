package com.example.allowlistbrowser

import java.time.Instant
import java.time.LocalDate

/**
 * Everything the PIN protects: the list and the switches. Plain Kotlin, unit-tested.
 *
 * Saved as a few lines of text (app-private storage, see [Store]):
 *
 *     site *.blueletterbible.org
 *     page https://sovereigngracemusic.bandcamp.com/album/prayers-of-the-saints-live
 *     also cdnjs.cloudflare.com
 *     home                                (no longer used; kept for older copies)
 *     block-other-sites true
 *     allow-files true
 *     user-may-remove true
 *     with https://x.bandcamp.com/album/y *.bcbits.com    (a host for that page's parts only)
 *     captcha turnstile hcaptcha
 *     load-pictures true
 *     protected-video *.example.org	2026-12-29    (may play protected films and music, and since when)
 *
 * Reading is strict: a file that can't be read in full gives null, and the app then
 * falls back to the starter list rather than to anything looser.
 */
data class Settings(
    /** Sites whose pages may open ("*.x.org" = with its subdomains). */
    val sites: List<Allowlist.Entry>,
    /** Hosts allowed for pictures, scripts and styles only, never as pages (not even inside one). */
    val alsoAllow: List<Allowlist.Entry> = emptyList(),
    /**
     * A home page, from older versions. No longer used: with no tabs open the browser starts on a
     * new tab. Still read and written so saved lists and copies stay compatible.
     */
    val home: String,
    /** Off = pictures, scripts and styles may come from any site (pages, and pages inside pages, are still checked). */
    val blockOtherSites: Boolean = true,
    /** Pages on the list may ask for a file from the phone; you choose it in Android's picker. */
    val allowFiles: Boolean = true,
    /** Single pages (and the pages under them) whose sites aren't otherwise on the list. */
    val pages: List<Pages.Page> = emptyList(),
    /** Anyone may take sites and pages off the list (Settings, no PIN). Only the PIN adds them. */
    val userMayRemove: Boolean = true,
    /**
     * Hosts allowed only for one site or page, for its pictures, scripts and sound (never as pages).
     * Keyed by the owner: a site as written in the list ("*.x.org") or a page's address.
     */
    val extras: Map<String, List<Allowlist.Entry>> = emptyMap(),
    /** CAPTCHA checks switched on. */
    val captcha: Set<Captcha> = emptySet(),
    /** Off: pictures don't load on any site (text only). */
    val loadPictures: Boolean = true,
    val timeGroups: List<TimeGroup> = emptyList(),
    /** An entry as written in [owners] to the name of its time group. */
    val hours: Map<String, String> = emptyMap(),
    val blockedSites: List<Allowlist.Entry> = emptyList(),
    val blockedPages: List<Pages.Page> = emptyList(),
    val userMayBlock: Boolean = true,
    val generalAccessGroup: String? = null,
    val blockHours: Map<String, String> = emptyMap(),
    /** Entries with known insertion order, newest first. Older files have no mixed order. */
    val recentAllowed: List<String> = emptyList(),
    val recentBlocked: List<String> = emptyList(),
    val youtubeFocus: Boolean = YouTubeFocus.DEFAULT,
    /** One-time blocks are independent of weekly blocks, including ones for the same address. */
    val blockUntil: Map<Pages.Page, Instant> = emptyMap(),
    val siteBlockUntil: Map<Allowlist.Entry, Instant> = emptyMap(),
    /** Sites that may play protected video and music, and the day the PIN allowed it. Opens no address. */
    val protectedVideo: Map<Allowlist.Entry, LocalDate> = emptyMap(),
    /** Local grants stay separate from permanent entries, their hours, and backups. */
    val allowUntil: Map<Request, Instant> = emptyMap(),
    /** Null preserves the original player permissions until Admin reviews them. */
    val youtubeFiles: Set<YouTubeFile>? = null,
) {
    internal val activeYouTubeFiles get() = youtubeFiles ?: YouTubeFile.original
    fun sitesList() = Allowlist(sites)
    fun alsoAllowList() = Allowlist(alsoAllow)
    fun pagesList() = Pages(pages)
    fun usesStartingSites() = sites.toSet() == starter.sites.toSet() && pages.toSet() == starter.pages.toSet()

    fun policy(
        pause: GeneralAccessPause = GeneralAccessPause.None,
        zone: java.time.ZoneId? = null,
        limits: DailyLimits? = null,
        now: () -> java.time.ZonedDateTime? = { ScheduleTime.now(zone ?: ScheduleTime.zone) },
    ): Policy =
        Policy(
            sites = sitesList(), resourcesToo = alsoAllowList(), blockOtherSites = blockOtherSites, pages = pagesList(),
            scoped = liveExtras().map { (owner, hosts) -> ownerTest(owner) to Allowlist(hosts) }, captcha = captcha,
            blockedSites = Allowlist(permanentBlockedSites()), blockedPages = Pages(permanentBlockedPages()),
            timed = timedAllows(), now = now, timedBlocks = timedEntries(blockHours, Pages.Page::readBlock),
            blockUntil = blockUntil, siteBlockUntil = siteBlockUntil, allowUntil = allowUntil,
            generalAccess = group(generalAccessGroup), pause = pause, limits = limits,
            youtubeFocus = youtubeFocus, youtubeFiles = activeYouTubeFiles,
            protectedVideo = Allowlist(protectedVideo.keys.toList()),
        )

    fun allowingProtectedVideo(site: Allowlist.Entry, day: LocalDate) =
        if (site in protectedVideo) this else copy(protectedVideo = protectedVideo + (site to day))

    fun withoutProtectedVideo(site: Allowlist.Entry) = copy(protectedVideo = protectedVideo - site)

    fun group(name: String?) = timeGroups.firstOrNull { it.name == name }
    internal fun timedAllows() = timedEntries(hours)

    private fun timedEntries(
        assignments: Map<String, String>, page: (String) -> Pages.Page? = Pages.Page::parse,
    ): List<TimedEntries> {
        val byGroup = assignments.entries.groupBy({ it.value }, { it.key })
        return timeGroups.mapNotNull { group ->
            val entries = byGroup[group.name] ?: return@mapNotNull null
            TimedEntries(group, Allowlist(entries.mapNotNull(Allowlist.Entry::parse)),
                Pages(entries.mapNotNull(page)))
        }
    }

    /** Path blocks need per-address part checks. Schedules also need a fresh answer for the clock. */
    fun needsFreshDecisions() = hasSchedules() || blockedPages.isNotEmpty()

    fun hasSchedules() = hours.isNotEmpty() || blockHours.isNotEmpty() || generalAccessGroup != null ||
        blockUntil.isNotEmpty() || siteBlockUntil.isNotEmpty() || allowUntil.isNotEmpty()

    internal fun temporaryBlocks() = buildMap<Request, Instant> {
        for ((site, until) in siteBlockUntil) put(Request.Site(site), until)
        for ((page, until) in blockUntil) put(Request.Page(page), until)
    }

    /** Keep both lists and any weekly block intact. Never shorten a previously saved pause. */
    internal fun withTemporaryBlock(r: Request, until: Instant): Settings {
        if (temporaryBlocks()[r]?.let { it >= until } == true) return this
        return when (r) {
            is Request.Site -> copy(siteBlockUntil = siteBlockUntil + (r.entry to until))
            is Request.Page -> {
                require(r.page in pages || r in allowUntil || Pages.Page.currentForBlock(r.page.url) == r.page)
                copy(blockUntil = blockUntil + (r.page to until))
            }
            is Request.Extra -> this
        }
    }

    internal fun withoutTemporaryBlock(r: Request): Settings = when (r) {
        is Request.Site -> copy(siteBlockUntil = siteBlockUntil - r.entry)
        is Request.Page -> copy(blockUntil = blockUntil - r.page)
        is Request.Extra -> this
    }

    fun withoutExpiredBlocks(at: Instant? = ScheduleTime.read()): Settings {
        if (at == null) return this
        if (allowUntil.values.none { it <= at } && blockUntil.values.none { it <= at } && siteBlockUntil.values.none { it <= at } &&
            timeGroups.none { it.pause?.activeAt(at) == false }) return this
        return copy(
            allowUntil = allowUntil.filterValues { it > at },
            blockUntil = blockUntil.filterValues { it > at },
            siteBlockUntil = siteBlockUntil.filterValues { it > at },
            timeGroups = timeGroups.map {
                if (it.pause?.activeAt(at) == false) it.copy(pause = null) else it
            },
        )
    }

    fun permanentBlockedSites() = blockedSites.filter { show(it) !in blockHours }
    private fun permanentBlockedPages() = blockedPages.filter { it.url !in blockHours }

    fun scheduledBlockedSites() = groupSites(blockedSites, blockHours)
    fun scheduledAllowedSites() = groupSites(sites, hours).filter { it.first.windows.isNotEmpty() || it.first.pause != null }

    private fun groupSites(entries: List<Allowlist.Entry>, assignments: Map<String, String>): List<Pair<TimeGroup, List<Allowlist.Entry>>> =
        entries.groupBy { assignments[show(it)] }.mapNotNull { (name, entries) ->
            group(name)?.let { it to entries }
        }

    fun usesGroup(name: String) = generalAccessGroup == name || name in hours.values || name in blockHours.values

    fun withGroupPause(group: TimeGroup, pause: GroupPause?) =
        copy(timeGroups = timeGroups.map { if (it == group) it.copy(pause = pause) else it })

    fun replacingGroup(old: TimeGroup?, new: TimeGroup): Settings {
        if (old == null) return copy(timeGroups = timeGroups + new)
        fun rename(name: String) = if (name == old.name) new.name else name
        return copy(timeGroups = timeGroups.map { if (it == old) new.copy(pause = old.pause) else it },
            hours = hours.mapValues { (_, name) -> rename(name) },
            blockHours = blockHours.mapValues { (_, name) -> rename(name) },
            generalAccessGroup = generalAccessGroup?.let(::rename))
    }

    fun assigning(owner: String, group: TimeGroup?): Settings =
        copy(hours = if (group == null) hours - owner else hours + (owner to group.name))

    fun editingGroup(old: TimeGroup?, edited: TimeGroup, members: Set<String>): Settings {
        val changed = replacingGroup(old, edited)
        val others = changed.hours.filterValues { it != edited.name }
        return changed.copy(hours = others + members.associateWith { edited.name })
    }

    fun assigningBlock(r: Request, group: TimeGroup?): Settings =
        copy(blockHours = if (group == null) blockHours - r.listKey else blockHours + (r.listKey to group.name))

    fun allowedEntries(): List<Request> = sites.map { Request.Site(it) } + pages.map { Request.Page(it) }

    /** Merge only selected allowlist entries. The source's access rules never replace local rules here. */
    fun addingFrom(other: Settings, selected: Set<String>): Settings {
        val add = other.allowedEntries().filter { it.listKey in selected && !covers(it) && !explicitlyBlocks(it) }
        return copy(sites = (sites + add.filterIsInstance<Request.Site>().map { it.entry }).distinct(),
            pages = (pages + add.filterIsInstance<Request.Page>().map { it.page }).distinct())
    }

    fun blockedEntries(): List<Request> = blockedSites.map { Request.Site(it) } + blockedPages.map { Request.Page(it) }

    /** Taking an entry off the list must not open a way around its limit through another rule. */
    fun canRemoveWithoutPin(r: Request): Boolean {
        if (!userMayRemove) return false
        val group = group(hours[r.listKey]) ?: return true
        if (group.pause != null) return false
        // A weekly window can narrow a wider grant even when daily minutes are off.
        if (group.activeLimit == null && group.windows.isEmpty()) return true
        if (generalAccessGroup != null) return false
        // Removing the hours must not expose a second, temporary route to the same page.
        if (allowUntil.isNotEmpty() && temporaryAddresses().overlapsAllowlist(r)) return false
        return when (r) {
            is Request.Site -> {
                val scope = Allowlist(listOf(r.entry))
                sites.none { it != r.entry && (scope.allowsHost(it.host) || Allowlist(listOf(it)).allowsHost(r.entry.host)) } &&
                    pages.none { scope.allowsHost(it.host) }
            }
            is Request.Page -> !sitesList().allowsHost(r.page.host) && pages.none { other ->
                other != r.page && (Pages(listOf(other)).allows(r.page.url) || Pages(listOf(r.page)).allows(other.url))
            }
            is Request.Extra -> false
        }
    }

    fun withoutAllow(r: Request): Settings = when (r) {
        is Request.Site -> copy(sites = sites - r.entry)
        is Request.Page -> copy(pages = pages - r.page)
        is Request.Extra -> this
    }.keepingHomeValid()

    fun withBlock(r: Request, move: Boolean = true): Settings {
        val added = when (r) {
            is Request.Site -> copy(blockedSites = (blockedSites + r.entry).distinct(), siteBlockUntil = siteBlockUntil - r.entry)
            is Request.Page -> copy(blockedPages = (blockedPages + r.page).distinct(), blockUntil = blockUntil - r.page)
            is Request.Extra -> return this
        }.assigningBlock(r, null)
        // A stronger block retires grants it fully covers. A narrow block
        // still leaves the rest of a wider approved site usable.
        val kept = added.copy(allowUntil = allowUntil.filterKeys { !added.explicitlyBlocks(it) })
        return if (move) kept.withoutAllow(r) else kept
    }

    fun withoutBlock(r: Request): Settings = when (r) {
        is Request.Site -> copy(blockedSites = blockedSites - r.entry)
        is Request.Page -> copy(blockedPages = blockedPages - r.page)
        is Request.Extra -> this
    }.keepingHomeValid()

    fun orderedEntries(blocked: Boolean, alphabetical: Boolean): List<Request> {
        val entries = if (blocked) blockedEntries() else allowedEntries()
        if (alphabetical) return entries.sortedWith(compareBy<Request> { it.name }.thenBy { it.listKey })
        val indexed = entries.associateBy { it.listKey }
        val recent = (if (blocked) recentBlocked else recentAllowed).mapNotNull(indexed::get)
        return recent + (entries - recent.toSet())
    }

    fun recordingAdditions(old: Settings): Settings {
        fun order(previous: List<Request>, current: List<Request>, recent: List<String>): List<String> {
            val added = (current - previous.toSet()).map { it.listKey }.asReversed()
            return (added + recent).distinct()
        }
        return copy(recentAllowed = order(old.allowedEntries(), allowedEntries(), recentAllowed),
            recentBlocked = order(old.blockedEntries(), blockedEntries(), recentBlocked))
    }

    /** During the first wait, a pending list can deny a starting entry but cannot open one. */
    /**
     * For a copy replacing [old]: a group with the same name keeps the limit ID it has here, so an
     * older or edited copy doesn't give back minutes already used today.
     */
    fun keepingLimitIds(old: Settings): Settings {
        val taken = timeGroups.mapNotNull { it.limit?.id }.toMutableSet()
        return copy(timeGroups = timeGroups.map { group ->
            val limit = group.limit
            val id = old.timeGroups.firstOrNull { it.name.equals(group.name, ignoreCase = true) }?.limit?.id
            if (limit == null || id == null || !taken.add(id)) group else group.copy(limit = limit.copy(id = id))
        })
    }

    fun withPendingBlocks(pending: Settings?): Settings = if (pending == null) this else copy(
        blockedSites = pending.blockedSites, blockedPages = pending.blockedPages, blockHours = pending.blockHours,
        blockUntil = pending.blockUntil, siteBlockUntil = pending.siteBlockUntil,
        timeGroups = pending.timeGroups.filter { it.name in pending.blockHours.values },
    )

    fun accessStatus(
        pause: GeneralAccessPause, at: java.time.ZonedDateTime? = ScheduleTime.now(), limits: DailyLimits? = null,
    ): String =
        when {
            generalAccessGroup == null -> tr("Allowlist only")
            at == null -> tr("Allowlist only · waiting for network time")
            pause.activeAt(at.toInstant()) || group(generalAccessGroup)?.pausedAt(at) == true ->
                tr("Allowlist only · general access paused")
            limits?.generalReached(at.toLocalDate()) == true -> tr("Allowlist only · daily limit reached")
            group(generalAccessGroup)?.isOpen(at.toLocalDateTime()) == true -> tr("General access · {0}", generalAccessGroup)
            else -> tr("Allowlist only · outside scheduled hours")
        }

    private fun Allowlist.Entry.covers(target: Allowlist.Entry) =
        (target.host == host || subdomains && target.host.endsWith(".$host")) && (!target.subdomains || subdomains)

    fun explicitlyBlocks(r: Request): Boolean = when (r) {
        is Request.Site -> permanentBlockedSites().any { it.covers(r.entry) }
        is Request.Page -> Allowlist.parseAddress(r.page.url)?.let {
            Allowlist(permanentBlockedSites()).allows(it) || Pages(permanentBlockedPages()).restricts(it)
        } == true
        is Request.Extra -> explicitlyBlocks(Request.Site(r.entry))
    }

    /** Used to block an address covered by a broader rule, even outside its group hours. */
    fun listsAddress(url: String) = sitesList().allows(url) || pagesList().allows(url)

    /** A site includes its subdomains. A host always keeps every label, including www.
     * If the site boundary is unclear, offer only the exact host. */
    internal fun currentBlockTargets(host: String?): List<Request.Site> {
        val exact = host?.let(Allowlist::normalizeHost) ?: return emptyList()
        val site = WholeSite.of(exact)?.let { Request.Site(Allowlist.Entry(it, subdomains = true)) }
        return listOfNotNull(site, Request.Site(Allowlist.Entry(exact))).filterNot { target ->
            explicitlyBlocks(target) || siteBlockUntil.keys.any { it.covers(target.entry) }
        }
    }

    /** Pass only the block target to Settings. An existing item rule may be needed to
     * find the right schedule, but never copy arbitrary query data or fragments. */
    internal fun pageForBlocking(url: String): String? {
        val target = Pages.Page.currentForBlock(url) ?: return null
        val item = (pages + allowUntil.keys.filterIsInstance<Request.Page>().map { it.page }).firstOrNull { it.query.isNotEmpty() && Pages(listOf(it)).allows(url) }
        return (item ?: target).url.takeIf { it.length <= 8192 }
    }

    private fun temporaryAddresses() = Settings(
        sites = allowUntil.keys.filterIsInstance<Request.Site>().map { it.entry },
        pages = allowUntil.keys.filterIsInstance<Request.Page>().map { it.page }, home = "",
    )

    internal fun overlapsAllowlist(target: Request): Boolean =
        overlapsSaved(target) || allowUntil.isNotEmpty() && temporaryAddresses().overlapsSaved(target)

    private fun overlapsSaved(target: Request): Boolean = when (target) {
        is Request.Site -> {
            val scope = Allowlist(listOf(target.entry))
            sitesList().allowsHost(target.name) || sites.any { scope.allowsHost(it.host) } ||
                pages.any { scope.allowsHost(it.host) }
        }
        is Request.Page -> {
            val scope = Pages(listOf(target.page))
            listsAddress(target.page.url) || pages.any { page ->
                if (Allowlist.parseAddress(page.url)?.let(scope::restricts) == true) return@any true
                if (page.host != target.page.host) return@any false
                // Two selectors can overlap without either containing the other, e.g. id=1 and part=2.
                if (page.query.isEmpty() || target.page.query.isEmpty()) return@any false
                val combined = Allowlist.parseAddress(page.url + "&" + target.page.query) ?: return@any false
                scope.restricts(combined) && Pages(listOf(page)).allows(combined)
            }
        }
        is Request.Extra -> false
    }

    fun blockTarget(input: String, requireAllowed: Boolean = true): Request? {
        // A page is blocked whatever follows "?" in it, unless that names the item ([Pages.Page.parseForBlock]).
        val parsed = Request.parse(input)?.let { r ->
            if (r !is Request.Page) r
            else Pages.Page.parseForBlock(input)?.let { Request.Page(it) }
                ?: Allowlist.parseAddress(input)?.takeIf { it.port == null }?.let { Request.Site(Allowlist.Entry(it.host, subdomains = true)) }
        } ?: return null
        val target = if (parsed is Request.Site && !input.trim().startsWith("*.")) {
            Request.Site(parsed.entry.copy(subdomains = false))
        } else parsed
        return target.takeIf { (!requireAllowed || covers(it)) && !explicitlyBlocks(it) }
    }

    /** Every host the engine may connect to: the sites, "also allow", the single pages, their companions and extras, and the CAPTCHA checks. */
    fun allHosts(): List<Allowlist.Entry> = (sites + alsoAllow + pages.map { Allowlist.Entry(it.host) } +
        SiteResources(sitesList(), pagesList(), activeYouTubeFiles).hosts +
        liveExtras().values.flatten() + captcha.flatMap { it.hosts }).distinct()

    /** The owners extras can belong to: each site as written, and each page's address. */
    fun owners(): List<String> = sites.map { show(it) } + pages.map { it.url }

    /** Extras whose site or page is still on the list. */
    fun liveExtras(): Map<String, List<Allowlist.Entry>> {
        if (extras.isEmpty()) return emptyMap()
        val validOwners = owners().toHashSet()
        return extras.filter { (owner, hosts) -> owner in validOwners && hosts.isNotEmpty() }
    }

    /** The site or page on the list that [url] belongs to: a single page first, else a site. */
    fun ownerOf(url: String): String? =
        pages.firstOrNull { Pages(listOf(it)).allows(url) }?.url ?: sites.firstOrNull { Allowlist(listOf(it)).allows(url) }?.let { show(it) }

    fun withExtra(owner: String, e: Allowlist.Entry): Settings =
        if (owner !in owners() || e in extras[owner].orEmpty()) this else copy(extras = extras + (owner to extras[owner].orEmpty() + e))

    fun withoutExtra(owner: String, e: Allowlist.Entry): Settings = copy(extras = extras + (owner to extras[owner].orEmpty() - e))

    /** What's wrong with these settings, in words, or null if they can be saved. An empty list is fine: nothing opens. */
    fun problem(): String? {
        timeGroups.firstNotNullOfOrNull { it.problem() }?.let { return it }
        if (timeGroups.map { it.name.lowercase() }.distinct().size != timeGroups.size) return tr("Time group names must be different.")
        val names = timeGroups.map { it.name }.toSet()
        val allowed = owners().toHashSet()
        val blocked = blockedEntries().mapTo(HashSet()) { it.listKey }
        if (hours.values.any { it !in names } || !allowed.containsAll(hours.keys)) return tr("A time group assignment has no matching site, page or group.")
        val limitIds = timeGroups.mapNotNull { it.limit?.id }
        if (limitIds.distinct().size != limitIds.size) return tr("Duplicate daily time limit.")
        if (timeGroups.any { it.windows.isEmpty() && (generalAccessGroup == it.name || it.name in blockHours.values) }) {
            return tr("General access and timed blocks need at least one time window.")
        }
        if (generalAccessGroup != null && generalAccessGroup !in names) return tr("Choose a time group for general access.")
        if (blockHours.values.any { it !in names } || !blocked.containsAll(blockHours.keys)) {
            return tr("A timed block has no matching address or time group.")
        }
        if (!allowed.containsAll(recentAllowed) || !blocked.containsAll(recentBlocked)) {
            return tr("A list order contains an address that isn't on the list.")
        }
        if (allowUntil.any { (target, end) -> target is Request.Extra || end.toEpochMilli() <= 0 ||
                Request.decode(target.encode()).singleOrNull() != target }) return tr("Invalid temporary permission.")
        if (home.isEmpty()) return null
        val a = Allowlist.parseAddress(home) ?: return tr("The home page isn't a web address.")
        if (!allowsHome(a.url)) return tr("The home page must be on one of the listed sites or pages.")
        return null
    }

    private fun allowsHome(url: String) = listsAddress(url)

    /** Remove metadata for entries that are no longer on either list. */
    fun keepingHomeValid(): Settings {
        val allowed = owners().toHashSet()
        val blocked = blockedEntries().mapTo(HashSet()) { it.listKey }
        return copy(
            allowUntil = allowUntil.filterKeys { !covers(it) && !explicitlyBlocks(it) },
            home = home.takeIf { it.isEmpty() || allowsHome(it) }.orEmpty(),
            hours = hours.filterKeys { it in allowed },
            extras = liveExtras(),
            blockHours = blockHours.filterKeys { it in blocked },
            recentAllowed = recentAllowed.filter { it in allowed },
            recentBlocked = recentBlocked.filter { it in blocked },
        )
    }

    /** With [r] added to the list (approving a request). */
    fun adding(r: Request): Settings = when (r) {
        is Request.Site -> if (r.entry in sites) this else copy(sites = sites + r.entry)
        is Request.Page -> if (r.page in pages) this else copy(pages = pages + r.page)
        is Request.Extra -> withExtra(r.owner, r.entry)
    }.let { updated ->
        if (allowUntil.isEmpty()) updated else updated.copy(allowUntil = allowUntil.filterKeys { !updated.covers(it) })
    }

    /** Whether [r] would add nothing: already allowed. */
    fun covers(r: Request): Boolean = when (r) {
        is Request.Site -> if (!r.entry.subdomains) sitesList().allowsHost(r.entry.host)
            else sites.any { it.subdomains && (r.entry.host == it.host || r.entry.host.endsWith("." + it.host)) }
        is Request.Page -> listsAddress(r.page.url)
        is Request.Extra -> r.owner in owners() && (r.entry in extras[r.owner].orEmpty() || alsoAllowList().allowsHost(r.entry.host))
    }

    fun encode(): String = buildString {
        for (e in sites) append("site ").append(show(e)).append('\n')
        for (p in pages) append("page ").append(p.url).append('\n')
        for (e in alsoAllow) append("also ").append(show(e)).append('\n')
        append("home ").append(home).append('\n')
        append("block-other-sites ").append(blockOtherSites).append('\n')
        append("allow-files ").append(allowFiles).append('\n')
        append("user-may-remove ").append(userMayRemove).append('\n')
        for ((owner, hosts) in liveExtras()) for (e in hosts) append("with ").append(owner).append(' ').append(show(e)).append('\n')
        if (captcha.isNotEmpty()) append("captcha ").append(Captcha.values().filter { it in captcha }.joinToString(" ") { it.key }).append('\n')
        append("load-pictures ").append(loadPictures).append('\n')
        // Save both choices. Older files omitted the setting when it was off.
        append("youtube-focus ").append(youtubeFocus).append('\n')
        youtubeFiles?.let { selected ->
            val keys = YouTubeFile.entries.filter { it in selected }.joinToString(" ") { it.key }
            append("youtube-files ").append(keys.ifEmpty { "none" }).append('\n')
        }
        append("user-may-block ").append(userMayBlock).append('\n')
        for (e in blockedSites) append("block-site ").append(show(e)).append('\n')
        for (p in blockedPages) append("block-page ").append(p.url).append('\n')
        for ((r, end) in allowUntil) append("allow-until ").append(end.toEpochMilli()).append('\t').append(r.encode()).append('\n')
        for ((page, end) in blockUntil) {
            // An explicit allowlist item can carry a selector that a current-page shortcut strips.
            // Preserve the exact rule even if its allowlist entry is later removed.
            val item = page.query.isNotEmpty() && Pages.Page.currentForBlock(page.url) != page
            append(if (item) "block-item-until " else "block-until ")
                .append(end.toEpochMilli()).append('\t').append(page.url).append('\n')
        }
        for ((site, end) in siteBlockUntil) append("block-site-until ").append(end.toEpochMilli()).append('\t').append(show(site)).append('\n')
        for (group in timeGroups) {
            group.pause?.let {
                append("group-pause ").append(it.until?.toEpochMilli()?.toString() ?: "admin")
                    .append('\t').append(group.name).append('\n')
            }
            for (window in group.windows) {
                append("time-window ").append(group.name).append('\t').append(window.encode()).append('\n')
            }
            group.limit?.let {
                append(if (it.enabled) "group-limit " else "group-limit-off ")
                    .append(group.name).append('\t').append(it.minutes).append('\t')
                    .append(it.warnBefore).append('\t').append(it.id).append('\n')
            }
        }
        for ((owner, name) in hours) append("during ").append(owner).append('\t').append(name).append('\n')
        generalAccessGroup?.let { append("general-access ").append(it).append('\n') }
        for ((owner, name) in blockHours) append("block-during ").append(owner).append('\t').append(name).append('\n')
        for ((site, day) in protectedVideo) append("protected-video ").append(ProtectedVideo.encode(site, day)).append('\n')
        for (key in recentAllowed) append("recent-allow ").append(key).append('\n')
        for (key in recentBlocked) append("recent-block ").append(key).append('\n')
    }

    companion object {
        fun show(e: Allowlist.Entry) = (if (e.subdomains) "*." else "") + e.host

        /** Whether [url] is the owner's page (or a page on the owner's site). */
        fun ownerTest(owner: String): (String) -> Boolean {
            if (owner.startsWith("https://")) {
                val page = Pages.Page.parse(owner) ?: return { false }
                return Pages(listOf(page))::allows
            }
            val site = Allowlist.Entry.parse(owner) ?: return { false }
            return Allowlist(listOf(site))::allows
        }

        /** "sovereigngracemusic.bandcamp.com/album/…" or "example.org": an owner, for people to read. */
        fun ownerName(owner: String) = owner.removePrefix("https://").removePrefix("*.")

        /** The settings in [text], or null if any line is unreadable or the result is unusable. */
        fun decode(text: String): Settings? {
            val sites = mutableListOf<Allowlist.Entry>()
            val also = mutableListOf<Allowlist.Entry>()
            val pages = mutableListOf<Pages.Page>()
            var home: String? = null
            var block: Boolean? = null
            var files: Boolean? = null
            var userMayRemove = true                 // files from before 0.7 don't have it
            val extras = linkedMapOf<String, MutableList<Allowlist.Entry>>()
            val captcha = mutableSetOf<Captcha>()
            var loadPictures = true                  // files from before 0.8 don't have it
            var youtubeFocus = YouTubeFocus.DEFAULT
            var youtubeFiles: Set<YouTubeFile>? = null
            val windows = linkedMapOf<String, MutableList<TimeWindow>>()
            val hours = linkedMapOf<String, String>()
            val limits = linkedMapOf<String, DailyLimit>()
            val legacyLimits = linkedMapOf<String, DailyLimit>()
            val blockedSites = mutableListOf<Allowlist.Entry>()
            val blockedPages = mutableListOf<Pages.Page>()
            val allowUntil = linkedMapOf<Request, Instant>()
            val blockUntil = linkedMapOf<Pages.Page, Instant>()
            val siteBlockUntil = linkedMapOf<Allowlist.Entry, Instant>()
            val pauses = linkedMapOf<String, GroupPause>()
            var userMayBlock = true
            var generalAccessGroup: String? = null
            val blockHours = linkedMapOf<String, String>()
            val protectedVideo = linkedMapOf<Allowlist.Entry, LocalDate>()
            val recentAllowed = linkedSetOf<String>()
            val recentBlocked = linkedSetOf<String>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val key = line.substringBefore(' ')
                val value = line.substringAfter(' ', "").trim()
                when (key) {
                    "site" -> sites += Allowlist.Entry.parse(value) ?: return null
                    "page" -> pages += Pages.Page.parse(value)?.takeIf { it.url == value } ?: return null
                    "also" -> also += Allowlist.Entry.parse(value) ?: return null
                    "home" -> home = if (value.isEmpty()) "" else Allowlist.parseAddress(value)?.url ?: return null
                    "block-other-sites" -> block = value.toBooleanStrictOrNull() ?: return null
                    "allow-files" -> files = value.toBooleanStrictOrNull() ?: return null
                    "user-may-remove" -> userMayRemove = value.toBooleanStrictOrNull() ?: return null
                    "with" -> {
                        val owner = value.substringBefore(' ')
                        val e = Allowlist.Entry.parse(value.substringAfter(' ', "")) ?: return null
                        extras.getOrPut(owner) { mutableListOf() }.let { if (e !in it) it += e }
                    }
                    "captcha" -> for (k in value.split(' ').filter { it.isNotEmpty() }) captcha += Captcha.of(k) ?: return null
                    "load-pictures" -> loadPictures = value.toBooleanStrictOrNull() ?: return null
                    "youtube-focus" -> youtubeFocus = value.toBooleanStrictOrNull() ?: return null
                    "youtube-files" -> {
                        if (youtubeFiles != null) return null
                        youtubeFiles = YouTubeFile.decode(value) ?: return null
                    }
                    "user-may-block" -> userMayBlock = value.toBooleanStrictOrNull() ?: return null
                    "block-site" -> blockedSites += Allowlist.Entry.parse(value) ?: return null
                    "block-page" -> blockedPages += Pages.Page.readBlock(value) ?: return null
                    "allow-until" -> {
                        val millis = value.substringBefore('\t').toLongOrNull()?.takeIf { it > 0 } ?: return null
                        val encoded = value.substringAfter('\t', "")
                        val r = Request.decode(encoded).singleOrNull()?.takeIf { it !is Request.Extra && it.encode() == encoded } ?: return null
                        if (allowUntil.put(r, Instant.ofEpochMilli(millis)) != null) return null
                    }
                    "block-until", "block-item-until", "block-site-until" -> {
                        val millis = value.substringBefore('\t').toLongOrNull()?.takeIf { it > 0 } ?: return null
                        val end = Instant.ofEpochMilli(millis)
                        val target = value.substringAfter('\t', "")
                        if (key == "block-site-until") {
                            val site = Allowlist.Entry.parse(target)?.takeIf { show(it) == target } ?: return null
                            if (siteBlockUntil.put(site, end) != null) return null
                        } else {
                            val page = if (key == "block-item-until") {
                                Pages.Page.readBlock(target)?.takeIf { it.query.isNotEmpty() }
                            } else Pages.Page.currentForBlock(target)?.takeIf { it.url == target }
                            if (page == null) return null
                            if (blockUntil.put(page, end) != null) return null
                        }
                    }
                    "group-pause" -> {
                        val end = value.substringBefore('\t')
                        val name = value.substringAfter('\t', "")
                        val until = if (end == "admin") null else {
                            val millis = end.toLongOrNull()?.takeIf { it > 0 } ?: return null
                            Instant.ofEpochMilli(millis)
                        }
                        if (name.isEmpty() || pauses.put(name, GroupPause(until)) != null) return null
                    }
                    "time-window" -> {
                        val name = value.substringBefore('\t')
                        val window = TimeWindow.decode(value.substringAfter('\t', "")) ?: return null
                        windows.getOrPut(name) { mutableListOf() } += window
                    }
                    "during" -> {
                        val fields = value.split('\t')
                        if (fields.size != 2 || hours.put(fields[0], fields[1]) != null) return null
                    }
                    "group-limit", "group-limit-off", "daily-limit" -> {
                        val fields = value.split('\t')
                        val legacy = key == "daily-limit"
                        if (fields.size != (if (legacy) 3 else 4)) return null
                        val name = fields[0]
                        val id = if (legacy) DailyLimit.legacyId(name) else try {
                            java.util.UUID.fromString(fields[3]).takeIf { it.toString() == fields[3] } ?: return null
                        } catch (_: IllegalArgumentException) { return null }
                        val limit = DailyLimit(fields[1].toIntOrNull() ?: return null, fields[2].toIntOrNull() ?: return null,
                            id, enabled = key != "group-limit-off")
                        if ((if (legacy) legacyLimits else limits).put(name, limit) != null) return null
                        if (!legacy) windows.getOrPut(name) { mutableListOf() }
                    }
                    "general-access" -> {
                        if (generalAccessGroup != null || value.isEmpty()) return null
                        generalAccessGroup = value
                    }
                    "block-during" -> {
                        val fields = value.split('\t')
                        if (fields.size != 2 || blockHours.put(fields[0], fields[1]) != null) return null
                    }
                    "protected-video" -> {
                        val (site, day) = ProtectedVideo.decodeLine(value) ?: return null
                        if (protectedVideo.put(site, day) != null) return null
                    }
                    "recent-allow" -> if (!recentAllowed.add(value)) return null
                    "recent-block" -> if (!recentBlocked.add(value)) return null
                    else -> return null
                }
            }
            // A per-entry limit from an older list must never spread to other group members.
            // Reuse a solo schedule or copy the old hours to a dedicated group.
            if (legacyLimits.isNotEmpty() && limits.isNotEmpty()) return null
            if (hours.values.any { it !in windows } || pauses.keys.any { it !in windows }) return null
            val memberCounts = hours.values.groupingBy { it }.eachCount()
            for ((owner, limit) in legacyLimits) {
                val previous = hours[owner]
                if (previous != null && previous != generalAccessGroup && memberCounts[previous] == 1) {
                    limits[previous] = limit
                    continue
                }
                val base = ownerName(owner).take(70)
                var name = base
                var number = 2
                while (windows.keys.any { it.equals(name, ignoreCase = true) }) name = "$base (${number++})"
                windows[name] = windows[previous].orEmpty().toMutableList()
                hours[owner] = name
                limits[name] = limit
            }
            val s = Settings(
                sites = sites.distinct(), alsoAllow = also.distinct(), home = home ?: return null,
                blockOtherSites = block ?: return null, allowFiles = files ?: return null, pages = pages.distinct(),
                userMayRemove = userMayRemove, extras = extras, captcha = captcha, loadPictures = loadPictures,
                timeGroups = windows.map { (name, times) -> TimeGroup(name, times, limits[name], pauses[name]) }, hours = hours,
                blockedSites = blockedSites.distinct(), blockedPages = blockedPages.distinct(), userMayBlock = userMayBlock,
                generalAccessGroup = generalAccessGroup, blockHours = blockHours,
                blockUntil = blockUntil, siteBlockUntil = siteBlockUntil, allowUntil = allowUntil,
                recentAllowed = recentAllowed.toList(), recentBlocked = recentBlocked.toList(),
                youtubeFocus = youtubeFocus, youtubeFiles = youtubeFiles, protectedVideo = protectedVideo,
            )
            if (extras.keys.any { it !in s.owners() }) return null        // a host for a site that isn't listed
            return if (s.problem() == null) s else null
        }

        /** Nothing open. Never saved. (The first 48 hours open the [starter] list instead.) */
        val closed = Settings(sites = emptyList(), home = "", blockOtherSites = true, allowFiles = false)

        val starter = Settings(
            sites = StarterList.sites,
            alsoAllow = StarterList.alsoAllowForResources,
            home = StarterList.home,
            pages = StarterList.pages,
        )
    }
}
