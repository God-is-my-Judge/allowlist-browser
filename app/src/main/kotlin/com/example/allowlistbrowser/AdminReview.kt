package com.example.allowlistbrowser

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Local agreement changes plus aggregate minutes. No visit URLs, titles or blocked attempts. */
class AdminReview(private val folder: File) {
    data class Total(val sum: Long, val today: Long, val peak: Long) {
        fun plus(millis: Long) = Total(sum + millis, today + millis, maxOf(peak, today + millis))
    }
    data class GroupTime(val name: String, val average: String, val highest: String)
    data class Report(
        val start: LocalDate, val end: LocalDate, val groups: List<GroupTime>, val changes: List<String>,
    ) {
        val days get() = (ChronoUnit.DAYS.between(start, end) + 1).coerceAtLeast(1)
        fun summary() = buildString {
            append("$start – $end · ").append(if (days == 1L) tr("1 day") else tr("{0} days", days))
            append(tr("\n\nDaily average · Highest day"))
            for (g in groups) append("\n${g.name}\n${g.average} · ${g.highest}")
            if (groups.isEmpty()) append(tr("\nNo time groups."))
            append(tr("\n\nChanges"))
            if (changes.isEmpty()) append(tr("\nNone."))
            for (change in changes) append("\n").append(change)
        }
    }
    data class Conflict(val target: Request, val until: Instant? = null, val during: String? = null)

    data class Period(
        val start: LocalDate, var day: LocalDate = start,
        val totals: MutableMap<String, Total> = linkedMapOf(), val changes: MutableList<String> = mutableListOf(),
    ) {
        fun charge(names: Set<String>, date: LocalDate, millis: Long) {
            if (day != date) {
                totals.replaceAll { _, t -> t.copy(today = 0) }
                day = date
            }
            for (name in names) totals[name] = (totals[name] ?: Total(0, 0, 0)).plus(millis)
        }
        fun report(end: LocalDate, names: List<String>): Report {
            val days = (ChronoUnit.DAYS.between(start, end) + 1).coerceAtLeast(1)
            val groups = (names + totals.keys).distinct().map { name ->
                val value = totals[name] ?: Total(0, 0, 0)
                GroupTime(name, duration(value.sum / days), duration(value.peak))
            }
            return Report(start, end, groups, changes.reversed())
        }
        fun summary(end: LocalDate, names: List<String>) = report(end, names).summary()
    }

    private val current = File(folder, "review.txt")
    private val last = File(folder, "review-previous.txt")
    private fun read(day: LocalDate, file: File = current): Period = runCatching {
        val lines = file.readLines()
        val dates = lines.first().split('\t')
        val period = Period(LocalDate.parse(dates[0]), LocalDate.parse(dates[1]))
        for (line in lines.drop(1)) {
            val fields = line.split('\t')
            if (fields.first() == "group") period.totals[fields[1]] = Total(fields[2].toLong(), fields[3].toLong(), fields[4].toLong())
            else if (fields.first() == "change") period.changes += fields[1]
        }
        period
    }.getOrElse { Period(day) }
    private fun write(file: File, body: String) {
        folder.mkdirs()
        val temp = File(folder, file.name + ".new")
        temp.writeText(body)
        check(temp.renameTo(file))
    }
    private fun save(period: Period, file: File = current) = write(file, buildString {
        append("${period.start}\t${period.day}\n")
        for ((name, t) in period.totals) append("group\t$name\t${t.sum}\t${t.today}\t${t.peak}\n")
        for (change in period.changes.takeLast(200)) append("change\t$change\n")
    })

    fun changed(vararg lines: String) = update {
        if (lines.isEmpty()) return@update
        val today = (ScheduleTime.now()?.toLocalDate() ?: LocalDate.now())
        val period = read(today)
        for (line in lines) period.changes += "$today · " + line.replace(Regex("[\\r\\n\\t]"), " ").take(480)
        save(period)
    }

    fun charge(names: Set<String>, millis: Long, now: ZonedDateTime) = update {
        if (names.isEmpty() || millis <= 0) return@update
        val day = now.toLocalDate()
        val midnight = day.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val today = (now.toInstant().toEpochMilli() - midnight).coerceIn(0, millis)
        val period = read(if (today < millis) day.minusDays(1) else day)
        if (today < millis) period.charge(names, day.minusDays(1), millis - today)
        period.charge(names, day, today)
        save(period)
    }

    fun login(groups: List<TimeGroup>, today: LocalDate = (ScheduleTime.now()?.toLocalDate() ?: LocalDate.now())) = update {
        // Freeze the group names (including unused groups) and end date at login.
        // Use the same structured records for both periods so the UI never parses formatted rows.
        val period = read(today)
        val ordered = groups.associateTo(linkedMapOf()) { it.name to Total(0, 0, 0) }
        ordered.putAll(period.totals)
        save(period.copy(day = today, totals = ordered), last)
        save(Period(today))
    }
    fun report(groups: List<TimeGroup>, previous: Boolean): Report = synchronized(lock) {
        val today = (ScheduleTime.now()?.toLocalDate() ?: LocalDate.now())
        if (previous && last.isFile) {
            val frozen = read(today, last)
            frozen.report(frozen.day, emptyList())
        } else read(today).report(today, groups.map { it.name })
    }
    fun summary(groups: List<TimeGroup>, previous: Boolean) = report(groups, previous).summary()

    private inline fun update(block: () -> Unit) {
        // A reporting failure must never prevent a policy change or a cutoff.
        synchronized(lock) { runCatching(block) }
    }
    companion object {
        private val lock = Any()
        private fun duration(ms: Long): String {
            val m = ms / 60000
            return when {
                ms in 1..59999 -> tr("<1 min")
                m < 60 -> tr("{0} min", m)
                else -> tr("{0} h {1} min", m / 60, m % 60)
            }
        }
        /** Count rules once even when a broad block overlaps several allowed entries. */
        fun conflicts(s: Settings, now: Instant = (ScheduleTime.read() ?: Instant.MIN)): List<Conflict> = buildList {
            for ((r, end) in s.temporaryBlocks().entries.sortedBy { it.value })
                if (end > now && s.overlapsAllowlist(r)) add(Conflict(r, until = end))
            for (r in s.blockedEntries())
                if (s.overlapsAllowlist(r)) add(Conflict(r, during = s.blockHours[r.listKey]))
        }

        fun changes(a: Settings, b: Settings, authenticator: Boolean = false): List<String> = buildList {
            fun compare(what: String, before: Collection<String>, after: Collection<String>) {
                (after.toSet() - before.toSet()).forEach { add(tr("{0} added · {1}", what, it)) }
                (before.toSet() - after.toSet()).forEach { add(tr("{0} removed · {1}", what, it)) }
            }
            compare(if (authenticator) tr("Allowlist (authenticator)") else tr("Allowlist"), a.owners(), b.owners())
            val now = (ScheduleTime.read() ?: Instant.MIN)
            val via = if (authenticator) tr(" (authenticator)") else ""
            val oldGrants = a.allowUntil.filterValues { it > now }
            val grants = b.allowUntil.filterValues { it > now }
            val before = a.blockedEntries().toSet()
            val after = b.blockedEntries().toSet()
            val oldPauses = a.temporaryBlocks().filterValues { it > now }
            val pauses = b.temporaryBlocks().filterValues { it > now }
            // One line per decision. A paused page may come from an open tab, so keep its
            // path out of the log. The current rule can still be inspected with the PIN.
            fun scope(r: Request) = if (r is Request.Page) tr("Page on {0}", r.name) else r.listKey
            for ((r, end) in grants) if (oldGrants[r] != end)
                add(tr("Allowed temporarily{0} · {1} · until {2}", via, scope(r), end.atZone(ScheduleTime.zone).toLocalDateTime()))
            for (r in oldGrants.keys - grants.keys) add(tr("Temporary permission ended · {0}", scope(r)))
            fun overlap(r: Request) = if (b.overlapsAllowlist(r)) tr(" (on allowlist)") else ""
            for (r in after - before) {
                val action = if (r in oldPauses) tr("Pause changed to block") else tr("Block added")
                add("$action · ${if (r in oldPauses) scope(r) else r.listKey}${overlap(r)}")
            }
            for (r in before - after) add(tr("Block removed · {0}", r.listKey))
            for ((r, end) in pauses) {
                if (oldPauses[r] != end) {
                    if (b.overlapsAllowlist(r)) add(tr("Allowlisted address paused · {0}", scope(r)))
                    else add(if (r is Request.Page) tr("Page paused") else tr("Site or host paused"))
                }
            }
            for (r in oldPauses.keys - pauses.keys) {
                if (r in after) {
                    if (r in before) add(tr("Pause changed to block · {0}{1}", scope(r), overlap(r)))
                } else add(if (r is Request.Page) tr("Page pause ended{0}", via) else tr("Site or host pause ended{0}", via))
            }
            // Approvals and imports can also create a conflict with a pre-existing rule.
            if (a.sites != b.sites || a.pages != b.pages || oldGrants != grants) {
                for (r in (before intersect after) + (oldPauses.keys intersect pauses.keys))
                    if (!a.overlapsAllowlist(r) && b.overlapsAllowlist(r))
                        add(tr("Allowlist overlaps an existing block · {0}", scope(r)))
            }
            compare(tr("Group"), a.timeGroups.map { it.name }, b.timeGroups.map { it.name })
            for (g in b.timeGroups) {
                val old = a.group(g.name)
                if (old?.pause != g.pause) add("${g.name} · " + if (g.pause == null) tr("Resumed") else tr("Paused"))
                if (old?.windows.orEmpty() != g.windows) add(tr("{0} · Hours ", g.name) +
                    g.windows.joinToString(", ") { it.label(java.util.Locale.getDefault(), true) }.ifEmpty { tr("removed") })
                if (old?.activeLimit != g.activeLimit) add("${g.name} · " +
                    (g.activeLimit?.let { tr("{0} min/day, warning {1} min", it.minutes, it.warnBefore) } ?: tr("Daily limit off")))
            }
            for ((before, after) in listOf(a.hours to b.hours, a.blockHours to b.blockHours)) {
                for (owner in before.keys + after.keys) if (before[owner] != after[owner])
                    add("$owner · ${before[owner] ?: tr("No group")} → ${after[owner] ?: tr("No group")}")
            }
            if (a.generalAccessGroup != b.generalAccessGroup)
                add(b.generalAccessGroup?.let { tr("General access · {0}", it) } ?: tr("Allowlist only"))
            if (a.youtubeFocus != b.youtubeFocus) add(if (b.youtubeFocus) tr("YouTube distractions hidden") else tr("YouTube distractions shown"))
            compare(tr("YouTube file"), a.activeYouTubeFiles.map { it.address }, b.activeYouTubeFiles.map { it.address })
            for (site in b.protectedVideo.keys - a.protectedVideo.keys) add(tr("Protected video allowed · {0}", Settings.show(site)))
            for (site in a.protectedVideo.keys - b.protectedVideo.keys) add(tr("Protected video removed · {0}", Settings.show(site)))
            compare(tr("Helper host"), a.alsoAllow.map(Settings::show), b.alsoAllow.map(Settings::show))
            // Taking a site off the list drops its helper hosts too. That's one decision, already listed above.
            fun helpers(s: Settings) = s.liveExtras().filterKeys { it in b.owners() }
                .flatMap { (owner, hosts) -> hosts.map { tr("{0} for {1}", Settings.show(it), Settings.ownerName(owner)) } }
            compare(tr("Helper host"), helpers(a), helpers(b))
            fun switched(what: String, before: Boolean, after: Boolean) {
                if (before != after) add("$what · ${if (after) tr("On") else tr("Off")}")
            }
            for (check in Captcha.entries) switched(check.label, check in a.captcha, check in b.captcha)
            switched(tr("Block parts from other sites"), a.blockOtherSites, b.blockOtherSites)
            switched(tr("Open files you choose"), a.allowFiles, b.allowFiles)
            switched(tr("Remove sites without the PIN"), a.userMayRemove, b.userMayRemove)
            switched(tr("Block and pause without the PIN"), a.userMayBlock, b.userMayBlock)
            switched(tr("Show pictures"), a.loadPictures, b.loadPictures)
        }
    }
}
