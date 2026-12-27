package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Opening screens, contextual Admin readings, and their read-only Information view. */
object Reminders {

    /**
     * One confirmation. [lead] and [more] may mark *emphasis* (shown in italics). [detailLink],
     * if given, is a tappable line after [more] that opens the detail with that title.
     */
    data class Box(
        val title: String, val lead: String, val more: String, val verseRef: String,
        val closing: String, val details: List<Pair<String, CharSequence>> = emptyList(),
        val detailLink: Pair<String, String>? = null,
        /** If given, a box to tick before OK can be tapped (shown when the screen appears, not when browsing). */
        val confirm: String? = null,
        val previewFrom: String = "",
        val previewText: String? = null,
        val scriptureLast: Boolean = false,
    )

    private const val SPIRIT = "Galatians 5:16-17,19-24"
    private const val NEAR = "James 4:4, 6-8, 10, 12"
    private const val PLANS = "James 4:13-17"
    private const val GRAPHENE = "If you use GrapheneOS"
    private const val STOCK = "On a stock Android phone"
    private const val ENGINE = "About the engine"

    /** [text] with each *word or phrase* in italics. */
    fun emphasis(text: String): CharSequence = android.text.SpannableStringBuilder().apply {
        var at = 0
        for (m in Regex("\\*([^*\\s][^*]*)\\*").findAll(text)) {
            append(text, at, m.range.first)
            val start = length
            append(m.groupValues[1])
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), start, length, 0)
            at = m.range.last + 1
        }
        append(text.substring(at))
    }

    /** Why there's a wait, its first sentence in bold; [more] is added after. */
    const val RESET_TITLE = "Restoring your sites"
    const val RESET_HELP = "The browser couldn’t verify its saved setup. For 48 hours, only the starting sites are available. " +
        "You and your trusted partner can prepare your list now."

    fun wait(more: String = "", afterReset: Boolean = false): CharSequence {
        if (afterReset) return "The wait gives you and your trusted partner time to review your choices together."
        if (!BuildConfig.WAIT_ON_FRESH_INSTALL)
            return "This installation started its 48-hour wait in an earlier version. Its original deadline still applies. " +
                "New public installations use the starting list immediately."
        val first = "After installing, nothing but the starting list opens until the phone has been on for ${Waiting.HOURS} hours."
        return android.text.SpannableStringBuilder(first).apply {
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, first.length, 0)
            append(" The starting list is built in: Bible sites, their publishers' readers and a worship album, ")
            append("shown on the new-tab page. So removing and reinstalling the browser to get around the list costs ")
            append("two full days. ")
            append("After that, changes in Settings take effect right away. Updating has no outage: a new ")
            append("version installs over the old one and keeps the list open.")
            if (more.isNotEmpty()) append("\n\n").append(more)
        }
    }

    const val LONGER_SHORT = "It may take a bit longer, because only the hours the phone is on count. " +
        "Before turning the phone off or restarting it, open this browser for a moment so the time so far is counted."
    val LONGER = "The ${Waiting.HOURS} hours are counted with the phone's own time-since-start, which nothing on the " +
        "phone can change, so changing the date or time doesn't shorten them. The browser adds up that time when " +
        "it's opened, and about once an hour in the background. Some time can't be counted, and then the wait runs " +
        "longer, never shorter:\n\n" +
        "• While the phone is off.\n" +
        "• When the phone restarts: the time since the last count, usually under an hour. GrapheneOS restarts a " +
        "locked phone on its own after a while, so this can add up.\n" +
        "• If this user's session was ended, or Android held back the hourly count to save battery (some phone " +
        "makers do this a lot), a restart loses the time since the browser last ran.\n\n" +
        "Opening this browser for a moment before turning the phone off or restarting it counts the time up to " +
        "then, so none is lost. Setting this app's battery use to Unrestricted (App info › Battery) helps the " +
        "hourly count run on time."

    private fun personalTiming(): Pair<String, String> {
        return "All* sites are blocked the first ${Waiting.HOURS} hours" to
            "*During the wait, only the built-in Bible sites and worship album open. You can set up your " +
            "Allowlist while you wait, and you’ll be notified when you open the app after the ${Waiting.HOURS} " +
            "hours are up. The wait counts ${Waiting.HOURS} hours during which the phone is on, beginning when " +
            "you first open the browser. Removing and reinstalling the app restarts the full ${Waiting.HOURS} hours."
    }

    private const val FREEDOM = "Galatians 3:2-3; 5:1, 4, 13-14"
    // Both excerpts come from the bundled LSB card. The expandable card retains the full context.
    internal const val FREEDOM_PREVIEW = "For freedom … Christ set us free. … " +
        "only do not turn your freedom into an opportunity for the flesh, but … serve one another."

    /** The sentence a reminder quotes above its reference: James always gives this one, others say in the box. */
    internal fun previewFrom(b: Box) = if (b.verseRef == NEAR) NEAR_PREVIEW else b.previewFrom
    private const val NEAR_PREVIEW = "But he gives greater grace."

    /**
     * The verses each reminder's quote comes from: the first sentence of the Galatians 5 card,
     * "But he gives greater grace." (James 4:6), "Instead you should say, …" (James 4:15), and the
     * freedom excerpts (Galatians 5:1 and 13). A closed card names only these; opening it shows the
     * whole card's reference. Checked against the built-in cards, so used only with those.
     */
    internal val QUOTED = mapOf(
        FREEDOM to "Galatians 5:1, 13",
        SPIRIT to "Galatians 5:16",
        NEAR to "James 4:6",
        PLANS to "James 4:15",
    )

    private fun philosophy(personal: Boolean) = Box("Guard your eyes",
            "What if you could choose not to be pressed into the mold of the world wide web? We all become like " +
                "what we behold. Let's not harden our hearts. What if we choose *beforehand* what we allow ourselves " +
                (if (personal) "to see, what distractions to eliminate, and temptations to flee?"
                else "to see, what temptations to flee, and what distractions to eliminate?"),
            "All are welcome here – to simplify phones, with verses along the way. For believers, we belong to Jesus, " +
                "look to him, and are rescued by him. Will we ask God to be our life where we are powerless?\n\n" +
                "Choose the sites you need with your trusted partner. Ask them to set and keep the PIN in " +
                "Settings › Admin.", if (personal) SPIRIT else FREEDOM,
            "Tell your trusted partner you’ve installed this browser. Tap OK when you’ve told them.",
            previewText = if (personal) null else FREEDOM_PREVIEW, scriptureLast = !personal)

    private fun everyday(withWait: Boolean, afterReset: Boolean) = Box("Set up your everyday browser",
        "Make Allowlist Browser your default browser for everyday links.",
        "Choose sites for work, study or daily life with your trusted partner. In Allowlist only, just approved sites and pages open. " +
            "During general access hours, other sites can open too. Your Block list and each site’s own hours will still apply.",
        NEAR, "This browser can only limit itself. Without added controls for the whole phone, keeping the boundary is up to you.",
        buildList {
            add(DefaultBrowser.TITLE to "In Android Settings, open Apps › Default apps › Browser app and choose Allowlist Browser. Try a link from a message.")
            add("Limit the whole phone (recommended)" to "Recommended when you want your list to hold, not only to help you focus. " +
                "A trusted partner can manage which apps are available on a fully managed Android phone " +
                "or in a separately configured GrapheneOS user. A managed network can limit sites on that network. " +
                "Test the coverage together on the connections you use.")
            if (afterReset) add(RESET_TITLE to RESET_HELP)
            else if (withWait) add("Your existing wait" to "Your earlier countdown keeps its original deadline. You can prepare your list together now.")
        }, scriptureLast = true)

    fun install(withWait: Boolean, afterReset: Boolean = false, personal: Boolean = BuildConfig.WAIT_ON_FRESH_INSTALL) =
        listOf(philosophy(personal), if (personal) personalEveryday(withWait) else everyday(withWait, afterReset))

    private fun personalEveryday(withWait: Boolean) =
        Box("Set up your everyday browser",
            "This browser can only limit itself. Any other app that can open a website is a way around your list.",
            "On Android as most phones ship it, Chrome and the Play Store are part of the system. You can disable " +
                "them, but anyone using that phone can switch them back on in a few taps, and nothing in Settings " +
                "prevents it. So on a stock phone your list is a boundary you keep because you want to, not one " +
                "your trusted partner can hold for you.\n\n" +
                "For a list that holds, the phone’s main profile has to control what your everyday profile may " +
                "install. " + if (withWait) "That’s a property of the operating system, not of any browser. GrapheneOS has it."
                else "On a managed phone, also check who can erase this browser’s PIN and list.",
            NEAR, if (withWait) "Decide together which of the two you’re setting up. Then test it: open a link from a message, " +
                "and one from each app you keep." else
                "Try a site you chose and an off-list site together. Then try a link from a message or an app you keep.",
            listOf(personalTiming(),
                GRAPHENE to
                    "Your trusted partner does all of this from the Owner profile.\n\n" +
                    "1. Create your everyday user, and keep the Owner unlock code.\n" +
                    "2. From Owner, use Install available apps to put Allowlist Browser and anything else you need " +
                    "into that user.\n" +
                    "3. Remove Vanadium in that user rather than disabling it. A disabled app can be switched back " +
                    "on from inside the user; a removed one can’t. This also removes that user’s WebView, so " +
                    "pages shown inside other apps stop working.\n" +
                    "4. In Owner, turn off app installation for that user.\n\n" +
                    "There’s no Play Store in a GrapheneOS profile unless someone installs one, so after step 4 " +
                    "there’s no way to add a browser back without Owner.",
                STOCK to
                    "You can still make the easy paths harder, and for many people that’s enough.\n\n" +
                    "1. Go to Settings › System › Multiple users and add an everyday user. Your trusted partner " +
                    "keeps the Owner unlock code. Keep Guest and other unrestricted users out of reach.\n" +
                    "2. In the everyday user, make Allowlist Browser the default browser. Remove other browsers or " +
                    "disable built-in ones like Chrome under Settings › Apps. Leave Android System WebView enabled " +
                    "for apps that need it.\n" +
                    "3. Test links in apps you use, such as Google, Gmail, Facebook, Instagram, Messenger, Telegram " +
                    "and Reddit. Use the app’s option to open links in your browser if it has one. Try outside " +
                    "links too, including links on sign-in, help and social pages. Keep apps whose web screens stay " +
                    "on the service you need or send outside links to Allowlist Browser. Remove apps that still " +
                    "open unwanted sites.\n\n" +
                    "What you can’t do is make it stick: disabling an app is a preference, not a restriction, and " +
                    "the user it belongs to can switch it back on. Treat it as an agreement the phone helps you " +
                    "keep. Removing those apps outright takes a computer; the project’s README has the steps. " +
                    "Keep a way for your trusted partner to install updates.",
                ENGINE to
                    "Allowlist Browser shows pages with GeckoView, the browser engine Mozilla builds for Android " +
                    "and uses in Firefox. It’s Mozilla’s own build, with unused code left out to make the app " +
                    "smaller. The licence notices, and the source for the " +
                    "exact engine build in this app, are under Settings › About and licences › Engine " +
                    "licences. This app isn’t made by Mozilla and isn’t affiliated with it."),
            detailLink = "If you use GrapheneOS, tap here." to GRAPHENE)

    enum class Reading(val key: String, val moment: String, val box: Box) {
        GENERAL("general-access-reading", "When scheduled general access is first enabled",
            Box("During general access", "Other sites can open during the hours you chose.",
                "Your Block list, site hours and daily limits still apply. Outside general access hours, only your Allowlist opens.",
                SPIRIT, "You can pause general access in Settings.", scriptureLast = true)),
        GROUP("time-group-reading", "When time groups are first offered",
            Box("Make time for what matters",
                "A time group can set weekly hours or give selected sites and pages a shared daily limit.",
                "For example, give two video sites 30 minutes a day between them. If the group also schedules general access, " +
                    "off-list browsing uses the same minutes. A block without scheduled hours applies all day.",
                PLANS, "Changing a group updates it everywhere you use it.",
                previewFrom = "Instead you should say,", scriptureLast = true));

        fun applies(list: Settings) = when (this) {
            GENERAL -> list.generalAccessGroup != null
            GROUP -> list.timeGroups.isNotEmpty()
        }
    }

    private const val TALK = "Set a time this week to talk together, and perhaps pray, about what has your attention."

    private val walkInTheLight = Box("Walk in the light", "If you stumble, please tell the truth the same day.",
        "Draw near to God. Jesus gave himself for you. Bring the struggle to someone who will listen, " +
            "perhaps pray with you, and help you take the next faithful step.", NEAR,
        "Ask each other, “When was it hard to turn away? How can I help, or pray for you?”")

    /** [g]'s windows as Settings shows them, in the phone's language and clock style. */
    fun hoursLabel(c: Context, g: TimeGroup): String = g.windows.joinToString("; ") {
        it.label(c.resources.configuration.locales[0], android.text.format.DateFormat.is24HourFormat(c))
    }

    /** On the general access screen when Safe Browsing comes on with it (builds that include it). */
    const val SAFE_BROWSING_ON = "Google Safe Browsing is on with general access, to warn before pages Google has " +
        "reported as deceptive or harmful. It can be changed in Settings › Browser › Privacy."

    /** Ticked by the trusted partner before general access is set, and when the list opens with it set. */
    const val GENERAL_ACCESS_CONFIRM =
        "Trusted partner: I understand that during general access this browser doesn’t block most sites."

    /** What general access lets open, for the trusted partner to acknowledge. [list] decides whether anything is blocked. */
    fun generalAccessWarning(list: Settings): String {
        val nothingBlocked = list.blockedSites.isEmpty() && list.blockedPages.isEmpty()
        return "During general access hours, other sites can open. Active blocks, site hours and daily limits still apply." +
            (list.group(list.generalAccessGroup)?.activeLimit?.let {
                " Off-list browsing and assigned sites share ${it.minutes} minutes a day."
            } ?: "") +
            (if (nothingBlocked) " The Block list is empty. Sites with their own hours still follow them." else "") +
            "\n\nOutside those hours, and while general access is paused, only the allowlist opens."
    }

    /**
     * The trusted partner's first test, a site that should stay closed: off the list, or with general access
     * set (when an off-list site may open), one on the Block list. None if general access is set and
     * nothing is blocked; the general access screen then says that every site can open in its hours.
     */
    internal fun tryClosedSite(list: Settings): String = when {
        list.generalAccessGroup == null -> " Try an off-list site too."
        list.blockedSites.isNotEmpty() || list.blockedPages.isNotEmpty() -> " Try a site on your Block list too."
        else -> ""
    }

    /**
     * The screens when the first 48 hours are up, saying what opened: the list's size, or that
     * it's still the starting list (so a list that never got saved doesn't go unnoticed). If the
     * list has general access, a screen the trusted partner must tick says that most sites open then.
     * [hours] describes the general access time group (its windows).
     */
    fun open(list: Settings, safeBrowsing: Boolean = false, afterWait: Boolean = true, hours: (TimeGroup) -> String = { "" }): List<Box> {
        val starting = list.usesStartingSites()
        val general = list.group(list.generalAccessGroup)
        val first = if (starting) Box(if (afterWait) "The ${Waiting.HOURS} hours are up" else "Try your list together",
            if (afterWait) "Your list is still the starting list." else "Your list uses the starting sites.",
            (if (general != null) "Outside general access hours, only" else "Only") +
                " the built-in Bible sites and the worship album open. Set up your list with your trusted partner in " +
                "Settings › Allowlist, or import a copy via Backup on that screen.", SPIRIT, TALK)
        else Box(if (afterWait) "Your list is open" else "Try your list together",
            if (afterWait) "The ${Waiting.HOURS} hours are up. Your chosen sites are ready." else "Your chosen sites are ready.",
            "On your list: ${ListFile.summary(list)}.\n\n" +
                "Open a site you agreed on together.${tryClosedSite(list)} When a new page would help, use " +
                "Ask for a site so your trusted partner can review it in Admin › Requests.", SPIRIT, TALK)
        val warning = general?.let { g ->
            val schedule = hours(g).takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            Box("General access is set", "Most sites can open during “${g.name}”$schedule.",
                generalAccessWarning(list) + (if (safeBrowsing) "\n\n$SAFE_BROWSING_ON" else ""), "",
                "For a firm list, choose Allowlist only in Settings › Admin › Browser mode.",
                confirm = GENERAL_ACCESS_CONFIRM)
        }
        return listOfNotNull(first, warning, walkInTheLight)
    }

    /** Shows [boxes] one after the other; they can't be dismissed except with OK. [done] runs after the last. */
    fun show(a: Activity, boxes: List<Box>, open: (String) -> Unit, done: () -> Unit): AlertDialog? {
        if (boxes.isEmpty()) { done(); return null }
        val b = boxes.first()
        val tick = b.confirm?.let { confirmBox(a, it) }
        val dialog = AlertDialog.Builder(a)
            .setTitle(b.title)
            .setView(content(a, b, open, confirm = tick, firstShowing = true))
            .setCancelable(false)
            .setPositiveButton("OK") { _, _ -> show(a, boxes.drop(1), open, done) }
            .show()
        tick?.let { gate(dialog, it) }
        return dialog
    }

    /** A box to tick, with room to tap it. */
    fun confirmBox(a: Activity, label: String) = android.widget.CheckBox(a).apply {
        text = label; textSize = 16f; setTextColor(Ui.INK)
        minHeight = Ui.dp(a, 48)
        setPadding(Ui.dp(a, 4), Ui.dp(a, 8), 0, Ui.dp(a, 8))
    }

    /** [dialog]'s main button works only while [tick] is ticked. */
    fun gate(dialog: AlertDialog, tick: android.widget.CheckBox) {
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        button.isEnabled = tick.isChecked
        tick.setOnCheckedChangeListener { _, on -> button.isEnabled = on }
    }

    /**
     * Read-only replay. The public edition always lists both opening pages and both Admin readings.
     * Browsing these pages never marks a first-use reading as acknowledged.
     */
    fun browse(
        a: Activity, list: Settings, link: (String) -> Unit, withWait: Boolean, afterReset: Boolean = false, safeBrowsing: Boolean = false,
        hours: (TimeGroup) -> String = { "" },
    ) {
        val opening = install(withWait, afterReset).map { it to "When the browser is first opened" }
        val pages = if (BuildConfig.WAIT_ON_FRESH_INSTALL)
            opening + open(list, safeBrowsing, withWait, hours).map { it to "When the first ${Waiting.HOURS} hours are up" }
        else opening + Reading.entries.map { it.box to it.moment }
        val holder = android.widget.FrameLayout(a)
        val dialog = AlertDialog.Builder(a)
            .setTitle(pages[0].first.title)
            .setView(holder)
            .setNeutralButton("Close", null)
            .setNegativeButton("‹ Back", null)
            .setPositiveButton("Next ›", null)
            .create()
        var at = 0
        fun draw() {
            val (b, moment) = pages[at]
            dialog.setTitle(b.title)
            holder.removeAllViews()
            holder.addView(content(a, b, link, "${at + 1} of ${pages.size} · $moment"))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = at > 0
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = if (at == pages.lastIndex) "Done" else "Next ›"
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { if (at > 0) { at--; draw() } }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (at < pages.lastIndex) { at++; draw() } else dialog.dismiss()
            }
            draw()
        }
        dialog.show()
    }

    /** One screen's body; [moment] (if given) is a small grey line above it saying when it appears. */
    internal fun content(
        a: Activity, b: Box, open: (String) -> Unit, moment: String? = null, confirm: android.view.View? = null,
        /** The screen as it first appears, not read again under Information ([DefaultBrowser.control]). */
        firstShowing: Boolean = false,
    ): ScrollView {
        val pad = Ui.dp(a, 22)
        val scroll = ScrollView(a)
        val folds = b.details.associate { (title, body) ->
            title to if (title == DefaultBrowser.TITLE) DefaultBrowser.control(a, body, firstShowing) else Ui.foldText(a, title, body)
        }
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, Ui.dp(a, 8), pad, 0)
            moment?.let { addView(TextView(a).apply {
                text = it; textSize = 13f; setTextColor(Ui.GREY); setPadding(0, 0, 0, Ui.dp(a, 8))
            }) }
            addView(TextView(a).apply { text = emphasis(b.lead); textSize = 18f; setTextColor(Ui.INK); setPadding(0, 0, 0, Ui.dp(a, 6)) })
            addView(TextView(a).apply {
                text = emphasis(b.more); textSize = 16f; setTextColor(Ui.INK); setLineSpacing(0f, 1.15f)
            })
            b.detailLink?.let { (label, title) -> folds[title]?.let { fold ->
                addView(TextView(a).apply {
                    text = label; textSize = 16f; setTextColor(Ui.BLUE)
                    paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    isClickable = true; isFocusable = true
                    minHeight = Ui.dp(a, 48); gravity = android.view.Gravity.CENTER_VERTICAL
                    setOnClickListener {
                        // Opens the detail (if closed) and scrolls to it.
                        if (fold.getChildAt(1).visibility != android.view.View.VISIBLE) fold.getChildAt(0).performClick()
                        scroll.post { scroll.smoothScrollTo(0, fold.top) }
                    }
                })
            } }
            fun closing() = addView(TextView(a).apply {
                text = b.closing; textSize = 17f; setTextColor(Ui.INK); setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, Ui.dp(a, 12), 0, 0)
            })
            if (b.scriptureLast) { closing(); folds.values.forEach { addView(it) } }
            val builtIn = a.builtInVerses().flatMap { it.verses }
            val verses = if (b.scriptureLast) builtIn else a.verses()
            val verse = verses.firstOrNull { it.ref == b.verseRef }
            verse?.let { v ->
                // A verse file of one's own may word the card differently: then the whole reference.
                val quoted = QUOTED[b.verseRef]?.takeIf { builtIn.any { it.ref == v.ref && it.text == v.text } }
                addView(Ui.verse(a, v, previewFrom = previewFrom(b), notice = open, onLink = open, excerpt = b.previewText,
                    quotedRef = quoted).apply { setPadding(0, Ui.dp(a, 10), 0, 0) })
            }
            if (!b.scriptureLast) { folds.values.forEach { addView(it) }; closing() }
            confirm?.let { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(a, 12) }) }
        }
        return scroll.apply { addView(column) }
    }
}

private var verseCache: List<Verse>? = null

/** The verses shown: the person's own file (Settings › Verses) if one is loaded, else the built-in ones. */
fun Context.verses(): List<Verse> = verseCache ?: Verses.takeTurns((ownVerses() ?: builtInVerses()).map { it.verses })
    .also { verseCache = it }

/**
 * The built-in verses: one combined file (assets/verses/verses.md) with the CSB and LSB cards,
 * each translation with its notice, in the same format as Settings › Verses saves and loads.
 */
fun Context.builtInVerses(): List<Verses.Section> = try {
    Verses.parseMarkdown(assets.open("verses/verses.md").bufferedReader().readText())
} catch (e: java.io.IOException) { emptyList() }

private fun Context.ownVersesFile() = java.io.File(filesDir, "verses.md")

/** The verse file loaded in Settings, or null to use the built-in verses. */
fun Context.ownVerses(): List<Verses.Section>? = ownVersesFile().takeIf { it.isFile }
    ?.let { try { Verses.parseMarkdown(it.readText()) } catch (e: java.io.IOException) { null } }
    ?.takeIf { it.isNotEmpty() }

/** Use [text] as the verses from now on (null: back to the built-in ones). */
fun Context.setOwnVerses(text: String?) {
    if (text == null) ownVersesFile().delete() else ownVersesFile().writeText(text)
    verseCache = null
    Ui.prefs(this).edit().remove("verse-turn").remove("verse-pin").remove("verse-day").remove("verse-today").apply()
}

internal const val DAILY_VERSE = "daily-verse"

// A list update can move an entry. Never pin the verse that happens to take its old place.
private val Verse.key get() = "$translation\n$ref\n${text.hashCode()}"

internal fun Context.isPinned(v: Verse) = Ui.prefs(this).getString("verse-pin", null) == v.key

internal fun Context.pinPassage(v: Verse, pin: Boolean) {
    Ui.prefs(this).edit().putString("verse-pin", if (pin) v.key else null).apply()
}

/** New tabs alone use this rotation. A pin wins over the local day, then each tab keeps its own passage. */
internal fun Context.startVerse(previous: Verse?): Verse? {
    val all = verses()
    if (all.isEmpty()) return null
    val prefs = Ui.prefs(this)
    prefs.getString("verse-pin", null)?.let { key ->
        all.firstOrNull { it.key == key }?.let { return it }
        prefs.edit().remove("verse-pin").apply()
    }
    val daily = prefs.getBoolean(DAILY_VERSE, false)
    val today = java.time.LocalDate.now().toEpochDay()
    val lastDay = prefs.getLong("verse-day", Long.MIN_VALUE)
    if (daily && today == lastDay) {
        val key = prefs.getString("verse-today", null)
        all.firstOrNull { it.key == key }?.let { return it }
    }
    // Turning daily mode on while reading keeps this passage for the rest of today.
    val keep = previous?.takeIf { v -> (!daily || lastDay == Long.MIN_VALUE) && all.any { it === v } }
    if (!daily && keep != null) return keep
    val i = prefs.getInt("verse-turn", 0).coerceAtLeast(0) % all.size
    val chosen = keep ?: all[i]
    val edit = prefs.edit()
    if (keep == null) edit.putInt("verse-turn", (i + 1) % all.size)
    if (daily) edit.putLong("verse-day", today).putString("verse-today", chosen.key)
    edit.apply()
    return chosen
}

/** Now, for the first 48 hours: the phone's time since start, and which start this is. */
fun Context.waitingClock() = Waiting.Clock(
    SystemClock.elapsedRealtime(),
    android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1),
)
