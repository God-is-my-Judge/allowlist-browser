package com.example.allowlistbrowser

import org.junit.Assert.*
import org.junit.Test
import org.mozilla.geckoview.WebRequestError
import java.util.Base64

class LoadErrorPageTest {
    private fun html(code: Int): String {
        val uri = requireNotNull(LoadErrorPage.forCode(code))
        assertTrue(uri.startsWith("data:text/html;base64,"))
        return Base64.getDecoder().decode(uri.substringAfter(',')).toString(Charsets.UTF_8)
    }

    @Test fun interruptedConnectionHasAnOfflineUserInitiatedRetry() {
        val page = html(WebRequestError.ERROR_NET_RESET)
        assertEquals(page, html(WebRequestError.ERROR_UNKNOWN_HOST))
        assertEquals(page, html(WebRequestError.ERROR_OFFLINE))
        assertTrue(page.contains("Try again"))
        assertFalse(page.contains("http-equiv=\"refresh\"", ignoreCase = true))
    }

    @Test fun certificateAndHttpsOnlyFailuresOfferNoExceptionOrRetry() {
        val secure = html(WebRequestError.ERROR_SECURITY_BAD_CERT)
        assertEquals(secure, html(WebRequestError.ERROR_BAD_HSTS_CERT))
        assertEquals(secure, html(WebRequestError.ERROR_HTTPS_ONLY))
        assertFalse(secure.contains("<button"))
        assertFalse(secure.contains("addCertException"))
    }

    @Test fun safeBrowsingAndLocalRestrictionsKeepTheirOwnHandling() {
        assertNull(LoadErrorPage.forCode(WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI))
        assertNull(LoadErrorPage.forCode(WebRequestError.ERROR_LOCAL_NETWORK_ACCESS_DENIED))
        assertNull(LoadErrorPage.forCode(WebRequestError.ERROR_PORT_BLOCKED))
    }
}
