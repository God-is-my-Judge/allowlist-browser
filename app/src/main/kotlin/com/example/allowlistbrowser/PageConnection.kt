package com.example.allowlistbrowser

/** Per live tab. A security report may arrive either side of its location change. */
internal class PageConnection {
    private var insecureOrigin: Allowlist.Address? = null

    fun reported(origin: String?, secure: Boolean) {
        insecureOrigin = originOf(origin)?.takeIf { !secure || it.scheme == "http" }
    }

    // An HTTP document still needs the warning if Gecko omits a repeated security report.
    fun loaded(url: String?) {
        if (url?.startsWith("http://", ignoreCase = true) == true) reported(url, secure = false)
    }

    fun clear() { insecureOrigin = null }

    fun warnsFor(visiblePage: String?): Boolean =
        insecureOrigin != null && insecureOrigin == originOf(visiblePage)

    // Keep only the scheme, normalized host and port. Moving within a page keeps its warning.
    private fun originOf(url: String?) = url?.let { Allowlist.parseAddress(it, assumeHttps = false)?.copy(rest = "") }

    companion object {
        /** Explain the committed page only while the field still contains its full address. */
        fun explanation(insecureAddress: String?, field: CharSequence): String? = when {
            insecureAddress == null || !insecureAddress.contentEquals(field) -> null
            insecureAddress.startsWith("http://", ignoreCase = true) -> tr("This page doesn’t use HTTPS.")
            else -> tr("This connection isn’t secure.")
        }
    }
}
