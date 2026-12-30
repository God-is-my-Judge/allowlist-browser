package com.example.allowlistbrowser

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ImageSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The look, kept small: paper, ink, and the deep blue of the Scripture cards for verses and
 * links. Folding text (tap the heading to open or close), the verse box, and soft buttons.
 */
object Ui {
    // The palette. Light by default; [useTheme] switches it to dark before a screen is built.
    var PAPER = 0xFFFFFFFF.toInt(); private set
    var INK = 0xFF222222.toInt(); private set
    var GREY = 0xFF666666.toInt(); private set
    var BLUE = 0xFF0126BC.toInt(); private set      // the cards' blue, for verses, links and headings
    var SAND = 0xFFF3EFE7.toInt(); private set
    var LINE = 0xFFE2DDD3.toInt(); private set
    var RED = 0xFFB3261E.toInt(); private set
    var GREEN = 0xFF1E6B34.toInt(); private set     // single pages, beside the blue of whole sites
    const val FILL = 0xFF0126BC.toInt()                // the main button, the same in all themes
    const val ON_FILL = 0xFFFFFFFF.toInt()
    internal var palette = BrowserTheme.Palette.LIGHT
        private set
    val dark get() = palette != BrowserTheme.Palette.LIGHT
    val black get() = palette == BrowserTheme.Palette.BLACK

    internal fun themeChoice(c: Context) = with(prefs(c)) {
        BrowserTheme.from(getString(BrowserTheme.MODE_PREF, null),
            if (contains(BrowserTheme.BLACK_PREF)) getBoolean(BrowserTheme.BLACK_PREF, true) else null)
    }

    internal fun paletteFor(c: Context): BrowserTheme.Palette {
        val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return themeChoice(c).palette(systemDark = night == Configuration.UI_MODE_NIGHT_YES)
    }

    /** Before super.onCreate: the palette and Android's own widgets (fields, switches, dialogs) light or dark. */
    fun useTheme(a: Activity) {
        palette = paletteFor(a)
        if (dark) {
            PAPER = 0xFF1A1917.toInt(); INK = 0xFFECE8E1.toInt(); GREY = 0xFFA8A39A.toInt()
            BLUE = 0xFFA9BBFF.toInt(); SAND = 0xFF2A2824.toInt(); LINE = 0xFF3D3A34.toInt(); RED = 0xFFF2B8B5.toInt()
            GREEN = 0xFF8FD19E.toInt()
        } else {
            PAPER = 0xFFFFFFFF.toInt(); INK = 0xFF222222.toInt(); GREY = 0xFF666666.toInt()
            BLUE = 0xFF0126BC.toInt(); SAND = 0xFFF3EFE7.toInt(); LINE = 0xFFE2DDD3.toInt(); RED = 0xFFB3261E.toInt()
            GREEN = 0xFF1E6B34.toInt()
        }
        if (black) {
            PAPER = 0xFF000000.toInt(); SAND = 0xFF000000.toInt(); LINE = 0xFF444444.toInt()
        }
        a.setTheme(if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
    }

    /** After setContentView: the window behind everything, and dark or light status bar icons. */
    fun dressWindow(a: Activity) {
        a.window.decorView.setBackgroundColor(PAPER)
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            a.window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        }
    }

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    /** The app's small preferences (not behind the PIN): the bar's place, verses open or closed. */
    fun prefs(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)

    fun initializeAddressBar(c: Context, freshInstall: Boolean) {
        val preferences = prefs(c)
        if (!preferences.contains("bar-bottom")) {
            preferences.edit().putBoolean("bar-bottom", freshInstall).apply()
        }
    }

    fun nextOpening(c: Context, whenOpen: java.time.LocalDateTime) = tr("Next open {0}.", openingTime(c, whenOpen))

    fun openingTime(c: Context, whenOpen: java.time.LocalDateTime): String {
        val locale = c.resources.configuration.locales[0]
        val day = whenOpen.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", locale))
        val time = TimeWindow.format(whenOpen.toLocalTime(), locale, android.text.format.DateFormat.is24HourFormat(c))
        val zone = ScheduleTime.zone
        return tr("{0} at {1}", day, time) + if (zone != java.time.ZoneId.systemDefault()) " (" + zone.id + ")" else ""
    }

    fun rounded(c: Context, fill: Int, radius: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(c, radius).toFloat()
        stroke?.let { setStroke(dp(c, 1), it) }
    }

    fun leadingIcon(c: Context, view: TextView, res: Int, tint: Int?) {
        c.getDrawable(res)?.mutate()?.let { icon ->
            tint?.let(icon::setTint)
            icon.setBounds(0, 0, dp(c, 22), dp(c, 22))
            view.setCompoundDrawablesRelative(icon, null, null, null)
            view.compoundDrawablePadding = dp(c, 10)
        }
    }

    /** A menu breadcrumb uses the toolbar drawing at the surrounding text size. Its text alternative is “Menu”. */
    fun menuReference(c: Context, text: String, sizeSp: Float, ink: Int = INK): CharSequence {
        val at = text.indexOf('⋮')
        if (at < 0) return text
        val label = tr("Menu")
        val shown = SpannableStringBuilder(text).replace(at, at + 1, label)
        val icon = c.getDrawable(R.drawable.ic_more_vertical)?.mutate() ?: return shown
        val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, c.resources.displayMetrics).roundToInt()
        icon.setBounds(0, 0, size, size)
        icon.setTint(ink)
        val span = ImageSpan(icon, ImageSpan.ALIGN_BASELINE)
        if (Build.VERSION.SDK_INT >= 30) span.contentDescription = label
        shown.setSpan(span, at, at + label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return shown
    }

    /** Keep the new-tab card compact while letting the entire passage and its links scroll together. */
    @android.annotation.SuppressLint("ViewConstructor")   // made in code, never from a layout file
    class VerseScrollView(c: Context, v: Verse, open: (String) -> Unit, private var restoreY: Int = 0) : android.widget.ScrollView(c) {
        private val passage = TextView(c)
        private val card = Ui.verse(c, v, notice = open, passage = passage, onLink = open, pin = passagePin(c, v))

        init {
            // Clip the scrolling text at the padding so the next line never peeks through.
            setPadding(0, dp(c, 10), 0, dp(c, 10))
            card.setPadding(dp(c, 16), 0, dp(c, 16), 0)
            addView(card)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (restoreY > 0) {
                scrollTo(0, restoreY)
                restoreY = 0
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val capped = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || size == 0) heightMeasureSpec
                else MeasureSpec.makeMeasureSpec(size / 2, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
            // Only the reference row and the first three wrapped lines size the preview.
            // The full passage and reader links stay in the scrollable child.
            if (passage.maxLines == 1) return
            val layout = passage.layout ?: return
            val referenceHeight = card.getChildAt(0).measuredHeight
            val preview = passage.compoundPaddingTop + layout.getLineTop(minOf(3, layout.lineCount))
            val compact = paddingTop + referenceHeight + preview + paddingBottom
            setMeasuredDimension(measuredWidth, minOf(measuredHeight, compact))
        }
    }

    /** The wash a press shows (about 12% of [over], the ink or the letters on a fill). */
    private fun wash(over: Int) = android.content.res.ColorStateList.valueOf((over and 0x00FFFFFF) or 0x1F000000)

    /**
     * [background] that shows a press: a soft wash inside its own shape, only while pressed (or
     * focused from a keyboard), so a Pure Black button stays black at rest. One that already
     * ripples is kept as it is.
     */
    fun pressable(background: android.graphics.drawable.Drawable?, over: Int = INK): android.graphics.drawable.Drawable? = when {
        background == null || background is android.graphics.drawable.RippleDrawable -> background
        background is android.graphics.drawable.DrawableWrapper && background.drawable is android.graphics.drawable.RippleDrawable -> background
        else -> android.graphics.drawable.RippleDrawable(wash(over), background, null)
    }

    /**
     * An outline with nothing inside, for a button on a dialog's own colour: the press washes the
     * whole shape, not only its edge.
     */
    fun outlined(c: Context, stroke: Int) = android.graphics.drawable.RippleDrawable(wash(INK),
        rounded(c, 0x00000000, stroke = stroke), rounded(c, 0xFFFFFFFF.toInt()))

    /** For a row that's tapped (a bookmark, a site): nothing at rest, a rounded wash while pressed. */
    fun rowPress(c: Context) = android.graphics.drawable.RippleDrawable(wash(INK), null, rounded(c, 0xFFFFFFFF.toInt(), radius = 10))

    /**
     * A button that shows a press, whatever background a caller gives it afterwards (an outline
     * in the page's colour, a fill), inside that background's own shape.
     */
    @android.annotation.SuppressLint("ViewConstructor")   // made in code, never from a layout file
    class PressButton(c: Context, private val over: Int = INK) : Button(c) {
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun setBackgroundDrawable(background: android.graphics.drawable.Drawable?) =
            super.setBackgroundDrawable(pressable(background, over))
    }

    /** A soft, rounded button. [strong] = filled blue, for the one main action on a screen. */
    fun button(c: Context, label: String, strong: Boolean = false, onClick: () -> Unit) = PressButton(c, if (strong) ON_FILL else INK).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        stateListAnimator = null
        background = if (strong) rounded(c, FILL) else rounded(c, SAND, stroke = LINE)
        setTextColor(if (strong) ON_FILL else INK)
        minHeight = dp(c, 48)
        setPadding(dp(c, 16), 0, dp(c, 16), 0)
        setOnClickListener { onClick() }
    }

    /** The same untinted doorway in the page menu and the tab switcher. */
    fun newTabButton(c: Context, create: () -> Unit) = button(c, tr("New tab"), onClick = create).apply {
        minWidth = 0
        minimumWidth = 0
        leadingIcon(c, this, R.drawable.ic_app, null)
        textSize = 15f
        setTextColor(BLUE)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(c, SAND, radius = 14, stroke = LINE.takeIf { black })
        setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4))
    }

    /** Center the artwork within the available space, including a wide navigation button or an inset menu. */
    fun iconButton(c: Context, icon: Int, description: String, fill: Int = SAND, onClick: (View) -> Unit) = ImageButton(c).apply {
        contentDescription = description
        scaleType = ImageView.ScaleType.CENTER
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(INK)
        stateListAnimator = null
        background = pressable(rounded(c, fill, stroke = LINE))
        minimumWidth = dp(c, 48)
        minimumHeight = dp(c, 48)
        setPadding(0, 0, 0, 0)
        setOnClickListener(onClick)
    }

    private fun passagePin(c: Context, v: Verse): ImageButton {
        fun ImageButton.drawPin(pinned: Boolean) {
            isSelected = pinned
            contentDescription = if (pinned) tr("Unpin passage") else tr("Pin passage")
            imageTintList = ColorStateList.valueOf(if (pinned) PAPER else BLUE)
            val circle = rounded(c, if (pinned) BLUE else SAND, radius = 24, stroke = BLUE)
            background = pressable(android.graphics.drawable.InsetDrawable(circle, dp(c, 6)))
        }
        return iconButton(c, R.drawable.ic_pin, tr("Pin passage")) { button ->
            val pin = !c.isPinned(v)
            c.pinPassage(v, pin)
            (button as ImageButton).drawPin(pin)
            android.widget.Toast.makeText(c, if (pin) tr("Passage pinned on new tabs") else tr("Passage unpinned"),
                android.widget.Toast.LENGTH_SHORT).show()
        }.apply { drawPin(c.isPinned(v)) }
    }

    /**
     * Text that folds: the [title] line is always shown, with its chevron; tapping it shows or hides
     * [body]. [open] is the starting state; [onToggle] hears each change (to remember it).
     */
    fun fold(
        c: Context, title: String, body: View, open: Boolean = false,
        titleColor: Int = GREY, onToggle: (Boolean) -> Unit = {},
    ): LinearLayout {
        var isOpen = open
        val head = foldHead(c, titleColor)
        fun draw() {
            showFold(head, title, isOpen)
            body.visibility = if (isOpen) View.VISIBLE else View.GONE
        }
        head.setOnClickListener { isOpen = !isOpen; draw(); onToggle(isOpen) }
        draw()
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(head)
            addView(body)
        }
    }

    /**
     * A fold's heading line, the whole width a touch target: [showFold] gives it its title and
     * chevron. Shared by every fold and by lines that must look like one (the default-browser line).
     */
    fun foldHead(c: Context, color: Int = GREY) = TextView(c).apply {
        textSize = 15f
        setTextColor(color)
        setPadding(0, dp(c, 6), 0, dp(c, 6))
        isClickable = true
        isFocusable = true
        minHeight = dp(c, 48)
        gravity = Gravity.CENTER_VERTICAL
        compoundDrawablePadding = dp(c, 6)
    }

    /**
     * [head] shows [title] with the chevron the Sites heading uses (pointing down while closed, up
     * while open), in the heading's colour and sized to its text: at the start, or after the title
     * with [atEnd]. [spoken] says what it is and whether it's open.
     */
    fun showFold(
        head: TextView, title: CharSequence, open: Boolean, atEnd: Boolean = false,
        spoken: String = "$title, ${if (open) tr("open; tap to close") else tr("closed; tap to open")}",
    ) {
        head.text = title
        head.contentDescription = spoken
        val icon = head.context.getDrawable(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more)?.mutate() ?: return
        icon.setTint(head.currentTextColor)
        val size = (head.textSize * 1.15f).roundToInt()
        icon.setBounds(0, 0, size, size)
        if (atEnd) head.setCompoundDrawablesRelative(null, null, icon, null)
        else head.setCompoundDrawablesRelative(icon, null, null, null)
    }

    /** Folding plain text, closed at first: for explanations. */
    fun foldText(c: Context, title: String, text: CharSequence, open: Boolean = false) =
        fold(c, title, TextView(c).apply {
            this.text = text
            textSize = 15f
            setTextColor(INK)
            setLineSpacing(0f, 1.15f)
            setPadding(dp(c, 18), 0, 0, dp(c, 6))
        }, open)

    /**
     * Tap the blue reference to switch between the full verse and its first line.
     * Open or folded is remembered for all
     * verses, and they start open. [onLink] (if given) opens the full passage in a reader.
     * With [previewFrom], a reminder shows one whole sentence from there (wrapping as far as it
     * needs) above the reference, in italics whether the card is open or not. Tapping the reference
     * opens the card under it: the rest after a first sentence, or the whole card for a sentence
     * from further in. An empty marker means the first sentence. [quotedRef] (if given) names only
     * the verses that sentence comes from: the closed card shows it, and opening it shows the whole
     * card's reference. This doesn't touch the new-tab preference. With [notice] (which opens the
     * notice's links), "© Permissions" sits at the end of the reference line and shows the
     * publisher's notice under it.
     */
    fun verse(
        c: Context, v: Verse, previewFrom: String? = null, notice: ((String) -> Unit)? = null,
        excerpt: String? = null, quotedRef: String? = null, passage: TextView = TextView(c),
        pin: View? = null,
        onLink: ((String) -> Unit)? = null,
    ): LinearLayout {
        val prefs = prefs(c)
        val open = previewFrom == null && prefs.getBoolean("verses-open", true)
        val preview = excerpt ?: previewFrom?.let { Verses.sentence(v.text, it) } ?: v.text
        // What opens under a reminder's reference: the card without its first sentence when that's
        // the one shown above, else the whole card.
        val rest = when {
            previewFrom == null -> v.text
            v.text.startsWith(preview) -> v.text.substring(preview.length).trim()
            else -> v.text
        }
        val text = passage.apply {
            this.text = rest
            textSize = 16f
            setTextColor(INK)
            setLineSpacing(0f, 1.15f)
            typeface = Typeface.SERIF
        }
        val reader = v.readLink?.takeIf { onLink != null }
        val officialReader = reader != null && android.net.Uri.parse(reader).host in setOf("read.csbible.com", "read.lsbible.org")
        val blbInPermissions = officialReader && notice != null && v.notice.isNotBlank()

        fun linkLine(label: String, url: String) = TextView(c).apply {
            this.text = "$label ›"
            textSize = 14f
            setTextColor(BLUE)
            minHeight = dp(c, 48)
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            setOnClickListener { onLink?.invoke(url) }
        }
        val links = buildList<View> {
            reader?.let { url ->
                val host = android.net.Uri.parse(url).host ?: tr("its reader")
                val label = if (host == "read.csbible.com") tr("Read from the first verse at {0}", host) else tr("Read at {0}", host)
                add(linkLine(label, url))
            }
            if (onLink != null && !blbInPermissions && v.heading == null) add(linkLine(tr("Read it all on Blue Letter Bible"), v.link))
            if (pin != null) {
                if (isEmpty()) add(pin) else this[0] = endOfLine(c, first(), pin)
            }
        }
        val body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 18), 0, 0, 0)
            addView(text)
            links.forEach { addView(it) }
        }
        // The new-tab body stays visible when folded so it can show the first line.
        val name = v.displayRef()
        val box = fold(c, name, body, open = true, titleColor = BLUE)
        val head = box.getChildAt(0) as TextView
        head.setTypeface(head.typeface, Typeface.BOLD)
        // A reminder reads the sentence first; the reference and Permissions follow under it.
        val previewView = if (previewFrom == null) null else TextView(c).apply {
            this.text = preview
            textSize = 16f
            setTextColor(INK)
            setLineSpacing(0f, 1.15f)
            setPadding(0, 0, 0, dp(c, 2))
            setTypeface(Typeface.SERIF, Typeface.ITALIC)
        }
        val shortRef = quotedRef?.takeIf { previewFrom != null }
        fun draw(o: Boolean) {
            val ref = if (o || shortRef == null) v.ref else shortRef
            showFold(head, v.displayRef(ref), o,
                spoken = "$ref, ${v.translation}, ${if (o) tr("expanded; tap to collapse") else tr("collapsed; tap to expand")}")
            if (previewFrom == null) {
                text.maxLines = if (o) Int.MAX_VALUE else 1
                text.ellipsize = if (o) null else TextUtils.TruncateAt.END
            } else body.visibility = if (o && (rest.isNotEmpty() || links.isNotEmpty())) View.VISIBLE else View.GONE
            links.forEach { it.visibility = if (o) View.VISIBLE else View.GONE }
        }
        var isOpen = open
        draw(isOpen)
        head.setOnClickListener {
            isOpen = !isOpen
            draw(isOpen)
            if (previewFrom == null) prefs.edit().putBoolean("verses-open", isOpen).apply()
        }
        // Permissions on the reference line, reachable even when the verse is folded.
        notice?.let { permissions(c, v, it, showBlb = blbInPermissions) }?.let { (toggle, text) ->
            box.removeView(head)
            box.addView(endOfLine(c, head, toggle), 0)
            text.setPadding(dp(c, 18), dp(c, 2), 0, dp(c, 8))
            box.addView(text)
        }
        previewView?.let { box.addView(it, 0) }
        return box
    }

    /**
     * The publisher's notice for [verse]: a "© Permissions" toggle for the end of the reference
     * line, and the notice it shows (place it under the verse). It starts closed every time and
     * isn't remembered, so it's out of the way again once read. Null when there's no notice.
     */
    fun permissions(c: Context, verse: Verse, open: (String) -> Unit, showBlb: Boolean = false): Pair<TextView, TextView>? {
        if (verse.notice.isBlank()) return null
        val text = TextView(c).apply {
            val extra = if (showBlb) "\n\n[Also on Blue Letter Bible](${verse.link})" else ""
            this.text = linked(verse.notice + extra, open)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            textSize = 13f
            setTextColor(GREY)
            setLineSpacing(0f, 1.1f)
            visibility = View.GONE
        }
        val toggle = TextView(c).apply {
            textSize = 14f
            setTextColor(GREY)
            minHeight = dp(c, 48)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(dp(c, 8), 0, 0, 0)
            isClickable = true
            isFocusable = true
        }
        fun draw() {
            val shown = text.visibility == View.VISIBLE
            showFold(toggle, tr("© Permissions"), shown, atEnd = true,
                spoken = tr("{0} copyright notice and permissions, ", verse.translation) +
                    if (shown) tr("shown below the verse; tap to hide") else tr("hidden; tap to show below the verse"))
        }
        toggle.setOnClickListener {
            text.visibility = if (text.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            draw()
        }
        draw()
        return toggle to text
    }

    /**
     * [lead] with [end] at the end of its line, [lead] wrapping as needed. With large type or a
     * narrow window, where [end] would take over [maxEndFraction] of the width, it goes below [lead].
     */
    fun endOfLine(c: Context, lead: View, end: View, maxEndFraction: Float = .4f): LinearLayout = object : LinearLayout(c) {
        init {
            gravity = Gravity.CENTER_VERTICAL
            addView(lead, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(end, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            end.measure(natural, natural)
            val stack = end.visibility != View.GONE && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
                end.measuredWidth > MeasureSpec.getSize(widthMeasureSpec) * maxEndFraction
            orientation = if (stack) VERTICAL else HORIZONTAL
            (lead.layoutParams as LayoutParams).apply {
                width = if (stack) LayoutParams.MATCH_PARENT else 0
                weight = if (stack) 0f else 1f
            }
            (end.layoutParams as LayoutParams).gravity = if (stack) Gravity.END else Gravity.CENTER_VERTICAL
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /**
     * Text whose [label](address) links work. They open with [open] (this browser, so the list
     * still decides), never through Android, which could hand them to another app.
     */
    fun linked(text: String, open: (String) -> Unit): CharSequence {
        val (plain, links) = Verses.links(text)
        return android.text.SpannableString(plain).apply {
            for ((start, end, url) in links) setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) = open(url)
                override fun updateDrawState(ds: android.text.TextPaint) { ds.color = BLUE; ds.isUnderlineText = true }
            }, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}

/**
 * A soft pill behind [label]'s words, its edge fading out over the paper: the tab preview's
 * Cancel, clear without looking like an alarm. Light: a pale red under dark red letters; dark
 * themes: a deep, muted red under pale pink letters. Stronger while activated (a finger is over it).
 */
class SoftPill(private val label: TextView) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var active = false
    private val rest: Int
    private val strong: Int

    init {
        when {
            Ui.black -> { rest = 0xFF3D1210.toInt(); strong = 0xFF5E1D19.toInt() }
            Ui.dark -> { rest = 0xFF55201B.toInt(); strong = 0xFF772A23.toInt() }
            else -> { rest = 0xFFFFE1DD.toInt(); strong = 0xFFFFC2BA.toInt() }
        }
    }

    /** The letters' colour on this pill (at least 7:1 in every theme). */
    val ink: Int get() = when {
        Ui.black -> 0xFFFFB4AB.toInt()
        Ui.dark -> 0xFFFFDAD6.toInt()
        else -> 0xFF8C1D18.toInt()
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val d = label.resources.displayMetrics.density
        val w = label.paint.measureText(label.text.toString()) + 44 * d
        val h = 32 * d
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val color = if (active) strong else rest
        // The fade: wider, fainter copies under the pill.
        val steps = 16
        val spread = 12 * d / steps
        paint.color = color
        paint.alpha = 0x24
        for (k in steps downTo 1) {
            val g = k * spread
            canvas.drawRoundRect(cx - w / 2 - g, cy - h / 2 - g, cx + w / 2 + g, cy + h / 2 + g, h / 2 + g, h / 2 + g, paint)
        }
        paint.alpha = 0xFF
        canvas.drawRoundRect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2, h / 2, h / 2, paint)
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = android.R.attr.state_activated in state
        if (now == active) return false
        active = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
