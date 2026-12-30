package com.example.allowlistbrowser

import java.time.Instant

/**
 * The engine's startup settings (a YAML file GeckoView reads before it starts, so they
 * apply to its very first connection). Plain Kotlin, unit-tested.
 *
 * Third layer of the allowlist, underneath the page check and the request guard: a proxy
 * script (PAC) that lets the engine connect directly only to listed hosts and sends every
 * other connection to a dead address, with no fallback. That covers connections the
 * engine makes on its own, which the guard never sees: Mozilla's remote settings and
 * Wi-Fi sign-in check, certificate checks, and "warm-up" connections pages ask for.
 * The rest switches those features off outright.
 */
object GeckoConfig {
    private const val REFUSE = "PROXY 127.0.0.1:9"

    /** [hosts]: everything the engine may connect to (the list plus "also allow"). Null = any host. */
    fun pac(
        hosts: List<Allowlist.Entry>?, blocked: List<Allowlist.Entry> = emptyList(),
        generalAccess: TimeGroup? = null, timedBlocks: List<Pair<TimeGroup, List<Allowlist.Entry>>> = emptyList(),
        timedAllows: List<Pair<TimeGroup, List<Allowlist.Entry>>> = emptyList(),
        pause: GeneralAccessPause = GeneralAccessPause.None,
        siteBlockUntil: Map<Allowlist.Entry, Instant> = emptyMap(),
        clock: ProxyTime? = ProxyTime.current(),
        temporaryHosts: Map<Instant, List<Allowlist.Entry>> = emptyMap(),
    ): String {
        if (hosts == null && blocked.isEmpty() && timedBlocks.isEmpty() && timedAllows.isEmpty() && siteBlockUntil.isEmpty() && temporaryHosts.isEmpty()) {
            return "function FindProxyForURL(u,h){return 'DIRECT';}"
        }
        if (clock == null) {
            // Withhold scheduled hosts and general access until the next successful time check.
            val closed = blocked + (timedBlocks + timedAllows).flatMap { it.second } + siteBlockUntil.keys
            return "function FindProxyForURL(u,h){h=String(h).toLowerCase().replace(/[.]$/, '');" +
                hostChecks(closed, REFUSE) + (if (hosts == null) "return 'DIRECT';"
                else hostChecks(hosts, "DIRECT") + "return '$REFUSE';") + "}"
        }
        // Hosts are normalized names ([a-z0-9.-] only), so they can't break out of the quotes.
        return buildString {
            append("function FindProxyForURL(u,h){h=String(h).toLowerCase();if(h.slice(-1)==='.')h=h.slice(0,-1);")
            append(hostChecks(blocked, REFUSE))
            if (generalAccess != null || timedBlocks.isNotEmpty() || timedAllows.isNotEmpty() || siteBlockUntil.isNotEmpty() || temporaryHosts.isNotEmpty()) {
                append(clock.script())
            }
            for ((end, entries) in siteBlockUntil.entries.groupBy({ it.value }, { it.key })) {
                append("if(t.getTime()<${end.toEpochMilli()}){${hostChecks(entries, REFUSE)}}")
            }
            for ((group, entries) in timedBlocks) append("if(${hours(group)}){${hostChecks(entries, REFUSE)}}")
            for ((group, entries) in timedAllows) append("if(!(${grant(group)})){${hostChecks(entries, REFUSE)}}")
            // Only connect while this grant is live. The page guard checks paths.
            // Test all denials above, then fall through to independent permissions below.
            for ((end, entries) in temporaryHosts) {
                append("if(t.getTime()<${end.toEpochMilli()}){${hostChecks(entries, "DIRECT")}}")
            }
            if (generalAccess != null) {
                val hours = grant(generalAccess)
                when (pause) {
                    GeneralAccessPause.None -> append("if($hours)return 'DIRECT';")
                    is GeneralAccessPause.UntilOpening -> append("if(t.getTime()>=${pause.opening.toEpochMilli()}&&($hours))return 'DIRECT';")
                    GeneralAccessPause.Manual, GeneralAccessPause.UntilPin -> Unit
                }
            }
            if (hosts == null) append("return 'DIRECT';")
            else append(hostChecks(hosts, "DIRECT")).append("return '$REFUSE';")
            append("}")
        }
    }

    private fun grant(group: TimeGroup): String {
        val scheduled = if (group.windows.isEmpty() && group.limit != null) "true" else hours(group)
        val pause = group.pause ?: return scheduled
        val end = pause.until ?: return "false"
        return "t.getTime()>=${end.toEpochMilli()}&&($scheduled)"
    }

    private fun hours(group: TimeGroup): String =
        group.weekMinutes.joinToString("||") { "(m>=${it.first}&&m<=${it.last})" }.ifEmpty { "false" }

    private fun hostChecks(hosts: List<Allowlist.Entry>, result: String): String {
        if (hosts.isEmpty()) return ""
        val exact = hosts.filter { !it.subdomains }.joinToString(",") { "'${it.host}'" }
        val withSubs = hosts.filter { it.subdomains }.joinToString(",") { "'${it.host}'" }
        return "var e=[$exact],s=[$withSubs],i;" +
            "for(i=0;i<e.length;i++)if(h===e[i])return '$result';" +
            "for(i=0;i<s.length;i++)if(h===s[i]||h.slice(-s[i].length-1)==='.'+s[i])return '$result';"
    }

    /**
     * [more]: the browser settings that need the engine (privacy switches, pictures).
     * [safeBrowsing]: Google Safe Browsing is on, so the engine may also reach its one host
     * (list updates and hash checks; pages there still need the list). Off, its lists don't download.
     */
    fun yaml(
        hosts: List<Allowlist.Entry>?, more: Map<String, Any> = emptyMap(), blocked: List<Allowlist.Entry> = emptyList(),
        generalAccess: TimeGroup? = null, timedBlocks: List<Pair<TimeGroup, List<Allowlist.Entry>>> = emptyList(),
        timedAllows: List<Pair<TimeGroup, List<Allowlist.Entry>>> = emptyList(), safeBrowsing: Boolean = false,
        pause: GeneralAccessPause = GeneralAccessPause.None,
        siteBlockUntil: Map<Allowlist.Entry, Instant> = emptyMap(),
        clock: ProxyTime? = ProxyTime.current(),
        temporaryHosts: Map<Instant, List<Allowlist.Entry>> = emptyMap(),
    ): String {
        val connect = if (safeBrowsing && hosts != null) hosts + Allowlist.Entry(SafeBrowsing.HOST) else hosts
        val script = pac(connect, blocked, generalAccess, timedBlocks, timedAllows, pause, siteBlockUntil, clock, temporaryHosts)
        val pacUrl = "data:application/x-ns-proxy-autoconfig," + percentEncode(script)
        val prefs = linkedMapOf<String, Any>(
            // the proxy script above; never "try directly" when the dead proxy fails
            "network.proxy.type" to 2,
            "network.proxy.autoconfig_url" to pacUrl,
            "network.proxy.failover_direct" to false,
            // Firefox's own background requests retry without the proxy when it fails, unless this is off
            "network.proxy.allow_bypass" to false,
            "network.proxy.no_proxies_on" to "",
            // no connections nobody asked for
            "network.captive-portal-service.enabled" to false,
            "network.connectivity-service.enabled" to false,
            "network.dns.disablePrefetch" to true,
            "network.dns.disablePrefetchFromHTTPS" to true,
            "network.predictor.enabled" to false,
            "network.prefetch-next" to false,
            "network.http.speculative-parallel-limit" to 0,
            "network.preconnect" to false,
            "network.trr.mode" to 5,
            "security.OCSP.enabled" to 0,
            "services.settings.server" to "data:,",
            "toolkit.telemetry.enabled" to false,
            "datareporting.healthreport.uploadEnabled" to false,
            "app.normandy.enabled" to false,
            "media.gmp-manager.url" to "data:,",
            // nothing outside the page
            "dom.webnotifications.enabled" to false,
            "dom.push.enabled" to false,
            "geo.enabled" to false,
            // other sites see only the name of the site a link came from, never the page
            "network.http.referer.XOriginTrimmingPolicy" to 2,
        )
        prefs.putAll(SafeBrowsing.enginePrefs(safeBrowsing))
        prefs.putAll(more)
        // Both editions exclude the Play Services FIDO client. Even checking for a passkey
        // on an email field can otherwise load WebAuthnTokenManager and crash Gecko.
        prefs["security.webauth.webauthn"] = false
        prefs["security.webauthn.enable_conditional_mediation"] = false
        return "prefs:\n" + prefs.entries.joinToString("") { (k, v) ->
            "  $k: " + (if (v is String) "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else v.toString()) + "\n"
        }
    }

    private fun percentEncode(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) || c.toChar() in "-_.~")
                append(c.toChar())
            else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
}
