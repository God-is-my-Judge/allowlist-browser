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
            append("$start – $end · ").append(if (days == 1L) "1 day" else "$days days")
            append("\n\nDaily average · Highest day")
            for (g in groups) append("\n${g.name}\n${g.average} · ${g.highest}")
            if (groups.isEmpty()) append("\nNo time groups.")
            append("\n\nChanges")
            if (changes.isEmpty()) append("\nNone.")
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
                ms in 1..59999 -> "<1 min"
                m < 60 -> "$m min"
                else -> "${m / 60} h ${m % 60} min"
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
                (after.toSet() - before.toSet()).forEach { add("$what added · $it") }
                (before.toSet() - after.toSet()).forEach { add("$what removed · $it") }
            }
            compare(if (authenticator) "Allowlist (authenticator)" else "Allowlist", a.owners(), b.owners())
            val now = (ScheduleTime.read() ?: Instant.MIN)
            val before = a.blockedEntries().toSet()
            val after = b.blockedEntries().toSet()
            val oldPauses = a.temporaryBlocks().filterValues { it > now }
            val pauses = b.temporaryBlocks().filterValues { it > now }
            // One line per decision. A paused page may come from an open tab, so keep its
            // path out of the log. The current rule can still be inspected with the PIN.
            fun scope(r: Request) = if (r is Request.Page) "Page on ${r.name}" else r.listKey
            fun overlap(r: Request) = if (b.overlapsAllowlist(r)) " (on allowlist)" else ""
            for (r in after - before) {
                val action = if (r in oldPauses) "Pause changed to block" else "Block added"
                add("$action · ${if (r in oldPauses) scope(r) else r.listKey}${overlap(r)}")
            }
            for (r in before - after) add("Block removed · ${r.listKey}")
            for ((r, end) in pauses) {
                if (oldPauses[r] != end) {
                    if (b.overlapsAllowlist(r)) add("Allowlisted address paused · ${scope(r)}")
                    else add(if (r is Request.Page) "Page paused" else "Site or host paused")
                }
            }
            for (r in oldPauses.keys - pauses.keys) {
                if (r in after) {
                    if (r in before) add("Pause changed to block · ${scope(r)}${overlap(r)}")
                } else add(if (r is Request.Page) "Page pause ended" else "Site or host pause ended")
            }
            // Approvals and imports can also create a conflict with a pre-existing rule.
            if (a.sites != b.sites || a.pages != b.pages) {
                for (r in (before intersect after) + (oldPauses.keys intersect pauses.keys))
                    if (!a.overlapsAllowlist(r) && b.overlapsAllowlist(r))
                        add("Allowlist overlaps an existing block · ${scope(r)}")
            }
            compare("Group", a.timeGroups.map { it.name }, b.timeGroups.map { it.name })
            for (g in b.timeGroups) {
                val old = a.group(g.name)
                if (old?.pause != g.pause) add("${g.name} · " + if (g.pause == null) "Resumed" else "Paused")
                if (old?.windows.orEmpty() != g.windows) add("${g.name} · Hours " +
                    g.windows.joinToString(", ") { it.label(java.util.Locale.getDefault(), true) }.ifEmpty { "removed" })
                if (old?.activeLimit != g.activeLimit) add("${g.name} · " +
                    (g.activeLimit?.let { "${it.minutes} min/day, warning ${it.warnBefore} min" } ?: "Daily limit off"))
            }
            for ((before, after) in listOf(a.hours to b.hours, a.blockHours to b.blockHours)) {
                for (owner in before.keys + after.keys) if (before[owner] != after[owner])
                    add("$owner · ${before[owner] ?: "No group"} → ${after[owner] ?: "No group"}")
            }
            if (a.generalAccessGroup != b.generalAccessGroup)
                add(b.generalAccessGroup?.let { "General access · $it" } ?: "Allowlist only")
            if (a.youtubeFocus != b.youtubeFocus) add(if (b.youtubeFocus) "YouTube distractions hidden" else "YouTube distractions shown")
            if (a.alsoAllow != b.alsoAllow || a.extras != b.extras || a.captcha != b.captcha ||
                a.allowFiles != b.allowFiles || a.userMayRemove != b.userMayRemove || a.userMayBlock != b.userMayBlock ||
                a.loadPictures != b.loadPictures || a.blockOtherSites != b.blockOtherSites) add("Site rules changed")
        }
    }
}
