package com.example.allowlistbrowser

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import org.mozilla.geckoview.GeckoView

internal const val TAB_PREVIEWS_PREF = "tab-previews"
internal const val TAB_PREVIEWS_DEFAULT = true
/** Show "Copy URLs" in Tabs (off unless chosen in Settings & More › Browser). */
internal const val COPY_URLS_PREF = "copy-urls"
internal const val TEMPORARY_TABS_PREF = "show-temporary-tabs"

/**
 * Integration shared by the browser and the optional preview implementation. While a preview
 * shows, Cancel bars (a soft red pill on the paper) cover the top and bottom of the tab list ([TabPreviewViews.cancelTop] and
 * [TabPreviewViews.cancelBottom]); letting go over one keeps the list, letting go anywhere else
 * opens the tab shown.
 */
internal interface TabPreviews<T : Any> {
    /** [unavailable]: what the card says where there's no picture. */
    data class Row<T>(
        val tab: T, val view: View, val openArea: View, val title: String,
        val unavailable: String = "Preview unavailable",
    )

    fun rows(rows: List<Row<T>>)
    fun dispatch(event: MotionEvent, sendToList: (MotionEvent) -> Boolean): Boolean
    fun capture(tab: T, url: String, stillVisible: () -> Boolean)
    fun forget(tab: T)
    fun cancelGesture()
    fun clear()
}

/** [switcher]: the whole Tabs view (list and its button rows), which the Cancel bars cover the edges of. */
internal data class TabPreviewViews(
    val content: FrameLayout, val list: ScrollView, val web: GeckoView,
    val switcher: View, val cancelTop: View, val cancelBottom: View,
)
