package com.example.allowlistbrowser

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal object YouTubeFocus {
    const val DEFAULT = true
    const val NOTICE_SEEN = "youtube-focus-notice-seen"

    /** Match the top-level home route, including the mobile or desktop redirect. */
    fun isHome(url: String?): Boolean {
        val address = url?.let { Allowlist.parseAddress(it, assumeHttps = false) } ?: return false
        if (address.scheme != "https" || address.port != null) return false
        if (address.host != "youtube.com" && address.host != "www.youtube.com" && address.host != "m.youtube.com") return false
        val path = address.rest.substringBefore('#').substringBefore('?')
        return path == "/" && !address.rest.substringAfter('#', "").startsWith("/")
    }
}

/** A browser-owned note, outside the page. Dismissing it never changes the PIN-protected rule. */
internal class YouTubeFocusNotice(private val parent: FrameLayout) {
    private val context = parent.context
    private val prefs = Ui.prefs(context)
    private var seen = prefs.getBoolean(YouTubeFocus.NOTICE_SEEN, false)
    private var card: View? = null
    val finished get() = seen && card == null

    fun hide() {
        card?.let(parent::removeView)
        card = null
    }

    fun update(url: String?, temporary: Boolean) {
        if (!YouTubeFocus.isHome(url)) return hide()
        if (card != null) return
        val note = createCard()
        card = note
        val margin = dp(18)
        parent.addView(note, FrameLayout.LayoutParams(
            minOf(dp(380), (parent.width - 2 * margin).coerceAtLeast(1)), WRAP_CONTENT, Gravity.CENTER
        ).apply { setMargins(margin, margin, margin, margin) })
        seen = true
        // No visit time or address. Temporary tabs leave no persistent record of showing the note.
        if (!temporary) prefs.edit().putBoolean(YouTubeFocus.NOTICE_SEEN, true).apply()
    }

    private fun dp(value: Int) = Ui.dp(context, value)

    private fun createCard() = ScrollView(context).apply {
        background = Ui.rounded(context, Ui.PAPER, radius = 18, stroke = Ui.LINE)
        elevation = dp(5).toFloat()
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(10), dp(18))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = tr("YouTube focus is on")
                    textSize = 18f
                    setTextColor(Ui.INK)
                    typeface = Typeface.DEFAULT_BOLD
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(Ui.iconButton(context, R.drawable.ic_close, tr("Dismiss YouTube focus notice")) { hide() }.apply {
                    background = Ui.pressable(Ui.rounded(context, Ui.PAPER, radius = 24))
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(TextView(context).apply {
                text = tr("Shorts, comments and recommendations are hidden. To change this, search Settings for “YouTube” and ask your trusted partner to enter the PIN.")
                textSize = 16f
                setLineSpacing(0f, 1.12f)
                setTextColor(Ui.INK)
                setPadding(0, 0, dp(8), 0)
            })
        })
    }
}
