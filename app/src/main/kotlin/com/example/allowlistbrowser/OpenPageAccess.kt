package com.example.allowlistbrowser

/**
 * Settings can be in front while audio, picture-in-picture or a download is still active.
 * Apply tighter rules as soon as they are saved. Broader permissions must wait for the
 * browser's normal reload, which also updates the engine filter.
 */
internal class OpenPageAccess(private val current: () -> Policy) {
    @Volatile var saved: Policy? = null

    fun pageProblem(url: String) = current().pageProblem(url) ?: saved?.pageProblem(url)
    fun allowsFrame(url: String, top: String?) =
        current().allowsFrame(url, top) && saved?.allowsFrame(url, top) != false
    fun allowsPart(url: String, top: String?) =
        current().allowsPart(url, top) && saved?.allowsPart(url, top) != false
    fun allowsProtectedVideo(url: String) =
        current().allowsProtectedVideo(url) && saved?.allowsProtectedVideo(url) != false
    fun allowsDownload(url: String) =
        current().allowsDownload(url) && saved?.allowsDownload(url) != false
}
