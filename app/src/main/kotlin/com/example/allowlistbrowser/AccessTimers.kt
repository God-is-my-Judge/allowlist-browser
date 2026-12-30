package com.example.allowlistbrowser

import java.time.Instant
import java.time.ZonedDateTime

/** One-shot changes use the same trusted clock as schedules. A deadline only
 * removes its own rule. No callback ever restores a previous list or PIN. */
internal object AccessTimers {
    fun deadline(minutes: Int, at: Instant?): Instant? =
        if (minutes <= 0 || at == null) null else at.plusSeconds(minutes * 60L)

    // A saved pause can be lengthened, never shortened by starting another timer.
    fun block(s: Settings, r: Request, minutes: Int, admin: Boolean, at: Instant?): Settings? {
        if ((!admin && !s.userMayBlock) || r is Request.Extra || s.explicitlyBlocks(r)) return null
        val end = deadline(minutes, at) ?: return null
        if (r is Request.Page && r.page !in s.pages && r !in s.allowUntil &&
            Pages.Page.currentForBlock(r.page.url) != r.page) return null
        return s.withTemporaryBlock(r, end).takeUnless { it == s }
    }

    // The caller verifies a PIN, paired code or unlocked Admin session. Do not
    // turn a pause, permanent block or existing permanent grant into a timer.
    fun allow(s: Settings, r: Request, minutes: Int, admin: Boolean, waiting: Boolean, at: Instant?): Settings? {
        if (!admin || waiting || r is Request.Extra || s.covers(r) || s.explicitlyBlocks(r)) return null
        val end = deadline(minutes, at) ?: return null
        if (s.temporaryBlocks()[r]?.let { it > at } == true) return null
        return s.copy(allowUntil = s.allowUntil + (r to end))
    }

    /** Callers re-read the current list first. A stale dialog can't end a newer rule. */
    fun end(s: Settings, r: Request, expected: Instant, block: Boolean, admin: Boolean): Settings? {
        if (block) return if (admin && s.temporaryBlocks()[r] == expected) s.withoutTemporaryBlock(r) else null
        if ((!admin && !s.userMayRemove) || s.allowUntil[r] != expected) return null
        return s.copy(allowUntil = s.allowUntil - r)
    }

    /** The old cadence was on the minute. Arbitrary durations end between ticks. */
    fun nextCheck(s: Settings, at: Instant?): Long {
        if (at == null) return 60_000L
        val nextMinute = 60_000L - Math.floorMod(at.toEpochMilli(), 60_000L)
        return (s.allowUntil.values + s.siteBlockUntil.values + s.blockUntil.values)
            .filter { it > at }.minOfOrNull { (it.toEpochMilli() - at.toEpochMilli()).coerceAtLeast(1L) }
            ?.coerceAtMost(nextMinute) ?: nextMinute
    }
}

/** The only special thing about a timed address is its lifetime. Match a page
 * using the normal allow matcher, never the broader equivalent-address block matcher. */
internal class TemporaryAccess(grants: Map<Request, Instant>, files: Set<YouTubeFile> = YouTubeFile.original) {
    private class Scope(val end: Instant, entries: List<Request>, files: Set<YouTubeFile>) {
        val sites = Allowlist(entries.filterIsInstance<Request.Site>().map { it.entry })
        val pages = Pages(entries.filterIsInstance<Request.Page>().map { it.page })
        val resources = SiteResources(sites, pages, files)
        fun matches(a: Allowlist.Address) = sites.allows(a) || pages.allows(a)
        fun hosts() = (sites.entries + resources.hosts + pages.entries.map { Allowlist.Entry(it.host) }).distinct()
    }
    private val scopes = grants.entries.groupBy({ it.value }, { it.key }).map { (end, entries) -> Scope(end, entries, files) }
    val empty get() = scopes.isEmpty()
    fun hosts() = scopes.associate { it.end to it.hosts() }
    fun matches(a: Allowlist.Address) = scopes.any { it.matches(a) }
    fun allows(a: Allowlist.Address, at: ZonedDateTime?) = at != null &&
        scopes.any { at.toInstant() < it.end && it.matches(a) }

    fun allowsEmbedded(a: Allowlist.Address, at: ZonedDateTime?, frame: Boolean, blob: Boolean, top: String?) =
        at != null && scopes.any {
            at.toInstant() < it.end && (it.sites.allows(a) ||
                (if (frame && !blob) it.pages.allows(a) else it.pages.hasHost(a)) ||
                (!frame && it.resources.allows(a, top)))
        }
}

/** The only timer changes an authenticator can authorize. No general Admin session.
 * Bind the action, duration and previous expiry, even for two changes to the same host. */
internal sealed class TimerApproval(val target: Request, val previous: Instant?) {
    class Allow(r: Request, val minutes: Int, previous: Instant? = null) : TimerApproval(r, previous)
    class Resume(r: Request, until: Instant) : TimerApproval(r, until)

    fun reservation(): String {
        // The reservation is stored in preferences. Do not save the requested page path there.
        val purpose = when (this) {
            is Allow -> "allow:$minutes"
            is Resume -> "resume"
        }
        val data = "$purpose:$previous:${target.encode()}".toByteArray()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(data)
        return "timer:" + Totp.base32(digest)
    }

    fun applyTo(s: Settings, at: Instant?, waiting: Boolean): Settings? {
        if (at == null || target is Request.Extra || previous != null && previous <= at) return null
        return when (this) {
            is Allow -> {
                if (s.allowUntil[target] != previous) return null
                AccessTimers.allow(s, target, minutes, admin = true, waiting, at)
            }
            is Resume -> AccessTimers.end(s, target, previous ?: return null, block = true, admin = true)
        }
    }
}
