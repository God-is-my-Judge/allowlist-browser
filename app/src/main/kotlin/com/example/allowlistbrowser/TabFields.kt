package com.example.allowlistbrowser

/** A title or address hit qualifies the tab, but is never counted as a match inside the document. */
internal enum class TabFields(private val originalLabel: String) {
    TITLE("Title"), ADDRESS("Address"), BOTH("Title and address");

    val label get() = tr(originalLabel)

    companion object {
        /** Called on the same worker as page pattern matches. FindPattern has mutable matching state. */
        fun matching(title: String, address: String, term: String, options: FindOptions, pattern: FindPattern?): TabFields? {
            fun matches(text: String): Boolean {
                if (pattern != null) return !pattern.findAll(text, 1, System.nanoTime() + 50_000_000L).isNullOrEmpty()
                if (term.isEmpty()) return false
                var start = 0
                while (start <= text.length - term.length) {
                    val at = text.indexOf(term, start, ignoreCase = !options.matchCase)
                    if (at < 0) return false
                    val end = at + term.length
                    if (!options.wholeWord || ((at == 0 || !FindPattern.isWord(text[at - 1])) &&
                            (end == text.length || !FindPattern.isWord(text[end])))) return true
                    start = at + 1
                }
                return false
            }
            val inTitle = matches(title)
            val inAddress = matches(address)
            return when {
                inTitle && inAddress -> BOTH
                inTitle -> TITLE
                inAddress -> ADDRESS
                else -> null
            }
        }
    }
}
