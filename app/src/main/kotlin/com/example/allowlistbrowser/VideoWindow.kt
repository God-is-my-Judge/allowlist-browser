package com.example.allowlistbrowser

import kotlin.math.roundToInt

/**
 * The shape of a full-screen video, for turning the phone sideways and for the picture-in-picture
 * window. Plain Kotlin, unit-tested.
 *
 * Android accepts picture-in-picture shapes between about 1:2.39 (tall) and 2.39:1 (wide), and
 * refuses the window outside that, so wider or taller videos get the nearest shape it accepts
 * (with a little margin). An unknown size gets 16:9.
 *
 * A picture can carry black bars of its own, a film's letterbox inside a 16:9 frame (trailers often
 * do): `bars` is the share of its height that's black at the top, and again at the bottom
 * (assets/guard/fill.js measures it). The small window takes the shape of the picture between them,
 * and the page is fitted so that picture covers it.
 */
object VideoWindow {
    /** The video's size in pixels, or null when the page didn't say. */
    fun size(width: Long, height: Long): Pair<Int, Int>? =
        if (width in 1..Int.MAX_VALUE && height in 1..Int.MAX_VALUE) width.toInt() to height.toInt() else null

    /** Width and height of the picture-in-picture window's aspect ratio: the picture without its [bars]. */
    fun ratio(size: Pair<Int, Int>?, bars: Double = 0.0): Pair<Int, Int> {
        val (w, frame) = size ?: return 16 to 9
        val h = (frame * (1 - 2 * cut(bars))).roundToInt().coerceAtLeast(1)
        return when {
            w.toDouble() / h > WIDEST -> 238 to 100
            h.toDouble() / w > WIDEST -> 100 to 238
            else -> w to h
        }
    }

    /** Wider than tall: full screen turns the phone sideways for it. */
    fun landscape(size: Pair<Int, Int>?) = size != null && size.first > size.second

    /** Compare areas across rotation. Allow room for system bars and cutouts during a PiP transition. */
    fun isFullSize(width: Int, height: Int, fullWidth: Int, fullHeight: Int) =
        width.toLong() * height >= fullWidth.toLong() * fullHeight * 7 / 10

    /** A rectangle in pixels. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * Where a [video] shown whole and centred sits in a [page] of that size: in the small window the
     * page shows its video that way (assets/guard/fill.css). An unknown size fills the page. Without
     * its [bars]: the picture between them.
     */
    fun videoInPage(page: Pair<Int, Int>, video: Pair<Int, Int>?, bars: Double = 0.0): Box {
        val (pw, ph) = page
        val (vw, vh) = video ?: return Box(0, 0, pw, ph)
        val shape = vw.toDouble() / vh
        val (w, h) = if (pw.toDouble() / ph > shape) ph * shape to ph.toDouble() else pw.toDouble() to pw / shape
        val left = ((pw - w) / 2).roundToInt()
        val top = ((ph - h) / 2).roundToInt()
        val off = (h * cut(bars)).roundToInt()
        return Box(left, top + off, left + w.roundToInt(), top + h.roundToInt() - off)
    }

    /**
     * The small window keeps the page at its full-screen [page] size and has the video's shape. This
     * is the size to lay the page out at, centred in the [window], so its video covers the window
     * without bars and the rest of the page falls outside it. Scaled evenly, so nothing stretches.
     */
    fun pageInWindow(page: Pair<Int, Int>, video: Pair<Int, Int>?, window: Pair<Int, Int>, bars: Double = 0.0): Pair<Int, Int> {
        val v = videoInPage(page, video, bars)
        val vw = (v.right - v.left).coerceAtLeast(1)
        val vh = (v.bottom - v.top).coerceAtLeast(1)
        val scale = maxOf(window.first.toDouble() / vw, window.second.toDouble() / vh)
        return (page.first * scale).roundToInt() to (page.second * scale).roundToInt()
    }

    /** [bars] as used: a share of the height from 0 to [MOST_BARS]; anything else is no bars. */
    fun cut(bars: Double) = if (bars.isFinite() && bars in 0.0..MOST_BARS) bars else 0.0

    private const val WIDEST = 2.38
    const val MOST_BARS = 0.3
}
