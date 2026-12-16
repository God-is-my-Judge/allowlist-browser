package com.example.allowlistbrowser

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
) {
    fun sitesList() = Allowlist(sites)
    fun alsoAllowList() = Allowlist(alsoAllow)
    fun pagesList() = Pages(pages)
    fun usesStartingSites() = sites.toSet() == starter.sites.toSet() && pages.toSet() == starter.pages.toSet()

    fun policy(
        pause: GeneralAccessPause = GeneralAccessPause.None,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
        now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now(zone) },
    ): Policy =
        Policy(
            sites = sitesList(), resourcesToo = alsoAllowList(), blockOtherSites = blockOtherSites, pages = pagesList(),
            scoped = liveExtras().map { (owner, hosts) -> ownerTest(owner) to Allowlist(hosts) }, captcha = captcha,
            blockedSites = Allowlist(permanentBlockedSites()), blockedPages = Pages(permanentBlockedPages()),
            timed = timedEntries(hours), now = now, timedBlocks = timedEntries(blockHours),
            generalAccess = group(generalAccessGroup), pause = pause,
        )

    fun group(name: String?) = timeGroups.firstOrNull { it.name == name }

    private fun timedEntries(assignments: Map<String, String>): List<TimedEntries> {
        val byGroup = assignments.entries.groupBy({ it.value }, { it.key })
        return timeGroups.mapNotNull { group ->
            val entries = byGroup[group.name] ?: return@mapNotNull null
            TimedEntries(group, Allowlist(entries.mapNotNull(Allowlist.Entry::parse)),
                Pages(entries.mapNotNull(Pages.Page::parse)))
        }
    }

    /** Path blocks need per-address part checks. Schedules also need a fresh answer for the clock. */
    fun needsFreshDecisions() = hasSchedules() || blockedPages.isNotEmpty()

    fun hasSchedules() = hours.isNotEmpty() || blockHours.isNotEmpty() || generalAccessGroup != null

    fun permanentBlockedSites() = blockedSites.filter { show(it) !in blockHours }
    private fun permanentBlockedPages() = blockedPages.filter { it.url !in blockHours }

    fun scheduledBlockedSites() = groupSites(blockedSites, blockHours)
    fun scheduledAllowedSites() = groupSites(sites, hours)

    private fun groupSites(entries: List<Allowlist.Entry>, assignments: Map<String, String>): List<Pair<TimeGroup, List<Allowlist.Entry>>> =
        entries.groupBy { assignments[show(it)] }.mapNotNull { (name, entries) ->
            group(name)?.let { it to entries }
        }

    fun usesGroup(name: String) = generalAccessGroup == name || name in hours.values || name in blockHours.values

    fun replacingGroup(old: TimeGroup?, new: TimeGroup): Settings {
        if (old == null) return copy(timeGroups = timeGroups + new)
        fun rename(name: String) = if (name == old.name) new.name else name
        return copy(timeGroups = timeGroups.map { if (it == old) new else it },
            hours = hours.mapValues { (_, name) -> rename(name) },
            blockHours = blockHours.mapValues { (_, name) -> rename(name) },
            generalAccessGroup = generalAccessGroup?.let(::rename))
    }

    fun assigning(owner: String, group: TimeGroup?): Settings =
        copy(hours = if (group == null) hours - owner else hours + (owner to group.name))

    fun assigningBlock(r: Request, group: TimeGroup?): Settings =
        copy(blockHours = if (group == null) blockHours - r.listKey else blockHours + (r.listKey to group.name))

    fun allowedEntries(): List<Request> = sites.map { Request.Site(it) } + pages.map { Request.Page(it) }

    fun blockedEntries(): List<Request> = blockedSites.map { Request.Site(it) } + blockedPages.map { Request.Page(it) }

    fun withoutAllow(r: Request): Settings = when (r) {
        is Request.Site -> copy(sites = sites - r.entry)
        is Request.Page -> copy(pages = pages - r.page)
        is Request.Extra -> this
    }.keepingHomeValid()

    fun withBlock(r: Request, move: Boolean = true): Settings {
        val added = when (r) {
            is Request.Site -> copy(blockedSites = (blockedSites + r.entry).distinct())
            is Request.Page -> copy(blockedPages = (blockedPages + r.page).distinct())
            is Request.Extra -> return this
        }.assigningBlock(r, null)
        return if (move) added.withoutAllow(r) else added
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
    fun withPendingBlocks(pending: Settings?): Settings = if (pending == null) this else copy(
        blockedSites = pending.blockedSites, blockedPages = pending.blockedPages, blockHours = pending.blockHours,
        timeGroups = pending.timeGroups.filter { it.name in pending.blockHours.values },
    )

    fun accessStatus(pause: GeneralAccessPause, at: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): String =
        when {
            generalAccessGroup == null -> "Allowlist only"
            pause.activeAt(at.toInstant()) -> "Allowlist only · general access paused"
            group(generalAccessGroup)?.isOpen(at.toLocalDateTime()) == true -> "General access · $generalAccessGroup"
            else -> "Allowlist only · outside scheduled hours"
        }

    fun explicitlyBlocks(r: Request): Boolean = when (r) {
        is Request.Site -> permanentBlockedSites().any {
            (r.entry.host == it.host || it.subdomains && r.entry.host.endsWith(".${it.host}")) &&
                (!r.entry.subdomains || it.subdomains)
        }
        is Request.Page -> Allowlist.parseAddress(r.page.url)?.let {
            Allowlist(permanentBlockedSites()).allows(it) || Pages(permanentBlockedPages()).restricts(it)
        } == true
        is Request.Extra -> explicitlyBlocks(Request.Site(r.entry))
    }

    /** Used to block an address covered by a broader rule, even outside its group hours. */
    fun listsAddress(url: String) = sitesList().allows(url) || pagesList().allows(url)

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
        pagesList().companions() + Pages.companionsOfSites(sites) +
        (pagesList().companionPages() + Pages.companionPagesOfSites(sites)).map { Allowlist.Entry(it.host) } +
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
        if (timeGroups.map { it.name.lowercase() }.distinct().size != timeGroups.size) return "Time group names must be different."
        val names = timeGroups.map { it.name }.toSet()
        val allowed = owners().toHashSet()
        val blocked = blockedEntries().mapTo(HashSet()) { it.listKey }
        if (hours.values.any { it !in names } || !allowed.containsAll(hours.keys)) return "A time group assignment has no matching site, page or group."
        if (generalAccessGroup != null && generalAccessGroup !in names) return "Choose a time group for general access."
        if (blockHours.values.any { it !in names } || !blocked.containsAll(blockHours.keys)) {
            return "A timed block has no matching address or time group."
        }
        if (!allowed.containsAll(recentAllowed) || !blocked.containsAll(recentBlocked)) {
            return "A list order contains an address that isn't on the list."
        }
        if (home.isEmpty()) return null
        val a = Allowlist.parseAddress(home) ?: return "The home page isn't a web address."
        if (!allowsHome(a.url)) return "The home page must be on one of the listed sites or pages."
        return null
    }

    private fun allowsHome(url: String) = listsAddress(url)

    /** Remove metadata for entries that are no longer on either list. */
    fun keepingHomeValid(): Settings {
        val allowed = owners().toHashSet()
        val blocked = blockedEntries().mapTo(HashSet()) { it.listKey }
        return copy(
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
        append("user-may-block ").append(userMayBlock).append('\n')
        for (e in blockedSites) append("block-site ").append(show(e)).append('\n')
        for (p in blockedPages) append("block-page ").append(p.url).append('\n')
        for (group in timeGroups) for (window in group.windows) {
            append("time-window ").append(group.name).append('\t').append(window.encode()).append('\n')
        }
        for ((owner, name) in hours) append("during ").append(owner).append('\t').append(name).append('\n')
        generalAccessGroup?.let { append("general-access ").append(it).append('\n') }
        for ((owner, name) in blockHours) append("block-during ").append(owner).append('\t').append(name).append('\n')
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
            val windows = linkedMapOf<String, MutableList<TimeWindow>>()
            val hours = linkedMapOf<String, String>()
            val blockedSites = mutableListOf<Allowlist.Entry>()
            val blockedPages = mutableListOf<Pages.Page>()
            var userMayBlock = true
            var generalAccessGroup: String? = null
            val blockHours = linkedMapOf<String, String>()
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
                    "user-may-block" -> userMayBlock = value.toBooleanStrictOrNull() ?: return null
                    "block-site" -> blockedSites += Allowlist.Entry.parse(value) ?: return null
                    "block-page" -> blockedPages += Pages.Page.parse(value)?.takeIf { it.url == value } ?: return null
                    "time-window" -> {
                        val name = value.substringBefore('\t')
                        val window = TimeWindow.decode(value.substringAfter('\t', "")) ?: return null
                        windows.getOrPut(name) { mutableListOf() } += window
                    }
                    "during" -> {
                        val fields = value.split('\t')
                        if (fields.size != 2 || hours.put(fields[0], fields[1]) != null) return null
                    }
                    "general-access" -> {
                        if (generalAccessGroup != null || value.isEmpty()) return null
                        generalAccessGroup = value
                    }
                    "block-during" -> {
                        val fields = value.split('\t')
                        if (fields.size != 2 || blockHours.put(fields[0], fields[1]) != null) return null
                    }
                    "recent-allow" -> if (!recentAllowed.add(value)) return null
                    "recent-block" -> if (!recentBlocked.add(value)) return null
                    else -> return null
                }
            }
            val s = Settings(
                sites = sites.distinct(), alsoAllow = also.distinct(), home = home ?: return null,
                blockOtherSites = block ?: return null, allowFiles = files ?: return null, pages = pages.distinct(),
                userMayRemove = userMayRemove, extras = extras, captcha = captcha, loadPictures = loadPictures,
                timeGroups = windows.map { (name, times) -> TimeGroup(name, times) }, hours = hours,
                blockedSites = blockedSites.distinct(), blockedPages = blockedPages.distinct(), userMayBlock = userMayBlock,
                generalAccessGroup = generalAccessGroup, blockHours = blockHours,
                recentAllowed = recentAllowed.toList(), recentBlocked = recentBlocked.toList(),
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
