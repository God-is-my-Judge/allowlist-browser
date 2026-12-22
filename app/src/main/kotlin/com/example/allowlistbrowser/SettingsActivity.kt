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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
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

    private enum class Screen(val label: String, val admin: Boolean = false) {
        HOME("Settings & More"), ALLOWLIST("Allowlist"), BLOCK_LIST("Block list"), ASK("Ask for a site"),
        BROWSER("Browser"), COPIES("Backup"), ADMIN("Admin"),
        MODE("Browser mode", admin = true), REQUESTS("Requests", admin = true), GROUPS("Time groups", admin = true),
        RULES("Site rules", admin = true), PIN("PIN", admin = true),
        ABOUT("About and licences"), HISTORY("History"), DOWNLOADS("Downloads");

        val isAdminPage get() = this == ADMIN || admin
        val hasAdminControls get() = when (this) {
            ABOUT, BROWSER, HISTORY -> false
            else -> true
        }
    }

    private lateinit var store: Store
    private lateinit var scroll: ScrollView
    private lateinit var backBar: TextView     // "‹ Settings & More", pinned above the scrolling page
    private lateinit var backLine: View        // under it, once the page has scrolled
    private val licenceReader by lazy {
        EngineLicences.Reader(this, ::openBrowserLink) { pickFile(SAVE_ENGINE_NOTICES) }
    }
    private val adminDialogs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Dialog, Boolean>())
    private var drawing = false
    private var unlocked = false
    private var checkingPin = false
    private var screen = Screen.HOME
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
        screen = Screen.entries.getOrNull(savedInstanceState?.getInt("screen", 0) ?: 0) ?: Screen.HOME
        pinReturn = Screen.entries.getOrNull(savedInstanceState?.getInt("pin-return", 0) ?: 0) ?: Screen.HOME
        backupParent = Screen.entries.getOrNull(savedInstanceState?.getInt("backup-parent", 0) ?: 0) ?: Screen.HOME
        // Only an in-process rotation can retain an editing session. Android can save state
        // before onStop, so check the saved destination again on a fresh process.
        val restorePage = !screen.isAdminPage || retained != null
        if (!restorePage) { screen = Screen.HOME; pinReturn = Screen.HOME }
        downloadsAfterUnlock = restorePage && savedInstanceState?.getBoolean("downloads-after-unlock") == true
        savedInstanceState?.getString("download-to-export")?.let { id ->
            downloadToExport = DownloadFiles(filesDir).items().firstOrNull { it.folder.name == id }
        }
        scroll = ScrollView(this).apply { isFillViewport = true }
        // The way back stays at the top of every screen below Settings & More, on its own shelf,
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
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(backBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(backLine, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
        if (screen == Screen.ABOUT) savedInstanceState?.getBundle("licence-reader")?.let { licenceReader.show(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen.ordinal)
        outState.putInt("pin-return", pinReturn.ordinal)
        outState.putInt("backup-parent", backupParent.ordinal)
        outState.putBoolean("downloads-after-unlock", downloadsAfterUnlock)
        outState.putInt("scroll", scroll.scrollY)
        if (screen == Screen.ABOUT) licenceReader.saveState()?.let { outState.putBundle("licence-reader", it) }
        downloadToExport?.let { outState.putString("download-to-export", it.folder.name) }
    }

    private data class EditingSession(val unlocked: Boolean, val pendingImport: ListFile.Contents?)

    @Deprecated("Retain authorization only across an in-process activity recreation")
    override fun onRetainNonConfigurationInstance(): Any = EditingSession(unlocked, heldImport)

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
        val goHome = screen.isAdminPage || choosingPin
        val refresh = goHome || (unlocked && screen.hasAdminControls)
        unlocked = false
        choosingPin = false
        pinReturn = Screen.HOME
        pinNote = ""
        heldImport = null
        downloadsAfterUnlock = false
        closeAdminDialogs()
        if (goHome) openScreen(Screen.HOME) else if (refresh) draw()
    }

    override fun onDestroy() {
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
            screen.admin -> openScreen(Screen.ADMIN)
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

    private fun openScreen(next: Screen) {
        if (next == Screen.COPIES && (screen == Screen.ALLOWLIST || screen == Screen.BLOCK_LIST)) {
            backupParent = screen
        }
        screen = next
        listNote = ""
        draw(resetScroll = true)
    }

    /** Builds the selected screen from what's saved and keeps its scroll position on edits. */
    private fun draw(resetScroll: Boolean = false) {
        drawing = true
        val y = if (resetScroll) 0 else scroll.scrollY
        val list = store.list()
        val saved = list ?: Settings.starter
        val views = mutableListOf<View>()
        // An Admin section is shown only after the PIN; until then the PIN is asked for in its place.
        if (screen.admin && !unlocked) {
            pinReturn = screen
            screen = Screen.ADMIN
        }
        backBar.visibility = if (screen != Screen.HOME) View.VISIBLE else View.GONE
        if (screen != Screen.HOME) backBar.apply {
            val (label, description) = when {
                screen.admin -> R.string.admin_back to R.string.admin_back_description
                screen == Screen.ASK || (screen == Screen.COPIES && backupParent == Screen.ALLOWLIST) ->
                    R.string.allowlist_back to R.string.allowlist_back_description
                screen == Screen.COPIES && backupParent == Screen.BLOCK_LIST ->
                    R.string.block_list_back to R.string.block_list_back_description
                else -> R.string.settings_back to R.string.settings_back_description
            }
            setText(label)
            contentDescription = getString(description)
        }
        views += title(screen.label)
        if (listNote.isNotEmpty()) views += text(listNote, 15f).apply {
            setTextColor(if (listNoteIsProblem) Ui.RED else Ui.GREY)
        }
        views += when (screen) {
            Screen.HOME -> overview(saved)
            Screen.ALLOWLIST -> listSection(saved)
            Screen.BLOCK_LIST -> blockListSection(saved)
            Screen.ASK -> suggestSection(list)
            Screen.BROWSER -> browserSection()
            Screen.COPIES -> savedListsSection()
            Screen.ABOUT -> aboutSection()
            Screen.ADMIN -> if (unlocked) adminSection(saved) else lockedSection()
            Screen.MODE -> modeSection(saved)
            Screen.REQUESTS -> requestsSection(list)
            Screen.GROUPS -> timeGroupsSection(saved)
            Screen.RULES -> rulesSection(saved)
            Screen.PIN -> pinSection()
            Screen.HISTORY -> historySection()
            Screen.DOWNLOADS -> downloadsSection()
        }
        if (screen == Screen.HOME) {
            views += Ui.button(this, "Done", strong = true) { finish() }
            views += settingsVerse()
        }
        show(*views.toTypedArray(), top = false)
        scroll.post {
            scroll.scrollTo(0, y)
            backLine.visibility = if (scroll.scrollY > 0 && backBar.visibility == View.VISIBLE) View.VISIBLE else View.INVISIBLE
        }
        drawing = false
    }

    private fun overview(s: Settings) = column().apply {
        fun shortcut(label: String, icon: Int, description: String = label, enabled: Boolean = true, click: () -> Unit) =
            Ui.button(this@SettingsActivity, label, onClick = click).apply {
                val image = getDrawable(icon)?.mutate()?.apply {
                    setTint(Ui.BLUE)
                    setBounds(0, 0, dp(22), dp(22))
                }
                setCompoundDrawables(null, image, null, null)
                compoundDrawablePadding = dp(4)
                textSize = 13f
                minHeight = dp(60)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(3), dp(6), dp(3), dp(6))
                contentDescription = description
                isEnabled = enabled
                alpha = if (enabled) 1f else .5f
            }
        val buttons = listOf(
            shortcut("History", R.drawable.ic_history) { openScreen(Screen.HISTORY) },
            shortcut("Downloads", R.drawable.ic_download) { openScreen(Screen.DOWNLOADS) },
            shortcut("Find tabs", R.drawable.ic_find, "Find across tabs", intent.getBooleanExtra(HAS_SEARCHABLE_TABS, false)) {
                setResult(SHOW_TAB_SEARCH)
                finish()
            },
            shortcut("Reader", R.drawable.ic_reader, "Reader view", intent.getBooleanExtra(HAS_PAGE, false)) {
                setResult(SHOW_READER)
                finish()
            },
        )
        val cellWidth = buttons.maxOf { kotlin.math.ceil(it.paint.measureText(it.text.toString())).toInt() + dp(24) }
            .coerceAtLeast(dp(76))
        // One row when all four fit, else two by two: decided while measuring (ButtonGrid), so
        // nothing is rebuilt during layout. (Rebuilding rows from a layout listener left them
        // blank with larger text or display size.)
        addView(ButtonGrid(this@SettingsActivity, cellWidth, dp(6)).apply { buttons.forEach(::addView) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        val lock = if (unlocked) "Unlocked" else when {
            store.pin() == null -> "Choose a PIN"
            else -> "Locked"
        }
        addView(destination(Screen.ADMIN, "$lock · ${accessStatus(s)}\nBrowser mode, requests, time groups, site rules"))
        addView(destination(Screen.BROWSER, "Theme, address bar, privacy and verses"))
        val pending = store.requests().size
        val requests = if (pending == 0) "Site requests" else count(pending, "request waiting", "requests waiting")
        addView(destination(Screen.ALLOWLIST, count(s.allowedEntries().size, "entry", "entries") + " · " + requests))
        addView(destination(Screen.BLOCK_LIST, "Addresses you’ve chosen to block · " +
            count(s.blockedEntries().size, "entry", "entries")))
        if (intent.getBooleanExtra(HAS_PAGE, false)) {
            addView(destination("Blocked on this page", "Load report for the current page") {
                setResult(SHOW_BLOCKED)
                finish()
            })
        }
        s.group(s.generalAccessGroup)?.let { addView(pauseControls(it, ::finish)) }
        waitingBox()?.let {
            addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        addView(destination(Screen.ABOUT, if (BuildConfig.WAIT_ON_FRESH_INSTALL) "Introduction, privacy and open-source licences" else "Information, privacy and open-source licences"))
    }

    /** Uses the same currently effective settings as the browser, including the first-install wait. */
    /** The list the browser is using now: during the first 48 hours, the starting list with any blocks. */
    private fun activeList() = store.settingsAt(waitingClock()) ?: Settings.starter.withPendingBlocks(store.pending())

    private fun currentPolicy(): Policy = activeList().policy(store.generalAccessPause())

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
                    .setMessage("This also clears recently closed tabs.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ ->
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
    private fun buildDetails(): String {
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
        return listOf(
            "Allowlist Browser ${info.versionName} ($code), ${if (BuildConfig.WAIT_ON_FRESH_INSTALL) "personal" else "public"} edition",
            "Signing certificate SHA-256: $certificate",
            "Engine: GeckoView ${org.mozilla.geckoview.BuildConfig.GRE_MILESTONE} (${org.mozilla.geckoview.BuildConfig.MOZ_APP_BUILDID})",
            "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), ${abi ?: "?"}",
            "Installed from: $from",
        ).joinToString("\n")
    }

    /** The privacy settings as they are now, in one line (the policy itself is the same for everyone). */
    private fun privacyNow(): String {
        val prefs = Ui.prefs(this)
        fun onOff(on: Boolean) = if (on) "on" else "off"
        val search = AddressSearch.from(prefs.getString(AddressSearch.PREF, null))
        return "On this phone now: " + listOfNotNull(
            if (MainActivity.safeBrowsingAvailable)
                "Google Safe Browsing " + onOff(MainActivity.safeBrowsingOn(this, activeList().generalAccessGroup != null))
            else null,
            "history " + onOff(prefs.getBoolean("save-history", false)),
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

    private fun settingsVerse() = column().apply {
        val verse = Verse("Psalm 16:1", "Protect me, God, for I take refuge in you.")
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
        addView(destination(Screen.RULES, "Helper hosts, switches and CAPTCHA checks"))
        addView(destination(Screen.PIN, "Change the PIN"))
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

    private fun destination(label: String, detail: String, action: () -> Unit): View = row(label, detail, TextView(this).apply {
        text = "›"
        textSize = 24f
        setTextColor(Ui.BLUE)
        setPadding(dp(8), 0, dp(4), 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, nameSize = 18f, emphasis = true).apply {
        minimumHeight = dp(68)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = Ui.rounded(this@SettingsActivity, Ui.SAND, stroke = Ui.LINE)
        isFocusable = true
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
    }

    private fun unlockButton() = listAction("Unlock to edit", outlined = true) {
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

    private fun lockedSection(): View {
        val box = column()
        val asked = store.requests().size
        when {
            store.pinDamaged() -> box.addView(text("The saved PIN can't be read, so the list stays locked.", 15f))
            store.pin() == null -> {
                box.addView(text(PIN_SETUP_NOTE, 15f))
                box.addView(Ui.button(this, "Choose a PIN", strong = true) {
                    showChoosePin(firstTime = true) {
                        // The list shown is the one saved from now on.
                        if (store.list() == null) store.saveList(Settings.starter, waitingClock())
                        finishUnlock()
                    }
                })
            }
            else -> {
                val pin = pinField("PIN")
                val status = text(pinNote, 15f).apply { setTextColor(Ui.RED); visibility = if (pinNote.isEmpty()) View.GONE else View.VISIBLE }
                val unlock = Ui.button(this, "Unlock", strong = true) {}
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
                        val result = try { store.checkPin(typed) { waitingClock() } } catch (e: Exception) { null }
                        runOnUiThread {
                            checkingPin = false
                            if (isFinishing || isDestroyed || screen != Screen.ADMIN || unlocked || !pin.isAttachedToWindow) return@runOnUiThread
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
                            if (result is Pin.Result.Right) finishUnlock() else draw()
                        }
                    }
                }
                unlock.setOnClickListener { attempt() }
                pin.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { attempt(); true } else false }
                box.addView(text(if (downloadsAfterUnlock) "Enter the PIN to turn downloads back on."
                    else "Enter the PIN to open Admin and change the lists.", 15f))
                if (store.generalAccessPause() == GeneralAccessPause.UntilPin) {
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
        if (asked > 0) box.addView(text("$asked ${if (asked == 1) "request is" else "requests are"} waiting for the PIN.", 15f).apply {
            setTextColor(Ui.BLUE); setPadding(0, dp(6), 0, 0)
        })
        return box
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
        unlocked = true
        openScreen(to)
        // Finish an import that was waiting for the PIN.
        val held = heldImport
        heldImport = null
        if (held != null) chooseList(held)
        else showGeneralAccessReading()
    }

    private fun pinSection() = column().apply {
        addView(text("Whoever knows the PIN can change which sites open. If it's forgotten, open Backup from either list.", 15f))
        addView(Ui.button(this@SettingsActivity, "Change PIN") { showChoosePin(firstTime = false) { draw(resetScroll = true) } })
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
        // New sites and pages go near the top of the new-tab page until others are used more.
        val added = (kept.sites - old.sites.toSet()).map { Usage.site(it) } + (kept.pages - old.pages.toSet()).map { Usage.page(it) }
        if (added.isNotEmpty()) {
            val now = System.currentTimeMillis()
            store.updateUsage { u -> added.fold(u) { acc, k -> acc.added(k, now) } }
        }
        draw()
        showGeneralAccessReading()
        return true
    }

    private fun listSection(s: Settings): View {
        val box = column()
        val entries = s.orderedEntries(blocked = false, alphabetical = alphabetical(false))
        val ask = listAction("Ask for a site", outlined = unlocked) { openScreen(Screen.ASK) }
        val controls = if (unlocked) pairedControls(listAction("Allow an address") { addToAllowlist(s) }, ask)
            else pairedControls(ask, unlockButton())
        box.addView(controls)
        box.addView(backupButton())
        addListHeading(box, entries.size, blocked = false)
        if (entries.isEmpty()) box.addView(empty("The allowlist is empty."))
        for (r in entries) {
            val key = r.listKey
            val note = when (r) {
                is Request.Page -> pageNote(r.page)
                else -> r.note
            }
            val actions = mutableListOf<View>()
            if (unlocked) actions += entryOptions(s, r, key)
            else {
                val canBlock = s.userMayBlock && !s.explicitlyBlocks(r)
                when {
                    s.userMayRemove && canBlock -> actions += Ui.button(this, "Options") {
                        settingsDialog().setTitle(Settings.ownerName(key))
                            .setItems(arrayOf("Block", "Remove from allowlist")) { _, which ->
                                if (which == 0) confirmBlock(r, move = true) else confirmRemove(r)
                            }.setNegativeButton("Cancel", null).show()
                    }.apply { contentDescription = "Options for ${Settings.ownerName(key)}" }
                    s.userMayRemove -> actions += removeButton(r.name) { confirmRemove(r) }
                    canBlock -> actions += Ui.button(this, "Block") { confirmBlock(r, move = true) }
                        .apply { contentDescription = "Block ${r.name} ${r.note}" }
                }
            }
            box.addView(entryRow(r, withHours(s, key, note), *actions.toTypedArray()))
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
        else s.accessStatus(store.generalAccessPause())

    /**
     * Browser mode: allowlist only, or scheduled general access (off-list sites also open during
     * one time group's hours). Choosing a schedule here ends any pause made from Settings & More.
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
            box.addView(row(groupName, s.group(groupName)?.windows?.joinToString("\n", transform = ::windowLabel).orEmpty(),
                Ui.button(this, "Change") { pickGeneralGroup(s, groupName) }.apply { contentDescription = "Change the general access time group" }))
            box.addView(heading("Pause general access"))
            box.addView(text("A pause keeps your allowlist and saved schedule.", 15f))
            s.group(groupName)?.let { box.addView(pauseControls(it) { draw() }) }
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
        val now = ZonedDateTime.now()
        val pause = store.generalAccessPause().takeIf { it.activeAt(now.toInstant()) } ?: GeneralAccessPause.None
        fun action(label: String, note: String, click: () -> Unit) = addView(destination(label, note, click))
        fun pinOption() = action("Pause until PIN entry", "Only the allowlist opens until someone enters the PIN.") {
            confirmPinPause()
        }
        when (pause) {
            GeneralAccessPause.None -> {
                if (group.isOpen(now.toLocalDateTime()) && group.nextOpening(now) != null) {
                    action("Pause until next opening", "Use the allowlist for the rest of this scheduled time.") {
                        confirmTimedPause(group, saved)
                    }
                }
                pinOption()
                if (!store.requireResumePin()) action("Pause until manually resumed", "Anyone can resume the saved schedule.") {
                    savePause(GeneralAccessPause.Manual, saved)
                }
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
        if (next != null) {
            val refresh = Runnable { if (isAttachedToWindow && !choosingPin) draw() }
            postDelayed(refresh, (next.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1L))
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { removeCallbacks(refresh) }
            })
        }
    }

    private fun confirmTimedPause(group: TimeGroup, saved: () -> Unit) {
        val now = ZonedDateTime.now()
        val opening = group.nextOpening(now)
        if (!group.isOpen(now.toLocalDateTime()) || opening == null) { draw(); return }
        val body = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(text("Only the allowlist will open during the pause. Choose when general access can resume.", 16f))
        }
        val dialog = settingsDialog().setTitle("How long should general access stay off?")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Cancel", null).create()
        body.addView(destination("At the next scheduled opening", Ui.nextOpening(this, opening.toLocalDateTime())) {
            dialog.dismiss()
            val confirmed = ZonedDateTime.now()
            if (store.generalAccessPause().activeAt(confirmed.toInstant()) ||
                !group.isOpen(confirmed.toLocalDateTime()) || group.nextOpening(confirmed) != opening) {
                draw()
                return@destination
            }
            savePause(GeneralAccessPause.UntilOpening(opening.toInstant()), saved)
        })
        body.addView(destination("Only after PIN entry", "Keep future openings paused until someone enters the PIN.") {
            dialog.dismiss()
            savePause(GeneralAccessPause.UntilPin, ::finish)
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
        if (s.timeGroups.isEmpty()) {
            editGroup(s, onCancel = { draw() }, beforeSave = ::commitSchedule, assign = ::schedule)
            return
        }
        val names = s.timeGroups.map { group -> group.name + "\n" + group.windows.joinToString("; ", transform = ::windowLabel) }
        settingsDialog().setTitle("General access hours")
            .setSingleChoiceItems(names.toTypedArray(), s.timeGroups.indexOfFirst { it.name == current }) { dialog, which ->
                dialog.dismiss()
                change(s, schedule(s, s.timeGroups[which]), beforeSave = ::commitSchedule)
            }.setNeutralButton("New time group") { _, _ ->
                editGroup(s, onCancel = { draw() }, beforeSave = ::commitSchedule, assign = ::schedule)
            }.setNegativeButton("Cancel") { _, _ -> draw() }
            .setOnCancelListener { draw() }
            .show()
    }

    /** Hosts allowed for parts of pages, the switches, and CAPTCHA checks. */
    private fun rulesSection(s: Settings): View {
        val box = column()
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
            }
        })
        box.addView(Ui.foldText(this, "What this does", "$DOWNLOADS_NOTE The switch is also in Settings & More › " +
            "Downloads. Sites that open only during general access can't download."))
        box.addView(switch("Allow removing sites without the PIN", s.userMayRemove) { change(s, s.copy(userMayRemove = it)) })
        box.addView(Ui.foldText(this, "What this does", "On: anyone using the phone can take sites and pages off the " +
            "Allowlist screen. Only the PIN can add them back."))
        box.addView(switch("Allow blocking sites without the PIN", s.userMayBlock) { change(s, s.copy(userMayBlock = it)) })
        box.addView(Ui.foldText(this, "What this does", "On: anyone using the phone can block a site or page. " +
            "A block takes priority over other entries. Removing a block requires the PIN."))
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
            "⋮ › Settings & More › Blocked on this page.", 15f)))

        return box
    }

    /** Two fields, the same 4-8 digits twice. [then] runs after it's saved, or on Back. */
    private fun showChoosePin(firstTime: Boolean, then: () -> Unit) {
        choosingPin = true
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
                        store.save(Pin.create(a))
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
        box.addView(text("Ask for a site or page to be added. It stays here until it’s approved with the PIN.", 15f))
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
                    store.saveRequests(asked + r)
                    askNoteIsProblem = false
                    "Asked for ${r.name}${r.note.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""}. It's waiting for the PIN."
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
        requestList(rows, requests) { r -> arrayOf(Ui.button(this, "Withdraw") {
            store.saveRequests(store.requests() - r)
            askNote = ""
            draw()
        }.apply { contentDescription = "Withdraw ${r.name} ${r.note}" }) }
        box.addView(heading("Waiting (${requests.size})"))
        box.addView(rows)
        return box
    }

    // ---- YOUR LIST ----------------------------------------------------------------------------------

    private fun requestsSection(list: Settings?): View {
        val box = column()
        box.addView(text("Sites and pages asked for under Ask for a site, or from a page that didn't open.", 15f))
        val s = list ?: Settings.starter
        val requests = store.requests()
        if (requests.isEmpty()) box.addView(empty("None waiting."))
        run {
            requestList(box, requests) { r -> arrayOf(
                Ui.button(this, "Approve", strong = true) {
                    if (s.explicitlyBlocks(r)) toast("This address is blocked. Remove the permanent block before approving.")
                    else {
                        store.saveRequests(store.requests() - r)
                        change(s, s.adding(r))
                    }
                }.apply { contentDescription = "Approve ${r.name} ${r.note}" },
                Ui.button(this, "Decline") {
                    store.saveRequests(store.requests() - r)
                    draw()
                }.apply { contentDescription = "Decline ${r.name} ${r.note}" },
            ) }
        }
        return box
    }

    private fun backupButton() = listAction("Backup", outlined = true) { openScreen(Screen.COPIES) }.apply {
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(10) }
    }

    private fun savedListsSection(): View {
        val box = column()
        box.addView(text("Changes in Settings are saved as you make them. A list backup includes both the Allowlist " +
            "and the Block list, along with schedules and any pending requests. You can keep it or use it on another phone.", 15f))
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
                if (!unlocked && !now.userMayRemove) return@setPositiveButton
                change(now, now.withoutAllow(r))
            }.show()
    }

    private fun withHours(s: Settings, owner: String, note: String) =
        listOfNotNull(note.takeIf { it.isNotEmpty() }, s.hours[owner]).joinToString(" · ")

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
            val ripple = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
        }
    }

    private fun listAction(label: String, outlined: Boolean = false, action: () -> Unit) = Ui.button(this, label, onClick = action).apply {
        val tint = if (Ui.dark) 0xFF1F2A43.toInt() else 0xFFECF0FF.toInt()
        val shape = when {
            outlined -> Ui.rounded(this@SettingsActivity, Ui.PAPER, stroke = Ui.LINE)
            Ui.black -> Ui.rounded(this@SettingsActivity, Ui.PAPER, stroke = Ui.BLUE)   // black inside, a blue edge
            else -> Ui.rounded(this@SettingsActivity, tint)
        }
        val ripple = android.content.res.ColorStateList.valueOf((Ui.BLUE and 0x00FFFFFF) or 0x22000000)
        background = android.graphics.drawable.RippleDrawable(ripple, shape, null)
        setTextColor(Ui.BLUE)
    }

    /** Measure the real labels so large type and narrow windows get two full-width rows. */
    private fun pairedControls(first: View, second: View): View = object : LinearLayout(this) {
        init {
            gravity = Gravity.CENTER_VERTICAL
            addView(first, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(second, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            first.measure(natural, natural)
            second.measure(natural, natural)
            val gap = dp(8)
            val stack = View.MeasureSpec.getMode(widthMeasureSpec) != View.MeasureSpec.UNSPECIFIED &&
                first.measuredWidth + second.measuredWidth + gap > View.MeasureSpec.getSize(widthMeasureSpec)
            orientation = if (stack) VERTICAL else HORIZONTAL
            val width = if (stack) MATCH_PARENT else WRAP_CONTENT
            (first.layoutParams as LayoutParams).width = width
            (second.layoutParams as LayoutParams).apply {
                this.width = width
                marginStart = if (stack) 0 else gap
                resolveLayoutDirection(second.layoutDirection)
                topMargin = if (stack) gap else 0
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun addListHeading(box: LinearLayout, size: Int, blocked: Boolean) {
        box.addView(View(this).apply { setBackgroundColor(Ui.LINE) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                topMargin = dp(20)
                bottomMargin = dp(8)
            })
        if (size == 0) return
        val title = text(count(size, "entry", "entries"), 15f).apply {
            setTypeface(typeface, Typeface.BOLD)
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        box.addView(if (size > 1) pairedControls(title, sortButton(blocked)) else title)
    }

    private fun entryRow(r: Request, note: String, vararg actions: View): View {
        val label: CharSequence = if (r is Request.Page) android.text.SpannableString("Page · ${r.name}").apply {
            setSpan(android.text.style.ForegroundColorSpan(Ui.GREEN), 0, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else r.name
        return row(label, note, *actions)
    }

    private fun entryOptions(s: Settings, r: Request, owner: String) =
        Ui.button(this, "Options") {
            settingsDialog()
                .setTitle(Settings.ownerName(owner))
                .setItems(arrayOf("Choose hours", "Allow a host for parts of this page", "Move to block list", "Remove from allowlist")) { _, which ->
                    when (which) {
                        0 -> chooseGroup(s, "Hours for ${Settings.ownerName(owner)}", "Always available", s.hours[owner]) { updated, group ->
                            updated.assigning(owner, group)
                        }
                        1 -> editExtra(s, owner)
                        2 -> confirmBlock(r, move = true)
                        3 -> confirmRemove(r)
                    }
                }.setNegativeButton("Cancel", null).show()
        }.apply { contentDescription = "Options for ${Settings.ownerName(owner)}" }

    private fun chooseGroup(
        s: Settings, title: String, noGroup: String, current: String?, assign: (Settings, TimeGroup?) -> Settings,
    ) {
        val names = listOf(noGroup) + s.timeGroups.map { it.name }
        val selected = s.timeGroups.indexOfFirst { it.name == current } + 1
        val chooser = settingsDialog().setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                change(s, assign(s, s.timeGroups.getOrNull(which - 1)))
            }.setNeutralButton("New time group") { _, _ ->
                editGroup(s, assign = { updated, group -> assign(updated, group) })
            }.setNegativeButton("Cancel", null).create()
        showGroupDialog(s, chooser, "Choose hours")
    }

    private fun timeGroupsSection(s: Settings) = column().apply {
        if (unlocked) addView(Ui.button(this@SettingsActivity, "Add time group") { editGroup(s) })
        else addView(unlockButton())
        if (s.timeGroups.isEmpty()) addView(empty("No time groups yet."))
        for (group in s.timeGroups) {
            val allows = s.hours.values.count { it == group.name }
            val blocks = s.blockHours.values.count { it == group.name }
            val uses = listOfNotNull(
                "General access".takeIf { s.generalAccessGroup == group.name },
                count(allows, "allowlist entry", "allowlist entries").takeIf { allows > 0 },
                count(blocks, "block", "blocks").takeIf { blocks > 0 },
            ).joinToString(" · ").ifEmpty { "No assignments" }
            val note = (listOf(uses) + group.windows.map(::windowLabel)).joinToString("\n")
            if (unlocked) addView(row(group.name, note, Ui.button(this@SettingsActivity, "Edit") { editGroup(s, group) }
                .apply { contentDescription = "Edit ${group.name}" }))
            else addView(row(group.name, note))
        }
    }

    private fun windowLabel(window: TimeWindow) = window.label(resources.configuration.locales[0], DateFormat.is24HourFormat(this))

    private fun editGroup(
        s: Settings, group: TimeGroup? = null, onCancel: () -> Unit = {}, beforeSave: () -> Unit = {},
        assign: (Settings, TimeGroup) -> Settings = { updated, _ -> updated },
    ) {
        val name = field("Group name, e.g. After school").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(group?.name.orEmpty())
        }
        val status = text("", 14f).apply { setTextColor(Ui.RED) }
        val rows = column()
        val windows = group?.windows.orEmpty().toMutableList()
        fun drawWindows() {
            rows.removeAllViews()
            if (windows.isEmpty()) rows.addView(empty("No windows yet."))
            for ((i, window) in windows.withIndex()) {
                rows.addView(row(windowLabel(window), "", Ui.button(this, "Edit") {
                    editWindow(window) { windows[i] = it; drawWindows() }
                }, Ui.button(this, "Remove") { windows.removeAt(i); drawWindows() }))
            }
        }
        drawWindows()
        val body = column().apply {
            setPadding(dp(22), 0, dp(22), dp(12))
            addView(name)
            addView(status)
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
                val edited = TimeGroup(name.text.toString().trim(), windows.toList())
                val changed = assign(s.replacingGroup(group, edited), edited)
                val problem = changed.problem()
                if (problem != null) {
                    status.text = problem
                    editor.smoothScrollTo(0, 0)
                }
                else { dialog.dismiss(); change(s, changed, beforeSave = beforeSave) }
            }
            if (group != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (s.usesGroup(group.name)) {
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
            addView(Ui.button(this@SettingsActivity, "Select every day") { days.values.forEach { it.isChecked = true } })
            days.values.forEach { addView(it) }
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

    private fun blockListSection(s: Settings) = column().apply {
        val block = listAction("Block an address") { askWhatToBlock(s) }
        addView(when {
            unlocked -> block
            s.userMayBlock -> pairedControls(block, unlockButton())
            else -> unlockButton()
        })
        addView(backupButton())
        val entries = s.orderedEntries(blocked = true, alphabetical = alphabetical(true))
        addListHeading(this, entries.size, blocked = true)
        if (entries.isEmpty()) addView(empty("No blocks yet."))
        for (r in entries) {
            val group = s.blockHours[r.listKey]
            val status = if (group == null) "Always blocked" else "Blocked during $group"
            val note = listOf(r.note, status).filter { it.isNotEmpty() }.joinToString(" · ")
            if (unlocked) addView(entryRow(r, note, Ui.button(this@SettingsActivity, "Options") { blockOptions(s, r) }
                .apply { contentDescription = "Block options for ${r.name} ${r.note}" }))
            else addView(entryRow(r, note))
        }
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
            addView(text("Enter a domain, *.example.org to include subdomains, or a page address.", 15f))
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

    private fun confirmBlock(r: Request, move: Boolean) {
        val label = (r.name + " " + r.note).trim()
        val detail = if (move) "This removes the entry from the allowlist and blocks it at all times."
            else "This blocks the address at all times. Any matching allowlist entries are kept."
        settingsDialog().setTitle("Block $label?")
            .setMessage("$detail Changing the block later requires the PIN.")
            .setNegativeButton("Cancel", null).setPositiveButton("Block") { _, _ ->
                val now = store.list() ?: Settings.starter
                if (!unlocked && !now.userMayBlock) return@setPositiveButton
                if (move && r !in now.allowedEntries()) return@setPositiveButton
                change(now, now.withBlock(r, move = move))
            }.show()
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
        val text = ListFile.encode(store.settings(), store.pending(), store.requests(), date, version, marks)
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
            readImport(uri)
        } catch (e: Exception) {
            listNote = "Couldn't read that file. Use a Markdown file up to 200 KB."; listNoteIsProblem = true; draw(); return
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
        fun addRequests() {
            if (c.requests.isNotEmpty()) store.saveRequests(store.requests() + c.requests)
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
        // Ticked to start with: whoever saved the copy chose to include them.
        val withBookmarks = if (c.bookmarks.isEmpty()) null else CheckBox(this).apply {
            text = "Also add its ${count(c.bookmarks.size, "bookmark", "bookmarks")}"
            textSize = 16f
            setTextColor(Ui.INK)
            minHeight = dp(48)
            isChecked = true
        }
        val chooser = settingsDialog()
            .setTitle("Import which list?")
            .apply { withBookmarks?.let { setView(column().apply { setPadding(dp(20), dp(4), dp(20), 0); addView(it) }) } }
            .setItems(names) { _, i ->
                chosen = true
                val part = c.lists[i]
                val old = store.list() ?: Settings.starter
                fun save(optOut: Boolean = false) {
                    if (!change(old, part.settings, recordOrder = false, beforeSave = { saveSafeBrowsingOptOut(optOut) })) {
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
                // A copy that turns general access on asks the trusted partner first, as Browser mode does.
                if (old.generalAccessGroup == null && part.settings.generalAccessGroup != null) {
                    confirmGeneralAccess(part.settings, ::save) {
                        listNote = "Nothing was imported."
                        listNoteIsProblem = true
                        draw()
                    }
                } else save()
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                if (chosen) return@setOnDismissListener
                listNote = "Nothing was imported."
                listNoteIsProblem = true
                draw()
            }
            .create()
        val hasSchedule = c.lists.any { it.settings.timeGroups.isNotEmpty() }
        if (hasSchedule) showGroupDialog(store.list() ?: Settings.starter, chooser, "Review backup") else chooser.show()
    }

    private fun readImport(uri: Uri): String =
        requireNotNull(contentResolver.openInputStream(uri)).use { ListFile.readText(it, MAX_FILE) }

    // ---- BROWSER ------------------------------------------------------------------------------------

    private fun browserSection(): View {
        val box = column()
        val prefs = Ui.prefs(this)
        val theme = Ui.themeChoice(this)
        fun optionNote(copy: String) = text(copy, 14f).apply { setTextColor(Ui.GREY) }

        fun saveTheme(next: BrowserTheme) {
            // Save both settings together so changing modes keeps the chosen dark background.
            prefs.edit().putString(BrowserTheme.MODE_PREF, next.mode.key)
                .putBoolean(BrowserTheme.BLACK_PREF, next.pureBlack).apply()
            // Light and Follow system can look the same but show different controls.
            if (Ui.paletteFor(this) == Ui.palette) draw() else recreate()
        }

        box.addView(heading("Theme"))
        box.addView(choice(BrowserTheme.Mode.entries.map { it.key to it.label }, theme.mode.key) { key ->
            saveTheme(theme.copy(mode = BrowserTheme.Mode.entries.first { it.key == key }))
        })
        if (theme.mode != BrowserTheme.Mode.LIGHT) {
            box.addView(switch("Use pure black in dark mode", theme.pureBlack) { on ->
                saveTheme(theme.copy(pureBlack = on))
            })
            box.addView(optionNote("Turn off for dark gray backgrounds."))
        }
        if (Ui.black) box.addView(OledBackgrounds.controls(this))

        box.addView(heading("Address bar"))
        val bottom = prefs.getBoolean("bar-bottom", false)
        val bottomNote = optionNote("Easier to reach with the keyboard open.").apply {
            visibility = if (bottom) View.VISIBLE else View.GONE
        }
        box.addView(choice(listOf("top" to "At the top", "bottom" to "At the bottom"), if (bottom) "bottom" else "top") { v ->
            val atBottom = v == "bottom"
            prefs.edit().putBoolean("bar-bottom", atBottom).commit()
            bottomNote.visibility = if (atBottom) View.VISIBLE else View.GONE
        })
        box.addView(bottomNote)
        box.addView(optionNote("Pull right on the address bar to move farther from it in Tabs. Pull left to move closer. " +
            "You can start on the thin line next to the page. Lift to switch or slide back to cancel."))
        box.addView(switch("Complete addresses as you type", prefs.getBoolean(AddressCompletion.PREF, true)) {
            prefs.edit().putBoolean(AddressCompletion.PREF, it).commit()
        })
        box.addView(optionNote("Fills in the rest of a site’s address from your list, open tabs, bookmarks and, with " +
            "history on, sites you’ve visited, only where it opens now: “you” becomes youtube.com. Nothing you type " +
            "leaves the phone."))

        box.addView(heading("Address bar search"))
        val provider = AddressSearch.from(prefs.getString(AddressSearch.PREF, null))
        box.addView(choice(AddressSearch.entries.map { it.name to it.label }, provider.name) { selected ->
            prefs.edit().putString(AddressSearch.PREF, selected).apply()
        })
        box.addView(optionNote("Search sends typed words to the chosen provider during general access hours. " +
            "The provider must be open under your rules."))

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

        box.addView(heading("Tabs and site data"))
        box.addView(switch("Reopen tabs from last time", prefs.getBoolean("reopen-tabs", true)) {
            prefs.edit().putBoolean("reopen-tabs", it).commit()
        })
        if (TAB_PREVIEWS_AVAILABLE) {
            box.addView(switch("Tab previews", prefs.getBoolean(TAB_PREVIEWS_PREF, TAB_PREVIEWS_DEFAULT)) {
                prefs.edit().putBoolean(TAB_PREVIEWS_PREF, it).apply()
            })
            box.addView(text("In Tabs, touch and hold a tab, then slide to preview others. Let go to open the one " +
                "shown, or slide to Cancel at the top or bottom. Images stay in memory only.", 14f)
                .apply { setTextColor(Ui.GREY) })
        }
        box.addView(switch("Show temporary tab option", prefs.getBoolean(TEMPORARY_TABS_PREF, false)) {
            prefs.edit().putBoolean(TEMPORARY_TABS_PREF, it).apply()
        })
        box.addView(text("In Tabs, use the arrow beside New tab to open a separate login. Closing the last temporary tab ends that session.", 14f)
            .apply { setTextColor(Ui.GREY) })
        box.addView(switch("Copy URLs button in Tabs", prefs.getBoolean(COPY_URLS_PREF, false)) {
            prefs.edit().putBoolean(COPY_URLS_PREF, it).apply()
        })
        box.addView(text("Copies the open tabs’ addresses as a Markdown list. Temporary tabs are excluded.", 14f).apply { setTextColor(Ui.GREY) })
        box.addView(switch("Clear cookies and site data each time the browser starts", prefs.getBoolean("clear-on-start", false)) {
            prefs.edit().putBoolean("clear-on-start", it).commit()
        })
        box.addView(Ui.foldText(this, "What this does", "Sites forget you whenever the browser starts fresh: you're " +
            "signed out, and their saved settings and stored pages are gone. The restart after the list changes " +
            "doesn't clear anything."))
        box.addView(Ui.button(this, "Clear cookies and site data now") {
            settingsDialog()
                .setTitle("Clear cookies and site data?")
                .setMessage("You'll be signed out of every site, and open pages may need to be reloaded.")
                .setPositiveButton("Clear") { _, _ ->
                    val engine = MainActivity.engine()
                    if (engine == null) toast("Open the browser first.")
                    else engine.storageController.clearData(StorageController.ClearFlags.ALL)
                        .accept({ runOnUiThread { toast("Cleared.") } }, { runOnUiThread { toast("Couldn't clear everything.") } })
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        box.addView(heading("New tab page"))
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

        box.addView(heading("Privacy"))
        fun privacy(key: String, default: Boolean, label: String, more: String? = null) {
            box.addView(switch(label, prefs.getBoolean(key, default)) { prefs.edit().putBoolean(key, it).commit() })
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
        privacy("desktop", false, "Ask for desktop versions of sites")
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

        box.addView(heading("Music"))
        box.addView(switch("Keep playing with the screen locked or in another app", prefs.getBoolean("background-audio", true)) {
            prefs.edit().putBoolean("background-audio", it).commit()
        })
        box.addView(Ui.foldText(this, "What this does", "Music from a listed page, such as a Bandcamp album, keeps " +
            "playing when the screen locks or you switch apps. The controls show on the lock screen and in the " +
            "pull-down, and headphone buttons work. Another app's music pauses it. Some sites, such as YouTube, " +
            "pause their videos when the screen locks. Off: sound stops when the browser leaves the screen, " +
            "except a video in the small window."))

        box.addView(text("Playback buttons", 16f).apply { setPadding(0, dp(12), 0, 0) })
        fun playbackButton(title: String, key: String, default: Boolean, jump: String, track: String) {
            val choices = arrayOf(jump, "$track when available")
            val current = if (prefs.getBoolean(key, default)) 1 else 0
            box.addView(Ui.button(this, "$title · ${choices[current]}") {
                settingsDialog().setTitle(title).setSingleChoiceItems(choices, current) { dialog, which ->
                    prefs.edit().putBoolean(key, which == 1).apply()
                    if (MediaService.hasPlayed) MediaService.update(this)
                    dialog.dismiss()
                    draw()
                }.setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        playbackButton("Back button", MediaControls.PREVIOUS_PREF, MediaControls.DEFAULT_PREVIOUS, "15 seconds", "Previous")
        playbackButton("Forward button", MediaControls.NEXT_PREF, MediaControls.DEFAULT_NEXT, "30 seconds", "Next")
        box.addView(text("These also work with headphones. When a site doesn’t offer Previous or Next, " +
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
        box.addView(switch("Wide videos at the top in full screen", prefs.getBoolean(VideoFill.TOP, false)) {
            prefs.edit().putBoolean(VideoFill.TOP, it).commit()
        })
        box.addView(Ui.foldText(this, "What this does", "With the phone upright (auto-rotate off), a wide video in " +
            "full screen sits at the top of the screen instead of the middle. Zoomed to fill with two fingers, it " +
            "covers the screen as before. With the phone turned sideways, nothing changes."))

        box.addView(Ui.foldText(this, "Always on", "• https only: plain http pages are upgraded or refused.\n" +
            "• Other sites see only the name of the site a link came from, never the page.\n" +
            "• Trackers are blocked, and each site's cookies are kept to that site.\n" +
            "• No site gets your location, camera, microphone or notifications.\n" +
            (if (MainActivity.safeBrowsingAvailable) "• Telemetry is off. Safe Browsing follows its switches under Privacy, " +
                "one per browser mode: by default on with general access, off with Allowlist only."
            else "• Safe Browsing and telemetry are off.") + " Sites on your list can still serve risky content."))

        box.addView(heading("Verses"))
        val own = ownVerses()
        val count = (own ?: builtInVerses()).sumOf { it.verses.size }
        box.addView(text((if (own != null) "Your verses" else "The built-in verses") + ": $count, in " +
            (own ?: builtInVerses()).joinToString(" and ") { it.translation } + ".", 15f))
        box.addView(Ui.button(this, "Export the verses (.md)") { pickFile(VERSES_SAVE) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        box.addView(Ui.button(this, "Import verses (.md)") { pickFile(VERSES_LOAD) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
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
    private fun requestList(box: LinearLayout, requests: List<Request>, actions: (Request) -> Array<View>) {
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
                box.addView(row(r.name + if (more.isEmpty()) "" else " *", r.note, *actions(r), tag = tag, tagColor = color))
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
    private fun editExtra(s: Settings, owner: String) {
        val field = field("cdn.example.net").apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
        val problem = text("", 14f).apply { setTextColor(Ui.RED) }
        val dialog = settingsDialog()
            .setTitle("Also for " + Settings.ownerName(owner))
            .setMessage(Ui.menuReference(this, "A site this one loads pictures, scripts or sound from. It's allowed for this one only, and " +
                "never as a page, not even inside this one. Tip: open the page and use ⋮ › Settings & More › Blocked on this page to see what it needs.", 16f))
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
        val column = column().apply { setPadding(dp(20), dp(16), dp(20), dp(32)) }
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
        private const val BACKUP_BOOKMARKS = "backup-bookmarks"
        private const val VERSES_SAVE = 3
        private const val VERSES_LOAD = 4
        private const val SAVE_ENGINE_NOTICES = 5
        private const val SAVE_DOWNLOAD = 6
        internal const val HAS_PAGE = "has-page"
        internal const val HAS_SEARCHABLE_TABS = "has-searchable-tabs"
        internal const val SHOW_BLOCKED = Activity.RESULT_FIRST_USER
        internal const val SHOW_TAB_SEARCH = Activity.RESULT_FIRST_USER + 1
        internal const val SHOW_READER = Activity.RESULT_FIRST_USER + 2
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
