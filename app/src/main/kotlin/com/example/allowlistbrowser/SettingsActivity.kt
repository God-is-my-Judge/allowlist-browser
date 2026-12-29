package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import com.example.allowlistbrowser.Allowlist.Entry
import org.mozilla.geckoview.StorageController
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import kotlin.concurrent.thread

/**
 * One Settings overview and a screen for each section. Everyday sections (the lists, asking for
 * a site, the browser's look, saved copies) are open to anyone; changing an access rule needs
 * the PIN. Admin gathers the PIN-only sections: Browser mode, Requests, Time groups, Site rules
 * and the PIN itself. The PIN unlocks editing across the sections until the browser returns to
 * the foreground or you switch apps.
 *
 * Every change is saved at once. The browser takes it when you go back to it, restarting
 * itself when the engine must be allowed a new host (it reads its connection rules only at start).
 *
 * Public pages stay in place while the app is in the background. Admin locks as soon as Settings is hidden.
 * Screenshots and the recent-apps preview are blocked while it's open (phone builds).
 */
class SettingsActivity : Activity() {

    internal enum class Screen(val label: String, val admin: Boolean = false) {
        HOME("Settings"), ALLOWLIST("Allowlist"), BLOCK_LIST("Block list"), ASK("Ask for a site"),
        BROWSER("Browser"), COPIES("Backup"), ADMIN("Admin"),
        MODE("Browser mode", admin = true), REQUESTS("Requests", admin = true), GROUPS("Time groups", admin = true),
        RULES("Site rules", admin = true), PIN("PIN", admin = true),
        ABOUT("About and licences"), HISTORY("History"), DOWNLOADS("Downloads"),
        REVIEW("Since last Admin login"), ALLOW("Allow with PIN");

        val isAdminPage get() = this == ADMIN || this == REVIEW || this == ALLOW || admin
        val hasAdminControls get() = when (this) {
            ABOUT, BROWSER, HISTORY -> false
            else -> true
        }
    }

    private lateinit var store: Store
    private lateinit var scroll: ScrollView
    private lateinit var backBar: TextView     // "‹ Settings", pinned above the scrolling page
    private lateinit var backLine: View        // under it, once the page has scrolled
    private lateinit var done: View
    private val licenceReader by lazy {
        EngineLicences.Reader(this, ::openBrowserLink) { pickFile(SAVE_ENGINE_NOTICES) }
    }
    private val adminDialogs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Dialog, Boolean>())
    private var drawing = false
    private var unlocked = false
    private var checkingPin = false
    private val approval by lazy { ApprovalCodes(this) }
    private var setupSecret: ByteArray? = null
    // The private browser activity may also request a single PIN-protected list change.
    private val entryScreen by lazy {
        when (intent.getStringExtra(ENTRY_SCREEN)) {
            Screen.ALLOW.name -> Screen.ALLOW
            Screen.HISTORY.name -> Screen.HISTORY
            Screen.DOWNLOADS.name -> Screen.DOWNLOADS
            else -> Screen.HOME
        }
    }
    private var screen = Screen.HOME
    private var browserPage: BrowserPage? = null
    private var browserScroll = 0
    private var showBlockedAddresses = false
    private var pinReturn = Screen.HOME
    private var backupParent = Screen.HOME
    private var choosingPin = false
    private var downloadToExport: DownloadFiles.Item? = null

    // Short notes kept across redraws: under the PIN, in the list, under "Ask".
    private var pinNote = ""
    private var listNote = ""
    private var listNoteIsProblem = false
    private var askNote = ""
    private var askNoteIsProblem = false
    private var saveNote = ""
    private var verseNote = ""

    // A copy picked while locked (Android can rebuild Settings behind the file picker, which
    // locks it): held here until the PIN is entered, then loaded. Never saved with the screen.
    private var heldImport: ListFile.Contents? = null
    // Downloads were switched on while locked: the PIN prompt says so, and the PIN turns them on
    // without unlocking Admin.
    private var downloadsAfterUnlock = false

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.useTheme(this)
        super.onCreate(savedInstanceState)
        // No screenshots or recent-apps preview of the PIN and list (test builds allow them).
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        BrowserClock.initialize(this)
        store = Store(filesDir)
        if (!BuildConfig.WAIT_ON_FRESH_INSTALL) {
            // Don't introduce features that this installation was already using before these readings existed.
            val seen = store.notices()
            if ("admin-readings-initialized" !in seen) {
                val existing = store.list() ?: Settings.starter
                val now = System.currentTimeMillis()
                Reminders.Reading.entries.filter { it.applies(existing) }.forEach { store.noticeShown(it.key, now) }
                store.noticeShown("admin-readings-initialized", now)
            }
        }
        // Keep authorization only for an in-process rebuild, never from saved activity state.
        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? EditingSession
        unlocked = retained?.unlocked == true
        heldImport = retained?.pendingImport
        screen = savedInstanceState?.let { Screen.entries.getOrNull(it.getInt("screen", 0)) } ?: entryScreen
        browserPage = BrowserPage.entries.firstOrNull { it.name == savedInstanceState?.getString("browser-page") }
        browserScroll = savedInstanceState?.getInt("browser-scroll") ?: 0
        pinReturn = Screen.entries.getOrNull(savedInstanceState?.getInt("pin-return", 0) ?: 0) ?: Screen.HOME
        backupParent = Screen.entries.getOrNull(savedInstanceState?.getInt("backup-parent", 0) ?: 0) ?: Screen.HOME
        // Only an in-process rotation can retain an editing session. Android can save state
        // before onStop, so check the saved destination again on a fresh process.
        val restorePage = !screen.isAdminPage || retained != null
        if (!restorePage) { screen = entryScreen; pinReturn = Screen.HOME }
        if (savedInstanceState == null) {
            // A restriction that cannot be changed by adding an entry needs a full PIN sign-in.
            val review = when (intent.getStringExtra(ENTRY_SCREEN)) {
                Screen.BLOCK_LIST.name -> Screen.BLOCK_LIST
                Screen.GROUPS.name -> Screen.GROUPS
                Screen.RULES.name -> Screen.RULES
                else -> null
            }
            if (review != null) {
                pinReturn = review
                screen = Screen.ADMIN
            }
        }
        searchVisit = retained?.search?.takeIf { it.result != null }
        downloadsAfterUnlock = restorePage && savedInstanceState?.getBoolean("downloads-after-unlock") == true
        savedInstanceState?.getString("download-to-export")?.let { id ->
            downloadToExport = DownloadFiles(filesDir).items().firstOrNull { it.folder.name == id }
        }
        scroll = ScrollView(this).apply { isFillViewport = true }
        // The way back stays at the top of every screen below Settings, on its own shelf,
        // with a line under it once the page scrolls beneath.
        backBar = TextView(this).apply {
            textSize = 16f
            setTextColor(Ui.BLUE)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(52)
            isFocusable = true
            setPadding(dp(20), dp(4), dp(20), 0)
            setBackgroundColor(Ui.PAPER)
            setOnClickListener { goBack() }
        }
        backLine = View(this).apply { setBackgroundColor(Ui.LINE); visibility = View.INVISIBLE }
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            backLine.visibility = if (y > 0 && backBar.visibility == View.VISIBLE) View.VISIBLE else View.INVISIBLE
        }
        done = Ui.button(this, if (screen == Screen.ALLOW) "Cancel" else "Done", strong = true) { finish() }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(backBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(backLine, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(done, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(dp(20), dp(6), dp(20), dp(10))
            })
        }
        // The bars and the keyboard pad an outer frame, so the scrolling part gets shorter when
        // the keyboard opens and scrolls the field being typed in back into view.
        val frame = FrameLayout(this).apply { addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        if (Build.VERSION.SDK_INT >= 30) {
            frame.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        setContentView(frame)
        Ui.dressWindow(this)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
        draw()
        if (unlocked) scroll.post { showGeneralAccessReading() }
        if (restorePage) savedInstanceState?.getInt("scroll")?.let { y -> scroll.post { scroll.scrollTo(0, y) } }
        retained?.search?.takeIf { it.result == null }?.let { searchSettings(it) }
        if (screen == Screen.ABOUT) savedInstanceState?.getBundle("licence-reader")?.let { licenceReader.show(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
        outState.putString("browser-page", browserPage?.name)
        outState.putInt("browser-scroll", browserScroll)
        outState.putInt("pin-return", pinReturn.ordinal)
        outState.putInt("backup-parent", backupParent.ordinal)
        outState.putBoolean("downloads-after-unlock", downloadsAfterUnlock)
        outState.putInt("scroll", scroll.scrollY)
        if (screen == Screen.ABOUT) licenceReader.saveState()?.let { outState.putBundle("licence-reader", it) }
        downloadToExport?.let { outState.putString("download-to-export", it.folder.name) }
    }

    private data class EditingSession(
        val unlocked: Boolean, val pendingImport: ListFile.Contents?, val search: SettingsSearch?,
    )

    @Deprecated("Retain authorization only across an in-process activity recreation")
    override fun onRetainNonConfigurationInstance(): Any =
        EditingSession(unlocked, heldImport, activeSearch?.position() ?: searchVisit)

    // Track dialogs whose actions depend on this PIN session, including nested editors.
    private fun settingsDialog() = object : AlertDialog.Builder(this) {
        override fun create(): AlertDialog = super.create().also {
            if (unlocked && screen.hasAdminControls) adminDialogs.add(it)
        }
    }

    private fun closeAdminDialogs() {
        for (dialog in adminDialogs.toList()) {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
        adminDialogs.clear()
        showingReading = false
    }

    override fun onStop() {
        super.onStop()
        zoneFinder.cancel()
        requestedTravel = null
        setupSecret?.fill(0)
        setupSecret = null
        endEditingSession()
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT < 29 && isInMultiWindowMode) endEditingSession()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        if (Build.VERSION.SDK_INT >= 29) super.onTopResumedActivityChanged(isTopResumedActivity)
        // In split screen, both apps can remain resumed when the user moves to the other pane.
        if (!isTopResumedActivity && isInMultiWindowMode) endEditingSession()
    }

    private fun endEditingSession() {
        if (isChangingConfigurations || isFinishing) return
        setupSecret?.fill(0)
        setupSecret = null
        if (screen == Screen.ALLOW) { finish(); return }
        val goHome = screen.isAdminPage || choosingPin
        val refresh = goHome || (unlocked && screen.hasAdminControls) || showBlockedAddresses
        showBlockedAddresses = false
        unlocked = false
        choosingPin = false
        pinReturn = Screen.HOME
        pinNote = ""
        heldImport = null
        downloadsAfterUnlock = false
        closeAdminDialogs()
        if (refresh) activeSearch?.list?.invalidateViews()
        if (goHome) {
            searchVisit = null
            openScreen(entryScreen)
        } else if (refresh) draw()
    }

    override fun onDestroy() {
        activeSearch?.dialog?.dismiss()
        closeAdminDialogs()
        if (screen == Screen.ABOUT) licenceReader.close()
        super.onDestroy()
    }

    // ---- the page -------------------------------------------------------------------------

    private fun goBack() {
        // Leaving the PIN prompt without the PIN drops a copy waiting to load.
        if (screen == Screen.ADMIN && !unlocked && !choosingPin) {
            heldImport = null
            downloadsAfterUnlock = false
        }
        when {
            choosingPin -> { choosingPin = false; draw(resetScroll = true) }
            backToSearch() -> {
                val position = checkNotNull(searchVisit)
                searchVisit = null
                pinReturn = Screen.HOME
                openScreen(Screen.HOME)
                searchSettings(position)
            }
            screen == Screen.BROWSER && browserPage != null -> {
                openScreen(Screen.BROWSER)
                scroll.post { scroll.scrollTo(0, browserScroll) }
            }
            screen == entryScreen -> finish()
            screen.admin || screen == Screen.REVIEW -> openScreen(Screen.ADMIN)
            screen == Screen.ASK -> openScreen(Screen.ALLOWLIST)
            screen == Screen.COPIES -> openScreen(backupParent)
            // Asked for the PIN from another section and went back without it: return there.
            screen == Screen.ADMIN && !unlocked && pinReturn != Screen.HOME -> {
                val to = if (pinReturn.admin) Screen.HOME else pinReturn
                pinReturn = Screen.HOME
                openScreen(to)
            }
            screen != Screen.HOME -> openScreen(Screen.HOME)
            else -> finish()
        }
    }

    // Android 13 and newer use the OnBackInvokedDispatcher registered above.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Legacy Back callback for Android 12 and older")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < 33) goBack() else super.onBackPressed()
    }

    private fun openScreen(next: Screen, page: BrowserPage? = null) {
        showBlockedAddresses = false
        browserPage = page
        if (next == Screen.COPIES && (screen == Screen.ALLOWLIST || screen == Screen.BLOCK_LIST)) {
            backupParent = screen
        }
        screen = next
        listNote = ""
        draw(resetScroll = true)
    }

    private val catalog by lazy { settingsIndex(MainActivity.safeBrowsingAvailable, TAB_PREVIEWS_AVAILABLE) }
    private var searchVisit: SettingsSearch? = null
    private var activeSearch: SearchDialog? = null
    private fun backToSearch() = searchVisit?.returnsFrom(screen, pinReturn, unlocked) == true

    private class SearchDialog(val dialog: AlertDialog, val input: EditText, val list: ListView) {
        fun position(result: SettingLink? = null) = SettingsSearch(
            input.text.toString(), input.selectionStart.coerceAtLeast(0), input.selectionEnd.coerceAtLeast(0),
            list.firstVisiblePosition.coerceAtLeast(0), list.getChildAt(0)?.top ?: 0, result,
        )
    }

    private fun searchSettings(position: SettingsSearch = SettingsSearch()) {
        if (activeSearch != null) return
        searchVisit = null
        val input = EditText(this).apply {
            hint = "Search settings"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setTextColor(Ui.INK)
            setHintTextColor(Ui.GREY)
            setText(position.query)
            setSelection(position.start, position.end)
        }
        var matches = catalog.matching(position.query)
        val results = object : BaseAdapter() {
            override fun getCount() = matches.size
            override fun getItem(index: Int) = matches[index]
            override fun getItemId(index: Int) = index.toLong()
            override fun getView(index: Int, old: View?, parent: ViewGroup): View {
                val item = matches[index]
                val path = listOfNotNull(item.screen.label, item.page?.label?.takeUnless { it == item.name },
                    "PIN required".takeIf { item.screen.admin && !unlocked },
                    item.hint.takeIf(String::isNotEmpty)).joinToString(" · ")
                return (old as? Destination ?: Destination()).apply {
                    // The dialog may have measured a recycled row before the list reached its final width.
                    minimumWidth = parent.width
                    bind(item.name, path)
                    forceLayout()
                }
            }
        }
        val noMatches = empty("No matching settings.")
        val list = ListView(this).apply {
            divider = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            dividerHeight = dp(8)
            emptyView = noMatches
            adapter = results
        }
        val dialog = settingsDialog().setView(column().apply {
            setPadding(dp(16), dp(12), dp(16), 0)
            addView(input)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(noMatches, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }).setNegativeButton("Cancel", null).create()
        val search = SearchDialog(dialog, input, list)
        activeSearch = search
        dialog.setOnDismissListener { if (activeSearch === search) activeSearch = null }
        list.setOnItemClickListener { _, _, index, _ ->
            val item = results.getItem(index)
            searchVisit = search.position(item)
            activeSearch = null
            dialog.dismiss()
            if (item.screen == Screen.ADMIN) pinReturn = Screen.HOME
            openScreen(item.screen, item.page)
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                matches = catalog.matching(s.toString())
                results.notifyDataSetChanged()
                list.setSelection(0)
            }
        })
        input.requestFocus()
        dialog.window?.setSoftInputMode(if (position.result == null) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            else WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show()
        list.setSelectionFromTop(position.first, position.offset)
    }

    private fun findControl(view: View, anchor: String): View? {
        if (view is TextView && view.text.startsWith(anchor, ignoreCase = true)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount)
            findControl(view.getChildAt(i), anchor)?.let { return it }
        return null
    }

    /** Builds the selected screen from what's saved and keeps its scroll position on edits. */
    private fun draw(resetScroll: Boolean = false) {
        drawing = true
        val y = if (resetScroll) 0 else scroll.scrollY
        val list = store.list()
        val saved = list ?: Settings.starter
        // Don't make a fallback time request just to view ordinary browser preferences.
        val needsTime = saved.hasSchedules() || screen == Screen.GROUPS || screen == Screen.PIN ||
            screen == Screen.ALLOWLIST || screen == Screen.BLOCK_LIST || screen == Screen.ASK && approval.enabled
        if (needsTime && ScheduleTime.read() == null) BrowserClock.ensure(this) {
            if (!isFinishing && !isDestroyed && ScheduleTime.read() != null && screen == Screen.GROUPS) {
                scroll.post { if (!isFinishing && !isDestroyed && screen == Screen.GROUPS) draw() }
            }
        }
        val views = mutableListOf<View>()
        // An Admin section is shown only after the PIN; until then the PIN is asked for in its place.
        if (screen.admin && !unlocked) {
            pinReturn = screen
            screen = Screen.ADMIN
        }
        val fromSearch = backToSearch()
        backBar.visibility = if ((screen != Screen.HOME && screen != entryScreen) || fromSearch) View.VISIBLE else View.GONE
        if (backBar.visibility == View.VISIBLE) backBar.apply {
            val (label, description) = when {
                fromSearch -> R.string.search_back to R.string.search_back_description
                screen == Screen.ADMIN && pinReturn == Screen.DOWNLOADS ->
                    R.string.downloads_back to R.string.downloads_back_description
                screen == Screen.BROWSER && browserPage != null -> R.string.browser_back to R.string.browser_back_description
                screen.admin || screen == Screen.REVIEW -> R.string.admin_back to R.string.admin_back_description
                screen == Screen.ASK || (screen == Screen.COPIES && backupParent == Screen.ALLOWLIST) ->
                    R.string.allowlist_back to R.string.allowlist_back_description
                screen == Screen.COPIES && backupParent == Screen.BLOCK_LIST ->
                    R.string.block_list_back to R.string.block_list_back_description
                else -> R.string.settings_back to R.string.settings_back_description
            }
            setText(label)
            contentDescription = getString(description)
        }
        views += if (screen != Screen.HOME) title(browserPage?.label ?: screen.label) else LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title(screen.label), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Ui.iconButton(this@SettingsActivity, R.drawable.ic_find, "Search settings") {
                if (fromSearch) goBack() else searchSettings()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        if (listNote.isNotEmpty()) views += text(listNote, 15f).apply {
            setTextColor(if (listNoteIsProblem) Ui.RED else Ui.GREY)
        }
        views += when (screen) {
            Screen.HOME -> overview(saved)
            Screen.ALLOWLIST -> listSection(saved)
            Screen.BLOCK_LIST -> blockListSection(saved)
            Screen.ASK -> suggestSection(list)
            Screen.BROWSER -> browserPage?.let(::browserDetails) ?: browserDirectory()
            Screen.COPIES -> savedListsSection()
            Screen.ABOUT -> aboutSection()
            Screen.ADMIN -> if (unlocked) adminSection(saved) else lockedSection()
            Screen.ALLOW -> {
                val action = QuickAllow.decode(intent.getStringExtra(ALLOW_ENTRY))?.let(saved::quickAllow)
                if (action == null) empty("The entry or its rules have changed. Check the address again.")
                else lockedSection(action)
            }
            Screen.MODE -> modeSection(saved)
            Screen.REQUESTS -> requestsSection(list)
            Screen.GROUPS -> timeGroupsSection(saved)
            Screen.RULES -> rulesSection(saved)
            Screen.PIN -> pinSection()
            Screen.HISTORY -> historySection()
            Screen.DOWNLOADS -> downloadsSection()
            Screen.REVIEW -> reviewPage(saved)
        }
        if (screen == Screen.HOME) views += settingsVerse()
        if (screen == Screen.BLOCK_LIST) views += settingsVerse(Verse("John 15:9", "Remain in my love."))
        show(*views.toTypedArray(), top = false)
        val target = searchVisit?.result?.takeIf { resetScroll && it.screen == screen }
        scroll.post {
            val match = target?.takeIf { it.screen == screen }?.let { findControl(scroll, it.anchor) }
            if (match == null) scroll.scrollTo(0, y) else {
                val bounds = android.graphics.Rect()
                match.getDrawingRect(bounds)
                scroll.offsetDescendantRectToMyCoords(match, bounds)
                scroll.scrollTo(0, if (bounds.top < dp(96)) 0 else bounds.top - dp(16))
                match.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
            }
            backLine.visibility = if (scroll.scrollY > 0 && backBar.visibility == View.VISIBLE) View.VISIBLE else View.INVISIBLE
        }
        drawing = false
    }

    private fun section(vararg rows: View) = column().apply {
        background = Ui.rounded(context, Ui.SAND, radius = 16, stroke = Ui.LINE.takeIf { Ui.black })
        rows.forEachIndexed { index, row ->
            if (index > 0) addView(View(context).apply { setBackgroundColor(Ui.LINE) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(48) })
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun actionRow(icon: Int, label: String, detail: String, action: () -> Unit) = Destination(icon).apply {
        bind(label, detail)
        isFocusable = true
        setOnClickListener { action() }
    }

    /** The two everyday lists and their Admin controls share one access panel. */
    private fun overview(s: Settings) = column().apply {
        fun link(to: Screen, icon: Int, detail: String) = actionRow(icon, to.label, detail) {
            if (to == Screen.ADMIN) pinReturn = Screen.HOME
            openScreen(to)
        }
        addView(section(link(Screen.BROWSER, R.drawable.ic_tune, "Appearance, tabs, privacy, video and verses")))
        val status = text(accessStatus(s), 14f).apply { setTextColor(Ui.GREY) }
        val access = heading("Access").apply { setPadding(0, 0, dp(10), 0) }
        addView(Ui.endOfLine(this@SettingsActivity, access, status, maxEndFraction = .68f),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(18); bottomMargin = dp(8) })
        val lock = when {
            unlocked -> "Unlocked"
            store.pin() == null -> "Choose a PIN"
            else -> "Locked"
        }
        val pending = store.requests().size
        val requests = if (pending == 0) "Site requests" else count(pending, "request waiting", "requests waiting")
        val paused = s.timeGroups.count { it.pause != null }
        val temporary = s.temporaryBlocks()
        val blocks = count(s.blockedEntries().size + temporary.size, "entry", "entries")
        val blockDetail = when {
            paused > 0 -> "$blocks · " + count(paused, "paused group", "paused groups")
            s.hours.isNotEmpty() || s.generalAccessGroup != null -> "$blocks · Block sites or pause a group"
            else -> "$blocks · Block sites and pages"
        }
        addView(section(
            link(Screen.ALLOWLIST, R.drawable.ic_allow, count(s.allowedEntries().size, "entry", "entries") + " · " + requests),
            link(Screen.BLOCK_LIST, R.drawable.ic_block, blockDetail),
            link(Screen.ADMIN, R.drawable.ic_lock, "$lock · Browser mode, time groups and rules"),
        ))
        (temporary.values + s.timeGroups.mapNotNull { it.pause?.until }).minOrNull()?.let { refreshAt(it) }
        s.group(s.generalAccessGroup)?.let {
            addView(pauseControls(it, ::finish), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        waitingBox()?.let {
            addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        addView(link(Screen.ABOUT, R.drawable.ic_info, if (BuildConfig.WAIT_ON_FRESH_INSTALL)
            "Introduction, privacy and open-source licences" else "Information, privacy and open-source licences"),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    /** The list the browser is using now: during the first 48 hours, the starting list with any blocks. */
    private fun activeList() = store.settingsAt(waitingClock()) ?: Settings.starter.withPendingBlocks(store.pending())

    private fun currentPolicy(): Policy = activeList().let { it.policy(store.generalAccessPause(), limits = store.dailyLimits(it)) }

    private fun historySection() = column().apply {
        val prefs = Ui.prefs(this@SettingsActivity)
        val savedHistory = prefs.getBoolean("save-history", false)
        addView(switch("Save browsing history", savedHistory) {
            prefs.edit().putBoolean("save-history", it).apply()
            draw()
        })
        val saved = store.history()
        val policy = currentPolicy()
        val visible = saved.filter { policy.allowsPage(it.url) }
        val recentTabs = RecentTabs.forBrowser(store)
        if (saved.isNotEmpty() || recentTabs.hasRecent || recentTabs.quickUndo != null) {
            addView(Ui.button(this@SettingsActivity, "Clear history") {
                settingsDialog().setTitle("Clear browsing history?")
                    .setMessage("This also clears recently closed tabs and tab preview images.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
                        SavedPreviews.clear(this@SettingsActivity)
                        store.clearHistory()
                        recentTabs.clear()
                        draw()
                    }.show()
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(8) })
        }
        if (visible.isEmpty()) addView(empty(if (savedHistory) "No available pages in history yet." else "History is off."))
        for (entry in visible) addView(destination(entry.title, AddressText.tabPreview(entry.url)) {
            setResult(OPEN_HISTORY_PAGE, Intent().setData(Uri.parse(entry.url)))
            finish()
        })
    }

    private fun downloadsSection() = column().apply {
        val enabled = store.webDownloadsEnabled()
        val entries = DownloadFiles(filesDir).items()
        addView(switch(DOWNLOADS_SWITCH, enabled, ::setDownloads))
        addView(text(when {
            enabled -> DOWNLOADS_NOTE
            unlocked -> "Downloads are off."
            else -> "Downloads are off. Turning them back on needs the PIN."
        }, 14f).apply { setTextColor(Ui.GREY); setPadding(0, 0, 0, dp(12)) })
        if (entries.isEmpty() && enabled) addView(empty("No downloads yet."))
        val policy = currentPolicy()
        for (item in entries) {
            val canExport = enabled && policy.allowsDownload(item.url)
            val size = android.text.format.Formatter.formatFileSize(this@SettingsActivity, item.file.length())
            val detail = if (canExport) size else "$size · Export unavailable under current rules"
            addView(destination(item.name, detail) {
                val dialog = settingsDialog().setTitle(item.name)
                    .setNegativeButton("Close", null).setNeutralButton("Delete") { _, _ ->
                        if (!item.folder.deleteRecursively()) toast("Couldn’t delete this download.")
                        draw()
                    }
                if (canExport) dialog.setPositiveButton("Save a copy") { _, _ -> chooseDownloadDestination(item) }
                dialog.show()
            })
        }
    }

    /**
     * Anyone can turn downloads off, once they've confirmed, since undoing it needs the PIN. Turning
     * them on while locked asks for the PIN, saying what it's for, then turns them on and comes back.
     */
    private fun setDownloads(on: Boolean) {
        fun save(value: Boolean) {
            if (runCatching { store.setWebDownloadsEnabled(value) }.isFailure) toast("Couldn’t save the change.")
            else if (!value) MainActivity.settingsSaved()
            draw()
        }
        when {
            on && !unlocked -> { downloadsAfterUnlock = true; pinReturn = screen; openScreen(Screen.ADMIN) }
            on || unlocked -> save(on)
            else -> {
                var off = false
                settingsDialog().setTitle("Turn off downloads?")
                    .setMessage("Turning them back on needs the PIN. Files already here stay until you delete them.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Turn off") { _, _ -> off = true }
                    .setOnDismissListener { if (off) save(false) else draw() }
                    .show()
            }
        }
    }

    private fun chooseDownloadDestination(item: DownloadFiles.Item) {
        if (!store.webDownloadsEnabled() || !currentPolicy().allowsDownload(item.url)) return
        downloadToExport = item
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT).setType(item.mime)
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, item.name)
        try {
            @Suppress("DEPRECATION") startActivityForResult(pick, SAVE_DOWNLOAD)
        } catch (_: android.content.ActivityNotFoundException) {
            downloadToExport = null
            toast("This phone has no file picker.")
        }
    }

    private fun exportDownload(item: DownloadFiles.Item, uri: Uri) {
        if (!store.webDownloadsEnabled() || !currentPolicy().allowsDownload(item.url)) {
            toast("This download is unavailable under the current rules.")
            return
        }
        thread {
            val saved = runCatching {
                item.file.inputStream().use { input ->
                    val output = contentResolver.openOutputStream(uri, "w") ?: throw IOException("Destination unavailable")
                    output.use { input.copyTo(it) }
                }
            }.isSuccess
            runOnUiThread { toast(if (saved) "Copy saved." else "Couldn’t save the copy.") }
        }
    }

    private fun aboutSection() = column().apply {
        addView(Ui.button(this@SettingsActivity, if (BuildConfig.WAIT_ON_FRESH_INSTALL) "Introduction" else "Information") {
            val list = store.list() ?: Settings.starter
            val counter = store.tick(waitingClock())
            Reminders.browse(this@SettingsActivity, list, ::openBrowserLink,
                withWait = BuildConfig.WAIT_ON_FRESH_INSTALL || counter != null, afterReset = counter?.afterReset == true,
                safeBrowsing = MainActivity.safeBrowsingOn(this@SettingsActivity, list.generalAccessGroup != null)) {
                Reminders.hoursLabel(this@SettingsActivity, it)
            }
        })
        if (!BuildConfig.WAIT_ON_FRESH_INSTALL) addView(text("Two opening pages, plus readings when general access is first enabled and time groups are first offered.", 14f).apply {
            setTextColor(Ui.GREY)
        })
        addView(Ui.button(this@SettingsActivity, "Licence for this app", onClick = ::showAppLicence),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        addView(Ui.button(this@SettingsActivity, "Engine licences") {
            licenceReader.show()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        addView(Ui.button(this@SettingsActivity, "Privacy policy", onClick = ::showPrivacyPolicy),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        // Which build this is, for checking the signer or for an email about a problem; shown once copied.
        val details = text("", 14f).apply { setTextColor(Ui.GREY); setTextIsSelectable(true); visibility = View.GONE; setPadding(0, dp(8), 0, 0) }
        addView(Ui.button(this@SettingsActivity, "Copy build details") {
            val t = buildDetails()
            getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Build details", t))
            details.text = "Copied:\n$t"
            details.visibility = View.VISIBLE
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        addView(details)
        addView(Ui.button(this@SettingsActivity, "Copy bug report details") {
            val report = buildDetails(brief = true) +
                "\nLast crash · " + lastCrash()
            getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Bug report", report))
            details.text = report
            details.visibility = View.VISIBLE
            toast("Bug report details copied.")
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        // Safe Browsing is described as this build has it: only a build with the makers' key offers it.
        val safeBrowsing = if (MainActivity.safeBrowsingAvailable) "Google Safe Browsing has a switch for each browser " +
            "mode (Settings › Browser › Privacy): off by default with Allowlist only, on with general access. When it's on, the browser " +
            "downloads Google's lists, and sends Google a short hash prefix only when an address matches."
            else "This version doesn't include Google Safe Browsing, so it never contacts Google for it."
        val about = assets.open("notices/about.txt").bufferedReader().use { it.readText() }
            .replace("{safe-browsing}", safeBrowsing).replace("{now}", privacyNow())
        // "## " starts a section heading; blank lines separate paragraphs.
        for (paragraph in about.trim().split(Regex("\n\\s*\n"))) {
            val t = paragraph.trim()
            if (t.startsWith("## ")) addView(heading(t.removePrefix("## ")).apply { setPadding(0, dp(18), 0, 0) })
            else addView(text(Ui.linked(t, ::openBrowserLink), 15f).apply {
                movementMethod = android.text.method.LinkMovementMethod.getInstance()
                setPadding(0, dp(8), 0, 0)
                if (t.startsWith("On this phone now")) setTextColor(Ui.GREY)
            })
        }
    }

    /**
     * This copy of the browser: version, edition, signing certificate (to compare with the one
     * published), engine, Android, and where it was installed from. Nothing about browsing.
     */
    private fun buildDetails(brief: Boolean = false): String {
        val pm = packageManager
        val info = pm.getPackageInfo(packageName,
            if (android.os.Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            else @Suppress("DEPRECATION") android.content.pm.PackageManager.GET_SIGNATURES)
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        val signers = (if (android.os.Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else @Suppress("DEPRECATION") info.signatures).orEmpty()
        val certificate = signers.joinToString(", ") { s ->
            java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }.ifEmpty { "?" }
        val installer = try {
            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(packageName).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(packageName)
        } catch (_: Exception) { null }
        val from = when {
            installer == null -> "not recorded"
            installer == "com.android.vending" -> "Google Play"
            installer.startsWith("dev.imranr.obtainium") -> "Obtainium"
            else -> installer
        }
        val abi = if (android.os.Process.is64Bit()) android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull() else android.os.Build.SUPPORTED_32_BIT_ABIS.firstOrNull()
        return listOfNotNull(
            "Allowlist Browser ${info.versionName} ($code), ${if (BuildConfig.WAIT_ON_FRESH_INSTALL) "personal" else "public"} edition",
            if (brief) null else "Signing certificate SHA-256: $certificate",
            "Engine: GeckoView ${org.mozilla.geckoview.BuildConfig.GRE_MILESTONE} (${org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID})",
            "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${abi ?: "?"}",
            if (brief) null else "Installed from: $from",
        ).joinToString("\n")
    }

    /** The privacy settings as they are now, in one line (the policy itself is the same for everyone). */
    private fun lastCrash(): String {
        val pageCrash = Ui.prefs(this).getLong("page-crash-at", 0L)
        if (Build.VERSION.SDK_INT >= 30) {
            val exit = runCatching {
                getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(packageName, 0, 32)
                    .firstOrNull { it.timestamp > pageCrash && it.reason in setOf(
                        android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                        android.app.ApplicationExitInfo.REASON_ANR) }
            }.getOrNull()
            if (exit != null) return when (exit.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                android.app.ApplicationExitInfo.REASON_ANR -> "App stopped responding"
                else -> "App crash"
            }
        }
        return if (pageCrash > 0) "Web content process crash" else "No crash information available"
    }

    private fun privacyNow(): String {
        val prefs = Ui.prefs(this)
        fun onOff(on: Boolean) = if (on) "on" else "off"
        val search = AddressSearch.from(prefs.getString(AddressSearch.PREF, null))
        return "On this phone now: " + listOfNotNull(
            if (MainActivity.safeBrowsingAvailable)
                "Google Safe Browsing " + onOff(MainActivity.safeBrowsingOn(this, activeList().generalAccessGroup != null))
            else null,
            "history " + onOff(prefs.getBoolean("save-history", false)),
            "Secure DNS · " + SecureDns.from(prefs.getString(SecureDns.KEY, null)).label,
            "temporary site data " + onOff(prefs.getBoolean("private", false)),
            if (search == AddressSearch.OFF) "address bar search off" else "address bar search with ${search.label}",
        ).joinToString(", ") + "."
    }

    /**
     * The full privacy policy, the same page as the published one (privacy.html, bundled at build
     * time), readable offline. Its web links open in this browser; its email address is text.
     */
    /**
     * The GPL's Appropriate Legal Notices: the line naming the original, the additional terms and
     * the licence itself. Its hard-wrapped lines are joined so paragraphs fit the screen.
     */
    private fun showAppLicence() {
        val text = try {
            assets.open("notices/app-licence.txt").bufferedReader().use { it.readText() }
        } catch (e: IOException) { toast("The licence couldn't be opened."); return }
        settingsDialog()
            .setTitle("Licence for this app")
            .setView(ScrollView(this).apply {
                addView(text(AppLicence.reflow(text), 15f).apply {
                    setTextIsSelectable(true)
                    setPadding(dp(22), dp(8), dp(22), dp(12))
                })
            })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showPrivacyPolicy() {
        val html = try {
            assets.open("notices/privacy.html").bufferedReader().use { it.readText() }
        } catch (e: IOException) { toast("The privacy policy couldn't be opened."); return }
        // The dialog's title names it, so the page's own <h1> goes; blank lines between paragraphs and
        // headings, single lines between list items.
        val body = html.replace(Regex("(?s)<head>.*?</head>|<title>.*?</title>|<style>.*?</style>|<h1>.*?</h1>"), "")
        val page = android.text.SpannableStringBuilder(android.text.Html.fromHtml(body,
            android.text.Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST_ITEM or android.text.Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST))
        // Headings a little larger than the text, not half again; bullets with room after them.
        for (span in page.getSpans(0, page.length, android.text.style.RelativeSizeSpan::class.java)) {
            val start = page.getSpanStart(span); val end = page.getSpanEnd(span)
            page.removeSpan(span)
            page.setSpan(android.text.style.RelativeSizeSpan(1.2f), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (span in page.getSpans(0, page.length, android.text.style.BulletSpan::class.java)) {
            val start = page.getSpanStart(span); val end = page.getSpanEnd(span)
            page.removeSpan(span)
            page.setSpan(android.text.style.BulletSpan(dp(10), Ui.INK), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (span in page.getSpans(0, page.length, android.text.style.URLSpan::class.java)) {
            val start = page.getSpanStart(span); val end = page.getSpanEnd(span)
            page.removeSpan(span)
            val url = span.url
            if (url.startsWith("https://") || url.startsWith("http://")) page.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) = openBrowserLink(url)
            }, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        settingsDialog()
            .setTitle("Privacy policy")
            .setView(ScrollView(this).apply {
                addView(text(page.trim(), 15f).apply {
                    movementMethod = android.text.method.LinkMovementMethod.getInstance()
                    setPadding(dp(22), dp(8), dp(22), dp(12))
                })
            })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun openBrowserLink(url: String) {
        startActivity(MainActivity.webLinkIntent(this, Uri.parse(url)))
    }

    private fun settingsVerse(verse: Verse = Verse("Psalm 16:1", "Protect me, God, for I take refuge in you.")) = column().apply {
        setPadding(0, dp(16), 0, 0)
        addView(text(verse.text, 15f).apply { setTypeface(Typeface.SERIF, Typeface.ITALIC); setTextColor(Ui.GREY) })
        val ref = text("${verse.ref} (${verse.translation})", 13f).apply { setTextColor(Ui.GREY) }
        val notice = Ui.permissions(this@SettingsActivity, verse, ::openBrowserLink)
        if (notice == null) addView(ref)
        else {
            // "© Permissions" at the end of the reference line; the notice opens under it.
            addView(Ui.endOfLine(this@SettingsActivity, ref, notice.first))
            addView(notice.second.apply { setPadding(0, dp(2), 0, dp(8)) })
        }
    }

    private fun waitingCount(): String {
        val n = store.requests().size
        return if (n == 0) "None waiting" else "$n waiting for the PIN"
    }

    /** Admin, once unlocked: the sections that change what opens, and the PIN. */
    private fun adminSection(s: Settings) = column().apply {
        addView(text("Everything here changes what can open. Admin locks when you leave Settings or switch apps.", 15f))
        addView(destination(Screen.MODE, accessStatus(s)))
        addView(destination(Screen.REQUESTS, waitingCount()))
        addView(destination(Screen.GROUPS.label, count(s.timeGroups.size, "group", "groups")) {
            openScreen(Screen.GROUPS)
            offerGroupReading(s, "Add time group") { editGroup(s) }
        })
        addView(reviewButton(s))
        addView(destination(Screen.RULES, "Helper hosts, switches and CAPTCHA checks"))
        addView(destination(Screen.PIN, "Change PIN · Authenticator for site requests"))
        if (!BuildConfig.WAIT_ON_FRESH_INSTALL) addView(Ui.foldText(this@SettingsActivity, "Check your setup together",
            "Try an approved page and one meant to stay closed. Open a link from an app you use. " +
                "For a wider boundary, check both Wi-Fi and mobile data with the person who manages the device or network."))
        addView(Ui.button(this@SettingsActivity, "Lock") {
            unlocked = false
            pinReturn = Screen.HOME
            draw(resetScroll = true)
        })
    }

    private var showingReading = false

    private fun showGeneralAccessReading() {
        if (BuildConfig.WAIT_ON_FRESH_INSTALL || !unlocked || showingReading || isFinishing || isDestroyed) return
        val list = store.list() ?: return
        val reading = Reminders.Reading.GENERAL
        if (!reading.applies(list) || reading.key in store.notices()) return
        showingReading = true
        Reminders.show(this, listOf(reading.box), ::openBrowserLink) {
            store.noticeShown(reading.key, System.currentTimeMillis())
            showingReading = false
        }?.let(adminDialogs::add)
    }

    /** Offer the reading before the next scheduling step. Only an explicit continuation marks it read. */
    private fun offerGroupReading(s: Settings, next: String, cancel: () -> Unit = {}, proceed: () -> Unit): Boolean {
        val reading = Reminders.Reading.GROUP
        if (BuildConfig.WAIT_ON_FRESH_INSTALL || !unlocked || reading.applies(s) || reading.key in store.notices()) return false
        settingsDialog().setTitle(reading.box.title)
            .setView(Reminders.content(this, reading.box, ::openBrowserLink))
            .setPositiveButton(next) { _, _ ->
                if (unlocked && !isFinishing && !isDestroyed) {
                    store.noticeShown(reading.key, System.currentTimeMillis())
                    proceed()
                }
            }
            .setNegativeButton("Not now") { _, _ -> cancel() }
            .setOnCancelListener { cancel() }
            .show()
        return true
    }

    private fun showGroupDialog(s: Settings, dialog: AlertDialog, next: String, cancel: () -> Unit = {}) {
        if (!offerGroupReading(s, next, cancel, dialog::show)) dialog.show()
    }

    private fun count(n: Int, singular: String, plural: String) = "$n ${if (n == 1) singular else plural}"

    private fun destination(to: Screen, detail: String) = destination(to.label, detail) {
        if (to == Screen.ADMIN) pinReturn = Screen.HOME
        openScreen(to)
    }

    // The search list reuses these rows as it scrolls and the query changes.
    private inner class Destination(icon: Int? = null) : LinearLayout(this@SettingsActivity) {
        private val name = text("", 18f).apply { setTypeface(typeface, Typeface.BOLD) }
        private val note = text("", 13f).apply { setTextColor(Ui.GREY) }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            if (icon == null) background = Ui.rounded(context, Ui.SAND, stroke = Ui.LINE)
            else {
                background = Ui.rowPress(context)
                name.textSize = 16f
                addView(android.widget.ImageView(context).apply {
                    setImageResource(icon)
                    if (icon != R.drawable.ic_app) setColorFilter(Ui.BLUE)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
            }
            addView(column().apply { addView(name); addView(note) }, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = "›"
                textSize = 24f
                setTextColor(Ui.BLUE)
                setPadding(dp(8), 0, dp(4), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        }

        fun bind(label: String, detail: String) {
            name.text = label
            note.text = detail
            note.visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun destination(label: String, detail: String, action: () -> Unit): View = Destination().apply {
        bind(label, detail)
        isFocusable = true
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
    }

    private fun unlockButton(resume: Boolean = false) = listTool(if (resume) "Unlock to resume" else "Unlock to edit", R.drawable.ic_lock) {
        pinReturn = screen
        openScreen(Screen.ADMIN)
    }

    /** During the first 48 hours: when the list opens, the reasons it can take longer folded. Null after. */
    private fun waitingBox(): View? {
        val c = store.tick(waitingClock()) ?: return null
        return column().apply {
            setPadding(dp(14), dp(12), dp(14), dp(6))
            background = Ui.rounded(this@SettingsActivity, Ui.SAND, stroke = Ui.LINE)
            addView(text(if (c.afterReset) Reminders.RESET_TITLE else "The first ${Waiting.HOURS} hours", 17f).apply { setTypeface(typeface, Typeface.BOLD) })
            if (c.afterReset) addView(text(Reminders.RESET_HELP, 15f))
            addView(text("Until they're up, in ${Waiting.left(c.left)}, only the built-in starting list opens. The list " +
                "you set up here opens then.", 15f))
            addView(text(Reminders.LONGER_SHORT, 14f).apply { setTextColor(Ui.GREY); setPadding(0, dp(6), 0, 0) })
            addView(Ui.foldText(this@SettingsActivity, "Why it can take longer", Reminders.LONGER))
            addView(Ui.foldText(this@SettingsActivity, "Why there's a wait", Reminders.wait("If you decide in a hard " +
                "moment to get around the list, you get two days to think it over, pray about it, and talk to someone you trust.", afterReset = c.afterReset)))
        }
    }

    // ---- ALLOWLIST · PIN REQUIRED, locked -------------------------------------------------------

    private fun lockedSection(action: QuickAllow? = null): View {
        val box = column()
        if (action != null) {
            box.addView(heading(action.label))
            box.addView(text(action.scope, 16f))
            box.addView(text(action.description, 16f).apply { setPadding(0, dp(12), 0, dp(8)) })
            val helpers = Request.helpers(action.target)
            if (action.addsToList && helpers.isNotEmpty()) box.addView(optionNote(
                "Also allows resources from " + helpers.joinToString(", ") { Settings.show(it) } + "."))
            if (store.tick(waitingClock()) != null) box.addView(optionNote(
                "The initial wait still applies. Only the starting list can open during the wait."))
        }
        when {
            store.pinDamaged() -> box.addView(text("The saved PIN can't be read, so the list stays locked.", 15f))
            store.pin() == null -> {
                box.addView(text(PIN_SETUP_NOTE, 15f))
                box.addView(Ui.button(this, "Choose a PIN", strong = true) {
                    showChoosePin(firstTime = true) {
                        // The list shown is the one saved from now on.
                        if (store.list() == null) store.saveList(Settings.starter, waitingClock())
                        if (action != null) draw() else finishUnlock()
                    }
                })
            }
            else -> {
                val pin = pinField("PIN")
                val status = text(pinNote, 15f).apply { setTextColor(Ui.RED); visibility = if (pinNote.isEmpty()) View.GONE else View.VISIBLE }
                val unlock = Ui.button(this, if (action == null) "Unlock" else "Allow", strong = true) {}
                fun attempt() {
                    if (checkingPin) return
                    val typed = pin.text.toString()
                    if (typed.isEmpty()) return
                    if (!Pin.valid(typed)) {
                        status.visibility = View.VISIBLE
                        status.setTextColor(Ui.RED)
                        status.text = "The PIN must be 4 to 8 digits."
                        return
                    }
                    checkingPin = true
                    unlock.isEnabled = false
                    status.visibility = View.VISIBLE
                    status.text = "Checking…"
                    status.setTextColor(Ui.GREY)
                    thread {
                        val result = try {
                            if (action == null) store.checkPin(typed) { waitingClock() }
                            else store.checkApprovalPin(typed) { waitingClock() }
                        } catch (e: Exception) { null }
                        runOnUiThread {
                            checkingPin = false
                            val expected = if (action == null) Screen.ADMIN else Screen.ALLOW
                            if (isFinishing || isDestroyed || screen != expected || unlocked || !pin.isAttachedToWindow) return@runOnUiThread
                            pinNote = when (result) {
                                is Pin.Result.Right -> ""
                                is Pin.Result.Wrong -> {
                                    val left = Pin.FREE_TRIES - result.pin.failures
                                    if (left > 0) "Wrong PIN. $left more ${if (left == 1) "try" else "tries"} before a wait."
                                    else "Wrong PIN. Wait ${duration(Pin.waitAfter(result.pin.failures))} before the next try."
                                }
                                is Pin.Result.Wait -> "Too many wrong tries. Wait ${duration(result.millis)}."
                                null -> "Couldn't check the saved PIN. The list is still locked."
                            }
                            when {
                                result !is Pin.Result.Right -> draw()
                                action != null -> approveEntry(action)
                                else -> finishUnlock()
                            }
                        }
                    }
                }
                unlock.setOnClickListener { attempt() }
                pin.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { attempt(); true } else false }
                box.addView(text(when {
                    action != null -> "The PIN approves only this change. Other blocks and time limits still apply."
                    downloadsAfterUnlock -> "Enter the PIN to turn downloads back on."
                    pinReturn in listOf(Screen.GROUPS, Screen.BLOCK_LIST, Screen.RULES) -> "Enter the PIN to review ${pinReturn.label}."
                    else -> "Enter the PIN to open Admin and change the lists."
                }, 15f))
                if (action == null && store.generalAccessPause() == GeneralAccessPause.UntilPin) {
                    box.addView(text("Entering the correct PIN also resumes the general access schedule.", 15f))
                }
                box.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(pin, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                    addView(unlock)
                })
                box.addView(status)
            }
        }
        if (action != null) return box
        val asked = store.requests().size
        box.addView(reviewButton(store.list() ?: Settings.starter))
        if (asked > 0) box.addView(text("$asked ${if (asked == 1) "request is" else "requests are"} waiting for approval.", 15f).apply {
            setTextColor(Ui.BLUE); setPadding(0, dp(6), 0, 0)
        })
        return box
    }

    private fun reviewButton(s: Settings): View {
        val overlaps = if (unlocked) AdminReview.conflicts(s) else emptyList()
        val detail = if (overlaps.isEmpty()) "Group time and changes"
            else count(overlaps.size, "block", "blocks") + " affecting the allowlist"
        return destination(Screen.REVIEW, detail).apply {
            overlaps.mapNotNull { it.until }.minOrNull()?.let { refreshAt(it) }
        }
    }

    private fun reviewPage(s: Settings): View {
        val overlaps = if (unlocked) AdminReview.conflicts(s) else emptyList()
        val report = store.review.report(s.timeGroups, previous = unlocked)
        return ReviewPage(this, report, overlaps).apply {
            overlaps.mapNotNull { it.until }.minOrNull()?.let { refreshAt(it) }
        }
    }

    private fun approveEntry(action: QuickAllow) {
        val old = store.list() ?: Settings.starter
        val updated = action.applyTo(old)
        if (updated == null) {
            toast("The entry changed. Check the address again.")
        } else {
            if (!change(old, updated)) return
            val asked = store.requests()
            if (action.target in asked) store.saveRequests(asked - action.target)
            toast(if (store.pending() != null) "Saved. The initial wait still applies." else "Access updated.")
        }
        finish()
    }

    private fun finishUnlock() {
        currentFocus?.let { v -> getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0) }
        choosingPin = false
        pinNote = ""
        val to = if (pinReturn == Screen.HOME) Screen.ADMIN else pinReturn
        pinReturn = Screen.HOME
        // The PIN was asked for only to turn downloads on, and the prompt said only that: do that one
        // thing and stay locked, so the phone isn't handed back with Admin open.
        if (downloadsAfterUnlock && heldImport == null) {
            downloadsAfterUnlock = false
            toast(if (runCatching { store.setWebDownloadsEnabled(true) }.isSuccess) "Downloads are on." else "Couldn’t save the change.")
            openScreen(to)
            return
        }
        downloadsAfterUnlock = false
        store.review.login(store.list()?.timeGroups.orEmpty())
        unlocked = true
        openScreen(to)
        // Finish an import that was waiting for approval.
        val held = heldImport
        heldImport = null
        if (held != null) chooseList(held)
        else showGeneralAccessReading()
    }

    private fun pinSection() = column().apply {
        addView(text("Whoever knows the PIN can change which sites open. If it's forgotten, open Backup from either list.", 15f))
        addView(Ui.button(this@SettingsActivity, "Change PIN") { showChoosePin(firstTime = false) { draw(resetScroll = true) } })
        addView(heading("Authenticator for site requests and time zones"))
        addView(text("A trusted partner can approve one exact host from their authenticator. Confirm the address together before sharing a code. " +
            "A standard code cannot prove which change your trusted partner intended. When paired, changing the schedule zone or travel mode requires both Admin and a fresh code.", 15f))
        addView(Ui.button(this@SettingsActivity, if (approval.enabled) "Disable authenticator" else "Set up authenticator") {
            confirmAuthenticatorChange()
        })
    }

    private fun confirmAuthenticatorChange() {
        val pin = pinField("Admin PIN")
        val dialog = settingsDialog().setTitle("Confirm the Admin PIN")
            .setView(pin).setPositiveButton("Continue", null).setNegativeButton("Cancel", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { button ->
            if (!unlocked || checkingPin) return@setOnClickListener
            val entered = pin.text.toString()
            button.isEnabled = false
            checkingPin = true
            thread {
                val result = runCatching { store.checkPin(entered) { waitingClock() } }.getOrNull()
                runOnUiThread {
                    checkingPin = false
                    if (!unlocked || !dialog.isShowing) return@runOnUiThread
                    button.isEnabled = true
                    if (result !is Pin.Result.Right) {
                        pin.text.clear()
                        pin.error = if (result is Pin.Result.Wait) "Wait ${(result.millis + 999) / 1000} seconds." else "PIN not accepted."
                        return@runOnUiThread
                    }
                    dialog.dismiss()
                    if (!approval.enabled) enrollAuthenticator() else {
                        runCatching { approval.disable() }
                            .onSuccess { store.review.changed("Authenticator disabled") }
                            .onFailure { toast("Couldn’t remove the authenticator key.") }
                        draw()
                    }
                }
            }
        }
    }

    private fun enrollAuthenticator() {
        val secret = Totp.secret()
        setupSecret = secret
        val code = pinField("6-digit code")
        val body = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(6))
            addView(text("On the partner’s phone, add a time-based account named Allowlist Browser. Enter this setup key without spaces. Keep it private.", 15f))
            addView(text(Totp.base32(secret).chunked(4).joinToString(" "), 18f).apply {
                typeface = Typeface.MONOSPACE
                setPadding(0, dp(12), 0, dp(12))
            })
            addView(text("Use SHA-1, 6 digits and 30 seconds. Enter a code to verify setup.", 14f))
            addView(code)
        }
        val dialog = settingsDialog().setTitle("Pair an authenticator").setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton("Cancel", null).setPositiveButton("Verify", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { secret.fill(0); setupSecret = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!unlocked || setupSecret !== secret) { dialog.dismiss(); return@setOnClickListener }
            val success = runCatching { approval.setup(secret, code.text.toString()) }.getOrElse {
                dialog.dismiss()
                toast("The phone couldn’t store an authenticator key.")
                return@setOnClickListener
            }
            if (!success) code.error = if (ScheduleTime.read() == null) ScheduleTime.UNAVAILABLE else "Check the current code and the partner’s clock."
            else {
                dialog.dismiss()
                store.review.changed("Authenticator enabled")
                draw()
                toast("Authenticator paired. Use the next code for a site.")
            }
        }
    }

    private fun approveHost(r: Request.Site) {
        if (!approval.enabled) return
        val code = pinField("Authenticator code")
        val dialog = settingsDialog().setTitle("Allow ${r.name}?").setView(column().apply {
            setPadding(dp(22), 0, dp(22), dp(6))
            addView(text("Only this exact host will be added. Ask the partner to confirm this address before giving you the code.", 15f))
            val helpers = Request.helpers(r)
            if (helpers.isNotEmpty()) addView(optionNote(
                "Also allows resources from " + helpers.joinToString(", ") { Settings.show(it) } + "."))
            addView(code)
        }).setPositiveButton("Approve host", null).setNegativeButton("Cancel", null)
            .setNeutralButton("Use PIN") { _, _ -> openScreen(Screen.REQUESTS) }.show()
        adminDialogs.add(dialog)
        if (!approval.reserve(r.name)) code.error =
            if (ScheduleTime.read() == null) ScheduleTime.UNAVAILABLE else "Wait for a fresh code."
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val problem = runCatching { approval.approve(r, code.text.toString(), store, waitingClock()) }
                .getOrElse { "Approval unavailable. Use the PIN." }
            if (problem != null) { code.text.clear(); code.error = problem }
            else {
                dialog.dismiss()
                askNote = "Allowed ${r.name}."
                askNoteIsProblem = false
                draw()
            }
        }
    }

    // ---- Allowlist and access ----------------------------------------------------------------------

    /**
     * Saves [new] at once (made valid first), notes what was added, and redraws. False, with the
     * reason shown, when it can't be saved.
     */
    private fun change(old: Settings, new: Settings, recordOrder: Boolean = true, beforeSave: () -> Unit = {}): Boolean {
        listNote = ""
        val kept = (if (recordOrder) new.recordingAdditions(old) else new).keepingHomeValid()
        kept.problem()?.let { listNote = it; listNoteIsProblem = true; draw(); return false }
        beforeSave()
        store.saveList(kept, waitingClock())
        MainActivity.settingsSaved()
        // New sites and pages go near the top of the new-tab page until others are used more.
        val added = (kept.sites - old.sites.toSet()).map { Usage.site(it) } + (kept.pages - old.pages.toSet()).map { Usage.page(it) }
        if (added.isNotEmpty()) {
            val now = System.currentTimeMillis()
            store.updateUsage { u -> added.fold(u) { acc, k -> acc.added(k, now) } }
        }
        if (screen != Screen.ALLOW) {
            draw()
            showGeneralAccessReading()
        }
        return true
    }

    private fun listSection(s: Settings): View {
        val box = column()
        val entries = s.orderedEntries(blocked = false, alphabetical = alphabetical(false))
        val ask = actionRow(R.drawable.ic_request, "Ask for a site", "Request access to a site or page.") {
            openScreen(Screen.ASK)
        }
        box.addView(if (unlocked) section(
            actionRow(R.drawable.ic_allow, "Allow an address", "Add a domain or a single page") { addToAllowlist(s) },
            ask,
        ) else section(ask))
        box.addView(listTools())
        addListHeading(box, entries.size, blocked = false)
        if (entries.isEmpty()) box.addView(empty("No sites or pages on the allowlist yet."))
        val limits = store.dailyLimits(s)
        val pauses = s.temporaryBlocks()
        pauses.values.minOrNull()?.let { box.refreshAt(it) }
        for (r in entries) {
            val key = r.listKey
            val note = when (r) {
                is Request.Page -> pageNote(r.page)
                is Request.Site -> r.blockNote()
                is Request.Extra -> r.note
            }
            val options = entryOptions(s, r, key)
            val remaining = limits?.remainingMinutes(s.hours[key])?.let { left ->
                if (left == 0) "Daily limit reached" else "$left min left today"
            }
            val paused = pauses[r]?.let { pauseLabel(GroupPause(it)) }
            val summary = listOfNotNull(paused, note.takeIf { it.isNotEmpty() }, s.hours[key], remaining).joinToString(" · ")
            box.addView(entryRow(r, summary, *listOfNotNull(options).toTypedArray()))
            if (unlocked) extraRows(box, s, key)
        }
        return box
    }

    private fun addToAllowlist(s: Settings) {
        settingsDialog().setTitle("Add to allowlist")
            .setItems(arrayOf("Domain", "Single page")) { _, which ->
                lateinit var dialog: AlertDialog
                fun add(r: Request) {
                    dialog.dismiss()
                    change(s, s.adding(r))
                }
                val form = if (which == 0) adder("example.org", subdomainsByDefault = true) { add(Request.Site(it)) }
                else pageAdder { add(Request.Page(it)) }
                dialog = settingsDialog().setTitle(if (which == 0) "Add a domain" else "Add a single page")
                    .setView(column().apply {
                        setPadding(dp(22), dp(8), dp(22), dp(12))
                        addView(form)
                    }).setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun accessStatus(s: Settings) = if (store.tick(waitingClock()) != null) "Allowlist only · first-install wait"
        else s.accessStatus(store.generalAccessPause(), limits = store.dailyLimits(s))

    /**
     * Browser mode: allowlist only, or scheduled general access (off-list sites also open during
     * one time group's hours). Choosing a schedule here ends any pause made from Settings.
     */
    private fun modeSection(s: Settings): View {
        val box = column()
        box.addView(text("Right now: " + accessStatus(s), 17f).apply { setTypeface(typeface, Typeface.BOLD) })
        box.addView(Ui.button(this, "Check an address", onClick = ::checkAddress))
        val groupName = s.generalAccessGroup
        box.addView(choice(listOf(
            "list" to "Allowlist only\nOnly sites and pages on the allowlist open.",
            "scheduled" to "Scheduled general access\nOff-list sites also open during one time group's hours.",
        ), if (groupName == null) "list" else "scheduled") { v ->
            when {
                v == "list" -> change(s, s.copy(generalAccessGroup = null))
                groupName == null -> confirmGeneralAccess(s, { optOut -> pickGeneralGroup(s, null, optOut) }) { draw() }
                else -> pickGeneralGroup(s, groupName)
            }
        })
        if (groupName != null) {
            box.addView(switch("Require the PIN for a manual resume", store.requireResumePin()) {
                if (runCatching { store.setRequireResumePin(it) }.isFailure) toast("Couldn’t save the change.")
                draw()
            })
            box.addView(heading("Schedule"))
            s.group(groupName)?.let { group ->
                val limit = group.activeLimit?.let { "${it.minutes} min/day shared with assigned sites" }
                val note = (group.windows.map(::windowLabel) + listOfNotNull(limit)).joinToString("\n")
                box.addView(row(groupName, note,
                    Ui.button(this, "Change") { pickGeneralGroup(s, groupName) }.apply { contentDescription = "Change the general access time group" }))
                box.addView(pauseControls(group) { draw() })
            }
        }
        box.addView(Ui.foldText(this, "What still applies", "In either mode, blocks always win, and an entry with its own " +
            "hours opens only during them. " +
            (if (store.tick(waitingClock()) != null) "Off-list sites never open during the first ${Waiting.HOURS} hours. " else "") +
            "When general access " +
            "ends, pages that lose access close and their sound stops."))
        return box
    }

    /**
     * Before general access is set (here or by importing a list): the trusted partner
     * reads what it lets open and ticks that they understand, then [then] goes on to choose its
     * hours. Cancel, Back or tapping outside runs [cancelled] and changes nothing.
     */
    private fun confirmGeneralAccess(s: Settings, then: (optOutOfSafeBrowsing: Boolean) -> Unit, cancelled: () -> Unit) {
        val tick = Reminders.confirmBox(this, Reminders.GENERAL_ACCESS_CONFIRM)
        // Safe Browsing comes on with general access unless its switch was used: its notice first,
        // with a ticked box to leave it off (Google asks that people see it before it's on).
        val safeBrowsing = if (!MainActivity.safeBrowsingAvailable || MainActivity.safeBrowsingSaved(this, generalAccess = true) != null) null
            else Reminders.confirmBox(this, SafeBrowsing.SETTING).apply { isChecked = true }
        var going = false
        val dialog = settingsDialog()
            .setTitle("Turn on general access?")
            .setView(ScrollView(this).apply {
                addView(column().apply {
                    setPadding(dp(22), dp(8), dp(22), dp(4))
                    addView(text(Reminders.generalAccessWarning(s), 16f))
                    addView(tick, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
                    safeBrowsing?.let { box ->
                        addView(text(SafeBrowsing.WITH_GENERAL_ACCESS, 15f).apply { setTextColor(Ui.GREY) },
                            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
                        addView(box)
                        addView(Ui.foldText(this@SettingsActivity, "What it shares", SafeBrowsing.SETTING_NOTE.substringAfter("\n\n")))
                    }
                })
            })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                going = true
                then(safeBrowsing?.isChecked == false)
            }
            .setOnDismissListener { if (!going) cancelled() }
            .show()
        Reminders.gate(dialog, tick)
    }

    private fun pauseControls(group: TimeGroup, saved: () -> Unit): View = column().apply {
        val now = ScheduleTime.now()
        if (now == null) {
            addView(optionNote(ScheduleTime.UNAVAILABLE))
            addView(Ui.button(this@SettingsActivity, "Pause until PIN entry") { confirmPinPause() })
            return@apply
        }
        val pause = store.generalAccessPause().takeIf { it.activeAt(now.toInstant()) } ?: GeneralAccessPause.None
        if (pause == GeneralAccessPause.None && group.pausedAt(now)) {
            val groupPause = group.pause ?: return@apply
            addView(destination(group.name, pauseLabel(groupPause) + " · Block list") { openScreen(Screen.BLOCK_LIST) })
            groupPause.until?.let { refreshAt(it) }
            return@apply
        }
        fun action(label: String, note: String, click: () -> Unit) = addView(destination(label, note, click))
        fun pinOption() = action("Pause until PIN entry", "Only the allowlist opens until someone enters the PIN.") {
            confirmPinPause()
        }
        when (pause) {
            GeneralAccessPause.None -> action("Pause general access", "") {
                choosePause(group, saved)
            }
            is GeneralAccessPause.UntilOpening -> {
                val local = pause.opening.atZone(now.zone).toLocalDateTime()
                addView(text("General access is paused. " + Ui.nextOpening(this@SettingsActivity, local), 15f))
                pinOption()
            }
            GeneralAccessPause.UntilPin -> action("Enter PIN to resume schedule", "General access stays off until the PIN is entered.") {
                unlocked = false
                openScreen(Screen.MODE)
            }
            GeneralAccessPause.Manual -> {
                val needsPin = store.requireResumePin() && !unlocked
                action("Resume scheduled access", if (needsPin) "PIN required" else "Return to the saved hours.") {
                    if (store.requireResumePin() && !unlocked) openScreen(Screen.MODE)
                    else if (store.generalAccessPause() == GeneralAccessPause.Manual) savePause(GeneralAccessPause.None, saved)
                    else draw()
                }
                if (!store.requireResumePin()) pinOption()
            }
        }

        // Refresh these controls if Settings stays on screen across an opening or closing time.
        val next = when (pause) {
            is GeneralAccessPause.UntilOpening -> pause.opening
            GeneralAccessPause.None -> scheduleBoundaries(listOf(group), now).firstOrNull {
                group.isOpen(it.toLocalDateTime()) != group.isOpen(now.toLocalDateTime())
            }?.toInstant()
            else -> null
        }
        if (next != null) refreshAt(next)
    }

    private fun View.refreshAt(next: java.time.Instant) {
        val refresh = Runnable { if (isAttachedToWindow && !choosingPin) draw() }
        val now = ScheduleTime.read() ?: return
        postDelayed(refresh, (next.toEpochMilli() - now.toEpochMilli()).coerceAtLeast(1L))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { removeCallbacks(refresh) }
        })
    }

    private fun choosePause(group: TimeGroup, saved: () -> Unit, confirmOpening: ZonedDateTime? = null) {
        val now = ScheduleTime.now() ?: return toast(ScheduleTime.UNAVAILABLE)
        val opening = if (group.isOpen(now.toLocalDateTime())) group.nextOpening(now) else null
        if (confirmOpening != null && opening != confirmOpening) { draw(); return }
        val confirming = confirmOpening != null
        val body = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(text(if (confirming) "General access will resume automatically at the next opening, without a PIN."
                else "Only the allowlist will open. Your schedule stays saved.", 16f))
        }
        val dialog = settingsDialog().setTitle(if (confirming) "Resume at the next opening?" else "Pause general access")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Cancel", null).create()
        if (opening != null) body.addView(destination(
            if (confirming) "Yes, pause until then" else "Pause until next opening", Ui.nextOpening(this, opening.toLocalDateTime())
        ) {
            dialog.dismiss()
            if (!confirming) {
                choosePause(group, saved, opening)
                return@destination
            }
            val confirmed = ScheduleTime.now() ?: return@destination toast(ScheduleTime.UNAVAILABLE)
            if (store.generalAccessPause().activeAt(confirmed.toInstant()) ||
                !group.isOpen(confirmed.toLocalDateTime()) || group.nextOpening(confirmed) != opening) {
                draw()
                return@destination
            }
            savePause(GeneralAccessPause.UntilOpening(opening.toInstant()), saved)
        })
        body.addView(destination(if (confirming) "Require PIN instead" else "Pause until PIN entry",
            "Keep future openings paused until someone enters the PIN.") {
            dialog.dismiss()
            savePause(GeneralAccessPause.UntilPin, ::finish)
        })
        if (!confirming && !store.requireResumePin()) body.addView(destination(
            "Pause until manually resumed", "Anyone can resume the saved schedule."
        ) {
            dialog.dismiss()
            if (store.requireResumePin()) draw() else savePause(GeneralAccessPause.Manual, saved)
        })
        dialog.show()
    }

    private fun confirmPinPause() {
        settingsDialog().setTitle("Keep general access off until PIN entry?")
            .setMessage("Only the allowlist will open, even during scheduled hours. The next time someone enters the correct PIN, the saved schedule will resume.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Pause until PIN entry") { _, _ -> savePause(GeneralAccessPause.UntilPin, ::finish) }
            .show()
    }

    private fun savePause(pause: GeneralAccessPause, saved: () -> Unit) {
        try {
            if (!store.setGeneralAccessPause(pause)) {
                toast("General access is paused until the PIN is entered.")
                draw()
                return
            }
        } catch (_: Exception) {
            toast("Couldn't save the change.")
            return
        }
        MainActivity.settingsSaved()
        saved()
    }

    private fun checkAddress() {
        val field = field(getString(R.string.website_address))
        val result = text("", 15f)
        val dialog = settingsDialog().setTitle("Check an address")
            .setView(column().apply {
                setPadding(dp(22), dp(4), dp(22), dp(8))
                addView(field)
                addView(result)
            }).setNegativeButton("Close", null).setPositiveButton("Check", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = Allowlist.parseAddress(field.text.toString())
            if (address == null) {
                field.error = "Enter a web address"
                return@setOnClickListener
            }
            val policy = currentPolicy()
            val explanation = policy.pageProblem(address.url)
            val next = policy.nextOpening(address.url)?.let { Ui.nextOpening(this, it) }
            result.text = listOfNotNull(explanation ?: "Allowed now.", next).joinToString("\n")
        }
    }

    private fun saveSafeBrowsingOptOut(optOut: Boolean) {
        if (optOut) Ui.prefs(this).edit().putBoolean(SafeBrowsing.PREF_GENERAL_ACCESS, false).commit()
    }

    /** Choose the time group for general access, or make one. Cancelling leaves the mode as it was. */
    private fun pickGeneralGroup(s: Settings, current: String?, optOut: Boolean = false) {
        fun commitSchedule() {
            saveSafeBrowsingOptOut(optOut)
            try { store.setGeneralAccessPause(GeneralAccessPause.None) } catch (_: Exception) { }
        }
        fun schedule(updated: Settings, group: TimeGroup) = updated.copy(generalAccessGroup = group.name)
        val schedules = s.timeGroups.filter { it.windows.isNotEmpty() }
        if (schedules.isEmpty()) {
            editGroup(s, onCancel = { draw() }, beforeSave = ::commitSchedule, assign = ::schedule)
            return
        }
        val names = schedules.map { group ->
            group.name + "\n" + group.windows.joinToString("; ", transform = ::windowLabel) +
                (group.activeLimit?.let { "\n${it.minutes} min/day shared with assigned sites" } ?: "")
        }
        settingsDialog().setTitle("General access hours")
            .setSingleChoiceItems(names.toTypedArray(), schedules.indexOfFirst { it.name == current }) { dialog, which ->
                dialog.dismiss()
                change(s, schedule(s, schedules[which]), beforeSave = ::commitSchedule)
            }.setNeutralButton("New time group") { _, _ ->
                editGroup(s, onCancel = { draw() }, beforeSave = ::commitSchedule, assign = ::schedule)
            }.setNegativeButton("Cancel") { _, _ -> draw() }
            .setOnCancelListener { draw() }
            .show()
    }

    /** Hosts allowed for parts of pages, the switches, and CAPTCHA checks. */
    private fun rulesSection(s: Settings): View {
        val box = column()
        box.addView(heading("YouTube"))
        box.addView(switch("Hide comments, Shorts and recommendations", s.youtubeFocus) {
            change(s, s.copy(youtubeFocus = it))
        })
        box.addView(text("Search, subscriptions and channel pages stay available.", 14f).apply { setTextColor(Ui.GREY) })
        val subNote = { e: Entry -> if (e.subdomains) "and its subdomains" else "" }
        box.addView(heading("Also allow, for pictures, scripts and styles only"))
        box.addView(text("Hosts here never open as pages, not even inside another page.", 15f))
        box.addView(Ui.foldText(this, "More", "Some sites load their icons, fonts or audio from another site. " +
            "List those here so the listed pages look and work right."))
        if (s.alsoAllow.isEmpty()) box.addView(empty("None."))
        for (e in s.alsoAllow) box.addView(row(e.host, subNote(e), removeButton(e.host) { change(s, s.copy(alsoAllow = s.alsoAllow - e)) }))
        box.addView(adder("cdn.example.net", subdomainsByDefault = false) { e -> if (e !in s.alsoAllow) change(s, s.copy(alsoAllow = s.alsoAllow + e)) })

        box.addView(heading("Switches"))
        box.addView(switch("Block pictures, scripts and styles from other sites", s.blockOtherSites) { change(s, s.copy(blockOtherSites = it)) })
        box.addView(Ui.foldText(this, "What this does", "Outside general access hours, turning this off lets listed pages " +
            "show pictures and run scripts from other hosts. A page shown inside a listed page still has to be on the list. " +
            "Blocks and hours still apply."))
        box.addView(switch("Let listed sites open files you choose from this phone", s.allowFiles) { change(s, s.copy(allowFiles = it)) })
        box.addView(Ui.foldText(this, "What this does", "For pages that open a PDF or picture from " +
            "the phone, such as a study tool or a card shuffler. You choose the file in Android's file picker; the page can't look around by itself."))
        box.addView(switch(DOWNLOADS_SWITCH, store.webDownloadsEnabled()) {
            if (runCatching { store.setWebDownloadsEnabled(it) }.isFailure) {
                toast("Couldn’t save the change.")
                draw()
            } else if (!it) MainActivity.settingsSaved()
        })
        box.addView(Ui.foldText(this, "What this does", "$DOWNLOADS_NOTE You can also open Downloads from the menu. Sites that open only during general access can't download."))
        box.addView(switch("Allow removing sites without the PIN", s.userMayRemove) { change(s, s.copy(userMayRemove = it)) })
        box.addView(Ui.foldText(this, "What this does", "Anyone using the phone can take sites and pages off the " +
            "allowlist when this is on. Removing a limit that could still apply through another rule needs the PIN. " +
            "Only the PIN can add entries back."))
        box.addView(switch("Allow blocking sites and pausing groups without the PIN", s.userMayBlock) {
            change(s, s.copy(userMayBlock = it))
        })
        box.addView(Ui.foldText(this, "What this does", "Anyone using the phone can pause or block sites and pages, even on the allowlist. " +
            "The block wins. Ending it early requires the PIN."))
        box.addView(switch("Show pictures", s.loadPictures) { change(s, s.copy(loadPictures = it)) })
        box.addView(Ui.foldText(this, "What this does", "Off: pages show text only. No pictures load on any site, " +
            "which removes the most common way unwanted things reach the screen. Turning pictures back on needs the PIN."))

        box.addView(heading("CAPTCHA checks"))
        box.addView(text("Some sites ask you to prove you're not a robot before you can sign in or send a form. " +
            "Each check sends information about your visit to the company that runs it.", 15f))
        for (c in Captcha.values()) box.addView(switch("${c.label} (sends data to ${c.company})", c in s.captcha) { on ->
            change(s, s.copy(captcha = if (on) s.captcha + c else s.captcha - c))
        })
        box.addView(Ui.foldText(this, "What this does", Ui.menuReference(this, "A switch lets only that check load, inside any page on the " +
            "list, and nothing else from that company. It can never open as a page. Google's check is limited to its " +
            "/recaptcha/ addresses, not the rest of google.com. To see whether a page needs one, open it and use " +
            "⋮ › Blocked.", 15f)))

        return box
    }

    /** Two fields, the same 4-8 digits twice. [then] runs after it's saved, or on Back. */
    private fun showChoosePin(firstTime: Boolean, then: () -> Unit) {
        choosingPin = true
        // The form has its own Back button. Return to the PIN screen before leaving the result.
        if (backToSearch()) backBar.visibility = View.GONE
        val first = pinField("New PIN (4 to 8 digits)")
        val second = pinField("The same PIN again")
        val status = text("", 15f).apply { setTextColor(Ui.RED) }
        val save = Ui.button(this, "Set PIN", strong = true) {}
        save.setOnClickListener {
            val a = first.text.toString()
            when {
                !Pin.valid(a) -> status.text = "The PIN must be 4 to 8 digits."
                a != second.text.toString() -> status.text = "The two PINs are different."
                else -> {
                    save.isEnabled = false
                    thread {
                        val changing = store.pin() != null
                        store.save(Pin.create(a))
                        if (changing) store.review.changed("Admin PIN changed")
                        runOnUiThread {
                            if (isFinishing || isDestroyed || !choosingPin || !save.isAttachedToWindow) return@runOnUiThread
                            choosingPin = false
                            then()
                        }
                    }
                }
            }
        }
        show(
            title(if (firstTime) "Choose a PIN" else "Change the PIN"),
            text(
                if (firstTime) PIN_SETUP_NOTE
                else "The old PIN stops working when you set the new one.", 16f
            ),
            first, second, status, save,
            Ui.button(this, "Back") { goBack() },
        )
        first.requestFocus()
    }

    // ---- SUGGEST A SITE -------------------------------------------------------------------------

    private fun suggestSection(list: Settings?): View {
        val box = column()
        box.addView(text(if (approval.enabled)
            "Your trusted partner can approve one exact host with a code. Pages, subdomains and extra permissions require the PIN."
            else "Request a site or page for your allowlist. Adding it requires the PIN.", 15f))
        val field = field("example.org, or a page's address").apply { imeOptions = EditorInfo.IME_ACTION_GO }
        fun ask() {
            val t = field.text.toString().trim()
            if (t.isEmpty()) return
            val r = Request.parse(t)
            val asked = store.requests()
            askNoteIsProblem = true
            askNote = when {
                r == null -> "“$t” isn't a site name (like example.org) or a page's address."
                Request.problem(r, asked, list) != null -> Request.problem(r, asked, list)!!
                else -> {
                    RequestForm.show(this, store, r, "") { issue ->
                        askNoteIsProblem = issue != null
                        askNote = issue ?: "Requested ${r.name}."
                        draw()
                    }
                    return
                }
            }
            draw()
        }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_GO) { ask(); true } else false }
        box.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            addView(Ui.button(this@SettingsActivity, "Ask") { ask() })
        })
        if (askNote.isNotEmpty()) box.addView(text(askNote, 14f).apply { setTextColor(if (askNoteIsProblem) Ui.RED else Ui.GREY) })
        if (unlocked) box.addView(text("Approve or decline requests under Admin › Requests.", 14f).apply { setTextColor(Ui.GREY) })

        val requests = store.requests()
        val rows = column()
        if (requests.isEmpty()) rows.addView(empty("None waiting."))
        requestList(rows, requests) { r -> listOfNotNull<View>(
            if (approval.enabled && r is Request.Site && list != null && Totp.exact(r, requests, list) != null)
                Ui.button(this, "PIN or code") { approveHost(r) } else null,
            Ui.button(this, "Withdraw") {
                store.saveRequests(store.requests() - r)
                askNote = ""
                draw()
            }.apply { contentDescription = "Withdraw ${r.name} ${r.note}" }).toTypedArray() }
        box.addView(heading("Waiting (${requests.size})"))
        box.addView(rows)
        return box
    }

    // ---- YOUR LIST ----------------------------------------------------------------------------------

    private fun requestsSection(list: Settings?): View {
        val box = column()
        box.addView(text("Check the address before approving. The person asking can supply a title and reason. Visit opens a read-only preview using the phone’s DNS.", 15f))
        val s = list ?: Settings.starter
        val requests = store.requests()
        if (requests.isEmpty()) box.addView(empty("None waiting."))
        val active = activeList()
        val issues = requests.mapNotNull { r ->
            val url = r.reviewUrl ?: return@mapNotNull null
            val issue = r.visitProblem(url, s) ?: r.visitProblem(url, active) ?: return@mapNotNull null
            r to issue
        }.toMap()
        issues.values.mapNotNull { it.until }.minOrNull()?.let { box.refreshAt(it) }
        run {
            requestList(box, requests, issues) { r -> listOfNotNull<View>(
                Ui.button(this, "Approve", strong = true) {
                    if (s.explicitlyBlocks(r)) toast("This address is blocked. Remove the permanent block before approving.")
                    else {
                        store.saveRequests(store.requests() - r)
                        change(s, s.adding(r))
                    }
                }.apply { contentDescription = "Approve ${r.name} ${r.note}" },
                r.reviewUrl?.takeIf { r !in issues }?.let {
                    Ui.button(this, "Visit") {
                        if (unlocked && screen == Screen.REQUESTS) {
                            RequestVisit(this, r, store, { unlocked && screen == Screen.REQUESTS && !isFinishing },
                                { draw() }).also { visit -> adminDialogs.add(visit); visit.visit() }
                        }
                    }.apply { contentDescription = "Visit ${r.name} in read-only mode" }
                },
                Ui.button(this, "Decline") {
                    store.saveRequests(store.requests() - r)
                    draw()
                }.apply { contentDescription = "Decline ${r.name} ${r.note}" },
            ).toTypedArray() }
        }
        return box
    }

    private fun listTool(label: String, icon: Int, onClick: () -> Unit) = Ui.button(this, label, onClick = onClick).apply {
        textSize = 14f
        setTextColor(Ui.BLUE)
        Ui.leadingIcon(this@SettingsActivity, this, icon, Ui.BLUE)
        compoundDrawablePadding = dp(6)
        background = Ui.rowPress(context)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }

    private fun listTools(resume: Boolean = false): View {
        val backup = listTool("Backup", R.drawable.ic_backup) { openScreen(Screen.COPIES) }
        val access = if (!unlocked) unlockButton(resume) else text("Admin unlocked", 14f).apply {
            setTextColor(Ui.GREY)
        }
        return Ui.endOfLine(this, access, backup, maxEndFraction = .46f)
    }

    private fun listMenu(label: String, action: () -> Unit) =
        Ui.iconButton(this, R.drawable.ic_more_vertical, label) { action() }.apply {
            background = Ui.rowPress(context)
            imageTintList = android.content.res.ColorStateList.valueOf(Ui.GREY)
        }

    private fun savedListsSection(): View {
        val box = column()
        box.addView(text("Changes in Settings are saved as you make them. A list backup includes both the Allowlist " +
            "and the Block list, along with schedules and pending requests, including titles and reasons. Keep the file private.", 15f))
        // Bookmarks go in the copy unless this is unticked: a backup restored on a new phone, or after
        // reinstalling for a forgotten PIN, shouldn't lose them. Remembered for next time.
        val saved = store.bookmarks()
        if (saved.isNotEmpty()) box.addView(CheckBox(this).apply {
            text = "Include bookmarks (${saved.size})"
            textSize = 16f
            setTextColor(Ui.INK)
            minHeight = dp(48)
            isChecked = Ui.prefs(this@SettingsActivity).getBoolean(BACKUP_BOOKMARKS, true)
            setOnCheckedChangeListener { _, on ->
                Ui.prefs(this@SettingsActivity).edit().putBoolean(BACKUP_BOOKMARKS, on).apply()
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        box.addView(Ui.button(this, "Export a copy (.md)") {
            if (store.settings() == null && store.pending() == null && store.requests().isEmpty() && backupBookmarks().isEmpty())
                toast("There's no list to export yet.")
            else pickFile(SAVE)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(if (saved.isEmpty()) 12 else 4) })
        // Authorize the import after the system picker returns, once for the selected copy.
        box.addView(Ui.button(this, "Import a copy (.md)") {
            pickFile(LOAD)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        if (saveNote.isNotEmpty()) box.addView(text(saveNote, 14f).apply { setTextColor(Ui.GREY) })
        box.addView(Ui.foldText(this, "If the PIN is forgotten", if (!BuildConfig.WAIT_ON_FRESH_INSTALL)
            "Ask your trusted partner for the PIN. Keep a backup of the lists and keep the PIN somewhere safe. " +
            "A backup can restore your lists."
            else "Export a copy here first. Then remove the browser and " +
            "install it again: the first ${Waiting.HOURS} hours start over, and only the starting list opens until they're up. " +
            "Come back here, tap Import a copy, choose a new PIN, and pick the file. Your list opens when " +
            "the ${Waiting.HOURS} hours are up.\n\nBetter still, ask your trusted partner to write the PIN down " +
            "and keep it somewhere safe."))
        return box
    }

    private fun confirmRemove(r: Request) {
        settingsDialog().setTitle("Remove ${r.name}?")
            .setMessage("This entry will be taken off the list. Another matching allow rule can still apply.")
            .setNegativeButton("Cancel", null).setPositiveButton("Remove") { _, _ ->
                val now = store.list() ?: Settings.starter
                if (!unlocked && !now.canRemoveWithoutPin(r)) return@setPositiveButton
                change(now, now.withoutAllow(r))
            }.show()
    }

    private fun alphabetical(blocked: Boolean) =
        Ui.prefs(this).getBoolean(if (blocked) "block-sort-a-z" else "allow-sort-a-z", false)

    private fun sortButton(blocked: Boolean): View {
        val selected = if (alphabetical(blocked)) 1 else 0
        val choices = arrayOf("Date added", "A–Z")
        return Ui.button(this, "Sort · ${choices[selected]}") {
            settingsDialog().setTitle("Sort by")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    Ui.prefs(this).edit().putBoolean(if (blocked) "block-sort-a-z" else "allow-sort-a-z", which == 1).apply()
                    dialog.dismiss()
                    draw(resetScroll = true)
                }.setNegativeButton("Cancel", null).show()
        }.apply {
            textSize = 14f
            setTextColor(Ui.BLUE)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            val ripple = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
        }
    }

    private fun addListHeading(box: LinearLayout, size: Int, blocked: Boolean) {
        if (size == 0) return
        val label = if (blocked) "Blocked" else "Allowed"
        val folded = blocked && !unlocked && !showBlockedAddresses
        val title = if (blocked && !unlocked) Ui.foldHead(this, Ui.INK).apply {
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            val count = count(size, "blocked address", "blocked addresses")
            Ui.showFold(this, if (folded) "Show $count" else "$label · $size", !folded,
                spoken = if (folded) "Show $count" else "Hide $count")
            background = Ui.rowPress(context)
            setOnClickListener {
                showBlockedAddresses = !showBlockedAddresses
                draw()
            }
        } else heading("$label · $size").apply { setPadding(0, dp(6), 0, dp(6)) }
        if (Build.VERSION.SDK_INT >= 28) title.isAccessibilityHeading = true
        val line = if (size > 1 && !folded) Ui.endOfLine(this, title, sortButton(blocked), maxEndFraction = .55f) else title
        box.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun listEntry(name: CharSequence, note: String, vararg actions: View) = column().apply {
        addView(View(context).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
        addView(row(name, note, *actions, nameSize = 16f, emphasis = true).apply {
            minimumHeight = dp(64)
            setPadding(dp(2), dp(8), 0, dp(8))
        })
    }

    private fun entryLabel(r: Request): CharSequence = if (r is Request.Page) {
        android.text.SpannableString("Page · ${r.name}").apply {
            setSpan(android.text.style.ForegroundColorSpan(Ui.GREEN), 0, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    } else r.name

    private fun entryRow(r: Request, note: String, vararg actions: View) = listEntry(entryLabel(r), note, *actions)

    private fun pauseButton(label: String, target: String, action: () -> Unit) =
        Ui.button(this, label, onClick = action).apply {
            contentDescription = "$label · $target"
            textSize = 14f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }

    private fun pausedEntry(name: CharSequence, note: String, keep: View?, resume: () -> Unit) = column().apply {
        addView(View(context).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
        val actions = LinearLayout(context).apply {
            if (keep != null) addView(keep)
            if (unlocked) addView(pauseButton("Resume", "$name · $note", resume),
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        }
        addView(Ui.endOfLine(context, row(name, note, nameSize = 16f, emphasis = true), actions, .45f).apply {
            setPadding(dp(2), dp(8), 0, dp(8))
        })
    }

    private fun entryOptions(s: Settings, r: Request, owner: String): View? {
        val mayBlock = unlocked || s.userMayBlock && !s.explicitlyBlocks(r)
        val mayRemove = unlocked || s.canRemoveWithoutPin(r)
        if (!mayBlock && !mayRemove) return null
        return listMenu("Options for ${Settings.ownerName(owner)}") {
            val options = buildList<Pair<String, () -> Unit>> {
                if (mayBlock) {
                    val end = r.reviewUrl?.let { currentPolicy().pauseEnd(it) }
                    if (end != null) add(end.pauseAction() to {
                        confirmBlock(r, move = false, opening = end, fromAllowlist = true)
                    })
                }
                if (unlocked) {
                    add("Choose time group" to {
                        chooseGroup(s, "Time group for ${Settings.ownerName(owner)}", "No time group", s.hours[owner], owner) { updated, group ->
                            updated.assigning(owner, group)
                        }
                    })
                    val files = SiteFiles.suggestions(s, owner)
                    if (files.isNotEmpty()) add("Review suggested site files" to { suggestFiles(s, owner, files) })
                    add("Allow a host for parts of this page" to { editExtra(s, owner) })
                }
                if (mayBlock) add("Move to block list" to { confirmBlock(r, move = true) })
                if (mayRemove) add("Remove from allowlist" to { confirmRemove(r) })
            }
            settingsDialog().setTitle(Settings.ownerName(owner))
                .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun dailyLimitFields(body: LinearLayout, saved: DailyLimit?): () -> DailyLimit? {
        val details = column()
        val enabled = switch("Shared daily limit", saved?.enabled == true) { on ->
            details.visibility = if (on) View.VISIBLE else View.GONE
        }
        fun minutes(label: String, value: Int): EditText {
            val input = field("0").apply {
                id = View.generateViewId()
                inputType = InputType.TYPE_CLASS_NUMBER
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                setSelectAllOnFocus(true)
                setText(String.format(java.util.Locale.ROOT, "%d", value))
            }
            details.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(label, 16f).apply { labelFor = input.id }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(input, LinearLayout.LayoutParams(dp(78), WRAP_CONTENT))
                addView(text(" min", 15f))
            })
            return input
        }
        val total = minutes("Per day", saved?.minutes ?: 30)
        val warning = minutes("Warn me before", saved?.warnBefore ?: 5)
        details.addView(text("Selected sites share these minutes, including playback. If this group opens general access, off-list browsing counts too. Resets at midnight. Use 0 for no warning.", 14f).apply {
            setTextColor(Ui.GREY)
            setPadding(0, dp(6), 0, 0)
        })
        details.visibility = if (enabled.isChecked) View.VISIBLE else View.GONE
        body.addView(enabled)
        body.addView(details)
        return {
            if (!enabled.isChecked) saved?.copy(enabled = false) else {
                val minutes = total.text.toString().toIntOrNull() ?: 0
                val warn = warning.text.toString().ifEmpty { "0" }.toIntOrNull() ?: -1
                saved?.copy(minutes = minutes, warnBefore = warn, enabled = true) ?: DailyLimit(minutes, warn)
            }
        }
    }

    private fun chooseGroup(
        s: Settings, title: String, noGroup: String, current: String?, owner: String? = null,
        assign: (Settings, TimeGroup?) -> Settings,
    ) {
        val groups = s.timeGroups.filter { owner != null || it.windows.isNotEmpty() }
        val names = listOf(noGroup) + groups.map { group ->
            group.name + (group.activeLimit?.takeIf { owner != null }?.let { " · ${it.minutes} min/day shared" } ?: "")
        }
        val selected = groups.indexOfFirst { it.name == current } + 1
        val chooser = settingsDialog().setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                change(s, assign(s, groups.getOrNull(which - 1)))
            }.setNeutralButton("New time group") { _, _ ->
                if (owner != null) editGroup(s, initialMember = owner)
                else editGroup(s, assign = { updated, group -> assign(updated, group) })
            }.setNegativeButton("Cancel", null).create()
        showGroupDialog(s, chooser, "Choose time group")
    }

    private val zoneFinder by lazy { ZoneFinder(this) }
    private var requestedTravel: Boolean? = null

    private fun zoneOptions() {
        if (!unlocked) return
        val choices = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(optionNote("One zone sets all weekly hours, pauses and daily resets. Changing the phone’s clock or zone won’t change these rules."))
            addView(destination("Choose a fixed zone", "Use the same local hours everywhere. No location needed.") { pickZone() })
            addView(destination("Detect once", "Use approximate location once, then keep that zone.") { requestZone(false) })
            addView(destination("Follow my location", "Check approximate location when the browser opens and about every 30 minutes while in use.") { requestZone(true) })
            addView(optionNote("The browser checks a map on this device and saves only the zone. Near a border or without a reliable location, it keeps the last zone. Sites cannot use this permission."))
        }
        settingsDialog().setTitle("Schedule time zone").setView(ScrollView(this).apply { addView(choices) })
            .setNegativeButton("Close", null).show()
    }

    private fun pickZone() {
        val zones = (java.time.ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") }.sorted()
            .let { listOf(ScheduleTime.zone.id, "UTC") + it }).distinct()
        val names = zones.map { it.replace('_', ' ').replace("/", " / ") }
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, names)
        val input = field("Search by city or region").apply {
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) { adapter.filter.filter(s) }
            })
        }
        val list = ListView(this).apply { this.adapter = adapter }
        val dialog = settingsDialog().setTitle("Choose a fixed zone").setView(column().apply {
            setPadding(dp(16), 0, dp(16), 0)
            addView(input)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }).setNegativeButton("Cancel", null).show()
        list.setOnItemClickListener { _, _, index, _ ->
            val id = zones[names.indexOf(adapter.getItem(index))]
            dialog.dismiss()
            confirmZone(java.time.ZoneId.of(id), false)
        }
    }

    private fun requestZone(travel: Boolean) {
        if (!unlocked || screen != Screen.GROUPS) return
        if (!zoneFinder.permitted()) {
            requestedTravel = travel
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), ZONE_PERMISSION)
            return
        }
        val progress = settingsDialog().setMessage("Checking your approximate location…")
            .setNegativeButton("Cancel") { _, _ -> zoneFinder.cancel() }.setOnCancelListener { zoneFinder.cancel() }.show()
        zoneFinder.detect { zone ->
            if (!progress.isShowing || !unlocked || screen != Screen.GROUPS) return@detect
            progress.dismiss()
            when {
                zone != null -> confirmZone(zone, travel)
                travel && zoneFinder.permitted() -> confirmZone(ScheduleTime.zone, true, pendingFix = true)
                else -> toast("No clear zone found. The saved zone is unchanged.")
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code != ZONE_PERMISSION) return
        val travel = requestedTravel ?: return
        requestedTravel = null
        if (zoneFinder.permitted()) requestZone(travel)
        else toast("Location is off. You can choose a fixed zone.")
    }

    private fun confirmZone(zone: java.time.ZoneId, travel: Boolean, pendingFix: Boolean = false) {
        if (!unlocked || screen != Screen.GROUPS) return
        val mode = if (travel) "Follow my location" else "Fixed zone"
        val code = if (approval.enabled) pinField("Authenticator code") else null
        val now = ScheduleTime.now(zone)?.let { TimeWindow.format(it.toLocalTime(), resources.configuration.locales[0], DateFormat.is24HourFormat(this)) }
        val dialog = settingsDialog().setTitle("Use ${zone.id}?").setView(ScrollView(this).apply {
            addView(column().apply {
                setPadding(dp(22), dp(6), dp(22), dp(6))
                if (pendingFix) addView(optionNote("No clear location yet. Keep this zone until the browser detects one."))
                addView(text(mode + (now?.let { " · $it" } ?: "") + "\nApplies to all time groups. Used minutes carry over. Existing pauses keep their deadlines.", 16f))
                if (code != null) {
                    addView(optionNote("Confirm this zone and mode with your trusted partner before using a code."))
                    addView(code)
                }
            })
        }).setPositiveButton("Use zone", null).setNegativeButton("Cancel", null).show()
        if (code != null) approval.reserve("zone:$travel:${zone.id}")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!unlocked || screen != Screen.GROUPS || !dialog.isShowing || (code != null) != approval.enabled) return@setOnClickListener
            if (code != null) {
                val problem = runCatching { approval.confirmZone(zone.id, travel, code.text.toString(), waitingClock()) }
                    .getOrElse { "Authenticator unavailable." }
                if (problem != null) { code.text.clear(); code.error = problem; return@setOnClickListener }
            }
            if (!BrowserClock.select(this, zone, travel)) return@setOnClickListener toast("Couldn’t save the schedule zone.")
            store.review.changed("Schedule time zone · $mode · ${zone.id}")
            closeAdminDialogs()
            draw()
        }
    }

    private fun timeGroupsSection(s: Settings) = column().apply {
        val mode = when {
            !BrowserClock.followsLocation(context) -> "Fixed"
            !zoneFinder.permitted() -> "Location off · keeping last zone"
            else -> "Follow my location"
        }
        val time = ScheduleTime.now()?.let { TimeWindow.format(it.toLocalTime(), resources.configuration.locales[0], DateFormat.is24HourFormat(context)) }
        val status = mode + " · " + ScheduleTime.zone.id + " · " + (time ?: "Waiting for network time")
        if (unlocked) addView(destination("Schedule time zone", status, ::zoneOptions))
        else addView(optionNote(status))
        if (time == null) addView(optionNote(ScheduleTime.UNAVAILABLE))
        if (unlocked) addView(Ui.button(this@SettingsActivity, "Add time group") { editGroup(s) })
        else addView(unlockButton())
        if (s.timeGroups.isEmpty()) addView(empty("No time groups yet."))
        else addView(optionNote("Groups can run at the same time. Each can have its own daily limit. Only one group can schedule general access."))
        val limits = store.dailyLimits(s)
        s.timeGroups.mapNotNull { it.pause?.until }.minOrNull()?.let { refreshAt(it) }
        for (group in s.timeGroups) {
            val allows = s.hours.values.count { it == group.name }
            val blocks = s.blockHours.values.count { it == group.name }
            val uses = listOfNotNull(
                "General access".takeIf { s.generalAccessGroup == group.name },
                count(allows, "allowlist entry", "allowlist entries").takeIf { allows > 0 },
                count(blocks, "block", "blocks").takeIf { blocks > 0 },
            ).joinToString(" · ").ifEmpty { "No assignments" }
            val shared = group.activeLimit?.let { limits?.remainingMinutes(group.name)?.let { left -> "$left of ${it.minutes} min left today" }
                ?: "Waiting for network time" }
            val note = (listOfNotNull(group.pause?.let(::pauseLabel), uses, shared) + group.windows.map(::windowLabel)).joinToString("\n")
            if (unlocked) addView(row(group.name, note, Ui.button(this@SettingsActivity, "Edit") { editGroup(s, group) }
                .apply { contentDescription = "Edit ${group.name}" }))
            else addView(row(group.name, note))
        }
    }

    private fun windowLabel(window: TimeWindow) = window.label(resources.configuration.locales[0], DateFormat.is24HourFormat(this))

    private fun memberPicker(s: Settings, group: TimeGroup?, members: MutableSet<String>): View {
        val owners = s.owners().sortedBy { Settings.ownerName(it).lowercase() }
        fun label() = "Sites and pages · ${members.size}"
        lateinit var picker: android.widget.Button
        picker = Ui.button(this, label()) {
            val checked = BooleanArray(owners.size) { owners[it] in members }
            val labels = owners.map { owner ->
                val other = s.hours[owner]?.takeIf { it != group?.name }
                owner.removePrefix("https://") + if (other == null) "" else "\nMove from $other"
            }
            settingsDialog().setTitle("Sites and pages")
                .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("Done") { _, _ ->
                    members.clear()
                    owners.filterIndexedTo(members) { i, _ -> checked[i] }
                    picker.text = label()
                }.setNegativeButton("Cancel", null).show()
        }
        return picker.apply { isEnabled = owners.isNotEmpty() }
    }

    private fun editGroup(
        s: Settings, group: TimeGroup? = null, initialMember: String? = null, onCancel: () -> Unit = {}, beforeSave: () -> Unit = {},
        assign: (Settings, TimeGroup) -> Settings = { updated, _ -> updated },
    ) {
        val name = field("Group name, e.g. After school").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(group?.name.orEmpty())
        }
        val status = text("", 14f).apply { setTextColor(Ui.RED); visibility = View.GONE }
        val rows = column()
        val windows = group?.windows.orEmpty().toMutableList()
        fun drawWindows() {
            rows.removeAllViews()
            if (windows.isEmpty()) rows.addView(empty("Optional for allowlist entries."))
            for ((i, window) in windows.withIndex()) {
                rows.addView(row(windowLabel(window), "", Ui.button(this, "Edit") {
                    editWindow(window) { windows[i] = it; drawWindows() }
                }, Ui.button(this, "Remove") { windows.removeAt(i); drawWindows() }))
            }
        }
        drawWindows()
        val members = s.hours.filterValues { it == group?.name }.keys.toMutableSet()
        initialMember?.let { members.add(it) }
        val body = column().apply {
            setPadding(dp(22), 0, dp(22), dp(12))
            addView(name)
            addView(status)
            addView(memberPicker(s, group, members))
        }
        val readLimit = dailyLimitFields(body, group?.limit)
        body.apply {
            addView(heading("Windows"))
            addView(rows)
            addView(Ui.button(this@SettingsActivity, "Add window") { editWindow(null) { windows += it; drawWindows() } })
        }
        val editor = ScrollView(this).apply { addView(body) }
        val dialog = settingsDialog().setTitle(if (group == null) "New time group" else "Edit time group")
            .setView(editor)
            .setNegativeButton("Cancel") { _, _ -> onCancel() }.setPositiveButton("Save", null).apply {
                if (group != null) setNeutralButton("Delete", null)
            }.setOnCancelListener { onCancel() }.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!unlocked) { dialog.dismiss(); return@setOnClickListener }
                val edited = TimeGroup(name.text.toString().trim(), windows.toList(), readLimit())
                val changed = assign(s.editingGroup(group, edited, members), edited)
                val problem = changed.problem()
                if (problem != null) {
                    status.visibility = View.VISIBLE
                    status.text = problem
                    editor.smoothScrollTo(0, 0)
                }
                else { dialog.dismiss(); change(s, changed, beforeSave = beforeSave) }
            }
            if (group != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (s.usesGroup(group.name)) {
                    status.visibility = View.VISIBLE
                    status.setText(R.string.time_group_in_use)
                    editor.smoothScrollTo(0, 0)
                }
                else { dialog.dismiss(); change(s, s.copy(timeGroups = s.timeGroups - group)) }
            }
        }
        if (group == null) showGroupDialog(s, dialog, "Add time group", onCancel) else dialog.show()
    }

    private fun editWindow(window: TimeWindow?, save: (TimeWindow) -> Unit) {
        var start = window?.start ?: LocalTime.of(8, 0)
        var stop = window?.stop ?: LocalTime.of(17, 0)
        val locale = resources.configuration.locales[0]
        val is24Hour = DateFormat.is24HourFormat(this)
        val status = text("", 14f).apply { setTextColor(Ui.RED) }
        fun pick(value: LocalTime, onPick: (LocalTime) -> Unit) {
            TimePickerDialog(this, { _, hour, minute -> onPick(LocalTime.of(hour, minute)) },
                value.hour, value.minute, is24Hour).also { adminDialogs.add(it) }.show()
        }
        val startButton = Ui.button(this, "") { }
        val stopButton = Ui.button(this, "") { }
        fun labels() {
            startButton.text = getString(R.string.time_window_start, TimeWindow.format(start, locale, is24Hour))
            val stopLabel = if (stop < start) R.string.time_window_stop_next_day else R.string.time_window_stop
            stopButton.text = getString(stopLabel, TimeWindow.format(stop, locale, is24Hour))
        }
        labels()
        startButton.setOnClickListener { pick(start) { start = it; labels() } }
        stopButton.setOnClickListener { pick(stop) { stop = it; labels() } }
        val days = DayOfWeek.values().associateWith { day ->
            CheckBox(this).apply {
                text = day.getDisplayName(TextStyle.FULL, locale)
                setTextColor(Ui.INK)
                isChecked = day in (window?.days ?: TimeWindow.weekdays)
            }
        }
        val body = column().apply {
            setPadding(dp(22), 0, dp(22), dp(12))
            addView(startButton)
            addView(stopButton)
            addView(status)
            addView(heading("Days the window starts"))
            val allDays = Ui.button(this@SettingsActivity, "") {
                val check = days.values.any { !it.isChecked }
                days.values.forEach { it.isChecked = check }
            }
            fun updateDays() {
                allDays.text = if (days.values.all { it.isChecked }) "Deselect all days" else "Select all days"
            }
            addView(allDays)
            days.values.forEach { day ->
                day.setOnCheckedChangeListener { _, _ -> updateDays() }
                addView(day)
            }
            updateDays()
        }
        val editor = ScrollView(this).apply { addView(body) }
        val dialog = settingsDialog().setTitle(if (window == null) "Add window" else "Edit window")
            .setView(editor)
            .setNegativeButton("Cancel", null).setPositiveButton("Save window", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val edited = TimeWindow(days.filterValues { it.isChecked }.keys, start, stop)
                val problem = edited.problem()
                if (problem != null) {
                    status.text = problem
                    editor.smoothScrollTo(0, 0)
                }
                else { dialog.dismiss(); save(edited) }
            }
        }
        dialog.show()
    }

    private fun pauseLabel(pause: GroupPause) = pause.until?.let {
        "Paused until " + Ui.openingTime(this, it.atZone(ScheduleTime.zone).toLocalDateTime())
    } ?: "Paused until resumed with the PIN"

    private fun blockListSection(s: Settings) = column().apply {
        val actions = s.blockListActions(unlocked, store.settings() != null, intent.getStringExtra(HOST_TO_BLOCK),
            intent.getStringExtra(PAGE_TO_BLOCK), ::blockOpening)
        if (actions == null) {
            addView(optionNote("Your trusted partner can pause access or block an address."))
        } else {
            val block = actionRow(R.drawable.ic_block, "Block", "Stays blocked until removed with the PIN") {
                chooseBlockTarget(s, actions, pause = false)
            }
            if (actions.canPause) {
                val pause = actionRow(R.drawable.ic_pause, "Pause", actions.pauseDetail) {
                    chooseBlockTarget(s, actions, pause = true)
                }
                addView(section(pause, block))
            } else {
                addView(section(block))
            }
        }
        val temporary = s.temporaryBlocks()
        val paused = s.timeGroups.filter { it.pause != null }
        addView(listTools(resume = temporary.isNotEmpty() || paused.isNotEmpty()))
        if (paused.isNotEmpty()) {
            addView(heading("Paused time groups"))
            paused.mapNotNull { it.pause?.until }.minOrNull()?.let { refreshAt(it) }
            for (group in paused) {
                val note = pauseLabel(group.pause!!)
                val keep = if (actions != null && group.pause.until != null)
                    pauseButton("Keep paused", group.name) { confirmGroupPause(s, group) } else null
                addView(pausedEntry(group.name, note, keep) {
                    settingsDialog().setTitle("Resume ${group.name}?")
                        .setMessage("The saved hours, remaining daily minutes and all other blocks still apply.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Resume") { _, _ ->
                            val list = store.list() ?: return@setPositiveButton
                            if (unlocked && list.group(group.name) == group) change(list, list.withGroupPause(group, null))
                            else draw()
                        }.show()
                })
            }
        }
        if (temporary.isNotEmpty()) {
            val blocks = temporary.entries.sortedBy { it.value }
            refreshAt(blocks.first().value)
            addView(heading("Paused sites and pages"))
            for ((r, end) in blocks) {
                val local = end.atZone(ScheduleTime.zone).toLocalDateTime()
                val note = "${r.blockNote()} · Until ${Ui.openingTime(this@SettingsActivity, local)}"
                val block = if (actions != null && !s.explicitlyBlocks(r))
                    pauseButton("Block instead", "${r.name} ${r.blockNote()}") {
                        confirmBlock(r, move = false, replacePause = end)
                    } else null
                addView(pausedEntry(entryLabel(r), note, block) {
                    settingsDialog().setTitle("Resume ${r.name}?")
                        .setMessage("${r.blockScope()}\n\nAll other rules will still apply.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Resume") { _, _ ->
                            val list = store.list() ?: return@setPositiveButton
                            if (unlocked && list.temporaryBlocks()[r] == end)
                                change(list, list.withoutTemporaryBlock(r))
                            else draw()
                        }.show()
                })
            }
        }
        val count = s.blockedSites.size + s.blockedPages.size
        if (count == 0) {
            if (temporary.isEmpty() && paused.isEmpty()) addView(empty("No active pauses or saved blocks.").apply {
                setPadding(0, dp(18), 0, 0)
            })
            return@apply
        }
        addListHeading(this, count, blocked = true)
        // A person taking a break need not see old addresses. The full list stays editable with the PIN.
        if (!unlocked && !showBlockedAddresses) return@apply
        for (r in s.orderedEntries(blocked = true, alphabetical = alphabetical(true))) {
            val group = s.blockHours[r.listKey]
            val status = if (group == null) "Always blocked" else "Blocked during $group"
            val note = "${r.blockNote()} · $status"
            if (unlocked) addView(entryRow(r, note, listMenu("Block options for ${r.name} ${r.blockNote()}") { blockOptions(s, r) }))
            else addView(entryRow(r, note))
        }
    }

    private fun chooseGroupPause(s: Settings, groups: List<TimeGroup>, url: String?) {
        if (groups.size == 1) return confirmGroupPause(s, groups.single())
        val address = url?.let { Allowlist.parseAddress(it, false) }
        val here = if (url == null || address == null) emptySet()
            else if (!s.listsAddress(url)) setOfNotNull(s.generalAccessGroup)
            else s.timedAllows().filter { it.matches(address) }.mapTo(mutableSetOf()) { it.group.name }
        val choices = groups.sortedBy { it.name !in here }
        val labels = choices.map { it.name + if (it.name in here) " · This page" else "" }
        settingsDialog().setTitle("Pause a time group").setItems(labels.toTypedArray()) { _, i ->
            confirmGroupPause(s, choices[i])
        }.setNegativeButton("Cancel", null).show()
    }

    private fun confirmGroupPause(s: Settings, group: TimeGroup) {
        val now = ScheduleTime.now() ?: return toast(ScheduleTime.UNAVAILABLE)
        val end = group.pauseEnd(now)
        val members = s.hours.values.count { it == group.name }
        val scope = listOfNotNull(
            count(members, "allowlist entry", "allowlist entries").takeIf { members > 0 },
            "general access to off-list sites".takeIf { s.generalAccessGroup == group.name },
        ).joinToString(" and ")
        val body = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(text("This pauses $scope. The schedule, used minutes and existing blocks stay in place. " +
                "Your trusted partner can resume the group early from the Block list.", 16f))
        }
        val dialog = settingsDialog().setTitle("Pause ${group.name}?")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Cancel", null).create()
        fun pause(until: ZonedDateTime?) {
            dialog.dismiss()
            val list = store.settings()
            if (list != s || (!unlocked && !s.userMayBlock) || (until != null && ScheduleTime.now()?.let(group::pauseEnd) != until)) {
                toast("The group or its hours changed. Choose the pause again.")
                draw()
                return
            }
            change(s, s.withGroupPause(group, GroupPause(until?.toInstant())))
        }
        if (end != null) {
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            val label = if (end == midnight) "Pause until midnight" else "Pause until next opening"
            body.addView(destination(label, "Resumes " + Ui.openingTime(this, end.toLocalDateTime())) { pause(end) })
        }
        body.addView(destination("Pause until resumed with the PIN", "Keep paused across scheduled openings.") { pause(null) })
        dialog.show()
    }

    private fun Request.blockNote() = when (this) {
        is Request.Site -> if (entry.subdomains) "Includes subdomains" else "Exact host only"
        is Request.Page -> page.shown
        is Request.Extra -> note
    }

    private fun Request.blockScope() = when {
        this is Request.Site -> "$name\n" + if (entry.subdomains) "All pages on this site and its subdomains."
            else "All pages on this exact host only."
        this !is Request.Page -> "$name $note"
        page.query.isNotEmpty() -> page.url
        page.path == "/" -> "${page.url}\nHomepage only."
        else -> "${page.url}\nIncludes pages under this path."
    }

    /** A site can span several schedules. Use the page that was open when Settings was entered. */
    private fun blockOpening(): ZonedDateTime? {
        val url = intent.getStringExtra(PAGE_TO_BLOCK) ?: return null
        if (Allowlist.parseAddress(url, false)?.host != intent.getStringExtra(HOST_TO_BLOCK)) return null
        return currentPolicy().pauseEnd(url)
    }

    /** Choose the duration first, then show the available scopes. */
    private fun chooseBlockTarget(s: Settings, actions: BlockListActions, pause: Boolean) {
        val opening = if (pause) actions.opening else null
        val url = intent.getStringExtra(PAGE_TO_BLOCK)
        if (pause && opening == null) return chooseGroupPause(s, actions.groups, url)
        if (!pause && actions.targets.isEmpty()) return askWhatToBlock(s)

        val body = column().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val dialog = settingsDialog().setTitle(if (pause) "What would you like to pause?" else "What would you like to block?")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Cancel", null).create()
        for (target in actions.targets) {
            val scope = if (target.entry.subdomains) "This site" else "This host"
            body.addView(destination(scope, "${target.name} · ${target.blockNote()}") {
                dialog.dismiss()
                confirmBlock(target, move = false, opening = opening)
            })
        }
        if (pause && actions.page != null) {
            val target = actions.page
            body.addView(destination("This page", target.page.url) {
                dialog.dismiss()
                confirmBlock(target, move = false, opening = opening)
            })
        }
        if (pause && actions.groups.isNotEmpty()) {
            body.addView(destination("A time group", "Choose the group and when it resumes") {
                dialog.dismiss()
                chooseGroupPause(s, actions.groups, url)
            })
        } else if (!pause) {
            body.addView(destination("Enter an address", "A site, host or single page") {
                dialog.dismiss()
                askWhatToBlock(s)
            })
        }
        dialog.show()
    }

    private fun blockOptions(s: Settings, r: Request) {
        settingsDialog().setTitle(Settings.ownerName(r.listKey))
            .setItems(arrayOf("Choose blocked hours", "Unblock")) { _, which ->
                when (which) {
                    0 -> chooseGroup(s, "Blocked hours", "Always blocked", s.blockHours[r.listKey]) { updated, group ->
                        updated.assigningBlock(r, group)
                    }
                    1 -> settingsDialog().setTitle("Remove this block?")
                        .setMessage("Any matching allow rule can apply again. To restore a moved entry, add it to the allowlist.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Unblock") { _, _ -> change(s, s.withoutBlock(r)) }.show()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun askWhatToBlock(s: Settings) {
        val field = field("example.org or example.org/page")
        val status = text("", 14f).apply { setTextColor(Ui.RED) }
        val dialog = settingsDialog().setTitle("Block an address").setView(column().apply {
            setPadding(dp(22), 0, dp(22), 0)
            addView(text("Enter a page address, example.org for that host only, or *.example.org to include subdomains.", 15f))
            addView(field)
            addView(status)
        }).setPositiveButton("Continue", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val r = s.blockTarget(field.text.toString(), requireAllowed = false)
                if (r == null) status.setText(R.string.block_address_invalid)
                else { dialog.dismiss(); confirmBlock(r, move = false) }
            }
        }
        dialog.show()
    }

    private fun confirmBlock(
        r: Request, move: Boolean, opening: ZonedDateTime? = null,
        fromAllowlist: Boolean = false, replacePause: java.time.Instant? = null,
    ) {
        val scope = r.blockScope()
        val title = when {
            opening != null -> "${opening.pauseAction()}?"
            replacePause != null -> "Block instead of reopening?"
            else -> "Add to Block list?"
        }
        val detail = when {
            move -> "This removes the entry from the allowlist and blocks it at all times."
            opening != null -> "This pause ends ${Ui.openingTime(this, opening.toLocalDateTime())}. " +
                "Changing the hours won’t end it early. Your trusted partner can resume it from the Block list."
            replacePause != null -> "This address will no longer reopen automatically. " +
                "It stays blocked until your trusted partner removes the block with the PIN."
            else -> "This address will stay blocked until your trusted partner removes the block with the PIN."
        }
        fun save(overrideConfirmed: Boolean) {
            val now = store.list() ?: Settings.starter
            if (!unlocked && !now.userMayBlock || move && r !in now.allowedEntries()) { draw(); return }
            if (replacePause != null && now.temporaryBlocks()[r] != replacePause) {
                toast("This pause has changed. Check the Block list again.")
                draw()
                return
            }
            if (!move && !overrideConfirmed && (now.overlapsAllowlist(r) || activeList().overlapsAllowlist(r))) {
                settingsDialog().setTitle("Override the allowlist?")
                    .setMessage("$scope\n\nThe block wins. The allowlist entry and its hours stay saved. " +
                        "They apply again when the restriction ends.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(if (opening == null) "Block anyway" else "Pause anyway") { _, _ -> save(true) }.show()
                return
            }
            if (opening == null) {
                if (change(now, now.withBlock(r, move = move))) toast("Added to Block list.")
                return
            }
            val host = intent.getStringExtra(HOST_TO_BLOCK)
            val freshEnd = when {
                fromAllowlist -> if (r in now.allowedEntries()) r.reviewUrl?.let { currentPolicy().pauseEnd(it) } else null
                r in now.currentBlockTargets(host) || r == now.currentPageTarget(host, intent.getStringExtra(PAGE_TO_BLOCK)) ->
                    blockOpening()
                else -> null
            }
            if (freshEnd != opening) {
                toast("The address or its hours changed. Choose the pause again.")
                draw()
                return
            }
            if (change(now, now.withTemporaryBlock(r, opening.toInstant())))
                toast("Paused until ${Ui.openingTime(this, opening.toLocalDateTime())}.")
        }
        settingsDialog().setTitle(title)
            .setMessage("$scope\n\n$detail")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (opening == null) "Block" else "Pause") { _, _ -> save(false) }.show()
    }

    // ---- saving and loading a copy ------------------------------------------------------------------

    /** Android's own picker: where to save the copy, or which file to load. */
    private fun pickFile(what: Int) {
        val date = java.time.LocalDate.now()
        val name = when (what) {
            SAVE -> "allowlist-$date.md"
            VERSES_SAVE -> "verses-$date.md"
            SAVE_ENGINE_NOTICES -> "GECKOVIEW-NOTICES.zip"
            else -> null
        }
        val pick = if (name == null) Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            else Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType(if (what == SAVE_ENGINE_NOTICES) "application/zip" else "text/markdown")
                .putExtra(Intent.EXTRA_TITLE, name)
        pick.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION") startActivityForResult(pick, what)
        } catch (e: android.content.ActivityNotFoundException) {
            toast("This phone has no file picker.")
        }
    }

    @Deprecated("startActivityForResult is enough for one picker")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val download = if (requestCode == SAVE_DOWNLOAD) downloadToExport.also { downloadToExport = null } else null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            SAVE -> saveCopy(uri)
            LOAD -> importCopy(uri)
            VERSES_SAVE -> saveVerses(uri)
            VERSES_LOAD -> loadVerses(uri)
            SAVE_ENGINE_NOTICES -> saveEngineNotices(uri)
            SAVE_DOWNLOAD -> download?.let { exportDownload(it, uri) }
        }
    }

    private fun saveEngineNotices(uri: Uri) {
        thread {
            val message = try {
                EngineLicences.writeArchive(this) {
                    contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("Could not open the chosen file")
                }
                "GeckoView notices saved."
            } catch (_: IOException) {
                "Couldn’t save the GeckoView notices."
            } catch (_: SecurityException) {
                "Couldn’t save the GeckoView notices."
            }
            runOnUiThread { toast(message) }
        }
    }

    private fun saveVerses(uri: Uri) {
        verseNote = try {
            val text = Verses.toMarkdown(ownVerses() ?: builtInVerses())
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            "Exported. Use the file as a template for your selection."
        } catch (e: Exception) {
            "Couldn't export the file."
        }
        draw()
    }

    private fun loadVerses(uri: Uri) {
        val text = try {
            readImport(uri)
        } catch (e: Exception) {
            verseNote = "Couldn't read that file. Use a Markdown file up to 200 KB."; draw(); return
        }
        val sections = Verses.parseMarkdown(text)
        verseNote = if (sections.isEmpty()) "No verses found in that file. Each verse needs a “### reference” " +
            "line with its text under it, inside a “## translation” section."
        else {
            setOwnVerses(text)
            val n = sections.sumOf { it.verses.size }
            "Imported $n ${if (n == 1) "verse" else "verses"} in " + sections.joinToString(" and ") { it.translation } + "." +
                sections.filter { it.notice.isBlank() && Verses.notice(it.translation).isEmpty() }
                    .takeIf { it.isNotEmpty() }?.let { m -> " No notice for " + m.joinToString(", ") { it.translation } +
                        ": add one if its publisher asks for it." }.orEmpty()
        }
        draw()
    }

    private fun saveCopy(uri: Uri) {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { null } ?: "?"
        val date = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy"))
        val marks = backupBookmarks()
        val text = ListFile.encode(store.settings(), store.pending(), store.requests(), date, version, marks, store.requestInfo())
        saveNote = try {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            if (marks.isEmpty()) "Exported." else "Exported, with ${count(marks.size, "bookmark", "bookmarks")}."
        } catch (e: Exception) {
            "Couldn't export the file."
        }
        draw()
    }

    /**
     * Read the picked copy now and hold it in memory until the trusted partner authorizes the import.
     */
    private fun importCopy(uri: Uri) {
        val text = try {
            readImport(uri, MAX_BACKUP)
        } catch (e: Exception) {
            listNote = "Couldn't read that file. Use a Markdown file up to 1 MB."; listNoteIsProblem = true; draw(); return
        }
        val c = ListFile.decode(text)
        if (unlocked) { chooseList(c); return }
        heldImport = c
        pinReturn = Screen.COPIES
        screen = Screen.ADMIN
        listNote = "Enter the PIN to finish importing the copy you picked."
        listNoteIsProblem = false
        draw(resetScroll = true)
    }

    /** The bookmarks a copy includes: all of them, unless Include bookmarks was unticked. */
    private fun backupBookmarks(): List<Bookmark> =
        if (Ui.prefs(this).getBoolean(BACKUP_BOOKMARKS, true)) store.bookmarks() else emptyList()

    /** Which list in the copy to use. Says plainly whether it was saved, or why not. */
    private fun chooseList(c: ListFile.Contents) {
        if (!unlocked) return
        if (c.lists.isEmpty()) { importList(c, replace = false); return }
        var replace = false
        settingsDialog().setTitle("How should this copy be used?")
            .setSingleChoiceItems(arrayOf("Add selected sites and pages only\nKeep my current rules and hours", "Replace my lists and rules"), 0) { _, choice ->
                replace = choice == 1
            }.setNegativeButton("Cancel", null).setPositiveButton("Continue") { _, _ ->
                if (unlocked) importList(c, replace)
            }.show()
    }

    private fun selectAdditions(part: ListFile.Part, addBookmarks: () -> String) {
        val old = store.list() ?: Settings.starter
        val candidates = part.settings.allowedEntries().filter { !old.covers(it) && !old.explicitlyBlocks(it) }
        if (candidates.isEmpty()) {
            listNote = "No new unblocked sites or pages to add." + addBookmarks()
            draw()
            return
        }
        val checked = BooleanArray(candidates.size)
        val names = candidates.map { it.listKey + if (it is Request.Site && it.entry.subdomains) "\nIncludes subdomains" else "" }
        fun updateSelection(dialog: AlertDialog) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text = if (checked.all { it }) "Deselect all" else "Select all"
        }
        val dialog = settingsDialog().setTitle("Choose entries to add")
            .setMultiChoiceItems(names.toTypedArray(), checked) { d, i, on ->
                checked[i] = on
                updateSelection(d as AlertDialog)
            }
            .setNeutralButton("Select all", null)
            .setNegativeButton("Cancel", null).setPositiveButton("Add", null).show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val check = checked.any { !it }
            checked.fill(check)
            checked.indices.forEach { dialog.listView.setItemChecked(it, check) }
            updateSelection(dialog)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!unlocked) { dialog.dismiss(); return@setOnClickListener }
            val selected = candidates.filterIndexed { i, _ -> checked[i] }.map { it.listKey }.toSet()
            if (selected.isEmpty()) { toast("Choose at least one entry."); return@setOnClickListener }
            val current = store.list() ?: Settings.starter
            val merged = current.addingFrom(part.settings, selected)
            dialog.dismiss()
            if (change(current, merged)) {
                listNote = "Added " + count(merged.owners().size - current.owners().size, "entry", "entries") +
                    ". Your existing rules are unchanged." + addBookmarks()
                listNoteIsProblem = false
                draw()
            }
        }
    }

    private fun importList(c: ListFile.Contents, replace: Boolean) {
        fun addRequests() {
            if (c.requests.isNotEmpty()) {
                val pending = store.requests()
                store.saveRequests(pending + c.requests, c.details.filterKeys { it !in pending })
            }
        }
        // The copy's bookmarks are added to the ones here, never replacing them. Says how many were new.
        fun addBookmarks(): String {
            if (c.bookmarks.isEmpty()) return ""
            val before = store.bookmarks()
            val after = Bookmark.merge(before, c.bookmarks)
            if (after.size == before.size) return " Its bookmarks were already here."
            store.saveBookmarks(after)
            return " Added ${count(after.size - before.size, "bookmark", "bookmarks")}."
        }
        if (c.lists.isEmpty()) {
            addRequests()
            val marks = addBookmarks()
            listNote = when {
                c.requests.isNotEmpty() -> "No list in that file, but its requests were added to Requests.$marks"
                c.bookmarks.isNotEmpty() -> "No list in that file.$marks"
                else -> "That file has no list in it" + if (c.unreadable > 0) " that can be read." else "."
            }
            listNoteIsProblem = c.requests.isEmpty() && c.bookmarks.isEmpty()
            draw()
            return
        }
        val names = c.lists.map { "${it.name} (${ListFile.summary(it.settings)})" }.toTypedArray()
        var chosen = false
        // Adding sites is selective. A full restore includes the saved bookmarks by default.
        val withBookmarks = if (c.bookmarks.isEmpty()) null else CheckBox(this).apply {
            text = "Also add its ${count(c.bookmarks.size, "bookmark", "bookmarks")}"
            textSize = 16f
            setTextColor(Ui.INK)
            minHeight = dp(48)
            isChecked = replace
        }
        val chooser = settingsDialog()
            .setTitle(if (replace) "Replace with which list?" else "Add from which list?")
            .apply { withBookmarks?.let { setView(column().apply { setPadding(dp(20), dp(4), dp(20), 0); addView(it) }) } }
            .setItems(names) { _, i ->
                chosen = true
                val part = c.lists[i]
                if (!unlocked) return@setItems
                if (!replace) {
                    selectAdditions(part) { if (withBookmarks?.isChecked == true) addBookmarks() else "" }
                    return@setItems
                }
                val old = store.list() ?: Settings.starter
                val new = part.settings.keepingLimitIds(old)
                fun save(optOut: Boolean = false) {
                    if (!change(old, new, recordOrder = false, beforeSave = { saveSafeBrowsingOptOut(optOut) })) {
                        listNote = "“${part.name}” wasn't imported: $listNote"
                        draw()
                        return
                    }
                    addRequests()
                    val marks = if (withBookmarks?.isChecked == true) addBookmarks() else ""
                    val opens = if (store.tick(waitingClock()) != null) "It opens when the first ${Waiting.HOURS} hours are up."
                        else "It's in effect now."
                    listNote = "Imported and saved “${part.name}” (${ListFile.summary(part.settings)}). $opens$marks" +
                        if (c.unreadable > 0) " Part of the file couldn't be read and was left out." else ""
                    listNoteIsProblem = false
                    draw()
                }
                // The file may be old or edited by hand, so the trusted partner sees what it changes first.
                val changes = AdminReview.changes(old, new)
                // A copy that turns general access on asks the trusted partner first, as Browser mode does.
                settingsDialog().setTitle("Replace your lists and rules?")
                    .setMessage("This will replace your allowlist, blocks, schedules and site rules with “${part.name}”.\n\n" +
                        if (changes.isEmpty()) "Nothing would change." else "What changes:\n" + changes.joinToString("\n") { "• $it" })
                    .setNegativeButton("Cancel", null).setPositiveButton("Replace") { _, _ ->
                        if (unlocked) {
                            if (old.generalAccessGroup == null && new.generalAccessGroup != null)
                                confirmGeneralAccess(new, ::save) { draw() }
                            else save()
                        }
                    }.show()
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                if (chosen) return@setOnDismissListener
                listNote = "Nothing was imported."
                listNoteIsProblem = true
                draw()
            }
            .create()
        val hasSchedule = replace && c.lists.any { it.settings.timeGroups.isNotEmpty() }
        if (hasSchedule) showGroupDialog(store.list() ?: Settings.starter, chooser, "Review backup") else chooser.show()
    }

    private fun readImport(uri: Uri, maxBytes: Int = MAX_FILE): String =
        requireNotNull(contentResolver.openInputStream(uri)).use { ListFile.readText(it, maxBytes) }

    // ---- BROWSER ------------------------------------------------------------------------------------

    // ---- Browser -------------------------------------------------------------------------------

    private fun browserDirectory() = column().apply {
        val prefs = Ui.prefs(this@SettingsActivity)
        fun link(page: BrowserPage, icon: Int, detail: String) = actionRow(icon, page.label, detail) {
            browserScroll = scroll.scrollY
            openScreen(Screen.BROWSER, page)
        }
        val theme = Ui.themeChoice(this@SettingsActivity)
        val palette = if (theme.mode != BrowserTheme.Mode.LIGHT && theme.pureBlack) " · Pure black" else ""
        val bar = if (prefs.getBoolean("bar-bottom", false)) "Bottom" else "Top"
        addView(section(
            link(BrowserPage.APPEARANCE, R.drawable.ic_tune, theme.mode.label + palette + " · Text size"),
            link(BrowserPage.ADDRESS_BAR, R.drawable.ic_find, "$bar · Gestures and search"),
            link(BrowserPage.TABS, R.drawable.ic_duplicate, if (TAB_PREVIEWS_AVAILABLE) "Reader, previews and cookies" else "Reader and cookies"),
            link(BrowserPage.NEW_TAB, R.drawable.ic_app, "Frequent sites and bookmark order"),
        ))
        addView(section(
            link(BrowserPage.PRIVACY, R.drawable.ic_shield, "Secure DNS and tracking protection"),
            link(BrowserPage.MEDIA, R.drawable.ic_speech_resume, "Playback, quality and captions"),
            link(BrowserPage.VERSES, R.drawable.ic_reader, "Daily passage and verse files"),
        ), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
    }

    private fun browserDetails(page: BrowserPage) = when (page) {
        BrowserPage.APPEARANCE -> appearanceSettings()
        BrowserPage.ADDRESS_BAR -> addressSettings()
        BrowserPage.TABS -> tabSettings()
        BrowserPage.NEW_TAB -> newTabSettings()
        BrowserPage.PRIVACY -> privacySettings()
        BrowserPage.MEDIA -> mediaSettings()
        BrowserPage.VERSES -> verseSettings()
    }

    private fun optionNote(copy: String) = text(copy, 14f).apply { setTextColor(Ui.GREY) }

    /** Build only the open page. A switch or a chooser still saves its own preference immediately. */
    private fun settingsPanel() = column().apply {
        background = Ui.rounded(context, Ui.SAND, radius = 16, stroke = Ui.LINE.takeIf { Ui.black })
        setPadding(dp(14), dp(8), dp(14), dp(14))
    }

    private fun appearanceSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val theme = Ui.themeChoice(this)
        fun saveTheme(next: BrowserTheme) {
            // Save both settings together so changing modes keeps the chosen dark background.
            prefs.edit().putString(BrowserTheme.MODE_PREF, next.mode.key)
                .putBoolean(BrowserTheme.BLACK_PREF, next.pureBlack).apply()
            // Light and Follow system can look the same but show different controls.
            if (Ui.paletteFor(this) == Ui.palette) draw() else recreate()
        }

        box.addView(heading("Theme"))
        val panel = settingsPanel()
        box.addView(panel)
        panel.addView(choice(BrowserTheme.Mode.entries.map { it.key to it.label }, theme.mode.key) { key ->
            saveTheme(theme.copy(mode = BrowserTheme.Mode.entries.first { it.key == key }))
        })
        if (theme.mode != BrowserTheme.Mode.LIGHT) {
            panel.addView(switch("Use pure black in dark mode", theme.pureBlack) { on ->
                saveTheme(theme.copy(pureBlack = on))
            })
            panel.addView(optionNote("Turn off for dark gray backgrounds."))
        }
        if (Ui.black) box.addView(OledBackgrounds.controls(this))

        box.addView(heading("Web text size"))
        val sizes = listOf(0 to "Follow phone", 85 to "85%", 100 to "100%", 125 to "125%", 150 to "150%")
        val selectedSize = sizes.firstOrNull { it.first == prefs.getInt("web-text-size", 0) } ?: sizes.first()
        box.addView(Ui.button(this, selectedSize.second) {
            settingsDialog().setTitle("Web text size")
                .setSingleChoiceItems(sizes.map { it.second }.toTypedArray(), sizes.indexOf(selectedSize)) { dialog, index ->
                    prefs.edit().putInt("web-text-size", sizes[index].first).apply()
                    dialog.dismiss()
                    draw()
                }
                .setNegativeButton("Cancel", null).show()
        })
        return box
    }

    private fun addressSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val panel = settingsPanel()
        box.addView(panel)
        panel.addView(switch("Hide address bar when scrolling", prefs.getBoolean(BrowserScroll.HIDE, true)) {
            prefs.edit().putBoolean(BrowserScroll.HIDE, it).apply()
        })
        panel.addView(switch("Pull down to reload", prefs.getBoolean(BrowserScroll.PULL, true)) {
            prefs.edit().putBoolean(BrowserScroll.PULL, it).apply()
        })
        val bottom = prefs.getBoolean("bar-bottom", false)
        val bottomNote = optionNote("Easier to reach with the keyboard open.").apply {
            visibility = if (bottom) View.VISIBLE else View.GONE
        }
        panel.addView(choice(listOf("top" to "At the top", "bottom" to "At the bottom"), if (bottom) "bottom" else "top") { v ->
            val atBottom = v == "bottom"
            prefs.edit().putBoolean("bar-bottom", atBottom).commit()
            bottomNote.visibility = if (atBottom) View.VISIBLE else View.GONE
        })
        panel.addView(bottomNote)
        val swiping = prefs.getBoolean(TabSwipe.ENABLED, true)
        val reversed = prefs.getBoolean(TabSwipe.REVERSED, false)
        fun swipeHint(reverse: Boolean) = (if (reverse) "Swipe left to move farther from the bar in Tabs, right to move closer."
            else "Swipe right to move farther from the bar in Tabs, left to move closer.") +
            " Start on the address bar or its thin line. Slide back to cancel."
        val directions = optionNote(swipeHint(reversed))
        val swipeOptions = column().apply {
            setPaddingRelative(dp(16), 0, 0, 0)
            visibility = if (swiping) View.VISIBLE else View.GONE
            addView(switch("Reverse swipe direction", reversed) {
                prefs.edit().putBoolean(TabSwipe.REVERSED, it).apply()
                directions.text = swipeHint(it)
            })
            addView(directions)
        }
        panel.addView(switch("Switch tabs with a swipe", swiping) {
            prefs.edit().putBoolean(TabSwipe.ENABLED, it).apply()
            swipeOptions.visibility = if (it) View.VISIBLE else View.GONE
        })
        panel.addView(swipeOptions)
        panel.addView(switch("Complete addresses as you type", prefs.getBoolean(AddressCompletion.PREF, true)) {
            prefs.edit().putBoolean(AddressCompletion.PREF, it).commit()
        })
        panel.addView(Ui.foldText(this, "How completion works", "Fills in the rest of a site’s address from your list, open tabs, bookmarks and, with " +
            "history on, sites you’ve visited. Only addresses that can open now appear. Completion happens on this phone."))

        box.addView(heading("Address bar search"))
        val provider = AddressSearch.from(prefs.getString(AddressSearch.PREF, null))
        box.addView(choice(AddressSearch.entries.map { it.name to it.label }, provider.name) { selected ->
            prefs.edit().putString(AddressSearch.PREF, selected).apply()
        })
        box.addView(optionNote("The browser sends search terms only when you submit a search during general access and your rules allow the provider. " +
            "Choose Address only to turn off search."))
        box.addView(Ui.button(this, "Edit menu") { editMenu(this, MenuLayout.read(prefs.getString(MenuLayout.KEY, null))) {} })
        box.addView(DefaultBrowser.control(this, "In Android Settings, open Apps › Default apps › Browser app and choose Allowlist Browser.", false))
        return box
    }

    private fun tabSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val panel = settingsPanel()
        box.addView(panel)
        val previewOptions = column().apply { setPaddingRelative(dp(16), 0, 0, 0) }
        fun refreshPreviews() {
            previewOptions.visibility = if (SavedPreviews.available(prefs)) View.VISIBLE else View.GONE
            if (!SavedPreviews.enabled(this)) SavedPreviews.clear(this)
        }
        panel.addView(switch("Reopen tabs from last time", prefs.getBoolean("reopen-tabs", true)) {
            prefs.edit().putBoolean("reopen-tabs", it).commit()
            refreshPreviews()
        })
        panel.addView(newTabReaderSwitch(this))
        panel.addView(Ui.foldText(this, "Tab groups", "Hold the tab count or tap Groups in Tabs. Choose one or more groups for the same tab. " +
            "Select a group in Tabs to filter the list and swipe through its tabs. Choose All to see every tab. " +
            "Hold a group name to rename it, change its color or delete the group. Deleting a group leaves the tabs open."))
        if (TAB_PREVIEWS_AVAILABLE) {
            panel.addView(switch("Tab previews", prefs.getBoolean(TAB_PREVIEWS_PREF, TAB_PREVIEWS_DEFAULT)) {
                prefs.edit().putBoolean(TAB_PREVIEWS_PREF, it).apply()
                refreshPreviews()
            })
            panel.addView(optionNote("Hold a tab and slide to preview others. Lift to open or slide to Cancel."))
            previewOptions.addView(switch(SavedPreviews.LABEL, prefs.getBoolean(SavedPreviews.PREF, true)) {
                prefs.edit().putBoolean(SavedPreviews.PREF, it).commit()
                refreshPreviews()
            })
            previewOptions.addView(optionNote("Keep the ${PreviewFiles.MAX_SAVED} most recent opening pictures encrypted on this phone. " +
                "They can show personal details. Turning this off deletes saved pictures."))
            previewOptions.visibility = if (SavedPreviews.available(prefs)) View.VISIBLE else View.GONE
            panel.addView(previewOptions)
        }
        panel.addView(switch("Show temporary tab option", prefs.getBoolean(TEMPORARY_TABS_PREF, false)) {
            prefs.edit().putBoolean(TEMPORARY_TABS_PREF, it).apply()
        })
        panel.addView(text("In Tabs, use the arrow beside New tab to open a separate login. Closing the last temporary tab ends that session.", 14f)
            .apply { setTextColor(Ui.GREY) })
        panel.addView(switch("Copy URLs button in Tabs", prefs.getBoolean(COPY_URLS_PREF, false)) {
            prefs.edit().putBoolean(COPY_URLS_PREF, it).apply()
        })
        panel.addView(text("Copies the open tabs’ addresses as a Markdown list. Temporary tabs are excluded.", 14f).apply { setTextColor(Ui.GREY) })

        box.addView(heading("Site data"))
        box.addView(switch("Clear cookies and site data each time the browser starts", prefs.getBoolean("clear-on-start", false)) {
            prefs.edit().putBoolean("clear-on-start", it).commit()
            refreshPreviews()
        })
        box.addView(Ui.foldText(this, "What this does", "Sites forget you whenever the browser starts fresh: you're " +
            "signed out, and their saved settings and stored pages are gone. The restart after the list changes " +
            "doesn't clear anything."))
        box.addView(Ui.button(this, "Clear cookies and site data now") {
            settingsDialog()
                .setTitle("Clear cookies and site data?")
                .setMessage("You'll be signed out of every site, and open pages may need to be reloaded.")
                .setPositiveButton("Clear") { _, _ ->
                    SavedPreviews.clear(this)
                    val engine = MainActivity.engine()
                    if (engine == null) toast("Open the browser first.")
                    else engine.storageController.clearData(StorageController.ClearFlags.ALL)
                        .accept({ runOnUiThread { toast("Cleared.") } }, { runOnUiThread { toast("Couldn't clear everything.") } })
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        return box
    }

    private fun newTabSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val firstSection = StartFirst.of(prefs.getString(StartFirst.PREF, null))
        box.addView(Ui.button(this, "Show first · ${firstSection.label}") {
            settingsDialog().setTitle("Show first on the new tab page")
                .setSingleChoiceItems(StartFirst.entries.map { it.label }.toTypedArray(), firstSection.ordinal) { dialog, which ->
                    prefs.edit().putString(StartFirst.PREF, StartFirst.entries[which].pref).apply()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
        })
        box.addView(Ui.foldText(this, "Frequent", "With Save browsing history on, the new tab page lists up to ten " +
            "sites you come back to, each by the site’s name, opening its front page. Where your list opens only some " +
            "of a site’s pages, it opens the page you visit most there. Sites you visit on more days rank " +
            "higher than ones you visit many times in one day, and recent days count more. Only pages your list opens " +
            "are shown. Clear history clears it too."))
        val order = StartOrder.of(prefs.getString(StartOrder.PREF, null))
        box.addView(Ui.button(this, "Order · ${order.label}") {
            settingsDialog().setTitle("Order bookmarks and sites")
                .setSingleChoiceItems(StartOrder.entries.map { it.label }.toTypedArray(), order.ordinal) { dialog, which ->
                    prefs.edit().putString(StartOrder.PREF, StartOrder.entries[which].pref).apply()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
        })
        box.addView(Ui.button(this, "Reset most-used counts") {
            settingsDialog()
                .setTitle("Reset most-used counts?")
                .setMessage("Bookmarks and sites on the new tab page start again from no visits, so Most used first " +
                    "begins again from what you use next. Nothing else is cleared.")
                .setPositiveButton("Reset") { _, _ -> store.clearUsage(); toast("Counts reset.") }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        box.addView(text("Also on the new tab page: Reorder, beside the order.", 14f).apply { setTextColor(Ui.GREY) })
        return box
    }

    private fun privacySettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val dns = SecureDns.from(prefs.getString(SecureDns.KEY, null))
        box.addView(Ui.button(this, "Secure DNS · ${dns.label}") {
            settingsDialog().setTitle("Secure DNS")
                .setSingleChoiceItems(SecureDns.entries.map { it.label }.toTypedArray(), dns.ordinal) { dialog, which ->
                    prefs.edit().putString(SecureDns.KEY, SecureDns.entries[which].name).apply()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
        })
        box.addView(Ui.foldText(this, "How Secure DNS works", "A chosen provider receives domain lookups over HTTPS. " +
            "Sites may stop loading if that provider is blocked. Your network can still see destination IP addresses. " +
            "Use phone settings to follow Android’s DNS choices. Admin previews always use the phone’s DNS. Changes restart the browser."))
        box.addView(heading("Tracking protection"))
        fun privacy(key: String, default: Boolean, label: String, more: String? = null) {
            box.addView(switch(label, prefs.getBoolean(key, default)) {
                prefs.edit().putBoolean(key, it).commit()
                if (key == "private" && !SavedPreviews.enabled(this)) SavedPreviews.clear(this)
            })
            more?.let { box.addView(Ui.foldText(this, "What this does", it)) }
        }
        privacy(MainActivity.SKIP_REDIRECTS, true, "Skip tracking redirects", "Some links pass through a tracking " +
            "address first, such as google.com/url or l.facebook.com, which records the click and sends you on. " +
            "The browser goes straight to where the link leads. Those addresses are rarely on a list, so without " +
            "this such links stay closed even when the site they lead to is allowed.")
        privacy(MainActivity.REMOVE_TRACKING, true, "Remove tracking from links you open", "Takes out the parts of an " +
            "address that tell a site who clicked or shared it, such as fbclid, gclid or YouTube's si, before the " +
            "page opens. The page is the same. Campaign tags and referral codes stay; Copy clean link removes those too.")
        privacy(CookieNotices.PREF, true, "Hide cookie notices", "Hides the notices sites show about cookies and " +
            "consent, without answering them. Where one covers the page until you choose, the browser chooses the " +
            "refusal it offers, such as Reject all or Necessary only. It never accepts. Turn this off to answer them yourself.")
        box.addView(heading("Browser and site data"))
        val desktopEnabled = prefs.getBoolean(MainActivity.DESKTOP_ENABLED, true)
        val desktopDefault = switch("Ask for desktop sites in new tabs", prefs.getBoolean("desktop", false)) {
            prefs.edit().putBoolean("desktop", it).apply()
        }.apply { visibility = if (desktopEnabled) View.VISIBLE else View.GONE }
        box.addView(switch("Allow desktop mode", desktopEnabled) { enabled ->
            prefs.edit().putBoolean(MainActivity.DESKTOP_ENABLED, enabled).apply()
            desktopDefault.visibility = if (enabled) View.VISIBLE else View.GONE
        })
        box.addView(text(Ui.menuReference(this, "Open ⋮ and hold Reload to switch Desktop site on or off for this tab. Hold it again for rotation and Fit 16:9 game. Pinch to zoom and drag with two fingers to pan. Turning off desktop mode returns all tabs to mobile view.", 14f, Ui.GREY), 14f).apply {
            setTextColor(Ui.GREY)
        })
        box.addView(desktopDefault)
        box.addView(text("The browser restarts itself to apply the switches below when you go back to it.", 14f).apply {
            setTextColor(Ui.GREY); setPadding(0, dp(12), 0, 0)
        })
        privacy("gpc", true, "Ask sites not to sell or share my data (Global Privacy Control)",
            "Sends a signal with every visit. In some places sites must honor it by law; elsewhere it's a request.")
        privacy("webrtc-off", true, "Block WebRTC", "WebRTC lets pages connect directly to other devices, and it can " +
            "reveal your IP address even when other connections are hidden. Video calls are already off.")
        privacy("autoplay-off", true, "Block autoplay", "Video and sound start only when you tap play.")
        privacy("rfp", false, "Stronger fingerprint protection", "Makes this phone harder to tell apart from others by " +
            "its screen, fonts and settings. Some sites may break, and clocks on pages may show UTC instead of your time zone.")
        privacy("private", false, "Use temporary site data", "Cookies and site data last only until the browser " +
            "closes, so you're signed out of every site each time it starts. Bookmarks, open tabs and History are still kept.")
        // Only in builds with the makers' own Google key (see SafeBrowsing). One switch per browser
        // mode, each keeping its own choice. Its note stays open: Google asks that people see it
        // before turning this on.
        if (MainActivity.safeBrowsingAvailable) {
            box.addView(text(SafeBrowsing.SETTING, 16f).apply { setPadding(0, dp(12), 0, 0) })
            for (general in listOf(false, true)) {
                box.addView(switch(if (general) SafeBrowsing.SWITCH_GENERAL_ACCESS else SafeBrowsing.SWITCH_ALLOWLIST_ONLY,
                    MainActivity.safeBrowsingOn(this, general)) {
                    prefs.edit().putBoolean(SafeBrowsing.pref(general), it).commit()
                })
            }
            box.addView(text("Browser mode now: " + (if (activeList().generalAccessGroup != null) "General access" else
                "Allowlist only") + ".", 14f).apply { setTextColor(Ui.GREY) })
            box.addView(text(SafeBrowsing.SETTING_NOTE, 14f).apply { setTextColor(Ui.GREY); setPadding(0, dp(8), 0, 0) })
        }

        box.addView(Ui.foldText(this, "Always on", "• https only: plain http pages are upgraded or refused.\n" +
            "• Other sites see only the name of the site a link came from, never the page.\n" +
            "• Trackers are blocked, and each site's cookies are kept to that site.\n" +
            "• No site gets your location, camera, microphone or notifications.\n" +
            (if (MainActivity.safeBrowsingAvailable) "• Telemetry is off. Safe Browsing follows its switches under Privacy, " +
                "one per browser mode: by default on with general access, off with Allowlist only."
            else "• Safe Browsing and telemetry are off.") + " Sites on your list can still serve risky content."))
        return box
    }

    private fun mediaSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        box.addView(heading("Music"))
        box.addView(switch("Keep playing with the screen locked or in another app", prefs.getBoolean("background-audio", true)) {
            prefs.edit().putBoolean("background-audio", it).commit()
        })
        box.addView(Ui.foldText(this, "What this does", "Music from a listed page, such as a Bandcamp album, keeps " +
            "playing when the screen locks or you switch apps. The controls show on the lock screen and in the " +
            "pull-down, and headphone buttons work. Another app's music pauses it. Some sites, such as YouTube, " +
            "pause their videos when the screen locks. Off: sound stops when the browser leaves the screen, " +
            "except a video in the small window."))

        box.addView(heading("Playback buttons"))
        for (side in PlaybackSide.values()) {
            val choices = side.choices.map {
                if (it == side.track) "${it.label} when available" else "${kotlin.math.abs(it.seconds)} seconds"
            }.toTypedArray()
            val current = side.choices.indexOf(side.read(prefs))
            box.addView(Ui.button(this, "${side.title} · ${choices[current]}") {
                settingsDialog().setTitle(side.title).setSingleChoiceItems(choices, current) { dialog, which ->
                    side.save(prefs, side.choices[which])
                    if (MediaService.hasPlayed) MediaService.update(this)
                    FullScreenVideo.lent?.fill?.refresh()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        box.addView(text("Also used in YouTube full screen, picture-in-picture and with headphones. When a site doesn’t offer Previous or Next, " +
            "Back jumps 15 seconds and Forward jumps 30 seconds if the player allows it.", 14f).apply {
            setTextColor(Ui.GREY)
            setPadding(0, dp(8), 0, 0)
        })

        box.addView(heading("Video"))
        val quality = VideoQuality.cap(this)
        box.addView(Ui.button(this, "Video quality · up to ${VideoQuality.label(quality)}") {
            settingsDialog().setTitle("Highest video quality")
                .setSingleChoiceItems(VideoQuality.CHOICES.map { (if (it == 0) "" else "Up to ") + VideoQuality.label(it) }.toTypedArray(),
                    VideoQuality.CHOICES.indexOf(quality)) { dialog, which ->
                    prefs.edit().putInt(VideoQuality.PREF, VideoQuality.CHOICES[which]).apply()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
        })
        box.addView(Ui.foldText(this, "What this does", "Videos play at this quality or lower, which uses less data. " +
            "Below it, a site still lowers the quality on a slow connection. On YouTube, choosing a higher quality in " +
            "the video's own settings holds for that video. Other sites' players usually follow it, but some choose for " +
            "themselves. A change applies to pages opened or reloaded after it."))
        val captionSize = CaptionSize.read(prefs)
        box.addView(Ui.button(this, "YouTube caption size · ${captionSize.label}") {
            val choices = CaptionSize.entries.map { size ->
                android.text.SpannableString(size.label).apply {
                    setSpan(android.text.style.RelativeSizeSpan(size.pixels / CaptionSize.MEDIUM.pixels.toFloat()),
                        0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            settingsDialog().setTitle("YouTube caption size")
                .setSingleChoiceItems(choices.toTypedArray(), captionSize.ordinal) { dialog, which ->
                    prefs.edit().putString(CaptionSize.PREF, CaptionSize.entries[which].name).apply()
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
        })
        box.addView(switch("Wide videos at the top in full screen", prefs.getBoolean(VideoFill.TOP, false)) {
            prefs.edit().putBoolean(VideoFill.TOP, it).commit()
        })
        box.addView(Ui.foldText(this, "What this does", "With the phone upright (auto-rotate off), a wide video in " +
            "full screen sits at the top of the screen instead of the middle. Zoomed to fill with two fingers, it " +
            "covers the screen as before. With the phone turned sideways, nothing changes."))
        return box
    }

    private fun verseSettings(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val panel = settingsPanel()
        box.addView(panel)
        panel.addView(switch("Keep the same passage all day", prefs.getBoolean(DAILY_VERSE, false)) {
            prefs.edit().putBoolean(DAILY_VERSE, it).remove("verse-day").remove("verse-today").apply()
        })
        panel.addView(text("When off, each new tab gets a fresh passage. Pin a passage beside its reading link to keep it until you unpin it.", 14f).apply {
            setTextColor(Ui.GREY)
        })
        box.addView(heading("Verse files"))
        val own = ownVerses()
        val count = (own ?: builtInVerses()).sumOf { it.verses.size }
        box.addView(text((if (own != null) "Your verses" else "The built-in verses") + ": $count, in " +
            (own ?: builtInVerses()).joinToString(" and ") { it.translation } + ".", 15f))
        box.addView(Ui.button(this, "Export the verses (.md)") { pickFile(VERSES_SAVE) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        box.addView(Ui.button(this, "Import verses (.md)") { pickFile(VERSES_LOAD) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        box.addView(optionNote("In the file, put each translation’s copyright and permissions notice on its own Notice: line, before the first verse."))
        if (own != null) box.addView(Ui.button(this, "Back to the built-in verses") {
            setOwnVerses(null); verseNote = "Back to the built-in verses."; draw()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        if (verseNote.isNotEmpty()) box.addView(text(verseNote, 14f).apply { setTextColor(Ui.GREY) })
        box.addView(Ui.foldText(this, "How to display your own verses", "Export the Markdown file as a template. " +
            "Choose the passages you want to display, copy the wording from a published translation, and import your selection. " +
            "In the file, “## CSB” starts a translation, “Notice:” gives its publisher’s attribution, and " +
            "“### John 3:16” introduces the quoted text. Follow the publisher’s quotation terms and keep its attribution."))
        return box
    }

    // ---- small pieces -----------------------------------------------------------------------

    /** A field for a host plus "and its subdomains". Accepts "x.org", "*.x.org" or a pasted address. */
    private fun adder(hint: String, subdomainsByDefault: Boolean, add: (Entry) -> Unit): View {
        val field = field(hint)
        val subs = CheckBox(this).apply { text = "and its subdomains"; isChecked = subdomainsByDefault; setTextColor(Ui.INK) }
        val problem = text("", 14f).apply { setTextColor(Ui.RED); visibility = View.GONE }
        val button = Ui.button(this, "Add") {}
        button.setOnClickListener {
            val t = field.text.toString().trim()
            val e = if (t.startsWith("*.")) Entry.parse(t)
            else Allowlist.parseAddress(t)?.host?.let { Entry(it, subs.isChecked) }
            if (e == null) {
                problem.text = if (t.isEmpty()) "" else "“$t” isn't a site name (like example.org)."
                problem.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            } else add(e)
        }
        return column().apply {
            addView(LinearLayout(this@SettingsActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                addView(button)
            })
            addView(subs)
            addView(problem)
        }
    }

    /** A field for a page address. */
    private fun pageAdder(add: (Pages.Page) -> Unit): View {
        val field = field("https://example.org/album/name")
        val problem = text("", 14f).apply { setTextColor(Ui.RED); visibility = View.GONE }
        val button = Ui.button(this, "Add") {}
        button.setOnClickListener {
            val t = field.text.toString().trim()
            val p = Pages.Page.parse(t)
            problem.visibility = View.VISIBLE
            when {
                t.isEmpty() -> problem.visibility = View.GONE
                p != null -> add(p)
                Allowlist.parseAddress(t)?.let { Pages.pathOf(it.rest)?.trimEnd('/')?.isEmpty() } == true ->
                    problem.text = "That's a whole site. Add it under Sites, or paste the address of one page on it."
                else -> problem.text = "“$t” isn't a page address (like https://example.org/album/name)."
            }
        }
        return column().apply {
            addView(LinearLayout(this@SettingsActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                addView(button)
            })
            addView(problem)
        }
    }

    /**
     * Requests in groups, each under its own coloured heading and each row tagged the same way:
     * whole sites (blue), single pages (green), extra parts for something listed (grey). An asterisk
     * marks a request that also brings in a helper host (Bandcamp's bcbits.com), told at the end.
     */
    private fun requestList(
        box: LinearLayout, requests: List<Request>, issues: Map<Request, VisitProblem> = emptyMap(),
        actions: (Request) -> Array<View>,
    ) {
        val details = store.requestInfo()
        val groups = listOf(
            Triple("Whole sites", "SITE", Ui.BLUE) to requests.filterIsInstance<Request.Site>(),
            Triple("Single pages", "PAGE", Ui.GREEN) to requests.filterIsInstance<Request.Page>(),
            Triple("Extra parts", "PARTS", Ui.GREY) to requests.filterIsInstance<Request.Extra>(),
        )
        val helpers = mutableListOf<Entry>()
        for ((group, rs) in groups) {
            if (rs.isEmpty()) continue
            val (title, tag, color) = group
            box.addView(text("$title (${rs.size})", 18f).apply {
                setTypeface(typeface, Typeface.BOLD); setTextColor(color); setPadding(0, dp(12), 0, dp(2))
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            })
            for (r in rs) {
                val more = Request.helpers(r)
                helpers += more
                val info = details[r]
                box.addView(row(r.name + if (more.isEmpty()) "" else " *", r.note, tag = tag, tagColor = color))
                if (info != null) {
                    if (info.title.isNotBlank()) box.addView(text("Title · ${info.title}", 15f))
                    if (info.reason.isNotBlank()) box.addView(text("Reason · ${info.reason}", 15f).apply { setTextColor(Ui.GREY) })
                }
                issues[r]?.let { issue ->
                    box.addView(text(issue.message(this), 15f).apply { setTextColor(Ui.BLUE) })
                }
                box.addView(LinearLayout(this).apply {
                    gravity = Gravity.START
                    for (action in actions(r)) addView(action, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(5); topMargin = dp(5); bottomMargin = dp(8)
                    })
                })
            }
        }
        val also = helpers.distinct()
        if (also.isNotEmpty()) box.addView(text("* Also loads what it needs from " + also.joinToString(", ") {
            Settings.show(it) + " (" + KnownHosts.describe(it.host).label + ")"
        } + ". Only for pictures, scripts and sound; it never opens as a page.", 13f).apply {
            setTextColor(Ui.GREY); setPadding(0, dp(8), 0, 0)
        })
    }

    /** A small coloured label, such as SITE or PAGE. */
    private fun tagView(t: String, color: Int) = TextView(this).apply {
        text = t; textSize = 11f; letterSpacing = 0.08f
        setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(color)
        background = Ui.rounded(this@SettingsActivity, Ui.PAPER, radius = 6, stroke = color)
        setPadding(dp(6), dp(1), dp(6), dp(1))
        contentDescription = t.lowercase()
    }

    /** One line of a list: name, a grey note under it, and buttons on the right. */
    private fun row(
        name: CharSequence, note: String, vararg actions: View, tag: String? = null, tagColor: Int = Ui.GREY,
        nameSize: Float = 17f, emphasis: Boolean = false,
    ) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
        addView(column().apply {
            if (tag != null) addView(tagView(tag, tagColor), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(2) })
            addView(text(name, nameSize).apply { if (emphasis) setTypeface(typeface, Typeface.BOLD) })
            if (note.isNotEmpty()) addView(text(note, 13f).apply { setTextColor(Ui.GREY) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        for (a in actions) addView(a, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
    }

    /** Allow a host for one site's or page's parts only. */
    private fun suggestFiles(s: Settings, owner: String, files: List<Entry>) {
        val chosen = BooleanArray(files.size) { true }
        settingsDialog().setTitle("Files for " + Settings.ownerName(owner))
            .setMultiChoiceItems(files.map { it.host }.toTypedArray(), chosen) { _, index, checked -> chosen[index] = checked }
            .setPositiveButton("Review") { _, _ ->
                val picked = files.filterIndexed { i, _ -> chosen[i] }
                if (picked.isEmpty()) return@setPositiveButton
                settingsDialog().setTitle("Allow these hosts for this entry?")
                    .setMessage("These hosts can receive requests and supply pictures, scripts and data to " +
                        Settings.ownerName(owner) + ". This won’t open their pages or embedded frames. " +
                        "You can remove each host separately.\n\n" + picked.joinToString("\n") { it.host })
                    .setPositiveButton("Allow files") { _, _ ->
                        if (unlocked && store.list() == s) change(s, picked.fold(s) { rules, entry -> rules.withExtra(owner, entry) })
                        else toast("The list or PIN session changed. Review the hosts again.")
                    }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun editExtra(s: Settings, owner: String) {
        val field = field("cdn.example.net").apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
        val problem = text("", 14f).apply { setTextColor(Ui.RED) }
        val dialog = settingsDialog()
            .setTitle("Also for " + Settings.ownerName(owner))
            .setMessage(Ui.menuReference(this, "A site this one loads pictures, scripts or sound from. It's allowed for this one only, and " +
                "never as a page, not even inside this one. Tip: open the page and use ⋮ › Blocked to see what it needs.", 16f))
            .setView(column().apply { setPadding(dp(22), 0, dp(22), 0); addView(field); addView(problem) })
            .setPositiveButton("Add", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val t = field.text.toString().trim()
                val e = if (t.startsWith("*.")) Entry.parse(t) else Allowlist.parseAddress(t)?.host?.let { Entry(it) }
                if (e == null) problem.text = "“$t” isn't a site name (like cdn.example.net)."
                else { dialog.dismiss(); change(s, s.withExtra(owner, e)) }
            }
        }
        dialog.show()
    }

    /** The hosts allowed for one site or page, each removable. */
    private fun extraRows(box: LinearLayout, s: Settings, owner: String) {
        for (e in s.extras[owner].orEmpty()) box.addView(row("   + " + Settings.show(e), "   for its pictures, scripts and sound only",
            removeButton(e.host) { change(s, s.withoutExtra(owner, e)) }).apply { setPadding(dp(12), 0, 0, 0) })
    }

    /** "only /album/x", plus the media host it brings along, if any. */
    private fun pageNote(p: Pages.Page) = "only " + p.shown +
        Pages.companionsOf(p.host).joinToString("") { " · with its media from " + it.host }

    private fun removeButton(name: String, onClick: () -> Unit) =
        Ui.button(this, "Remove", onClick = onClick).apply { contentDescription = "Remove $name" }

    private fun switch(label: String, on: Boolean, changed: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        isChecked = on
        textSize = 16f
        setTextColor(Ui.INK)
        minHeight = dp(48)
        setOnCheckedChangeListener { _, v -> changed(v) }
    }

    /** One of a few choices, as radio buttons; [picked] gets the chosen key. */
    private fun choice(options: List<Pair<String, String>>, current: String, picked: (String) -> Unit) = RadioGroup(this).apply {
        for ((i, o) in options.withIndex()) addView(RadioButton(this@SettingsActivity).apply {
            id = View.generateViewId()
            // A second line, after "\n", is a smaller grey explanation.
            val cut = o.second.indexOf('\n')
            text = if (cut < 0) o.second else android.text.SpannableString(o.second).apply {
                setSpan(android.text.style.RelativeSizeSpan(0.85f), cut, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(Ui.GREY), cut, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            textSize = 16f
            setPadding(paddingLeft, dp(6), paddingRight, dp(6))
            setTextColor(Ui.INK)
            minHeight = dp(44)
            isChecked = o.first == current
            tag = i
        })
        setOnCheckedChangeListener { g, id -> g.findViewById<RadioButton>(id)?.let { picked(options[it.tag as Int].first) } }
    }

    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setTextColor(Ui.INK)
        setHintTextColor(Ui.GREY)
    }

    private fun show(vararg views: View, top: Boolean = true) {
        val home = (screen == Screen.HOME || screen == entryScreen) && !choosingPin
        done.visibility = if (home) View.VISIBLE else View.GONE
        val column = column().apply { setPadding(dp(20), dp(16), dp(20), dp(if (home) 8 else 32)) }
        for (v in views) column.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        scroll.removeAllViews()
        scroll.addView(column)
        if (top) scroll.scrollTo(0, 0)
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun title(t: String) = text(t, 26f).apply { setTypeface(typeface, Typeface.BOLD) }
    private fun heading(t: String) = text(t, 18f).apply { setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(14), 0, dp(2)) }
    private fun text(t: CharSequence, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(Ui.INK); setLineSpacing(0f, 1.1f) }
    private fun empty(t: String) = text(t, 15f).apply { setTextColor(Ui.GREY) }

    private fun pinField(hint: String) = EditText(this).apply {
        this.hint = hint
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isSaveEnabled = false
        textSize = 22f
        setTextColor(Ui.INK)
        setHintTextColor(Ui.GREY)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val DOWNLOADS_SWITCH = "Allow web downloads"
        private const val DOWNLOADS_NOTE = "Files come only from sites and pages on the Allowlist. Each asks first, " +
            "then stays in Downloads until you save a copy. Up to 25 MB per file. Anyone can turn downloads off; " +
            "turning them back on needs the PIN."
        private const val PIN_SETUP_NOTE =
            "Ask your trusted partner to choose and keep the PIN. Anyone who knows it can change the list."
        private const val SAVE = 1
        private const val LOAD = 2
        private const val MAX_FILE = 200_000
        private const val MAX_BACKUP = 1_000_000
        private const val BACKUP_BOOKMARKS = "backup-bookmarks"
        private const val VERSES_SAVE = 3
        private const val VERSES_LOAD = 4
        private const val SAVE_ENGINE_NOTICES = 5
        private const val SAVE_DOWNLOAD = 6
        private const val ZONE_PERMISSION = 7
        internal const val ENTRY_SCREEN = "entry-screen"
        internal const val ALLOW_ENTRY = "allow-entry"
        internal const val PAGE_TO_BLOCK = "page-to-block"
        internal const val HOST_TO_BLOCK = "host-to-block"
        internal const val OPEN_HISTORY_PAGE = Activity.RESULT_FIRST_USER + 3
    }

    private fun duration(ms: Long): String {
        val s = (ms + 999) / 1000
        return when {
            s < 60 -> "$s seconds"
            s < 3600 -> "${(s + 59) / 60} minutes"
            else -> "an hour"
        }
    }
}
