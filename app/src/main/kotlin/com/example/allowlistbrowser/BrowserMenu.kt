package com.example.allowlistbrowser

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.Switch
import kotlin.math.roundToInt

/** Build from the address bar outwards. Mirror the groups, never the order within a group. */
internal class BrowserMenu(private val c: Context, availableWidth: Int, private val bottom: Boolean) {
    private fun dp(value: Int) = Ui.dp(c, value)
    private val natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    private val width = minOf(dp((328 * c.resources.configuration.fontScale.coerceIn(1f, 1.4f)).toInt()),
        (availableWidth - dp(16)).coerceAtLeast(1))
    private val inside = width - 2 * dp(10)
    private fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val panel = column()
    private val more = column()
    private var handle: View? = null
    private val edge = dp(5)
    private val frame = FrameLayout(c).apply {
        setPadding(edge, edge, edge, edge)
        clipToPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val window = PopupWindow(frame, width + 2 * edge, WRAP_CONTENT, true).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = true
    }

    private fun add(view: View, margin: Int = 0, height: Int = WRAP_CONTENT, into: LinearLayout = panel) {
        into.addView(view, if (bottom) 0 else -1, LinearLayout.LayoutParams(MATCH_PARENT, height).apply {
            topMargin = dp(margin)
            bottomMargin = dp(margin)
        })
    }

    private fun divider(margin: Int = 0, into: LinearLayout = panel) =
        add(View(c).apply { setBackgroundColor(Ui.LINE) }, margin, height = dp(1), into = into)

    private fun plain(label: String, action: () -> Unit) = Ui.button(c, label) {
        window.dismiss()
        action()
    }.apply {
        minWidth = 0
        minimumWidth = 0
        background = Ui.rowPress(c)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        gravity = Gravity.CENTER
    }

    private fun View.preferredWidth(): Int {
        if (layoutParams == null) layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        measure(natural, natural)
        return measuredWidth
    }

    fun navigation(back: View, forward: View, reload: View, newTab: () -> Unit) {
        val create = Ui.newTabButton(c) { window.dismiss(); newTab() }
        val separate = 3 * dp(48) + dp(6) + create.preferredWidth() > inside
        val row = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (button in listOf(back, forward, reload)) {
                button.background = Ui.rowPress(c)
                addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
            if (!separate) addView(create, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        }
        add(row)
        if (separate) add(create)
        divider(margin = 5)
    }

    fun pair(label: String, icon: Int, action: () -> Unit, second: String, description: String,
             other: (() -> Unit)?, secondIcon: Int? = null): View {
        val main = plain(label, action).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            Ui.leadingIcon(c, this, icon, Ui.INK)
        }
        val side = plain(second) { other?.invoke() }.apply {
            textSize = 14f
            contentDescription = description
            setTextColor(Ui.BLUE)
            if (secondIcon != null) {
                Ui.leadingIcon(c, this, secondIcon, Ui.BLUE)
                compoundDrawablePadding = dp(5)
            }
            background = InsetDrawable(Ui.rounded(c, Ui.PAPER, radius = 12, stroke = Ui.LINE), 0, dp(5), 0, dp(5))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isEnabled = other != null
            if (!isEnabled) alpha = .45f
        }
        val stack = main.preferredWidth() + side.preferredWidth() > inside
        return LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (stack) {
                orientation = LinearLayout.VERTICAL
                side.text = description
                addView(main, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                addView(side, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            } else {
                addView(main, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(side, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
        }
    }

    fun rows(layout: MenuLayout, bookmarks: View, find: View?) {
        for ((place, group) in listOf(MenuPlace.MAIN to panel, MenuPlace.MORE to more)) {
            val showBookmarks = layout.place(MenuTool.BOOKMARKS) == place
            if (showBookmarks) add(bookmarks, into = group)
            if (find != null && layout.place(MenuTool.FIND) == place) {
                if (showBookmarks) divider(into = group)
                add(find, into = group)
            }
        }
    }

    fun desktopSite(desktop: Boolean, changed: (Boolean) -> Unit) {
        add(Switch(c).apply {
            text = tr("Desktop site")
            contentDescription = tr("Desktop site for this tab")
            isChecked = desktop
            textSize = 16f
            setTextColor(Ui.INK)
            Ui.leadingIcon(c, this, R.drawable.ic_desktop, Ui.INK)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = Ui.rowPress(c)
            switchPadding = dp(10)
            minHeight = dp(48)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnCheckedChangeListener { _, enabled ->
                window.dismiss()
                changed(enabled)
            }
        })
    }

    fun desktopDisplay(fitted: Boolean, rotation: DesktopRotation, toggle: () -> Unit, reset: () -> Unit,
                       turn: () -> Unit) {
        fun option(label: String, action: () -> Unit) = add(plain(label, action).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            textSize = 16f
        })
        option(tr("Rotation · ") + rotation.label, turn)
        option(if (fitted) tr("Exit game view") else tr("Fit 16:9 game"), toggle)
        if (fitted) option(tr("Reset zoom"), reset)
    }

    fun findAcrossTabs(action: () -> Unit): View =
        plain(tr("Find across tabs"), action).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            Ui.leadingIcon(c, this, R.drawable.ic_find, Ui.INK)
        }

    fun tile(label: String, icon: Int, spoken: String = label, enabled: Boolean = true, muted: Boolean = false,
             hold: (() -> Unit)? = null, action: () -> Unit) = plain(label, action).apply {
        textSize = 13f
        setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
        minHeight = dp(64)
        setPadding(dp(4), dp(8), dp(4), dp(8))
        tileState(this, spoken, enabled, tooltip = hold == null)
        if (muted) {
            // A check-on-tap action stays readable and clickable, even before support is known.
            setTextColor(Ui.GREY)
            compoundDrawableTintList = ColorStateList.valueOf(Ui.GREY)
        }
        if (hold != null) {
            setOnLongClickListener { window.dismiss(); hold(); true }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK,
                        tr("Reader options for new tabs")))
                }
            }
        }
        val image = c.getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, dp(22), dp(22)) }
        compoundDrawablePadding = dp(4)
        setCompoundDrawables(null, image, null, null)
    }

    fun tileState(button: Button, spoken: String, enabled: Boolean, tooltip: Boolean = true) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else .45f
        button.contentDescription = spoken
        if (tooltip) button.tooltipText = spoken
    }

    /** Lay out compact rows while the labels fit, falling back to a list at large font sizes. */
    private fun grid(buttons: List<Button>, pageTools: Boolean, maxColumns: Int, compact: Boolean = false): LinearLayout {
        val widths = buttons.map { it.preferredWidth() }
        val columns = minOf(buttons.size, maxColumns, inside / widths.max().coerceAtLeast(1)).coerceAtLeast(1)
        val group = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            if (pageTools) background = Ui.rounded(c, Ui.SAND, radius = 14, stroke = Ui.LINE.takeIf { Ui.black })
        }
        var position = 0
        for (size in MenuLayout.rowSizes(buttons.size, columns)) {
            val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
            repeat(size) {
                val button = buttons[position++]
                val icon = button.compoundDrawables[1]
                if (button.compoundDrawableTintList == null) icon?.setTint(if (pageTools) Ui.BLUE else Ui.INK)
                if (columns == 1) {
                    button.setCompoundDrawablesRelative(icon, null, null, null)
                    button.compoundDrawablePadding = dp(10)
                    button.setPadding(dp(10), dp(4), dp(10), dp(4))
                    button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    button.textSize = 16f
                    button.minHeight = dp(48)
                } else if (pageTools) {
                    // The labels leave more visible space below than the icons leave above.
                    // Move the artwork down a little without changing the row or its tap area.
                    val inset = dp(if (compact) 5 else 8)
                    val shift = dp(2)
                    if (compact) button.minHeight = dp(56)
                    button.setPadding(dp(4), inset + shift, dp(4), inset - shift)
                }
                row.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            group.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        return group
    }

    fun tools(main: List<Button>, settings: Button, extra: List<Button>, edit: () -> Unit) {
        val split = MenuLayout.split(main.size)
        if (split > 0) add(grid(main.take(split), true, 4), margin = 5)
        add(grid(main.drop(split) + settings, false, 4))

        // With no extra tools, the same small target goes straight to Edit menu.
        val direct = extra.isEmpty() && more.childCount == 0
        if (!direct) {
            val tools = extra + tile(tr("Edit menu"), R.drawable.ic_edit_menu, action = edit)
            add(grid(tools, pageTools = true, maxColumns = 3, compact = true), into = more)
        }
        val icon = if (direct) R.drawable.ic_edit_menu else if (bottom) R.drawable.ic_expand_less else R.drawable.ic_expand_more
        val toggle = Ui.iconButton(c, icon, if (direct) tr("Edit menu") else tr("More tools")) {
            if (direct) { window.dismiss(); edit() } else toggleMore(it as ImageButton)
        }.apply {
            background = Ui.rowPress(c)
            setColorFilter(Ui.GREY)
            if (direct) tooltipText = tr("Edit menu")
        }
        handle = FrameLayout(c).apply {
            addView(View(c).apply { setBackgroundColor(Ui.LINE) },
                FrameLayout.LayoutParams(MATCH_PARENT, dp(1), Gravity.CENTER).apply {
                    marginStart = dp(14)
                    marginEnd = dp(14)
                })
            addView(View(c).apply { setBackgroundColor(Ui.PAPER) },
                FrameLayout.LayoutParams(dp(56), dp(4), Gravity.CENTER))
            addView(toggle, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
            // Keep the target wide but rotate only the central chevron.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = false
            setOnClickListener { toggle.performClick() }
        }
    }

    private val reveal = FrameLayout(c)
    private var expanded = false
    private var progress = 0f
    private var motion: ValueAnimator? = null

    /** Reveal More between the main tools and the divider. The popup and main tools stay anchored. */
    private fun toggleMore(toggle: ImageButton) {
        motion?.cancel()
        expanded = !expanded
        toggle.contentDescription = if (expanded) tr("Collapse tools") else tr("More tools")
        val fullHeight = reveal.getChildAt(0).layoutParams.height
        fun draw(fraction: Float) {
            progress = fraction
            toggle.rotation = 180f * fraction
            reveal.visibility = if (fraction == 0f) View.GONE else View.VISIBLE
            reveal.importantForAccessibility = if (fraction == 1f) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            reveal.layoutParams = reveal.layoutParams.apply { height = (fullHeight * fraction).roundToInt() }
        }
        val target = if (expanded) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) { draw(target); return }
        motion = ValueAnimator.ofFloat(progress, target).apply {
            duration = if (expanded) 190L else 155L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { draw(it.animatedValue as Float) }
            start()
        }
    }

    private fun viewport(children: LinearLayout, height: Int) = ScrollView(c).apply {
        addView(children, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        isVerticalScrollBarEnabled = children.measuredHeight > height
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    fun show(anchor: View, availableHeight: Int) {
        val exact = View.MeasureSpec.makeMeasureSpec(inside, View.MeasureSpec.EXACTLY)
        panel.measure(exact, natural)
        more.measure(exact, natural)
        val strip = if (handle != null) dp(48) else 0
        val trim = 2 * dp(8) + strip
        val space = MenuSpace(panel.measuredHeight, more.measuredHeight, availableHeight - trim - dp(8), dp(76))
        val gravity = if (bottom) Gravity.BOTTOM else Gravity.TOP
        val sheet = column().apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = Ui.rounded(c, Ui.PAPER, radius = 20, stroke = Ui.LINE)
            elevation = dp(4).toFloat()
            isClickable = true
        }
        val main = viewport(panel, space.mainHeight)
        sheet.addView(main, LinearLayout.LayoutParams(MATCH_PARENT, space.mainHeight))
        if (bottom && panel.measuredHeight > space.mainHeight) {
            // Start at the navigation row once, before drawing. Never reset the user's scroll.
            main.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                            oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                    main.removeOnLayoutChangeListener(this)
                    main.scrollTo(0, panel.height - main.height)
                }
            })
        }
        if (more.childCount > 0) {
            reveal.visibility = View.GONE
            reveal.addView(viewport(more, space.moreHeight),
                FrameLayout.LayoutParams(MATCH_PARENT, space.moreHeight, gravity))
            sheet.addView(reveal, if (bottom) 0 else -1, LinearLayout.LayoutParams(MATCH_PARENT, 0))
        }
        // Keep the chevron at the outer edge as the sheet grows away from either toolbar.
        handle?.let { sheet.addView(it, if (bottom) 0 else -1, LinearLayout.LayoutParams(MATCH_PARENT, strip)) }

        // Allocate one transparent window. Taps in the unused area behave like outside taps.
        frame.addView(sheet, FrameLayout.LayoutParams(width, WRAP_CONTENT, gravity))
        frame.setOnClickListener { window.dismiss() }
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { motion?.cancel() }
        })
        window.height = trim + space.mainHeight + space.moreHeight + 2 * edge
        val offset = if (bottom) -anchor.height - window.height - dp(4) + edge else dp(4) - edge
        window.showAsDropDown(anchor, if (anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL) -edge else edge,
            offset, Gravity.END)
    }
}
