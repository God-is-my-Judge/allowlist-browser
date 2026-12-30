package com.example.allowlistbrowser

import android.app.Activity
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.allowlistbrowser.ReadAloud.State

/** Reader's extra row, shown only while using Read aloud. The original button doubles as Stop. */
internal class ReaderSpeechBar(
    activity: Activity,
    private val article: TextView,
    private val scroll: ScrollView,
    private val speak: Button,
    settings: () -> Unit,
) : LinearLayout(activity) {
    private fun dp(size: Int) = Ui.dp(context, size)

    private val speech = ReadAloud(activity, ::refresh, ::highlight)
    private val marker = BackgroundColorSpan(if (Ui.dark) 0xFF344272.toInt() else 0xFFD9E2FF.toInt())
    private var spoken: IntRange? = null
    private var follow = true

    private val symbol = ImageView(activity).apply { setColorFilter(Ui.BLUE) }
    private val label = TextView(activity).apply {
        textSize = 15f
        setTextColor(Ui.BLUE)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val playPause = LinearLayout(activity).apply {
        gravity = Gravity.CENTER
        background = Ui.rowPress(activity)
        minimumHeight = dp(48)
        isFocusable = true
        addView(symbol, LayoutParams(dp(22), dp(22)))
        addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) })
        setOnClickListener {
            if (speech.state == State.PAUSED) {
                follow = true
                speech.resume()
            } else speech.pause()
        }
    }
    private val speed = TextView(activity).apply {
        textSize = 15f
        setTextColor(Ui.INK)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private fun rateButton(title: String, description: String, step: Int) =
        Ui.button(context, title) { speech.adjustSpeed(step) }.apply {
            textSize = 22f
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            background = Ui.rowPress(context)
            contentDescription = description
            tooltipText = description
        }
    private val slower = rateButton("−", tr("Read slower"), -1)
    private val faster = rateButton("+", tr("Read faster"), 1)
    private val unavailable = TextView(activity).apply {
        text = tr("Read aloud needs an installed offline voice.")
        textSize = 14f
        setTextColor(Ui.INK)
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    init {
        visibility = GONE
        setBackgroundColor(Ui.SAND)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(2), dp(8), dp(2))
        addView(unavailable, LayoutParams(0, WRAP_CONTENT, 1f))
        addView(playPause, LayoutParams(0, WRAP_CONTENT, 1f))
        addView(slower, LayoutParams(dp(48), WRAP_CONTENT))
        addView(speed, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(faster, LayoutParams(dp(48), WRAP_CONTENT))
        addView(Ui.iconButton(activity, R.drawable.ic_settings, tr("Speech settings")) {
            speech.beforeSettings()
            settings()
        }.apply {
            background = Ui.rowPress(activity)
            tooltipText = contentDescription
        }, LayoutParams(dp(48), dp(48)))

        speak.setOnClickListener {
            if (speech.state == State.IDLE || speech.state == State.UNAVAILABLE) {
                val first = article.layout?.let {
                    it.getLineStart(it.getLineForVertical((scroll.scrollY - article.paddingTop).coerceAtLeast(0)))
                } ?: 0
                start(first)
            } else speech.stop()
        }
        article.customSelectionActionModeCallback = object : ActionMode.Callback {
            private val read = View.generateViewId()
            override fun onCreateActionMode(mode: ActionMode, menu: Menu) = true
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                if (!speak.isEnabled || !article.hasSelection() || menu.findItem(read) != null) return false
                val order = menu.findItem(android.R.id.copy)?.order ?: Menu.NONE
                menu.add(Menu.NONE, read, order, tr("Read from here")).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                return true
            }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId != read) return false
                val from = minOf(article.selectionStart, article.selectionEnd)
                mode.finish()
                if (speak.isEnabled && from >= 0) start(from)
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) = Unit
        }
        // A deliberate scroll lets the reader look elsewhere until Resume or the next selection.
        scroll.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_MOVE) follow = false
            false
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Leave four 48 dp targets intact on a small phone. The toggle always has a spoken name.
        val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val spare = width - dp(48 * 3) - maxOf(dp(48), speed.paint.measureText(speed.text.toString()).toInt())
        label.visibility = if (spare >= dp(32) + label.paint.measureText(tr("Resume"))) VISIBLE else GONE
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun start(from: Int) {
        follow = true
        speech.start(article.text.toString(), from)
    }

    private fun refresh() {
        val missing = speech.state == State.UNAVAILABLE
        val paused = speech.state == State.PAUSED
        visibility = if (speech.state == State.IDLE) GONE else VISIBLE
        speak.text = if (speech.state == State.IDLE || missing) tr("Read aloud") else tr("Stop")
        unavailable.visibility = if (missing) VISIBLE else GONE
        for (control in listOf(playPause, slower, speed, faster)) control.visibility = if (missing) GONE else VISIBLE
        label.text = if (paused) tr("Resume") else tr("Pause")
        playPause.contentDescription = if (paused) tr("Resume reading") else tr("Pause reading")
        playPause.tooltipText = playPause.contentDescription
        symbol.setImageResource(if (paused) R.drawable.ic_speech_resume else R.drawable.ic_speech_pause)
        speed.text = speech.speed
        slower.isEnabled = speech.canSlow
        faster.isEnabled = speech.canSpeedUp
        for (b in listOf(slower, faster)) b.alpha = if (b.isEnabled) 1f else .4f
    }

    /** A single, moveable span leaves Copy, selection handles, verse numbers and styles alone. */
    fun restoreHighlight() {
        val text = article.text as? Spannable ?: return
        text.removeSpan(marker)
        val range = spoken ?: return
        if (range.first >= 0 && range.last < text.length) {
            text.setSpan(marker, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun highlight(range: IntRange?) {
        spoken = range
        restoreHighlight()
        if (!follow || range == null) return
        article.post {
            if (!follow || spoken != range || article.hasSelection() || speech.state != State.PLAYING) return@post
            val layout = article.layout ?: return@post
            val top = article.paddingTop + layout.getLineTop(layout.getLineForOffset(range.first))
            val bottom = article.paddingTop + layout.getLineBottom(layout.getLineForOffset(range.last))
            val height = scroll.height
            if (top < scroll.scrollY || bottom > scroll.scrollY + height) {
                val space = (height - (bottom - top)).coerceAtLeast(0)
                scroll.smoothScrollTo(0, (top - minOf(space, height / 4)).coerceAtLeast(0))
            }
        }
    }

    fun stop() = speech.stop()
}
