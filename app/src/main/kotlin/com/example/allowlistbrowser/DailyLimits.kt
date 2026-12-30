package com.example.allowlistbrowser

import java.time.ZoneId
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

private const val MINUTE = 60_000L

/** Zero warning minutes turns off the reminder. */
data class DailyLimit(
    val minutes: Int, val warnBefore: Int, val id: UUID = UUID.randomUUID(), val enabled: Boolean = true,
) {
    companion object {
        // Stable while an older list is read, including before the first save of the new format.
        fun legacyId(owner: String): UUID = UUID.nameUUIDFromBytes(owner.toByteArray())
    }
    fun problem(): String? = when {
        minutes !in 1..MINUTES_PER_DAY -> tr("Enter a daily limit of 1 to 1,440 minutes.")
        warnBefore !in 0 until minutes -> tr("Use a warning shorter than the limit, or 0 for none.")
        else -> null
    }

    internal val duration get() = minutes * MINUTE
    internal val warningAt get() = (minutes - warnBefore) * MINUTE
}

/**
 * One clock for all tabs, including the video window. Only the current day's totals for configured
 * groups are saved. Elapsed time measures visits. The protected schedule clock decides the day.
 */
class DailyLimits(settings: Settings, today: LocalDate, saved: String = "", private val review: AdminReview? = null,
    asOf: ZonedDateTime? = null,
) {
    private class Rule(val group: TimeGroup, val limit: DailyLimit, private val members: TimedEntries?) {
        fun matches(a: Allowlist.Address) = members?.matches(a) == true
        var used = 0L
        var warnedAt = 0L
        val reached get() = used >= limit.duration
        val remaining get() = limit.duration - used
        val minutesLeft get() = ((remaining.coerceAtLeast(0) + MINUTE - 1) / MINUTE).toInt()
        val needsWarning get() = limit.warnBefore > 0 && warnedAt != limit.warningAt
    }

    data class Update(val warnings: List<String>, val recheck: Boolean, val save: Boolean, val delay: Long?)

    private val members = settings.timedAllows().associateBy { it.group.name }
    private val generalGroup = settings.group(settings.generalAccessGroup)
    private var countedGroups = emptySet<String>()
    private val rules = run {
        settings.timeGroups.mapNotNull { group ->
            group.activeLimit?.let { Rule(group, it, members[group.name]) }
        }.associateBy { it.group.name }
    }
    private val general = rules[settings.generalAccessGroup]
    private val temporary = TemporaryAccess(settings.allowUntil)
    private val sites = settings.sitesList()
    private val pages = settings.pagesList()
    private var date = today
    // Compare both ends in the same zone. Crossing a date line alone must not refill a budget.
    private var countedZone: ZoneId? = null
    private var active = emptySet<Rule>()
    private var previous = 0L
    private var lastSave = 0L

    // The guard only needs a snapshot of which rules ran out today. Never read files per request.
    @Volatile private var exhausted: Pair<LocalDate, List<Rule>>

    init {
        val byId = rules.values.associateBy { it.limit.id.toString() }
        val rows = saved.lineSequence().iterator()
        val priorDate = if (rows.hasNext()) rows.next() else ""
        val priorZone = saved.lineSequence().firstOrNull { it.startsWith("zone ") }
            ?.removePrefix("zone ")?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        // Check for midnight in the zone that owned the budget. Rebase the retained
        // total to today's local date so changing zones never grants another full allowance.
        val compareDay = if (asOf != null && priorZone != null)
            asOf.withZoneSameInstant(priorZone).toLocalDate() else today
        countedZone = asOf?.zone ?: priorZone
        // A saved day still to come means the clock was ahead and has been put right. Keep the total
        // until the next midnight: going back to a day never grants its allowance again.
        val prior = runCatching { LocalDate.parse(priorDate) }.getOrNull()
        if (prior != null && prior >= compareDay) for (row in rows) {
            val fields = row.split('\t')
            if (fields.size != 3) continue
            val rule = byId[fields[0]] ?: byId[DailyLimit.legacyId(fields[0]).toString()] ?: continue
            rule.used = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: 0
            rule.warnedAt = fields[2].toLongOrNull() ?: 0
        }
        exhausted = date to rules.values.filter { it.reached }
    }

    fun encode() = buildString {
        append(date).append('\n')
        countedZone?.let { append("zone ").append(it.id).append('\n') }
        for (rule in rules.values) if (rule.used > 0) {
            append(rule.limit.id).append('\t').append(rule.used).append('\t').append(rule.warnedAt).append('\n')
        }
    }

    fun remainingMinutes(groupName: String?): Int? = rules[groupName]?.minutesLeft

    fun reached(address: Allowlist.Address, day: LocalDate): Boolean {
        val (counted, closed) = exhausted
        return counted == day && closed.any { it.matches(address) }
    }

    // Closing general access still permits ordinary allowlist pages and their helper hosts.
    fun generalReached(day: LocalDate): Boolean {
        val (counted, closed) = exhausted
        return general != null && counted == day && general in closed
    }

    /** Charge each active group once, even when multiple tabs or videos match its members. */
    fun update(
        urls: Collection<String>, elapsed: Long, now: ZonedDateTime, pause: GeneralAccessPause = GeneralAccessPause.None,
    ): Update {
        var delta = (elapsed - previous).coerceAtLeast(0)
        previous = elapsed
        review?.charge(countedGroups, delta, now)
        val oldLocal = now.withZoneSameInstant(countedZone ?: now.zone)
        val rollover = date != oldLocal.toLocalDate()
        val changedDay = rollover || date != now.toLocalDate() || countedZone != null && countedZone != now.zone
        date = now.toLocalDate()
        countedZone = now.zone
        if (rollover) {
            for (rule in rules.values) { rule.used = 0; rule.warnedAt = 0 }
            val sinceMidnight = now.toInstant().toEpochMilli() - oldLocal.toLocalDate().atStartOfDay(oldLocal.zone).toInstant().toEpochMilli()
            delta = minOf(delta, sinceMidnight)
        }
        val warnings = mutableListOf<String>()
        var recheck = changedDay
        for (rule in active) {
            rule.used = minOf(rule.limit.duration, rule.used + delta)
            if (rule.reached) recheck = true
        }
        if (recheck) exhausted = date to rules.values.filter { it.reached }
        val addresses = urls.mapNotNull { Allowlist.parseAddress(it, assumeHttps = false) }.filterNot { reached(it, date) }
        val next = rules.values.filterTo(mutableSetOf()) { !it.reached && !it.group.pausedAt(now) && addresses.any(it::matches) }
        // An assigned site counts by membership even when general access is paused. Only
        // pages that need general access use the additional route into this same set.
        val generalUsed = generalGroup != null && general?.reached != true && !pause.activeAt(now.toInstant()) &&
            generalGroup.grantsAccess(now) && addresses.any { !sites.allows(it) && !pages.allows(it) && !temporary.allows(it, now) }
        if (general != null && generalUsed) next.add(general)
        if (review != null) countedGroups = buildSet {
            for ((name, entries) in members) if (entries.group.grantsAccess(now) && addresses.any(entries::matches)) add(name)
            if (generalUsed) add(generalGroup.name)
        }
        var delay = CHECKPOINT
        for (rule in next) {
            if (rule.needsWarning && rule.used >= rule.limit.warningAt) {
                rule.warnedAt = rule.limit.warningAt
                val left = rule.minutesLeft
                warnings += tr("{0} {1} left today in {2}.", left, if (left == 1) tr("minute") else tr("minutes"), rule.group.name)
            }
            delay = minOf(delay, rule.remaining)
            if (rule.needsWarning) delay = minOf(delay, rule.limit.warningAt - rule.used)
        }
        val save = recheck || warnings.isNotEmpty() || active.isNotEmpty() && (next != active || elapsed - lastSave >= CHECKPOINT)
        if (save || active.isEmpty()) lastSave = elapsed
        active = next
        if (active.isEmpty() && countedGroups.isEmpty()) return Update(warnings, recheck, save, null)
        val midnight = date.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        delay = minOf(delay, midnight - now.toInstant().toEpochMilli(), CHECKPOINT - (elapsed - lastSave))
        return Update(warnings, recheck, save, delay.coerceAtLeast(1))
    }

    private companion object {
        const val CHECKPOINT = 15_000L
    }
}
