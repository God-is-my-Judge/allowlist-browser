package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.GeckoSession
import java.io.File
import java.util.jar.JarFile

class GeckoConfigTest {
    private val hosts = Allowlist(listOf(Entry("wikipedia.org", subdomains = true), Entry("bücher.example"))).entries

    @Test fun pacListsNormalizedHostsAndBlocksTheRest() {
        val pac = GeckoConfig.pac(hosts)
        assertTrue(pac.contains("e=['xn--bcher-kva.example']"))
        assertTrue(pac.contains("s=['wikipedia.org']"))
        assertTrue(pac.endsWith("return 'PROXY 127.0.0.1:9';}"))
        assertFalse(pac.contains("\""))
    }

    @Test fun yamlHasNoDirectFallbackAndEncodesThePac() {
        val y = GeckoConfig.yaml(hosts)
        assertTrue(y.startsWith("prefs:\n"))
        assertTrue(y.contains("  network.proxy.type: 2\n"))
        assertTrue(y.contains("  network.proxy.failover_direct: false\n"))
        assertTrue(y.contains("  network.proxy.allow_bypass: false\n"))
        assertTrue(y.contains("  network.captive-portal-service.enabled: false\n"))
        val pacLine = y.lines().first { it.contains("autoconfig_url") }
        assertTrue(pacLine.contains("data:application/x-ns-proxy-autoconfig,function%20FindProxyForURL"))
        assertFalse("nothing unencoded in the URL", pacLine.substringAfter(",").trimEnd('"').any { it in " '\"{};=" })
    }

    @Test fun aLoginFormCannotStartTheExcludedPasskeyClient() {
        for (connections in listOf(hosts, null)) {
            val prefs = GeckoConfig.yaml(connections).lines()
            assertTrue("  security.webauth.webauthn: false" in prefs)
            assertTrue("  security.webauthn.enable_conditional_mediation: false" in prefs)
        }
    }

    /** Review new callers on engine upgrades before they can fail inside a native callback. */
    @Test fun onlyTheDisabledPasskeyCodeReferencesPlayServices() {
        val source = requireNotNull(GeckoSession::class.java.protectionDomain?.codeSource)
        val engine = File(source.location.toURI())
        val reviewed = setOf(
            "org/mozilla/gecko/util/WebAuthnUtils.class",
            "org/mozilla/geckoview/WebAuthnTokenManager.class",
        )
        JarFile(engine).use { jar ->
            val unexpected = jar.entries().asSequence()
                .filter { it.name.endsWith(".class") && it.name !in reviewed }
                .filter { entry ->
                    // Class references use slashes. A reflective lookup can use the dotted form.
                    val bytes = jar.getInputStream(entry).use { it.readBytes() }
                    val text = bytes.toString(Charsets.ISO_8859_1)
                    "com/google/android/gms/" in text || "com.google.android.gms." in text
                }.map { it.name }.toList()
            assertTrue("Check GeckoView references to excluded Play services classes in $unexpected", unexpected.isEmpty())
        }
    }

    @Test fun anyHostWhenBlockingIsOff() {
        assertTrue(GeckoConfig.pac(null).contains("return 'DIRECT';}"))
    }

    @Test fun explicitBlocksPrecedeConnectionsEvenWhenOtherHostsAreAllowed() {
        val blocked = listOf(Entry("en.wikipedia.org"), Entry("bad.example", subdomains = true))
        for (allowed in listOf(hosts, null)) {
            val pac = GeckoConfig.pac(allowed, blocked)
            assertTrue(pac.contains("e=['en.wikipedia.org'],s=['bad.example']"))
            assertTrue(pac.indexOf("return 'PROXY 127.0.0.1:9';") in 0 until pac.indexOf("return 'DIRECT';"))
        }
    }

    @Test fun engineHonorsBothThePauseDeadlineAndTheWeeklyHours() {
        val group = TimeGroup("Monday", listOf(TimeWindow(setOf(java.time.DayOfWeek.MONDAY),
            java.time.LocalTime.NOON, java.time.LocalTime.of(13, 0))))
        val pause = GeneralAccessPause.UntilOpening(java.time.Instant.ofEpochMilli(123456789))
        val script = GeckoConfig.pac(hosts, generalAccess = group, pause = pause)
        assertTrue(script.contains("if(t.getTime()>=123456789&&((m>=720&&m<=779)))return 'DIRECT'"))
        assertFalse(GeckoConfig.pac(hosts, generalAccess = group, pause = GeneralAccessPause.UntilPin).contains("m>=720"))
    }

    @Test fun scheduledDenialsPrecedeGeneralAccessInTheEngine() {
        val group = TimeGroup("Sunday late", listOf(TimeWindow(setOf(java.time.DayOfWeek.SUNDAY),
            java.time.LocalTime.of(23, 0), java.time.LocalTime.of(0, 30))))
        val script = GeckoConfig.pac(hosts, generalAccess = group,
            timedBlocks = listOf(group to listOf(Entry("quiet.example"))),
            timedAllows = listOf(group to listOf(Entry("only-late.example"))))
        val range = "(m>=10020&&m<=10079)||(m>=0&&m<=29)"
        assertTrue(script.contains("if($range){var e=['quiet.example']"))
        assertTrue(script.contains("if(!($range)){var e=['only-late.example']"))
        val direct = script.indexOf("if($range)return 'DIRECT'")
        assertTrue("both restriction branches run before allowing general access",
            script.indexOf("only-late.example") in 1 until direct && script.indexOf("quiet.example") in 1 until direct)
    }
}
