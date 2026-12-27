package com.example.allowlistbrowser

/** Optional, untrusted context. Permissions and identity are always derived from the Request alone. */
@ConsistentCopyVisibility
data class RequestInfo private constructor(val title: String, val reason: String) {
    companion object {
        const val TITLE_LIMIT = 1024
        const val REASON_LIMIT = 320
        private fun clean(value: String, limit: Int) = value
            .replace(Regex("[\\p{Cc}\\p{Cf}\\p{Z}]+"), " ").trim().take(limit).dropLastWhile { it.isHighSurrogate() }
        fun of(title: String, reason: String) = RequestInfo(clean(title, TITLE_LIMIT), clean(reason, REASON_LIMIT))
        fun decode(body: String): Map<Request, RequestInfo> {
            val byKey = Request.decode(body).associateBy { it.encode() }
            val result = linkedMapOf<Request, RequestInfo>()
            for (line in body.lineSequence()) if (line.startsWith("detail ")) {
                val fields = line.removePrefix("detail ").split('\t')
                val request = byKey[fields.first()] ?: continue
                if (fields.size == 3) result[request] = of(fields[1], fields[2])
            }
            return result
        }
    }
}

internal val Request.reviewUrl: String? get() = when (this) {
    is Request.Site -> "https://${entry.host}/"
    is Request.Page -> page.url
    is Request.Extra -> null
}
