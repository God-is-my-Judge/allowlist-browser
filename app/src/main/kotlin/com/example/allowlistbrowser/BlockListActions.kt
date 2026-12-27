package com.example.allowlistbrowser

import java.time.ZonedDateTime

/** Choices to show in Block list. The confirmation still checks access and hours again before saving. */
internal data class BlockListActions(
    val targets: List<Request.Site>,
    val groups: List<TimeGroup>,
    val opening: ZonedDateTime?,
    val page: Request.Page?,
) {
    val canPause get() = opening != null || groups.isNotEmpty()

    val pauseDetail get() = when {
        opening == null -> "Choose when a time group resumes"
        groups.isEmpty() -> "This site, host or page"
        else -> "This site, host, page or a time group"
    }
}

internal fun Settings.blockListActions(
    unlocked: Boolean, saved: Boolean, host: String?, url: String? = null, nextOpening: () -> ZonedDateTime?,
): BlockListActions? {
    if (!unlocked && !userMayBlock) return null
    val targets = currentBlockTargets(host)
    val groups = if (!saved) emptyList() else timeGroups.filter {
        it.pause == null && (it.name in hours.values || it.name == generalAccessGroup)
    }
    val end = if (targets.isEmpty()) null else nextOpening()
    val page = if (end == null) null else currentPageTarget(host, url)
    return BlockListActions(targets, groups, end, page)
}

/** The page shortcut is narrower than a host. Never pass through arbitrary query data. */
internal fun Settings.currentPageTarget(host: String?, url: String?): Request.Page? {
    val safe = url?.let(::pageForBlocking) ?: return null
    val page = Pages.Page.readBlock(safe)?.takeIf { it.host == host } ?: return null
    return Request.Page(page).takeUnless { explicitlyBlocks(it) || page in blockUntil }
}

internal fun ZonedDateTime.pauseAction(): String =
    if (this == toLocalDate().atStartOfDay(zone)) "Pause until midnight" else "Pause until next opening"
