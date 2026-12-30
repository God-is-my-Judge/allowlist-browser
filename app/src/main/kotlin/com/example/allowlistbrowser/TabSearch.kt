package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.PageExtractionController.ContentParams
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs the existing Gecko finder on selected open documents and keeps only per-tab results.
 * With Pattern on, it reads each page's text instead (the page script, or the engine's
 * extraction where the script can't run) and matches it with [FindPattern], off the main thread.
 */
internal class TabSearch(
    private val activity: Activity,
    private val pages: List<Page>,
    private val ports: PagePorts,
    initialQuery: String,
    /** Open a result: the tab, the text for Find in page, and its options. */
    private val open: (Page, String?, FindOptions) -> Unit,
    private val close: () -> Unit,
) {
    data class Page(
        val session: GeckoSession?,
        val address: String,
        val title: String,
        val recent: Boolean,
        val select: () -> Unit,
        val available: () -> Boolean,
    )
    /** [first]: with a pattern, the text of its first match (what Find in page then looks for). */
    private data class Hit(val page: Page, val total: Int? = null, val first: String? = null, val fields: TabFields? = null)
    private data class Results(val term: String, val options: FindOptions, val hits: List<Hit>, val skipped: Int,
                               val includesUnloaded: Boolean = false)

    private val selected = pages.filter(Page::recent).ifEmpty { pages }.toMutableSet()
    private val pending = linkedSetOf<Page>()
    private val handler = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null
    private var generation = 0
    private var dialog: AlertDialog? = null
    private var query = initialQuery.take(200)
    private var results: Results? = null
    private var scopeOpen = false
    private var resultsScroll = 0
    private var redraw: (() -> Unit)? = null
    private var options = FindOptions.saved(activity)
    // One page at a time, its thread gone a few seconds after the last.
    private val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "find-pattern").apply { isDaemon = true }
    }

    /** Show what's still available after the rules changed (a schedule closed a page). */
    fun refresh() { redraw?.invoke() }

    fun show() {
        if (dialog != null) return
        val box = FindField(activity, tr("Text, title or address"), options, withPattern = true) {
            options = it
            FindOptions.save(activity, it)
        }
        val field = box.field.apply {
            filters = arrayOf(InputFilter.LengthFilter(200))
            setText(query)
            setSelection(length())
        }
        val choices = column()
        val checkboxes = pages.filter { it.available() }.associateWith { page ->
            CheckBox(activity).apply {
                text = activity.uiString(R.string.search_tab_title_address, page.title, AddressText.tabPreview(page.address))
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 2
                minHeight = dp(56)
                isChecked = page in selected
                choices.addView(this)
            }
        }
        val toggle = Ui.button(activity, tr("Select all")) {
            val visible = checkboxes.values.filter { it.visibility == View.VISIBLE }
            val check = visible.any { !it.isChecked }
            visible.forEach { it.isChecked = check }
        }
        fun updateSelection() {
            toggle.visibility = if (checkboxes.values.any { it.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
            toggle.text = if (checkboxes.values.all { it.visibility != View.VISIBLE || it.isChecked }) tr("Deselect all") else tr("Select all")
        }
        checkboxes.forEach { (page, box) ->
            box.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(page) else selected.remove(page)
                updateSelection()
            }
        }
        choices.addView(toggle, 0)
        updateSelection()

        val output = column()
        val panel = column().apply {
            isFocusableInTouchMode = true
            setPadding(dp(20), dp(4), dp(20), dp(12))
            addView(box)
            addView(Ui.fold(activity, tr("Choose tabs"), choices, open = scopeOpen) { scopeOpen = it })
            addView(output)
        }
        val scroll = ScrollView(activity).apply { addView(panel) }
        val window = AlertDialog.Builder(activity).setTitle(tr("Find across tabs"))
            .setView(scroll).setNegativeButton(tr("Close"), null).setPositiveButton(tr("Search"), null).create()
        dialog = window
        var keep = false

        fun drawResults() {
            output.removeAllViews()
            val found = results ?: return
            val hits = found.hits.filter { it.page.available() }
            val unavailable = found.skipped + (found.hits.size - hits.size)
            output.addView(note(when (hits.size) {
                0 -> tr("No matching tabs found")
                1 -> tr("1 matching tab")
                else -> tr("{0} matching tabs", hits.size)
            }))
            if (found.includesUnloaded) output.addView(note(tr("Unloaded tabs are searched by title and address only.")))
            if (unavailable > 0) {
                output.addView(note(if (unavailable == 1) tr("1 tab’s page text is unavailable or has changed")
                    else tr("{0} tabs have unavailable or changed page text", unavailable)))
            }
            for (hit in hits) {
                val inPage = when {
                    hit.total == null -> null
                    hit.total <= 0 -> tr("Match in page")
                    hit.total == 1 -> tr("1 match in page")
                    hit.total >= MAX_MATCHES -> tr("{0}+ matches in page", MAX_MATCHES)
                    else -> tr("{0} matches in page", hit.total)
                }
                val matches = listOfNotNull(hit.fields?.label, inPage).joinToString(" · ") +
                    (hit.first?.let { tr(" · first: “{0}{1}”", it.take(40), if (it.length > 40) "…" else "") } ?: "")
                output.addView(Ui.button(activity, "${hit.page.title}\n${AddressText.tabPreview(hit.page.address)} · $matches") {
                    if (!hit.page.available()) {
                        drawResults()
                    } else {
                        keep = hit.total != null
                        resultsScroll = scroll.scrollY
                        window.dismiss()
                        // A pattern's result opens Find in page at its first match, exactly as written.
                        if (hit.total == null) open(hit.page, null, found.options)
                        else if (hit.first != null) open(hit.page, hit.first, FindOptions(matchCase = true))
                        else open(hit.page, found.term, found.options.copy(pattern = false))
                    }
                }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }

        fun submit() {
            val chosen = options
            query = if (chosen.pattern) field.text.toString() else field.text.toString().trim()
            if (query.isBlank()) { field.error = tr("Enter text to find"); return }
            val pattern = if (!chosen.pattern) null else try {
                FindPattern.compile(query, chosen.matchCase, chosen.wholeWord)
            } catch (e: FindPattern.Invalid) {
                field.error = e.message
                return
            }
            val targets = checkboxes.keys.filter { it in selected && it.available() }
            if (targets.isEmpty()) {
                output.removeAllViews()
                output.addView(note(tr("Choose an open tab to search.")))
                return
            }
            activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
            field.clearFocus()
            panel.requestFocus()
            results = null
            output.removeAllViews()
            output.addView(note(tr("Searching open tabs…")))
            val searchButton = window.getButton(AlertDialog.BUTTON_POSITIVE)
            searchButton.isEnabled = false
            // Check only the chosen regular tabs. Match the full local address even when
            // its preview is shortened. A title and a page hit still produce just one row.
            val term = query
            val stamp = ++generation
            worker.execute {
                val fields = targets.associateWith { TabFields.matching(it.title, it.address, term, chosen, pattern) }
                handler.post {
                    if (generation != stamp) return@post
                    val finished = { found: Results ->
                        val body = found.hits.associateBy { it.page }
                        val rows = targets.mapNotNull { page ->
                            val fieldHit = fields[page]
                            body[page]?.copy(fields = fieldHit) ?: fieldHit?.let { Hit(page, fields = it) }
                        }
                        results = found.copy(hits = rows, includesUnloaded = targets.any { it.session == null })
                        searchButton.isEnabled = true
                        drawResults()
                    }
                    val available = targets.filter { it.session != null && it.available() }
                    if (available.isEmpty()) finished(Results(term, chosen, emptyList(), 0))
                    else if (pattern != null) runPatternSearch(term, chosen, pattern, available, finished)
                    else runSearch(term, chosen, available, finished)
                }
            }
        }

        // A schedule closed a page while this is open: drop its tab and result now, keeping
        // the query, the choices and the place in the list.
        redraw = {
            val y = scroll.scrollY
            checkboxes.forEach { (page, box) -> box.visibility = if (page.available()) View.VISIBLE else View.GONE }
            updateSelection()
            drawResults()
            scroll.post { scroll.scrollTo(0, y) }
        }

        window.setOnDismissListener {
            query = field.text.toString()
            dialog = null
            redraw = null
            cancelSearch()
            if (!keep) close()
        }
        window.show()
        panel.requestFocus()
        window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            if (window.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled) submit()
            true
        }
        drawResults()
        scroll.post { scroll.scrollTo(0, resultsScroll) }
    }

    private fun runSearch(term: String, chosen: FindOptions, pages: List<Page>, done: (Results) -> Unit) {
        val stamp = ++generation
        pending.addAll(pages)
        val hits = mutableMapOf<Page, Hit>()
        var unavailable = 0
        fun complete(page: Page, result: GeckoSession.FinderResult?) {
            if (stamp != generation || !pending.remove(page)) return
            if (page.session?.isOpen == true) page.session.finder.clear()
            if (result == null || !page.available()) unavailable++
            else if (result.found) hits[page] = Hit(page, result.total)
            if (pending.isEmpty()) {
                timeout?.let(handler::removeCallbacks)
                timeout = null
                done(Results(term, chosen, pages.mapNotNull(hits::get), unavailable))
            }
        }
        timeout = Runnable { pending.toList().forEach { complete(it, null) } }
            .also { handler.postDelayed(it, 4_000L) }
        for (page in pages) {
            val finder = checkNotNull(page.session).finder
            finder.clear()
            finder.displayFlags = 0
            finder.find(term, GeckoSession.FINDER_FIND_FORWARD or chosen.finderFlags)
                .accept({ complete(page, it) }, { complete(page, null) })
        }
    }

    /** Each page's text, matched one page at a time on [worker]; a page slower than its share of time is skipped. */
    @android.annotation.SuppressLint("UnsafeOptInUsageError")    // the engine's extraction, where the page script can't run
    private fun runPatternSearch(term: String, chosen: FindOptions, pattern: FindPattern, pages: List<Page>, done: (Results) -> Unit) {
        val stamp = ++generation
        pending.addAll(pages)
        val hits = mutableMapOf<Page, Hit>()
        var unavailable = 0
        fun complete(page: Page, hit: Hit?, searched: Boolean) {
            if (stamp != generation || !pending.remove(page)) return
            if (!searched || !page.available()) unavailable++
            else if (hit != null) hits[page] = hit
            if (pending.isEmpty()) {
                timeout?.let(handler::removeCallbacks)
                timeout = null
                done(Results(term, chosen, pages.mapNotNull(hits::get), unavailable))
            }
        }
        timeout = Runnable { pending.toList().forEach { complete(it, null, searched = false) } }
            .also { handler.postDelayed(it, 10_000L) }
        fun match(page: Page, text: String?) {
            if (stamp != generation || page !in pending) return
            if (text == null) { complete(page, null, searched = false); return }
            worker.execute {
                val found = if (stamp != generation) null
                    else pattern.findAll(text, MAX_MATCHES, System.nanoTime() + 3_000_000_000L)
                handler.post {
                    when {
                        found == null -> complete(page, null, searched = false)
                        found.isEmpty() -> complete(page, null, searched = true)
                        else -> complete(page, Hit(page, found.size, text.substring(found[0].first, found[0].last + 1)), searched = true)
                    }
                }
            }
        }
        for (page in pages) {
            val session = checkNotNull(page.session)
            ports.ask(session, "text", 4_000) { answer ->
                if (!page.available()) { complete(page, null, searched = false); return@ask }
                val text = answer?.takeIf { PagePorts.from(it, page.address) }?.optString("text")
                if (text != null) match(page, text)
                else session.sessionPageExtractor.getPageContent(ContentParams(false, true))
                    .accept({ match(page, it) }, { match(page, null) })
            }
        }
    }

    private fun cancelSearch() {
        generation++
        timeout?.let(handler::removeCallbacks)
        timeout = null
        for (page in pending) if (page.session?.isOpen == true) page.session.finder.clear()
        pending.clear()
    }

    fun dismiss() {
        dialog?.dismiss()
        cancelSearch()
    }

    private companion object {
        const val MAX_MATCHES = 1000
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = Ui.dp(activity, value)
    private fun note(value: String) = TextView(activity).apply {
        text = value
        textSize = 14f
        setTextColor(Ui.GREY)
        setPadding(0, dp(5), 0, dp(5))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
}
