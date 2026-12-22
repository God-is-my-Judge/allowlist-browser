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

    /** One tab: its engine session and what the screen shows for it. */
    private inner class Tab(val temporaryContext: String? = null) {
        val temporary get() = temporaryContext != null
        val privateReports = PageReports()
        var session: GeckoSession? = null
        var media: org.mozilla.geckoview.MediaSession? = null
        var playing = false               // its page's player is playing (whatever Settings › Music says)
        var url: String? = null
        var title: String = ""
        var loadProgress: Int? = null
        var requested: String? = null     // a load asked for here: its address, shown until the page's own arrives
        var restoreUrl: String? = null     // renderer lost while this page was hidden
        val recovery = TabRecovery()
        var offerRetry = false            // the notice offers a manual retry after repeated renderer failures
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
        var restored = false              // reopened at startup: its first page isn't a new visit
        var countedUrl: String? = null    // the page last counted for Frequent: a reload or title change isn't another visit
        var reopened: Pair<String, Long>? = null   // the cleaner address last opened instead, and when (betterAddress)
        var lastViewed: Long? = null
        var opener: Tab? = null
        var documentVersion = 0

        val label: String get() = when {
            start -> if (url != null && !backedToStart) "Bookmarks" else "New tab"
            blocked != null -> blockedUrl?.let(::shortly) ?: "Blocked page"
            requested != null || stoppedUrl != null -> shortly(requested ?: stoppedUrl.orEmpty())
            title.isNotBlank() -> title
            else -> url?.let { Allowlist.parseAddress(it, assumeHttps = false)?.host } ?: "New tab"
        }
    }

    private lateinit var store: Store
    private lateinit var settings: Settings
    private lateinit var policy: Policy
    private var generalPause: GeneralAccessPause = GeneralAccessPause.None

    private lateinit var root: LinearLayout
    private lateinit var tabsButton: Button
    private lateinit var address: AddressField
    private var knownAddresses: List<String>? = null   // what the bar completes to, while it has the keyboard
    private var barAddress = ""                    // the address the bar stands for; shown whole while editing
    private lateinit var geckoView: GeckoView
    private lateinit var notice: TextView          // "Not on the list", drawn natively, not as a web page
    private lateinit var noticePage: ScrollView    // the notice, with the "Ask for" buttons under it
    private lateinit var askBox: LinearLayout
    private lateinit var watchHere: Button          // on the note while the tab's video is in the small window
    private lateinit var startPage: LinearLayout   // the new-tab page: lists, and a verse kept at the bottom
    private lateinit var startList: ScrollView
    private lateinit var bar: TabSwipeBar<Tab>
    private lateinit var barArea: LinearLayout
    private lateinit var pageLoad: ProgressBar
    private lateinit var loadBar: LoadBar
    private var refreshNavigation: (() -> Unit)? = null
    private var findBar: FindBar? = null
    private var tabSearch: TabSearch? = null
    private var historyPicker: AlertDialog? = null
    private var checkHistoryPicker: (() -> Unit)? = null
    private var backToTabSearch: (() -> Unit)? = null
    private var reader: ReaderView? = null
    private val pagePorts = PagePorts()
    private val oledBackgrounds by lazy { OledBackgrounds(this) }
    private val cookieNotices by lazy { CookieNotices(this) }
    private val videoFill by lazy { VideoFill(this) { session, w, h, bars -> if (session != null) lentVideoShape(session, w to h, bars) } }
    private val videoQuality by lazy { VideoQuality(this) }
    private val pageSelection by lazy { PageSelection(this) { copyLink(it, clean = true) } }
    private var guardExtension: WebExtension? = null
    private lateinit var webDownloads: BrowserDownloads
    private lateinit var content: FrameLayout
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
    private var barsBefore = 0                     // Android 8 to 10: the bar flags to put back after that
    private var openVideoWindow: Runnable? = null  // the video window, opening once the page has its whole screen here
    private var started = false                    // between onStart and onStop
    private var tabRows = emptyList<TabListEntry>()

    private data class TabListEntry(val tab: Tab, val label: String, val address: String, val active: Boolean)

    private var runtime: GeckoRuntime? = null
    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null
    private var bookmarks = listOf<Bookmark>()
    private var filePrompt: Pair<PromptDelegate.FilePrompt, GeckoResult<PromptResponse>>? = null
    private var pendingLink: String? = null        // a link from another app, opened once the guard is ready
    private var counter: Waiting.Counter? = null   // the first 48 hours, while they run
    private var waiting = false                    // the first 48 hours: only the built-in starting list opens
    private val timer = Handler(Looper.getMainLooper())
    private val scheduleTimer = Handler(Looper.getMainLooper())
    private var scheduleQueued = false
    private val scheduleTick = Runnable { checkOpenTabs() }
    private val clockChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // The schedule reads the time zone when it's made: after travel, make it again, then
            // check the open tabs and say again when the refused ones open.
            // "time-zone": Intent.EXTRA_TIMEZONE, named in the SDK from Android 11 and sent before it too.
            val zone = intent.getStringExtra("time-zone")?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() }
            policy = if (zone != null) settings.policy(generalPause, zone) else settings.policy(generalPause)
            for (tab in tabs) tab.blockedUrl?.takeIf { tab.blocked != null && !tab.unsafe && policy.pageProblem(it) != null }
                ?.let { block(tab, shortly(it), url = it) }
            checkOpenTabs()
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

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.useTheme(this)
        builtPalette = Ui.palette
        super.onCreate(savedInstanceState)
        val policyRestart = RestartActivity.consumeMarker(this)
        warm = policyRestart || shared != null
        store = Store(filesDir)
        recentTabs = RecentTabs.forBrowser(store)
        Ui.initializeAddressBar(this, store.isFreshInstall())
        try {
            InstallReceipt.initialize(this, store, waitingClock())
        } catch (e: Exception) {
            android.util.Log.e("AllowlistBrowser", "Could not verify this installation", e)
            AlertDialog.Builder(this).setTitle("Setup check unavailable")
                .setMessage("Android couldn’t verify this installation. Try again to open the browser.")
                .setPositiveButton("Try again") { _, _ -> recreate() }
                .setNegativeButton("Close") { _, _ -> finish() }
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
        policy = settings.policy(generalPause)
        bookmarks = store.bookmarks()
        webDownloads = BrowserDownloads(this, store, ::downloadAllowed)
        buildScreen()
        if (settings.hasSchedules()) watchClock()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!back()) leave()
            }
        }
        if (savedInstanceState?.getBoolean("launch-link-handled") != true) pendingLink = linkFrom(intent)
        uploads().deleteRecursively()       // copies of files chosen last time
        showNotice("Starting…")
        startGuard()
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
        showVideoAway(inUse = true)
        timer.removeCallbacksAndMessages(null)
        // Back from Settings (or the phone's dark mode changed): take what changed.
        if (Ui.paletteFor(this) != builtPalette) { recreate(); return }
        // Privacy switches the engine reads only at start: restart to apply them.
        if (engineSettings.isNotEmpty() && engineSignature() != engineSettings) { RestartActivity.restart(this); return }
        runtime?.settings?.let {
            it.preferredColorScheme = colorScheme()
            applyWebTextSize(it)
        }
        oledBackgrounds.refresh()
        cookieNotices.refresh()
        if (barAtBottom() != barPlacedBottom) placeBar()
        updateTabPreviewSetting()
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList() else refreshUndo()
        if (settings.hasSchedules()) checkOpenTabs()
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
        if ((store.settings() ?: Settings.starter.withPendingBlocks(store.pending())) != settings) RestartActivity.restart(this)
        // Paused or resumed from Settings & More or Admin › Browser mode.
        else if (savedPause != generalPause) {
            generalPause = savedPause
            if (settings.generalAccessGroup == null) return
            policy = settings.policy(generalPause)
            checkOpenTabs()
            saveTabs()
            RestartActivity.restart(this)
        }
    }

    private fun watchClock() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(clockChanges, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(clockChanges, filter)
    }

    /** Keep checking while an open tab can play in the background. No wake-up alarms are needed. */
    private fun checkOpenTabs() {
        for (tab in tabs) {
            val url = tab.url ?: continue
            val reason = policy.pageProblem(url) ?: continue
            closePage(tab, url, reason)
        }
        refreshUndo()
        tabSearch?.refresh()
        checkHistoryPicker?.invoke()
        if (startPage.visibility == View.VISIBLE) drawStartPage()
        scheduleTimer.removeCallbacks(scheduleTick)
        scheduleQueued = false
        if (tabs.any { it.url != null } || startPage.visibility == View.VISIBLE || recentTabs.hasRecent) {
            queueScheduleCheck()
        }
    }

    /** The browser settings that need an engine restart, as one string to compare. */
    private fun engineSignature(): String {
        val p = Ui.prefs(this)
        return listOf("gpc", "webrtc-off", "autoplay-off", "rfp", "private", "desktop", "background-audio").joinToString(",") { k ->
            k + "=" + p.getBoolean(k, k in setOf("gpc", "webrtc-off", "autoplay-off", "background-audio"))
        } + ",safe-browsing=" + safeBrowsingOn()
    }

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
        )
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
                        saved.policy(store.generalAccessPause()).allowsPage(url)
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
            contentDescription = "Tabs"
        }
        address = AddressField(this).apply {
            hint = getString(R.string.website_address)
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
                if (focused) {
                    textSize = ADDRESS_SP
                    if (text.toString() != barAddress) setText(barAddress)
                    selectAll()
                } else fitAddress()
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
                    else if (menu.findItem(copyClean) == null) menu.add(Menu.NONE, copyClean, copyOrder, "Copy clean link")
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
        val menu = Ui.iconButton(this, R.drawable.ic_more_vertical, "Menu", onClick = ::showMenu).apply {
            // Extend the hit area into the existing gap on the left while keeping the button's outline.
            background = android.graphics.drawable.InsetDrawable(background, menuInset, 0, 0, 0)
            setPadding(menuInset, 0, 0, 0)
        }
        bar = TabSwipeBar(address, tabs, current = { current }, atBottom = { barPlacedBottom },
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
        geckoView = GeckoView(this)
        notice = TextView(this).apply {
            textSize = 18f
            setTextColor(Ui.INK)
        }
        askBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        // Outlined like the Ask buttons and "+ New tab": in pure black, only the outline and words light up.
        watchHere = Ui.button(this, "Watch it in this tab") {}.apply {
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
        undoTabButton = Ui.button(this, "Undo close tab", onClick = ::undoCloseTab).apply {
            visibility = View.GONE
        }
        val newTabButton = Ui.button(this, "+  New tab") { newTab(null) }.apply {
            background = Ui.rounded(this@MainActivity, Ui.PAPER, stroke = Ui.BLUE)
            setTextColor(Ui.BLUE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            contentDescription = "Open a new tab"
        }
        tabOptions = Ui.iconButton(this, R.drawable.ic_expand_more, "Temporary tab options") { showTemporaryTabMenu() }.apply {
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
        // Above the list: what acts on the current tab (Duplicate) and, if chosen, Copy URLs.
        tabTools = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            visibility = View.GONE
        }
        tabDrag = TabReorderDrag(tabList)
        reorderTabsButton = Ui.button(this, "Reorder") { setTabReordering(!reorderingTabs) }.apply {
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setTextColor(Ui.BLUE)
        }
        val tabHeader = Ui.endOfLine(this, heading("Tabs"), reorderTabsButton, maxEndFraction = .6f).apply {
            setPadding(dp(16), dp(4), dp(16), 0)
        }
        tabSwitcher = column().apply {
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Ui.PAPER)
            visibility = View.GONE
            addView(tabHeader)
            addView(tabList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        // While a tab preview shows, these cover the Tabs view's top and bottom rows (see TabPreviews):
        // the paper, with a soft red pill behind the word, stronger while a finger is over it.
        fun cancelBar(edge: Int) = TextView(this).apply {
            text = "Cancel"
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
        // Floats over the page's bottom edge: a pill outlined in blue, like the tab list's New tab.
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
            for (v in listOf(geckoView, noticePage, startPage, tabSwitcher)) addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(pageLoad, FrameLayout.LayoutParams(MATCH_PARENT, dp(4)))
            addView(openedBehindButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(16), 0, dp(16), dp(16))
            })
            addView(cancelTop)
            addView(cancelBottom)
            // A notice or the new-tab page showing or going away lays this out again.
            viewTreeObserver.addOnGlobalLayoutListener { hideCovered() }
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true       // takes focus from the address bar after "Go"
            // Only a place for focus to rest: no highlight over the whole screen after a keyboard's Enter.
            defaultFocusHighlightEnabled = false
            setBackgroundColor(Ui.PAPER)
        }
        placeBar()
        if (Build.VERSION.SDK_INT >= 30) {
            var keyboard = false
            root.setOnApplyWindowInsetsListener { v, insets ->
                // The page's whole screen here (wholeScreen): no room for bars, and zoomed to fill, none for the camera.
                val bars = if (wholeScreenOn) 0 else WindowInsets.Type.systemBars()
                val cutout = if (wholeScreenOn && videoFill.on) 0 else WindowInsets.Type.displayCutout()
                val b = insets.getInsets(bars or cutout or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                // The keyboard closed (Back, or its own close key) while typing in the bar: typing is
                // over, so the bar shows the address again and the next tap selects it all.
                val now = insets.isVisible(WindowInsets.Type.ime())
                if (keyboard && !now && address.hasFocus()) root.post { if (address.hasFocus()) root.requestFocus() }
                // Likewise Find in page: its options show again over the text.
                findBar?.field?.takeIf { keyboard && !now && it.hasFocus() }?.let { f -> root.post { if (f.hasFocus()) root.requestFocus() } }
                keyboard = now
                WindowInsets.CONSUMED
            }
        }
        setContentView(root)
        Ui.dressWindow(this)
    }

    /** The bar at the top or, for reach with the keyboard open, at the bottom (remembered). */
    private fun barAtBottom() = Ui.prefs(this).getBoolean("bar-bottom", false)

    private fun placeBar() {
        barPlacedBottom = barAtBottom()
        bar.place()
        tabPreviews?.cancelGesture()
        tabSwitcher.removeView(tabActions)
        tabSwitcher.removeView(tabTools)
        // "+ New tab" by the address bar; Duplicate (and Copy URLs) at the top either way.
        if (barPlacedBottom) {
            tabSwitcher.addView(tabTools, 0)
            tabSwitcher.addView(tabActions)
        } else {
            tabSwitcher.addView(tabActions, 0)
            tabSwitcher.addView(tabTools, 1)
        }
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList(alignToBar = true)
        root.removeAllViews()
        val barParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        val contentParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        (pageLoad.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = if (barPlacedBottom) Gravity.BOTTOM else Gravity.TOP
            pageLoad.layoutParams = this
        }
        if (barPlacedBottom) { root.addView(content, contentParams); root.addView(barArea, barParams) }
        else { root.addView(barArea, barParams); root.addView(content, contentParams) }
    }

    /**
     * The ⋮ menu: Back, Forward and Reload as a row of buttons on the edge nearest the bar (the
     * bottom when the bar is at the bottom). Keep New tab next to that row in either position.
     */
    private fun showMenu(anchor: View) {
        val tab = current
        val here = visiblePage()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        // Wider with larger text, up to the screen less a margin.
        val menuWidth = minOf(dp((292 * resources.configuration.fontScale.coerceAtLeast(1f)).toInt()), root.width - dp(16))
        val editing = keyboardVisible(anchor)
        val window = PopupWindow(list, menuWidth, WRAP_CONTENT, true).apply {
            setBackgroundDrawable(Ui.rounded(this@MainActivity, Ui.PAPER, radius = 14, stroke = Ui.LINE))
            elevation = dp(8).toFloat()
            isOutsideTouchable = true
        }
        val ripple = android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId
        fun item(label: String, icon: Int, action: (() -> Unit)?) = TextView(this).apply {
            text = label; textSize = 16f; setTextColor(if (action == null) Ui.GREY else Ui.INK)
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
            isEnabled = action != null
            if (action != null) {
                isFocusable = true
                setBackgroundResource(ripple)
                setOnClickListener { window.dismiss(); action() }
            }
            Ui.leadingIcon(this@MainActivity, this, icon, if (icon == R.drawable.ic_app) null else currentTextColor)
        }
        val nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            fun navButton(icon: Int, name: String, enabled: Boolean, action: () -> Unit) =
                Ui.iconButton(this@MainActivity, icon, name) { window.dismiss(); action() }.apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else .35f
                }
            val p = { LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(4); marginEnd = dp(4) } }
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
                                val name = if (forward) "Show later pages in this tab" else "Show earlier pages in this tab"
                                info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, name))
                            }
                        }
                    }
                }
            val backButton = historyButton(false, R.drawable.ic_arrow_back, "Back") { back(system = false) }
            val forwardButton = historyButton(true, R.drawable.ic_arrow_forward, "Forward") { forward() }
            addView(backButton, p())
            addView(forwardButton, p())
            val loadButton = navButton(R.drawable.ic_reload, "Reload", false) {
                if (tab != null && tab === current) {
                    if (tab.canStop) stopLoading(tab) else reload(tab)
                }
            }
            addView(loadButton, p())
            // The page can finish while the menu is still open.
            var showingStop = false
            refreshNavigation = {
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
                    loadButton.contentDescription = if (stop) "Stop loading" else "Reload"
                }
                loadButton.isEnabled = stop || tab?.canReload == true
                loadButton.alpha = if (loadButton.isEnabled) 1f else .35f
            }
            refreshNavigation?.invoke()
        }
        val bookmarksItem = item("Bookmarks", R.drawable.ic_bookmarks) {
            if (tabSwitcher.visibility == View.VISIBLE) showTabList(false)
            if (address.hasFocus()) hideKeyboard()
            if (tab?.start == false) tab.backedToStart = false
            showStartPage(true, jumpToBookmarks = true)
        }.apply { setPadding(dp(18), 0, dp(6), 0) }
        val addButton = bookmarkButton("Add") { window.dismiss(); addBookmark() }.apply { contentDescription = "Add bookmark" }
        // With large text on a narrow screen, Add shows just its icon so "Bookmarks" stays one word.
        val unbounded = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        bookmarksItem.measure(unbounded, unbounded)
        addButton.measure(unbounded, unbounded)
        if (bookmarksItem.measuredWidth + addButton.measuredWidth + dp(8) > menuWidth) addButton.apply {
            text = ""; minWidth = 0; minimumWidth = dp(48)
            compoundDrawablePadding = 0; setPadding(dp(13), 0, dp(13), 0)
        }
        val bookmarksRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(bookmarksItem, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(addButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        val findAction: (() -> Unit)? = if (here == null) null else ({ openFind() })
        val items = listOf(
            item("New tab", R.drawable.ic_app) { newTab(null) },
            bookmarksRow,
            item("Find in page", R.drawable.ic_find, findAction),
            item("Settings & More", R.drawable.ic_settings) { openSettings() },
        )
        val rule = { View(this).apply { setBackgroundColor(Ui.LINE) } }
        val ruleParams = { LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) } }
        if (barAtBottom()) { items.asReversed().forEach { list.addView(it) }; list.addView(rule(), ruleParams()); list.addView(nav) }
        else { list.addView(nav); list.addView(rule(), ruleParams()); items.forEach { list.addView(it) } }
        list.measure(View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY), unbounded)
        val menuHeight = list.measuredHeight.coerceAtMost(content.height.coerceAtLeast(1))
        if (menuHeight < list.measuredHeight) {
            val scroll = ScrollView(this).apply { addView(list) }
            window.contentView = scroll
            window.height = menuHeight
            if (barAtBottom()) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
        if (editing) keepKeyboardForMenu(window, anchor)
        else window.setOnDismissListener { refreshNavigation = null }
        val yOffset = if (barAtBottom()) -anchor.height - menuHeight - dp(4) else 0
        window.showAsDropDown(anchor, 0, yOffset, Gravity.END)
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

    @Suppress("DEPRECATION")
    private fun openSettings() {
        val settings = Intent(this, SettingsActivity::class.java)
            .putExtra(SettingsActivity.HAS_PAGE, visiblePage() != null)
            .putExtra(SettingsActivity.HAS_SEARCHABLE_TABS, tabs.any { searchableRegularTab(it) != null })
        startActivityForResult(settings, OPEN_SETTINGS)
    }

    private fun openHistoryPage(url: String) {
        if (canUseBlankTab()) { openHere(url); return }
        val open = tabs.firstOrNull { !it.temporary && allowedTabAddress(it) == url }
        if (open != null) { select(open); return }
        if (tabs.size < Store.MAX_TABS) { newTab(url); return }
        // History normally opens a fresh tab. At the limit, let the reader decide before
        // navigating away from a page that may contain unfinished work.
        AlertDialog.Builder(this).setTitle("${Store.MAX_TABS} tabs open")
            .setMessage("Open this history page in the current tab?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open in this tab") { _, _ -> openHere(url) }.show()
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

    private fun searchableRegularTab(tab: Tab) = if (tab.temporary) null else searchableAddress(tab)

    private fun openTabSearch() {
        closeFind()
        val now = SystemClock.elapsedRealtime()
        val pages = tabs.asReversed().mapNotNull { tab ->
            val url = searchableRegularTab(tab) ?: return@mapNotNull null
            val session = tab.session ?: return@mapNotNull null
            val version = tab.documentVersion
            TabSearch.Page(session, url, tab.label, tab.lastViewed?.let { now - it <= 24 * 60 * 60 * 1_000L } == true) {
                tab.session === session && tab.documentVersion == version && searchableAddress(tab) == url
            }
        }
        if (pages.isEmpty()) { toast("Open a page first."); return }
        tabSearch = TabSearch(this, pages, pagePorts, { page, term, options ->
            val tab = tabs.firstOrNull { page.session === it.session }
            if (tab != null && page.available()) {
                select(tab)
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
        // A frame from a host is the one to keep: it's asked for differently from that host's parts.
        if (seen[host]?.frame != true && (frame || host !in seen)) seen[host] = Refused(url, frame)
    }

    /**
     * What this page tried to load from sites that aren't on the list, in plain words, with "Ask to
     * allow" for the ones a page may need. A request waits in Settings for the PIN. For a part, it's
     * for this site or page only; a page shown inside this one is asked for as a page, by its address.
     */
    private fun showBlocked(url: String) {
        val tab = current ?: return
        val reports = if (tab.session?.settings?.usePrivateMode == true) tab.privateReports else blocked
        val found = reports[pageKey(url)].orEmpty()
        val owner = settings.ownerOf(url)
        val asked = store.requests()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        fun line(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        column.addView(line(if (found.isEmpty()) "The browser hasn’t recorded any blocked requests for this page."
            else "The browser stopped these requests while loading this page.", 15f, Ui.INK))
        val rows = found.map { (host, seen) -> Triple(host, seen, KnownHosts.describeUrl(seen.url)) }
            .sortedBy { (_, _, info) -> if (info.kind.needed) 0 else 1 }
        for ((host, seen, info) in rows) {
            // Helpers are for parts only, so a page shown inside this one is asked for as a page.
            val r = if (seen.frame) Request.embeddedPageOf(seen.url) else owner?.let { Request.Extra(it, info.suggest) }
            val inside = when (r) {
                is Request.Page -> "only " + r.page.host + r.page.shown
                is Request.Site -> "all of " + r.entry.host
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
                        addView(line("A page inside this one. Asks for $inside.", 13f, Ui.GREY))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                when {
                    !info.kind.needed -> addView(line("Not needed", 13f, Ui.GREY))
                    info.kind == KnownHosts.Kind.CAPTCHA -> addView(line("Switch on in\nAdmin › Site rules", 13f, Ui.GREY))
                    r == null -> Unit
                    r in asked -> addView(line("Asked", 13f, Ui.BLUE))
                    else -> addView(Ui.button(this@MainActivity, "Ask to allow") {}.apply {
                        contentDescription = if (inside != null) "Ask for $inside" else "Ask to allow $host for this page"
                        setOnClickListener {
                            val now = store.requests()
                            if (r !in now) store.saveRequests(now + r)
                            isEnabled = false; text = "Asked"
                        }
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
                }
            })
        }
        val askable = rows.filter { (_, _, info) -> info.kind.needed && info.kind != KnownHosts.Kind.CAPTCHA }
        val parts = askable.any { !it.second.frame }
        val frames = askable.any { it.second.frame }
        val ownerKind = if (owner?.startsWith("https://") == true) "page" else "site"
        if (parts || frames) column.addView(line(listOfNotNull(
            "A request is for this $ownerKind only, for its pictures, scripts and sound.".takeIf { parts && !frames },
            "A request for a picture, script or sound is for this $ownerKind only.".takeIf { parts && frames },
            "A page shown inside this one is asked for as a page, by its own address.".takeIf { frames },
            if (parts && frames) "Each waits in Settings until it's approved with the PIN." else "It waits in Settings until it's approved with the PIN.",
        ).joinToString(" "), 13f, Ui.GREY).apply { setPadding(0, dp(14), 0, 0) })
        AlertDialog.Builder(this).setTitle("Blocked on this page")
            .setView(ScrollView(this).apply { addView(column) })
            .setPositiveButton("Close", null)
            .setNeutralButton("Settings & More") { _, _ -> openSettings() }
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
            hint = getString(R.string.website_address)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            if (!existing) setText(page.orEmpty())
        }
        val name = EditText(this).apply {
            hint = "Name (optional)"
            isSingleLine = true
            if (!existing && page != null) setText(tab.title)
        }
        val form = column().apply {
            setPadding(dp(22), dp(8), dp(22), dp(8))
            addView(url)
            addView(name, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        val dialog = AlertDialog.Builder(this).setTitle("Add bookmark")
            .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Add", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = Allowlist.parseAddress(url.text.toString())
            val b = address?.let { Bookmark.of(it.url, name.text.toString()) }
            when {
                b == null -> url.error = "Enter a web address"
                !policy.allowsPage(b.url) -> url.error = "This address can’t open with the current list"
                bookmarks.any { it.url == b.url } -> url.error = "This page is already bookmarked"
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
        toast(if (adding) "Bookmarked" else "Bookmark removed")
    }

    private fun renameBookmark(bookmark: Bookmark) {
        val name = EditText(this).apply {
            hint = "Name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            isSingleLine = true
            setText(bookmark.title)
            selectAll()
        }
        AlertDialog.Builder(this).setTitle("Rename bookmark")
            .setView(column().apply { addView(name) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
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
            if (settings.blockOtherSites) settings.allHosts() else null, enginePrefs(), settings.permanentBlockedSites(),
            settings.group(settings.generalAccessGroup),
            settings.scheduledBlockedSites(), settings.scheduledAllowedSites(), safeBrowsingOn(), generalPause,
        ))
        engineSettings = engineSignature()
        val rt = runtime(this, config.path, safeBrowsingOn())
        rt.settings.preferredColorScheme = colorScheme()
        applyWebTextSize(rt.settings)
        rt.webExtensionController.ensureBuiltIn(GUARD_LOCATION, GUARD_ID).accept({ ext ->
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
        runOnUiThread { showNotice("The browser couldn't start its filter, so nothing will load.\n\n$why") }
    }

    private val guardDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
            var refused: Pair<String, Refused>? = null      // the page in the tab, and what it couldn't load
            val ok = try {
                val m = message as JSONObject
                val url = m.getString("url")
                val top = m.optString("top", "").takeIf { it.startsWith("http") }
                when (m.optString("kind")) {
                    "page" -> policy.allowsPage(url)
                    "frame" -> policy.allowsFrame(url, top).also { if (!it && top != null) refused = top to Refused(url, frame = true) }
                    "part" -> policy.allowsPart(url, top).also { if (!it && top != null) refused = top to Refused(url, frame = false) }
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
        runtime = rt
        noticePage.visibility = View.GONE
        if (!isOpen()) { newTab(null); return }
        val reopen = warm || Ui.prefs(this).getBoolean("reopen-tabs", true)
        // The first 48 hours: a fresh start opens on the new-tab page, which says when the list opens;
        // a restart (the browser applying a setting) keeps the open tabs. There's no home page: with
        // no tabs to reopen, the browser starts on a new tab, as "+ New tab" in the tab list does.
        val all = if (reopen && (warm || !waiting)) store.tabs() else emptyList()
        // A page its hours have closed comes back as a tab that says when it opens, as it stays in
        // a tab when they close while it's open; one no longer on the list doesn't come back.
        val reopens = { url: String -> policy.allowsPage(url) || policy.nextOpening(url) != null }
        val saved = all.filter(reopens)
        val incoming = pendingLink
        pendingLink = null
        if (saved.isEmpty()) {
            // A cold launch for a link needs just that tab. Don't create a spare start page.
            newTab(incoming)
            return
        }
        saved.forEach { newTab(it, select = false, restored = true) }
        // Back to the tab that was showing (or its nearest neighbour that still opens), not the oldest.
        if (current == null) select(reopenedSelection(all, store.selectedTab(), reopens)?.let(tabs::getOrNull) ?: tabs.first())
        incoming?.let(::openRegularLink)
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
        val s = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(tab.temporary || Ui.prefs(this).getBoolean("private", false))
                .apply { tab.temporaryContext?.let { contextId(it) } }
                .apply {
                    if (Ui.prefs(this@MainActivity).getBoolean("desktop", false)) {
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
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (session != tab.session) return
                tab.documentVersion++
                forgetTabPreview(tab)
                if (tab == current) { closeFind(); reader?.dismiss() }
                tab.awaitingStart = false
                setProgress(session, LoadBar.REQUESTED)
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                // An old progress report after Stop or an error cannot start a load.
                if (tab.loadProgress != null) setProgress(session, progress.coerceAtLeast(LoadBar.REQUESTED))
            }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                setProgress(session, null, finished = true)
                // tools/engine-smoke-test.sh reads this from debug builds to see a page really loaded.
                if (isDebug() && session == tab.session) Log.i(TAG, "page stop: success=$success ${tab.url}")
                if (success && session == tab.session) {
                    captureTabPreview(tab)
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
            override fun onFirstContentfulPaint(session: GeckoSession) = pagePainted(session)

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
            }

            // A crashed page gets a fresh session.
            override fun onCrash(session: GeckoSession) = reopen(tab, session)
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
        s.permissionDelegate = denyAll
        s.promptDelegate = prompts
        s.open(runtime!!)
        // The page script (Reader view, Find across tabs with a pattern) answers to this tab only.
        guardExtension?.let {
            s.webExtensionController.setMessageDelegate(it, pagePorts.delegate(s), "page")
            s.webExtensionController.setMessageDelegate(it, oledBackgrounds, "oled")
            s.webExtensionController.setMessageDelegate(it, cookieNotices, "consent")
            s.webExtensionController.setMessageDelegate(it, videoFill, "fill")
            s.webExtensionController.setMessageDelegate(it, videoQuality, "quality")
        }
        tab.session = s
        return s
    }

    private fun reopen(tab: Tab, failed: GeckoSession) {
        if (tab.session !== failed || isFinishing || isDestroyed) return
        takeBackVideo(failed, select = false)
        if (tab == current) reader?.dismiss()
        tab.restoreUrl = tab.requested ?: tab.restoreUrl ?: tab.url
        forgetTabPreview(tab)
        if (tab == current) releaseShownSession()
        tab.session = null
        pagePorts.forget(failed)
        if (tab.media != null && tab.media === MediaService.gecko) MediaService.clear(this)
        tab.media = null
        tab.playing = false
        tab.canGoBack = false
        tab.canGoForward = false
        if (failed.isOpen) failed.close()
        openSession(tab)
        if (tab == current) geckoView.setSession(tab.session!!)
        restoreVisiblePage(tab)
    }

    private fun restoreVisiblePage(tab: Tab) {
        if (tab !== current || tab.start || tab.blocked != null) return
        val url = tab.restoreUrl ?: return
        tab.restoreUrl = null
        // Count a recovery only when we would actually reload a visible page.
        if (policy.allowsPage(url) && !tab.recovery.tryAutomaticReload(SystemClock.elapsedRealtime())) {
            tab.url = null
            tab.title = ""
            block(tab, shortly(url), "This tab stopped twice. Automatic reloads are paused.", url, retry = true)
            saveTabs()
            updateBar()
            return
        }
        load(tab, url)
    }

    private val denyAll = object : GeckoSession.PermissionDelegate {
        override fun onAndroidPermissionsRequest(
            session: GeckoSession, permissions: Array<out String>?, callback: GeckoSession.PermissionDelegate.Callback
        ) = callback.reject()

        // Everything is refused, except autoplay when "Block autoplay" is off.
        override fun onContentPermissionRequest(
            session: GeckoSession, perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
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
                builder.setPositiveButton("OK") { _, _ ->
                    val chosen = rows.indices.filter { list.isItemChecked(it) }.mapNotNull { rows[it].choice }
                    if (!prompt.isComplete) r.complete(prompt.confirm(chosen.toTypedArray()))
                }.setNegativeButton("Cancel", null)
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
                .setPositiveButton("OK") { _, _ -> if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .show()
            return r
        }

        override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt): GeckoResult<PromptResponse> {
            val r = GeckoResult<PromptResponse>()
            AlertDialog.Builder(this@MainActivity).setMessage(prompt.message ?: "")
                .setPositiveButton("OK") { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
                .setNegativeButton("Cancel") { _, _ -> r.complete(prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
                .setOnDismissListener { if (!prompt.isComplete) r.complete(prompt.dismiss()) }
                .show()
            return r
        }

        /** A page's "choose a file" button: Android's own picker, if the setting allows it. */
        override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
            val listed = tabs.firstOrNull { it.session === session }?.url?.let {
                settings.listsAddress(it) && policy.allowsPage(it)
            } ?: false
            if (!listed || !settings.allowFiles || prompt.type == PromptDelegate.FilePrompt.Type.FOLDER) {
                if (!settings.allowFiles) toast("Opening files is turned off in Settings.")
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
                toast("This phone has no file picker.")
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
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            prompt.title?.takeIf { it.isNotBlank() }?.let { send.putExtra(Intent.EXTRA_SUBJECT, it) }
            return try {
                startActivity(Intent.createChooser(send, null))
                GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.SUCCESS))
            } catch (e: ActivityNotFoundException) {
                GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.FAILURE))
            }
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
            if (resultCode == SettingsActivity.SHOW_BLOCKED) visiblePage()?.let(::showBlocked)
            if (resultCode == SettingsActivity.SHOW_TAB_SEARCH) root.post { openTabSearch() }
            if (resultCode == SettingsActivity.SHOW_READER) root.post { openReader() }
            // Show first, the order, history or Clear history may have changed what the new-tab page lists.
            if (startPage.visibility == View.VISIBLE && isOpen()) drawStartPage()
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
                if (copies.size < picked.size) toast("A file couldn't be opened.")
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
                closePage(tab, url, policy.pageProblem(url) ?: "Not on the list.")
                return
            }
            if (tab.restored) tab.restored = false else if (!tab.temporary) countVisit(tab.url, url)
            // Moved within the same page (an anchor): no page load follows, so a requested one is done.
            if (tab.awaitingStart) { tab.awaitingStart = false; tab.loadProgress = null }
            tab.requested = null
            tab.stoppedUrl = null
            tab.url = url
            tab.blocked = null
            tab.start = false
            tab.backedToStart = false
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
            scheduleTimer.postDelayed(scheduleTick, 60_000L - Math.floorMod(System.currentTimeMillis(), 60_000L))
        }
    }

    /** Closing the engine session also clears its history and stops anything it was playing. */
    private fun closePage(tab: Tab, url: String, reason: String, unsafe: Boolean = false) {
        tab.session?.let { takeBackVideo(it, select = false) }   // closed in the small window too
        if (tab == current) reader?.dismiss()
        forgetTabPreview(tab)
        if (tab == current) releaseShownSession()
        val session = tab.session
        tab.session = null
        if (tab.media != null && tab.media === MediaService.gecko) MediaService.clear(this)
        tab.media = null
        session?.close()
        tab.url = null
        tab.title = ""
        tab.canGoBack = false
        tab.canGoForward = false
        openSession(tab)
        if (tab == current) geckoView.setSession(tab.session!!)
        block(tab, shortly(url), reason, url, unsafe)
        saveTabs()
        updateBar()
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
            add("Open in new tab" to { openBehind(url, temporaryContext) })
            if (temporaryContext == null && Ui.prefs(this@MainActivity).getBoolean(TEMPORARY_TABS_PREF, false)) add("Open in temporary tab" to {
                openBehind(url, tabs.firstNotNullOfOrNull { it.temporaryContext } ?: java.util.UUID.randomUUID().toString())
            })
            add("Copy link" to { copyLink(url, clean = false) })
            CleanLink.cleaner(url)?.let { add("Copy clean link" to { copyLink(it, clean = true) }) }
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
            .setTitle("No app on this phone opens ${kind.things}")
            .setMessage(target.ifEmpty { url })
            .setPositiveButton(kind.copy) { _, _ -> copyText(target.ifEmpty { url }) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Holding a phone number, email address, text message or place: open it in its app, or copy it. */
    private fun otherAppMenu(url: String, kind: OtherApps.Kind) {
        val target = OtherApps.target(url).ifEmpty { url }
        val actions = listOf<Pair<String, () -> Unit>>(
            "Open in ${kind.app}" to { openInOtherApp(url, kind) },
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
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Copied", text))
        if (Build.VERSION.SDK_INT < 33) toast("Copied.")   // Android 13 on shows its own
    }

    private fun copyLink(url: String, clean: Boolean) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Link", url))
        if (Build.VERSION.SDK_INT < 33) toast(if (clean) "Clean link copied." else "Link copied.")   // Android 13 on shows its own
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
        val said = if (tab.temporary) "Opened in a temporary tab" else "Opened in a new tab"
        val action = "Switch to it"
        openedBehindButton.text = android.text.SpannableStringBuilder(said).append("  \u00b7  ").apply {
            append(action, android.text.style.ForegroundColorSpan(Ui.BLUE), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), length - action.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        openedBehindButton.contentDescription = "$said. $action"
        openedBehindButton.visibility = View.VISIBLE
        openedBehindButton.postDelayed(hideOpenedBehind, undoTimeout(OPENED_BEHIND_MS).toLong())
    }

    /** Opens a tab; [url] null = the new-tab page. */
    private fun newTab(
        url: String?, select: Boolean = true, restored: Boolean = false, keepTabList: Boolean = false,
        temporaryContext: String? = null,
    ) {
        if (runtime == null) { pendingLink = url; return }
        if (tabs.size >= Store.MAX_TABS) { toast("Close a tab first (${Store.MAX_TABS} at most)."); return }
        // One opened with an address doesn't show the new-tab page while that address loads.
        val tab = Tab(temporaryContext).apply {
            this.restored = restored
            start = url == null
            if (!restored) opener = current?.takeIf { it.temporaryContext == temporaryContext }
        }
        if (url == null) freshVerse = true
        tabs += tab
        openSession(tab)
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
        bar.cancelGesture()
        // A swipe can straddle the instant a site's hours end, before the next scheduled check.
        tab.url?.let { url -> policy.pageProblem(url)?.let { closePage(tab, url, it) } }
        if (current !== tab) historyPicker?.dismiss()
        if (current != tab) { closeFind(); showOpenedBehind(null) }
        // Restoring the first tab at startup can finish after the user has already started typing.
        if (current != null && address.hasFocus()) hideKeyboard()
        if (current != tab) {
            paintedTab = null
            releaseShownSession()
            current = tab
            if (!isLent(tab)) tab.session?.let { geckoView.setSession(it) }
        }
        // Its page is in the video window (the small window, say): chosen here, it comes back here.
        if (isLent(tab)) tab.session?.let(::takeBackVideo)
        tab.lastViewed = SystemClock.elapsedRealtime()
        if (!keepTabList) showTabList(false)
        noticePage.visibility = if (tab.blocked != null) View.VISIBLE else View.GONE
        drawBlockReason(tab)
        drawAsk(tab)
        if (tab.start) showStartPage(true) else startPage.visibility = View.GONE
        restoreVisiblePage(tab)
        if (tab.loadProgress == null) recordHistory(tab)
        updateBar()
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

    private fun downloadAllowed(url: String) = isOpen() && policy.allowsDownload(url)

    private fun openReader() {
        val tab = current ?: return
        val session = tab.session ?: return
        val url = searchableAddress(tab) ?: run { toast("Open a page and wait for it to load."); return }
        val revision = tab.documentVersion
        reader?.dismiss()
        reader = ReaderView(this, session, tab.label, url, pagePorts) {
            current == tab && tab.session === session && tab.documentVersion == revision && allowedTabAddress(tab) == url
        }
        reader?.show()
    }

    private fun closeTab(tab: Tab) {
        val i = tabs.indexOf(tab)
        if (i < 0) return
        val keepTabList = tabSwitcher.visibility == View.VISIBLE
        if (!tab.temporary) allowedTabAddress(tab)?.let { url ->
            recentTabs.remember(url, SystemClock.elapsedRealtime() + undoTimeout(),
                saveHistory = historySaved())
        }
        discardTab(tab)
        tab.temporaryContext?.let { group ->
            if (tabs.none { it.temporary }) runtime?.storageController?.clearDataForSessionContext(group)
        }
        if (tabs.isEmpty()) newTab(null, keepTabList = keepTabList)
        else if (current == null) select(tab.opener ?: tabs[minOf(i, tabs.size - 1)], keepTabList)
        saveTabs()
        updateBar()
        if (!keepTabList) refreshUndo()
    }

    private fun discardTab(tab: Tab) {
        if (tab === openedBehindTab) showOpenedBehind(null)
        tab.session?.let { takeBackVideo(it, select = false) }
        forgetTabPreview(tab)
        tabs.forEach { if (it.opener === tab) it.opener = null }
        if (tab == current) { closeFind(); releaseShownSession(); current = null }
        if (tab.media != null && tab.media === MediaService.gecko) MediaService.clear(this)
        tab.session?.let(pagePorts::forget)
        tab.session?.close()
        tab.session = null
        tab.media = null
        tabs.remove(tab)
    }

    private fun showTemporaryTabMenu() {
        val group = tabs.firstNotNullOfOrNull { it.temporaryContext }
        android.widget.PopupMenu(this, tabOptions).apply {
            if (Ui.prefs(this@MainActivity).getBoolean(TEMPORARY_TABS_PREF, false)) {
                menu.add("New temporary tab").setOnMenuItemClickListener {
                    newTab(null, temporaryContext = group ?: java.util.UUID.randomUUID().toString())
                    true
                }
            }
            if (group != null) menu.add("End temporary session").setOnMenuItemClickListener {
                val count = tabs.count { it.temporaryContext == group }
                val pages = if (count == 1) "1 temporary tab" else "$count temporary tabs"
                AlertDialog.Builder(this@MainActivity).setTitle("End temporary session?")
                    .setMessage("Close $pages and discard this session’s cookies and site data?")
                    .setNegativeButton("Cancel", null).setPositiveButton("End session") { _, _ ->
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
        undoTabButton.text = if (quick) "Undo close tab" else "Recently closed"
        undoTabButton.visibility = if (quick || showList) View.VISIBLE else View.GONE
        undoTabButton.isEnabled = tabs.size < Store.MAX_TABS || canUseBlankTab()
        if (quick) recentTabTimer.postDelayed(expireRecentTabs, recentTabs.undoUntil - now)
    }

    private fun undoCloseTab() {
        refreshUndo()
        recentTabs.quickUndo?.let { reopen(it); return }
        val choices = recentTabs.newestFirst
        if (choices.isEmpty()) return
        recentlyClosedDialog = AlertDialog.Builder(this).setTitle("Recently closed")
            .setItems(choices.map { it.url }.toTypedArray()) { _, which -> reopen(choices[which]) }
            .setNeutralButton("Clear list") { _, _ -> recentTabs.clear(); refreshUndo() }
            .setNegativeButton("Cancel", null)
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
            openHere(entry.url)
        } else newTab(entry.url, restored = true)
    }

    /** The open tabs' addresses, and which one is showing, so a restart returns to it. */
    /**
     * The address a tab is saved with. A page still loading (at startup, every reopened tab, until
     * its site answers) keeps the address it asked for: saving only finished pages lost the others
     * when the browser closed first. So does a page its hours have closed, which opens again later.
     */
    private fun savedAddress(tab: Tab): String? = tab.url ?: tab.restoreUrl ?: tab.requested ?:
        tab.blockedUrl?.takeIf { !tab.unsafe && !tab.offerRetry && policy.nextOpening(it) != null }

    private fun saveTabs() {
        val saved = tabs.filter { !it.temporary }.mapNotNull { tab -> savedAddress(tab)?.let { tab to it } }
        val selected = if (current?.temporary == true) saved.maxByOrNull { it.first.lastViewed ?: 0L }?.first else current
        store.saveTabs(saved.map { it.second }, saved.indexOfFirst { it.first === selected })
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
        updateTaskPreview()
        val temporary = current?.temporary == true
        tabsButton.text = if (temporary) "◷ ${tabs.size}" else tabs.size.toString()
        tabsButton.contentDescription = if (temporary) "Tabs, temporary tab" else "Tabs"
        drawLoadProgress()
        val tab = current ?: return
        // "Not on the list": the refused address, so it can be copied or corrected.
        showAddress(if (tab.start) "" else tab.blocked?.let { tab.blockedUrl ?: tab.url } ?:
            tab.requested ?: tab.url ?: tab.stoppedUrl ?: "")
        if (tabSwitcher.visibility == View.VISIBLE) drawTabList()
    }

    /** What the bar stands for now; shown as it fits unless the person is typing in it. */
    private fun showAddress(value: String) {
        val untouched = address.text.toString() == barAddress   // nothing typed over it
        barAddress = value
        if (!address.hasFocus()) fitAddress()
        else if (untouched && address.text.toString() != value) { address.setText(value); address.selectAll() }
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
        geckoView.importantForAccessibility.let { if ((it == hide) != covered) geckoView.importantForAccessibility = if (covered) hide else read }
        for (v in listOf(noticePage, startPage)) v.importantForAccessibility.let { if ((it == hide) != tabsShown) v.importantForAccessibility = if (tabsShown) hide else read }
    }

    private fun showTabList(show: Boolean) {
        // A screen reader reads only the tab list while it covers the page, and says when it opens and closes.
        // Kept after it closes, so the screen reader can say that too.
        if (Build.VERSION.SDK_INT >= 28 && show) tabSwitcher.accessibilityPaneTitle = "Tabs, ${tabs.size} open"
        tabSwitcher.visibility = if (show) View.VISIBLE else View.GONE
        if (show) showOpenedBehind(null)
        hideCovered()
        updateTaskPreview()
        if (show) {
            if (address.hasFocus()) hideKeyboard()
            closeFind()
            current?.let(::captureTabPreview)
            drawTabList(alignToBar = true)
        } else {
            tabPreviews?.cancelGesture()
            tabDrag.cancel()
            reorderingTabs = false
        }
        drawLoadProgress()
    }

    /** Duplicate tab (for the current tab, when it shows a page) and, if chosen in Settings, Copy URLs. */
    private fun drawTabTools() {
        tabTools.removeAllViews()
        fun tool(label: String, icon: Int, description: String, click: () -> Unit) =
            Ui.button(this, label, onClick = click).apply {
                Ui.leadingIcon(this@MainActivity, this, icon, Ui.INK)
                compoundDrawablePadding = dp(8)
                textSize = 15f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL   // like "+ New tab"
                minWidth = 0; minimumWidth = 0
                setPadding(dp(12), 0, dp(12), 0)
                contentDescription = description
            }
        val tools = listOfNotNull(
            current?.let(::allowedTabAddress)?.let { url ->
                tool("Duplicate tab", R.drawable.ic_duplicate, "Duplicate the current tab") { newTab(url, temporaryContext = current?.temporaryContext) }
            },
            if (Ui.prefs(this).getBoolean(COPY_URLS_PREF, false) && tabs.any { !it.temporary && allowedTabAddress(it) != null })
                tool("Copy URLs", R.drawable.ic_copy_urls, "Copy the open tabs' addresses as Markdown", ::copyUrls) else null,
        )
        tabTools.visibility = if (tools.isEmpty()) View.GONE else View.VISIBLE
        // Side by side when both labels fit; otherwise one above the other.
        val needed = tools.sumOf { it.paint.measureText(it.text.toString()).toInt() + dp(12 + 12 + 22 + 8 + 8) }
        val room = (tabSwitcher.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - dp(32 + 8)
        tabTools.orientation = if (tools.size > 1 && needed > room) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        tools.forEachIndexed { i, b ->
            tabTools.addView(b, if (tabTools.orientation == LinearLayout.HORIZONTAL)
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) }
            else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = dp(8) })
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
            tabs.add(destination, tabs.removeAt(from))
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
            contentDescription = "Move $label"
            setImageResource(R.drawable.ic_drag_handle)
            setColorFilter(Ui.BLUE)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener {
                val index = tabRows.indexOfFirst { it.tab == tab }
                if (index < 0) return@setOnClickListener
                val choices = buildList {
                    if (index > 0) add("Move up" to index - 1)
                    if (index < tabRows.lastIndex) add("Move down" to index + 1)
                }
                AlertDialog.Builder(this@MainActivity).setTitle(contentDescription)
                    .setItems(choices.map { it.first }.toTypedArray()) { _, which -> moveTab(tab, choices[which].second, true) }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        tabDrag.bind(grip, row) { to -> moveTab(tab, to, false) }
        return grip
    }

    private fun drawTabList(alignToBar: Boolean = false) {
        refreshUndo()
        drawTabTools()
        tabOptions.isEnabled = runtime != null
        tabOptions.visibility = if (Ui.prefs(this).getBoolean(TEMPORARY_TABS_PREF, false) || tabs.any { it.temporary })
            View.VISIBLE else View.GONE
        if (tabs.size < 2) reorderingTabs = false
        reorderTabsButton.visibility = if (tabs.size >= 2) View.VISIBLE else View.GONE
        reorderTabsButton.text = if (reorderingTabs) "Done" else "Reorder"
        val bottom = barPlacedBottom
        val ordered = tabs.inTabListOrder(bottom)
        val entries = ordered.map { tab ->
            TabListEntry(tab, if (tab.temporary) "Temporary · ${tab.label}" else tab.label, if (tab.start) "" else tab.url?.let(AddressText::tabPreview).orEmpty(), tab == current)
        }
        if (!alignToBar && entries == tabRows) return
        if (!alignToBar && tabDrag.moving && entries.map { it.tab } == tabRows.map { it.tab }) return
        tabDrag.cancel()
        tabRows = entries
        val oldHeight = tabList.getChildAt(0)?.height ?: 0
        val offset = if (bottom) (oldHeight - tabList.height - tabList.scrollY).coerceAtLeast(0) else tabList.scrollY
        val column = column().apply { setPadding(dp(16), dp(4), dp(16), dp(16)) }
        val previewRows = tabPreviews?.takeUnless { reorderingTabs }?.let { mutableListOf<TabPreviews.Row<Tab>>() }
        for ((tab, label, address, active) in entries) {
            val open = twoLines(label, address) { select(tab) }.apply {
                minimumHeight = dp(48)
                isSelected = active
                isClickable = !reorderingTabs
                isFocusable = !reorderingTabs
            }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12 - ROW_BLEED), dp(6), dp(6), dp(6))
                isSelected = active
                background = Ui.rounded(this@MainActivity, if (active) Ui.SAND else Ui.PAPER,
                    stroke = if (active) Ui.BLUE else Ui.LINE)
                addView(open, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (reorderingTabs) {
                    addView(tabGrip(tab, label, this), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
                } else {
                    addView(Ui.iconButton(this@MainActivity, R.drawable.ic_close, "Close $label") { closeTab(tab) },
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
                }
            }
            column.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
            // A temporary tab is never pictured, but has its row, so the preview doesn't skip it.
            previewRows?.add(TabPreviews.Row(tab, row, open, label,
                if (tab.temporary) "No preview for temporary tabs" else "Preview unavailable"))
        }
        tabList.removeAllViews()
        tabList.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        previewRows?.let { tabPreviews?.rows(it) }
        tabList.post {
            if (tabList.getChildAt(0) != column || tabSwitcher.visibility != View.VISIBLE) return@post
            val fromEdge = if (alignToBar) 0 else offset
            tabList.scrollTo(0, if (bottom) column.height - tabList.height - fromEdge else fromEdge)
        }
    }

    private fun copyUrls() {
        val links = tabs.mapNotNull { tab ->
            if (tab.temporary) return@mapNotNull null
            val url = allowedTabAddress(tab) ?: return@mapNotNull null
            val title = tab.label.lineSequence().first().replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
                .replace("<", "&lt;").replace(">", "&gt;")
            val address = url.replace("<", "%3C").replace(">", "%3E").replace(" ", "%20")
            "- [$title](<$address>)"
        }
        if (links.isEmpty()) return
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Open tabs", links.joinToString("\n")))
        toast("Copied URLs")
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
            tabPreviews?.clear()
            tabPreviews = null
        }
    }

    private fun allowedTabAddress(tab: Tab) = tab.url?.takeIf { !tab.start && tab.blocked == null && policy.allowsPage(it) }

    private fun captureTabPreview(tab: Tab) {
        val previews = tabPreviews ?: return
        val url = allowedTabAddress(tab) ?: return
        if (tab.temporary || tab != current || paintedTab != tab) return
        previews.capture(tab, url) { tab == current && paintedTab == tab && allowedTabAddress(tab) == url }
    }

    private fun forgetTabPreview(tab: Tab) {
        if (paintedTab == tab) paintedTab = null
        tabPreviews?.forget(tab)
    }

    // ---- the new-tab page ---------------------------------------------------------------------

    private fun showStartPage(show: Boolean, jumpToBookmarks: Boolean = false) {
        val tab = current
        if (show) {
            closeFind()
            if (startPage.visibility != View.VISIBLE) frequentUndo = null
            // A different verse each time the page opens (not again if it's already showing).
            if (freshVerse || startPage.visibility != View.VISIBLE || shownVerse == null) { shownVerse = nextVerse(); freshVerse = false }
            drawStartPage(jumpToBookmarks)
            tab?.start = true
            showAddress("")
        } else if (tab != null) {
            tab.start = false
            tab.backedToStart = false
            restoreVisiblePage(tab)
        }
        startPage.visibility = if (show) View.VISIBLE else View.GONE
        if (show) noticePage.visibility = View.GONE
        drawLoadProgress()
    }

    private var shownVerse: Verse? = null
    private var freshVerse = false                 // a new tab was opened: show the next verse once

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
        shownVerse?.let { v ->
            // Pinned at the bottom where it fits. With large text or the publisher's notice open,
            // it scrolls within half the page, so Bookmarks and the list stay in reach.
            startPage.addView(Ui.CappedScrollView(this, .5f).apply {
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    android.graphics.drawable.ColorDrawable(Ui.LINE), android.graphics.drawable.ColorDrawable(Ui.SAND),
                )).apply { setLayerInset(1, 0, dp(1), 0, 0) }
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    addView(Ui.verse(this@MainActivity, v, notice = ::openHere) { url -> openHere(url) })
                })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        if (!isOpen()) { drawWaiting(column); return }
        if (waiting) drawWaiting(column)
        if (settings.generalAccessGroup != null) column.addView(small(settings.accessStatus(generalPause)))
        val usage = store.usage()
        val order = StartOrder.of(Ui.prefs(this).getString(StartOrder.PREF, null))
        // The section chosen in Settings first, then the others. Frequent learns from history:
        // with history off it shows only when chosen first, to say how to turn it on.
        val sections = StartFirst.of(Ui.prefs(this).getString(StartFirst.PREF, null)).order().let { all ->
            all.filter { it != StartFirst.FREQUENT || it == all.first() || Ui.prefs(this).getBoolean("save-history", false) }
        }
        sections.forEachIndexed { i, section ->
            val first = i == 0
            if (!first) column.addView(View(this).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                topMargin = dp(18)
            })
            when (section) {
                StartFirst.BOOKMARKS -> drawBookmarks(column, order, usage, first, jumpToBookmarks)
                StartFirst.SITES -> drawChosenSites(column, order, usage, first)
                StartFirst.FREQUENT -> drawFrequent(column, first)
            }
        }
    }

    /** A section's heading: [first] at the top of the page, otherwise under the line before it. */
    private fun sectionHeading(view: View, first: Boolean) = view.apply {
        setPadding(paddingLeft, if (first) dp(8) else dp(14), paddingRight, paddingBottom)
    }

    private fun drawBookmarks(column: LinearLayout, order: StartOrder, usage: Usage, first: Boolean, jumpToBookmarks: Boolean) {
        val shown = order.sort(bookmarks.filter { policy.allowsPage(it.url) }, usage, { Usage.bookmark(it) }, { it.title })
        val bookmarksHeading = sectionHeading(Ui.endOfLine(this, heading("Bookmarks"), bookmarkButton("Add bookmark", ::addBookmark),
            maxEndFraction = .52f), first)
        column.addView(bookmarksHeading, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
        if (jumpToBookmarks) startList.post { startList.smoothScrollTo(0, bookmarksHeading.top) }
        if (shown.isEmpty()) column.addView(small("No bookmarks yet."))
        for (b in shown) {
            val remove = { toggleBookmark(b.url, b.title); drawStartPage() }
            val more = listOf("Rename" to { renameBookmark(b) }, "Remove bookmark" to remove)
            column.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(twoLines(b.title, b.url, { addressMenu(b.url, current?.temporaryContext, more) }) { openHere(b.url) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                // Rename and Remove alike: the same outline, so removing draws no more notice than renaming.
                addView(Ui.iconButton(this@MainActivity, R.drawable.ic_rename, "Rename bookmark ${b.title}", Ui.PAPER) { renameBookmark(b) },
                    LinearLayout.LayoutParams(dp(48), WRAP_CONTENT).apply { marginStart = dp(6) })
                addView(Ui.iconButton(this@MainActivity, R.drawable.ic_close, "Remove bookmark ${b.title}", Ui.PAPER) { remove() },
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
            waiting -> "Open now: the starting list"
            settings.usesStartingSites() -> "Starting sites"
            else -> "Sites you chose"
        }
        val folded = Ui.prefs(this).getBoolean(SITES_FOLDED, false)
        val places = settings.sites.filterNot { settings.explicitlyBlocks(Request.Site(it)) }.map { e ->
            Triple(Usage.site(e), e.host, "https://${e.host}/") to listOfNotNull(
                "and its subdomains".takeIf { e.subdomains }, settings.hours[Settings.show(e)]).joinToString(" · ")
        } + settings.pages.filterNot { settings.explicitlyBlocks(Request.Page(it)) }.map { p ->
            Triple(Usage.page(p), p.host, p.url) to listOfNotNull("only " + p.shown, settings.hours[p.url]).joinToString(" · ")
        }
        val count = if (places.size == 1) "1 site" else "${places.size} sites"
        // The heading and the order on the left, tapped to fold or open; Reorder at the end.
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(ROW_BLEED), dp(2), dp(ROW_BLEED), dp(2))
            isClickable = true; isFocusable = true
            background = Ui.rowPress(this@MainActivity)
            // Folded, one line: the title, then how many in grey. The chevron says it opens and closes.
            addView(heading("").apply {
                setPadding(0, 0, 0, 0)
                typeface = Typeface.DEFAULT
                text = android.text.SpannableStringBuilder().apply {
                    append(title, android.text.style.StyleSpan(Typeface.BOLD), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (folded) append("  $count", android.text.style.ForegroundColorSpan(Ui.GREY), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (folded) setSpan(android.text.style.RelativeSizeSpan(.75f), length - count.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                getDrawable(if (folded) R.drawable.ic_expand_more else R.drawable.ic_expand_less)?.mutate()?.let { icon ->
                    icon.setTint(Ui.GREY)
                    icon.setBounds(0, 0, dp(22), dp(22))
                    setCompoundDrawablesRelative(null, null, icon, null)
                    compoundDrawablePadding = dp(8)
                }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            if (!folded) addView(small(order.label + "."))
            contentDescription = "$title, $count"
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (folded) "Folded" else "Open"
            setOnClickListener {
                Ui.prefs(this@MainActivity).edit().putBoolean(SITES_FOLDED, !folded).apply()
                drawStartPage()
            }
        }
        val line = if (folded) head else Ui.endOfLine(this, head, bookmarkButton("Reorder", ::chooseStartOrder).apply {
            Ui.leadingIcon(this@MainActivity, this, R.drawable.ic_reorder, Ui.BLUE)
            compoundDrawablePadding = dp(6)
            contentDescription = "Reorder bookmarks and sites, now ${order.label.lowercase()}"
        }, maxEndFraction = .52f)
        column.addView(sectionHeading(LinearLayout(this).apply { addView(line, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }, first),
            rowParams(end = false).apply { if (!folded) bottomMargin = dp(4) })
        if (folded) return
        if (places.isEmpty()) column.addView(small("None yet. Open Settings › Allowlist to ask for a site."))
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
        column.addView(sectionHeading(heading("Frequent"), first))
        val prefs = Ui.prefs(this)
        if (!prefs.getBoolean("save-history", false)) {
            column.addView(small("Turn on Save browsing history in Settings & More › History, and the sites you come back to show here."))
            return
        }
        val items = store.frequent().top(java.time.LocalDate.now().toEpochDay()) { policy.allowsPage(it) }
        val undo = frequentUndo?.takeIf { (host, _) -> items.none { it.host == host } }
        if (items.isEmpty() && undo == null) column.addView(small("The sites you come back to show here."))
        items.forEachIndexed { i, item ->
            if (undo != null && undo.second == i) column.addView(frequentUndoLine(undo.first))
            val remove = "Remove from Frequent" to {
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
        small("$host won't show here until history is cleared.").apply { setPadding(0, dp(8), 0, dp(8)) },
        bookmarkButton("Undo") {
            store.updateFrequent { it.unhide(host) }
            frequentUndo = null
            drawStartPage()
        }.apply {
            setCompoundDrawablesRelative(null, null, null, null)
            contentDescription = "Undo: show $host in Frequent again"
        },
        maxEndFraction = .4f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    /** Reorder on the new-tab page: one order for bookmarks and the sites chosen, remembered. */
    private fun chooseStartOrder() {
        val now = StartOrder.of(Ui.prefs(this).getString(StartOrder.PREF, null))
        AlertDialog.Builder(this).setTitle("Order bookmarks and sites")
            .setSingleChoiceItems(StartOrder.entries.map { it.label }.toTypedArray(), now.ordinal) { dialog, which ->
                Ui.prefs(this).edit().putString(StartOrder.PREF, StartOrder.entries[which].pref).apply()
                dialog.dismiss()
                if (startPage.visibility == View.VISIBLE) drawStartPage()
            }.setNegativeButton("Cancel", null).show()
    }

    /** The first 48 hours: when the list opens, in one sentence, with the reasons it can take longer folded. */
    private fun drawWaiting(column: LinearLayout) {
        val left = Waiting.left(counter?.left ?: Waiting.MILLIS)
        column.addView(heading(if (counter?.afterReset == true) Reminders.RESET_TITLE else "The first ${Waiting.HOURS} hours"))
        if (counter?.afterReset == true) column.addView(body(Reminders.RESET_HELP))
        column.addView(body(
            if (counter?.afterReset == true) "Sites you approve can open after the wait. Time left: $left."
            else if (store.pending() != null) "Your list opens in $left. Until then, only the starting list below opens."
            else "Set up the list under ⋮ › Settings & More. It opens when the first ${Waiting.HOURS} hours are up, in $left. " +
                "Until then, only the starting list below opens."
        ))
        column.addView(small(Reminders.LONGER_SHORT).apply { setPadding(0, dp(10), 0, 0) })
        column.addView(Ui.foldText(this, "Why it can take longer", Reminders.LONGER))
        column.addView(Ui.foldText(this, "Why there's a wait", Reminders.wait(afterReset = counter?.afterReset == true)))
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
        val listed = Allowlist.parseAddress(input)?.let { settings.listsAddress(it.url) } == true
        openHere(search.destination(input, policy.generalAccessOpen() && !listed))
    }

    private fun stopLoading(tab: Tab) {
        if (tab !== current || !tab.canStop) return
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
            a == null -> block(tab, input, "That isn't a web address.")
            !isOpen() -> showStartPage(true)
            !policy.allowsPage(a.url) -> block(tab, shortly(a.url), url = a.url)
            else -> tab.session?.let { session ->
                tab.restoreUrl = null
                // Keep the requested address even in a background tab until Gecko commits it.
                if (tab == current && tab.url == null) geckoView.coverUntilFirstPaint(Ui.PAPER)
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
        tab: Tab, what: String, why: String = "Not on the list.", url: String? = null, unsafe: Boolean = false,
        retry: Boolean = false,
    ) = runOnUiThread {
        forgetTabPreview(tab)
        tab.unsafe = unsafe
        val problem = url?.takeIf { !unsafe }?.let(policy::pageProblem)
        val reason = problem ?: why
        tab.offerRetry = retry && !unsafe && problem == null
        val opening = url?.takeIf { !unsafe }?.let(policy::nextOpening)?.let { Ui.nextOpening(this, it) }
        tab.blocked = listOfNotNull(reason.takeIf(String::isNotEmpty), opening, what).joinToString("\n\n")
        if (tab.blockedUrl != url) tab.askNote = ""
        tab.blockedUrl = url
        tab.start = false
        tab.loadProgress = null
        tab.requested = null
        tab.awaitingStart = false
        if (tab == current) {
            historyPicker?.dismiss()
            closeFind()
            drawLoadProgress()
            startPage.visibility = View.GONE
            drawBlockReason(tab)
            noticePage.visibility = View.VISIBLE
            drawAsk(tab)
            showAddress(if (why.isEmpty()) "" else url ?: what)
        }
    }

    /**
     * Under "Not on the list": Ask for page, Ask for host and Ask for site. Only the PIN changes the
     * list, so they ask: the request waits under Settings › Admin › Requests for one tap to approve,
     * as Ask for a site does. No page button on a site's front page (that page would be the whole
     * site), and no separate host button unless the whole site is wider ([Request.siteOf]).
     */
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
            askBox.addView(Ui.button(this, "Try again") {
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
        if (tab.blocked == null || host == null || !isOpen() || policy.restriction(url) != null ||
            settings.listsAddress(url)) { askBox.visibility = View.GONE; return }
        askBox.visibility = View.VISIBLE
        val page = Request.pageOf(url)
        val site = Request.siteOf(url)
        val asked = store.requests()
        askBox.addView(TextView(this).apply {
            text = Ui.menuReference(this@MainActivity,
                "Should it be on the list? Ask for it here. It waits under ⋮ › Settings & More › Admin › Requests until it's approved with the PIN.",
                15f, Ui.GREY)
            textSize = 15f; setTextColor(Ui.GREY); setPadding(0, dp(28), 0, dp(8))
        })
        fun line(label: String, r: Request, what: String, color: Int) {
            val done = r in asked
            askBox.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(Ui.button(this@MainActivity, if (done) "Asked ✓" else label) { ask(tab, r) }.apply {
                    background = Ui.rounded(this@MainActivity, Ui.PAPER, stroke = color)
                    setTextColor(color); setTypeface(typeface, Typeface.BOLD)
                    minWidth = dp(124); isEnabled = !done; alpha = if (done) .6f else 1f
                    contentDescription = if (done) "$label: already asked" else "$label: $what"
                })
                addView(TextView(this@MainActivity).apply { text = what; textSize = 15f; setTextColor(Ui.INK) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            })
        }
        // Narrowest first. The host has its own button only when the whole site is wider
        // (read.csbible.com within csbible.com); otherwise the host is the site.
        if (page != null) line("Ask for page", page, "Only this page: ${page.page.host}${page.page.shown}", Ui.GREEN)
        if (site != null) {
            line("Ask for host", host, "All of ${host.entry.host} and its subdomains", Ui.BLUE)
            line("Ask for site", site, "All of ${site.entry.host} and its subdomains", Ui.BLUE)
        } else line("Ask for site", host, "All of ${host.entry.host} and its subdomains", Ui.BLUE)
        if (tab.askNote.isNotEmpty()) askBox.addView(TextView(this).apply {
            text = tab.askNote; textSize = 15f; setTextColor(Ui.INK); setPadding(0, dp(10), 0, 0)
        })
    }

    private fun ask(tab: Tab, r: Request) {
        val asked = store.requests()
        val problem = Request.problem(r, asked, store.pending() ?: store.settings())
        tab.askNote = problem ?: run {
            store.saveRequests(asked + r)
            "Asked for " + (if (r is Request.Page) "this page" else "all of ${r.name}") + ". It's waiting for the PIN."
        }
        if (tab == current) drawAsk(tab)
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
            .setTitle(if (forward) "Later pages" else "Earlier pages")
            .setNegativeButton("Cancel", null).create()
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
            media = { tab.media },
            handOver = { if (geckoView.session === session) geckoView.releaseSession(); showVideoAway() },
            returned = { shown -> broughtBack(session, shown) },
        )
        fullScreenVideoSize = null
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
        if (wholeScreenOn == on) return
        wholeScreenOn = on
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = if (Build.VERSION.SDK_INT >= 31) WindowInsetsController.BEHAVIOR_DEFAULT
                else WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") window.decorView.run {
            if (on) {
                barsBefore = systemUiVisibility
                systemUiVisibility = barsBefore or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else systemUiVisibility = barsBefore
        }
        if (Build.VERSION.SDK_INT in 28..34) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (on && videoFill.on) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        barArea.visibility = if (on) View.GONE else View.VISIBLE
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
        showNotice("Playing in the small window.")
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
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, "More options"))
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
        started = true
    }

    override fun onStop() {
        super.onStop()
        started = false
        if (!::webDownloads.isInitialized) return
        // The video window covers the browser now: it's as usual underneath, for when it's back.
        if (FullScreenVideo.lent?.window() != null) wholeScreen(false)
        recentlyClosedDialog?.dismiss()
        historyPicker?.dismiss()
        tabDrag.cancel()
        saveTabs()
        reader?.dismiss()
        webDownloads.dismiss()
        if (tabSearch != null) {
            tabSearch?.dismiss()
            tabSearch = null
            closeFind()
        }
    }

    /**
     * The whole app off the screen (Home, another app, the screen off): the tab pictures go. Not for
     * its own screens over this one (History, Settings & More), which come straight back to the tabs:
     * those used to clear them too, as this was done whenever the browser screen was covered.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) tabPreviews?.clear()
    }

    override fun onDestroy() {
        if (!::webDownloads.isInitialized) { super.onDestroy(); return }
        scheduleTimer.removeCallbacks(scheduleTick)
        recentTabTimer.removeCallbacks(expireRecentTabs)
        tabPreviews?.clear()
        if (settings.hasSchedules()) unregisterReceiver(clockChanges)
        if (isFinishing) recentTabs.endSession()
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
        private const val EXTRA_WEB_LINK = "allowlist.webLink"
        private const val AFTER_TURN = 700L   // ms: a screen turning takes about half a second
        private const val WHOLE_SCREEN_WAIT = 600L   // ms at most for the page's whole screen before its window opens
        private const val PAGE_RESIZED = 150L   // ms for the page to take its new size
        private const val OPENED_BEHIND_MS = 6_000   // ms for "Opened in a new tab · Switch to it"
        // Settings › Browser › Privacy, read as each page opens: both on unless switched off.
        const val SKIP_REDIRECTS = "skip-redirects"
        const val REMOVE_TRACKING = "remove-tracking"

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
