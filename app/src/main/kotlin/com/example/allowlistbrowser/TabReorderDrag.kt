package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.roundToInt

/** The ScrollView handles ordinary swipes. Only a tab's grip takes over its touch sequence. */
internal class TabReorderDrag(private val list: ScrollView) {
    private val density = list.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(list.context).scaledTouchSlop
    private val location = IntArray(2)
    private var drag: Drag? = null

    private class Drag(val column: LinearLayout, val row: View, val from: Int,
                       val downY: Float, val grabOffset: Float) {
        var fingerY = downY
        var to = from
        var moving = false
    }

    val moving get() = drag?.moving == true

    @SuppressLint("ClickableViewAccessibility") // A tap and the keyboard both use the grip's ordinary click action.
    fun bind(grip: View, row: View, onDrop: (Int) -> Unit) {
        grip.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancel()
                    val column = row.parent as LinearLayout
                    row.getLocationOnScreen(location)
                    drag = Drag(column, row, column.indexOfChild(row), event.rawY, event.rawY - location[1])
                    list.requestDisallowInterceptTouchEvent(true)
                    view.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> drag?.let { d ->
                    d.fingerY = event.rawY
                    if (!d.moving && abs(d.fingerY - d.downY) > slop) {
                        d.moving = true
                        view.isPressed = false
                        d.row.translationZ = 6 * density
                    }
                    if (d.moving) position(d)
                }
                MotionEvent.ACTION_UP -> {
                    val d = drag
                    if (d?.moving == true) {
                        d.fingerY = event.rawY
                        position(d)
                    }
                    view.isPressed = false
                    cancel()
                    if (d?.moving == true) onDrop(d.to)
                    else if (d != null) view.performClick()
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    view.isPressed = false
                    cancel()
                }
            }
            true
        }
    }

    private fun position(d: Drag) {
        list.getLocationOnScreen(location)
        val y = (d.fingerY - location[1]).coerceIn(0f, list.height.toFloat())
        // The menu editor has an introduction and fixed rows above its movable column.
        val finger = location[1] + y
        d.column.getLocationOnScreen(location)
        val inColumn = finger - location[1]
        val first = d.column.getChildAt(0)
        val last = d.column.getChildAt(d.column.childCount - 1)
        val top = (inColumn - d.grabOffset).coerceIn(first.top.toFloat(), (last.bottom - d.row.height).coerceAtLeast(first.top).toFloat())
        d.row.translationY = top - d.row.top
        // Moving the neighbouring rows aside shows exactly where release will put the tab.
        val center = top + d.row.height / 2f
        val gap = d.row.height + (d.row.layoutParams as LinearLayout.LayoutParams).bottomMargin
        var to = d.from
        for (i in 0 until d.column.childCount) {
            if (i == d.from) continue
            val other = d.column.getChildAt(i)
            val middle = other.top + other.height / 2f
            other.translationY = when {
                i < d.from && center <= middle -> { to = minOf(to, i); gap.toFloat() }
                i > d.from && center >= middle -> { to = maxOf(to, i); -gap.toFloat() }
                else -> 0f
            }
        }
        d.to = to
        val edge = minOf(56 * density, list.height / 4f)
        val penetration = when {
            y < edge -> (y - edge) / edge
            y > list.height - edge -> (y - list.height + edge) / edge
            else -> 0f
        }
        speed = penetration * .75f * density // pixels per millisecond
        if (!scheduled && speed != 0f && list.canScrollVertically(if (speed < 0) -1 else 1)) {
            scheduled = true
            lastFrame = SystemClock.uptimeMillis()
            list.postOnAnimation(scrollFrame)
        }
    }

    private var speed = 0f
    private var scheduled = false
    private var lastFrame = 0L
    private val scrollFrame = object : Runnable {
        override fun run() {
            scheduled = false
            val d = drag ?: return
            val now = SystemClock.uptimeMillis()
            val distance = (speed * (now - lastFrame).coerceIn(1L, 40L)).roundToInt()
            list.scrollBy(0, distance)
            position(d)
        }
    }

    fun cancel() {
        val d = drag ?: return
        drag = null
        list.removeCallbacks(scrollFrame)
        scheduled = false
        speed = 0f
        d.row.translationZ = 0f
        for (i in 0 until d.column.childCount) d.column.getChildAt(i).translationY = 0f
        list.requestDisallowInterceptTouchEvent(false)
    }
}
