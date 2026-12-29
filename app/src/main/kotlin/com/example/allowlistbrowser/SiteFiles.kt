package com.example.allowlistbrowser

/** Suggested resource hosts observed in the Android site audit. Just suggestions until a partner
 * selects them. Use ordinary per-owner extras so blocks, schedules, review and removal still work. */
internal object SiteFiles {
    private val hosts = mapOf(
        "amazon.com" to "m.media-amazon.com images-na.ssl-images-amazon.com proxy-prod.tempo.digital.a2z.com proxy-prod.us-east-1.tempo.digital.a2z.com",
        "youtube.com" to "i.ytimg.com",
        "wikipedia.org" to "upload.wikimedia.org thumb.wikimedia.org",
        "google.com" to "www.gstatic.com maps.gstatic.com",
        "bing.com" to "t.ssl.ak.dynamic.tiles.virtualearth.net assets.msn.com",
        "apple.com" to "appleid.cdn-apple.com is1-ssl.mzstatic.com",
        "microsoft.com" to "c.s-microsoft.com",
        "yahoo.com" to "s.yimg.com",
        "github.com" to "github.githubassets.com",
        "stackoverflow.com" to "i.sstatic.net ajax.googleapis.com",
        "reddit.com" to "www.redditstatic.com styles.redditmedia.com preview.redd.it external-preview.redd.it a.thumbs.redditmedia.com b.thumbs.redditmedia.com i.redd.it",
        "facebook.com" to "z-m-static.xx.fbcdn.net static.xx.fbcdn.net",
        "instagram.com" to "static.cdninstagram.com",
        "linkedin.com" to "static.licdn.com",
        "nytimes.com" to "static01.nyt.com g1.nyt.com",
        "bbc.com" to "ichef.bbci.co.uk",
        "espn.com" to "a.espncdn.com a1.espncdn.com a2.espncdn.com a3.espncdn.com a4.espncdn.com artwork.espncdn.com",
        "walmart.com" to "i5.walmartimages.com",
        "ebay.com" to "i.ebayimg.com ir.ebaystatic.com",
        "target.com" to "assets.targetimg1.com target.scene7.com",
        "paypal.com" to "www.paypalobjects.com paypalobjects.com",
        "netflix.com" to "assets.nflxext.com occ.a.nflxso.net",
        "spotify.com" to "open.spotifycdn.com i.scdn.co encore.scdn.co charts-images.scdn.co pickasso.spotifycdn.com",
        "twitch.tv" to "k.twitchcdn.net static-cdn.jtvnw.net",
        "khanacademy.org" to "cdn.kastatic.org",
        "bestbuy.com" to "pisces.bbystatic.com",
        "bibleproject.com" to "ik.imagekit.io",
        "cbsnews.com" to "assets1.cbsnewsstatic.com assets2.cbsnewsstatic.com assets3.cbsnewsstatic.com",
        "coursera.org" to "d3njjcbhbojbot.cloudfront.net",
        "desiringgod.org" to "dg.imgix.net",
        "dropbox.com" to "cfl.dropboxstatic.com fjord.dropboxstatic.com",
        "esv.org" to "dch8lckz6x8ar.cloudfront.net",
        "etsy.com" to "i.etsystatic.com",
        "goodreads.com" to "s.gr-assets.com i.gr-assets.com",
        "homedepot.com" to "assets.thdstatic.com dam.thdstatic.com",
        "live.com" to "logincdn.msauth.net logincdn.msftauth.net lgincdnmsftuswe2.azureedge.net",
        "nationalgeographic.com" to "i.natgeofe.com",
        "npr.org" to "npr.brightspotcdn.com",
        "soundcloud.com" to "m.sndcdn.com style.sndcdn.com a-v2.sndcdn.com",
        "stripe.com" to "b.stripecdn.com images.stripeassets.com",
        "theguardian.com" to "assets.guim.co.uk i.guim.co.uk interactive.guim.co.uk",
        "venmo.com" to "www.paypalobjects.com",
    )

    fun suggestions(s: Settings, owner: String): List<Allowlist.Entry> {
        if (!s.blockOtherSites) return emptyList()
        val entry = s.sites.firstOrNull { Settings.show(it) == owner }
        val site = entry?.host ?: s.pages.firstOrNull { it.url == owner }?.host ?: return emptyList()
        fun covers(host: String) = site == host || entry?.subdomains == true && host.endsWith(".$site")
        val matches = hosts.entries.firstOrNull { site == it.key || site.endsWith("." + it.key) } ?: return emptyList()
        val covered = Allowlist(s.sites + s.alsoAllow + s.extras[owner].orEmpty() + s.blockedSites + s.siteBlockUntil.keys)
        if (matches.key == "live.com" && !covers("login.live.com")) return emptyList()
        return matches.value.split(' ').filterNot {
            covered.allowsHost(it) ||
                it.endsWith(".tempo.digital.a2z.com") && !covers("luna.amazon.com") ||
                it == "appleid.cdn-apple.com" && !covers("account.apple.com") ||
                it == "is1-ssl.mzstatic.com" && site == "account.apple.com"
        }.map { Allowlist.Entry(it) }
    }
}
