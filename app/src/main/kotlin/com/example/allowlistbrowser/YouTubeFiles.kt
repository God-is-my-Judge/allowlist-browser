package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import com.example.allowlistbrowser.Pages.Page

/** A closed catalogue, shared by the PIN review, the page guard and the connection list.
 * Each address is an exact host, *.host (including children), or a path and its children.
 * Saved lists can select these entries, never supply a new pattern through this field. */
enum class YouTubeFile(
    val key: String, private val originalLabel: String, val address: String,
    val existing: Boolean = false, val optional: Boolean = false,
) {
    STREAM("streams", "Video and sound", "*.googlevideo.com", existing = true),
    CHECK("check", "Playback verification", "www.google.com/js/th", existing = true),
    EMBED("embed", "Embedded player verification", "jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa", existing = true),
    ICONS("icons", "Player buttons", "fonts.gstatic.com/s/i", existing = true),
    CONTROLS("controls", "YouTube icons", "www.gstatic.com/youtube/img", existing = true),
    THUMBNAILS("thumbnails", "Video previews and search thumbnails", "i.ytimg.com"),
    CHANNELS("channels", "Channel and comment avatars", "yt3.ggpht.com"),
    PROFILES("profiles", "Profile pictures", "lh3.googleusercontent.com"),
    ART("art", "YouTube artwork", "gstatic.com/youtube/img"),
    SEARCH("search", "Search artwork", "www.google.com/images/branding"),

    MORE_PROFILES("more-profiles", "Additional channel pictures", "yt3.googleusercontent.com", optional = true),
    CSS("css", "Desktop font styles", "fonts.googleapis.com/css", optional = true),
    CSS2("css2", "Font styles", "fonts.googleapis.com/css2", optional = true),
    FONT("roboto", "Roboto lettering", "fonts.gstatic.com/s/roboto", optional = true),
    MARQUEE("marquee", "YouTube lettering", "fonts.gstatic.com/s/youtubemarquee", optional = true),
    AD_SCRIPT("ad-script", "Ad status script", "static.doubleclick.net/instream/ad_status.js", optional = true),
    AD_ID("ad-id", "Ad identifiers", "googleads.g.doubleclick.net/pagead/id", optional = true),
    AD_MEASUREMENT("ad-measurement", "Ad measurement", "www.google.com/pagead/lvz", optional = true),
    AD_CODE("ad-code", "Ad measurement scripts", "www.gstatic.com/cv/js", optional = true);

    val label get() = tr(originalLabel)
    val host = address.substringBefore('/').removePrefix("*.")
    val entry = Entry(host, address.startsWith("*."))
    val path = if ('/' in address) Page(host, "/" + address.substringAfter('/')) else null

    companion object {
        val original = entries.filterTo(linkedSetOf()) { it.existing }
        val recommended = entries.filterTo(linkedSetOf()) { !it.optional }
        val site = Request.Site(Entry("youtube.com", subdomains = true))
        private val known = Allowlist(entries.map { it.entry })
        fun knownHost(host: String) = known.allowsHost(host)
        fun onYouTube(host: String) = host == "youtube.com" || host.endsWith(".youtube.com")

        fun decode(value: String): Set<YouTubeFile>? {
            if (value == "none") return emptySet()
            val files = linkedSetOf<YouTubeFile>()
            for (id in value.split(' ')) {
                val file = entries.firstOrNull { it.key == id } ?: return null
                if (!files.add(file)) return null
            }
            return files
        }
    }
}

/** The original player resources also serve YouTube players embedded on listed sites.
 * Newly approved resources require a matching YouTube page in this same grant. */
internal class SiteResources(
    private val sites: Allowlist, private val pages: Pages, files: Set<YouTubeFile>,
) {
    private val youtube = sites.entries.any { YouTubeFile.onYouTube(it.host) } ||
        pages.entries.any { YouTubeFile.onYouTube(it.host) }
    private val selected = if (youtube) files else emptySet()
    private val shared = (pages.companions() + Pages.companionsOfSites(sites.entries))
        .filter { it != Pages.YOUTUBE_VIDEO || YouTubeFile.STREAM in files }
    private val sharedHosts = Allowlist(shared)
    private val sharedPaths = Pages(selected.filter { it.existing }.mapNotNull { it.path })
    private val localHosts = Allowlist(selected.filter { !it.existing && it.path == null }.map { it.entry })
    private val localPaths = Pages(selected.filterNot { it.existing }.mapNotNull { it.path })
    val hosts = (shared + selected.map { it.entry }).distinct()

    fun allows(a: Allowlist.Address, top: String?): Boolean {
        if (sharedHosts.allows(a) || sharedPaths.allows(a)) return true
        if (top == null || !localHosts.allows(a) && !localPaths.allows(a)) return false
        val owner = Allowlist.parseAddress(top, assumeHttps = false) ?: return false
        return YouTubeFile.onYouTube(owner.host) && (sites.allows(owner) || pages.allows(owner))
    }
}

internal fun Request.isYouTubeEntry() = this !is Request.Extra && YouTubeFile.onYouTube(name)

/** Show all effective built-ins on the single-change screens, including restricted paths.
 * Only a PIN-authenticated Admin may change the profile itself. */
internal fun Settings.resourcesFor(r: Request): List<String> = when {
    r.isYouTubeEntry() -> activeYouTubeFiles.map { it.address }
    else -> Request.helpers(r).map(Settings::show)
}

/** Never offer a shortcut to replace a narrow approval, timer, or restriction with the whole site. */
internal fun Settings.canOfferYouTubeSite(): Boolean =
    generalAccessGroup == null && !overlapsAllowlist(YouTubeFile.site) &&
        blockedEntries().none { it.isYouTubeEntry() } && temporaryBlocks().keys.none { it.isYouTubeEntry() }
