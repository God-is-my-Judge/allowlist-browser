package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.SessionFinder

/** How to match: the case as typed, whole words only, and (Find across tabs) as a pattern. */
internal data class FindOptions(val matchCase: Boolean = false, val wholeWord: Boolean = false, val pattern: Boolean = false) {
    /** The engine's finder flags for these (a pattern isn't the finder's to search). */
    val finderFlags get() = (if (matchCase) GeckoSession.FINDER_FIND_MATCH_CASE else 0) or
        (if (wholeWord) GeckoSession.FINDER_FIND_WHOLE_WORD else 0)

    companion object {
        private const val CASE = "find-match-case"
        private const val WORD = "find-whole-word"
        private const val PATTERN = "find-pattern"

        /** The last choices (Find in page and Find across tabs share them). */
        fun saved(c: Context) = Ui.prefs(c).let { FindOptions(it.getBoolean(CASE, false), it.getBoolean(WORD, false), it.getBoolean(PATTERN, false)) }

        fun save(c: Context, o: FindOptions) {
            Ui.prefs(c).edit().putBoolean(CASE, o.matchCase).putBoolean(WORD, o.wholeWord).putBoolean(PATTERN, o.pattern).apply()
        }
    }
}

/**
 * A find field with its options at its far end: Aa (match case), Word (whole words) and, in Find
 * across tabs, .* (pattern). They sit beside the text, never over it; when the hint and the options
 * don't fit on one line (a narrow phone, large text), the options take a second line under it.
 * Beside the text, they step aside while typing (the field has the cursor and something's typed)
 * and come back when the keyboard goes. Each is a 48 dp touch target; a long press says what it is.
 */
@SuppressLint("ViewConstructor")
internal class FindField(
    c: Context, hint: String, options: FindOptions, withPattern: Boolean,
    private val changed: (FindOptions) -> Unit,
) : ViewGroup(c) {
    var options = options; private set

    val field = EditText(c).apply {
        this.hint = hint
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        textSize = 16f
        setTextColor(Ui.INK)
        setHintTextColor(Ui.GREY)
        background = null
        setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0)
        minHeight = Ui.dp(c, 48)
    }

    private class Chip(val view: TextView, val name: String, val isOn: (FindOptions) -> Boolean, val flip: (FindOptions) -> FindOptions)

    private val chips = buildList {
        add(chip("Aa", tr("Match case"), { it.matchCase }) { it.copy(matchCase = !it.matchCase) })
        add(chip(tr("Word"), tr("Whole words only"), { it.wholeWord }) { it.copy(wholeWord = !it.wholeWord) })
        if (withPattern) add(chip(".*", tr("Pattern (regular expression)"), { it.pattern }) { it.copy(pattern = !it.pattern) })
    }
    private val row = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, Ui.dp(c, 4), 0)
        chips.forEach { addView(it.view, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)) }
    }
    /** The options on a line of their own, under the text: there wasn't room beside it. */
    private var below = false

    init {
        // Pure Black: the box is as black as the bar, so a quiet outline shows where it is.
        background = Ui.rounded(c, Ui.SAND, stroke = Ui.LINE.takeIf { Ui.black })
        addView(field)
        addView(row)
        chips.forEach(::draw)
        field.setOnFocusChangeListener { _, _ -> showChips() }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = showChips()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        showChips()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val chipHeight = Ui.dp(context, 48)
        row.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(chipHeight, MeasureSpec.EXACTLY))
        // Room for the hint, whole, beside the options; else the options go under it.
        val hintWidth = field.paddingLeft + field.paddingRight + kotlin.math.ceil(field.paint.measureText(field.hint?.toString().orEmpty())).toInt()
        val nowBelow = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && width - row.measuredWidth < hintWidth
        if (nowBelow != below) { below = nowBelow; post(::showChips) }
        val beside = !below && row.visibility != View.GONE
        field.measure(MeasureSpec.makeMeasureSpec(if (beside) width - row.measuredWidth else width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val under = if (below && row.visibility != View.GONE) chipHeight - Ui.dp(context, 6) else 0
        setMeasuredDimension(width, field.measuredHeight + under)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        field.layout(0, 0, field.measuredWidth, field.measuredHeight)
        if (row.visibility == View.GONE) return
        val top = if (below) field.measuredHeight - Ui.dp(context, 6) else (field.measuredHeight - row.measuredHeight) / 2
        row.layout(width - row.measuredWidth, top, width, top + row.measuredHeight)
    }

    private fun chip(label: String, name: String, isOn: (FindOptions) -> Boolean, flip: (FindOptions) -> FindOptions): Chip {
        val view = TextView(context).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = Ui.dp(context, 48)
            isClickable = true
            isFocusable = true
            tooltipText = name
        }
        return Chip(view, name, isOn, flip).also { chip ->
            view.setOnClickListener {
                options = chip.flip(options)
                chips.forEach(::draw)
                changed(options)
            }
        }
    }

    /**
     * Off: the field's own colour with a quiet outline and grey letters (well above 4.5:1 in every
     * theme). On: a blue outline and bold blue letters, over a faint blue (Pure Black: black).
     * Either way it ripples when pressed.
     */
    private fun draw(chip: Chip) {
        val on = chip.isOn(options)
        val pill = GradientDrawable().apply {
            cornerRadius = Ui.dp(context, 12).toFloat()
            if (on) {
                setColor(if (Ui.black) Ui.PAPER else (Ui.BLUE and 0x00FFFFFF) or 0x33000000)
                setStroke(Ui.dp(context, 1), Ui.BLUE)
            } else {
                setColor(Ui.SAND)
                setStroke(Ui.dp(context, 1), Ui.LINE)
            }
        }
        chip.view.background = Ui.pressable(InsetDrawable(pill, Ui.dp(context, 3), Ui.dp(context, 9), Ui.dp(context, 3), Ui.dp(context, 9)))
        // A background brings its insets as padding: the letters keep their own room inside the outline.
        chip.view.setPadding(Ui.dp(context, 12), 0, Ui.dp(context, 12), 0)
        chip.view.setTextColor(if (on) Ui.BLUE else Ui.GREY)
        chip.view.setTypeface(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
        chip.view.contentDescription = "${chip.name}, ${if (on) tr("on") else tr("off")}"
    }

    private fun showChips() {
        row.visibility = if (!below && field.hasFocus() && field.text.isNotEmpty()) View.GONE else View.VISIBLE
    }
}

/** Search within the current session and discard results from a previous query or a closed bar. */
@SuppressLint("ViewConstructor")
internal class FindBar(
    c: Context,
    private val finder: SessionFinder,
    backToResults: (() -> Unit)? = null,
    /** From Find across tabs: its choices, for this search only. Else the last ones chosen here. */
    options: FindOptions? = null,
    close: () -> Unit,
) : LinearLayout(c) {
    private val box = FindField(c, tr("Find in page"), options ?: FindOptions.saved(c), withPattern = false) {
        FindOptions.save(context, FindOptions.saved(context).copy(matchCase = it.matchCase, wholeWord = it.wholeWord))
        search()
    }
    val field get() = box.field
    private val previous = Ui.iconButton(c, R.drawable.ic_arrow_up, tr("Previous match")) { search(GeckoSession.FINDER_FIND_BACKWARDS) }
    private val next = Ui.iconButton(c, R.drawable.ic_arrow_down, tr("Next match")) { search(GeckoSession.FINDER_FIND_FORWARD) }
    private val count = TextView(c).apply {
        textSize = 13f
        setTextColor(Ui.GREY)
        setPadding(Ui.dp(c, 12), Ui.dp(c, 3), 0, 0)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
    }
    private var revision = 0
    private var active = true

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.PAPER)
        setPadding(Ui.dp(c, 6), Ui.dp(c, 5), Ui.dp(c, 6), Ui.dp(c, 5))
        addView(LinearLayout(c).apply {
            gravity = Gravity.TOP           // in line with the text when the options take a second line
            addView(box, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val dismiss = Ui.iconButton(c, R.drawable.ic_close, tr("Close find in page")) { close() }
            for (button in listOf(previous, next, dismiss)) {
                addView(button, LayoutParams(Ui.dp(c, 48), LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(c, 4) })
            }
        })
        if (backToResults == null) addView(count)
        else addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(count, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.button(c, tr("Back to results"), onClick = backToResults))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(c, 6) })
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        showCount("")
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = search()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        field.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                if (next.isEnabled) search(GeckoSession.FINDER_FIND_FORWARD)
                true
            } else false
        }
    }

    private fun showCount(message: String, matches: Boolean = false) {
        count.text = message
        count.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        previous.isEnabled = matches
        next.isEnabled = matches
        previous.alpha = if (matches) 1f else .4f
        next.alpha = previous.alpha
    }

    private fun search(direction: Int? = null) {
        if (!active) return
        val stamp = ++revision
        val term = field.text.toString()
        if (term.isBlank()) {
            finder.clear()
            showCount("")
            return
        }
        if (direction == null) showCount("")
        finder.find(if (direction == null) term else null, (direction ?: 0) or box.options.finderFlags).accept({ result ->
            if (!active || stamp != revision || result == null) return@accept
            when {
                !result.found -> showCount(tr("No matches"))
                result.total > 0 && result.current > 0 -> showCount(tr("{0} of {1}", result.current, result.total), true)
                else -> showCount(tr("Match found"), true)
            }
        }, {
            if (active && stamp == revision) showCount(tr("Search unavailable on this page"))
        })
    }

    fun close() {
        active = false
        finder.clear()
    }
}
