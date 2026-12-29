package com.example.allowlistbrowser

import java.io.File

/**
 * Where the settings, PIN, bookmarks, tabs and use counts live: small files in the app's private folder
 * (other apps can't read them, and backups are off in the manifest). Plain Kotlin,
 * unit-tested with a temporary folder.
 *
 * Writes go to a temporary file first and are then renamed over the old one, so a crash
 * mid-write leaves the old file whole.
 */
class Store(private val dir: File) {
    val review = AdminReview(dir)
    private val settingsFile = File(dir, "settings.txt")
    private val pinFile = File(dir, "pin.txt")
    private val bookmarksFile = File(dir, "bookmarks.txt")
    private val tabsFile = File(dir, "tabs.txt")
    private val selectedTabFile = File(dir, "selected-tab.txt")
    private val usageFile = File(dir, "usage.txt")
    private val dailyFile = File(dir, "daily-time.txt")
    private val pendingFile = File(dir, "waiting.txt")
    private val noticesFile = File(dir, "notices.txt")
    private val counterFile = File(dir, "first-48-hours.txt")
    private val upgradedFile = File(dir, "wait-rules-2.txt")
    private val requestsFile = File(dir, "requests.txt")
    private val generalAccessFile = File(dir, "general-access-paused.txt")
    private val requireResumePinFile = File(dir, "require-resume-pin.txt")
    private val webDownloadsFile = File(dir, "web-downloads-enabled.txt")
    private val historyFile = File(dir, "history.txt")
    private val closedTabsFile = File(dir, "closed-tabs.txt")
    private val frequentFile = File(dir, "frequent.txt")

    fun isFreshInstall() = listOf(upgradedFile, settingsFile, pinFile, tabsFile, counterFile).none { it.exists() }

    /** An existing countdown legitimately has a pending list instead of an active settings file. */
    fun missingPublicSetup() = !counterFile.isFile && settings() == null

    /** A local pause survives a restart, a schedule change and restoring a list. */
    fun generalAccessPause(): GeneralAccessPause = if (!generalAccessFile.exists()) GeneralAccessPause.None
        else GeneralAccessPause.decode(runCatching { generalAccessFile.readText().trim() }.getOrNull())

    /** Only a successful PIN check can release a PIN pause, even if another screen is still open. */
    fun setGeneralAccessPause(pause: GeneralAccessPause): Boolean = synchronized(pinLock) {
        if (generalAccessPause() == GeneralAccessPause.UntilPin && pause != GeneralAccessPause.UntilPin) return false
        val old = generalAccessPause()
        write(generalAccessFile, pause.encode())
        if (old != pause) review.changed(when (pause) {
            GeneralAccessPause.None -> "General access resumed"
            GeneralAccessPause.UntilPin -> "General access paused until PIN entry"
            GeneralAccessPause.Manual -> "General access paused until manually resumed"
            is GeneralAccessPause.UntilOpening -> "General access paused until ${pause.opening.atZone(ScheduleTime.zone).toLocalDateTime()}"
        })
        true
    }

    /** By default, resuming a pause takes the PIN. Unreadable counts as on. */
    fun requireResumePin() = runCatching { requireResumePinFile.readText().trim() }.getOrNull() != "false"

    fun setRequireResumePin(required: Boolean) {
        val old = requireResumePin()
        write(requireResumePinFile, required.toString())
        if (required != old) review.changed(if (required) "Manual resume requires PIN" else "Manual resume allowed without PIN")
    }

    /**
     * On unless turned off. They come only from listed addresses ([Policy.allowsDownload]), so the
     * list already vouches for them. Anyone can turn them off; only the PIN turns them on again.
     * A file that's there but unreadable counts as off.
     */
    fun webDownloadsEnabled() = !webDownloadsFile.exists() ||
        runCatching { webDownloadsFile.readText().trim() }.getOrNull() == "true"

    fun setWebDownloadsEnabled(enabled: Boolean) {
        val old = webDownloadsEnabled()
        write(webDownloadsFile, enabled.toString())
        if (old != enabled) review.changed(if (enabled) "Downloads enabled" else "Downloads disabled")
    }

    fun history(): List<Bookmark> = if (historyFile.isFile) Bookmark.decode(historyFile.readText()) else emptyList()

    fun recordHistory(url: String, title: String) {
        val entry = Bookmark.of(url, title) ?: return
        val before = history()
        if (before.firstOrNull() == entry) return
        write(historyFile, Bookmark.encode((listOf(entry) + before.filterNot { it.url == entry.url }).take(200)))
    }

    /** Clears the saved pages and what the new-tab page's Frequent section learned from them. */
    fun clearHistory() {
        write(historyFile, "")
        frequentFile.delete()
    }

    fun frequent(): Frequent = if (frequentFile.isFile) Frequent.decode(frequentFile.readText()) else Frequent()

    /** Read, change and save the Frequent section's record in one go. */
    fun updateFrequent(change: (Frequent) -> Frequent) {
        val before = frequent()
        val after = change(before)
        if (after != before) write(frequentFile, after.encode())
    }

    internal fun closedTabUrls(): List<String> = if (!closedTabsFile.isFile) emptyList() else
        closedTabsFile.useLines { lines ->
            lines.mapNotNull { Allowlist.parseAddress(it, assumeHttps = false)?.url }.take(RecentTabs.LIMIT).toList()
        }

    internal fun saveClosedTabUrls(urls: List<String>) = write(closedTabsFile, urls.joinToString("\n"))

    /**
     * Run once, first thing, on every start; does something only the first time this version
     * runs. [waitOnFreshInstall] selects the edition’s fresh-install behavior. Existing counters keep their deadline.
     *  - fresh install or cleared storage: public starts with the starter list in effect; personal starts its count
     *  - an earlier version with a list (or one that used the starter list: it has tabs or a
     *    PIN): the list stays open, no wait
     *  - 0.5 while its first list was still waiting: the count starts now (0.5 went by the clock)
     */
    fun upgrade(now: Waiting.Clock, waitOnFreshInstall: Boolean = true) {
        if (upgradedFile.isFile) return
        val from05 = File(dir, "wait-rules.txt")
        when {
            settingsFile.isFile -> {
                // 0.5 waited on every change; now changes after the first 48 hours apply at once.
                legacyPending()?.let { save(it) }
                pendingFile.delete()
            }
            from05.isFile -> {
                legacyPending()?.let { savePending(it) } ?: pendingFile.delete()
                write(counterFile, Waiting.Counter.start(now).encode())
            }
            tabsFile.isFile || pinFile.isFile -> save(Settings.starter)
            waitOnFreshInstall -> write(counterFile, Waiting.Counter.start(now).encode())
            else -> save(Settings.starter)
        }
        from05.delete()
        write(upgradedFile, "first-48-hours rules since this file was made\n")
    }

    /** Older installations could use the starting sites without ever saving a settings file. */
    fun upgradePublic(now: Waiting.Clock) {
        upgrade(now, waitOnFreshInstall = false)
        if (settingsFile.exists()) return
        if (!counterFile.exists()) save(Settings.starter)
        else if (!pendingFile.exists()) savePending(Settings.starter)
    }

    /** Re-enter the existing restricted policy before a replacement receipt can be issued. */
    fun beginResetWait(now: Waiting.Clock) {
        val prior = if (counterFile.isFile) Waiting.Counter.decode(counterFile.readText()) else null
        if (prior?.afterReset != true) {
            if (noticesFile.isFile) {
                val retained = noticesFile.readLines().filter { it.substringBefore(' ') != "open" }
                write(noticesFile, retained.joinToString("") { "$it\n" })
            }
            write(counterFile, Waiting.Counter.start(now).copy(afterReset = true).encode())
        }
        // Copy first: a retry after interruption keeps the pending policy and the original deadline.
        if (pending() == null) savePending(settings() ?: Settings.starter)
        if (settingsFile.exists()) check(settingsFile.delete())
        if (!upgradedFile.exists()) write(upgradedFile, "setup initialized\n")
    }

    /** 0.5's waiting file: two lines of times, then the settings. */
    private fun legacyPending(): Settings? {
        if (!pendingFile.isFile) return null
        val lines = pendingFile.readLines()
        if (lines.size < 3 || !lines[0].startsWith("due ")) return Settings.decode(pendingFile.readText())
        return Settings.decode(lines.drop(2).joinToString("\n"))
    }

    /** The settings in effect, or null if nothing is open yet (or the file can't be read: closed rather than open). */
    fun settings(): Settings? = if (settingsFile.isFile) Settings.decode(settingsFile.readText())?.withoutExpiredBlocks() else null

    /** Puts [s] in effect; null = nothing open. */
    fun save(s: Settings?) {
        if (s == null) { settingsFile.delete(); return }
        require(s.problem() == null) { s.problem()!! }
        write(settingsFile, s.withoutExpiredBlocks().encode())
    }

    /** The list saved during the first 48 hours, opening when they're up. */
    fun pending(): Settings? = if (pendingFile.isFile) Settings.decode(pendingFile.readText())?.withoutExpiredBlocks() else null

    fun savePending(s: Settings?) {
        if (s == null) pendingFile.delete() else write(pendingFile, s.withoutExpiredBlocks().encode())
    }

    /**
     * Counts the time since the last count, if the first 48 hours are still running.
     * Null once they're over (or there were none: an update from an earlier version).
     * A counter file that can't be read starts again from zero: longer, never shorter.
     */
    fun tick(now: Waiting.Clock): Waiting.Counter? {
        if (!counterFile.isFile) return null
        val before = Waiting.Counter.decode(counterFile.readText()) ?: Waiting.Counter.start(now)
        val c = before.tick(now)
        if (c.done) {
            pending()?.let { save(it) }
            savePending(null)
            counterFile.delete()
            return null
        }
        write(counterFile, c.encode())
        return c
    }

    /** The settings in effect at [now] (counting first, so a list whose 48 hours are up opens). */
    fun settingsAt(now: Waiting.Clock): Settings? {
        tick(now)
        return settings()
    }

    /** The list as it stands: waiting for the first 48 hours, else in effect. Null = nothing saved yet. */
    fun list(): Settings? = pending() ?: settings()

    /** Saves [s] where it belongs now: waiting, during the first 48 hours, else in effect. */
    fun saveList(s: Settings, now: Waiting.Clock, authenticator: Boolean = false) {
        val previous = list() ?: Settings.starter
        if (tick(now) != null) savePending(s) else save(s)
        review.changed(*AdminReview.changes(previous, s, authenticator).toTypedArray())
    }

    /** Sites and pages asked for, waiting for the PIN. */
    fun requests(): List<Request> = if (requestsFile.isFile) Request.decode(requestsFile.readText()) else emptyList()

    fun requestInfo() = if (requestsFile.isFile) RequestInfo.decode(requestsFile.readText()) else emptyMap()

    fun saveRequests(list: List<Request>, notes: Map<Request, RequestInfo> = emptyMap()) =
        write(requestsFile, Request.encode(list.distinct().take(Request.MAX), requestInfo() + notes))

    /** Which of the reminders have been shown: "install" and "open". */
    fun notices(): Set<String> = if (noticesFile.isFile) noticesFile.readLines().map { it.substringBefore(' ') }.filter { it.isNotBlank() }.toSet() else emptySet()

    fun noticeShown(name: String, now: Long) {
        val lines = (if (noticesFile.isFile) noticesFile.readLines() else emptyList()).filter { it.substringBefore(' ') != name }
        write(noticesFile, (lines + "$name $now").joinToString("") { it + "\n" })
    }

    /** The saved PIN, or null if none has been set yet. */
    fun pin(): Pin? = if (pinFile.isFile) Pin.decode(pinFile.readText()) else null

    /** A PIN file that exists but can't be read: settings stay closed rather than open. */
    fun pinDamaged(): Boolean = pinFile.isFile && pin() == null

    fun save(p: Pin) = synchronized(pinLock) { write(pinFile, p.encode()) }

    /** A PIN check and its saved failure count are one operation, even across Settings screens. */
    fun checkPin(attempt: String, clock: () -> Waiting.Clock) = verifyPin(attempt, clock, resumeAccess = true)

    /** One address shares the failure counter with Admin, without opening general access. */
    fun checkApprovalPin(attempt: String, clock: () -> Waiting.Clock) = verifyPin(attempt, clock, resumeAccess = false)

    private fun verifyPin(attempt: String, clock: () -> Waiting.Clock, resumeAccess: Boolean): Pin.Result? = synchronized(pinLock) {
        val before = pin() ?: return@synchronized null
        val result = before.check(attempt, clock())
        if (result.pin != before) write(pinFile, result.pin.encode())
        if (resumeAccess && result is Pin.Result.Right && generalAccessPause() == GeneralAccessPause.UntilPin) {
            write(generalAccessFile, GeneralAccessPause.None.encode())
            review.changed("General access resumed with PIN")
        }
        result
    }

    fun bookmarks(): List<Bookmark> = if (bookmarksFile.isFile) Bookmark.decode(bookmarksFile.readText()) else emptyList()

    fun saveBookmarks(list: List<Bookmark>) = write(bookmarksFile, Bookmark.encode(list))

    /** The addresses of the open tabs, so they come back after a restart. */
    fun tabs(): List<String> = if (tabsFile.isFile) tabsFile.readLines().filter { it.isNotBlank() }.take(MAX_TABS) else emptyList()

    /** Which of [tabs] was showing when they were saved, or -1 (none of them, or saved by an older version). */
    fun selectedTab(): Int = if (selectedTabFile.isFile)
        selectedTabFile.readText().substringBefore('\n').trim().toIntOrNull() ?: -1 else -1

    /** The selection is followed by optional opaque IDs in tab order, then an optional modes line.
     * An image also has to authenticate against the exact restored address. */
    internal fun tabPreviewIds(count: Int): List<String> {
        if (!selectedTabFile.isFile) return emptyList()
        val ids = selectedTabFile.readLines().drop(1).takeWhile { !it.startsWith("desktop ") && !it.startsWith("group ") }
        return ids.takeIf { it.size == count && it.distinct().size == count && it.all(PreviewFiles::validId) }.orEmpty()
    }

    /** Modes follow tab positions, even for duplicate addresses and tabs without saved pictures. */
    internal fun tabDesktopModes(count: Int): List<Boolean> {
        if (!selectedTabFile.isFile) return emptyList()
        val line = selectedTabFile.readLines().lastOrNull()?.takeIf { it.startsWith("desktop ") } ?: return emptyList()
        val modes = line.removePrefix("desktop ")
        if (modes.length != count || modes.any { it != '0' && it != '1' }) return emptyList()
        return modes.map { it == '1' }
    }

    internal fun tabGroups(): List<String> = if (selectedTabFile.isFile)
        selectedTabFile.readLines().filter { it.startsWith("group ") } else emptyList()

    fun saveTabs(
        urls: List<String>, selected: Int = -1, previewIds: List<String> = emptyList(), desktop: List<Boolean> = emptyList(),
        groups: List<String> = emptyList(),
    ) {
        write(tabsFile, urls.take(MAX_TABS).joinToString("") { it.replace("\n", "") + "\n" })
        val index = if (selected in 0 until minOf(urls.size, MAX_TABS)) selected else -1
        val ids = if (previewIds.size == urls.size) previewIds.take(MAX_TABS) else emptyList()
        val modes = if (desktop.isNotEmpty() && desktop.size == urls.size)
            desktop.take(MAX_TABS).joinToString("", prefix = "\ndesktop ") { if (it) "1" else "0" } else ""
        write(selectedTabFile, (listOf(index.toString()) + ids + groups).joinToString("\n") + modes)
    }

    fun usage(): Usage = if (usageFile.isFile) Usage.decode(usageFile.readText()) else Usage()

    /** Only the browser starting with the active list prunes old totals. Settings may be editing a pending list. */
    fun dailyLimits(s: Settings, starting: Boolean = false): DailyLimits? {
        // No date means no pruning and no writes. Policy holds timed entries until a sample arrives.
        val now = ScheduleTime.now() ?: return null
        if (s.timeGroups.none { it.activeLimit != null }) {
            if (starting && dailyFile.exists()) dailyFile.delete()
            if (starting && (s.hours.isNotEmpty() || s.generalAccessGroup != null))
                return DailyLimits(s, now.toLocalDate(), review = review)
            return null
        }
        val saved = if (dailyFile.isFile) dailyFile.readText() else ""
        val clock = DailyLimits(s, now.toLocalDate(), saved, review.takeIf { starting }, now)
        if (starting && saved.isNotEmpty() && saved != clock.encode()) saveDailyTime(clock)
        return clock
    }

    fun saveDailyTime(limits: DailyLimits) = write(dailyFile, limits.encode())

    /** Settings › Browser › Reset most-used counts: every visit count goes back to none. */
    fun clearUsage() { usageFile.delete() }

    /** Read, change and save the use counts in one go (the browser and Settings both add to them). */
    fun updateUsage(change: (Usage) -> Usage) {
        val before = usage()
        val after = change(before)
        if (after != before) write(usageFile, after.encode())
    }

    companion object {
        const val MAX_TABS = 100
        private val pinLock = Any()
    }

    private fun write(f: File, text: String) {
        dir.mkdirs()
        val tmp = File(dir, f.name + ".new")
        tmp.writeText(text)
        check(tmp.renameTo(f)) { "couldn't save ${f.name}" }
    }
}
