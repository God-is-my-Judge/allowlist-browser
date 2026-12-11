package com.example.allowlistbrowser

import com.example.allowlistbrowser.OtherApps.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherAppsTest {

    @Test fun phoneEmailMessageAndPlaceLinksGoToTheirApps() {
        assertEquals(Kind.PHONE, OtherApps.kind("tel:+1-555-010-0123"))
        assertEquals(Kind.PHONE, OtherApps.kind("TEL:5550100"))
        assertEquals(Kind.EMAIL, OtherApps.kind("mailto:someone@example.org?subject=Hi"))
        assertEquals(Kind.EMAIL, OtherApps.kind("MailTo:someone@example.org"))
        for (s in listOf("sms", "smsto", "mms", "mmsto")) assertEquals(s, Kind.MESSAGE, OtherApps.kind("$s:+15550100"))
        assertEquals(Kind.PLACE, OtherApps.kind("geo:37.8,-122.5"))
    }

    @Test fun everythingElseStaysWithTheList() {
        for (url in listOf(
            "https://example.org/", "http://tel.example/", "https://example.org/?to=tel:5550100",
            "intent://example.org/#Intent;scheme=https;package=com.android.chrome;end",
            "market://details?id=org.mozilla.firefox", "whatsapp://send?text=hi", "telnet:host",
            "tel", "javascript:location='tel:1'", "data:text/html,tel:", "file:///sdcard/tel:1",
            "about:blank", "content://tel/1", "", " tel:1",
        )) assertNull(url, OtherApps.kind(url))
    }

    @Test fun linksForOtherAppsAreToldApartFromTheWebsOwn() {
        for (url in listOf("intent://x#Intent;end", "market://details?id=x", "whatsapp://send", "fb://page/1", "Zoomus://x"))
            assertTrue(url, OtherApps.forAnotherApp(url))
        for (url in listOf("tel:1", "mailto:a@b.c", "https://x.org/", "http://x.org/", "javascript:x", "data:text/html,x",
                           "file:///x", "about:blank", "blob:https://x.org/1", "content://x/1", "moz-extension://x/y", "", "x"))
            assertFalse(url, OtherApps.forAnotherApp(url))
    }

    @Test fun oddLinksAreRefused() {
        assertNull(OtherApps.kind("tel:1\n2"))
        assertNull(OtherApps.kind("mailto:" + "a".repeat(2001)))
    }

    @Test fun theNumberAddressOrPlaceIsWhatsShownAndCopied() {
        assertEquals("+1-555-010-0123", OtherApps.target("tel:+1-555-010-0123"))
        assertEquals("+1 555 010 0123", OtherApps.target("tel:+1%20555%20010%200123"))
        assertEquals("someone@example.org", OtherApps.target("mailto:someone@example.org?subject=Hello%20there&body=x"))
        assertEquals("a@example.org,b@example.org", OtherApps.target("mailto:a@example.org,b@example.org"))
        assertEquals("someone@example.org", OtherApps.target("mailto:?to=someone%40example.org&subject=x"))
        assertEquals("+15550100123", OtherApps.target("sms:+15550100123?body=Hi"))
        assertEquals("+15550100123", OtherApps.target("smsto://+15550100123"))
        assertEquals("Golden Gate Bridge", OtherApps.target("geo:0,0?q=Golden+Gate+Bridge"))
        assertEquals("37.8,-122.5", OtherApps.target("geo:37.8,-122.5;u=35"))
        assertEquals("", OtherApps.target("geo:0,0"))
        assertEquals("", OtherApps.target("https://example.org/"))
    }

    @Test fun aBrokenEscapeIsShownAsWritten() {
        assertEquals("555%zz", OtherApps.target("tel:555%zz"))
        assertFalse(OtherApps.target("mailto:%").isEmpty())
    }
}
