package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.PageExtractionController.ContentParams
import com.example.allowlistbrowser.ReaderText.Block
import com.example.allowlistbrowser.ReaderText.Run

internal const val NEW_TAB_READER = "new-tab-reader"

/** One preference, reachable from Browser settings and a long press on Reader in the menu. */
internal fun newTabReaderSwitch(activity: Activity) = Switch(activity).apply {
    text = tr("Open all new tabs in Reader view")
    isChecked = Ui.prefs(activity).getBoolean(NEW_TAB_READER, false)
    textSize = 16f
    setTextColor(Ui.INK)
    minHeight = Ui.dp(activity, 48)
    setOnCheckedChangeListener { _, on -> Ui.prefs(activity).edit().putBoolean(NEW_TAB_READER, on).apply() }
}

internal fun readerOptions(activity: Activity) {
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(activity, 22), Ui.dp(activity, 8), Ui.dp(activity, 22), 0)
        addView(newTabReaderSwitch(activity))
        addView(TextView(activity).apply {
            text = tr("Reader opens when the first page in a new tab has reading text. Close Reader to use the original page.")
            textSize = 14f
            setTextColor(Ui.GREY)
        })
    }
    AlertDialog.Builder(activity).setTitle(tr("Reader view")).setView(ScrollView(activity).apply { addView(body) })
        .setPositiveButton(tr("Done"), null).show()
}

/**
 * A local reading view of the active document, with no new requests to the page. Drawn in the
 * app's own colors (white in Light, black in Pure Black), nearly the full width of a phone held
 * upright, with Smaller and Larger at the start of its bar and Close at the far end.
 *
 * The page script ([PagePorts]) reads the article with the page's own sizes and styles: headings
 * larger, verse numbers and footnote letters small and raised, so on a Bible page they stay apart
 * from the words, as the publisher shows them ([ReaderText]). Where the script can't run, the
 * engine's plain-text extraction is shown instead. The text size is remembered. A page scrolled
 * down opens in the reader at the part that was showing.
 */
internal class ReaderView(
    private val activity: Activity,
    private val session: GeckoSession,
    private val title: String,
    private val url: String,
    private val ports: PagePorts,
    private val available: () -> Boolean,
) {
    private var dialog: Dialog? = null
    private var cancelled = false
    private var visitingSpeechSettings = false
    private fun dp(v: Int) = Ui.dp(activity, v)

    /** The page as read: blocks, the page's body text size (px), and the block that was showing. */
    private class Page(val blocks: List<Block>, val basePx: Float, val at: Int)

    fun show(automatic: Boolean = false) {
        if (!automatic) return showPage(null)
        ports.afterLoad(session, url, "automaticReader", current = { !cancelled && available() },
            ready = { activity.hasWindowFocus() }) { answer ->
            val page = parse(answer) ?: return@afterLoad
            if (page.blocks.isNotEmpty()) showPage(page)
        }
    }

    // This view owns the use of GeckoView's experimental extraction API.
    @SuppressLint("UnsafeOptInUsageError")
    private fun showPage(initial: Page?) {
        if (!available()) return
        val prefs = Ui.prefs(activity)
        var size = prefs.getInt(SIZE_PREF, ReaderText.DEFAULT_SP).coerceIn(ReaderText.MIN_SP, ReaderText.MAX_SP)
        var page: Page? = null
        val text = TextView(activity).apply {
            text = PREPARING
            textSize = size.toFloat()
            typeface = Typeface.SERIF
            setTextColor(Ui.INK)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(18), dp(4), dp(18), dp(18))
            setTextIsSelectable(true)
        }
        val heading = TextView(activity).apply {
            this.text = title
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Ui.INK)
            maxLines = headingLines()
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(18), dp(16), dp(18), dp(8))
        }
        val scroll = ScrollView(activity).apply { addView(text) }
        val speak = Ui.button(activity, tr("Read aloud")) {}.apply { isEnabled = false }
        val speech = ReaderSpeechBar(activity, text, scroll, speak, ::openSpeechSettings)

        /** Show [p] at the current size, keeping [keepOffset] (a place in the text) at the top. */
        fun draw(p: Page, keepOffset: Int?) {
            text.textSize = size.toFloat()
            text.setText(styled(p, size), TextView.BufferType.SPANNABLE)
            speech.restoreHighlight()
            val offset = keepOffset ?: p.at.takeIf { it > 0 }?.let { blockStart(p, it) } ?: return
            text.post {
                val layout = text.layout ?: return@post
                scroll.scrollTo(0, text.paddingTop + layout.getLineTop(layout.getLineForOffset(offset.coerceAtMost(text.length()))))
            }
        }

        val smaller = Ui.button(activity, "A−") {}.apply { contentDescription = tr("Smaller text") }
        val larger = Ui.button(activity, "A+") {}.apply { contentDescription = tr("Larger text") }
        fun setSize(sp: Int) {
            // The first line showing stays at the top.
            val showing = text.layout?.let { it.getOffsetForHorizontal(it.getLineForVertical(maxOf(0, scroll.scrollY - text.paddingTop)), 0f) }
            size = sp.coerceIn(ReaderText.MIN_SP, ReaderText.MAX_SP)
            prefs.edit().putInt(SIZE_PREF, size).apply()
            heading.textSize = maxOf(19f, minOf(size + 1f, 31f))
            val p = page
            if (p != null) draw(p, showing) else text.textSize = size.toFloat()
            smaller.isEnabled = size > ReaderText.MIN_SP; smaller.alpha = if (smaller.isEnabled) 1f else .4f
            larger.isEnabled = size < ReaderText.MAX_SP; larger.alpha = if (larger.isEnabled) 1f else .4f
        }
        smaller.setOnClickListener { setSize(ReaderText.step(size, -1)) }
        larger.setOnClickListener { setSize(ReaderText.step(size, +1)) }
        setSize(size)
        val close = Ui.button(activity, tr("Close")) { dismiss() }
        // Size at the start, Close at the far end: apart, so a size tap can't close the reader.
        val bar = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
            for (b in listOf(smaller, larger, speak, close)) {
                b.minWidth = 0
                b.minimumWidth = 0
                b.setPadding(dp(3), dp(4), dp(3), dp(4))
                val weight = when (b) { speak -> 1.85f; close -> 1.3f; else -> 1f }
                addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, weight).apply { if (b !== smaller) marginStart = dp(6) })
            }
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(heading, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(View(activity).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
            addView(speech, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val timeout = Runnable { if (dialog != null && text.text.toString() == PREPARING) text.text = UNAVAILABLE }
        // Turning the phone resizes the browser without restarting it: fit again afterwards
        // (posted, so nothing changes in the middle of a layout pass).
        val decor = activity.window.decorView
        val refit = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) decor.post {
                heading.maxLines = headingLines()
                fit()
            }
        }
        dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(column)
            // The app's paper: white in Light, black in Pure Black (outlined there, so its edge shows).
            window?.setBackgroundDrawable(Ui.rounded(activity, Ui.PAPER, radius = 16, stroke = if (Ui.black) Ui.LINE else null))
            setOnDismissListener {
                speech.stop()
                text.removeCallbacks(timeout)
                decor.removeOnLayoutChangeListener(refit)
                dialog = null
            }
            show()
        }
        fit()
        decor.addOnLayoutChangeListener(refit)
        if (initial != null) {
            page = initial
            draw(initial, null)
            speak.isEnabled = true
            return
        }
        text.postDelayed(timeout, 6_000)

        fun plainExtraction() {
            session.sessionPageExtractor.getPageContent(ContentParams(true, true)).accept({ content ->
                if (dialog == null) return@accept
                if (!available()) { dismiss(); return@accept }
                text.removeCallbacks(timeout)
                text.setText(content?.trim()?.take(160_000)?.takeIf(String::isNotEmpty) ?: UNAVAILABLE,
                    TextView.BufferType.SPANNABLE)
                speak.isEnabled = text.text != UNAVAILABLE
            }, {
                if (dialog != null) {
                    text.removeCallbacks(timeout)
                    text.text = UNAVAILABLE
                }
            })
        }
        ports.ask(session, "reader", 4_000) { answer ->
            if (dialog == null) return@ask
            if (!available()) { dismiss(); return@ask }
            val read = answer?.takeIf { PagePorts.from(it, url) }?.let(::parse)
            if (read == null || read.blocks.isEmpty()) { plainExtraction(); return@ask }
            text.removeCallbacks(timeout)
            page = read
            draw(read, null)
            speak.isEnabled = true
        }
    }

    private fun parse(answer: JSONObject): Page? = runCatching {
        val blocks = answer.getJSONArray("blocks")
        Page((0 until blocks.length()).map { i ->
            val b = blocks.getJSONObject(i)
            val runs = b.getJSONArray("r")
            Block(b.optString("k", "p"), (0 until runs.length()).map { j ->
                val r = runs.getJSONObject(j)
                Run(r.getString("t"), r.getDouble("s").toFloat(), r.getInt("f"))
            }, spaced = b.optInt("g", 1) != 0)
        }, answer.optDouble("base", 16.0).toFloat(), answer.optInt("at", -1))
    }.getOrNull()

    private fun blockStart(p: Page, index: Int): Int {
        var at = 0
        for (i in 0 until minOf(index, p.blocks.size)) {
            at += p.blocks[i].runs.sumOf { it.text.length }
            if (i + 1 < p.blocks.size) at += ReaderText.separator(p.blocks[i + 1]).length
        }
        return at
    }

    /** [p] as styled text, its body text at [textSp]. */
    private fun styled(p: Page, textSp: Int): CharSequence {
        val out = SpannableStringBuilder()
        val metrics = activity.resources.displayMetrics
        fun px(sp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics).toInt()
        p.blocks.forEachIndexed { i, block ->
            if (i > 0) out.append(ReaderText.separator(block))
            val blockStart = out.length
            for (run in block.runs) {
                val start = out.length
                out.append(run.text)
                val end = out.length
                if (start == end) continue
                fun span(what: Any) = out.setSpan(what, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                span(AbsoluteSizeSpan(px(ReaderText.sp(run.px, p.basePx, textSp))))
                val bold = run.flags and ReaderText.BOLD != 0
                val italic = run.flags and ReaderText.ITALIC != 0
                when {
                    bold && italic -> span(StyleSpan(Typeface.BOLD_ITALIC))
                    bold -> span(StyleSpan(Typeface.BOLD))
                    italic -> span(StyleSpan(Typeface.ITALIC))
                }
                if (run.flags and ReaderText.SUP != 0) span(SuperscriptSpan())
                else if (run.flags and ReaderText.SUB != 0) span(SubscriptSpan())
                if (run.flags and ReaderText.MONO != 0) span(TypefaceSpan("monospace"))
            }
            val end = out.length
            if (end > blockStart) when (block.kind) {
                "li" -> out.setSpan(LeadingMarginSpan.Standard(dp(4), dp(20)), blockStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                "q" -> out.setSpan(QuoteSpan(Ui.LINE), blockStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    // Leave room for the reading text and both control rows on short landscape displays.
    private fun headingLines() = if (activity.resources.configuration.screenHeightDp < 480) 1 else 3

    /**
     * Wider than a standard dialog: the screen less 8 dp a side when upright, at most 720 dp on
     * wide screens (a readable line); 90% of the height.
     */
    private fun fit() {
        val window = dialog?.window ?: return
        val m = activity.resources.displayMetrics
        window.setLayout(minOf(m.widthPixels - dp(16), dp(720)), (m.heightPixels * .9f).toInt())
    }

    private fun openSpeechSettings() {
        // No extras, page address or text leave Reader with this intent.
        for (action in listOf("com.android.settings.TTS_SETTINGS", Settings.ACTION_ACCESSIBILITY_SETTINGS)) {
            try {
                activity.startActivity(Intent(action).setPackage("com.android.settings"))
                visitingSpeechSettings = true
                return
            } catch (_: ActivityNotFoundException) {
                // Some phones group speech settings under Accessibility.
            } catch (_: SecurityException) {
                // Some system panels are private to the phone's Settings app.
            }
        }
        Toast.makeText(activity, tr("Open Text-to-speech output in your phone’s settings."), Toast.LENGTH_LONG).show()
    }

    /** The voice engine has already been released for this trip. Keep the paused place in memory. */
    fun onStop() {
        if (!visitingSpeechSettings) dismiss()
    }

    fun onResume() {
        if (!visitingSpeechSettings) return
        visitingSpeechSettings = false
        if (!available()) dismiss()
    }

    fun dismiss() {
        cancelled = true
        visitingSpeechSettings = false
        dialog?.dismiss()
    }

    private companion object {
        private val PREPARING get() = tr("Preparing reader view…")
        private val UNAVAILABLE get() = tr("Reader view is unavailable on this page.")
        private const val SIZE_PREF = "reader-text-sp"
    }
}
