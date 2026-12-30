package com.example.allowlistbrowser

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.mozilla.geckoview.GeckoView

internal enum class DesktopRotation(private val originalLabel: String, val orientation: Int) {
    PHONE("Follow phone", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED),
    WIDE("Landscape", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
    UPRIGHT("Portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

    val label get() = tr(originalLabel)
}

/** Position of a complete desktop display inside the available screen, in physical pixels.
 * A two-finger move keeps the original point under the midpoint until an edge is reached. */
internal class DesktopTransform(val width: Int, val height: Int, private val pageWidth: Int, private val pageHeight: Int) {
    private val fit = minOf(width.toFloat() / pageWidth, height.toFloat() / pageHeight)
    var scale = fit
        private set
    var x = (width - scale * pageWidth) / 2
        private set
    var y = (height - scale * pageHeight) / 2
        private set

    fun move(oldX: Float, oldY: Float, newX: Float, newY: Float, factor: Float) {
        val next = (scale * factor).coerceIn(fit, fit * 5)
        fun clamp(value: Float, space: Float) = if (space >= 0) space / 2 else value.coerceIn(space, 0f)
        x = clamp(newX - (oldX - x) * next / scale, width - pageWidth * next)
        y = clamp(newY - (oldY - y) * next / scale, height - pageHeight * next)
        scale = next
    }
}

/** In game view the engine lays out a wide desktop even on a narrow phone. Android applies the
 * inverse view matrix to every one-finger tap and drag, including taps after panning. */
internal class DesktopFrame(private val page: GeckoView) : FrameLayout(page.context) {
    private val desktopWidth = (80 * resources.displayMetrics.density).roundToInt().coerceIn(80, 240) * 16
    private val desktopHeight = desktopWidth * 9 / 16
    private var position: DesktopTransform? = null
    private var handling = false
    private var previousSpan = 0f
    private var previousX = 0f
    private var previousY = 0f
    var fitted = false
        set(value) {
            if (field == value) return
            field = value
            setBackgroundColor(if (value) Color.BLACK else Color.TRANSPARENT)
            if (!value) {
                page.scaleX = 1f
                page.scaleY = 1f
                page.translationX = 0f
                page.translationY = 0f
                setPadding(0, 0, 0, 0)
            }
            reset()
        }

    init { addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    fun reset() {
        position = null
        requestLayout()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        if (!fitted) return super.onMeasure(widthSpec, heightSpec)
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        page.measure(MeasureSpec.makeMeasureSpec(desktopWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(desktopHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!fitted) return super.onLayout(changed, left, top, right, bottom)
        page.layout(0, 0, desktopWidth, desktopHeight)
        val w = (width - paddingLeft - paddingRight).coerceAtLeast(1)
        val h = (height - paddingTop - paddingBottom).coerceAtLeast(1)
        if (position?.width != w || position?.height != h) position = DesktopTransform(w, h, desktopWidth, desktopHeight)
        applyPosition()
    }

    private fun applyPosition() {
        val p = position ?: return
        page.pivotX = 0f
        page.pivotY = 0f
        page.scaleX = p.scale
        page.scaleY = p.scale
        page.translationX = paddingLeft + p.x
        page.translationY = paddingTop + p.y
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!fitted) return super.dispatchTouchEvent(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) handling = false
        if (!handling && action == MotionEvent.ACTION_POINTER_DOWN) {
            // End the game's first touch exactly once. Never pass the tail of a pinch as a tap.
            val cancel = MotionEvent.obtain(event).apply { this.action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            handling = true
        }
        if (!handling) {
            super.dispatchTouchEvent(event)
            return true // A pinch can also start in a letterbox bar.
        }
        if (event.pointerCount == 2 && (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_MOVE)) {
            val x = (event.getX(0) + event.getX(1)) / 2 - paddingLeft
            val y = (event.getY(0) + event.getY(1)) / 2 - paddingTop
            val span = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1)).coerceAtLeast(1f)
            if (action == MotionEvent.ACTION_MOVE && previousSpan > 0f) {
                position?.move(previousX, previousY, x, y, span / previousSpan)
                applyPosition()
            }
            previousSpan = span
            previousX = x
            previousY = y
        } else previousSpan = 0f
        return true
    }
}
