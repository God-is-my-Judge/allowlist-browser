package com.example.allowlistbrowser

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import kotlin.math.abs

/** Watch the whole row, including its padding. Buttons and the editor own ordinary taps and holds. */
@android.annotation.SuppressLint("ViewConstructor") // Constructed with the browser's views, never inflated.
internal class TabSwipeBar<T : Any>(
    private val field: EditText,
    private val tabs: () -> List<T>,
    private val current: () -> T?,
    private val atBottom: () -> Boolean,
    private val startPage: () -> Boolean,
    private val select: (T) -> Unit,
) : LinearLayout(field.context) {
    private val swipe = TabSwipe(ViewConfiguration.get(context).scaledTouchSlop, Ui.dp(context, 36))
    private val cue = SwipeCue(field)
    private val padding = Ui.dp(context, 6)
    private val pagePadding = padding + Ui.dp(context, 8)
    private var swipeEnabled = true
    private var reversed = false
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.LINE
        strokeWidth = Ui.dp(context, 2).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val location = IntArray(2)
    private var index = -1
    private var count = 0
    private var safe = false
    private val dismiss = Runnable { clearCue() }

    /** Reserve the extra strip in the toolbar so a swipe can't also turn a page or move a slider. */
    fun place() {
        cancelGesture()
        swipeEnabled = Ui.prefs(context).getBoolean(TabSwipe.ENABLED, true)
        reversed = Ui.prefs(context).getBoolean(TabSwipe.REVERSED, false)
        if (!swipeEnabled) setPadding(padding, padding, padding, padding)
        else if (atBottom()) setPadding(padding, pagePadding, padding, padding)
        else setPadding(padding, padding, padding, pagePadding)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!swipeEnabled) return
        val center = width / 2f
        val half = minOf(Ui.dp(context, 56).toFloat(), field.width * .35f)
        val y = if (atBottom()) paddingTop / 2f else height - paddingBottom / 2f
        canvas.drawLine(center - half, y, center + half, y, grip)
    }

    @Suppress("DEPRECATION")
    private fun safeStart(e: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val insets = rootWindowInsets ?: return true
        val edges = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemGestures())
            else insets.systemGestureInsets
        getLocationInWindow(location)
        // The toolbar is already below the status bar. The shade overlaps its top edge but uses
        // vertical drags, which we never claim. Leave a little extra room above the Home handle.
        val gap = if (atBottom() && edges.bottom > 0) Ui.dp(context, 6) else 0
        return insideSwipeArea(location[0] + e.x, location[1] + e.y, rootView.width, rootView.height,
            edges.left, edges.right, edges.bottom, gap)
    }

    private fun canSwipe() = canSwipeAddress(field.hasFocus(), startPage(), field.text.isEmpty())

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!swipeEnabled) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearCue()
                val visible = tabs()
                index = current()?.let(visible::indexOf) ?: -1
                count = visible.size
                safe = safeStart(event)
                swipe.start(event.x, event.y, reversed = reversed, enabled = index >= 0 && canSwipe() &&
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelGesture()
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val held = event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
                if (swipe.claim(event.x, event.y, held)) {
                    // Even a miss in the Home margin shouldn't open the keyboard.
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                    if (!safe) swipe.cancel()
                }
                if (swipe.claimed && swipe.tracking) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) release(event)
                    else if (cue.update(swipe.progress(event.x, event.y), event.x - field.left, index, count)) invalidate()
                }
            }
        }
        if (swipe.claimed) return true
        // Keep the stream even if the finger landed in a gap between controls.
        return super.dispatchTouchEvent(event) || swipe.tracking
    }

    private fun release(event: MotionEvent) {
        val offset = swipe.finish(event.x, event.y)
        clearCue()
        val visible = tabs()
        if (offset == 0 || !canSwipe() || visible.size != count || visible.getOrNull(index) !== current()) return
        val target = visible.getOrNull(index + offset)
        if (target != null) {
            select(target)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        // Adjacent start pages can look identical. Keep the position visible briefly on a blank bar.
        if (startPage() && field.text.isEmpty()) {
            cue.update(offset.toFloat(), event.x - field.left, index, count)
            invalidate()
            postDelayed(dismiss, 550)
        }
    }

    private fun clearCue() {
        removeCallbacks(dismiss)
        if (cue.visible) {
            cue.hide()
            invalidate()
        }
    }

    fun cancelGesture() {
        swipe.cancel()
        clearCue()
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child !== field || !cue.visible) return super.drawChild(canvas, child, drawingTime)
        // Never put the preview text into the editable address or its selection.
        canvas.save()
        canvas.translate(field.left.toFloat(), field.top.toFloat())
        cue.draw(canvas, reversed)
        canvas.restore()
        return false
    }
}

/** Finger-driven, with no animation clock. Pure black draws just the label, arrow and fine line. */
private class SwipeCue(private val field: EditText) {
    private val dp = field.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        strokeCap = Paint.Cap.ROUND
    }
    private val spectrum = if (Ui.black) null else LinearGradient(0f, 0f, 1f, 0f,
        intArrayOf(0x008769EF, 0x438769EF, 0x575489FF, 0x6731CDBA, 0x0031CDBA),
        floatArrayOf(0f, .32f, .57f, .77f, 1f), Shader.TileMode.CLAMP)
    private var progress = 0f
    private var finger = 0f
    private var label = ""
    private var target = -1
    private var available = false
    val visible get() = progress != 0f

    fun hide() { progress = 0f }

    /** Pure black needs no more redraws once the line is full, even if the finger keeps moving. */
    fun update(value: Float, x: Float, index: Int, count: Int): Boolean {
        if (value == progress && (spectrum == null || !available || x == finger)) return false
        val next = index + if (value < 0) -1 else 1
        if (!visible || next != target) {
            target = next
            available = next in 0 until count
            label = when {
                count == 1 -> tr("Only tab")
                next < 0 -> tr("First tab")
                next >= count -> tr("Last tab")
                else -> tr("Tab {0} of {1}", next + 1, count)
            }
        }
        progress = value
        finger = x
        return true
    }

    fun draw(canvas: Canvas, reversed: Boolean) {
        val w = field.width.toFloat()
        val h = field.height.toFloat()
        if (w <= 0 || h <= 0) return
        val amount = abs(progress)
        val ready = available && amount >= 1f
        val radius = 20f * dp
        paint.color = Ui.SAND
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        canvas.save()
        // The arrow and color trail follow the finger in both directions.
        val draggingLeft = (progress > 0) != reversed
        if (draggingLeft) canvas.scale(-1f, 1f, w / 2, h / 2)
        if (available && spectrum != null) {
            // The brightest part follows the finger. The tail fades toward the starting side.
            val x = if (draggingLeft) w - finger else finger
            val span = x.coerceIn(.25f * w, w) / .77f
            canvas.save()
            canvas.scale(span, 1f)
            paint.shader = spectrum
            paint.alpha = (255 * amount).toInt()
            canvas.drawRoundRect(0f, 0f, w / span, h, radius / span, radius, paint)
            paint.shader = null
            canvas.restore()
        }
        paint.color = if (ready) Ui.BLUE else Ui.GREY
        if (available) {
            val inset = minOf(radius, w * .2f)
            paint.strokeWidth = if (Ui.black) dp else 2 * dp
            canvas.drawLine(inset, h - 5 * dp, inset + amount * (w - 2 * inset), h - 5 * dp, paint)
            paint.strokeWidth = if (ready) 2.5f * dp else 1.5f * dp
            val tip = w - 15 * dp
            canvas.drawLine(tip - 5 * dp, h / 2 - 5 * dp, tip, h / 2, paint)
            canvas.drawLine(tip - 5 * dp, h / 2 + 5 * dp, tip, h / 2, paint)
        }
        canvas.restore()
        paint.color = if (ready) Ui.INK else Ui.GREY
        paint.textSize = minOf(field.textSize, h * .48f)
        val room = (w - 56 * dp).coerceAtLeast(0f)
        val width = paint.measureText(label)
        if (width > room) paint.textSize *= room / width
        canvas.drawText(label, w / 2, (h - paint.ascent() - paint.descent()) / 2, paint)
    }
}
