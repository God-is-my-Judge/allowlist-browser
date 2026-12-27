package com.example.allowlistbrowser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageConnectionTest {
    private val connection = PageConnection()

    @Test fun explanationFollowsOnlyTheCurrentUneditedAddress() {
        val url = "HTTP://example.org/page"
        assertEquals("This page doesn’t use HTTPS.", PageConnection.explanation(url, StringBuilder(url)))
        assertNull(PageConnection.explanation(url, "$url/changed"))
        assertNull(PageConnection.explanation(url, ""))
        assertNull(PageConnection.explanation(null, url))
    }

    @Test fun anInsecureHttpsConnectionGetsASeparateExplanation() {
        val url = "https://example.org/?next=http://other.org"
        assertNull(PageConnection.explanation(null, url))
        assertEquals("This connection isn’t secure.", PageConnection.explanation(url, url))
    }

    @Test fun typingOrRequestingHttpIsNotAResponse() {
        assertFalse(connection.warnsFor("http://example.org/"))
        connection.reported("https://example.org", secure = true)
        connection.loaded("https://example.org/")
        assertFalse(connection.warnsFor("https://example.org/?next=http://other.org"))
    }

    @Test fun httpIsMarkedEvenOnLoopbackOrWithoutARepeatedReport() {
        connection.reported("http://localhost:8080", secure = true)
        assertTrue(connection.warnsFor("http://localhost:8080/test"))
        connection.loaded("HTTP://EXAMPLE.ORG:80/start")
        assertTrue(connection.warnsFor("http://example.org/next#part"))
        assertFalse(connection.warnsFor("https://example.org/next"))
    }

    @Test fun onlyTheReportedOriginAndTabCanShowAWarning() {
        connection.reported("https://example.org", secure = false)
        assertTrue(connection.warnsFor("https://example.org:443/"))
        assertFalse(connection.warnsFor("https://example.org:8443/"))
        assertFalse(connection.warnsFor("https://example.org.other.org/"))
        assertFalse(connection.warnsFor("https://sub.example.org/"))
        assertFalse(connection.warnsFor("about:blank"))
        assertFalse(connection.warnsFor(null))
        assertFalse(PageConnection().warnsFor("https://example.org/"))
        connection.reported("https://example.org", secure = true)
        assertFalse(connection.warnsFor("https://example.org/"))
    }

    @Test fun errorsAndReleasedSessionsForgetOldReports() {
        connection.loaded("http://example.org/")
        connection.clear()
        assertFalse(connection.warnsFor("http://example.org/"))
        connection.reported("about:neterror", secure = false)
        assertFalse(connection.warnsFor("about:neterror"))
        connection.reported(null, secure = false)
        assertFalse(connection.warnsFor("https://example.org/"))
    }
}
