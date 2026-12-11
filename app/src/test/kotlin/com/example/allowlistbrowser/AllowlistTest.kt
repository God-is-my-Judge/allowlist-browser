package com.example.allowlistbrowser

import com.example.allowlistbrowser.Allowlist.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowlistTest {

    private val list = Allowlist(
        listOf(
            Entry("example.org"),                     // exact host only
            Entry("wikipedia.org", subdomains = true),
            Entry("bücher.example"),                  // international name
        )
    )

    private fun allowed(url: String) = assertTrue("should allow: $url", list.allows(url))
    private fun blocked(url: String) = assertFalse("should block: $url", list.allows(url))
    private fun typed(input: String) = Allowlist.parseAddress(input)?.url

    @Test fun exactHost() {
        allowed("https://example.org/")
        allowed("https://example.org/a/b?c=d#e")
        allowed("http://example.org/")
        blocked("https://www.example.org/")           // no subdomain rule on this entry
        blocked("https://example.com/")
    }

    @Test fun subdomainRule() {
        allowed("https://wikipedia.org/")
        allowed("https://en.wikipedia.org/wiki/Cell_(biology)")
        allowed("https://en.m.wikipedia.org/")
        blocked("https://notwikipedia.org/")          // suffix without a dot is a different site
        blocked("https://wikipedia.org.evil.com/")
        blocked("https://wikipedia.organ/")
    }

    @Test fun caseAndTrailingDot() {
        allowed("HTTPS://EXAMPLE.ORG/")
        allowed("https://Example.Org./")
        allowed("https://EN.Wikipedia.org./x")
        blocked("https://example.org../")
        blocked("https://.example.org/")
    }

    @Test fun punycode() {
        allowed("https://xn--bcher-kva.example/")
        allowed("https://bücher.example/")
        assertEquals("https://xn--bcher-kva.example/", typed("bücher.example"))
        blocked("https://bucher.example/")
    }

    @Test fun userInfoTricks() {
        blocked("https://example.org@evil.com/")
        blocked("https://example.org:443@evil.com/")
        blocked("https://evil.com@example.org/")      // any user@ part is refused, even if harmless
        blocked("https://example.org%40evil.com/")
        blocked("https://example.org\\@evil.com/")
        blocked("https://evil.com\\.example.org/")
        assertNull(typed("example.org@evil.com"))
    }

    @Test fun ipAddressesAreRefused() {
        blocked("http://93.184.215.14/")
        blocked("http://2130706433/")                 // 127.0.0.1 as one number
        blocked("http://0x7f.1/")
        blocked("http://127.1/")
        blocked("http://[::1]/")
        blocked("http://example.123/")                // browsers read a numeric last label as IPv4
    }

    @Test fun otherSchemesAreRefused() {
        listOf(
            "javascript:alert(1)", "JavaScript:alert(1)", "data:text/html,<b>x</b>",
            "file:///sdcard/x.html", "content://media/external", "intent://scan/#Intent;scheme=zxing;end",
            "about:blank", "ftp://example.org/", "ws://example.org/", "blob:https://example.org/uuid",
            "https:example.org", "https:/example.org", "//example.org/",
        ).forEach { blocked(it); assertNull(it, typed(it)) }
    }

    @Test fun whitespaceAndControlCharacters() {
        blocked("https://exa\tmple.org/")
        blocked("https://example.org\n.evil.com/")
        blocked("ht\ttps://example.org/")
        blocked("https://exa mple.org/")
        allowed("  https://example.org/  ")           // outer spaces are just trimmed
        assertNull(typed("what is a ribosome"))      // no search box
    }

    @Test fun percentEscapesInHostAreRefused() {
        blocked("https://example%2eorg/")
        blocked("https://%65xample.org/")
    }

    @Test fun ports() {
        assertEquals("https://example.org/x", typed("https://example.org:443/x"))
        assertEquals("http://example.org/", typed("http://example.org:80"))
        assertEquals("https://example.org:8443/", typed("example.org:8443"))
        allowed("https://example.org:8443/")
        blocked("https://example.org:/")
        blocked("https://example.org:99999/")
        blocked("https://example.org:12a/")
    }

    @Test fun typedAddressesAreRebuilt() {
        assertEquals("https://example.org/", typed("example.org"))
        assertEquals("https://example.org/a?b=c#d", typed("example.org/a?b=c#d"))
        assertEquals("https://example.org/?q=1", typed("example.org?q=1"))
        assertEquals("https://example.org/r?to=https://evil.com", typed("example.org/r?to=https://evil.com"))
        assertEquals("http://example.org/", typed("HTTP://Example.org."))
        // the rebuilt URL always has "/" straight after the host, so nothing later can change the host
        assertTrue(typed("example.org#@evil.com")!!.startsWith("https://example.org/"))
    }

    @Test fun redirectsAreCheckedHopByHop() {
        // The WebView reports each hop; each must pass on its own.
        val hops = listOf("https://example.org/go", "https://en.wikipedia.org/x", "https://tracker.evil.com/")
        assertEquals(listOf(true, true, false), hops.map(list::allows))
    }

    @Test fun entryParsing() {
        assertEquals(Entry("example.org", false), Entry.parse("Example.org"))
        assertEquals(Entry("wikipedia.org", true), Entry.parse(" *.wikipedia.org "))
        assertEquals(Entry("xn--bcher-kva.example", false), Entry.parse("bücher.example"))
        assertNull(Entry.parse("1.2.3.4"))
        assertNull(Entry.parse("*."))
        assertNull(Entry.parse("exa mple.org"))
    }
}
