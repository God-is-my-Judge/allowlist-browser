package com.example.allowlistbrowser

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController

/** Gecko keeps one full-height surface. Its clipping is zero with the bar shown, negative as it hides. */
internal class ToolbarPosition(height: Int, hidden: Int, bottom: Boolean) {
    val clipping = -hidden.coerceIn(0, height)
    val barY = if (bottom) -clipping else clipping
    val pageY = if (bottom) 0 else height + clipping
}

/** Only the untappable part of the navigation inset can overlap a web page. */
internal fun gestureOverlap(navigation: Int, tappable: Int, safeBottom: Int): Int =
    if (tappable > 0) 0 else (navigation - safeBottom).coerceAtLeast(0)

/** Reads gestures without consuming Gecko's taps, text selection or horizontal swipes. */
internal class BrowserScroll(
    private val bar: View, private val page: GeckoView, private val frame: DesktopFrame, content: FrameLayout,
    private val bottom: () -> Boolean, private val active: () -> Boolean,
    private val onQuietShort: (Boolean) -> Unit, private val reload: () -> Unit,
) {
    private val density = page.resources.displayMetrics.density
    private val prefs = Ui.prefs(page.context)
    private var moving: ValueAnimator? = null
    private var toolbarHeight = -1
    private var offset = 0
    private var hidden = false
    private var quietShort = false
        set(value) {
            if (field == value) return
            field = value
            onQuietShort(value)
        }
    private var last = 0
    private var distance = 0
    private var tracking = false
    private var pull = false
    private var gesture = 0L
    private var overscroll = false
    private var x = 0f
    private var y = 0f
    private val hint = TextView(page.context).apply {
        visibility = View.GONE
        textSize = 15f
        setTextColor(Ui.INK)
        background = Ui.rounded(context, Ui.PAPER, radius = 24, stroke = Ui.BLUE)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        elevation = dp(5).toFloat()
        content.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
    }
    private fun dp(v: Int) = (density * v).toInt()

    init {
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Find in page, rotation and the keyboard can all change the bar's height.
            if (bar.height != toolbarHeight) {
                moving?.cancel()
                position(if (hidden) bar.height else 0)
            }
        }
    }

    private fun position(amount: Int) {
        val height = if (bar.visibility == View.VISIBLE) bar.height else 0
        if (height != toolbarHeight) {
            page.setDynamicToolbarMaxHeight(if (frame.fitted) 0 else height)
            toolbarHeight = height
        }
        // Changing layout margins here resizes the surface on every frame and can flash the
        // window background at the opposite edge before the next web frame arrives.
        val frame = ToolbarPosition(height, amount, bottom())
        offset = -frame.clipping
        bar.translationY = frame.barY.toFloat()
        if (this.frame.fitted) {
            this.frame.setPadding(0, frame.pageY, 0, if (bottom()) height else 0)
        } else page.translationY = frame.pageY.toFloat()
        page.setVerticalClipping(frame.clipping)
    }

    private fun move(hide: Boolean) {
        if (hide == hidden || bar.height == 0 || (hide && page.shouldPinOnScreen())) return
        moving?.cancel()
        hidden = hide
        moving = ValueAnimator.ofInt(offset, if (hide) bar.height else 0).apply {
            duration = 165L
            addUpdateListener { position(it.animatedValue as Int) }
            start()
        }
    }

    fun show() {
        if (!quietShort) move(false)
    }

    // The Shorts carousel scrolls inside a fixed page. Gecko can request the toolbar
    // even at the very moment our change in available height resizes the video.
    fun shortPlaying(quiet: Boolean) {
        if (quiet && active() && prefs.getBoolean(HIDE, true)) {
            move(true)
            quietShort = hidden
        } else if (quietShort) {
            quietShort = false
            move(false)
        }
    }

    fun fitDesktop(fit: Boolean) {
        if (frame.fitted == fit) return
        frame.fitted = fit
        toolbarHeight = -1
        reset(last)
    }

    fun reset(scrollY: Int = 0) {
        gesture++
        tracking = false
        hint.visibility = View.GONE
        last = scrollY
        distance = 0
        moving?.cancel()
        quietShort = false
        hidden = false
        position(0)
    }

    fun scrolled(scrollY: Int) {
        val delta = scrollY - last
        last = scrollY
        if (scrollY > 0) pull = false
        if (quietShort) return
        if (scrollY <= 0) { move(false); distance = 0; return }
        if (!active() || !tracking || !prefs.getBoolean(HIDE, true)) return
        if (delta > 0 && distance < 0 || delta < 0 && distance > 0) distance = 0
        distance += delta
        if (distance >= dp(22) && scrollY >= 24) move(true)
        if (distance <= -dp(8)) move(false)
    }

    /** Gecko knows whether an inner scroll area or the site itself owns the vertical swipe. */
    fun checkPull(result: GeckoResult<PanZoomController.InputResultDetail>) {
        val id = gesture
        result.accept({ detail ->
            if (detail != null && id == gesture && tracking && pull)
                overscroll = detail.handledResult() != PanZoomController.INPUT_RESULT_HANDLED_CONTENT &&
                    detail.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP == 0 &&
                    detail.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
        }, { /* No answer means leave the gesture with the page. */ })
    }

    fun touch(event: MotionEvent, shorts: Boolean): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture++
                overscroll = false
                tracking = !shorts && active()
                distance = 0
                pull = tracking && last <= 0 && !hidden && prefs.getBoolean(PULL, true)
                x = event.rawX
                y = event.rawY
                return pull
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                val dy = event.rawY - y
                if (event.pointerCount != 1 || abs(event.rawX - x) > maxOf(dp(22).toFloat(), dy * .65f) || dy < -dp(8)) pull = false
                if (hidden && dy > dp(35)) move(false)
                val visible = pull && overscroll && dy > dp(28) && active()
                hint.visibility = if (visible) View.VISIBLE else View.GONE
                if (visible) {
                    hint.text = if (dy > dp(104)) tr("Release to reload") else tr("Pull to reload")
                    hint.translationY = minOf(dy / 3, dp(64).toFloat())
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val refresh = event.actionMasked == MotionEvent.ACTION_UP && tracking && pull &&
                    hint.visibility == View.VISIBLE && event.rawY - y > dp(104) && last <= 0 && active()
                tracking = false
                pull = false
                hint.visibility = View.GONE
                if (refresh) reload()
            }
        }
        return false
    }

    companion object {
        const val HIDE = "hide-address-on-scroll"
        const val PULL = "pull-to-reload"
    }
}
