package com.example.allowlistbrowser

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.textclassifier.TextClassifier
import android.webkit.MimeTypeMap
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError

/**
 * The browser screen: tabs, an address bar and GeckoView (Mozilla's engine, built into the
 * app, so nothing depends on the phone's System WebView or any installed browser).
 *
 * Three independent checks, all from the same [Settings]:
 *  1. page loads (typed, links, redirects, new-window requests): [GeckoSession.NavigationDelegate.onLoadRequest]
 *  2. every request the engine makes (frames, pictures, scripts, fetch, WebSockets,
 *     service workers, redirect hops): the built-in guard extension in assets/guard,
 *     which asks [guardDelegate] before each request is sent
 *  3. every connection the engine opens, its own background ones too: the proxy script
 *     in [GeckoConfig], fixed when the engine starts
 * Nothing loads until the guard is installed and running (fail closed).
 *
 * Settings saves at once; coming back here takes the change. Taking things off the list
 * happens in place (the guard is told to forget its answers); anything that needs the engine
 * to reach a new host restarts the app, because the proxy script is fixed at start.
 */
class MainActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(Languages.attach(base))
    }


    /** One tab: its engine session and what the screen shows for it. */
    private fun desktopEnabled() = Ui.prefs(this).getBoolean(DESKTOP_ENABLED, true)
    private fun desktopDefault() = Ui.prefs(this).getBoolean("desktop", false)

    private inner class Tab(val temporaryContext: String?, var desktop: Boolean) {
        val temporary get() = temporaryContext != null
        var gameView = false
        var rotation = DesktopRotation.PHONE
        val privateReports = PageReports()
        val connection = PageConnection()
        var session: GeckoSession? = null
        var scrollY = 0
        var media: org.mozilla.geckoview.MediaSession? = null
        var playing = false               // its page's player is playing (whatever Settings › Music says)
        var url: String? = null
        var title: String = ""
        var loadProgress: Int? = null
        var requested: String? = null     // a load asked for here: its address, shown until the page's own arrives
        var restoreUrl: String? = null     // renderer lost while this page was hidden
        val recovery = TabRecovery()
        var offerRetry = false            // manual retry after a renderer failure or an expired pause
        var pauseNoticeUntil: java.time.Instant? = null
        var stoppedUrl: String? = null  // a first load stopped before a response. Retryable, never saved.
        val canReload get() = !start && blocked == null && (requested != null || url != null || stoppedUrl != null)
        val canStop get() = !start && blocked == null && loadProgress != null
        var awaitingStart = false         // ...and the engine hasn't started it yet
        var canGoBack = false
        var canGoForward = false
        var history: TabHistory? = null
        var backedToStart = false         // showing the new-tab page because back went there; Forward returns
        var blocked: String? = null       // the "Not on the list" text, when that's what this tab shows
        var blockedUrl: String? = null    // the address it refused, for the "Ask for" buttons
        var lastLoad: String? = null      // the last address the engine was let load here, redirect hops included
        var redirectedFrom: String? = null // a redirect from here was refused: the engine shows its reply here, under the notice
        var underIsReply = false          // ...and it does: Back goes past that reply, not to it
        var unsafe = false                // what it refused, Safe Browsing stopped (a warning, not a refusal)
        var askNote = ""                  // what asking for it said
        var start = true                  // showing the new-tab page (bookmarks)
        var passage: Verse? = null
        var passageScroll = 0
        var restored = false              // reopened at startup: its first page isn't a new visit
        var firstPage = true
        var pendingReader: String? = null // a new background tab waits until it is selected
        var loadFinished = false
        var documentLoaded = false       // stays true across same-document navigations
        var interacted = false
        var edited = false               // prefer keeping a form in memory, never store the input
        var previewId: String? = null
        var restoringPicture: String? = null
        var checkedPicture: String? = null
        var previewTaken = false
        var contentPainted = false
        var previewEpoch = 0L
        var countedUrl: String? = null    // the page last counted for Frequent: a reload or title change isn't another visit
        var reopened: Pair<String, Long>? = null   // the cleaner address last opened instead, and when (betterAddress)
        var lastViewed: Long? = null
        var opener: Tab? = null
        var documentVersion = 0
        var protectedRefused: Allowlist.Entry? = null  // this page wanted protected video, and its site may not play it
        var protectedAllowed = false      // ...or it may, so taking the permission back reaches this page

        val label: String get() = when {
            start -> if (url != null && !backedToStart) tr("Bookmarks") else tr("New tab")
            blocked != null -> blockedUrl?.let(::shortly) ?: tr("Blocked page")
            requested != null || stoppedUrl != null -> shortly(requested ?: stoppedUrl.orEmpty())
            title.isNotBlank() -> title
            else -> url?.let { Allowlist.parseAddress(it, assumeHttps = false)?.host } ?: tr("New tab")
        }
    }

    private lateinit var store: Store
    private lateinit var settings: Settings
    private lateinit var policy: Policy
    private val openAccess = OpenPageAccess { policy }
    private var generalPause: GeneralAccessPause = GeneralAccessPause.None

    private lateinit var root: FrameLayout
    private lateinit var chrome: LinearLayout
    private var gestureInset = 0
    private lateinit var tabsButton: Button
    private lateinit var address: AddressField
    private var knownAddresses: List<String>? = null   // what the bar completes to, while it has the keyboard
    private var barAddress = ""                    // the address the bar stands for; shown whole while editing
    private lateinit var geckoView: GeckoView
    private lateinit var desktopFrame: DesktopFrame
    private lateinit var notice: TextView          // "Not on the list", drawn natively, not as a web page
    private lateinit var noticePage: ScrollView    // the notice, with the "Ask for" buttons under it
    private lateinit var askBox: LinearLayout
    private lateinit var watchHere: Button          // on the note while the tab's video is in the small window
    private lateinit var startPage: LinearLayout   // the new-tab page: lists, and a verse kept at the bottom
    private lateinit var startList: ScrollView
    private lateinit var bar: TabSwipeBar<Tab>
    private lateinit var barArea: LinearLayout
    private lateinit var pageScroll: BrowserScroll
    private lateinit var pageLoad: ProgressBar
    private lateinit var loadBar: LoadBar
    private var refreshNavigation: (() -> Unit)? = null
    private var findBar: FindBar? = null
    private var tabSearch: TabSearch? = null
    private var historyPicker: AlertDialog? = null
    private var checkHistoryPicker: (() -> Unit)? = null
    private var backToTabSearch: (() -> Unit)? = null
    private var reader: ReaderView? = null
    private var translation: PageTranslation? = null
    private val pagePorts = PagePorts()
    private val oledBackgrounds by lazy { OledBackgrounds(this) }
    private val cookieNotices by lazy { CookieNotices(this) }
    private val videoFill by lazy { VideoFill(this) { session, w, h, bars -> if (session != null) lentVideoShape(session, w to h, bars) } }
    private val videoQuality by lazy { VideoQuality(this) }
    private val embedded = EmbeddedPages({ settings.hasSchedules() }) { session ->
        // After this message, so a page that opened inside a closed one is settled first.
        root.post { tabs.firstOrNull { it.session === session }?.let { closeEmbedded(it) }; dailyTimeChanged() }
    }
    private val youtubeCaptions by lazy { YouTubeCaptions(Ui.prefs(this)) }
    private val pageSelection by lazy { PageSelection(this) { copyLink(it, clean = true) } }
    private var guardExtension: WebExtension? = null
    private lateinit var webDownloads: BrowserDownloads
    private val pageOutput by lazy { PageOutput(this) }
    private lateinit var content: FrameLayout
    private var youtubeNotice: YouTubeFocusNotice? = null
    private val protectedReminders by lazy { ProtectedVideoReminders(Ui.prefs(this)) }
    private var protectedQuestion: Pair<Allowlist.Entry, AlertDialog>? = null
    private lateinit var tabSwitcher: LinearLayout
    private lateinit var tabTools: LinearLayout          // Duplicate tab (current tab) and Copy URLs
    private lateinit var cancelTop: TextView             // a tab preview's Cancel bars
    private lateinit var cancelBottom: TextView
    private lateinit var tabList: ScrollView
    private lateinit var reorderTabsButton: Button
    private lateinit var tabDrag: TabReorderDrag
    private var reorderingTabs = false
    private lateinit var tabActions: LinearLayout
    private lateinit var tabOptions: View
    private lateinit var undoTabButton: Button
    /** After a link opens in a tab behind this one ([openBehind]): a button saying so, which goes to it. */
    private lateinit var openedBehindButton: Button
    private var openedBehindTab: Tab? = null
    private val hideOpenedBehind = Runnable { showOpenedBehind(null) }
    private lateinit var recentTabs: RecentTabs
    private var recentlyClosedDialog: AlertDialog? = null
    private val recentTabTimer = Handler(Looper.getMainLooper())
    private val expireRecentTabs = Runnable { refreshUndo() }
    private var tabPreviews: TabPreviews<Tab>? = null
    private var paintedTab: Tab? = null
    private var taskPreviewHidden = false
    // A page's full-screen video plays in a window of its own (VideoActivity, FullScreenVideo).
    private var fullScreenVideoSize: Pair<GeckoSession, Pair<Int, Int>>? = null   // its video's size, said as it went full screen
    private var wholeScreenOn = false              // the page's whole screen here, for the moment before it moves (wholeScreen)
    private var systemBarsHidden = false
    private var barsBefore = 0                     // Android 8 to 10: the bar flags to put back after that
    private var openVideoWindow: Runnable? = null  // the video window, opening once the page has its whole screen here
    private var started = false                    // between onStart and onStop
    private var tabRows = emptyList<TabListEntry>()

    private data class TabListEntry(val tab: Tab, val label: String, val address: String, val active: Boolean,
                                    val savedId: String?, val memberships: List<Pair<String, Int>>, val showGroups: Boolean)

    private var runtime: GeckoRuntime? = null
    private val tabs = mutableListOf<Tab>()
    private val groups = TabGroups<Tab>()
    private val groupUi by lazy { TabGroupUi(this, groups, ::groupsChanged) }
    private val loadedTabs = LoadedTabs<Tab>()
    private var current: Tab? = null
    private var bookmarks = listOf<Bookmark>()
    private var filePrompt: Pair<PromptDelegate.FilePrompt, GeckoResult<PromptResponse>>? = null
    private var pendingLink: String? = null        // a link from another app, opened once the guard is ready
    private var counter: Waiting.Counter? = null   // the first 48 hours, while they run
    private var waiting = false                    // the first 48 hours: only the built-in starting list opens
    private val timer = Handler(Looper.getMainLooper())
    private val scheduleTimer = Handler(Looper.getMainLooper())
    private var scheduleQueued = false
    private val scheduleTick = Runnable {
        // A page can stay open through general access after a timed grant ends.
        // Change which budget is running at that boundary, even with no navigation.
        if (settings.allowUntil.isNotEmpty()) updateDailyTime()
        checkOpenTabs()
    }
    private var limits: DailyLimits? = null
    private val closingEmbedded = mutableSetOf<GeckoSession>()
    private val dailyTick = Runnable { updateDailyTime() }
    private var engineTime: ProxyTime? = null
    private val retryTime = Runnable { checkTime() }
    private val zoneFinder by lazy { ZoneFinder(this) }
    private val travelCheck = Runnable { checkTravelZone() }
    private var nextZoneCheck = 0L

    private fun checkTravelZone() {
        scheduleTimer.removeCallbacks(travelCheck)
        if (!started || !settings.hasSchedules() || !BrowserClock.followsLocation(this) || !zoneFinder.permitted()) return
        val now = SystemClock.elapsedRealtime()
        if (now >= nextZoneCheck) {
            nextZoneCheck = now + 30 * 60_000L
            zoneFinder.detect { zone ->
                if (!started || isDestroyed || isFinishing || !BrowserClock.followsLocation(this) ||
                    zone == null || zone == ScheduleTime.zone) return@detect
                updateDailyTime(flush = true)
                if (BrowserClock.select(this, zone, true)) {
                    store.review.changed(tr("Schedule time zone updated from location"))
                    toast(tr("Schedule time zone · ") + zone.id)
                    checkTime()
                }
            }
        }
        scheduleTimer.postDelayed(travelCheck, nextZoneCheck - now)
    }
    private val clockChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // A wall-clock change can affect Gecko's startup proxy. It never sets the rule clock.
            updateDailyTime(flush = true)
            checkOpenTabs()
            checkTime()
        }
    }

    // Freeze an unavailable reading for this policy until the daily totals and proxy are ready too.
    private fun livePolicy(rules: Settings = settings, pause: GeneralAccessPause = generalPause): Policy {
        val projection = engineTime
        return rules.policy(pause, limits = limits) { projection?.let { ScheduleTime.now(it.at.zone) } }
    }

    private fun checkTime() {
        scheduleTimer.removeCallbacks(retryTime)
        if (!started || !settings.hasSchedules() || engineSettings.isEmpty()) return
        BrowserClock.ensure(this) {
            if (!started || isFinishing || isDestroyed) return@ensure
            val fresh = ProxyTime.current()
            if (fresh == null) scheduleTimer.postDelayed(retryTime, 30_000L)
            else if (engineTime?.matches(fresh) != true) {
                updateDailyTime(flush = true)
                if (runtime != null) saveTabs()
                RestartActivity.restart(this)
            }
        }
    }

    private lateinit var builtPalette: BrowserTheme.Palette
    private var barPlacedBottom = false
    private var warm = false                       // a restart (list changed) or rebuild, not a fresh start
    private var engineSettings = ""                // the browser settings the engine started with
    /** What each page couldn't load: page address → (host → one refused address). */
    private val blocked = PageReports()
    private class PageReports : LinkedHashMap<String, LinkedHashMap<String, Refused>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LinkedHashMap<String, Refused>>?) = size > 30
    }
    /** One refused address, and whether it was a page shown inside the page (a frame) rather than a part. */
    private data class Refused(val url: String, val frame: Boolean)

    private var builtLanguage = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.useTheme(this)
        builtPalette = Ui.palette
        builtLanguage = Languages.tag
        super.onCreate(savedInstanceState)
        val policyRestart = RestartActivity.consumeMarker(this)
        warm = policyRestart || shared != null
        BrowserClock.initialize(this)
        store = Store(filesDir)
        recentTabs = RecentTabs.forBrowser(store)
        Ui.initializeAddressBar(this, store.isFreshInstall())
        try {
            InstallReceipt.initialize(this, store, waitingClock())
        } catch (e: Exception) {
            android.util.Log.e("AllowlistBrowser", "Could not verify this installation", e)
            AlertDialog.Builder(this).setTitle(tr("Setup check unavailable"))
                .setMessage(tr("Android couldn’t verify this installation. Try again to open the browser."))
                .setPositiveButton(tr("Try again")) { _, _ -> recreate() }
                .setNegativeButton(tr("Close")) { _, _ -> finish() }
                .setOnCancelListener { finish() }.show()
            return
        }
        val inEffect = store.settingsAt(waitingClock())
        counter = store.tick(waitingClock())
        // Until a list is in effect (the first 48 hours, or none saved yet) the built-in starting list opens.
        waiting = inEffect == null && counter != null
        settings = inEffect ?: Settings.starter.withPendingBlocks(store.pending())
        CountJob.keepCounting(this, counter != null)
        generalPause = store.generalAccessPause()
        engineTime = ProxyTime.current()
        limits = store.dailyLimits(settings, starting = true)
        policy = livePolicy()
        bookmarks = store.bookmarks()
        webDownloads = BrowserDownloads(this, store, ::downloadAllowed)
        browsers[this] = Unit
        buildScreen()
        if (settings.hasSchedules()) watchClock()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!back()) leave()
            }
        }
        if (savedInstanceState?.getBoolean("launch-link-handled") != true) pendingLink = linkFrom(intent)
        uploads().deleteRecursively()       // copies of files chosen last time
        showNotice(tr("Starting…"))
        if (settings.hasSchedules() && engineTime == null) {
            var begun = false
            val begin = {
                if (!begun && !isFinishing && !isDestroyed) {
                    begun = true
                    engineTime = ProxyTime.current()
                    limits = store.dailyLimits(settings, starting = true)
                    policy = livePolicy()
                    startGuard()
                    checkTime()
                }
            }
            BrowserClock.ensure(this, begin)
            // A network that drops the request can hold it for a minute. Start without the time: only
            // what needs a clock stays closed, and checkTime restarts the engine once there is one.
            scheduleTimer.postDelayed(begin, 4_000L)
        } else startGuard()
        remind()
    }

    private fun isOpen() = settings !== Settings.closed

    /** A list chosen in Settings is in effect: past the first 48 hours, and one has been saved. */
    private fun listInEffect() = !waiting && store.settings() != null

    /** The reminders to tell a trusted partner: after installing, and when the list first opens. */
    private fun remind() {
        val seen = store.notices()
        val now = System.currentTimeMillis()
        when {
            "install" !in seen -> Reminders.show(this, Reminders.install(withWait = waiting, afterReset = counter?.afterReset == true), ::openRegularLink) {
                // Record this first so an interruption cannot leave a new public install awaiting a timer notice.
                if (listInEffect()) store.noticeShown("open", now)
                store.noticeShown("install", now)
            }
            BuildConfig.WAIT_ON_FRESH_INSTALL && "open" !in seen && listInEffect() -> store.settings()?.let { list ->
                Reminders.show(this, Reminders.open(list, safeBrowsingOn(this, list.generalAccessGroup != null)) {
                    Reminders.hoursLabel(this, it)
                }, ::openRegularLink) {
                    store.noticeShown("open", now)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::webDownloads.isInitialized) return
        if (::pageScroll.isInitialized) pageScroll.reset(current?.scrollY ?: 0)
        showVideoAway(inUse = true)
        checkTravelZone()
        checkTime()
        if (isFinishing) return
        if (limits != null) updateDailyTime(flush = true)
        timer.removeCallbacksAndMessages(null)
        // Back from Settings (or the phone's dark mode changed): take what changed.
        if (Ui.paletteFor(this) != builtPalette || builtLanguage != Languages.tag) { recreate(); return }
        // Privacy switches the engine reads only at start: restart to apply them.
        if (engineSettings.isNotEmpty() && engineSignature() != engineSettings) { RestartActivity.restart(this); return }
        runtime?.settings?.let {
            it.preferredColorScheme = colorScheme()
            applyWebTextSize(it)
        }
        oledBackgrounds.refresh()
        cookieNotices.refresh()
        videoFill.refresh()
        if (barAtBottom() != barPlacedBottom) placeBar() else bar.place()
        if (!desktopEnabled() && tabs.any { it.desktop }) {
            // Reset saved and live tabs together. Never start a background load for a preference.
            tabs.filter { it.desktop }.forEach { setDesktopMode(it, false) }
            saveTabs()
        }
        updateTabPreviewSetting()
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList() else refreshUndo()
        if (settings.hasSchedules()) checkOpenTabs()
        else if (startPage.visibility == View.VISIBLE && Ui.prefs(this).getBoolean(DAILY_VERSE, false)) drawStartPage()
        reader?.onResume()
        // Bookmarks added by importing a copy in Settings: take them, so the next change here keeps them.
        store.bookmarks().takeIf { it != bookmarks }?.let {
            bookmarks = it
            if (startPage.visibility == View.VISIBLE) drawStartPage()
        }
        if (!waiting) { takeListChanges(); return }
        // The first 48 hours: count, and once they're up restart, so the engine starts with the list.
        counter = store.tick(waitingClock())
        if (counter == null && store.settings() != null) { RestartActivity.restart(this); return }
        if (counter == null) waiting = false   // up, but no list saved yet: the starting list stays
        takeListChanges()
        CountJob.keepCounting(this, counter != null)
        if (startPage.visibility == View.VISIBLE) drawStartPage()
        timer.postDelayed({ onResume() }, 10 * 60 * 1000L)
    }

    /** Apply all saved filter changes together, including the engine proxy and the guard's cache. */
    private fun takeListChanges() {
        val savedPause = store.generalAccessPause()
        val saved = store.settings() ?: Settings.starter.withPendingBlocks(store.pending())
        if (saved != settings.withoutExpiredBlocks()) {
            // A page just approved opens after the restart, in the tab that refused it.
            saveTabs(livePolicy(saved, savedPause))
            RestartActivity.restart(this)
        }
        // Paused or resumed from Settings or Admin › Browser mode.
        else if (savedPause == generalPause) openAccess.saved = null     // changed and changed back: nothing tighter is left
        else {
            generalPause = savedPause
            if (settings.generalAccessGroup == null) { openAccess.saved = null; return }
            policy = livePolicy()
            checkOpenTabs()
            saveTabs()
            RestartActivity.restart(this)
        }
    }

    private fun recheckSavedRules() {
        if (isFinishing || isDestroyed) return
        val saved = store.settings() ?: Settings.starter.withPendingBlocks(store.pending())
        val pause = store.generalAccessPause()
        updateDailyTime(flush = true)
        openAccess.saved = if (saved == settings.withoutExpiredBlocks() && pause == generalPause) null
            else saved.policy(pause, limits = store.dailyLimits(saved))
        checkOpenTabs()
    }

    private fun watchClock() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(clockChanges, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(clockChanges, filter)
    }

    // Wait for the end of a tab or window change before counting the new page. Closing a tab
    // for reaching its limit can itself change the selection.
    private fun dailyTimeChanged() {
        if (limits == null) return
        scheduleTimer.removeCallbacks(dailyTick)
        scheduleTimer.post(dailyTick)
    }

    private fun updateDailyTime(
        flush: Boolean = false,
    ) {
        val clock = limits ?: return
        val now = ScheduleTime.now() ?: return
        scheduleTimer.removeCallbacks(dailyTick)
        val urls = tabs.flatMap { tab ->
            val visible = if (isLent(tab)) FullScreenVideo.lent?.visible == true
                else started && tab === current && !tab.start && tab.blocked == null && tabSwitcher.visibility != View.VISIBLE
            val url = tab.url?.takeIf { (visible || tab.playing) && tab.session != null && tab.restoreUrl == null }
                ?: return@flatMap emptyList()
            // A video from another site inside this page spends that site's minutes too.
            listOf(url) + embedded.spending(tab.session, visible, tab.playing)
                .filterNot { inner -> settings.captcha.any { it.allows(inner) } }
        }
        val update = clock.update(urls, SystemClock.elapsedRealtime(), now, generalPause)
        if (update.save || flush) saveDailyTime(clock)
        for (message in update.warnings) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        update.delay?.let { scheduleTimer.postDelayed(dailyTick, it) }
        if (update.recheck) checkOpenTabs()
    }

    private fun saveDailyTime(clock: DailyLimits) {
        BrowserClock.remember(this)
        runCatching { store.saveDailyTime(clock) }.onFailure { Log.e(TAG, "Could not save daily time", it) }
    }

    /** Keep checking while an open tab can play in the background. No wake-up alarms are needed. */
    private fun checkOpenTabs() {
        webDownloads.recheck()
        if (settings.hasSchedules()) BrowserClock.remember(this)
        var changed = false
        val at = if (tabs.any { it.pauseNoticeUntil != null }) ScheduleTime.read() else null
        for (tab in tabs) {
            // Never load an old request automatically when its timer runs out.
            val until = tab.pauseNoticeUntil
            if (until != null && at != null && at >= until) {
                tab.pauseNoticeUntil = null
                val target = tab.blockedUrl
                if (target != null && tab.blocked != null && !tab.unsafe && !tab.start) {
                    val remaining = openAccess.pageProblem(target)
                    block(tab, shortly(target), remaining ?: tr("This pause has ended."), target, retry = remaining == null)
                }
            }
            val url = tab.url ?: continue
            val reason = openAccess.pageProblem(url)
            if (reason == null) {
                closeEmbedded(tab)
                // The permission was taken back in Settings while this page may still be playing.
                if (tab.protectedAllowed && !openAccess.allowsProtectedVideo(url)) {
                    tab.protectedAllowed = false
                    reload(tab)
                }
                continue
            }
            closePage(tab, url, reason, refresh = false)
            changed = true
        }
        if (changed) { saveTabs(); updateBar() }
        refreshUndo()
        tabSearch?.refresh()
        checkHistoryPicker?.invoke()
        if (startPage.visibility == View.VISIBLE) drawStartPage()
        scheduleTimer.removeCallbacks(scheduleTick)
        scheduleQueued = false
        if (webDownloads.pending || tabs.any { it.url != null || it.pauseNoticeUntil != null } || startPage.visibility == View.VISIBLE || recentTabs.hasRecent) {
            queueScheduleCheck()
        }
    }

    /** The page may stay, but not one inside it whose own site's hours or minutes are over. */
    private fun closeEmbedded(tab: Tab) {
        val session = tab.session ?: return
        val top = tab.url ?: return
        val allowed = { inner: String -> openAccess.allowsFrame(inner, top) }
        val refused = embedded.refused(session, allowed)
        if (refused.isEmpty()) return
        embedded.close(session, allowed)
        if (!closingEmbedded.add(session)) return
        if (tab === current) refused.first().let { inner ->
            toast("${shortly(inner)}: ${policy.restriction(inner) ?: openAccess.pageProblem(inner) ?: tr("Not on the list.")}")
        }
        // It should be gone at once. If it isn't, load the page again: the guard refuses that part of it now.
        scheduleTimer.postDelayed({
            closingEmbedded.remove(session)
            if (tab.session === session && embedded.refused(session) { openAccess.allowsFrame(it, tab.url) }.isNotEmpty()) session.reload()
        }, 3_000L)
    }

    /** The browser settings that need an engine restart, as one string to compare. */
    private fun engineSignature(): String {
        val p = Ui.prefs(this)
        return listOf("gpc", "webrtc-off", "autoplay-off", "rfp", "private", "background-audio").joinToString(",") { k ->
            k + "=" + p.getBoolean(k, k in setOf("gpc", "webrtc-off", "autoplay-off", "background-audio"))
        } + ",safe-browsing=" + safeBrowsingOn() + ",dns=" + secureDns()
    }

    private fun secureDns() = SecureDns.from(Ui.prefs(this).getString(SecureDns.KEY, null))

    /** Google Safe Browsing for the list in effect (see [SafeBrowsing.on]); only builds with the makers' key. */
    private fun safeBrowsingOn() = safeBrowsingOn(this, settings.generalAccessGroup != null)

    /** The engine's preferences for the privacy switches and "Show pictures". */
    private fun enginePrefs(): Map<String, Any> {
        val p = Ui.prefs(this)
        val gpc = p.getBoolean("gpc", true)
        return mapOf(
            "privacy.globalprivacycontrol.enabled" to gpc,
            "privacy.globalprivacycontrol.functionality.enabled" to gpc,
            "media.peerconnection.enabled" to !p.getBoolean("webrtc-off", true),
            "privacy.resistFingerprinting" to p.getBoolean("rfp", false),
            "media.autoplay.default" to if (autoplayBlocked()) 5 else 0,
            "permissions.default.image" to if (settings.loadPictures) 1 else 2,
        ) + secureDns().prefs()
    }

    private fun autoplayBlocked() = Ui.prefs(this).getBoolean("autoplay-off", true)

    private fun backgroundAudio() = Ui.prefs(this).getBoolean("background-audio", true)

    /** A page's player: tell the media notification what's playing, so it can keep going in the background. */
    private fun mediaDelegate(tab: Tab) = object : org.mozilla.geckoview.MediaSession.Delegate {
        // While music plays, the tab's page keeps full priority even when hidden, so Android doesn't
        // slow or freeze it: that page is what starts the next song. Lowered a minute after a pause
        // (not at once: there's a short pause between songs) or when the player goes away.
        private var controls = MediaControls()
        private val later = Handler(Looper.getMainLooper())
        private val lower = Runnable { tab.session?.setPriorityHint(GeckoSession.PRIORITY_DEFAULT) }

        private fun keepPriority(session: GeckoSession, on: Boolean) {
            later.removeCallbacks(lower)
            if (on) session.setPriorityHint(GeckoSession.PRIORITY_HIGH) else later.postDelayed(lower, 60_000L)
        }

        // A temporary tab's title and site never reach the controls (MediaService.private).
        private fun site() = if (tab.temporary) "" else tab.url?.let { Allowlist.parseAddress(it, assumeHttps = false)?.host?.removePrefix("www.") } ?: ""
        private fun title(meta: String?) = if (tab.temporary) "" else meta?.takeIf { it.isNotBlank() } ?: tab.title

        /**
         * Controls follow the last tab that actually played, including while it is paused.
         * Another tab can send titles or become active before the user starts its player.
         */
        private fun takeControls(media: org.mozilla.geckoview.MediaSession, starts: Boolean): Boolean {
            val other = MediaService.gecko?.takeIf { it !== media }
            if (other != null && MediaService.hasPlayed && !starts) return false
            if (other != null) { MediaService.title = ""; MediaService.artist = "" }   // another tab's title
            MediaService.gecko = media
            MediaService.controls = controls
            MediaService.private = tab.temporary
            MediaService.site = site()
            if (MediaService.title.isBlank()) MediaService.title = title(null)
            return true
        }

        override fun onActivated(session: GeckoSession, media: org.mozilla.geckoview.MediaSession) {
            if (session !== tab.session) return
            tab.media = media
            if (!backgroundAudio() || !takeControls(media, starts = false)) return
            MediaService.keep()
        }

        // Between songs the player goes away and a new one starts: keep the priority and the
        // media service through the gap (see MediaService.ended).
        override fun onDeactivated(session: GeckoSession, media: org.mozilla.geckoview.MediaSession) {
            if (session === tab.session) playing(tab, false)
            keepPriority(session, false)
            controls = MediaControls()
            MediaService.ended(this@MainActivity, media)
        }

        override fun onMetadata(session: GeckoSession, media: org.mozilla.geckoview.MediaSession, meta: org.mozilla.geckoview.MediaSession.Metadata) {
            if (session !== tab.session || !backgroundAudio()) return
            tab.media = media
            if (!takeControls(media, starts = false)) return
            MediaService.title = title(meta.title)
            MediaService.artist = if (tab.temporary) "" else meta.artist ?: ""
            MediaService.site = site()
            MediaService.update(this@MainActivity)
        }

        override fun onPlay(session: GeckoSession, media: org.mozilla.geckoview.MediaSession) {
            if (session !== tab.session) return
            if (MediaService.controls === controls && controls.shouldStayPaused(SystemClock.elapsedRealtime())) {
                media.pause()
                return
            }
            tab.media = media
            playing(tab, true)
            if (!backgroundAudio()) return
            controls.playback(true, SystemClock.elapsedRealtime())
            takeControls(media, starts = true)
            MediaService.played(this@MainActivity) {
                val url = tab.url
                !isDestroyed && tab.session === session && session.isOpen && tab.media === media &&
                    tab.blocked == null && backgroundAudio() && url != null && policy.allowsPage(url) &&
                    try {
                        val saved = store.settings() ?: Settings.starter.withPendingBlocks(store.pending())
                        livePolicy(saved, store.generalAccessPause()).allowsPage(url)
                    } catch (_: java.io.IOException) { false }
            }
            MediaService.playing = true
            keepPriority(session, true)
            MediaService.update(this@MainActivity)
        }

        override fun onPause(session: GeckoSession, media: org.mozilla.geckoview.MediaSession) {
            if (session !== tab.session) return
            playing(tab, false)
            controls.playback(false, SystemClock.elapsedRealtime())
            if (MediaService.gecko !== media) return
            keepPriority(session, false)
            MediaService.playing = false
            MediaService.update(this@MainActivity)
        }

        override fun onStop(session: GeckoSession, media: org.mozilla.geckoview.MediaSession) = onPause(session, media)

        override fun onFeatures(session: GeckoSession, media: org.mozilla.geckoview.MediaSession, features: Long) {
            if (session !== tab.session) return
            controls.features = features
            if (MediaService.controls === controls) MediaService.update(this@MainActivity)
        }

        override fun onPositionState(
            session: GeckoSession, media: org.mozilla.geckoview.MediaSession,
            state: org.mozilla.geckoview.MediaSession.PositionState,
        ) {
            if (session !== tab.session || !backgroundAudio()) return
            val wasSeekable = controls.canSeek
            controls.position(state.position, state.duration, state.playbackRate, SystemClock.elapsedRealtime())
            // Rebuild the notification only when buttons change, not with every position report.
            if (MediaService.controls === controls && wasSeekable != controls.canSeek) MediaService.update(this@MainActivity)
        }

        // The video that went full screen: its shape, for turning the phone and for the picture-in-picture window.
        override fun onFullscreen(
            session: GeckoSession, media: org.mozilla.geckoview.MediaSession, enabled: Boolean,
            meta: org.mozilla.geckoview.MediaSession.ElementMetadata?,
        ) {
            if (session !== tab.session || !enabled) return
            val size = meta?.let { VideoWindow.size(it.width, it.height) } ?: return
            // Said before its window opened: the window takes it as it opens.
            if (!lentVideoShape(session, size) && tab == current) fullScreenVideoSize = session to size
        }
    }

    private fun colorScheme() = when (Ui.themeChoice(this).mode) {
        BrowserTheme.Mode.SYSTEM -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
        BrowserTheme.Mode.LIGHT -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
        BrowserTheme.Mode.DARK -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
    }

    override fun onPause() {
        if (limits != null) updateDailyTime(flush = true)
        timer.removeCallbacksAndMessages(null)
        if (::bar.isInitialized) bar.cancelGesture()
        tabPreviews?.cancelGesture()
        super.onPause()
    }

    // ---- the screen ---------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")   // the address bar's touch listener only swaps its text
    private fun buildScreen() {
        tabsButton = Ui.button(this, "") { showTabList(tabSwitcher.visibility != View.VISIBLE) }.apply {
            minWidth = 0; minimumWidth = dp(48)
            setTypeface(typeface, Typeface.BOLD)
            contentDescription = tr("Tabs")
            setOnLongClickListener {
                current?.let(::pickGroups)
                true
            }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, tr("Tab groups")))
                }
            }
        }
        address = AddressField(this).apply {
            hint = uiString(R.string.website_address)
            completer = { typed ->
                if (!Ui.prefs(this@MainActivity).getBoolean(AddressCompletion.PREF, true)) null
                else AddressCompletion.complete(typed, knownAddresses())
            }
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO   // addresses aren't for autofill services
            // Pure Black: the field is as black as the bar, so a quiet outline shows where it is.
            background = Ui.rounded(this@MainActivity, Ui.SAND, radius = 20, stroke = Ui.LINE.takeIf { Ui.black })
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = dp(48)
            textSize = ADDRESS_SP
            setTextColor(Ui.INK)
            setHintTextColor(Ui.GREY)
            setOnEditorActionListener { _, actionId, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_GO || enter) { go(text.toString()); true } else false
            }
            // Touched: the full address goes in at once, before Android's tap or long-press handling
            // (changing the text during a long-press crashes Android's selection). Tapped: all
            // selected, to type over or long-press and copy. Left: back to the address as it fits.
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> if (!hasFocus()) {
                        textSize = ADDRESS_SP
                        if (text.toString() != barAddress) setText(barAddress)
                    }
                    // Taken: the keyboard. Android asks for it itself only sometimes when a tap gives
                    // the bar focus (over a YouTube video, often not), so the bar asks too.
                    MotionEvent.ACTION_UP -> post {
                        if (hasFocus()) getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
                        else fitAddress()
                    }
                    // Touched but not taken (a swipe off the bar): show it as it fits again.
                    MotionEvent.ACTION_CANCEL -> post { if (!hasFocus()) fitAddress() }
                }
                false
            }
            setOnFocusChangeListener { _, focused ->
                knownAddresses = null
                updateWarning()
                if (focused) {
                    textSize = ADDRESS_SP
                    if (text.toString() != barAddress) setText(barAddress)
                    selectAll()
                } else {
                    fitAddress()
                    post { tryNewTabReader(); updateYouTubeNotice() }
                }
            }
            addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                if (r - l != oldR - oldL) post { if (!hasFocus()) fitAddress() }
            }
            // Long-press: Cut, Copy, Paste, Select all and Share, but not "Open" or "Search" in
            // another app: those would take the address outside the list. Copy clean link when the
            // selected address carries tracking.
            setTextClassifier(TextClassifier.NO_OP)
            val copyClean = View.generateViewId()
            fun selectedLink() = text.toString().substring(minOf(selectionStart, selectionEnd).coerceAtLeast(0),
                maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)).let(CleanLink::cleaner)
            val keepInside = object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu) = true
                override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.removeGroup(android.R.id.textAssist)
                    for (i in menu.size() - 1 downTo 0) {
                        val item = menu.getItem(i)
                        if (item.intent?.action == Intent.ACTION_PROCESS_TEXT) menu.removeItem(item.itemId)
                    }
                    // With Copy's order: Android shows it after Copy and Paste, before Share.
                    val copyOrder = menu.findItem(android.R.id.copy)?.order ?: 0
                    if (selectedLink() == null) menu.removeItem(copyClean)
                    else if (menu.findItem(copyClean) == null) menu.add(Menu.NONE, copyClean, copyOrder, tr("Copy clean link"))
                    return true
                }
                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    if (item.itemId != copyClean) return false
                    selectedLink()?.let { copyLink(it, clean = true) }
                    mode.finish()
                    return true
                }
                override fun onDestroyActionMode(mode: ActionMode) {}
            }
            customSelectionActionModeCallback = keepInside
            customInsertionActionModeCallback = keepInside
        }
        val menuInset = dp(48) - dp(44)
        val menu = Ui.iconButton(this, R.drawable.ic_more_vertical, tr("Menu"), onClick = ::showMenu).apply {
            // Extend the hit area into the existing gap on the left while keeping the button's outline.
            background = android.graphics.drawable.InsetDrawable(background, menuInset, 0, 0, 0)
            setPadding(menuInset, 0, 0, 0)
        }
        bar = TabSwipeBar(address, { groups.visible(tabs) }, current = { current }, atBottom = { barPlacedBottom },
            startPage = { current?.start == true }, select = { select(it) }).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.PAPER)
            addView(tabsButton)
            addView(address, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6) - menuInset
            })
            addView(menu)
        }
        barArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.PAPER)
            isClickable = true   // gaps between controls must not pass taps to the page behind them
            addView(bar)
        }
        pageLoad = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.ColorDrawable(Ui.LINE),
                android.graphics.drawable.ClipDrawable(android.graphics.drawable.ColorDrawable(Ui.BLUE),
                    Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL),
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        loadBar = LoadBar(pageLoad)
        geckoView = object : GeckoView(this@MainActivity) {
            // Send the event to Gecko exactly once. Ask for the detailed result only on a possible pull.
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) current?.let {
                    it.interacted = true
                    it.pendingReader = null
                }
                if (pageScroll.touch(event, event.actionMasked == MotionEvent.ACTION_DOWN && onShorts()) && session != null) {
                    pageScroll.checkPull(onTouchEventForDetailResult(event))
                    return true
                }
                return super.onTouchEvent(event)
            }
        }
        notice = TextView(this).apply {
            textSize = 18f
            setTextColor(Ui.INK)
        }
        askBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        // Outlined like the Ask buttons: in pure black, only the outline and words light up.
        watchHere = Ui.button(this, tr("Watch it in this tab")) {}.apply {
            background = Ui.rounded(this@MainActivity, Ui.PAPER, stroke = Ui.BLUE)
            setTextColor(Ui.BLUE); setTypeface(typeface, Typeface.BOLD)
            visibility = View.GONE
        }
        noticePage = ScrollView(this).apply {
            setBackgroundColor(Ui.PAPER)
            visibility = View.GONE
            isClickable = true                  // don't let taps reach the page underneath
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(24), dp(24), dp(24))
                addView(notice)
                addView(watchHere, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(20) })
                addView(askBox)
            })
        }
        startList = ScrollView(this)
        startPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.PAPER); visibility = View.GONE; isClickable = true
            addView(startList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        tabList = object : ScrollView(this) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                if (reorderingTabs) dispatchToList(event) else tabPreviews?.dispatch(event, ::dispatchToList) ?: dispatchToList(event)

            private fun dispatchToList(event: MotionEvent) = super.dispatchTouchEvent(event)
        }.apply { isFillViewport = true; isClickable = true }
        undoTabButton = Ui.button(this, tr("Undo close tab"), onClick = { undoCloseTab() }).apply {
            background = Ui.rowPress(this@MainActivity)
            setTextColor(Ui.BLUE)
            textSize = 14f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
        }
        val newTabButton = Ui.newTabButton(this) { newTab(null) }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            contentDescription = tr("Open a new tab")
        }
        tabOptions = Ui.iconButton(this, R.drawable.ic_expand_more, tr("Temporary tab options")) { showTemporaryTabMenu() }.apply {
            tooltipText = contentDescription
            visibility = View.GONE
        }
        val newTabActions = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(newTabButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(tabOptions, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT).apply { marginStart = dp(4) })
        }
        tabActions = Ui.endOfLine(this, newTabActions, undoTabButton, maxEndFraction = .43f).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            dividerDrawable = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                setSize(dp(8), dp(6))
            }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        tabTools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tabDrag = TabReorderDrag(tabList)
        reorderTabsButton = Ui.button(this, tr("Reorder")) { setTabReordering(!reorderingTabs) }.apply {
            minWidth = 0
            minimumWidth = 0
            textSize = 14f
            background = android.graphics.drawable.InsetDrawable(
                Ui.rounded(this@MainActivity, Ui.PAPER, radius = 12, stroke = Ui.LINE), 0, dp(5), 0, dp(5))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(Ui.BLUE)
        }
        val tabControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tabTools, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(reorderTabsButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) })
        }
        val tabHeader = Ui.endOfLine(this, heading(tr("Tabs")), tabControls, maxEndFraction = .73f).apply {
            setPadding(dp(20), dp(4), dp(16), dp(4))
        }
        tabSwitcher = column().apply {
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Ui.PAPER)
            visibility = View.GONE
            addView(tabHeader)
            addView(groupUi.filters, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(View(this@MainActivity).apply { setBackgroundColor(Ui.LINE) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
            addView(tabList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        // While a tab preview shows, these cover the Tabs view's top and bottom rows (see TabPreviews):
        // the paper, with a soft red pill behind the word, stronger while a finger is over it.
        fun cancelBar(edge: Int) = TextView(this).apply {
            text = tr("Cancel")
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            val pill = SoftPill(this)
            setTextColor(pill.ink)
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.ColorDrawable(Ui.PAPER),   // covers the rows beneath
                pill,
            ))
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, dp(56), edge)
        }
        cancelTop = cancelBar(Gravity.TOP)
        cancelBottom = cancelBar(Gravity.BOTTOM)
        // Floats over the page's bottom edge: a pill outlined in blue.
        openedBehindButton = Ui.button(this, "") {
            val tab = openedBehindTab
            showOpenedBehind(null)
            if (tab != null && tab in tabs) select(tab)
        }.apply {
            background = Ui.rounded(this@MainActivity, Ui.PAPER, radius = 24, stroke = Ui.BLUE)
            elevation = dp(6).toFloat()
            maxLines = 2
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content = FrameLayout(this).apply {
            for (v in listOf(noticePage, startPage, tabSwitcher)) addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(pageLoad, FrameLayout.LayoutParams(MATCH_PARENT, dp(4)))
            addView(openedBehindButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(16), 0, dp(16), dp(16))
            })
            addView(cancelTop)
            addView(cancelBottom)
            // A notice or the new-tab page showing or going away lays this out again.
            viewTreeObserver.addOnGlobalLayoutListener { hideCovered() }
        }
        if (settings.youtubeFocus) youtubeNotice = YouTubeFocusNotice(content)
        chrome = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root = FrameLayout(this).apply {
            isFocusableInTouchMode = true       // takes focus from the address bar after "Go"
            // Only a place for focus to rest: no highlight over the whole screen after a keyboard's Enter.
            defaultFocusHighlightEnabled = false
            setBackgroundColor(Ui.PAPER)
            // Only the native screens and controls share a column. Gecko can now slide under it
            // without reallocating its surface when the address bar moves.
            desktopFrame = DesktopFrame(geckoView)
            addView(desktopFrame, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(chrome, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        placeBar()
        pageScroll = BrowserScroll(barArea, geckoView, desktopFrame, content, { barPlacedBottom }, {
            started && !desktopFrame.fitted && !wholeScreenOn && !isLent(current) && !address.hasFocus() && findBar == null &&
                tabSwitcher.visibility != View.VISIBLE && noticePage.visibility != View.VISIBLE &&
                startPage.visibility != View.VISIBLE && visiblePage() != null
        }, onQuietShort = { quiet ->
            if (!wholeScreenOn) {
                windowBlack(quiet || black)
                hideSystemBars(quiet)
            }
        }) { current?.takeIf { it.canReload && !it.canStop }?.let { reload(it) } }
        fitBrowserWindow()
        setContentView(root)
        Ui.dressWindow(this)
    }

    @Suppress("DEPRECATION") // Android 10 has gesture navigation, but no typed window insets.
    private fun fitBrowserWindow() {
        if (Build.VERSION.SDK_INT < 29) return
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.run {
            systemUiVisibility = systemUiVisibility or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT < 35) window.navigationBarColor = Color.TRANSPARENT
        var keyboard = false
        root.setOnApplyWindowInsetsListener { v, insets ->
            val b: Insets
            val overlap: Int
            val now: Boolean
            if (Build.VERSION.SDK_INT >= 30) {
                // Keep cutouts clear except when video is zoomed to fill the whole screen.
                val bars = if (systemBarsHidden) 0 else WindowInsets.Type.systemBars()
                val cutout = if (wholeScreenOn && videoFill.on) 0 else WindowInsets.Type.displayCutout()
                val safe = cutout or WindowInsets.Type.ime()
                b = insets.getInsets(bars or safe)
                now = insets.isVisible(WindowInsets.Type.ime())
                overlap = if (systemBarsHidden) 0 else gestureOverlap(
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                    insets.getInsets(WindowInsets.Type.tappableElement()).bottom,
                    insets.getInsets(safe).bottom,
                )
            } else {
                b = insets.systemWindowInsets
                now = b.bottom > insets.stableInsets.bottom
                overlap = if (systemBarsHidden || now) 0 else gestureOverlap(
                    b.bottom, insets.tappableElementInsets.bottom, insets.displayCutout?.safeInsetBottom ?: 0,
                )
            }
            v.setPadding(b.left, b.top, b.right, b.bottom - overlap)
            if (gestureInset != overlap) {
                gestureInset = overlap
                padControls()
            }
            // When the keyboard closes, restore the address or the Find options.
            if (keyboard && !now && address.hasFocus()) root.post { if (address.hasFocus()) root.requestFocus() }
            findBar?.field?.takeIf { keyboard && !now && it.hasFocus() }?.let { f -> root.post { if (f.hasFocus()) root.requestFocus() } }
            keyboard = now
            if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else insets.consumeSystemWindowInsets()
        }
    }

    /** The bar at the top or, for reach with the keyboard open, at the bottom (remembered). */
    private fun barAtBottom() = Ui.prefs(this).getBoolean("bar-bottom", false)

    // Keep taps clear of the system gesture line, even when a web page draws right behind it.
    private fun padControls() {
        barArea.setPadding(0, 0, 0, if (barPlacedBottom) gestureInset else 0)
        content.setPadding(0, 0, 0, if (barPlacedBottom) 0 else gestureInset)
    }

    private fun placeBar() {
        barPlacedBottom = barAtBottom()
        bar.place()
        // The explanation sits between the address and the page, clear of the keyboard.
        barArea.removeView(address.connectionNote)
        barArea.addView(address.connectionNote, if (barPlacedBottom) 0 else -1,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        tabPreviews?.cancelGesture()
        tabSwitcher.removeView(tabActions)
        // Only the creation row travels with the address bar. Keep the title and tools together.
        tabSwitcher.addView(tabActions, if (barPlacedBottom) -1 else 0)
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList(alignToBar = true)
        chrome.removeAllViews()
        padControls()
        val barParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        val contentParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        (pageLoad.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = if (barPlacedBottom) Gravity.BOTTOM else Gravity.TOP
            pageLoad.layoutParams = this
        }
        if (barPlacedBottom) { chrome.addView(content, contentParams); chrome.addView(barArea, barParams) }
        else { chrome.addView(barArea, barParams); chrome.addView(content, contentParams) }
        if (::pageScroll.isInitialized) pageScroll.reset(current?.scrollY ?: 0)
    }

    /** The menu owns page commands. Settings receives only a safe block target. */
    private fun showMenu(anchor: View) {
        val tab = current
        val menu = BrowserMenu(this, root.width, barAtBottom())
        val window = menu.window
        fun navButton(icon: Int, name: String, enabled: Boolean, action: () -> Unit) =
            Ui.iconButton(this@MainActivity, icon, name) { window.dismiss(); action() }.apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else .35f
            }
        fun historyButton(forward: Boolean, icon: Int, label: String, action: () -> Unit) =
            navButton(icon, label, false, action).apply {
                setOnLongClickListener {
                    window.dismiss()
                    if (tab != null && tab === current) showTabHistory(tab, forward)
                    true
                }
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        if (host.isEnabled && host.isLongClickable) {
                            val name = if (forward) tr("Show later pages in this tab") else tr("Show earlier pages in this tab")
                            info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, name))
                        }
                    }
                }
            }
        val backButton = historyButton(false, R.drawable.ic_arrow_back, tr("Back")) { back(system = false) }
        val forwardButton = historyButton(true, R.drawable.ic_arrow_forward, tr("Forward")) { forward() }
        val loadButton = navButton(R.drawable.ic_reload, tr("Reload"), false) {
            if (tab != null && tab === current) {
                if (tab.canStop) stopLoading(tab) else reload(tab)
            }
        }
        val here = visiblePage()
        val page = if (tab != null && here != null) MenuPage(tab, here) else null
        val reportButton = page?.let { target ->
            menu.tile(MenuTool.BLOCKED.label, R.drawable.ic_shield, MenuTool.BLOCKED.description) {
                target.showReport()
            }
        }
        val canChooseDesktop = page != null && desktopEnabled()
        if (page != null && canChooseDesktop) {
            loadButton.setOnLongClickListener {
                window.dismiss()
                page.reloadOptions(anchor)
                true
            }
            loadButton.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    if (host.isEnabled && host.isLongClickable) info.addAction(
                        AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, tr("Desktop site options")))
                }
            }
        }
        // The page can finish while the menu is still open.
        var showingStop = false
        refreshNavigation = {
            if (page != null && reportButton != null && reportButton.isEnabled != page.hasReport) {
                val available = page.hasReport
                menu.tileState(reportButton, if (available) MenuTool.BLOCKED.description
                    else tr("Blocked, no blocked requests recorded for this page"), available)
            }
            backButton.isEnabled = canBack(tab)
            forwardButton.isEnabled = canForward(tab)
            backButton.alpha = if (backButton.isEnabled) 1f else .35f
            forwardButton.alpha = if (forwardButton.isEnabled) 1f else .35f
            val hasHistory = tab?.history != null && tab.blocked == null
            backButton.isLongClickable = backButton.isEnabled && hasHistory && (tab.canGoBack || tab.start)
            forwardButton.isLongClickable = forwardButton.isEnabled && hasHistory && (tab.canGoForward || tab.start)
            val stop = tab?.canStop == true
            if (showingStop != stop) {
                showingStop = stop
                loadButton.setImageResource(if (stop) R.drawable.ic_close else R.drawable.ic_reload)
                loadButton.contentDescription = if (stop) tr("Stop loading") else tr("Reload")
            }
            loadButton.isEnabled = stop || tab?.canReload == true
            loadButton.isLongClickable = canChooseDesktop && !stop && loadButton.isEnabled
            loadButton.alpha = if (loadButton.isEnabled) 1f else .35f
        }
        refreshNavigation?.invoke()
        menu.navigation(backButton, forwardButton, loadButton) { newTab(null) }
        val bookmarks = menu.pair(tr("Bookmarks"), R.drawable.ic_bookmarks, {
            if (tabSwitcher.visibility == View.VISIBLE) showTabList(false)
            if (address.hasFocus()) hideKeyboard()
            if (tab?.start == false) tab.backedToStart = false
            showStartPage(true, jumpToBookmarks = true)
        }, tr("Add"), tr("Add bookmark"), ::addBookmark, R.drawable.ic_add_bookmark)

        val across = if (tabs.any { searchableRegularTab(it) != null }) ::openTabSearch else null
        val find = if (page != null && here != null) {
            menu.pair(tr("Find in page"), R.drawable.ic_find, { page.use { openFind() } },
                tr("Across tabs"), tr("Find across tabs"), across)
        } else across?.let(menu::findAcrossTabs)
        val prefs = Ui.prefs(this)
        val layout = MenuLayout.read(prefs.getString(MenuLayout.KEY, null))
        menu.rows(layout, bookmarks, find)
        val printable = here != null && store.webDownloadsEnabled() && downloadAllowed(here)
        refreshUndo()
        fun button(tool: MenuTool): Button? {
            fun icon(drawable: Int, action: () -> Unit) = menu.tile(tool.label, drawable, tool.description, action = action)
            when (tool) {
                MenuTool.BOOKMARKS, MenuTool.FIND -> return null // Paired rows above.
                MenuTool.HISTORY -> return icon(R.drawable.ic_history) { openSettings(SettingsActivity.Screen.HISTORY) }
                MenuTool.DOWNLOADS -> return icon(R.drawable.ic_download) { openSettings(SettingsActivity.Screen.DOWNLOADS) }
                MenuTool.GROUPS -> return if (tab == null || tab.temporary) null else icon(R.drawable.ic_groups) { pickGroups(tab) }
                MenuTool.RECENT -> return if (!recentTabs.hasRecent) null else icon(R.drawable.ic_history) { undoCloseTab(list = true) }
                MenuTool.TEMPORARY -> return if (!prefs.getBoolean(TEMPORARY_TABS_PREF, false)) null
                    else icon(R.drawable.ic_temporary) { newTemporaryTab() }
                else -> Unit
            }
            if (page == null || here == null || tab == null) return null
            return when (tool) {
                MenuTool.READER -> menu.tile(tool.label, R.drawable.ic_reader, tool.description, hold = { readerOptions(this) }) {
                    page.use { openReader() }
                }
                MenuTool.SHARE -> icon(R.drawable.ic_share) { page.use { if (!shareText(here)) toast(tr("Sharing is unavailable.")) } }
                MenuTool.PRINT -> menu.tile(tool.label, R.drawable.ic_print, if (printable) tool.description
                    else tr("Print requires a listed page and web downloads"), enabled = printable) { page.print() }
                MenuTool.BLOCKED -> reportButton
                MenuTool.TRANSLATE -> {
                    val known = PageTranslation.confirmed(this, tab.session)
                    menu.tile(tool.label, R.drawable.ic_translate,
                        if (known) tool.description else tr("Translate, tap to check available languages"),
                        muted = !known) { page.translate() }
                }
                MenuTool.SHORTCUT -> if (tab.temporary) null else icon(R.drawable.ic_shortcut) { page.shortcut() }
                MenuTool.SHRED -> if (tab.temporary) null else icon(R.drawable.ic_shred) { page.shred() }
                MenuTool.SAVE -> if (!printable) null else icon(R.drawable.ic_pdf) { page.savePdf() }
            }
        }
        val buttons = layout.order.associateWith(::button)
        menu.tools(layout.icons(MenuPlace.MAIN).mapNotNull(buttons::get),
            menu.tile(tr("Settings"), R.drawable.ic_settings) { openSettings() },
            layout.icons(MenuPlace.MORE).mapNotNull(buttons::get)) {
            val unavailable = buttons.filterValues { it?.isEnabled != true }.keys +
                if (find == null) setOf(MenuTool.FIND) else emptySet()
            editMenu(this, layout, unavailable) {
                anchor.post { if (started && anchor.isAttachedToWindow) showMenu(anchor) }
            }
        }
        if (keyboardVisible(anchor)) keepKeyboardForMenu(window, anchor)
        else window.setOnDismissListener { refreshNavigation = null }
        menu.show(anchor, content.height)
    }

    private fun keepKeyboardForMenu(window: PopupWindow, anchor: View) {
        // Keep the editor connected to the IME while Back and keyboard navigation go to the menu.
        window.inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        val container = findViewById<FrameLayout>(android.R.id.content)
        val backdrop = if (Build.VERSION.SDK_INT >= 29) {
            // Let the keyboard receive its own touches. Catch taps on the browser so that closing
            // the menu cannot accidentally follow a link or press a toolbar button underneath.
            window.setTouchModal(false)
            window.isOutsideTouchable = false
            View(this).apply {
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener { window.dismiss() }
                container.addView(this, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
        } else null
        val observer = anchor.viewTreeObserver
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            if (!keyboardVisible(anchor)) window.dismiss()
        }
        observer.addOnGlobalLayoutListener(listener)
        window.setOnDismissListener {
            refreshNavigation = null
            if (observer.isAlive) observer.removeOnGlobalLayoutListener(listener)
            if (backdrop != null) container.removeView(backdrop)
        }
    }

    @Suppress("DEPRECATION")
    private fun keyboardVisible(view: View): Boolean {
        val insets = view.rootWindowInsets ?: return false
        return if (Build.VERSION.SDK_INT >= 30) insets.isVisible(WindowInsets.Type.ime())
        else insets.systemWindowInsetBottom > insets.stableInsetBottom
    }

    private fun visiblePage() = current?.let { tab -> tab.url?.takeIf { tab.blocked == null && !tab.start } }
    private fun onShorts() = visiblePage()?.let { Allowlist.parseAddress(it, false) }?.isYouTubeShort() == true

    @Suppress("DEPRECATION")
    private fun openSettings(
        screen: SettingsActivity.Screen = SettingsActivity.Screen.HOME, allow: Request? = null, protectedVideo: Allowlist.Entry? = null,
        filesFor: String? = null, refusedHosts: List<String> = emptyList(),
    ) {
        val intent = Intent(this, SettingsActivity::class.java)
            .putExtra(SettingsActivity.ENTRY_SCREEN, screen.name)
        if (allow != null) intent.putExtra(SettingsActivity.ALLOW_ENTRY, allow.encode())
        if (protectedVideo != null) intent.putExtra(SettingsActivity.ALLOW_PROTECTED_VIDEO, Settings.show(protectedVideo))
        if (filesFor != null) {
            intent.putExtra(SettingsActivity.FILE_OWNER, filesFor)
            intent.putStringArrayListExtra(SettingsActivity.FILE_HOSTS, ArrayList(refusedHosts))
        }
        if (screen == SettingsActivity.Screen.HOME) visiblePage()?.let { url ->
            // Host blocks still work when a path cannot be safely represented as a page rule.
            intent.putExtra(SettingsActivity.HOST_TO_BLOCK, Allowlist.parseAddress(url, false)?.host)
            intent.putExtra(SettingsActivity.PAGE_TO_BLOCK, settings.pageForBlocking(url))
        }
        startActivityForResult(intent, OPEN_SETTINGS)
    }

    /** A redirect or change of access while the menu is open must never target a different page. */
    private inner class MenuPage(private val tab: Tab, private val url: String) {
        private val session = tab.session
        private val version = tab.documentVersion
        private val reports = if (session?.settings?.usePrivateMode == true) tab.privateReports else blocked
        private val key = pageKey(url)
        val hasReport get() = !reports[key].isNullOrEmpty() || tab.protectedRefused != null
        fun showReport() = use { showBlocked(tab, url, reports[key].orEmpty()) }

        private fun valid() = started && !isFinishing && !isDestroyed && current === tab &&
            session != null && tab.session === session && tab.documentVersion == version && visiblePage() == url &&
            policy.allowsPage(url) && generalPause == store.generalAccessPause() &&
            settings.withoutExpiredBlocks() == (store.settings() ?: Settings.starter.withPendingBlocks(store.pending()))

        fun use(action: () -> Unit) {
            if (valid()) action() else toast(tr("The page or its access changed. Open the menu again."))
        }

        fun reloadOptions(anchor: View) = use {
            val options = BrowserMenu(this@MainActivity, root.width, barAtBottom())
            options.desktopSite(tab.desktop) { enabled ->
                if (desktopEnabled()) use {
                    setDesktopMode(tab, enabled)
                    saveTabs()
                }
            }
            if (tab.desktop) options.desktopDisplay(tab.gameView, tab.rotation,
                toggle = { use {
                    tab.gameView = !tab.gameView
                    applyDesktopDisplay(tab)
                    if (tab.gameView) toast(tr("Pinch to zoom. Move two fingers to pan. Tap with one finger."))
                } },
                reset = { use { desktopFrame.reset() } },
                turn = { use {
                    AlertDialog.Builder(this@MainActivity).setTitle(tr("Rotation for this tab"))
                        .setSingleChoiceItems(DesktopRotation.entries.map { it.label }.toTypedArray(), tab.rotation.ordinal) { dialog, i ->
                            dialog.dismiss()
                            use {
                                tab.rotation = DesktopRotation.entries[i]
                                applyDesktopDisplay(tab)
                            }
                        }.setNegativeButton(tr("Cancel"), null).show()
                } })
            if (keyboardVisible(anchor)) keepKeyboardForMenu(options.window, anchor)
            options.show(anchor, content.height)
        }

        fun translate() = use {
            translation?.dismiss()
            if (session != null) {
                val tool = PageTranslation(this@MainActivity, session, pagePorts, url, ::valid) {
                    if (translation === it) translation = null
                }
                translation = tool
                tool.show()
            }
        }

        fun shortcut() = use {
            if (tab.temporary) return@use
            addHomeShortcut(this@MainActivity, url, tab.label, ::valid)
        }

        fun shred() = use {
            val site = ShredSite.forUrl(url) ?: return@use
            val controller = runtime?.storageController ?: return@use
            fun matchingTabs() = tabs.filter { site.contains(it.url) || site.contains(it.restoreUrl) || site.contains(it.requested) }
            val affected = matchingTabs()
            val count = if (affected.size == 1) tr("this tab") else tr("{0} tabs", affected.size)
            AlertDialog.Builder(this@MainActivity).setTitle(tr("Shred data for {0}?", site.host))
                .setMessage(tr("Close {0} and clear cookies, stored data and cached files for {1}. You may be signed out. Unsaved edits will be lost. History, bookmarks and downloads stay.", count, site.scope))
                .setNegativeButton(tr("Cancel"), null)
                .setPositiveButton(tr("Shred")) { _, _ ->
                    use confirmed@{
                        if (affected != matchingTabs()) {
                            toast(tr("The open tabs changed. Try again."))
                            return@confirmed
                        }
                        affected.forEach { it.session?.let { session -> takeBackVideo(session, select = false) } }
                        affected.mapNotNull { it.temporaryContext }.distinct().let { contexts ->
                            affected.forEach(::discardTab)
                            for (id in contexts) if (tabs.none { it.temporaryContext == id })
                                controller.clearDataForSessionContext(id)
                        }
                        if (groups.active?.members?.isEmpty() == true) groups.choose(null)
                        newTab(null)
                        saveTabs()
                        val flags = StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.DOM_STORAGES or
                            StorageController.ClearFlags.ALL_CACHES
                        val result = if (site.subdomains) controller.clearDataFromBaseDomain(site.host, flags)
                            else controller.clearDataFromHost(site.host, flags)
                        result.accept({ toast(tr("Cleared site data for {0}", site.host)) },
                            { toast(tr("Tabs closed. Couldn’t clear all site data.")) })
                    }
                }.show()
        }

        fun savePdf() {
            if (session == null || !printable()) { toast(tr("Saving a PDF requires an allowed page and web downloads.")); return }
            pageOutput.start(session, url, tab.label, print = false, allowed = ::printable)
        }

        private fun printable() = valid() && store.webDownloadsEnabled() && downloadAllowed(url)

        fun print() {
            if (session == null || !printable()) { toast(tr("Printing requires an allowed page and web downloads.")); return }
            AlertDialog.Builder(this@MainActivity).setTitle(tr("Print or save PDF"))
                .setItems(arrayOf(tr("Print…"), tr("Save PDF to Downloads"))) { _, which ->
                    if (printable()) pageOutput.start(session, url, tab.label, print = which == 0, allowed = ::printable)
                    else toast(tr("The page or its access changed. Open the menu again."))
                }.setNegativeButton(tr("Cancel"), null).show()
        }
    }

    private fun shareText(text: String, title: String? = null): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        title?.takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
        return try {
            startActivity(Intent.createChooser(send, null))
            true
        } catch (_: ActivityNotFoundException) { false }
    }

    private fun openHistoryPage(url: String) {
        if (canUseBlankTab()) { openHere(url); return }
        val open = tabs.firstOrNull { !it.temporary && allowedTabAddress(it) == url }
        if (open != null) { select(open); return }
        if (tabs.size < Store.MAX_TABS) { newTab(url); return }
        // History normally opens a fresh tab. At the limit, let the reader decide before
        // navigating away from a page that may contain unfinished work.
        AlertDialog.Builder(this).setTitle(tr("{0} tabs open", Store.MAX_TABS))
            .setMessage(tr("Open this history page in the current tab?"))
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Open in this tab")) { _, _ -> openHere(url) }.show()
    }

    private fun openFind(term: String? = null, options: FindOptions? = null, returnToResults: (() -> Unit)? = null) {
        val session = current?.session ?: return
        if (visiblePage() == null) return
        showTabList(false)
        closeFind()
        val backToResults = returnToResults?.let { openResults ->
            { closeFind(); openResults() }
        }
        val controls = FindBar(this, session.finder, backToResults, options, ::closeFind)
        findBar = controls
        backToTabSearch = backToResults
        barArea.addView(controls, if (barAtBottom()) 0 else 1)
        if (term != null) { controls.field.setText(term); return }
        controls.field.requestFocus()
        controls.field.post {
            if (findBar === controls && controls.field.hasFocus()) {
                getSystemService(InputMethodManager::class.java)?.showSoftInput(controls.field, 0)
            }
        }
    }

    private fun closeFind() {
        val controls = findBar ?: return
        findBar = null
        backToTabSearch = null
        if (controls.field.hasFocus()) hideKeyboard()
        controls.close()
        barArea.removeView(controls)
    }

    private fun searchableAddress(tab: Tab) = allowedTabAddress(tab)?.takeIf {
        tab.session?.isOpen == true && tab.loadProgress == null
    }

    /** A sleeping tab's title and address are still searchable without visiting the site. */
    private fun searchableRegularTab(tab: Tab) = when {
        tab.temporary -> null
        tab.session == null -> allowedTabAddress(tab)
        else -> searchableAddress(tab)
    }

    private fun openTabSearch() {
        // Carry a regular page's Find term over, but never a temporary tab's private query.
        val term = if (current?.temporary == false) findBar?.field?.text?.toString().orEmpty() else ""
        closeFind()
        val now = SystemClock.elapsedRealtime()
        val pages = tabs.asReversed().mapNotNull { tab ->
            val url = searchableRegularTab(tab) ?: return@mapNotNull null
            val session = tab.session
            val version = tab.documentVersion
            TabSearch.Page(session, url, tab.label, tab.lastViewed?.let { now - it <= 24 * 60 * 60 * 1_000L } == true,
                select = { select(tab) }) {
                tab in tabs && tab.session === session && tab.documentVersion == version && searchableRegularTab(tab) == url
            }
        }
        if (pages.isEmpty()) { toast(tr("Open a page first.")); return }
        tabSearch = TabSearch(this, pages, pagePorts, term, { page, term, options ->
            if (page.available()) {
                page.select()
                // A title or address alone has no page text to highlight.
                if (term != null) openFind(term, options) { tabSearch?.show() }
            } else tabSearch?.show()
        }, { tabSearch = null })
        tabSearch?.show()
    }

    private fun pageKey(url: String) = url.substringBefore('#')

    private fun noteBlocked(top: String, url: String, reports: PageReports = blocked, frame: Boolean = false) {
        val host = Allowlist.parseAddress(url, assumeHttps = false)?.host ?: return
        val seen = reports.getOrPut(pageKey(top)) { LinkedHashMap() }
        val first = seen.isEmpty()
        // A frame from a host is the one to keep: it's asked for differently from that host's parts.
        if (seen[host]?.frame != true && (frame || host !in seen)) seen[host] = Refused(url, frame)
        // A late request can make the report available while the menu is open.
        if (first) refreshNavigation?.invoke()
    }

    /**
     * What this page tried to load from sites that aren't on the list, in plain words, with "Ask to
     * allow" for the ones a page may need. A request waits in Settings for the PIN. For a part, it's
     * for this site or page only; a page shown inside this one is asked for as a page, by its address.
     */
    private fun showBlocked(tab: Tab, url: String, found: Map<String, Refused>) {
        val owner = settings.ownerOf(url)
        val page = MenuPage(tab, url)
        val asked = store.requests()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        fun line(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        val protectedSite = tab.protectedRefused
        lateinit var dialog: AlertDialog
        if (protectedSite != null) column.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(if (found.isEmpty()) 0 else 14))
            val temporary = tab.session?.settings?.usePrivateMode == true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(line(tr("Protected video and music"), 16f, Ui.INK, bold = true))
                addView(line(if (temporary) tr("Not available with temporary site data") else tr("Not allowed for {0}", protectedSite.host), 13f, Ui.GREY))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (!temporary) addView(Ui.button(this@MainActivity, tr("Allow with PIN")) {
                dialog.dismiss()
                page.use { openProtectedApproval(protectedSite) }
            }.apply { contentDescription = tr("Allow protected video and music for {0} with the PIN", protectedSite.host) },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        })
        if (found.isNotEmpty() || protectedSite == null) column.addView(line(
            if (found.isEmpty()) tr("The browser hasn’t recorded any blocked requests for this page.")
            else tr("The browser stopped these requests while loading this page."), 15f, Ui.INK))
        val rows = found.map { (host, seen) -> Triple(host, seen, KnownHosts.describeUrl(seen.url)) }
            .sortedBy { (_, _, info) -> if (info.kind.needed) 0 else 1 }
        for ((host, seen, info) in rows) {
            // Helpers are for parts only, so a page shown inside this one is asked for as a page.
            val r = if (seen.frame) Request.embeddedPageOf(seen.url) else owner?.let { Request.Extra(it, info.suggest) }
            val inside = when (r) {
                is Request.Page -> tr("only {0}", r.page.host + r.page.shown)
                is Request.Site -> tr("all of ") + r.entry.host
                else -> null
            }?.takeIf { seen.frame }
            column.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(line(host, 16f, Ui.INK, bold = true))
                    addView(line(info.label, 13f, Ui.GREY))
                    if (inside != null && info.kind.needed && info.kind != KnownHosts.Kind.CAPTCHA)
                        addView(line(tr("A page inside this one. Asks for {0}.", inside), 13f, Ui.GREY))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                when {
                    !info.kind.needed -> addView(line(tr("Not needed"), 13f, Ui.GREY))
                    info.kind == KnownHosts.Kind.CAPTCHA -> addView(line(tr("Switch on in\nAdmin › Site rules"), 13f, Ui.GREY))
                    r == null -> Unit
                    r in asked -> addView(line(tr("Asked"), 13f, Ui.BLUE))
                    else -> addView(Ui.button(this@MainActivity, tr("Ask to allow")) {}.apply {
                        contentDescription = if (inside != null) tr("Ask for {0}", inside) else tr("Ask to allow {0} for this page", host)
                        setOnClickListener {
                            RequestForm.show(this@MainActivity, store, r, if (r is Request.Extra) tab.title else "") { issue ->
                                if (issue != null) Toast.makeText(this@MainActivity, issue, Toast.LENGTH_SHORT).show()
                                else { isEnabled = false; text = tr("Asked") }
                            }
                        }
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
                }
            })
        }
        val askable = rows.filter { (_, _, info) -> info.kind.needed && info.kind != KnownHosts.Kind.CAPTCHA }
        val parts = askable.any { !it.second.frame }
        val frames = askable.any { it.second.frame }
        val ownerKind = if (owner?.startsWith("https://") == true) tr("page") else tr("site")
        if (parts || frames) column.addView(line(listOfNotNull(
            tr("A request is for this {0} only, for its pictures, scripts and sound.", ownerKind).takeIf { parts && !frames },
            tr("A request for a picture, script or sound is for this {0} only.", ownerKind).takeIf { parts && frames },
            tr("A page shown inside this one is asked for as a page, by its own address.").takeIf { frames },
            if (parts && frames) tr("Each waits in Settings until it's approved with the PIN.") else tr("It waits in Settings until it's approved with the PIN."),
        ).joinToString(" "), 13f, Ui.GREY).apply { setPadding(0, dp(14), 0, 0) })
        // Only exact host names cross to the private PIN screen. Never send a frame,
        // a CAPTCHA endpoint, a signed media URL, or arbitrary request parameters.
        val files = rows.filter { (_, item, info) -> !item.frame && info.kind != KnownHosts.Kind.CAPTCHA }
            .map { it.first }.take(200)
        val youtube = Allowlist.parseAddress(url, false)?.host?.let(YouTubeFile::onYouTube) == true
        val review = when {
            // A temporary YouTube approval has no permanent owner for extras.
            youtube && policy.listedNow(url) -> owner.orEmpty()
            owner != null && FileReview(settings, owner, files).entries.isNotEmpty() -> owner
            else -> null
        }
        dialog = AlertDialog.Builder(this).setTitle(tr("Blocked on this page"))
            .setView(ScrollView(this).apply { addView(column) })
            .setPositiveButton(tr("Close"), null)
            .setNeutralButton(if (review == null) tr("Settings") else tr("Review files")) { _, _ ->
                if (review == null) openSettings()
                else page.use { openSettings(SettingsActivity.Screen.RULES, filesFor = review, refusedHosts = files) }
            }
            .apply {
                if (rows.isNotEmpty()) setNegativeButton(tr("Allow with PIN")) { _, _ ->
                    fun choose(index: Int) = page.use {
                        val (host, seen, info) = rows[index]
                        if (info.kind == KnownHosts.Kind.CAPTCHA) {
                            openSettings(SettingsActivity.Screen.RULES)
                            return@use
                        }
                        fun scopes() = page.use {
                            val part = owner?.takeUnless { seen.frame }?.let { Request.Extra(it, info.suggest) }
                            offerAllow(seen.url, part, embedded = true, frame = seen.frame) { run -> page.use(run) }
                        }
                        if (info.kind.needed) scopes()
                        else AlertDialog.Builder(this@MainActivity).setTitle(host)
                            .setMessage(info.label + tr("\n\nThis request is usually unnecessary. Allowing it can share information about your visit. Tracking protection still applies."))
                            .setPositiveButton(tr("Review options")) { _, _ -> scopes() }
                            .setNegativeButton(tr("Cancel"), null).show()
                    }
                    if (rows.size == 1) choose(0)
                    else page.use {
                        AlertDialog.Builder(this@MainActivity).setTitle(tr("Choose a blocked host"))
                            .setItems(rows.map { it.first }.toTypedArray()) { _, i -> choose(i) }
                            .setNegativeButton(tr("Cancel"), null).show()
                    }
                }
            }
            .show()
    }

    private fun bookmarkButton(label: String, click: () -> Unit) = Ui.button(this, label, onClick = click).apply {
        background = Ui.rounded(this@MainActivity, Ui.PAPER, stroke = Ui.LINE)
        setTextColor(Ui.BLUE)
        setPadding(dp(10), 0, dp(12), 0)
        Ui.leadingIcon(this@MainActivity, this, R.drawable.ic_add_bookmark, Ui.BLUE)
        compoundDrawablePadding = dp(6)
    }

    private fun addBookmark() {
        val tab = current
        val page = tab?.url?.takeIf { tab.blocked == null && policy.allowsPage(it) }
        val existing = page?.let { Bookmark.of(it, null) }?.let { b -> bookmarks.any { it.url == b.url } } == true
        val url = EditText(this).apply {
            hint = uiString(R.string.website_address)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            if (!existing) setText(page.orEmpty())
        }
        val name = EditText(this).apply {
            hint = tr("Name (optional)")
            isSingleLine = true
            if (!existing && page != null) setText(tab.title)
        }
        val form = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(8))
            addView(url)
            addView(name, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        val dialog = AlertDialog.Builder(this).setTitle(tr("Add bookmark"))
            .setView(form).setNegativeButton(tr("Cancel"), null).setPositiveButton(tr("Add"), null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = Allowlist.parseAddress(url.text.toString())
            val b = address?.let { Bookmark.of(it.url, name.text.toString()) }
            when {
                b == null -> url.error = tr("Enter a web address")
                !policy.allowsPage(b.url) -> url.error = tr("This address can’t open with the current list")
                bookmarks.any { it.url == b.url } -> url.error = tr("This page is already bookmarked")
                else -> {
                    toggleBookmark(b.url, b.title)
                    dialog.dismiss()
                    if (startPage.visibility == View.VISIBLE) drawStartPage(jumpToBookmarks = true)
                }
            }
        }
    }

    private fun toggleBookmark(url: String, title: String) {
        val b = Bookmark.of(url, title) ?: return
        val adding = bookmarks.none { it.url == b.url }
        bookmarks = Bookmark.toggle(bookmarks, b)
        store.saveBookmarks(bookmarks)
        if (adding) store.updateUsage { it.added(Usage.bookmark(b), System.currentTimeMillis()) }
        toast(if (adding) tr("Bookmarked") else tr("Bookmark removed"))
    }

    private fun renameBookmark(bookmark: Bookmark) {
        val name = EditText(this).apply {
            hint = tr("Name")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = true
            setText(bookmark.title)
            selectAll()
        }
        AlertDialog.Builder(this).setTitle(tr("Rename bookmark"))
            .setView(column().apply { addView(name) })
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Save")) { _, _ ->
                bookmarks = Bookmark.rename(bookmarks, bookmark, name.text.toString())
                store.saveBookmarks(bookmarks)
                drawStartPage()
            }.show()
    }

    // ---- the engine -------------------------------------------------------------------

    private fun startGuard() {
        // The engine may connect only to these (proxy script, see GeckoConfig).
        val config = java.io.File(filesDir, "gecko-config.yaml")
        config.writeText(GeckoConfig.yaml(
            if (settings.blockOtherSites) settings.allHosts() + listOfNotNull(Allowlist.Entry.parse(secureDns().host)) else null,
            enginePrefs(), settings.permanentBlockedSites(),
            settings.group(settings.generalAccessGroup),
            settings.scheduledBlockedSites(), settings.scheduledAllowedSites(), safeBrowsingOn(), generalPause,
            siteBlockUntil = settings.siteBlockUntil, clock = engineTime,
            temporaryHosts = TemporaryAccess(settings.allowUntil, settings.activeYouTubeFiles).hosts(),
        ))
        engineSettings = engineSignature()
        val rt = runtime(this, config.path, safeBrowsingOn())
        rt.settings.preferredColorScheme = colorScheme()
        applyWebTextSize(rt.settings)
        rt.webExtensionController.ensureBuiltIn(GUARD_LOCATION, GUARD_ID).accept({ ext ->
            if (isFinishing || isDestroyed) return@accept
            if (ext == null) return@accept failClosed("guard missing")
            ext.setMessageDelegate(guardDelegate, "allowlist")
            guardExtension = ext
            // "Clear cookies and site data each time the browser starts": a fresh start only,
            // not the restart after the list changes, and before any page loads.
            if (!warm && Ui.prefs(this).getBoolean("clear-on-start", false)) {
                rt.storageController.clearData(StorageController.ClearFlags.ALL)
                    .accept({ runOnUiThread { ready(rt) } }, { runOnUiThread { ready(rt) } })
            } else runOnUiThread { ready(rt) }
        }, { e -> failClosed(e.toString()) })
    }

    private fun failClosed(why: String) {
        Log.e(TAG, "guard not running: $why")
        runOnUiThread { showNotice(tr("The browser couldn't start its filter, so nothing will load.\n\n{0}", why)) }
    }

    private val guardDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
            var refused: Pair<String, Refused>? = null      // the page in the tab, and what it couldn't load
            val ok = try {
                val m = message as JSONObject
                val url = m.getString("url")
                val top = m.optString("top", "").takeIf { it.startsWith("http") }
                when (m.optString("kind")) {
                    "page" -> (openAccess.pageProblem(url) == null)
                    "frame" -> openAccess.allowsFrame(url, top).also { if (!it && top != null) refused = top to Refused(url, frame = true) }
                    "part" -> openAccess.allowsPart(url, top).also { if (!it && top != null) refused = top to Refused(url, frame = false) }
                    else -> false
                }
            } catch (e: Exception) {
                false
            }
            refused?.let { (top, what) -> runOnUiThread {
                if ((message as? JSONObject)?.optBoolean("incognito") == true) {
                    // The background extension identifies the document, not its GeckoSession.
                    val matches = tabs.filter { it.session?.settings?.usePrivateMode == true &&
                        (it.url?.let(::pageKey) == pageKey(top) || it.requested?.let(::pageKey) == pageKey(top)) }
                    if (matches.map { it.temporaryContext }.distinct().size == 1)
                        matches.forEach { noteBlocked(top, what.url, it.privateReports, what.frame) }
                } else noteBlocked(top, what.url, frame = what.frame)
            } }
            if (!ok && isDebug() && (message as? JSONObject)?.optBoolean("incognito") != true) Log.i(TAG, "refused: $message")
            val answer = when {
                !settings.needsFreshDecisions() -> ok
                ok -> "allow-once"
                else -> "deny-once"
            }
            return GeckoResult.fromValue(answer)
        }
    }

    /** The guard is running: reopen the saved tabs (or start on a new tab), then any link from another app. */
    private fun ready(rt: GeckoRuntime) {
        if (isFinishing || isDestroyed) return
        runtime = rt
        noticePage.visibility = View.GONE
        if (!isOpen()) { SavedPreviews.clear(this); newTab(null); return }
        val reopen = warm || Ui.prefs(this).getBoolean("reopen-tabs", true)
        // The first 48 hours: a fresh start opens on the new-tab page, which says when the list opens;
        // a restart (the browser applying a setting) keeps the open tabs. There's no home page: with
        // no tabs to reopen, the browser starts on a new tab, as "New tab" in the tab list does.
        val all = if (reopen && (warm || !waiting)) store.tabs() else emptyList()
        // A page its hours have closed comes back as a tab that says when it opens, as it stays in
        // a tab when they close while it's open; one no longer on the list doesn't come back.
        val allowed = all.filterTo(mutableSetOf(), policy::allowsPage)
        val reopens = all.filterTo(mutableSetOf()) { it in allowed || policy.keepClosedTab(it) }
        val ids = if (SavedPreviews.enabled(this)) store.tabPreviewIds(all.size) else emptyList()
        val modes = store.tabDesktopModes(all.size)
        val saved = all.indices.filter { all[it] in reopens }
        fun previewId(index: Int) = ids.getOrNull(index)?.takeIf { all[index] in allowed }
        SavedPreviews.prune(this, saved.mapNotNull(::previewId).toSet())
        val incoming = pendingLink
        pendingLink = null
        if (saved.isEmpty()) {
            // A cold launch for a link needs just that tab. Don't create a spare start page.
            newTab(incoming)
            return
        }
        // Restore the list without starting a renderer or contacting every site. Only the
        // selected tab will load, through the same access checks as any other navigation.
        val slots = MutableList<Tab?>(all.size) { null }
        saved.forEach { index ->
            val url = all[index]
            val tab = makeTab(url, restored = true, savedPreviewId = previewId(index),
                desktop = modes.getOrNull(index) ?: desktopDefault())
            slots[index] = tab
            if (url in allowed) tab.url = url else block(tab, shortly(url), url = url)
        }
        groups.restore(store.tabGroups(), slots)
        // Back to the tab that was showing (or its nearest neighbour that still opens), not the oldest.
        val previous = reopenedSelection(all, store.selectedTab(), reopens::contains)?.let(tabs::getOrNull) ?: tabs.first()
        if (incoming != null && tabs.size < Store.MAX_TABS) {
            // Launched by a link. Leave the previous page unloaded until the user returns.
            newTab(incoming)
            current?.opener = previous
        } else {
            select(previous)
            incoming?.let(::openRegularLink)
        }
    }

    private fun applyWebTextSize(gecko: GeckoRuntimeSettings) {
        val percent = Ui.prefs(this).getInt("web-text-size", 0)
        val automatic = percent == 0
        if (gecko.automaticFontSizeAdjustment != automatic) gecko.setAutomaticFontSizeAdjustment(automatic)
        if (!automatic) gecko.setFontSizeFactor(percent / 100f)
    }

    /** [finished]: the current tab's load just ended, so the bar fills before it goes ([LoadBar]). */
    private fun drawLoadProgress(finished: Boolean = false) {
        refreshNavigation?.invoke()
        val tab = current
        if (tab == null || tab.blocked != null || tabSwitcher.visibility == View.VISIBLE || isLent(tab)) loadBar.hide()
        else loadBar.show(tab.loadProgress.takeIf { !tab.start }, finished)
    }

    private fun openSession(tab: Tab): GeckoSession {
        trimLoadedTabs(LoadedTabs.LIMIT - 1)
        val s = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(tab.temporary || Ui.prefs(this).getBoolean("private", false))
                .apply { tab.temporaryContext?.let { contextId(it) } }
                .apply {
                    if (tab.desktop) {
                        userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_DESKTOP)
                        viewportMode(GeckoSessionSettings.VIEWPORT_MODE_DESKTOP)
                    }
                }
                // Music keeps playing with the screen locked or another app open (MediaService), unless switched off.
                // Background play: that's sound only. A page off screen is still told it's hidden, as in any
                // browser (nothing keeps a tab's page running), so a site that pauses itself then, as YouTube
                // does without Premium, pauses. A full-screen video's window does the same (VideoActivity.onStop).
                .suspendMediaWhenInactive(!backgroundAudio())
                .allowJavascript(true)          // most sites need it
                .build()
        )
        s.navigationDelegate = Navigation(tab)
        s.translationsSessionDelegate = PageTranslation.State()
        tab.history = null
        s.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onHistoryStateChange(session: GeckoSession, historyList: GeckoSession.HistoryDelegate.HistoryList) {
                if (session !== tab.session) return
                tab.history = if (historyList.isEmpty()) null else TabHistory(historyList.currentIndex, historyList.map {
                    TabHistory.Page(it.uri.orEmpty(), it.title.orEmpty())
                })
                if (tab === current) {
                    refreshNavigation?.invoke()
                    checkHistoryPicker?.invoke()
                }
            }
        }
        tab.loadProgress = null
        tab.requested = null
        tab.awaitingStart = false
        s.scrollDelegate = object : GeckoSession.ScrollDelegate {
            override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
                if (session !== tab.session) return
                tab.scrollY = scrollY
                if (tab === current) pageScroll.scrolled(scrollY)
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onSecurityChange(
                session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation
            ) {
                if (session !== tab.session) return
                tab.connection.reported(info.origin, info.isSecure && !info.isException)
                refreshConnection(tab)
            }

            override fun onPageStart(session: GeckoSession, url: String) {
                if (session != tab.session) return
                tab.pendingReader = null
                tab.loadFinished = false
                tab.documentLoaded = false
                if (tab === current) youtubeNotice?.hide()
                tab.interacted = false
                tab.edited = false
                tab.protectedRefused = null
                tab.protectedAllowed = false
                tab.documentVersion++
                tab.scrollY = 0
                if (tab === current) pageScroll.reset()
                // A restored tab's initial reload is the one navigation allowed to reuse its picture.
                if (tab.restoringPicture == url || (tab.restoringPicture != null && url == "about:blank")) {
                    if (paintedTab === tab) paintedTab = null
                } else forgetTabPreview(tab)
                tab.previewEpoch = SavedPreviews.epoch
                tab.previewTaken = false
                tab.contentPainted = false
                if (tab == current) { closeFind(); reader?.dismiss(); translation?.dismiss(); closeProtectedQuestion() }
                tab.awaitingStart = false
                setProgress(session, LoadBar.REQUESTED)
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                // An old progress report after Stop or an error cannot start a load.
                if (tab.loadProgress != null) setProgress(session, progress.coerceAtLeast(LoadBar.REQUESTED))
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (session !== tab.session) return
                setProgress(session, null, finished = true)
                // tools/engine-smoke-test.sh reads this from debug builds to see a page really loaded.
                if (isDebug() && session == tab.session) Log.i(TAG, "page stop: success=$success ${tab.url}")
                if (success && session == tab.session) {
                    tab.loadFinished = true
                    tab.connection.loaded(tab.url)
                    refreshConnection(tab)
                    documentReady(tab)
                    if (tab === current) updateYouTubeNotice()
                    recordHistory(tab)
                }
            }

            private fun setProgress(session: GeckoSession, progress: Int?, finished: Boolean = false) {
                if (session != tab.session) return
                tab.loadProgress = progress
                if (tab == current) drawLoadProgress(finished)
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onShowDynamicToolbar(session: GeckoSession) {
                // A page can become too short to scroll, for example when it opens a dialog.
                if (session === geckoView.session && !wholeScreenOn) pageScroll.show()
            }

            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (session != tab.session) return
                val changed = tab.title != (title ?: "")
                tab.title = title ?: ""
                if (tab == current || tabSwitcher.visibility == View.VISIBLE) updateBar()
                // A page that names itself after arriving without a load (the next video): its history entry takes the name.
                if (changed && tab.loadProgress == null && !tab.start) recordHistory(tab)
            }

            override fun onContextMenu(
                session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement,
            ) {
                if (session != tab.session || tab != current || isLent(tab)) return
                val uri = element.linkUri ?: return
                OtherApps.kind(uri)?.let { otherAppMenu(uri, it); return }
                val link = uri.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) } ?: return
                linkMenu(tab, link)
            }
            override fun onFirstComposite(session: GeckoSession) = pagePainted(session)
            override fun onFirstContentfulPaint(session: GeckoSession) {
                if (session === tab.session) tab.contentPainted = true
                pagePainted(session)
            }

            private fun pagePainted(session: GeckoSession) {
                if (!TAB_PREVIEWS_AVAILABLE || session != tab.session || tab != current) return
                paintedTab = tab
                captureTabPreview(tab)
            }
            override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                // The address was a file, not a page: nothing more will load for it.
                if (session == tab.session && tab.loadProgress != null) {
                    tab.awaitingStart = false
                    tab.loadProgress = null
                    if (tab == current) drawLoadProgress()
                }
                webDownloads.offer(response, session == tab.session && tab == current)
                if (webDownloads.pending && settings.hasSchedules()) queueScheduleCheck()
            }

            // A crashed page gets a fresh session.
            override fun onCrash(session: GeckoSession) {
                Ui.prefs(this@MainActivity).edit().putLong("page-crash-at", System.currentTimeMillis()).apply()
                reopen(tab, session)
            }
            override fun onKill(session: GeckoSession) = reopen(tab, session)

            // A page's full-screen button (usually a video's): the page moves to a window of its own with
            // the whole screen (VideoActivity), and comes back here when it leaves full screen.
            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (session !== tab.session) return
                if (!fullScreen) takeBackVideo(session) else if (tab == current) lendToVideoWindow(tab)
            }
        }
        s.mediaSessionDelegate = mediaDelegate(tab)
        s.selectionActionDelegate = pageSelection
        s.permissionDelegate = sitePermissions
        s.promptDelegate = prompts
        s.open(runtime!!)
        // The page script (Reader view, Find across tabs with a pattern) answers to this tab only.
        guardExtension?.let {
            s.webExtensionController.setMessageDelegate(it, pagePorts.delegate(s), "page")
            s.webExtensionController.setMessageDelegate(it, oledBackgrounds, "oled")
            s.webExtensionController.setMessageDelegate(it, cookieNotices, "consent")
            s.webExtensionController.setMessageDelegate(it, videoFill, "fill")
            s.webExtensionController.setMessageDelegate(it, videoQuality, "quality")
            s.webExtensionController.setMessageDelegate(it, embedded.delegate(s), "embed")
            s.webExtensionController.setMessageDelegate(it, youtubeCaptions, "youtubeCaptions")
            s.webExtensionController.setMessageDelegate(it, object : WebExtension.MessageDelegate {
                override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any> {
                    if (tab === current && s === tab.session && s === geckoView.session) {
                        pageScroll.shortPlaying((message as? JSONObject)?.optBoolean("hidden") == true && onShorts())
                    }
                    return GeckoResult.fromValue(true)
                }
            }, "shortsControls")
            s.webExtensionController.setMessageDelegate(it, object : WebExtension.MessageDelegate {
                override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender) =
                    GeckoResult.fromValue<Any>(settings.youtubeFocus)
            }, "youtubeFocus")
        }
        tab.session = s
        loadedTabs.touch(tab)
        if (tab === current) geckoView.setSession(s)
        return s
    }

    /** Drop the document and its navigation history. Tab order, address, title and preview
     * belong to the tab and can outlive the session. Ignore callbacks from the old document. */
    private fun releasePage(tab: Tab) {
        val session = tab.session ?: return
        loadedTabs.remove(tab)
        tab.session = null
        tab.connection.clear()
        pagePorts.forget(session)
        embedded.forget(session)
        if (tab.media != null && tab.media === MediaService.gecko) MediaService.clear(this)
        tab.media = null
        tab.playing = false
        tab.history = null
        tab.canGoBack = false
        tab.canGoForward = false
        tab.scrollY = 0
        tab.documentVersion++
        tab.loadFinished = false
        tab.documentLoaded = false
        tab.loadProgress = null
        tab.awaitingStart = false
        tab.requested = null
        tab.lastLoad = null
        tab.redirectedFrom = null
        tab.underIsReply = false
        tab.privateReports.clear()
        tab.edited = false
        tab.protectedRefused = null
        tab.protectedAllowed = false
        tab.contentPainted = false
        if (session.isOpen) session.close()
    }

    private fun trimLoadedTabs(limit: Int) {
        val unload = loadedTabs.toUnload(limit,
            keep = { it === current || it.playing || isLent(it) ||
                (it.media != null && it.media === MediaService.gecko) },
            preferKeeping = { it.edited || it.loadProgress != null },
        )
        for (tab in unload) {
            // An uncommitted first load still needs a destination. A committed page keeps
            // its own address, even when covered by Bookmarks or a refusal.
            if (tab.url == null) tab.url = tab.requested
            if (tab.pendingReader != null) { tab.firstPage = true; tab.pendingReader = null }
            releasePage(tab)
        }
    }

    private fun checkForEdits(tab: Tab) {
        val session = tab.session ?: return
        if (tab.edited || tab.url == null) return
        val version = tab.documentVersion
        pagePorts.ask(session, "edited", 1_000) { reply ->
            if (tab.session === session && tab.documentVersion == version && reply?.optBoolean("edited") == true)
                tab.edited = true
        }
    }

    private fun reopen(tab: Tab, failed: GeckoSession) {
        if (tab.session !== failed || isFinishing || isDestroyed) return
        takeBackVideo(failed, select = false)
        if (tab == current) reader?.dismiss()
        tab.restoreUrl = tab.requested ?: tab.restoreUrl ?: tab.url
        forgetTabPreview(tab)
        if (tab == current) releaseShownSession()
        releasePage(tab)
        dailyTimeChanged()
        restoreVisiblePage(tab)
    }

    private fun restoreVisiblePage(tab: Tab) {
        if (tab !== current || tab.start || tab.blocked != null || tab.session != null) return
        val crashed = tab.restoreUrl != null
        val url = tab.restoreUrl ?: tab.url ?: return
        tab.restoreUrl = null
        // Ordinary tab switches must never consume the crash recovery allowance.
        if (crashed && policy.allowsPage(url) && !tab.recovery.tryAutomaticReload(SystemClock.elapsedRealtime())) {
            tab.url = null
            tab.title = ""
            block(tab, shortly(url), tr("This tab stopped twice. Automatic reloads are paused."), url, retry = true)
            saveTabs()
            updateBar()
            return
        }
        if (!crashed) {
            tab.restored = true
            if (tab.checkedPicture == url) tab.restoringPicture = url
        }
        load(tab, url)
    }

    private val sitePermissions = object : GeckoSession.PermissionDelegate {
        override fun onAndroidPermissionsRequest(
            session: GeckoSession, permissions: Array<out String>?, callback: GeckoSession.PermissionDelegate.Callback
        ) = callback.reject()

        // Everything is refused, except autoplay when "Block autoplay" is off, and protected video on
        // sites the PIN allowed it for.
        override fun onContentPermissionRequest(
            session: GeckoSession, perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
            if (perm.permission == GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS) return GeckoResult.fromValue(
                if (mayPlayProtected(session, perm)) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            )
            val autoplay = perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
                perm.permission == GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE
            return GeckoResult.fromValue(
                if (autoplay && !autoplayBlocked()) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            )
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession, uri: String,
            video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            callback: GeckoSession.PermissionDelegate.MediaCallback
        ) = callback.reject()
    }

    /**
     * The engine asks again for every page, so a permission taken back is gone at the next one. A page
     * inside another counts as part of the page in the tab: the list already decided that it may be there.
     */
    private fun mayPlayProtected(session: GeckoSession, perm: GeckoSession.PermissionDelegate.ContentPermission): Boolean {
        val tab = tabs.firstOrNull { it.session === session } ?: return false
        val url = tab.url ?: return false
        val site = ProtectedVideo.siteOf(url) ?: return false
        // The document that asks must be the one in the tab, not one being left.
        if (ProtectedVideo.siteOf(perm.uri) != site || openAccess.pageProblem(url) != null) return false
        // A session meant to leave no trace never starts Android's Widevine setup.
        val temporary = perm.privateMode || session.settings.usePrivateMode
        if (!temporary && openAccess.allowsProtectedVideo(url)) {
            tab.protectedAllowed = true
            tab.protectedRefused = null
            return true
        }
        val first = tab.protectedRefused == null
        tab.protectedRefused = site
        if (first && tab === current) refreshNavigation?.invoke()
        if (!temporary) offerProtectedVideo(tab, site)
        return false
    }

    private fun offerProtectedVideo(tab: Tab, site: Allowlist.Entry) {
        // Players change the page's address as they go, so compare the site.
        fun showing() = tab === current && ProtectedVideo.siteOf(tab.url) == site && tab.blocked == null && !tab.start && started &&
            !isFinishing && !isDestroyed && tabSwitcher.visibility != View.VISIBLE
        if (!showing() || !hasWindowFocus() || wholeScreenOn || address.hasFocus() || !protectedReminders.shouldAsk(site)) return
        val silence = CheckBox(this).apply {
            text = tr("Don’t ask again for this site")
            textSize = 16f
            setTextColor(Ui.INK)
            minHeight = dp(48)
        }
        val question = AlertDialog.Builder(this).setTitle(tr("Play protected video?"))
            .setMessage(tr("{0} wants to play video or music that’s protected against copying. Your trusted partner can allow this site with the PIN.", site.host))
            .setView(column().apply { setPadding(dp(20), dp(4), dp(20), 0); addView(silence) })
            .setPositiveButton(tr("Allow with PIN")) { _, _ -> if (showing()) openProtectedApproval(site) }
            .setNegativeButton(tr("Not now")) { _, _ -> if (silence.isChecked) protectedReminders.silence(site) }
            .show()
        protectedQuestion = site to question
        question.setOnDismissListener { if (protectedQuestion?.second === question) protectedQuestion = null }
    }

    /** The question belongs to the page in front. Closed unanswered, the site's next page may ask again. */
    private fun closeProtectedQuestion(unless: Allowlist.Entry? = null) {
        val (site, question) = protectedQuestion ?: return
        if (site == unless) return
        protectedQuestion = null
        question.dismiss()
        protectedReminders.askAgain(site)
    }

    private fun openProtectedApproval(site: Allowlist.Entry) = openSettings(SettingsActivity.Screen.ALLOW, protectedVideo = site)

    /** Pop-ups a page asks for. Only these five; logins, text prompts and the rest are dismissed. */
    private val prompts = object : PromptDelegate {
        /**
         * A page's dropdown (`<select>`). GeckoView draws no list of its own: without this,
         * tapping one does nothing. Android's list, with the page's groups, greyed-out options and
         * current choice; one tap chooses, and a multiple-choice list has OK and Cancel.
         */
        override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
            val rows = choiceRows(prompt.choices)
            if (rows.none { it.enabled }) return GeckoResult.fromValue(prompt.dismiss())
            val multiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
            val r = GeckoResult<PromptResponse>()
            val list = ListView(this@MainActivity).apply {
                choiceMode = if (multiple) ListView.CHOICE_MODE_MULTIPLE else ListView.CHOICE_MODE_SINGLE
                adapter = ChoiceAdapter(rows, multiple)
                setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8))
                clipToPadding = false
                rows.forEachIndexed { i, row -> if (row.choice?.selected == true) setItemChecked(i, true) }
                setSelection(rows.indexOfFirst { it.choice?.selected == true }.coerceAtLeast(0))
            }
            val builder = AlertDialog.Builder(this@MainActivity).setView(list)
            prompt.title?.takeIf { it.isNotBlank() }?.let { builder.setTitle(it) }
            if (multiple) {
                builder.setPositiveButton(tr("OK")) { _, _ ->
                    val chosen = rows.indices.filter { list.isItemChecked(it) }.mapNotNull { rows[it].choice }
                    if (!prompt.isComplete) r.complete(prompt.confirm(chosen.toTypedArray()))
                }.setNegativeButton(tr("Cancel"), null)
            }
            val dialog = builder.setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }.create()
            if (!multiple) list.setOnItemClickListener { _, _, i, _ ->
                rows[i].choice?.let { if (!prompt.isComplete) r.complete(prompt.confirm(it)) }
                dialog.dismiss()
            }
            // The page can take its list away (it changed, or the tab is closing).
            prompt.setDelegate(object : PromptDelegate.PromptInstanceDelegate {
                override fun onPromptDismiss(p: PromptDelegate.BasePrompt) = dialog.dismiss()
            })
            dialog.show()
            return r
        }

        override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            AlertDialog.Builder(this@MainActivity).setMessage(prompt.message ?: "")
                .setPositiveButton(tr("OK")) { _, _ -> if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .show()
            return r
        }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            AlertDialog.Builder(this@MainActivity).setMessage(prompt.message ?: "")
                .setPositiveButton(tr("OK")) { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
                .setNegativeButton(tr("Cancel")) { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .show()
            return r
        }

        /** A page's "choose a file" button: Android's own picker, if the setting allows it. */
        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val listed = tabs.firstOrNull { it.session === session }?.url?.let {
                policy.listedNow(it) && policy.allowsPage(it)
            } ?: false
            if (!listed || !settings.allowFiles || prompt.type == PromptDelegate.FilePrompt.Type.FOLDER) {
                if (!settings.allowFiles) toast(tr("Opening files is turned off in Settings."))
                return GeckoResult.fromValue(prompt.dismiss())
            }
            filePrompt?.let { (p, r) -> if (!p.isComplete) r.complete(p.dismiss()) }
            val types = mimeTypes(prompt.mimeTypes)
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
                type = types.singleOrNull() ?: "*/*"
                if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
            }
            val r = GeckoResult<PromptResponse>()
            filePrompt = prompt to r
            try {
                startActivityForResult(pick, PICK_FILE)
            } catch (e: ActivityNotFoundException) {
                filePrompt = null
                toast(tr("This phone has no file picker."))
                return GeckoResult.fromValue(prompt.dismiss())
            }
            return r
        }

        /**
         * A page's own Share button (the Web Share API): Android's share sheet with the page's
         * title, text and address, from a page that's open now. Without this the button did nothing.
         */
        override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptResponse> {
            val open = tabs.firstOrNull { it.session === session }?.url?.let(policy::allowsPage) ?: false
            val text = listOfNotNull(prompt.text, prompt.uri).map(String::trim).filter(String::isNotEmpty).distinct().joinToString("\n")
            if (!open || text.isEmpty()) return GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.FAILURE))
            return GeckoResult.fromValue(prompt.confirm(if (shareText(text, prompt.title))
                PromptDelegate.SharePrompt.Result.SUCCESS else PromptDelegate.SharePrompt.Result.FAILURE))
        }
    }

    /** The page's accept list ("application/pdf", ".pdf", "image" types) as types the picker understands. */
    private fun mimeTypes(accept: Array<String>?): List<String> = (accept ?: emptyArray()).mapNotNull { t ->
        val s = t.trim().lowercase()
        when {
            s.contains('/') -> s
            s.startsWith('.') -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(s.drop(1))
            else -> null
        }
    }.distinct()

    /** One line of a page's dropdown: an option, or (choice null) the heading of an option group. */
    private class ChoiceRow(val label: String, val choice: PromptDelegate.ChoicePrompt.Choice?, val enabled: Boolean, val inGroup: Boolean)

    /** The dropdown's options in order, each group's heading above its options; separators left out. */
    private fun choiceRows(choices: Array<PromptDelegate.ChoicePrompt.Choice>?): List<ChoiceRow> = buildList {
        for (c in choices.orEmpty()) {
            if (c.separator) continue
            val group = c.items
            if (group == null) { add(ChoiceRow(c.label, c, !c.disabled, false)); continue }
            add(ChoiceRow(c.label, null, false, false))
            for (o in group) if (!o.separator) add(ChoiceRow(o.label, o, !o.disabled && !c.disabled, true))
        }
    }

    private inner class ChoiceAdapter(private val rows: List<ChoiceRow>, private val multiple: Boolean) : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i].choice == null) 1 else 0
        override fun areAllItemsEnabled() = false
        override fun isEnabled(i: Int) = rows[i].enabled
        override fun getView(i: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[i]
            val c = parent.context
            if (row.choice == null) return (convertView as? TextView ?: TextView(c).apply {
                setTypeface(typeface, Typeface.BOLD)
                setPadding(Ui.dp(c, 24), Ui.dp(c, 16), Ui.dp(c, 24), Ui.dp(c, 4))
            }).apply { text = row.label }
            val layout = if (multiple) android.R.layout.simple_list_item_multiple_choice
                else android.R.layout.simple_list_item_single_choice
            val v = (convertView ?: LayoutInflater.from(c).inflate(layout, parent, false)) as TextView
            v.text = row.label
            v.isEnabled = row.enabled
            v.alpha = if (row.enabled) 1f else .45f
            v.setPaddingRelative(Ui.dp(c, if (row.inGroup) 40 else 24), v.paddingTop, Ui.dp(c, 16), v.paddingBottom)
            return v
        }
    }

    @Deprecated("startActivityForResult is enough for one picker")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == OPEN_SETTINGS) {
            if (resultCode == SettingsActivity.OPEN_HISTORY_PAGE) data?.dataString?.let(::openHistoryPage)
            // Show first, the order, history or Clear history may have changed what the new-tab page lists.
            if (startPage.visibility == View.VISIBLE) drawStartPage()
            return
        }
        if (requestCode != PICK_FILE) return
        val (prompt, result) = filePrompt ?: return
        filePrompt = null
        if (prompt.isComplete) return
        val picked = mutableListOf<Uri>()
        data?.clipData?.let { c -> for (i in 0 until c.itemCount) picked += c.getItemAt(i).uri }
        if (picked.isEmpty()) data?.data?.let { picked += it }
        if (resultCode != RESULT_OK || picked.isEmpty()) { result.complete(prompt.dismiss()); return }
        // The engine reads files, not Android's content:// handles: copy each chosen file
        // into the app's private cache (off the screen's thread) and give the page that copy.
        Thread {
            val copies = picked.mapNotNull { copyForPage(it) }
            runOnUiThread {
                result.complete(if (copies.isEmpty()) prompt.dismiss() else prompt.confirm(this, copies.toTypedArray()))
                if (copies.size < picked.size) toast(tr("A file couldn't be opened."))
            }
        }.start()
    }

    /** A private copy of a file the person chose, keeping its name (the page shows it). */
    private fun copyForPage(uri: Uri): Uri? = try {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }?.replace(Regex("[/\\\\\\u0000]"), "_")?.take(120)?.ifBlank { null } ?: "file"
        val dir = java.io.File(uploads(), System.nanoTime().toString()).apply { mkdirs() }
        val copy = java.io.File(dir, name)
        contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
        Uri.fromFile(copy)
    } catch (e: Exception) {
        Log.w(TAG, "couldn't copy a chosen file: $e")
        null
    }

    private fun uploads() = java.io.File(cacheDir, "chosen-files")

    private inner class Navigation(val tab: Tab) : GeckoSession.NavigationDelegate {
        // Every page load: typed, links, form posts, redirects (each hop), new-window links.
        override fun onLoadRequest(
            session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest
        ): GeckoResult<AllowOrDeny> {
            if (session !== tab.session) return GeckoResult.fromValue(AllowOrDeny.DENY)
            val url = request.uri
            // A phone number, email address, text message or place: the phone's own app opens it,
            // only when tapped (a page can't open apps by itself), and the page stays ([OtherApps]).
            OtherApps.kind(url)?.let { kind ->
                if (request.hasUserGesture) root.post { if (session === tab.session && tab == current) openInOtherApp(url, kind) }
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            // Through a tracking redirect, or carrying who clicked: the cleaner address opens instead
            // (Settings › Browser › Privacy), and the list decides about that one.
            betterAddress(tab, url)?.let { better ->
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
                    if (request.hasUserGesture) root.post { if (session === tab.session) newTab(better, temporaryContext = tab.temporaryContext) }
                } else root.post { if (session === tab.session) load(tab, better) }
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            if (!policy.allowsPage(url)) {
                // Refusing a redirect, the engine then shows the reply that redirected (mostly empty) at
                // the address before it. The notice stays over that (onLocationChange).
                tab.redirectedFrom = if (request.isRedirect) tab.lastLoad else null
                block(tab, shortly(url), url = url)
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) {
                // A link meant for a new window opens in a new tab (only when tapped, so
                // pages can't open tabs by themselves). This comes back through this check.
                if (request.hasUserGesture) runOnUiThread {
                    if (session === tab.session) newTab(url, temporaryContext = tab.temporaryContext)
                }
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            tab.lastLoad = url
            tab.redirectedFrom = null
            tab.underIsReply = false
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }

        // Frames inside a page: same rule as pictures and scripts (the guard checks them too).
        override fun onSubframeLoadRequest(
            session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest
        ): GeckoResult<AllowOrDeny> {
            if (session !== tab.session) return GeckoResult.fromValue(AllowOrDeny.DENY)
            val ok = policy.allowsFrame(request.uri, tab.url)
            if (!ok) tab.url?.let { top -> runOnUiThread {
                noteBlocked(top, request.uri, if (session.settings.usePrivateMode) tab.privateReports else blocked, frame = true)
            } }
            return GeckoResult.fromValue(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? = null

        // Safe Browsing stopped this page (only possible while it's on): close the session, so
        // nothing of it stays, and show the warning in place of the page. No "visit anyway".
        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
            if (session !== tab.session || uri == null) return null
            tab.connection.clear()
            refreshConnection(tab)
            if (error.category == WebRequestError.ERROR_CATEGORY_SAFEBROWSING) {
                closePage(tab, uri, SafeBrowsing.warning(error.code), unsafe = true)
                return null
            }
            if (tab.blocked != null || !policy.allowsPage(uri)) return null
            // The engine has already stopped. In particular, a certificate warning is final.
            tab.loadProgress = null
            if (tab === current) drawLoadProgress()
            return LoadErrorPage.forCode(error.code)?.let { GeckoResult.fromValue(it) }
        }

        override fun onLocationChange(
            session: GeckoSession, url: String?,
            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean
        ) {
            if (url == null || session != tab.session || !url.startsWith("http", ignoreCase = true)) return
            tab.redirectedFrom?.let { from ->
                // The reply of an address whose redirect was refused: the refusal stays over it.
                if (tab.blocked != null && pageKey(url) == pageKey(from)) { tab.underIsReply = true; return }
                tab.redirectedFrom = null
            }
            tab.underIsReply = false
            if (!policy.allowsPage(url)) {
                // Same-document navigation can change the path without a new network request.
                closePage(tab, url, policy.pageProblem(url) ?: tr("Not on the list."))
                return
            }
            if (tab.restoringPicture?.let { it != url } == true || tab.checkedPicture?.let { it != url } == true) {
                forgetTabPreview(tab)
            }
            if (tab.restored) tab.restored = false else if (!tab.temporary) countVisit(tab.url, url)
            // Moved within the same page (an anchor): no page load follows, so a requested one is done.
            if (tab.awaitingStart) { tab.awaitingStart = false; tab.loadProgress = null }
            tab.requested = null
            tab.stoppedUrl = null
            if (tab === current && tab.url != url) translation?.dismiss()
            tab.url = url
            if (tab === current) closeProtectedQuestion(unless = ProtectedVideo.siteOf(url))
            tab.blocked = null
            tab.pauseNoticeUntil = null
            tab.start = false
            tab.backedToStart = false
            documentReady(tab)
            if (tab === current && !onShorts()) pageScroll.shortPlaying(false)
            dailyTimeChanged()
            if (tab == current) { noticePage.visibility = View.GONE; startPage.visibility = View.GONE }
            if (tab == current || tabSwitcher.visibility == View.VISIBLE) updateBar()
            saveTabs()
            if (settings.hasSchedules()) queueScheduleCheck()
            // A new address with no page load (YouTube moving to the next video or Short): no
            // onPageStop follows, so it goes into history now. A page load records when it ends.
            if (tab.loadProgress == null) recordHistory(tab)
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            if (session !== tab.session) return
            tab.canGoBack = canGoBack
            if (tab === current) refreshNavigation?.invoke()
        }
        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
            if (session !== tab.session) return
            tab.canGoForward = canGoForward
            if (tab === current) refreshNavigation?.invoke()
        }
    }

    // ---- tabs ---------------------------------------------------------------------------

    private fun queueScheduleCheck() {
        if (!scheduleQueued) {
            scheduleQueued = true
            scheduleTimer.postDelayed(scheduleTick, AccessTimers.nextCheck(settings, ScheduleTime.read()))
        }
    }

    /** Closing the engine session also clears its history and stops anything it was playing. */
    private fun closePage(tab: Tab, url: String, reason: String, unsafe: Boolean = false, refresh: Boolean = true) {
        tab.session?.let { takeBackVideo(it, select = false) }   // closed in the small window too
        if (tab == current) reader?.dismiss()
        forgetTabPreview(tab)
        if (tab == current) releaseShownSession()
        releasePage(tab)
        tab.restoreUrl = null
        tab.url = null
        tab.title = ""
        block(tab, shortly(url), reason, url, unsafe)
        if (refresh) { saveTabs(); updateBar() }
    }

    /** A start page can cover a live page (Bookmarks) or a forward entry (Back). Keep both intact. */
    private fun canUseBlankTab(): Boolean {
        val tab = current ?: return false
        return tab.start && !tab.temporary && tab.blocked == null && savedAddress(tab) == null &&
            tab.loadProgress == null && !(address.hasFocus() && address.text.isNotEmpty())
    }

    /** Incoming links never inherit a temporary sign-in. Explicit new-tab actions call newTab directly. */
    private fun openRegularLink(url: String) {
        if (canUseBlankTab()) openHere(url) else newTab(url)
    }

    /**
     * Something tapped on the new-tab page: it opens in this tab, as a browser's start page does, so
     * tabs don't multiply (holding it offers Open in new tab). Back returns to the new-tab page.
     */
    private fun openHere(url: String) {
        val tab = current ?: return newTab(url)
        if (tabSwitcher.visibility == View.VISIBLE) showTabList(false)
        closeFind()
        if (address.hasFocus()) hideKeyboard()
        // Back from the first page leaves it available via Forward. Choosing another link
        // from there starts a new branch. Opening Bookmarks over a page keeps its history.
        val replace = tab.start && tab.backedToStart && tab.url != null && !tab.canGoBack
        if (tab.start && !tab.restored && (tab.url == null || tab.backedToStart)) tab.firstPage = true
        tab.backedToStart = false
        startPage.visibility = View.GONE
        tab.start = false
        load(tab, url, replace)
    }

    /**
     * Pressing and holding a link: its address, then Open in new tab (behind this one, as phone
     * browsers do; from a temporary tab, in the same temporary session), Open in temporary tab when
     * that option is on, Copy link, and Copy clean link when the link carries tracking ([CleanLink]).
     * A link off the list opens to the usual page with Ask.
     */
    private fun linkMenu(tab: Tab, url: String) = addressMenu(url, tab.temporaryContext)

    /**
     * What holding an address offers, from a page's link or the new-tab page: Open in new tab
     * (behind the shown one; from a temporary tab, in the same temporary session), Open in
     * temporary tab when that option is on, Copy link, Copy clean link, then [more] (Rename, Remove).
     */
    private fun addressMenu(url: String, temporaryContext: String?, more: List<Pair<String, () -> Unit>> = emptyList()) {
        val actions = buildList<Pair<String, () -> Unit>> {
            add(tr("Open in new tab") to { openBehind(url, temporaryContext) })
            if (temporaryContext == null && Ui.prefs(this@MainActivity).getBoolean(TEMPORARY_TABS_PREF, false)) add(tr("Open in temporary tab") to {
                openBehind(url, tabs.firstNotNullOfOrNull { it.temporaryContext } ?: java.util.UUID.randomUUID().toString())
            })
            add(tr("Copy link") to { copyLink(url, clean = false) })
            CleanLink.cleaner(url)?.let { add(tr("Copy clean link") to { copyLink(it, clean = true) }) }
            addAll(more)
        }
        val title = TextView(this).apply {
            text = url.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "")
            textSize = 14f
            setTextColor(Ui.GREY)
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        AlertDialog.Builder(this).setCustomTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    /**
     * Hands a phone number, email address, text message or place to the phone's own app, as a
     * link from a page would (Android's link-safe category, so only apps that accept links open
     * it). Phone and message apps that don't take links get the plain dial or compose request,
     * which also only fills things in. With no app for it, the number or address is offered to copy.
     */
    private fun openInOtherApp(url: String, kind: OtherApps.Kind) {
        val uri = Uri.parse(url)
        val asLink = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val plain = when (kind) {
            OtherApps.Kind.PHONE -> Intent(Intent.ACTION_DIAL, uri)
            OtherApps.Kind.EMAIL, OtherApps.Kind.MESSAGE -> Intent(Intent.ACTION_SENDTO, uri)
            OtherApps.Kind.PLACE -> null
        }
        for (intent in listOfNotNull(asLink, plain)) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (e: SecurityException) {
                Log.w(TAG, "another app refused ${kind.things}: $e")
            }
        }
        val target = OtherApps.target(url)
        AlertDialog.Builder(this)
            .setTitle(tr("No app on this phone opens {0}", kind.things))
            .setMessage(target.ifEmpty { url })
            .setPositiveButton(kind.copy) { _, _ -> copyText(target.ifEmpty { url }) }
            .setNegativeButton(tr("Close"), null)
            .show()
    }

    /** Holding a phone number, email address, text message or place: open it in its app, or copy it. */
    private fun otherAppMenu(url: String, kind: OtherApps.Kind) {
        val target = OtherApps.target(url).ifEmpty { url }
        val actions = listOf<Pair<String, () -> Unit>>(
            tr("Open in {0}", kind.app) to { openInOtherApp(url, kind) },
            kind.copy to { copyText(target) },
        )
        val title = TextView(this).apply {
            text = target
            textSize = 14f
            setTextColor(Ui.GREY)
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(24), dp(18), dp(24), dp(4))
        }
        AlertDialog.Builder(this).setCustomTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    private fun copyText(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(tr("Copied"), text))
        if (Build.VERSION.SDK_INT < 33) toast(tr("Copied."))   // Android 13 on shows its own
    }

    private fun copyLink(url: String, clean: Boolean) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(tr("Link"), url))
        if (Build.VERSION.SDK_INT < 33) toast(if (clean) tr("Clean link copied.") else tr("Link copied."))   // Android 13 on shows its own
    }

    /**
     * The address to open instead of [url]: out of a tracking redirect and without the parts that
     * say who clicked, as the two link switches in Settings › Browser › Privacy say ([CleanLink]).
     * Null when that changes nothing. A site that puts the part straight back (a redirect to the
     * same address with it) keeps it, rather than going round forever.
     */
    private fun betterAddress(tab: Tab, url: String): String? {
        val prefs = Ui.prefs(this)
        val better = CleanLink.forOpening(url, prefs.getBoolean(SKIP_REDIRECTS, true), prefs.getBoolean(REMOVE_TRACKING, true))
            ?: return null
        val now = SystemClock.elapsedRealtime()
        tab.reopened?.let { (last, at) -> if (last == better && now - at < 10_000) return null }
        tab.reopened = better to now
        return better
    }

    /** Opens [url] in a new tab behind the shown one, and says so with a button that goes to it. */
    private fun openBehind(url: String, temporaryContext: String?) {
        val before = tabs.size
        newTab(url, select = false, temporaryContext = temporaryContext)
        if (tabs.size > before) showOpenedBehind(tabs.last())
    }

    /**
     * The button over the page after [openBehind]: "Opened in a new tab · Switch to it", for six
     * seconds (longer with a screen reader, as Android recommends), since it covers the page. Null
     * takes it away, as going to another tab, the tab list or closing that tab does.
     */
    private fun showOpenedBehind(tab: Tab?) {
        if (tab == null && openedBehindTab == null) return   // nothing showing (and at startup, nothing made yet)
        openedBehindButton.removeCallbacks(hideOpenedBehind)
        openedBehindTab = tab
        if (tab == null) { openedBehindButton.visibility = View.GONE; return }
        val said = if (tab.temporary) tr("Opened in a temporary tab") else tr("Opened in a new tab")
        val action = tr("Switch to it")
        openedBehindButton.text = android.text.SpannableStringBuilder(said).append("  \u00b7  ").apply {
            append(action, android.text.style.ForegroundColorSpan(Ui.BLUE), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), length - action.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        openedBehindButton.contentDescription = "$said. $action"
        openedBehindButton.visibility = View.VISIBLE
        openedBehindButton.postDelayed(hideOpenedBehind, undoTimeout(OPENED_BEHIND_MS).toLong())
    }

    private fun makeTab(
        url: String?, restored: Boolean, temporaryContext: String? = null, savedPreviewId: String? = null,
        desktop: Boolean = desktopDefault(),
    ) = Tab(temporaryContext, desktop && desktopEnabled()).apply {
        this.restored = restored
        firstPage = !restored
        if (TAB_PREVIEWS_AVAILABLE && !temporary) {
            previewId = savedPreviewId ?: java.util.UUID.randomUUID().toString()
            if (savedPreviewId != null) restoringPicture = url
        }
        start = url == null
        if (!restored) opener = current?.takeIf { it.temporaryContext == temporaryContext }
    }.also { tabs += it }

    /** A blank tab needs no engine session until it actually loads a page. */
    private fun newTab(
        url: String?, select: Boolean = true, restored: Boolean = false, keepTabList: Boolean = false,
        temporaryContext: String? = null, desktop: Boolean = desktopDefault(), duplicate: Tab? = null,
    ) {
        if (runtime == null) { pendingLink = url; return }
        if (tabs.size >= Store.MAX_TABS) { toast(tr("Close a tab first ({0} at most).", Store.MAX_TABS)); return }
        val tab = makeTab(url, restored, temporaryContext, desktop = desktop)
        if (!tab.temporary) {
            groups.active?.members?.add(tab)
            if (duplicate != null) groups.forTab(duplicate).forEach { it.members.add(tab) }
        }
        if (select) select(tab, keepTabList)
        if (url != null) load(tab, url)
        updateBar()
        if (url != null && !restored && ValueAnimator.areAnimatorsEnabled()) {
            ObjectAnimator.ofPropertyValuesHolder(tabsButton,
                PropertyValuesHolder.ofFloat(View.SCALE_X, tabsButton.scaleX, 0.90f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, tabsButton.scaleY, 0.90f, 1f),
            ).apply { setAutoCancel(true); duration = 200L; start() }
        }
    }

    private fun select(tab: Tab, keepTabList: Boolean = false) {
        if (!groups.contains(tab)) groups.choose(null)
        pageScroll.reset(tab.scrollY)
        bar.cancelGesture()
        // A swipe can straddle the instant a site's hours end, before the next scheduled check.
        tab.url?.let { url -> policy.pageProblem(url)?.let { closePage(tab, url, it) } }
        if (current !== tab) historyPicker?.dismiss()
        if (current != tab) { closeFind(); reader?.dismiss(); translation?.dismiss(); closeProtectedQuestion(); showOpenedBehind(null) }
        // Restoring the first tab at startup can finish after the user has already started typing.
        if (current != null && address.hasFocus()) hideKeyboard()
        if (current != tab) {
            current?.let(::checkForEdits)
            paintedTab = null
            releaseShownSession()
            current = tab
            applyDesktopDisplay(tab)
            // A loaded tab skips load(). Dismissing Tabs can expose the old frame before it redraws.
            if (tabSwitcher.visibility == View.VISIBLE && tab.session != null) {
                geckoView.coverUntilFirstPaint(Ui.PAPER)
            }
            if (!isLent(tab)) tab.session?.let { geckoView.setSession(it) }
            // A switch between loaded pages has no location callback. Save the selection
            // immediately in case Android stops the process before onStop.
            if (tab.session != null && tab.url != null && !tab.temporary) saveTabs()
        }
        // Its page is in the video window (the small window, say): chosen here, it comes back here.
        if (isLent(tab)) tab.session?.let(::takeBackVideo)
        if (tab.session != null) loadedTabs.touch(tab)
        tab.lastViewed = SystemClock.elapsedRealtime()
        if (!keepTabList) showTabList(false)
        noticePage.visibility = if (tab.blocked != null) View.VISIBLE else View.GONE
        drawBlockReason(tab)
        drawAsk(tab)
        if (tab.start) showStartPage(true) else startPage.visibility = View.GONE
        restoreVisiblePage(tab)
        if (tab.loadProgress == null) recordHistory(tab)
        updateBar()
        tryNewTabReader()
    }

    /**
     * The shown page goes into history, and a page newly arrived at counts as a visit for the
     * new-tab page's Frequent section (a reload, a later title or coming back to the tab doesn't).
     */
    private fun recordHistory(tab: Tab) {
        if (tab.temporary || tab != current || !historySaved()) return
        allowedTabAddress(tab)?.let { url ->
            runCatching { store.recordHistory(url, tab.title) }
            val arrived = url != tab.countedUrl
            tab.countedUrl = url
            runCatching {
                store.updateFrequent {
                    if (arrived) it.visit(url, tab.title, java.time.LocalDate.now().toEpochDay(), System.currentTimeMillis())
                    else it.retitle(url, tab.title)
                }
            }
        }
    }

    /**
     * What the address bar completes to ([AddressCompletion]), read once each time it takes the
     * keyboard: sites you come back to, open tabs, bookmarks, history (the last two only with history
     * on), the list's sites, then its single pages. Only what opens now; a temporary tab's address isn't used.
     */
    private fun knownAddresses(): List<String> = knownAddresses ?: run {
        val history = historySaved()
        fun hostOf(url: String?) = url?.let(Uri::parse)?.takeIf { it.scheme == "https" || it.scheme == "http" }?.host
        val hosts = sequence {
            if (history) yieldAll(store.frequent().top(java.time.LocalDate.now().toEpochDay(), Frequent.MAX_SITES).map { it.host })
            yieldAll(tabs.asSequence().filter { !it.temporary }.mapNotNull { hostOf(it.url) })
            yieldAll(bookmarks.asSequence().mapNotNull { hostOf(it.url) })
            if (history) yieldAll(store.history().asSequence().mapNotNull { hostOf(it.url) })
            yieldAll(settings.sites.asSequence().map { it.host })
        }
        AddressCompletion.known(hosts, settings.pages.asSequence().map { it.host + it.shown }, policy::allowsPage)
            .also { knownAddresses = it }
    }

    // Save browsing history alone decides: Use temporary site data is about sites' cookies and data.
    private fun historySaved() = Ui.prefs(this).getBoolean("save-history", false)

    private fun downloadAllowed(url: String) = isOpen() && openAccess.allowsDownload(url)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            tryNewTabReader()
            updateYouTubeNotice()
        }
    }

    /** The top-level tab must actually be on screen. A successful document can move
     * to or from YouTube's home route without another page-load callback. */
    private fun updateYouTubeNotice() {
        val note = youtubeNotice ?: return
        if (note.finished) return
        val tab = current
        if (tab == null || !tab.documentLoaded || tab.session !== geckoView.session ||
            tab.requested != null || tab.loadProgress != null || tab.start || tab.blocked != null ||
            wholeScreenOn || tabSwitcher.visibility == View.VISIBLE || startPage.visibility == View.VISIBLE ||
            noticePage.visibility == View.VISIBLE) return note.hide()
        if (!started || !hasWindowFocus() || isFinishing || isDestroyed || address.hasFocus()) return
        note.update(tab.url, tab.temporary)
    }

    /** Either callback may arrive first. Only a successful load with a committed URL consumes
     * the new-tab preference. A hidden tab waits until it is brought to the front. */
    private fun documentReady(tab: Tab) {
        if (!tab.loadFinished || tab.requested != null || tab.awaitingStart) return
        val url = searchableAddress(tab) ?: return
        tab.loadFinished = false
        tab.documentLoaded = true
        if (tab.firstPage) {
            tab.firstPage = false
            if (!tab.interacted && Ui.prefs(this).getBoolean(NEW_TAB_READER, false)) {
                tab.pendingReader = url
                if (tab === current) tryNewTabReader()
            }
        }
        checkOpeningPicture(tab, url)
        tab.restoringPicture = null
    }

    private fun tryNewTabReader() {
        val tab = current ?: return
        val url = tab.pendingReader ?: return
        if (!hasWindowFocus() || !canShowReader(tab)) return
        tab.pendingReader = null
        if (!tab.interacted && Ui.prefs(this).getBoolean(NEW_TAB_READER, false) && searchableAddress(tab) == url)
            openReader(automatic = true)
    }

    private fun canShowReader(tab: Tab) = started && !isFinishing && !isDestroyed && !wholeScreenOn &&
        !isLent(tab) && !tab.playing && !address.hasFocus() && findBar == null && tabSwitcher.visibility != View.VISIBLE

    private fun openReader(automatic: Boolean = false) {
        val tab = current ?: return
        tab.pendingReader = null
        val session = tab.session ?: return
        val url = searchableAddress(tab) ?: run { toast(tr("Open a page and wait for it to load.")); return }
        val revision = tab.documentVersion
        reader?.dismiss()
        reader = ReaderView(this, session, tab.label, url, pagePorts) {
            current == tab && tab.session === session && tab.documentVersion == revision && searchableAddress(tab) == url &&
                (!automatic || (!tab.interacted && canShowReader(tab) && Ui.prefs(this).getBoolean(NEW_TAB_READER, false)))
        }
        reader?.show(automatic)
    }

    private fun closeTab(tab: Tab) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        val within = groups.visible(tabs)
        val position = within.indexOf(tab)
        val keepTabList = tabSwitcher.visibility == View.VISIBLE
        if (!tab.temporary) allowedTabAddress(tab)?.let { url ->
            recentTabs.remember(url, SystemClock.elapsedRealtime() + undoTimeout(),
                saveHistory = historySaved())
        }
        discardTab(tab)
        tab.temporaryContext?.let { group ->
            if (tabs.none { it.temporary }) runtime?.storageController?.clearDataForSessionContext(group)
        }
        if (groups.active?.members?.isEmpty() == true) groups.choose(null)
        if (tabs.isEmpty()) newTab(null, keepTabList = keepTabList)
        else if (current == null) {
            val remaining = groups.visible(tabs)
            select(tab.opener?.takeIf { it in remaining } ?: remaining[(if (position < 0) i else position)
                .coerceAtMost(remaining.lastIndex)], keepTabList)
        }
        saveTabs()
        updateBar()
        if (!keepTabList) refreshUndo()
    }

    private fun discardTab(tab: Tab) {
        groups.remove(tab)
        if (tab === openedBehindTab) showOpenedBehind(null)
        tab.session?.let { takeBackVideo(it, select = false) }
        forgetTabPreview(tab)
        tabs.forEach { if (it.opener === tab) it.opener = null }
        if (tab == current) { closeFind(); releaseShownSession(); current = null }
        releasePage(tab)
        tabs.remove(tab)
    }

    private fun newTemporaryTab() {
        if (Ui.prefs(this).getBoolean(TEMPORARY_TABS_PREF, false))
            newTab(null, temporaryContext = tabs.firstNotNullOfOrNull { it.temporaryContext } ?: java.util.UUID.randomUUID().toString())
    }

    private fun showTemporaryTabMenu() {
        val group = tabs.firstNotNullOfOrNull { it.temporaryContext }
        android.widget.PopupMenu(this, tabOptions).apply {
            if (Ui.prefs(this@MainActivity).getBoolean(TEMPORARY_TABS_PREF, false)) {
                menu.add(tr("New temporary tab")).setOnMenuItemClickListener {
                    newTemporaryTab()
                    true
                }
            }
            if (group != null) menu.add(tr("End temporary session")).setOnMenuItemClickListener {
                val count = tabs.count { it.temporaryContext == group }
                val pages = if (count == 1) tr("1 temporary tab") else tr("{0} temporary tabs", count)
                AlertDialog.Builder(this@MainActivity).setTitle(tr("End temporary session?"))
                    .setMessage(tr("Close {0} and discard this session’s cookies and site data?", pages))
                    .setNegativeButton(tr("Cancel"), null).setPositiveButton(tr("End session")) { _, _ ->
                        endTemporarySession(group)
                    }.show()
                true
            }
        }.show()
    }

    private fun endTemporarySession(group: String) {
        tabs.filter { it.temporaryContext == group }.forEach(::discardTab)
        runtime?.storageController?.clearDataForSessionContext(group)
        if (current == null) {
            val last = tabs.maxByOrNull { it.lastViewed ?: 0L }
            if (last == null) newTab(null, keepTabList = true) else select(last, keepTabList = true)
        }
        saveTabs()
        updateBar()
    }

    private fun undoTimeout(ms: Int = RecentTabs.UNDO_MS): Int {
        val manager = getSystemService(AccessibilityManager::class.java)
        return if (Build.VERSION.SDK_INT >= 29) manager.getRecommendedTimeoutMillis(ms,
            AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT)
        else if (manager.isEnabled) 30_000 else ms
    }

    private fun refreshUndo() {
        recentTabTimer.removeCallbacks(expireRecentTabs)
        val now = SystemClock.elapsedRealtime()
        if (recentTabs.refresh(now, policy::allowsPage)) recentlyClosedDialog?.dismiss()
        val quick = recentTabs.quickUndo != null
        val showList = recentTabs.hasRecent
        undoTabButton.text = if (quick) tr("Undo close tab") else tr("Recently closed")
        undoTabButton.visibility = if (quick || showList) View.VISIBLE else View.GONE
        undoTabButton.isEnabled = tabs.size < Store.MAX_TABS || canUseBlankTab()
        if (quick) recentTabTimer.postDelayed(expireRecentTabs, recentTabs.undoUntil - now)
    }

    private fun undoCloseTab(list: Boolean = false) {
        refreshUndo()
        if (!list) recentTabs.quickUndo?.let { reopen(it); return }
        val choices = recentTabs.newestFirst
        if (choices.isEmpty()) return
        recentlyClosedDialog = AlertDialog.Builder(this).setTitle(tr("Recently closed"))
            .setItems(choices.map { it.url }.toTypedArray()) { _, which -> reopen(choices[which]) }
            .setNeutralButton(tr("Clear list")) { _, _ -> recentTabs.clear(); refreshUndo() }
            .setNegativeButton(tr("Cancel"), null)
            .setOnDismissListener { recentlyClosedDialog = null }
            .show()
    }

    private fun reopen(entry: RecentTabs.Entry) {
        refreshUndo()
        val reuse = canUseBlankTab()
        if (runtime == null || (!reuse && tabs.size >= Store.MAX_TABS) || !policy.allowsPage(entry.url)) return
        if (!recentTabs.take(entry)) return
        if (reuse) {
            current?.restored = true
            current?.firstPage = false
            openHere(entry.url)
        } else newTab(entry.url, restored = true)
    }

    /** Keep unloaded addresses, first loads still awaiting a response and pages closed until later. */
    private fun savedAddress(tab: Tab, rules: Policy = policy): String? = tab.url ?: tab.restoreUrl ?: tab.requested ?:
        tab.blockedUrl?.takeIf { !tab.unsafe && !tab.offerRetry && (rules.keepClosedTab(it) || rules !== policy && rules.allowsPage(it)) }

    /** [rules]: the list the browser is about to restart with. ready() checks every saved address against it again. */
    private fun saveTabs(rules: Policy = policy) {
        // Android can stop and recreate us while waiting for the clock or the engine guard.
        // Until ready() restores the tabs, an empty in-memory list must not replace saved tabs.
        if (runtime == null) return
        val saved = tabs.filter { !it.temporary }.mapNotNull { tab -> savedAddress(tab, rules)?.let { tab to it } }
        val selected = if (current?.temporary == true) saved.maxByOrNull { it.first.lastViewed ?: 0L }?.first else current
        val ids = if (SavedPreviews.enabled(this)) saved.mapNotNull { it.first.previewId } else emptyList()
        store.saveTabs(saved.map { it.second }, saved.indexOfFirst { it.first === selected }, ids,
            desktop = saved.map { it.first.desktop }, groups = groups.snapshot(saved.map { it.first }))
    }

    private fun updateTaskPreview() {
        val hide = current?.temporary == true || (tabSwitcher.visibility == View.VISIBLE && tabs.any { it.temporary })
        if (hide == taskPreviewHidden) return
        taskPreviewHidden = hide
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        else {
            val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
            if (hide) window.addFlags(secure) else window.clearFlags(secure)
        }
    }

    private fun updateBar() {
        dailyTimeChanged()
        updateTaskPreview()
        val temporary = current?.temporary == true
        tabsButton.text = if (temporary) "◷ ${tabs.size}" else tabs.size.toString()
        tabsButton.contentDescription = if (temporary) tr("Tabs, temporary tab") else tr("Tabs")
        drawLoadProgress()
        val tab = current ?: return
        // "Not on the list": the refused address, so it can be copied or corrected.
        showAddress(if (tab.start) "" else tab.blocked?.let { tab.blockedUrl ?: tab.url } ?:
            tab.requested ?: tab.url ?: tab.stoppedUrl ?: "")
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList()
        updateYouTubeNotice()
    }

    /** What the bar stands for now; shown as it fits unless the person is typing in it. */
    private fun showAddress(value: String) {
        val untouched = address.text.toString() == barAddress   // nothing typed over it
        barAddress = value
        address.insecureAddress = insecurePage()
        if (!address.hasFocus()) fitAddress()
        else if (untouched && address.text.toString() != value) { address.setText(value); address.selectAll() }
    }

    private fun insecurePage(): String? {
        val tab = current ?: return null
        return barAddress.takeIf { tab.requested == null && it == visiblePage() && tab.connection.warnsFor(it) }
    }

    private fun refreshConnection(tab: Tab) {
        if (tab !== current) return
        val page = insecurePage()
        if (address.insecureAddress == page) return
        address.insecureAddress = page
        if (!address.hasFocus()) fitAddress()
    }

    /**
     * The address at the bar's usual size if it fits; else a smaller size, down to a still-readable
     * [ADDRESS_MIN_SP]; else, at that size, the clean link cut to fit ([AddressText]).
     */
    private fun fitAddress() {
        val room = address.width - address.totalPaddingLeft - address.totalPaddingRight - dp(2)
        if (barAddress.isEmpty() || room <= 0) {
            address.textSize = ADDRESS_SP
            address.setText(barAddress)
            return
        }
        val paint = TextPaint(address.paint)
        fun fits(sp: Float, s: String): Boolean {
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
            return paint.measureText(s) <= room
        }
        var sp = ADDRESS_SP
        while (sp > ADDRESS_MIN_SP && !fits(sp, barAddress)) sp -= 0.5f
        address.textSize = sp
        address.setText(if (fits(sp, barAddress)) barAddress else AddressText.shorten(barAddress) { fits(sp, it) })
    }

    /**
     * A screen reader reads only what's on top: the tab list, or else a notice or the new-tab page,
     * not the page left underneath (a refused page's last allowed one, say).
     */
    private fun hideCovered() {
        val hide = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val read = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val tabsShown = tabSwitcher.visibility == View.VISIBLE
        val covered = tabsShown || noticePage.visibility == View.VISIBLE || startPage.visibility == View.VISIBLE
        if ((geckoView.importantForAccessibility == hide) != covered) {
            geckoView.importantForAccessibility = if (covered) hide else read
            // Cover the gesture inset too when a native screen sits over a web page.
            content.setBackgroundColor(if (covered) Ui.PAPER else Color.TRANSPARENT)
            content.isClickable = covered
        }
        for (v in listOf(noticePage, startPage)) v.importantForAccessibility.let { if ((it == hide) != tabsShown) v.importantForAccessibility = if (tabsShown) hide else read }
    }

    private fun pickGroups(tab: Tab) {
        if (tab !in tabs) return
        if (tab.temporary) { toast(tr("Temporary tabs stay outside groups.")); return }
        groupUi.pick(tab, tab.label)
    }

    private fun groupsChanged() {
        bar.cancelGesture()
        if (tabSwitcher.visibility != View.VISIBLE && !groups.contains(current)) groups.choose(null)
        saveTabs()
        updateBar()
    }

    private fun chooseGroup(group: TabGroups.Group<Tab>?) {
        tabPreviews?.cancelGesture()
        tabDrag.cancel()
        reorderingTabs = false
        groups.choose(group)
        bar.cancelGesture()
        drawTabList(alignToBar = true)
        saveTabs()
    }

    private fun showTabList(show: Boolean) {
        if (!show && !groups.contains(current)) {
            groups.choose(null)
            saveTabs()
        }
        if (show) pageScroll.reset(current?.scrollY ?: 0)
        // A screen reader reads only the tab list while it covers the page, and says when it opens and closes.
        // Kept after it closes, so the screen reader can say that too.
        if (Build.VERSION.SDK_INT >= 28 && show) tabSwitcher.accessibilityPaneTitle = tr("Tabs, {0} open", tabs.size)
        tabSwitcher.visibility = if (show) View.VISIBLE else View.GONE
        updateYouTubeNotice()
        dailyTimeChanged()
        if (show) showOpenedBehind(null)
        hideCovered()
        updateTaskPreview()
        if (show) {
            if (address.hasFocus()) hideKeyboard()
            closeFind()
            drawTabList(alignToBar = true)
        } else {
            tabPreviews?.cancelGesture()
            tabDrag.cancel()
            reorderingTabs = false
            tryNewTabReader()
        }
        drawLoadProgress()
    }

    /** Duplicate tab (for the current tab, when it shows a page) and, if chosen in Settings, Copy URLs. */
    private fun drawTabTools() {
        tabTools.removeAllViews()
        val natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        fun tool(label: String, icon: Int, description: String, click: () -> Unit) =
            Ui.button(this, label, onClick = click).apply {
                Ui.leadingIcon(this@MainActivity, this, icon, Ui.INK)
                compoundDrawablePadding = dp(6)
                textSize = 14f
                minWidth = 0
                minimumWidth = dp(48)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = Ui.rowPress(this@MainActivity)
                contentDescription = description
                tooltipText = label
                measure(natural, natural)
            }
        val tools = listOfNotNull(
            current?.takeIf { groups.contains(it) }?.let(::allowedTabAddress)?.let { url ->
                tool(tr("Duplicate tab"), R.drawable.ic_duplicate, tr("Duplicate the current tab")) {
                    current?.let { newTab(url, temporaryContext = it.temporaryContext, desktop = it.desktop, duplicate = it) }
                }
            },
            if (Ui.prefs(this).getBoolean(COPY_URLS_PREF, false) && groups.visible(tabs).any { !it.temporary && allowedTabAddress(it) != null })
                tool(tr("Copy URLs"), R.drawable.ic_copy_urls, tr("Copy visible tabs' addresses as Markdown"), ::copyUrls) else null,
        )
        // Show the labels whenever they fit. At large text sizes the header itself can stack.
        val available = (tabSwitcher.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - dp(36)
        reorderTabsButton.measure(natural, natural)
        val reorderWidth = if (reorderTabsButton.visibility == View.GONE) 0 else reorderTabsButton.measuredWidth + dp(4)
        val compact = tools.sumOf { it.measuredWidth } + reorderWidth > available * .73f
        for (button in tools) {
            // After measuring, Android reads the layout width when the label changes.
            tabTools.addView(button, LinearLayout.LayoutParams(if (compact) dp(48) else WRAP_CONTENT, WRAP_CONTENT))
            if (compact) {
                button.text = ""
                button.compoundDrawablePadding = 0
                button.setPadding(dp(13), 0, dp(13), 0)
            }
        }
    }

    private fun setTabReordering(enabled: Boolean) {
        tabPreviews?.cancelGesture()
        tabDrag.cancel()
        reorderingTabs = enabled
        tabRows = emptyList()
        drawTabList()
    }

    /** The destination is a visual neighbour. Its index in the saved list works in either toolbar position. */
    private fun moveTab(tab: Tab, to: Int, focusGrip: Boolean) {
        val target = tabRows.getOrNull(to)?.tab ?: return
        val from = tabs.indexOf(tab)
        val destination = tabs.indexOf(target)
        if (reorderingTabs && from >= 0 && destination >= 0 && from != destination) {
            groups.move(tabs, tab, target)
            saveTabs()
        }
        drawTabList()
        if (focusGrip) tabList.post {
            tabList.findViewWithTag<View>(tab)?.let { grip ->
                grip.requestFocus()
                grip.requestRectangleOnScreen(android.graphics.Rect(0, 0, grip.width, grip.height))
            }
        }
    }

    private fun tabGrip(tab: Tab, label: String, row: View): View {
        val grip = android.widget.ImageButton(this).apply {
            tag = tab
            contentDescription = tr("Move {0}", label)
            setImageResource(R.drawable.ic_drag_handle)
            setColorFilter(Ui.BLUE)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener {
                val index = tabRows.indexOfFirst { it.tab == tab }
                if (index < 0) return@setOnClickListener
                val choices = buildList {
                    if (index > 0) add(tr("Move up") to index - 1)
                    if (index < tabRows.lastIndex) add(tr("Move down") to index + 1)
                }
                AlertDialog.Builder(this@MainActivity).setTitle(contentDescription)
                    .setItems(choices.map { it.first }.toTypedArray()) { _, which -> moveTab(tab, choices[which].second, true) }
                    .setNegativeButton(tr("Cancel"), null).show()
            }
        }
        tabDrag.bind(grip, row) { to -> moveTab(tab, to, false) }
        return grip
    }

    private fun drawTabList(alignToBar: Boolean = false) {
        refreshUndo()
        tabOptions.isEnabled = runtime != null
        tabOptions.visibility = if (Ui.prefs(this).getBoolean(TEMPORARY_TABS_PREF, false) || tabs.any { it.temporary })
            View.VISIBLE else View.GONE
        groupUi.draw(tabs.size, ::chooseGroup)
        val filtered = groups.visible(tabs)
        if (filtered.size < 2) reorderingTabs = false
        reorderTabsButton.visibility = if (filtered.size >= 2) View.VISIBLE else View.GONE
        reorderTabsButton.text = if (reorderingTabs) tr("Done") else tr("Reorder")
        drawTabTools()
        val bottom = barPlacedBottom
        val ordered = filtered.inTabListOrder(bottom)
        val keep = SavedPreviews.enabled(this)
        val entries = ordered.map { tab ->
            TabListEntry(tab, if (tab.temporary) tr("Temporary · {0}", tab.label) else tab.label,
                if (tab.start) "" else tab.url?.let(AddressText::tabPreview).orEmpty(), tab == current,
                tab.previewId?.takeIf { keep && tab.url != null && (tab.checkedPicture == tab.url ||
                    (tab.session == null && tab.restoringPicture == tab.url)) },
                groups.forTab(tab).map { it.name to it.color }, groups.groups.isNotEmpty())
        }
        if (!alignToBar && entries == tabRows) return
        if (!alignToBar && tabDrag.moving && entries.map { it.tab } == tabRows.map { it.tab }) return
        tabDrag.cancel()
        tabRows = entries
        val oldHeight = tabList.getChildAt(0)?.height ?: 0
        val offset = if (bottom) (oldHeight - tabList.height - tabList.scrollY).coerceAtLeast(0) else tabList.scrollY
        val column = column().apply { setPadding(dp(16), dp(6), dp(16), dp(6)) }
        if (entries.isEmpty()) column.addView(TextView(this).apply {
            text = tr("No tabs in this group. Open a new tab or choose All to add an existing one.")
            textSize = 15f
            setTextColor(Ui.GREY)
            setPadding(dp(12), dp(24), dp(12), dp(12))
        })
        val previewRows = tabPreviews?.takeUnless { reorderingTabs }?.let { mutableListOf<TabPreviews.Row<Tab>>() }
        for ((index, entry) in entries.withIndex()) {
            val (tab, label, address, active) = entry
            val divider = !active && entries.getOrNull(index + 1)?.active == false
            val row = TabRow(this, tab.label, address, tab.temporary, active, divider, reorderingTabs) { select(tab) }
            if (!reorderingTabs && !tab.temporary && entry.showGroups) {
                row.action(groupUi.badge(tab, label) { pickGroups(tab) })
            }
            val action = if (reorderingTabs) tabGrip(tab, label, row) else {
                Ui.iconButton(this, R.drawable.ic_close, tr("Close {0}", label)) { closeTab(tab) }.apply {
                    background = Ui.rowPress(this@MainActivity)
                    setColorFilter(Ui.GREY)
                }
            }
            row.action(action)
            column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(3) })
            // A temporary tab is never pictured, but has its row, so the preview doesn't skip it.
            previewRows?.add(TabPreviews.Row(tab, row, row.actions, label,
                if (tab.temporary) tr("No preview for temporary tabs") else tr("Preview unavailable"),
                if (tab.temporary) "" else address, entry.savedId))
        }
        tabList.removeAllViews()
        tabList.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        previewRows?.let { tabPreviews?.rows(it) }
        tabList.post {
            if (tabList.getChildAt(0) != column || tabSwitcher.visibility != View.VISIBLE) return@post
            val fromEdge = if (alignToBar) 0 else offset
            var y = if (bottom) (column.height - tabList.height - fromEdge).coerceAtLeast(0) else fromEdge
            // Start near the bar as usual, unless that would hide the page we just left.
            if (alignToBar) {
                val selected = column.getChildAt(entries.indexOfFirst { it.active })
                if (selected != null && (selected.top < y || selected.bottom > y + tabList.height)) {
                    y = selected.top - (tabList.height - selected.height).coerceAtLeast(0) / 2
                }
            }
            tabList.scrollTo(0, y)
        }
    }

    private fun copyUrls() {
        val links = groups.visible(tabs).mapNotNull { tab ->
            if (tab.temporary) return@mapNotNull null
            val url = allowedTabAddress(tab) ?: return@mapNotNull null
            val title = tab.label.lineSequence().first().replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
                .replace("<", "&lt;").replace(">", "&gt;")
            val address = url.replace("<", "%3C").replace(">", "%3E").replace(" ", "%20")
            "- [$title](<$address>)"
        }
        if (links.isEmpty()) return
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(tr("Open tabs"), links.joinToString("\n")))
        toast(tr("Copied URLs"))
    }

    private fun updateTabPreviewSetting() {
        if (TAB_PREVIEWS_AVAILABLE && Ui.prefs(this).getBoolean(TAB_PREVIEWS_PREF, TAB_PREVIEWS_DEFAULT)) {
            if (tabPreviews == null) {
                tabPreviews = createTabPreviews(
                    TabPreviewViews(content, tabList, geckoView, tabSwitcher, cancelTop, cancelBottom),
                    ::allowedTabAddress,
                ) { tab -> if (tab in tabs) select(tab) }
                if (tabSwitcher.visibility == View.VISIBLE) drawTabList(alignToBar = true)
            }
        } else {
            tabPreviews?.close()
            tabPreviews = null
        }
    }

    private fun allowedTabAddress(tab: Tab) = tab.url?.takeIf { !tab.start && tab.blocked == null && policy.allowsPage(it) }

    private fun checkOpeningPicture(tab: Tab, url: String) {
        if (tab.temporary || tabPreviews == null || tab.previewEpoch != SavedPreviews.epoch) return
        val session = tab.session ?: return
        val version = tab.documentVersion
        fun samePage() = tab.session === session && tab.documentVersion == version && !isDestroyed &&
            tab.previewEpoch == SavedPreviews.epoch && tabPreviews != null && searchableAddress(tab) == url
        tab.previewId?.takeIf { tab.restoringPicture == url }?.let { id ->
            tab.previewTaken = true
            SavedPreviews.whenMissing(this, id) {
                if (samePage()) {
                    tab.previewTaken = false
                    captureTabPreview(tab)
                }
            }
        }
        pagePorts.afterLoad(session, url, "preview", current = ::samePage) { answer ->
            if (answer.optBoolean("allowed")) {
                tab.checkedPicture = url
                captureTabPreview(tab)
            } else forgetTabPreview(tab)
            if (tabSwitcher.visibility == View.VISIBLE) drawTabList()
        }
    }

    private fun captureTabPreview(tab: Tab) {
        val previews = tabPreviews ?: return
        val url = allowedTabAddress(tab) ?: return
        val session = tab.session ?: return
        if (tab.temporary || tab != current || paintedTab != tab || !tab.contentPainted || tab.previewTaken || tab.interacted ||
            tab.checkedPicture != url || tab.previewEpoch != SavedPreviews.epoch || !started) return
        val version = tab.documentVersion
        // The first approval can predate the first visible frame, especially in a background tab.
        // Check again after copying, in case a form, autofill or an edit arrived in the meantime.
        previews.capture(tab, url, tab.previewId, confirm = { done ->
            pagePorts.ask(session, "preview", 1_000) { reply ->
                done(reply != null && PagePorts.from(reply, url) && reply.optBoolean("allowed"))
            }
        }) {
            started && !isFinishing && !isDestroyed && tab == current && paintedTab == tab && !tab.interacted &&
                tab.session === session && tab.documentVersion == version && tab.requested == null &&
                tab.previewEpoch == SavedPreviews.epoch && tab.checkedPicture == url && searchableAddress(tab) == url
        }
        tab.previewTaken = true
    }

    private fun forgetTabPreview(tab: Tab) {
        if (paintedTab == tab) paintedTab = null
        tab.checkedPicture = null
        tab.restoringPicture = null
        tabPreviews?.forget(tab)
        SavedPreviews.forget(this, tab.previewId)
    }

    // ---- the new-tab page ---------------------------------------------------------------------

    private fun showStartPage(show: Boolean, jumpToBookmarks: Boolean = false) {
        if (show) pageScroll.reset()
        val tab = current
        if (show) {
            closeFind()
            if (startPage.visibility != View.VISIBLE) frequentUndo = null
            drawStartPage(jumpToBookmarks)
            tab?.start = true
            showAddress("")
        } else if (tab != null) {
            tab.start = false
            tab.backedToStart = false
            restoreVisiblePage(tab)
        }
        startPage.visibility = if (show) View.VISIBLE else View.GONE
        updateYouTubeNotice()
        dailyTimeChanged()
        if (show) noticePage.visibility = View.GONE
        drawLoadProgress()
    }

    /**
     * The new-tab page: bookmarks, then the sites and pages on the list, each most used first;
     * during the first 48 hours, when the list opens instead. A verse stays at the bottom.
     */
    private fun drawStartPage(jumpToBookmarks: Boolean = false) {
        val column = column()
        startList.removeAllViews()
        startList.addView(column)
        if (settings.hasSchedules()) queueScheduleCheck()
        while (startPage.childCount > 1) startPage.removeViewAt(1)
        val tab = current
        if (tab != null) startVerse(tab.passage)?.let { v ->
            if (v != tab.passage) tab.passageScroll = 0
            tab.passage = v
            // Keep the reading position in this tab through list refreshes and tab switches.
            startPage.addView(Ui.VerseScrollView(this, v, ::openHere, tab.passageScroll).apply {
                setOnScrollChangeListener { _, _, y, _, _ -> if (tab.passage == v) tab.passageScroll = y }
                // A persistent thumb can look like part of the separate scrollbar above.
                isScrollbarFadingEnabled = true
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    android.graphics.drawable.ColorDrawable(Ui.LINE), android.graphics.drawable.ColorDrawable(Ui.SAND),
                )).apply { setLayerInset(1, 0, dp(1), 0, 0) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        if (!isOpen()) { drawWaiting(column); return }
        if (waiting) drawWaiting(column)
        if (settings.generalAccessGroup != null) column.addView(small(settings.accessStatus(generalPause, limits = limits)))
        val usage = store.usage()
        val order = StartOrder.of(Ui.prefs(this).getString(StartOrder.PREF, null))
        // Keep the three headings in place even when a section has no entries yet.
        val sections = StartFirst.of(Ui.prefs(this).getString(StartFirst.PREF, null)).order()
        sections.forEachIndexed { i, section ->
            val first = i == 0
            when (section) {
                StartFirst.BOOKMARKS -> drawBookmarks(column, order, usage, first, jumpToBookmarks)
                StartFirst.SITES -> drawChosenSites(column, order, usage, first)
                StartFirst.FREQUENT -> drawFrequent(column, first)
            }
        }
    }

    private fun sectionTitle(label: String, icon: Int) = heading(label).apply {
        Ui.leadingIcon(this@MainActivity, this, icon, Ui.INK)
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    /** Quiet, paired hairlines above each section, including the first one. Keep the
     * dividers inside the text margins even where a press target extends past them. */
    private fun sectionHeading(view: View, first: Boolean, bleed: Int = 0) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, if (first) dp(4) else dp(16), 0, dp(5))
        fun rule(gap: Int, opacity: Float) {
            addView(View(context).apply { setBackgroundColor(Ui.LINE); alpha = opacity },
                LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { setMargins(dp(bleed), dp(gap), 0, 0) })
        }
        rule(0, 1f)
        rule(2, .75f)
        view.minimumHeight = maxOf(view.minimumHeight, dp(40))
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
        rule(0, .65f)
    }

    private fun drawBookmarks(column: LinearLayout, order: StartOrder, usage: Usage, first: Boolean, jumpToBookmarks: Boolean) {
        val shown = order.sort(bookmarks.filter { policy.allowsPage(it.url) }, usage, { Usage.bookmark(it) }, { it.title })
        val bookmarksHeading = sectionHeading(Ui.endOfLine(this, sectionTitle(tr("Bookmarks"), R.drawable.ic_bookmarks), bookmarkButton(tr("Add bookmark"), ::addBookmark),
            maxEndFraction = .52f), first)
        column.addView(bookmarksHeading)
        if (jumpToBookmarks) startList.post { startList.smoothScrollTo(0, bookmarksHeading.top) }
        if (shown.isEmpty()) column.addView(small(tr("No bookmarks yet.")))
        for (b in shown) {
            val remove = { toggleBookmark(b.url, b.title); drawStartPage() }
            val more = listOf(tr("Rename") to { renameBookmark(b) }, tr("Remove bookmark") to remove)
            column.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(twoLines(b.title, b.url, { addressMenu(b.url, current?.temporaryContext, more) }) { openHere(b.url) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                // Rename and Remove alike: the same outline, so removing draws no more notice than renaming.
                addView(Ui.iconButton(this@MainActivity, R.drawable.ic_rename, tr("Rename bookmark {0}", b.title), Ui.PAPER) { renameBookmark(b) },
                    LinearLayout.LayoutParams(dp(48), WRAP_CONTENT).apply { marginStart = dp(6) })
                addView(Ui.iconButton(this@MainActivity, R.drawable.ic_close, tr("Remove bookmark {0}", b.title), Ui.PAPER) { remove() },
                    LinearLayout.LayoutParams(dp(48), WRAP_CONTENT).apply { marginStart = dp(8) })
            }, rowParams(end = false))
        }
    }

    /**
     * The sites and pages on the list. Its heading folds the section to one line (remembered), so
     * Frequent comes soon after it; open, it shows the order and Reorder beside it.
     */
    private fun drawChosenSites(column: LinearLayout, order: StartOrder, usage: Usage, first: Boolean) {
        val title = when {
            waiting -> tr("Open now: the starting list")
            settings.usesStartingSites() && settings.allowUntil.isEmpty() -> tr("Starting sites")
            else -> tr("Sites you chose")
        }
        val folded = Ui.prefs(this).getBoolean(SITES_FOLDED, false)
        val timedPlaces = settings.allowUntil.mapNotNull { (request, end) ->
            val url = request.reviewUrl ?: return@mapNotNull null
            if (ScheduleTime.read()?.let { it < end } != true || !policy.allowsPage(url)) return@mapNotNull null
            val scope = request.note.takeIf { it.isNotEmpty() }?.plus(" · ").orEmpty()
            Triple(request.encode(), request.name, url) to
                (scope + tr("Until ") + Ui.openingTime(this, end.atZone(ScheduleTime.zone).toLocalDateTime()))
        }
        val places = timedPlaces + settings.sites.filterNot { settings.explicitlyBlocks(Request.Site(it)) }.map { e ->
            Triple(Usage.site(e), e.host, "https://${e.host}/") to listOfNotNull(
                tr("and its subdomains").takeIf { e.subdomains }, settings.hours[Settings.show(e)]).joinToString(" · ")
        } + settings.pages.filterNot { settings.explicitlyBlocks(Request.Page(it)) }.map { p ->
            Triple(Usage.page(p), p.host, p.url) to listOfNotNull(tr("only {0}", p.shown), settings.hours[p.url]).joinToString(" · ")
        }
        val count = if (places.size == 1) tr("1 site") else tr("{0} sites", places.size)
        // The heading and the order on the left, tapped to fold or open; Reorder at the end.
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(ROW_BLEED), dp(2), dp(ROW_BLEED), dp(2))
            isClickable = true; isFocusable = true
            background = Ui.rowPress(this@MainActivity)
            // Folded, one line: the title, then how many in grey. The chevron says it opens and closes.
            addView(sectionTitle("", R.drawable.ic_allow).apply {
                typeface = Typeface.DEFAULT
                text = android.text.SpannableStringBuilder().apply {
                    append(title, android.text.style.StyleSpan(Typeface.BOLD), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (folded) append("  $count", android.text.style.ForegroundColorSpan(Ui.GREY), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (folded) setSpan(android.text.style.RelativeSizeSpan(.75f), length - count.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                getDrawable(if (folded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)?.mutate()?.let { icon ->
                    icon.setTint(Ui.GREY)
                    icon.setBounds(0, 0, dp(22), dp(22))
                    setCompoundDrawablesRelative(compoundDrawablesRelative[0], null, icon, null)
                    compoundDrawablePadding = dp(10)
                }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            if (!folded) addView(small(order.label + ".").apply { setPaddingRelative(dp(32), 0, 0, 0) })
            contentDescription = "$title, $count"
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (folded) tr("Folded") else tr("Open")
            setOnClickListener {
                Ui.prefs(this@MainActivity).edit().putBoolean(SITES_FOLDED, !folded).apply()
                drawStartPage()
            }
        }
        val line = if (folded) head else Ui.endOfLine(this, head, bookmarkButton(tr("Reorder"), ::chooseStartOrder).apply {
            Ui.leadingIcon(this@MainActivity, this, R.drawable.ic_reorder, Ui.BLUE)
            compoundDrawablePadding = dp(6)
            contentDescription = tr("Reorder bookmarks and sites, now {0}", order.label.lowercase())
        }, maxEndFraction = .52f)
        column.addView(sectionHeading(line, first, ROW_BLEED), rowParams(end = false))
        if (folded) return
        if (places.isEmpty()) column.addView(small(tr("None yet. Open Settings › Allowlist to ask for a site.")))
        val sortedPlaces = order.sort(places, usage, { it.first.first }, { it.first.second + it.first.third },
            settings.recentAllowed, listKey = { it.first.first.substringAfter(' ') })
        for ((place, note) in sortedPlaces) {
            val (_, name, url) = place
            column.addView(twoLines(name, note, { addressMenu(url, current?.temporaryContext) }) { openHere(url) }, rowParams())
        }
    }

    /**
     * Frequent: up to ten sites you come back to, each opening its most visited page ([Frequent]).
     * Every site visited is counted, and those that open now are shown, as in History: during
     * general access, sites opened then too; with Allowlist only, just the list's.
     */
    private fun drawFrequent(column: LinearLayout, first: Boolean) {
        column.addView(sectionHeading(sectionTitle(tr("Frequent"), R.drawable.ic_frequent), first))
        val prefs = Ui.prefs(this)
        if (!prefs.getBoolean("save-history", false)) {
            column.addView(small(tr("To see sites you visit often, turn on Save browsing history in ⋮ › History.")))
            return
        }
        val items = store.frequent().top(java.time.LocalDate.now().toEpochDay()) { policy.allowsPage(it) }
        val undo = frequentUndo?.takeIf { (host, _) -> items.none { it.host == host } }
        if (items.isEmpty() && undo == null) column.addView(small(tr("The sites you come back to show here.")))
        items.forEachIndexed { i, item ->
            if (undo != null && undo.second == i) column.addView(frequentUndoLine(undo.first))
            val remove = tr("Remove from Frequent") to {
                store.updateFrequent { it.hide(item.host) }
                frequentUndo = item.host to i
                drawStartPage()
            }
            column.addView(twoLines(item.title.ifBlank { item.host }, item.host,
                { addressMenu(item.url, current?.temporaryContext, listOf(remove)) }) { openHere(item.url) }, rowParams())
        }
        if (undo != null && undo.second >= items.size) column.addView(frequentUndoLine(undo.first))
    }

    /** A site just taken off Frequent: (its host, where it was), for Undo until the page opens again. */
    private var frequentUndo: Pair<String, Int>? = null

    /** Where the removed site was: that it's gone, and Undo. */
    private fun frequentUndoLine(host: String) = Ui.endOfLine(this,
        small(tr("{0} won't show here until history is cleared.", host)).apply { setPadding(0, dp(8), 0, dp(8)) },
        bookmarkButton(tr("Undo")) {
            store.updateFrequent { it.unhide(host) }
            frequentUndo = null
            drawStartPage()
        }.apply {
            setCompoundDrawablesRelative(null, null, null, null)
            contentDescription = tr("Undo: show {0} in Frequent again", host)
        },
        maxEndFraction = .4f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    /** Reorder on the new-tab page: one order for bookmarks and the sites chosen, remembered. */
    private fun chooseStartOrder() {
        val now = StartOrder.of(Ui.prefs(this).getString(StartOrder.PREF, null))
        AlertDialog.Builder(this).setTitle(tr("Order bookmarks and sites"))
            .setSingleChoiceItems(StartOrder.entries.map { it.label }.toTypedArray(), now.ordinal) { dialog, which ->
                Ui.prefs(this).edit().putString(StartOrder.PREF, StartOrder.entries[which].pref).apply()
                dialog.dismiss()
                if (startPage.visibility == View.VISIBLE) drawStartPage()
            }.setNegativeButton(tr("Cancel"), null).show()
    }

    /** The first 48 hours: when the list opens, in one sentence, with the reasons it can take longer folded. */
    private fun drawWaiting(column: LinearLayout) {
        val left = Waiting.left(counter?.left ?: Waiting.MILLIS)
        column.addView(heading(if (counter?.afterReset == true) Reminders.RESET_TITLE else tr("The first {0} hours", Waiting.HOURS)))
        if (counter?.afterReset == true) column.addView(body(Reminders.RESET_HELP))
        column.addView(body(
            if (counter?.afterReset == true) tr("Sites you approve can open after the wait. Time left: {0}.", left)
            else if (store.pending() != null) tr("Your list opens in {0}. Until then, only the starting list below opens.", left)
            else tr("Set up the list under ⋮ › Settings. It opens when the first {0} hours are up, in {1}. Until then, only the starting list below opens.", Waiting.HOURS, left)
        ))
        column.addView(small(Reminders.LONGER_SHORT).apply { setPadding(0, dp(10), 0, 0) })
        column.addView(Ui.foldText(this, tr("Why it can take longer"), Reminders.LONGER))
        column.addView(Ui.foldText(this, tr("Why there's a wait"), Reminders.wait(afterReset = counter?.afterReset == true)))
    }

    /**
     * A tab went from [from] to [to]: one more visit for each site, page and bookmark that
     * [to] is on and [from] wasn't (clicking around within a site isn't a new visit).
     */
    private fun countVisit(from: String?, to: String) {
        val keys = mutableListOf<String>()
        fun on(url: String?, test: (String) -> Boolean) = url != null && test(url)
        for (e in settings.sites) {
            val one = Allowlist(listOf(e))
            if (on(to) { one.allows(it) } && !on(from) { one.allows(it) }) keys += Usage.site(e)
        }
        for (p in settings.pages) {
            val one = Pages(listOf(p))
            if (on(to) { one.allows(it) } && !on(from) { one.allows(it) }) keys += Usage.page(p)
        }
        val here = Bookmark.of(to, null)?.url
        val before = from?.let { Bookmark.of(it, null)?.url }
        bookmarks.firstOrNull { it.url == here && here != before }?.let { keys += Usage.bookmark(it) }
        if (keys.isEmpty()) return
        val now = System.currentTimeMillis()
        store.updateUsage { u -> keys.fold(u) { acc, k -> acc.visit(k, now) } }
    }

    // ---- going places -------------------------------------------------------------------------

    /** Address bar: parse, check, then load the rebuilt URL (never the raw text). */
    private fun go(input: String) {
        if (input.isBlank()) { hideKeyboard(); return }
        val search = AddressSearch.from(Ui.prefs(this).getString(AddressSearch.PREF, null))
        val listed = Allowlist.parseAddress(input)?.let { policy.listedNow(it.url) } == true
        openHere(search.destination(input, policy.generalAccessOpen() && !listed))
    }

    private fun stopLoading(tab: Tab) {
        if (tab !== current || !tab.canStop) return
        tab.firstPage = false
        // Before a response, keep the address of the document that is actually visible.
        // With no document yet, keep the cancelled address for an explicit Reload only.
        tab.stoppedUrl = tab.requested?.takeIf { tab.url == null }
        tab.requested = null
        tab.awaitingStart = false
        tab.loadProgress = null
        tab.session?.stop()
        updateBar()
        saveTabs()
    }

    /** Change both the requested site and the layout in this session, preserving its history. */
    private fun applyDesktopDisplay(tab: Tab) {
        if (current !== tab) return
        if (requestedOrientation != tab.rotation.orientation) requestedOrientation = tab.rotation.orientation
        pageScroll.fitDesktop(tab.desktop && tab.gameView)
        if (desktopFrame.fitted) desktopFrame.reset()
    }

    private fun setDesktopMode(tab: Tab, desktop: Boolean) {
        if (tab.desktop == desktop) return
        tab.desktop = desktop
        if (!desktop) {
            tab.gameView = false
            tab.rotation = DesktopRotation.PHONE
        }
        applyDesktopDisplay(tab)
        tab.session?.settings?.apply {
            userAgentMode = if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            viewportMode = if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
        forgetTabPreview(tab)
        if (tab === current && tab.session != null) reload(tab)
    }

    private fun reload(tab: Tab) {
        if (!tab.canReload) return
        tab.session?.let { takeBackVideo(it) }   // from the small window: the page comes back here first
        // Before the first response, Gecko's current document can still be the previous page.
        val requested = tab.requested ?: tab.stoppedUrl
        if (requested != null) load(tab, requested) else tab.session?.reload()
    }

    private fun load(tab: Tab, input: String, replaceHistory: Boolean = false) {
        tab.stoppedUrl = null
        tab.session?.let { takeBackVideo(it) }   // a new address for a tab playing in the small window
        val a = Allowlist.parseAddress(input).let { a -> a?.url?.let { betterAddress(tab, it) }?.let(Allowlist::parseAddress) ?: a }
        when {
            a == null -> block(tab, input, tr("That isn't a web address."))
            !isOpen() -> showStartPage(true)
            !policy.allowsPage(a.url) -> block(tab, shortly(a.url), url = a.url)
            else -> {
                val opening = tab.session == null
                val session = tab.session ?: openSession(tab)
                tab.restoreUrl = null
                // Keep the requested address even in a background tab until Gecko commits it.
                if (tab == current && (opening || tab.url == null)) geckoView.coverUntilFirstPaint(Ui.PAPER)
                tab.requested = a.url
                tab.awaitingStart = true
                tab.loadProgress = LoadBar.REQUESTED
                if (replaceHistory) session.load(GeckoSession.Loader().uri(a.url).flags(GeckoSession.LOAD_FLAGS_REPLACE_HISTORY))
                else session.loadUri(a.url)
                if (tab == current) updateBar()
            }
        }
    }

    /**
     * Show [what] isn't allowed. [url]: the refused address, so the "Ask for" buttons can ask for it.
     * [unsafe]: Safe Browsing stopped it, so there's nothing to ask for; Google's advisory link instead.
     */
    private fun block(
        tab: Tab, what: String, why: String = tr("Not on the list."), url: String? = null, unsafe: Boolean = false,
        retry: Boolean = false,
    ) = runOnUiThread {
        forgetTabPreview(tab)
        tab.firstPage = false
        tab.pendingReader = null
        tab.unsafe = unsafe
        val problem = url?.takeIf { !unsafe }?.let(policy::pageProblem)
        val reason = problem ?: why
        tab.offerRetry = retry && !unsafe && problem == null
        tab.pauseNoticeUntil = url?.takeIf { problem != null }?.let(policy::temporaryBlockEnd)
        if (tab.pauseNoticeUntil != null) queueScheduleCheck()
        val opening = url?.takeIf { !unsafe }?.let(policy::nextOpening)?.let { Ui.nextOpening(this, it) }
        tab.blocked = listOfNotNull(reason.takeIf(String::isNotEmpty), opening, what).joinToString("\n\n")
        if (tab.blockedUrl != url) tab.askNote = ""
        tab.blockedUrl = url
        tab.start = false
        dailyTimeChanged()
        tab.loadProgress = null
        tab.requested = null
        tab.awaitingStart = false
        if (tab == current) {
            historyPicker?.dismiss()
            translation?.dismiss()
            closeProtectedQuestion()
            closeFind()
            drawLoadProgress()
            startPage.visibility = View.GONE
            drawBlockReason(tab)
            noticePage.visibility = View.VISIBLE
            youtubeNotice?.hide()
            drawAsk(tab)
            showAddress(if (why.isEmpty()) "" else url ?: what)
        }
    }

    /** Pick the scope before asking for a PIN. Keep a paused or blocked parent intact
     * when no single matching change would open the address. */
    private fun offerAllow(
        url: String, part: Request.Extra? = null, embedded: Boolean = false, frame: Boolean = false,
        whileCurrent: (() -> Unit) -> Unit,
    ) {
        val saved = store.list() ?: Settings.starter
        val choices = saved.allowChoices(url, policy, part, embedded, frame)
        if (choices.isEmpty()) {
            val address = Allowlist.parseAddress(url, assumeHttps = false) ?: return
            val review = when {
                saved.youtubeFocus && address.isYouTubeShort() -> SettingsActivity.Screen.RULES
                Allowlist(saved.blockedSites + saved.siteBlockUntil.keys).allows(address) ||
                    Pages(saved.blockedPages + saved.blockUntil.keys).restricts(address) -> SettingsActivity.Screen.BLOCK_LIST
                policy.restriction(url) != null -> SettingsActivity.Screen.GROUPS
                else -> null
            }
            if (review == null) {
                toast(if (waiting) tr("Already saved. The initial wait still applies.") else tr("Already allowed under the current rules."))
                return
            }
            AlertDialog.Builder(this).setTitle(review.label)
                .setMessage(tr("Adding this address won’t lift the current restriction. You can review the rule with the PIN."))
                .setPositiveButton(tr("Review with PIN")) { _, _ -> whileCurrent {
                    if (review == SettingsActivity.Screen.RULES) openSettings(review, filesFor = "")
                    else openSettings(review)
                } }
                .setNegativeButton(tr("Cancel"), null).show()
            return
        }
        fun select(index: Int) = whileCurrent { openSettings(SettingsActivity.Screen.ALLOW, choices[index].target) }
        if (choices.size == 1) select(0)
        else AlertDialog.Builder(this).setTitle(tr("Choose what to approve"))
            .setItems(choices.map { it.label + "\n" + if (it.target is Request.Page) it.target.listKey else it.target.name }.toTypedArray()) { _, i -> select(i) }
            .setNegativeButton(tr("Cancel"), null).show()
    }

    private fun allowActionLabel(url: String): String {
        val choices = settings.allowChoices(url, policy)
        val paired = ApprovalCodes(this).enabled
        return when {
            choices.any { it.resume != null && !it.unblock } ->
                if (paired) tr("End pause with PIN or code") else tr("End pause with PIN")
            paired && !waiting && choices.any { it.canSetTimer } -> tr("Allow with PIN or timer code")
            else -> tr("Allow with PIN")
        }
    }

    /** A PIN can make one change now. Asking instead leaves a request for later. */
    private fun drawAsk(tab: Tab) {
        askBox.removeAllViews()
        if (tab.blocked != null && tab.unsafe) {
            // Google's terms: each warning credits Google and links to its advisory (opened here,
            // so the list still decides whether it loads).
            askBox.visibility = View.VISIBLE
            askBox.addView(TextView(this).apply {
                text = "${SafeBrowsing.ATTRIBUTION} ›"
                textSize = 15f; setTextColor(Ui.BLUE); minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(20), 0, 0)
                isFocusable = true
                setOnClickListener { newTab(SafeBrowsing.ADVISORY, temporaryContext = tab.temporaryContext) }
            })
            return
        }
        val url = tab.blockedUrl
        if (tab.blocked != null && tab.offerRetry && url != null) {
            askBox.visibility = View.VISIBLE
            askBox.addView(Ui.button(this, tr("Try again")) {
                if (tab !== current || !tab.offerRetry || tab.blockedUrl != url) return@button
                tab.offerRetry = false
                tab.blocked = null
                tab.blockedUrl = null
                noticePage.visibility = View.GONE
                openHere(url) // Recheck the current list, blocks and hours.
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(20) })
            return
        }
        val host = url?.let { Request.hostOf(it) }
        if (tab.blocked == null || host == null || !isOpen()) { askBox.visibility = View.GONE; return }
        askBox.visibility = View.VISIBLE
        if (!policy.allowsPage(url)) {
            fun stillBlocked() = started && !isFinishing && !isDestroyed && current === tab && tab.blockedUrl == url &&
                tab.blocked != null && !tab.unsafe && !tab.offerRetry && !policy.allowsPage(url)
            askBox.addView(Ui.button(this, allowActionLabel(url)) {
                if (stillBlocked()) offerAllow(url) { run -> if (stillBlocked()) run() }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        }
        if (policy.restriction(url) != null || policy.listedNow(url)) return
        val page = Request.pageOf(url)
        val site = Request.siteOf(url)
        val asked = store.requests()
        askBox.addView(TextView(this).apply {
            text = Ui.menuReference(this@MainActivity,
                tr("Check your requests in ⋮ › Settings › Allowlist › Ask for a site."),
                15f, Ui.GREY)
            textSize = 15f; setTextColor(Ui.GREY); setPadding(0, dp(28), 0, dp(8))
        })
        fun line(label: String, r: Request, what: String, color: Int) {
            val done = r in asked
            askBox.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(Ui.button(this@MainActivity, if (done) tr("Asked ✓") else label) { ask(tab, r) }.apply {
                    background = Ui.rounded(this@MainActivity, Ui.PAPER, stroke = color)
                    setTextColor(color); setTypeface(typeface, Typeface.BOLD)
                    minWidth = dp(124); isEnabled = !done; alpha = if (done) .6f else 1f
                    contentDescription = if (done) tr("{0}: already asked", label) else "$label: $what"
                })
                addView(TextView(this@MainActivity).apply { text = what; textSize = 15f; setTextColor(Ui.INK) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            })
        }
        // Narrowest first. The host has its own button only when the whole site is wider
        // (read.csbible.com within csbible.com); otherwise the host is the site.
        if (page != null) line(tr("Ask for page"), page, tr("Only this page: {0}{1}", page.page.host, page.page.shown), Ui.GREEN)
        if (site != null) {
            line(tr("Ask for host"), host, tr("All of {0} and its subdomains", host.entry.host), Ui.BLUE)
            line(tr("Ask for site"), site, tr("All of {0} and its subdomains", site.entry.host), Ui.BLUE)
        } else line(tr("Ask for site"), host, tr("All of {0} and its subdomains", host.entry.host), Ui.BLUE)
        if (tab.askNote.isNotEmpty()) askBox.addView(TextView(this).apply {
            text = tab.askNote; textSize = 15f; setTextColor(Ui.INK); setPadding(0, dp(10), 0, 0)
        })
    }

    private fun ask(tab: Tab, r: Request) {
        val target = tab.blockedUrl ?: return
        fun prompt(title: String) {
            if (isFinishing || isDestroyed || current !== tab || tab.blockedUrl != target) return
            RequestForm.show(this, store, r, title) { issue ->
                tab.askNote = issue ?: tr("Requested {0}. See Allowlist › Ask for a site.", r.name)
                if (tab == current) drawAsk(tab)
            }
        }
        val session = tab.session
        if (session == null) prompt("")
        else pagePorts.ask(session, "linkTitle", 450, target) { prompt(it?.optString("title").orEmpty()) }
    }

    /** An address as "host/path", for the "Not on the list" notice. */
    private fun shortly(url: String): String {
        val a = Allowlist.parseAddress(url, assumeHttps = false) ?: return url
        val path = a.rest.substringBefore('?').substringBefore('#').trimEnd('/')
        return (a.host + path).let { if (it.length > 120) it.take(119) + "…" else it }
    }

    private fun drawBlockReason(tab: Tab) {
        tab.blocked?.let { notice.text = if (tab.unsafe) Ui.menuReference(this, it, 18f) else it }
    }

    private fun showNotice(text: String) {
        if (::pageScroll.isInitialized) pageScroll.reset()
        notice.text = text
        watchHere.visibility = View.GONE
        askBox.visibility = View.GONE
        noticePage.visibility = View.VISIBLE
    }

    /** Links opened from other apps (when this is the phone's browser). */
    private fun linkFrom(i: Intent?): String? = when (i?.action) {
        Intent.ACTION_VIEW -> i.dataString
        Intent.ACTION_MAIN -> i.getStringExtra(EXTRA_WEB_LINK)
        else -> null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Android may deliver the original launch intent again when rebuilding the task.
        // An already-opened link is now a tab; a link still waiting for startup can be delivered.
        outState.putBoolean("launch-link-handled", ::webDownloads.isInitialized && linkFrom(intent) != pendingLink)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!::webDownloads.isInitialized) { setIntent(intent); return }
        linkFrom(intent)?.let(::openRegularLink)
    }

    /**
     * Back, in order: close the tab list; clear a "Not on the list" notice (the page underneath is
     * still there); leave a new-tab page opened over a page; go back a page; from a tab's first
     * page, show the new-tab page, where Forward returns to the page. Back never closes a tab.
     * False: nowhere left to go in this tab ([leave]). [system]: the phone's Back, not the menu's.
     */
    private fun back(system: Boolean = true): Boolean {
        val tab = current ?: return false
        // Playing in the small window: the phone's Back leaves the browser and lets it play; the
        // menu's Back brings the page back here first, then goes back.
        if (isLent(tab)) if (system) return false else tab.session?.let { takeBackVideo(it) }
        when {
            // The phone's Back while typing in the bar: stop typing, put the address back.
            system && address.hasFocus() -> hideKeyboard()
            findBar != null -> backToTabSearch?.invoke() ?: closeFind()
            tabSwitcher.visibility == View.VISIBLE && reorderingTabs -> setTabReordering(false)
            tabSwitcher.visibility == View.VISIBLE -> showTabList(false)
            tab.blocked != null && tab.url != null -> {
                tab.blocked = null
                noticePage.visibility = View.GONE
                // Under a refused redirect is the empty reply that redirected: back past it.
                if (tab.underIsReply && tab.canGoBack) tab.session?.goBack() else restoreVisiblePage(tab)
                updateBar()
            }
            tab.start && tab.url != null && !tab.backedToStart -> { showStartPage(false); updateBar() }
            !tab.start && tab.canGoBack -> tab.session?.goBack()
            !tab.start -> {
                // A dismissed refusal on an empty tab has no Forward entry. Keep a scheduled
                // page's address, though, so it can reopen when its hours return.
                if (tab.blocked != null && savedAddress(tab) == null) {
                    tab.blocked = null
                    tab.blockedUrl = null
                    tab.unsafe = false
                    tab.askNote = ""
                }
                tab.stoppedUrl = null
                showStartPage(true)
                tab.backedToStart = tab.url != null
                updateBar()
            }
            else -> return false
        }
        return true
    }

    /** Use Gecko's indices so a jump keeps the rest of the Forward path and the page's position. */
    private fun showTabHistory(tab: Tab, forward: Boolean) {
        val session = tab.session ?: return
        val history = tab.history ?: return
        if (tab.blocked != null || !isOpen()) return
        val entries = history.choices(forward, tab.start, policy)
        if (entries.isEmpty()) return
        if (address.hasFocus()) hideKeyboard()
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (forward) tr("Later pages") else tr("Earlier pages"))
            .setNegativeButton(tr("Cancel"), null).create()
        fun available(row: TabHistory.Entry) = tab === current && tab.session === session &&
            tab.blocked == null && isOpen() && tab.history?.current == history.current &&
            tab.history?.canJump(row, policy) == true
        val list = column().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        for (row in entries) {
            val addressLabel = AddressText.tabPreview(row.page.url)
            val title = row.page.title
            list.addView(twoLines(title.ifBlank { addressLabel }, if (title.isBlank()) "" else addressLabel) {
                dialog.dismiss()
                if (!available(row)) return@twoLines
                showTabList(false)
                closeFind()
                if (isLent(tab)) takeBackVideo(session)
                if (tab.start) { showStartPage(false); updateBar() }
                if (row.index != history.current) {
                    // The engine can enable Forward before its updated list arrives. Use the
                    // chosen index in that interval. The next engine snapshot supersedes it.
                    tab.history = tab.history?.at(row)
                    session.gotoHistoryIndex(row.index)
                }
            }, rowParams(end = false))
        }
        dialog.setView(ScrollView(this).apply { addView(list) })
        historyPicker = dialog
        checkHistoryPicker = { if (entries.any { !available(it) }) dialog.dismiss() }
        dialog.setOnDismissListener { historyPicker = null; checkHistoryPicker = null }
        dialog.show()
    }

    /** Whether Back has somewhere to go within this tab. */
    private fun canBack(tab: Tab?) = tab != null && ((tab.blocked != null && tab.url != null) ||
        (tab.start && tab.url != null && !tab.backedToStart) || !tab.start)

    /**
     * The phone's Back with nowhere left to go: out of the browser, as Home does. Tabs stay open
     * with their back and forward history, and music set to keep playing keeps playing.
     */
    private fun leave() { moveTaskToBack(true) }

    // ---- full-screen video, in a window of its own --------------------------------------------

    /** The tab's page is in the video window ([FullScreenVideo]): full screen, or the small window. */
    private fun isLent(tab: Tab?) = tab?.session != null && FullScreenVideo.lent?.session === tab.session

    /**
     * A page's full screen (its video's full-screen button): the page moves to a window of its own
     * with the whole screen ([VideoActivity]), opened over the browser without an animation. That
     * window, not the browser, becomes the picture-in-picture window, so the browser stays in recent
     * apps and its other tabs can be used while the video plays. One page at a time: another tab's
     * video in the small window stops there. Behind the video the browser is black, so the screen
     * turning back afterwards shows black at its edges rather than the page color.
     */
    private fun lendToVideoWindow(tab: Tab) {
        val session = tab.session ?: return
        if (FullScreenVideo.lent?.session === session) return
        FullScreenVideo.lent?.let { other ->
            other.media()?.pause()
            takeBackVideo(other.session, select = false)
        }
        if (address.hasFocus()) hideKeyboard()
        closeFind()
        blackBehind(true)
        // It runs on while it moves between windows; the video window decides from then on.
        FullScreenVideo.keepActive(session, true)
        FullScreenVideo.lent = FullScreenVideo.Lent(
            session, tab.temporary, videoFill, fullScreenVideoSize?.takeIf { it.first === session }?.second, tab.playing,
            fitted = tab.gameView, rotation = tab.rotation,
            media = { tab.media },
            visibilityChanged = ::dailyTimeChanged,
            handOver = { if (geckoView.session === session) geckoView.releaseSession(); showVideoAway() },
            returned = { shown -> broughtBack(session, shown) },
        )
        fullScreenVideoSize = null
        videoFill.refresh()
        drawLoadProgress()
        // The page gets the whole screen here first, as it always did, and then its window opens at
        // that same size: the page never sees its size jump as it moves (YouTube leaves full screen
        // when it does).
        wholeScreen(true)
        val open = Runnable {
            openVideoWindow = null
            if (FullScreenVideo.lent?.session !== session || isFinishing) return@Runnable
            startActivity(Intent(this, VideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        openVideoWindow = open
        whenWholeScreen(open)
    }

    /**
     * The page's whole screen, here, for the moment before it moves to the video window: Android's
     * bars and the address bar go, as they did for full screen before the video had a window of its
     * own. Put back once the video window covers the browser ([onStop]) or the page is back.
     */
    private fun wholeScreen(on: Boolean) {
        if (wholeScreenOn == on) return pageScroll.reset(current?.scrollY ?: 0)
        wholeScreenOn = on
        updateYouTubeNotice()
        hideSystemBars(on)
        if (Build.VERSION.SDK_INT in 28..34) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (on && videoFill.on) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        barArea.visibility = if (on) View.GONE else View.VISIBLE
        pageScroll.reset(current?.scrollY ?: 0)
        root.requestApplyInsets()
    }

    /** Quiet Shorts stay in their tab. Only real fullscreen lends the session to VideoActivity. */
    private fun hideSystemBars(on: Boolean) {
        if (on == systemBarsHidden) return
        systemBarsHidden = on
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = if (Build.VERSION.SDK_INT >= 31 && (!on || wholeScreenOn)) WindowInsetsController.BEHAVIOR_DEFAULT
                else WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") window.decorView.run {
            if (on) {
                barsBefore = systemUiVisibility
                systemUiVisibility = barsBefore or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else systemUiVisibility = barsBefore
        }
        root.requestApplyInsets()
    }

    /** [then], once the page is laid out over the whole screen here (Android's bars gone), or after [WHOLE_SCREEN_WAIT]. */
    private fun whenWholeScreen(then: Runnable) {
        val since = SystemClock.uptimeMillis()
        val check = object : Runnable {
            override fun run() {
                if (openVideoWindow !== then) return
                val barsGone = Build.VERSION.SDK_INT >= 30 && root.rootWindowInsets?.let {
                    !it.isVisible(WindowInsets.Type.statusBars()) && !it.isVisible(WindowInsets.Type.navigationBars())
                } == true
                val settled = barsGone && !root.isLayoutRequested && !geckoView.isLayoutRequested
                // A little longer for the page to take its new size before it moves.
                if (settled) root.postDelayed(then, PAGE_RESIZED)
                else if (SystemClock.uptimeMillis() - since > WHOLE_SCREEN_WAIT) then.run()
                else root.postDelayed(this, 16)
            }
        }
        root.post(check)
    }

    /**
     * The page comes back from the video window and out of full screen: it left full screen there
     * (Back, or its own button), its tab was chosen here, or it has to close. With [select], a page
     * that was being watched full screen comes back to its tab, shown here as it was.
     */
    private fun takeBackVideo(session: GeckoSession, select: Boolean = true) {
        if (FullScreenVideo.lent?.session !== session) return
        val shown = FullScreenVideo.lent?.window()?.giveBack() == true
        broughtBack(session, shown && select)
    }

    /** The page is back from the video window ([shown]: it was in front, full screen): here again. */
    private fun broughtBack(session: GeckoSession, shown: Boolean) {
        openVideoWindow?.let(root::removeCallbacks)
        openVideoWindow = null
        wholeScreen(false)
        val lent = FullScreenVideo.lent?.takeIf { it.session === session }
        val turned = lent?.turned == true
        if (lent != null) FullScreenVideo.lent = null
        if (session.isOpen) runCatching { session.exitFullScreen() }   // unless it already has
        val tab = tabs.firstOrNull { it.session === session }
        if (tab != null && shown && tab != current) select(tab)
        else if (tab != null && tab == current) {
            if (geckoView.session == null && session.isOpen) geckoView.setSession(session)
            videoAwayTap(null)
            noticePage.visibility = if (tab.blocked != null) View.VISIBLE else View.GONE
            drawBlockReason(tab)
            drawAsk(tab)
        }
        // Kept running on its way here; now as any page: hidden if it's off screen (the small window's
        // ✕, or another tab shown), on screen once the browser is.
        if (session.isOpen) {
            FullScreenVideo.keepActive(session, false)
            if (!shown && (!started || tab != current)) session.setActive(false)
        }
        root.removeCallbacks(paperBehind)
        // Turned sideways for the video: black until the screen has turned back.
        if (turned) { windowBlack(true); root.postDelayed(paperBehind, AFTER_TURN) } else blackBehind(false)
        drawLoadProgress()
        updateBar()
    }

    /** The shown tab's page is in the video window: a note here, and a tap brings it back to the tab. */
    private fun showVideoAway(inUse: Boolean = false) {
        // In use meanwhile (the video in the small window): the page color, not black.
        if (inUse && FullScreenVideo.lent != null) windowBlack(false)
        if (!isLent(current)) return
        startPage.visibility = View.GONE
        showNotice(tr("Playing in the small window."))
        videoAwayTap { current?.takeIf(::isLent)?.session?.let { takeBackVideo(it) } }
    }

    /**
     * Its button, and the rest of the note too (a scroll view doesn't pass taps on to a click
     * listener of its own), take the tap that brings the video back.
     */
    private fun videoAwayTap(then: (() -> Unit)?) {
        val text = noticePage.getChildAt(0) ?: return
        if (then == null) {
            text.setOnClickListener(null); text.isClickable = false
            watchHere.setOnClickListener(null); watchHere.visibility = View.GONE
        } else {
            text.setOnClickListener { then() }
            watchHere.setOnClickListener { then() }; watchHere.visibility = View.VISIBLE
        }
    }

    /**
     * The page in the video window says its video's picture size, and from the page script the black
     * bars it carries ([bars]; null: not said, as from the engine): the window takes that shape.
     * False if it isn't there.
     */
    private fun lentVideoShape(session: GeckoSession, size: Pair<Int, Int>, bars: Double? = null): Boolean {
        val lent = FullScreenVideo.lent?.takeIf { it.session === session } ?: return false
        lent.size = size
        if (bars != null) lent.bars = VideoWindow.cut(bars)
        lent.window()?.videoShape(size, lent.bars)
        return true
    }

    /**
     * Black behind the page while its video is in its own window, the engine's empty areas too: as
     * the screen turns back afterwards, its edges show black rather than the page color. Leaving a
     * video the screen was turned for, the page color comes back once the screen has turned back
     * ([onConfigurationChanged]), or after [AFTER_TURN] if it doesn't turn.
     */
    private fun blackBehind(on: Boolean) {
        if (black == on) return
        black = on
        val color = if (on) android.graphics.Color.BLACK else Ui.PAPER
        windowBlack(on)
        if (on) geckoView.session?.takeIf { it.isOpen }?.compositorController?.let {
            clearColorBefore = it.clearColor
            it.clearColor = color
            blackSession = geckoView.session
        } else {
            blackSession?.takeIf { it.isOpen }?.compositorController?.clearColor = clearColorBefore
            blackSession = null
        }
    }
    private var black = false
    private var blackSession: GeckoSession? = null

    /** The browser's own window black (behind the video) or the page color (the browser in use). */
    private fun windowBlack(on: Boolean) {
        val color = if (on) android.graphics.Color.BLACK else Ui.PAPER
        root.setBackgroundColor(color)
        window.decorView.setBackgroundColor(color)
    }
    private var clearColorBefore = android.graphics.Color.WHITE
    private val paperBehind = Runnable { if (FullScreenVideo.lent == null) blackBehind(false) }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::tabSwitcher.isInitialized && tabSwitcher.visibility == View.VISIBLE) {
            tabPreviews?.cancelGesture()
            tabSwitcher.post { if (tabSwitcher.isShown) drawTabTools() }
        }
        if (::webDownloads.isInitialized && FullScreenVideo.lent == null && black) {
            root.removeCallbacks(paperBehind)
            root.postDelayed(paperBehind, AFTER_TURN)
        }
    }

    /** Takes the shown page off the screen; a page in the video window stays there. */
    private fun releaseShownSession() {
        videoAwayTap(null)
        geckoView.releaseSession()
    }

    private fun playing(tab: Tab, on: Boolean) {
        if (tab.playing == on) return
        tab.playing = on
        if (!on && loadedTabs.overLimit) root.post {
            if (!isDestroyed) trimLoadedTabs(LoadedTabs.LIMIT)
        }
        dailyTimeChanged()
        FullScreenVideo.lent?.takeIf { it.session === tab.session }?.let {
            it.playing = on
            it.window()?.playingChanged()
        }
    }

    /** Forward: back to the page under a new-tab page, else forward a page. */
    private fun forward(): Boolean {
        val tab = current ?: return false
        tab.session?.let { takeBackVideo(it) }
        when {
            tab.start && tab.url != null -> { showStartPage(false); updateBar() }
            tab.blocked == null && tab.canGoForward -> tab.session?.goForward()
            else -> return false
        }
        return true
    }

    private fun canForward(tab: Tab?) = tab != null && ((tab.start && tab.url != null) || (tab.blocked == null && tab.canGoForward))

    // Keyboards and mice: the Forward and Refresh keys (Back already comes through the system).
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_FORWARD -> forward() || super.onKeyDown(keyCode, event)
        KeyEvent.KEYCODE_REFRESH -> { current?.let(::reload); true }
        else -> super.onKeyDown(keyCode, event)
    }

    @Deprecated("Used only below Android 13; newer versions use the callback above.")
    // Android 13+ already registers OnBackInvokedDispatcher in onCreate. This
    // override is retained for Android 8–12; lint does not recognise that split.
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!back()) leave()
    }

    // ---- small pieces -------------------------------------------------------------------------

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(32))
    }

    private fun heading(t: String) = TextView(this).apply {
        text = t; textSize = 20f; setTextColor(Ui.INK); setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun small(t: String) = TextView(this).apply { text = t; textSize = 15f; setTextColor(Ui.GREY) }

    private fun body(t: String) = TextView(this).apply {
        text = Ui.menuReference(this@MainActivity, t, 17f)
        textSize = 17f; setTextColor(Ui.INK); setLineSpacing(0f, 1.15f)
    }

    /**
     * A row that opens something: its name, and a grey line under it. A press shows as a rounded
     * wash reaching [ROW_BLEED] past the text on each side (add it with [rowParams] so the text
     * stays in line). [onLongClick]: what holding it offers ([addressMenu]).
     */
    private fun twoLines(top: String, bottom: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)          // a touch target even with one line
        setPadding(dp(ROW_BLEED), dp(8), dp(ROW_BLEED), dp(8))
        isClickable = true
        isFocusable = true
        background = Ui.rowPress(this@MainActivity)
        setOnClickListener { onClick() }
        if (onLongClick != null) {
            setOnLongClickListener { onLongClick(); true }
            // A screen reader says what holding it does.
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, tr("More options")))
                }
            }
        }
        addView(TextView(this@MainActivity).apply {
            text = top; textSize = 17f; setTextColor(Ui.INK); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        if (bottom.isNotEmpty()) addView(TextView(this@MainActivity).apply {
            text = bottom; textSize = 13f; setTextColor(Ui.GREY); maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        })
    }

    /** A [twoLines] row in a column: its press wash reaches into the column's margins, its text in line. */
    private fun rowParams(start: Boolean = true, end: Boolean = true) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        if (start) marginStart = -dp(ROW_BLEED)
        if (end) marginEnd = -dp(ROW_BLEED)
    }

    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun hideKeyboard() {
        root.requestFocus()
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun isDebug() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    override fun onStart() {
        super.onStart()
        tabPreviews?.resume()
        if (runtime != null && TAB_PREVIEWS_AVAILABLE) SavedPreviews.prune(this)
        started = true
        dailyTimeChanged()
    }

    override fun onStop() {
        closeProtectedQuestion()
        translation?.dismiss()
        translation = null
        super.onStop()
        started = false
        scheduleTimer.removeCallbacks(travelCheck)
        scheduleTimer.removeCallbacks(retryTime)
        zoneFinder.cancel()
        tabPreviews?.hide()
        if (!::webDownloads.isInitialized) return
        if (limits != null) updateDailyTime(flush = true)
        if (settings.hasSchedules()) BrowserClock.remember(this)
        // The video window covers the browser now: it's as usual underneath, for when it's back.
        pageScroll.shortPlaying(false)
        if (FullScreenVideo.lent?.window() != null) wholeScreen(false)
        recentlyClosedDialog?.dismiss()
        historyPicker?.dismiss()
        tabDrag.cancel()
        saveTabs()
        reader?.onStop()
        webDownloads.dismiss()
        pageOutput.cancel()
        if (tabSearch != null) {
            tabSearch?.dismiss()
            tabSearch = null
            closeFind()
        }
    }

    // UI_HIDDEN and BACKGROUND are ordinary app switches. Older devices can also signal
    // actual memory pressure, when even the small preview cache should be released early.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
            level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW until ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            tabPreviews?.clear()
            trimLoadedTabs(LoadedTabs.LOW_MEMORY)
        }
    }

    override fun onDestroy() {
        if (!::webDownloads.isInitialized) { super.onDestroy(); return }
        browsers.remove(this)
        webDownloads.destroy()
        limits?.let { clock ->
            limits = null
            scheduleTimer.removeCallbacks(dailyTick)
            ScheduleTime.now()?.let { clock.update(emptyList(), SystemClock.elapsedRealtime(), it) }
            saveDailyTime(clock)
        }
        scheduleTimer.removeCallbacks(scheduleTick)
        recentTabTimer.removeCallbacks(expireRecentTabs)
        tabPreviews?.close()
        tabPreviews = null
        scheduleTimer.removeCallbacks(retryTime)
        if (settings.hasSchedules()) unregisterReceiver(clockChanges)
        if (isFinishing) recentTabs.endSession()
        reader?.dismiss()
        // This activity is about to close all its engine sessions, including any paused player.
        if (!isChangingConfigurations || tabs.any { it.media != null && it.media === MediaService.gecko }) MediaService.clear(this)
        FullScreenVideo.lent?.let { takeBackVideo(it.session, select = false) }
        closeFind()
        geckoView.releaseSession()
        tabs.forEach { it.session?.close() }
        tabs.firstNotNullOfOrNull { it.temporaryContext }?.let { runtime?.storageController?.clearDataForSessionContext(it) }
        loadBar.hide()
        super.onDestroy()
    }

    companion object {
        // Browser and Settings run on the same main thread. A weak key cannot keep a
        // finished activity alive, and each visible window gets the same change.
        private val browsers = java.util.WeakHashMap<MainActivity, Unit>()
        internal fun settingsSaved() {
            browsers.keys.toList().forEach { it.recheckSavedRules() }
        }

        private const val EXTRA_WEB_LINK = "allowlist.webLink"
        private const val AFTER_TURN = 700L   // ms: a screen turning takes about half a second
        private const val WHOLE_SCREEN_WAIT = 600L   // ms at most for the page's whole screen before its window opens
        private const val PAGE_RESIZED = 150L   // ms for the page to take its new size
        private const val OPENED_BEHIND_MS = 6_000   // ms for "Opened in a new tab · Switch to it"
        // Settings › Browser › Privacy, read as each page opens: both on unless switched off.
        const val SKIP_REDIRECTS = "skip-redirects"
        const val REMOVE_TRACKING = "remove-tracking"
        const val DESKTOP_ENABLED = "desktop-enabled"

        // Use one task identity even when a link, a media notification, or an engine restart
        // opens the browser first. A later tap on the launcher can then resume the top screen.
        fun launcherIntent(context: Context): Intent =
            Intent.makeMainActivity(ComponentName(context, MainActivity::class.java))

        fun webLinkIntent(context: Context, uri: Uri): Intent = launcherIntent(context)
            .putExtra(EXTRA_WEB_LINK, uri.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private const val TAG = "AllowlistBrowser"
        private const val GUARD_ID = "guard@allowlist-browser.local"
        private const val GUARD_LOCATION = "resource://android/assets/guard/"
        private const val PICK_FILE = 7
        private const val OPEN_SETTINGS = 8
        private var shared: GeckoRuntime? = null
        private const val ADDRESS_SP = 16f       // the address bar's usual text size
        private const val ADDRESS_MIN_SP = 13f   // the smallest it shrinks to before shortening
        private const val ROW_BLEED = 8          // dp a row's press wash reaches past its text
        /** The new-tab page's "Sites you chose" folded to its heading (not behind the PIN). */
        private const val SITES_FOLDED = "start-sites-folded"

        /** The engine, once the browser has started it (Settings clears site data with it). */
        fun engine(): GeckoRuntime? = shared

        /** Safe Browsing can be offered: this build has the makers' own Google key. */
        val safeBrowsingAvailable get() = SafeBrowsing.validKey(BuildConfig.SAFE_BROWSING_KEY)

        /** Whether Safe Browsing is on with general access set or not ([generalAccess]): that mode's switch, else its default. */
        fun safeBrowsingOn(c: Context, generalAccess: Boolean): Boolean =
            safeBrowsingAvailable && SafeBrowsing.on(safeBrowsingSaved(c, generalAccess), generalAccess)

        /** The choice saved for one mode's switch (see [SafeBrowsing.saved]); null if it was never used. */
        fun safeBrowsingSaved(c: Context, generalAccess: Boolean): Boolean? {
            val prefs = Ui.prefs(c)
            return SafeBrowsing.saved({ if (prefs.contains(it)) prefs.getBoolean(it, false) else null }, generalAccess)
        }

        /**
         * Google's v5 provider only, in local-list mode, with our key in place of the engine's
         * built-in one, and no data sharing. The engine's other Google providers (legacy and v4)
         * are left out. v4 and v5 serve the same lists, and the engine assigns each list to v5
         * whenever v5 is enabled (SafeBrowsing.sys.mjs).
         */
        private fun safeBrowsingProvider(): ContentBlocking.SafeBrowsingProvider {
            val google = ContentBlocking.GOOGLE_SAFE_BROWSING_V5_PROVIDER
            val key = BuildConfig.SAFE_BROWSING_KEY
            fun keyed(url: String?) = url?.let { SafeBrowsing.withKey(it, key) }
            return ContentBlocking.SafeBrowsingProvider.from(google)
                .apply { keyed(google.updateUrl)?.let(::updateUrl) }
                .apply { keyed(google.getHashUrl)?.let(::getHashUrl) }
                .apply { keyed(google.dataSharingUrl)?.let(::dataSharingUrl) }
                .dataSharingEnabled(false)
                .enabled(true)
                .build()
        }

        /** One engine per app process (GeckoView allows only one). */
        fun runtime(a: Activity, configPath: String?, safeBrowsing: Boolean): GeckoRuntime = shared ?: GeckoRuntime.create(
            a.applicationContext,
            GeckoRuntimeSettings.Builder()
                .apply { if (configPath != null) configFilePath(configPath) }
                .apply {
                    val dns = SecureDns.from(Ui.prefs(a).getString(SecureDns.KEY, null))
                    if (dns != SecureDns.SYSTEM) {
                        trustedRecursiveResolverUri(dns.uri)
                        trustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_ONLY)
                    } else trustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_DISABLED)
                }
                // https only: plain http pages are upgraded or refused
                .allowInsecureConnections(GeckoRuntimeSettings.HTTPS_ONLY)
                // Safe Browsing (Google) only if the user turned it on (see SafeBrowsing). The list
                // still decides what opens; this can only stop a page.
                .contentBlocking(
                    ContentBlocking.Settings.Builder()
                        .safeBrowsing(if (!safeBrowsing) ContentBlocking.SafeBrowsing.NONE else
                            ContentBlocking.SafeBrowsing.MALWARE or ContentBlocking.SafeBrowsing.UNWANTED or
                                ContentBlocking.SafeBrowsing.HARMFUL or ContentBlocking.SafeBrowsing.PHISHING)
                        .apply { if (safeBrowsing) safeBrowsingProviders(safeBrowsingProvider()) }
                        .safeBrowsingRealTimeEnabled(false)
                        .antiTracking(ContentBlocking.AntiTracking.STRICT)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                        .build()
                        // Real-time lookups stay off, so the global cache that serves them does too.
                        .apply { setSafeBrowsingGlobalCacheEnabled(false) }
                )
                .aboutConfigEnabled(false)
                .remoteDebuggingEnabled(a.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
                .consoleOutput(a.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
                .build()
        ).also { shared = it }
    }
}
