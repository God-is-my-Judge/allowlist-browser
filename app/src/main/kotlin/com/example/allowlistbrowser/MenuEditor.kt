package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.ceil

/** One labelled choice per tool. Placement changes never move the row under the user's finger. */
internal fun editMenu(activity: Activity, initial: MenuLayout, unavailable: Set<MenuTool>? = null, saved: () -> Unit) {
    var layout = initial
    fun dp(n: Int) = Ui.dp(activity, n)
    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val body = column().apply { setPadding(dp(6), dp(6), dp(14), dp(10)) }
    val scroll = ScrollView(activity).apply { addView(body) }
    val drag = TabReorderDrag(scroll)
    fun note(value: String, size: Float = 14f) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(Ui.GREY)
    }

    // Reserve enough room for any selected label before the first tap, including at large text sizes.
    val measure = TextView(activity).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }.paint
    val segment = maxOf(dp(48), dp(12) + ceil(MenuPlace.entries.maxOf { measure.measureText(it.label) }).toInt())
    fun choices(tool: MenuTool): View {
        val group = RadioGroup(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = InsetDrawable(Ui.rounded(activity, Ui.SAND, 12, Ui.LINE), 0, dp(5), 0, dp(5))
            setPadding(dp(3), 0, dp(3), 0)
        }
        val options = MenuPlace.entries.map { place ->
            RadioButton(activity).apply {
                id = View.generateViewId()
                buttonDrawable = null
                text = place.label
                contentDescription = "${tool.description}, ${place.label}"
                textSize = 13f
                gravity = Gravity.CENTER
                minWidth = dp(48)
                minHeight = dp(48)
                setPadding(dp(6), dp(5), dp(6), dp(5))
                isChecked = layout.place(tool) == place
                group.addView(this, RadioGroup.LayoutParams(segment, WRAP_CONTENT, 1f))
            }
        }
        fun highlight() {
            for (option in options) with(option) {
                setTextColor(if (isChecked) Ui.BLUE else Ui.GREY)
                setTypeface(Typeface.DEFAULT, if (isChecked) Typeface.BOLD else Typeface.NORMAL)
                background = if (isChecked) InsetDrawable(
                    Ui.rounded(activity, Ui.PAPER, 10, if (Ui.black) Ui.BLUE else Ui.LINE), 0, dp(8), 0, dp(8))
                    else Ui.rowPress(activity)
            }
        }
        highlight()
        group.setOnCheckedChangeListener { _, id ->
            val index = options.indexOfFirst { it.id == id }
            if (index >= 0) {
                layout = layout.withPlace(tool, MenuPlace.entries[index])
                highlight()
            }
        }
        return group
    }

    // A missing shortcut is explained right where the user chooses its placement.
    fun hint(tool: MenuTool): String? {
        if (tool == MenuTool.BOOKMARKS) return tr("Includes Add")
        if (tool == MenuTool.FIND && unavailable?.contains(tool) != true) return tr("Includes Across tabs")
        if (tool == MenuTool.GROUPS) return tr("Hold the tab count")
        if (tool == MenuTool.TRANSLATE) return tr("Tap to check languages")
        if (unavailable != null && tool !in unavailable) return null
        return when (tool) {
            MenuTool.BLOCKED -> tr("When a request is blocked")
            MenuTool.PRINT, MenuTool.SAVE -> tr("Listed page and web downloads")
            MenuTool.RECENT -> tr("After a tab closes")
            MenuTool.TEMPORARY -> tr("Enable temporary tabs")
            MenuTool.SHRED, MenuTool.SHORTCUT -> tr("Regular pages only")
            MenuTool.FIND -> tr("Open a page")
            else -> null
        }
    }

    fun row(tool: MenuTool, grip: View? = null): View {
        val name = column().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), dp(4), dp(4))
            addView(TextView(activity).apply {
                text = tool.label
                textSize = 15f
                setTextColor(Ui.INK)
                tooltipText = tool.description
            })
            hint(tool)?.let { addView(note(it, 12f)) }
        }
        val line = Ui.endOfLine(activity, name, choices(tool), maxEndFraction = .62f)
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            // Match the grip column so the whole editor stacks at the same width.
            val marker = grip ?: ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageResource(if (tool == MenuTool.BOOKMARKS) R.drawable.ic_bookmarks else R.drawable.ic_find)
                setColorFilter(Ui.GREY)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(marker, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(line, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    val icons = column()
    fun draw() {
        drag.cancel()
        body.removeAllViews()
        body.addView(note(tr("Main is visible right away. Tap the chevron for More. Off hides the shortcut. Page tools need an open page.")).apply {
            setPadding(dp(16), dp(2), dp(8), dp(10))
        })
        MenuTool.rows.forEach { body.addView(row(it), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        body.addView(View(activity).apply { setBackgroundColor(Ui.LINE) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                marginStart = dp(16)
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
        icons.removeAllViews()
        body.addView(icons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        for ((index, tool) in layout.order.withIndex()) {
            fun move(to: Int, focus: Boolean) {
                layout = layout.move(tool, to)
                draw()
                if (focus) icons.findViewWithTag<View>(tool)?.let { grip ->
                    grip.post {
                        grip.requestFocus()
                        grip.requestRectangleOnScreen(Rect(0, 0, grip.width, grip.height))
                    }
                }
            }
            val grip = Ui.iconButton(activity, R.drawable.ic_drag_handle, tr("Move {0}", tool.description)) {
                val targets = buildList {
                    if (index > 0) add(tr("Move up") to index - 1)
                    if (index < layout.order.lastIndex) add(tr("Move down") to index + 1)
                }
                AlertDialog.Builder(activity).setTitle(tool.description)
                    .setItems(targets.map { it.first }.toTypedArray()) { _, which -> move(targets[which].second, true) }
                    .setNegativeButton(tr("Cancel"), null).show()
            }.apply {
                tag = tool
                background = Ui.rowPress(activity)
                setColorFilter(Ui.GREY)
            }
            val line = row(tool, grip)
            icons.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            drag.bind(grip, line) { to -> move(to, false) }
        }
        body.addView(note(tr("Drag a handle to reorder icons or tap it to move by one. Settings stays on Main.")).apply {
            setPadding(dp(16), dp(12), dp(6), dp(6))
        })
    }
    draw()
    val dialog = AlertDialog.Builder(activity).setTitle(tr("Edit menu")).setView(scroll)
        .setPositiveButton(tr("Done")) { _, _ ->
            Ui.prefs(activity).edit().putString(MenuLayout.KEY, layout.encode()).apply()
            saved()
        }.setNegativeButton(tr("Cancel"), null).setNeutralButton(tr("Reset"), null).show()
    dialog.setOnDismissListener { drag.cancel() }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
        layout = MenuLayout.default
        draw()
        scroll.scrollTo(0, 0)
    }
}
