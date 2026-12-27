package com.example.allowlistbrowser

import java.time.Instant

/** A single, fully described change. Rebuild it from the current list after checking the PIN. */
internal data class QuickAllow(
    val target: Request,
    val addsToList: Boolean,
    val unblock: Boolean,
    val resume: Instant?,
) {
    val label get() = when (target) {
        is Request.Page -> "Page"
        is Request.Site -> if (target.entry.subdomains) "Site" else "Host"
        is Request.Extra -> if (target.owner.startsWith("https://")) "Page resources" else "Site resources"
    }

    val scope get() = when (target) {
        is Request.Page -> target.page.url + if (target.page.query.isEmpty()) "\nIncludes pages under this path." else ""
        is Request.Site -> target.name + if (target.entry.subdomains) "\nIncludes subdomains." else "\nThis host only."
        is Request.Extra -> target.name + "\nFor pictures, scripts and sound on " + target.owner + " only."
    }

    val description get() = buildList {
        if (resume != null) add("End the pause for this entry.")
        if (unblock) add("Remove this entry from the block list.")
        if (addsToList) add(if (target is Request.Extra) "Allow these resources." else "Add this entry to the allowlist.")
    }.joinToString(" ")

    fun applyTo(current: Settings): Settings? {
        if (current.quickAllow(target) != this) return null
        var edited = current
        if (resume != null) edited = edited.withoutTemporaryBlock(target)
        if (unblock) edited = edited.withoutBlock(target)
        return if (addsToList) edited.adding(target) else edited
    }

    companion object {
        /** Only pass one canonical list entry to the PIN screen, never an entire page report. */
        fun decode(value: String?): Request? = value?.takeIf { it.length <= 8192 }?.let { encoded ->
            Request.decode(encoded).singleOrNull()?.takeIf { it.encode() == encoded }
        }
    }
}

internal fun Settings.quickAllow(target: Request): QuickAllow? {
    if (QuickAllow.decode(target.encode()) != target) return null
    if (target is Request.Extra && target.owner !in owners()) return null
    val unblock = target in blockedEntries()
    // A recurring block belongs to its schedule. Only a matching, permanent entry can be removed here.
    if (unblock && target.listKey in blockHours) return null
    val resume = temporaryBlocks()[target]
    val addsToList = !covers(target)
    if (!addsToList && !unblock && resume == null) return null
    val remaining = if (unblock) withoutBlock(target) else this
    if (remaining.explicitlyBlocks(target)) return null
    return QuickAllow(target, addsToList, unblock, resume)
}

/** Offer the narrowest scope first. An embedded resource URL can carry private tokens:
 * only use its host, or a cleaned page address when it really is a frame. */
internal fun Settings.allowChoices(
    url: String, policy: Policy, part: Request.Extra? = null, embedded: Boolean = false, frame: Boolean = false,
): List<QuickAllow> {
    val address = Allowlist.parseAddress(url, assumeHttps = false)?.takeIf { it.port == null } ?: return emptyList()
    val targets = buildList {
        if (part != null) add(part)
        if (!embedded) Request.pageOf(url)?.let { add(it) }
        else if (frame) (Request.embeddedPageOf(url) as? Request.Page)?.let { add(it) }
        val site = WholeSite.of(address.host)
        val exact = Allowlist.Entry(address.host)
        if (site != address.host || exact in blockedSites || exact in siteBlockUntil) add(Request.Site(exact))
        if (site != null) add(Request.Site(Allowlist.Entry(site, subdomains = true)))
    }
    val restricted = policy.restriction(url) != null
    return targets.mapNotNull(::quickAllow).filter { action ->
        // Never turn a request for a narrower address into removal of a broader or timed rule.
        if (restricted) (action.unblock || action.resume != null) &&
            action.applyTo(this)?.policy()?.restriction(url) == null
        else !action.unblock && action.resume == null
    }
}
