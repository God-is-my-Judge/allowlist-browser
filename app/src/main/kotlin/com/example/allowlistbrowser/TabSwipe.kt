package com.example.allowlistbrowser

import kotlin.math.abs

/** Only the list is mirrored. Its last stored tab is nearest the bar. */
internal fun <T> List<T>.inTabListOrder(barAtBottom: Boolean): List<T> =
    if (barAtBottom) this else asReversed()

/** Only a genuinely empty start page can have focus without having an address to edit. */
internal fun canSwipeAddress(focused: Boolean, startPage: Boolean, empty: Boolean) =
    !focused || (startPage && empty)

/** In window coordinates. Respect the Back and Home gesture regions even in landscape or above the IME. */
internal fun insideSwipeArea(
    x: Float, y: Float, width: Int, height: Int,
    left: Int, right: Int, bottom: Int, bottomGap: Int,
) = x >= left && x < width - right && y < height - bottom - bottomGap

/** One finger, one step on release. Use the same distance for the preview and the final decision. */
internal class TabSwipe(private val slop: Int, private val minDistance: Int) {
    companion object {
        const val ENABLED = "tab-swipe"
        const val REVERSED = "tab-swipe-reversed"
    }

    private var reversed = false
    private var startX = 0f
    private var startY = 0f
    var tracking = false
        private set
    var claimed = false
        private set

    fun start(x: Float, y: Float, enabled: Boolean, reversed: Boolean = false) {
        this.reversed = reversed
        startX = x
        startY = y
        claimed = false
        tracking = enabled
    }

    /** Once the field has received CANCEL, keep consuming the drag even if it won't switch tabs. */
    fun cancel() { tracking = false }

    /** Cancel the field's tap once, even for a missed swipe that would otherwise open the keyboard. */
    fun claim(x: Float, y: Float, held: Boolean): Boolean {
        if (!tracking || claimed) return false
        val dx = abs(x - startX)
        val dy = abs(y - startY)
        if (held || (dy > slop && dy > dx * 1.5f)) cancel()
        if (!tracking || dx <= slop || dx < 1.5f * dy) return false
        claimed = true
        return true
    }

    /** Signed step in stored order. By default a right pull moves away from the bar. */
    fun progress(x: Float, y: Float): Float {
        val dx = x - startX
        if (!tracking || !claimed || abs(dx) <= slop || abs(dx) < 1.5f * abs(y - startY)) return 0f
        return ((if (reversed) dx else -dx) / minDistance).coerceIn(-1f, 1f)
    }

    fun finish(x: Float, y: Float): Int {
        val offset = progress(x, y).toInt()
        cancel()
        return offset
    }
}
