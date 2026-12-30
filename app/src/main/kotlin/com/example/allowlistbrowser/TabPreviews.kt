package com.example.allowlistbrowser

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import org.mozilla.geckoview.GeckoView

internal const val TAB_PREVIEWS_PREF = "tab-previews"
internal const val TAB_PREVIEWS_DEFAULT = true
/** Show "Copy URLs" in Tabs (off unless chosen in Settings › Browser). */
internal const val COPY_URLS_PREF = "copy-urls"
internal const val TEMPORARY_TABS_PREF = "show-temporary-tabs"

/** A stopped browser can be frozen by Android. Check elapsed time again before reusing pictures. */
internal class PreviewLifetime {
    private var hiddenAt: Long? = null
    val visible get() = hiddenAt == null

    fun hide(now: Long) {
        if (visible) hiddenAt = now
    }

    fun returnInTime(now: Long): Boolean {
        val since = hiddenAt ?: return true
        hiddenAt = null
        return now - since in 0L until AWAY_MS
    }

    companion object {
        const val MINUTES = 15
        const val AWAY_MS = MINUTES * 60_000L
    }
}

/**
 * Integration shared by the browser and the optional preview implementation. While a preview
 * shows, Cancel bars (a soft red pill on the paper) cover the top and bottom of the tab list ([TabPreviewViews.cancelTop] and
 * [TabPreviewViews.cancelBottom]); letting go over one keeps the list, letting go anywhere else
 * opens the tab shown.
 */
internal interface TabPreviews<T : Any> {
    /** [unavailable]: what the card says where there's no picture. */
    data class Row<T>(
        val tab: T, val view: View, val actions: View, val title: String,
        val unavailable: String = tr("Preview unavailable"), val address: String = "", val savedId: String? = null,
    )

    fun rows(rows: List<Row<T>>)
    fun dispatch(event: MotionEvent, sendToList: (MotionEvent) -> Boolean): Boolean
    fun capture(tab: T, url: String, savedId: String?,
                confirm: ((Boolean) -> Unit) -> Unit, stillVisible: () -> Boolean)
    fun forget(tab: T)
    fun cancelGesture()
    fun hide()
    fun resume()
    fun clear()
    fun close()

    /** Settings can erase snapshots immediately, including while the browser is behind it. */
    companion object {
        private val active = java.util.WeakHashMap<TabPreviews<*>, Unit>()
        fun register(previews: TabPreviews<*>) { active[previews] = Unit }
        fun unregister(previews: TabPreviews<*>) { active.remove(previews) }
        fun clearAll() = active.keys.forEach { it.clear() }
    }
}

/** [switcher]: the whole Tabs view (list and its button rows), which the Cancel bars cover the edges of. */
internal data class TabPreviewViews(
    val content: FrameLayout, val list: ScrollView, val web: GeckoView,
    val switcher: View, val cancelTop: View, val cancelBottom: View,
)
