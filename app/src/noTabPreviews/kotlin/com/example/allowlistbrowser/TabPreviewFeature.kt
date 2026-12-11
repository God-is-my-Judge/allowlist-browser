package com.example.allowlistbrowser

internal const val TAB_PREVIEWS_AVAILABLE = false

internal fun <T : Any> createTabPreviews(
    views: TabPreviewViews,
    allowedUrl: (T) -> String?,
    open: (T) -> Unit,
): TabPreviews<T>? = null
