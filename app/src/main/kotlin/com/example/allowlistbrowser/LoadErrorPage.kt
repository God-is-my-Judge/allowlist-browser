package com.example.allowlistbrowser

import org.mozilla.geckoview.WebRequestError
import java.security.MessageDigest
import java.util.Base64

/** Local Gecko error documents. Keep addresses and site-supplied text out of these documents. */
internal object LoadErrorPage {
    private val connection get() = page(tr("Couldn’t reach this site"),
        tr("Check your connection, then try again."), retry = true)
    private val secure get() = page(tr("Secure connection unavailable"),
        tr("Check the address. If it’s correct, contact the site owner."), retry = false)

    fun forCode(code: Int): String? = when (code) {
        WebRequestError.ERROR_OFFLINE, WebRequestError.ERROR_UNKNOWN_HOST,
        WebRequestError.ERROR_CONNECTION_REFUSED, WebRequestError.ERROR_NET_INTERRUPT,
        WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_TIMEOUT,
        WebRequestError.ERROR_UNKNOWN_PROXY_HOST, WebRequestError.ERROR_PROXY_CONNECTION_REFUSED -> connection
        WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_SECURITY_SSL,
        WebRequestError.ERROR_BAD_HSTS_CERT, WebRequestError.ERROR_HTTPS_ONLY -> secure
        else -> null
    }

    private fun page(title: String, detail: String, retry: Boolean): String {
        val retryScript = "document.querySelector('button').addEventListener('click', () => location.reload());"
        val scripts = if (retry) {
            val digest = MessageDigest.getInstance("SHA-256").digest(retryScript.toByteArray(Charsets.UTF_8))
            "'sha256-${Base64.getEncoder().encodeToString(digest)}'"
        } else "'none'"
        val action = if (retry) """<button type="button">${tr("Try again")}</button><script>$retryScript</script>""" else ""
        val html = """
            <!doctype html><html lang="${Languages.tag}" dir="auto"><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src $scripts; base-uri 'none'; form-action 'none'">
            <title>$title</title><style>
            :root { color-scheme:light dark; font:1rem/1.5 system-ui,sans-serif }
            main { max-width:28rem; margin:12vh auto; padding:0 1.25rem } h1 { font-size:1.4rem }
            button { font:inherit; min-height:3rem; padding:.5rem 1.1rem; cursor:pointer }
            </style><main><h1>$title</h1><p>$detail</p>$action</main></html>
        """.trimIndent()
        return "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray(Charsets.UTF_8))
    }
}
