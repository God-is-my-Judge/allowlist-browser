package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry

/**
 * The list on first start, before anything has been saved in Settings (and the fallback
 * if the saved settings can't be read). It's also all that opens during the first 48 hours
 * after installing, so there's something good to read and listen to while the wait runs.
 */
object StarterList {
    /** No home page: with no tabs open, the browser starts on a new tab. */
    const val home = ""

    val sites = listOf(
        Entry("blueletterbible.org", subdomains = true),
        // LSB includes the publisher link in its copyright notice as well as its reader.
        Entry("lsbible.org", subdomains = true),
        Entry("read.csbible.com"),
    )

    /** Single pages: an album to listen to (its artwork and audio come from bcbits.com, a companion host). */
    val pages = listOf(Pages.Page("sovereigngracemusic.bandcamp.com", "/album/prayers-of-the-saints-live"))

    /** Hosts allowed for pictures/scripts/styles only, never as pages ("also allow"). */
    val alsoAllowForResources = emptyList<Entry>()
}
