package com.example.allowlistbrowser

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The review uses the Settings page's own scroll view and Back bar. */
internal class ReviewPage(
    context: Context, report: AdminReview.Report, overlaps: List<AdminReview.Conflict>,
    /** What single sites are allowed to do now, for after the PIN. Null while locked. */
    protectedVideo: Map<Allowlist.Entry, LocalDate>? = null, remove: (Allowlist.Entry) -> Unit = {},
) : LinearLayout(context) {
    private val locale = resources.configuration.locales[0]
    private val date = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
    private val day = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", locale)

    init {
        orientation = VERTICAL
        val period = if (report.start == report.end) report.start.format(day)
            else tr("{0} – {1} · {2} days", report.start.format(date), report.end.format(date), report.days)
        addView(label(period, 14f, Ui.GREY))
        if (overlaps.isNotEmpty()) {
            heading(tr("On both lists now"))
            addView(label(tr("A block always wins, even on the allowlist. When it ends, the saved access rules apply again."), 15f))
            val rules = panel()
            for (conflict in overlaps) {
                val target = conflict.target
                val name = if (target is Request.Page) target.page.url.removePrefix("https://") else target.name
                val scope = when (target) {
                    is Request.Site -> if (target.entry.subdomains) tr("Includes subdomains") else tr("Exact host")
                    else -> tr("Page")
                }
                val status = when {
                    conflict.until != null -> tr("Paused until ") + Ui.openingTime(context,
                        conflict.until.atZone(ScheduleTime.zone).toLocalDateTime())
                    conflict.during != null -> tr("Blocked during {0}", conflict.during)
                    else -> tr("Blocked until removed")
                }
                rules.item(name, "$scope · $status")
            }
        }
        if (protectedVideo != null) {
            heading(tr("Site permissions now"))
            if (protectedVideo.isNotEmpty()) {
                val sites = panel()
                for ((site, since) in protectedVideo) sites.item(site.host,
                    tr("Protected video and music · since {0}", since.format(date)),
                    Ui.button(context, tr("Remove")) { remove(site) }.apply {
                        contentDescription = tr("Stop protected video on {0}", site.host)
                    })
            }
            addView(label((if (protectedVideo.isEmpty()) tr("No site has a special permission. ") else "") +
                tr("Sites can never use the camera, microphone, location or notifications."), 14f, Ui.GREY).apply {
                setPadding(0, dp(7), 0, 0)
            })
        }
        heading(tr("Time by group"))
        if (report.groups.isEmpty()) addView(label(tr("No time groups."), 15f, Ui.GREY))
        else {
            val table = panel()
            val narrow = resources.configuration.run { screenWidthDp / fontScale < 340f }
            if (!narrow) table.timeRow(tr("Time group"), tr("Daily avg."), tr("Highest day"), header = true)
            for (group in report.groups) {
                if (narrow) table.item(group.name, tr("Daily average   {0}\nHighest day   {1}", group.average, group.highest))
                else table.timeRow(group.name, group.average, group.highest)
            }
            addView(label(tr("Averages include partial days and days with no use."), 14f, Ui.GREY).apply {
                setPadding(0, dp(7), 0, 0)
            })
        }
        heading(tr("Changes"))
        if (report.changes.isEmpty()) addView(label(tr("No changes during this period."), 15f, Ui.GREY))
        var lastDate = ""
        var rows: LinearLayout? = null
        for (line in report.changes) {
            val stamp = line.substringBefore(" · ")
            val whenChanged = runCatching { LocalDate.parse(stamp).format(day) }.getOrNull()
            if (rows == null || whenChanged.orEmpty() != lastDate) {
                lastDate = whenChanged.orEmpty()
                if (lastDate.isNotEmpty()) addView(label(lastDate, 14f, Ui.GREY, bold = true).apply {
                    setPadding(0, dp(if (rows == null) 2 else 16), 0, 0)
                })
                rows = panel()
            }
            val action = if (whenChanged == null) line else line.substringAfter(" · ")
            rows.item(action.substringBefore(" · "), action.substringAfter(" · ", ""))
        }
        addView(label(tr("Up to 200 changes to access rules. No browsing history or blocked attempts."), 14f, Ui.GREY).apply {
            setPadding(0, dp(10), 0, dp(12))
        })
    }

    private fun dp(value: Int) = Ui.dp(context, value)
    private fun label(value: String, size: Float, ink: Int = Ui.INK, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(ink)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.1f)
    }

    private fun heading(name: String) = addView(label(name, 19f, bold = true).apply {
        setPadding(0, dp(20), 0, dp(4))
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    })

    private fun panel() = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(13), 0, dp(13), 0)
        background = Ui.rounded(context, Ui.SAND, radius = 14, stroke = Ui.LINE.takeIf { Ui.black })
        this@ReviewPage.addView(this, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private fun LinearLayout.divider() {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(Ui.LINE) }, LayoutParams(MATCH_PARENT, dp(1)))
    }

    private fun LinearLayout.item(name: String, detail: String) {
        divider()
        addView(label(name, 16f, bold = true).apply {
            setPadding(0, dp(10), 0, dp(if (detail.isEmpty()) 10 else 2))
        })
        if (detail.isNotEmpty()) addView(label(detail, 15f).apply { setPadding(0, 0, 0, dp(10)) })
    }

    private fun LinearLayout.item(name: String, detail: String, action: View) {
        divider()
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val words = LinearLayout(context).apply { orientation = VERTICAL }
            words.item(name, detail)
            addView(words, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(action, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) })
        })
    }

    private fun LinearLayout.timeRow(name: String, average: String, highest: String, header: Boolean = false) {
        divider()
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11), 0, dp(11))
            if (!header) {
                contentDescription = tr("{0}. Daily average {1}. Highest day {2}.", name, average, highest)
                if (Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
            }
            for ((index, value) in listOf(name, average, highest).withIndex()) {
                val amount = index > 0
                addView(label(value, if (header) 13f else 15f, if (header) Ui.GREY else Ui.INK, header || !amount).apply {
                    if (amount) {
                        gravity = Gravity.END
                        fontFeatureSettings = "tnum"
                    }
                }, LayoutParams(0, WRAP_CONTENT, if (amount) .30f else .40f))
            }
        })
    }
}
