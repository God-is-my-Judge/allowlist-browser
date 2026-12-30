package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A horizontal filter appears only once a group exists. No long press on a preview target. */
internal class TabGroupUi<T : Any>(
    private val activity: Activity,
    private val groups: TabGroups<T>,
    private val changed: () -> Unit,
) {
    private fun dp(n: Int) = Ui.dp(activity, n)
    private val palette = (if (Ui.dark) listOf("#A9BBFF", "#8FD19E", "#D2ADFF", "#F3BD70", "#FFABBE", "#ADBAC9")
        else listOf("#3159BB", "#24704E", "#7945A3", "#965209", "#B13657", "#526473")).map(Color::parseColor)

    private fun dot(index: Int, size: Int = 10) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(palette[index])
        setBounds(0, 0, dp(size), dp(size))
    }

    private val chips = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(12), 0)
    }
    val filters = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        addView(chips)
    }

    private var lastFilters = emptyList<Any?>()
    fun draw(count: Int, select: (TabGroups.Group<T>?) -> Unit) {
        val key = listOf(count, groups.active, groups.groups.map { Triple(it.name, it.color, it.members.size) })
        if (key == lastFilters) return
        lastFilters = key
        filters.visibility = if (groups.groups.isEmpty()) View.GONE else View.VISIBLE
        chips.removeAllViews()
        if (groups.groups.isEmpty()) return
        fun chip(group: TabGroups.Group<T>?) {
            val active = group === groups.active
            val name = group?.name ?: tr("All")
            val total = group?.members?.size ?: count
            val button = Ui.button(activity, "$name  $total") { select(group) }.apply {
                contentDescription = "$name, $total " + if (total == 1) tr("tab") else tr("tabs")
                textSize = 14f
                minimumWidth = dp(48)
                minWidth = dp(48)
                isSelected = active
                if (group != null) {
                    setCompoundDrawablesRelative(dot(group.color), null, null, null)
                    compoundDrawablePadding = dp(7)
                    setOnLongClickListener { edit(group, null) {}; true }
                    tooltipText = tr("Hold to edit {0}", name)
                }
                if (active) {
                    setTextColor(Ui.BLUE)
                    setTypeface(typeface, Typeface.BOLD)
                }
                background = if (active) android.graphics.drawable.InsetDrawable(
                    Ui.rounded(activity, Ui.SAND, 18, if (Ui.black) Ui.BLUE else Ui.LINE), 0, dp(6), 0, dp(6))
                    else Ui.rowPress(activity)
                setPadding(dp(12), 0, dp(12), 0)
            }
            chips.addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            if (active) button.post { button.requestRectangleOnScreen(android.graphics.Rect(0, 0, button.width, button.height)) }
        }
        chip(null)
        groups.groups.forEach(::chip)
    }

    /** Dots name the memberships to accessibility services, even when the row shows one color twice. */
    fun badge(tab: T, title: String, open: () -> Unit): View {
        val memberships = groups.forTab(tab)
        val desc = tr("Groups for {0}", title) + memberships.joinToString("") { ", ${it.name}" }
        if (memberships.isEmpty()) return Ui.iconButton(activity, R.drawable.ic_groups, desc) { open() }.apply {
            background = Ui.rowPress(activity)
            setColorFilter(Ui.GREY)
        }
        return LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = Ui.rowPress(activity)
            contentDescription = desc
            tooltipText = memberships.joinToString { it.name }
            setOnClickListener { open() }
            memberships.take(3).forEach {
                addView(View(activity).apply { background = dot(it.color) },
                    LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginStart = dp(1); marginEnd = dp(1) })
            }
        }
    }

    fun pick(tab: T, title: String) {
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(12), dp(8))
        }
        val scroll = ScrollView(activity).apply { addView(rows) }
        fun draw() {
            rows.removeAllViews()
            rows.addView(TextView(activity).apply {
                text = title
                textSize = 15f
                setTextColor(Ui.GREY)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6), 0, dp(8), dp(8))
            })
            if (groups.groups.isEmpty()) rows.addView(TextView(activity).apply {
                text = tr("Keep related tabs together. One tab can belong to several groups.")
                setTextColor(Ui.INK)
                setPadding(dp(6), dp(6), dp(6), dp(10))
            })
            for (group in groups.groups) {
                val line = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(CheckBox(activity).apply {
                    text = group.name
                    textSize = 16f
                    setTextColor(Ui.INK)
                    minHeight = dp(48)
                    setCompoundDrawablesRelative(dot(group.color), null, null, null)
                    compoundDrawablePadding = dp(8)
                    isChecked = tab in group.members
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) group.members.add(tab) else group.members.remove(tab)
                        changed()
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                line.addView(Ui.iconButton(activity, R.drawable.ic_rename, tr("Edit {0}", group.name)) {
                    edit(group, tab, ::draw)
                }.apply { background = Ui.rowPress(activity) }, LinearLayout.LayoutParams(dp(48), dp(48)))
                rows.addView(line)
            }
            rows.addView(Ui.button(activity, tr("New group")) {
                edit(null, tab, ::draw)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        draw()
        AlertDialog.Builder(activity).setTitle(tr("Tab groups")).setView(scroll).setPositiveButton(tr("Done"), null).show()
    }

    private fun edit(group: TabGroups.Group<T>?, tab: T?, after: () -> Unit) {
        var color = group?.color ?: (groups.groups.size % palette.size)
        val name = EditText(activity).apply {
            hint = tr("Group name")
            isSingleLine = true
            setTextColor(Ui.INK)
            setHintTextColor(Ui.GREY)
            filters = arrayOf(InputFilter.LengthFilter(TabGroups.MAX_NAME))
            setText(group?.name.orEmpty())
            selectAll()
        }
        val colors = LinearLayout(activity).apply { gravity = Gravity.CENTER }
        fun renderColors() {
            for (i in palette.indices) {
                val button = colors.getChildAt(i) as Button
                button.isSelected = i == color
                button.text = if (button.isSelected) "✓" else ""
                button.background = android.graphics.drawable.InsetDrawable(
                    Ui.rounded(activity, palette[i], 24), dp(4), dp(5), dp(4), dp(5))
            }
        }
        TabGroups.COLORS.forEachIndexed { index, label ->
            colors.addView(Ui.button(activity, "") {
                color = index
                renderColors()
            }.apply {
                contentDescription = label
                setTextColor(if (Ui.dark) Color.BLACK else Color.WHITE)
                setPadding(0, 0, 0, 0)
                minimumWidth = 0
                minWidth = 0
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        renderColors()
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(6))
            addView(name)
            addView(colors, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        val dialog = AlertDialog.Builder(activity).setTitle(if (group == null) tr("New group") else tr("Edit group"))
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton(tr("Cancel"), null).setPositiveButton(if (group == null) tr("Create") else tr("Save"), null)
            .apply { if (group != null) setNeutralButton(tr("Delete"), null) }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = name.text.toString().trim()
            if (!groups.validName(value, group)) { name.error = tr("Choose a unique group name."); return@setOnClickListener }
            if (group != null) {
                group.name = value
                group.color = color
            } else if (tab != null) groups.add(value, color, tab)
            dialog.dismiss()
            changed()
            after()
        }
        if (group != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            AlertDialog.Builder(activity).setTitle(tr("Delete {0}?", group.name))
                .setMessage(tr("All tabs will stay open. Their other groups will stay the same."))
                .setNegativeButton(tr("Cancel"), null).setPositiveButton(tr("Delete")) { _, _ ->
                    groups.delete(group)
                    dialog.dismiss()
                    changed()
                    after()
                }.show()
        }
    }
}
