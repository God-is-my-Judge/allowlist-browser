package com.example.allowlistbrowser

import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal const val TAB_PREVIEWS_AVAILABLE = true

internal fun <T : Any> createTabPreviews(
    views: TabPreviewViews,
    allowedUrl: (T) -> String?,
    open: (T) -> Unit,
): TabPreviews<T>? = TabPreviewFeature(views, allowedUrl, open)

/**
 * Snapshots of the visible web surface and a hold gesture over the existing text list: hold a
 * tab, slide to preview others, let go to open the one shown. Red Cancel bars cover the top and
 * bottom of the Tabs view meanwhile; over one, no preview shows and letting go keeps the list.
 *
 * The preview changes only on reaching another tab: between rows (they have gaps), past the last
 * one or off the list it stays on the tab it shows, rather than going and coming back, which
 * flickered. It's one card for the whole gesture, one size, gliding to each tab's row.
 */
private class TabPreviewFeature<T : Any>(
    private val views: TabPreviewViews,
    private val allowedUrl: (T) -> String?,
    private val open: (T) -> Unit,
) : TabPreviews<T> {
    private data class Shot(val url: String, val bitmap: Bitmap)
    private class Capture<T>(val tab: T, var valid: Boolean = true)

    private val context = views.content.context
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    // Android's own touch-and-hold time (0.4 s unless changed in Accessibility), but at least
    // 0.5 s: a little longer than a long press, so starting to scroll the list rarely triggers it.
    private val holdMs = maxOf(ViewConfiguration.getLongPressTimeout().toLong(), MIN_HOLD_MS)
    private var inCancel = false
    private val shots = LinkedHashMap<T, Shot>(MAX_SHOTS + 1, .75f, true)
    private var capture: Capture<T>? = null
    private var rows = emptyList<TabPreviews.Row<T>>()
    private var hold: Runnable? = null
    private var startX = 0f
    private var startY = 0f
    private var claimed = false
    private var activeRow: TabPreviews.Row<T>? = null
    private var card: Card? = null

    /** The preview card: its title, its picture or note, and where it was laid out (it glides from there). */
    private class Card(val panel: LinearLayout, val title: TextView, val picture: ImageView, val note: TextView, val top: Int)

    override fun rows(rows: List<TabPreviews.Row<T>>) {
        // Redrawn mid-gesture (a tab behind changed its title): carry on with the same tab.
        if (claimed) {
            this.rows = rows
            val tab = activeRow?.tab ?: return
            rows.firstOrNull { it.tab == tab }?.let { activeRow = it } ?: hideCard()
            return
        }
        cancelGesture()
        this.rows = rows
    }

    override fun dispatch(event: MotionEvent, sendToList: (MotionEvent) -> Boolean): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            cancelGesture()
            claimed = false
            startX = event.x
            startY = event.y
            val row = rowAt(startY)?.takeIf { coversX(it.openArea, startX) }
            if (row != null) {
                val downTime = event.downTime
                hold = Runnable {
                    hold = null
                    if (!row.view.isShown) return@Runnable
                    claimed = true
                    // End the ScrollView's ordinary tap/scroll before taking over the same stream.
                    val cancel = MotionEvent.obtain(
                        downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, startX, startY, 0,
                    )
                    try { sendToList(cancel) } finally { cancel.recycle() }
                    views.list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    showCancelBars()
                    show(row)
                }.also { handler.postDelayed(it, holdMs) }
            }
        } else if (claimed) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    val cancelling = overCancel(event.y)
                    if (cancelling != inCancel) {
                        inCancel = cancelling
                        views.list.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        for (bar in listOf(views.cancelTop, views.cancelBottom)) {
                            (bar as? TextView)?.text = if (cancelling) "Let go to cancel" else "Cancel"
                            bar.isActivated = cancelling
                        }
                    }
                    // Over a gap or past the rows, the tab shown stays until another is reached.
                    if (cancelling) hideCard()
                    else rowAt(event.y)?.takeIf { it != activeRow }?.let(::show)
                }
                MotionEvent.ACTION_UP -> {
                    val chosen = activeRow?.tab?.takeUnless { overCancel(event.y) }
                    cancelGesture()
                    claimed = false
                    chosen?.let(open)
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelGesture()
                    claimed = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> cancelGesture()
            }
            return true
        } else if (action != MotionEvent.ACTION_MOVE ||
            kotlin.math.abs(event.x - startX) > slop || kotlin.math.abs(event.y - startY) > slop
        ) {
            cancelGesture()
        }
        return sendToList(event)
    }

    /** The Cancel bars: the Tabs view's top and bottom edges, as tall as the buttons there (or 56 dp). */
    private fun barHeights(): Pair<Int, Int> {
        val listTop = position(views.list)[1]
        val switcherTop = position(views.switcher)[1]
        val top = maxOf(dp(56), listTop - switcherTop)
        val bottom = maxOf(dp(56), switcherTop + views.switcher.height - (listTop + views.list.height))
        return top to bottom
    }

    private fun overCancel(y: Float): Boolean {
        if (!views.cancelTop.isShown) return false
        val screenY = y + position(views.list)[1]
        val switcherTop = position(views.switcher)[1]
        val (top, bottom) = barHeights()
        return screenY < switcherTop + top || screenY >= switcherTop + views.switcher.height - bottom
    }

    private fun showCancelBars() {
        val (top, bottom) = barHeights()
        views.cancelTop.layoutParams = views.cancelTop.layoutParams.apply { height = top }
        views.cancelBottom.layoutParams = views.cancelBottom.layoutParams.apply { height = bottom }
        inCancel = false
        for (bar in listOf(views.cancelTop, views.cancelBottom)) {
            (bar as? TextView)?.text = "Cancel"
            bar.isActivated = false
            bar.visibility = View.VISIBLE
        }
    }

    private fun rowAt(y: Float): TabPreviews.Row<T>? {
        if (y < 0 || y >= views.list.height || overCancel(y)) return null
        val screenY = y + position(views.list)[1]
        return rows.firstOrNull { row ->
            val top = position(row.view)[1]
            row.view.isShown && screenY >= top && screenY < top + row.view.height
        }
    }

    private fun coversX(view: View, x: Float): Boolean {
        val screenX = x + position(views.list)[0]
        val left = position(view)[0]
        return screenX >= left && screenX < left + view.width
    }

    private fun position(v: View) = IntArray(2).also(v::getLocationOnScreen)
    private fun dp(value: Int) = Ui.dp(context, value)

    override fun capture(tab: T, url: String, stillVisible: () -> Boolean) {
        if (capture != null || !stillVisible()) return
        val surface = surfaceIn(views.web) ?: return
        if (!surface.holder.surface.isValid || surface.width < 2 || surface.height < 2) return
        val scale = minOf(.5f, 360f / surface.width, 640f / surface.height)
        val bitmap = Bitmap.createBitmap(
            (surface.width * scale).toInt().coerceAtLeast(1),
            (surface.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val request = Capture(tab)
        capture = request
        try {
            PixelCopy.request(surface, bitmap, { result ->
                capture = null
                if (request.valid && result == PixelCopy.SUCCESS && stillVisible() && allowedUrl(tab) == url) {
                    shots[tab] = Shot(url, bitmap)
                    if (shots.size > MAX_SHOTS) shots.remove(shots.entries.first().key)
                    activeRow?.takeIf { it.tab == tab }?.let(::show)
                } else bitmap.recycle()
            }, handler)
        } catch (_: IllegalArgumentException) {
            // The rendering surface can disappear between the validity check and the copy.
            capture = null
            bitmap.recycle()
        }
    }

    private fun surfaceIn(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) surfaceIn(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun show(row: TabPreviews.Row<T>) {
        activeRow = row
        val url = allowedUrl(row.tab)
        val image = shots[row.tab]?.takeIf { url != null && it.url == url }?.bitmap
        val margin = dp(16)
        val (barTop, barBottom) = barHeights()
        val switcherTop = position(views.switcher)[1] - position(views.content)[1]
        val listTop = switcherTop + barTop
        val listBottom = switcherTop + views.switcher.height - barBottom
        val current = card
        val width = current?.panel?.layoutParams?.width
            ?: minOf(dp(320), (views.content.width * .72f).toInt(), views.content.width - 2 * margin)
        val height = current?.panel?.layoutParams?.height ?: run {
            val room = listBottom - listTop
            val maxHeight = minOf(dp(390), (room * .70f).toInt(), room - 2 * margin)
            if (width < dp(100) || maxHeight < dp(72)) return
            // One size for every tab: the pictures' shape when there are any, so only the picture changes.
            val pictured = rows.firstNotNullOfOrNull { shots[it.tab]?.bitmap }
            (TITLE_DP.let(::dp) + (pictured?.let { width * it.height / it.width } ?: dp(92))).coerceAtMost(maxHeight)
        }
        val center = position(row.view)[1] - position(views.content)[1] + row.view.height / 2
        val top = (center - height / 2).coerceIn(listTop + margin, maxOf(listTop + margin, listBottom - margin - height))
        val shown = current ?: makeCard(width, height, top).also { card = it }
        shown.title.text = row.title
        if (image != null) {
            shown.picture.setImageBitmap(image)
            shown.picture.visibility = View.VISIBLE
            shown.note.visibility = View.GONE
        } else {
            shown.picture.setImageDrawable(null)
            shown.picture.visibility = View.GONE
            shown.note.text = row.unavailable
            shown.note.visibility = View.VISIBLE
        }
        val dy = (top - shown.top).toFloat()
        if (current == null || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            shown.panel.animate().cancel()
            shown.panel.translationY = dy
        } else if (shown.panel.translationY != dy) {
            shown.panel.animate().translationY(dy).setDuration(GLIDE_MS).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun makeCard(width: Int, height: Int, top: Int): Card {
        val title = TextView(context).apply {
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Ui.INK)
            textSize = 15f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
        }
        val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val note = TextView(context).apply {
            setTextColor(Ui.GREY)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
        }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(context, Ui.PAPER, radius = 14, stroke = Ui.LINE)
            elevation = dp(14).toFloat()
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TITLE_DP)))
            addView(FrameLayout(context).apply {
                setBackgroundColor(Ui.SAND)
                addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(note, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        views.content.addView(panel, FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = top
        })
        return Card(panel, title, picture, note, top)
    }

    override fun forget(tab: T) {
        capture?.takeIf { it.tab == tab }?.valid = false
        shots.remove(tab)
        if (activeRow?.tab == tab) cancelGesture()
    }

    private fun hideCard() {
        activeRow = null
        card?.panel?.let { it.animate().cancel(); views.content.removeView(it) }
        card = null
    }

    override fun cancelGesture() {
        hold?.let(handler::removeCallbacks)
        hold = null
        hideCard()
        inCancel = false
        for (bar in listOf(views.cancelTop, views.cancelBottom)) bar.visibility = View.GONE
    }

    override fun clear() {
        cancelGesture()
        capture?.valid = false
        shots.clear()
    }

    companion object {
        private const val MIN_HOLD_MS = 500L
        private const val MAX_SHOTS = 8
        private const val TITLE_DP = 42
        private const val GLIDE_MS = 120L   // the card moving to the next tab's row
    }
}
