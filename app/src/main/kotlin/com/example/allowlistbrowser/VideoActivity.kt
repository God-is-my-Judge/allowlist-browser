package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Rational
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import java.lang.ref.WeakReference

/**
 * A page's full-screen video, in a window of its own over the browser ([FullScreenVideo]): its
 * video's full-screen button. Android's bars go, the screen turns sideways for a wide video unless
 * Android's auto-rotate is off, and the screen stays on while it plays. Back leaves full screen.
 * Spreading two fingers zooms the video to fill the screen ([VideoFill]). Leaving for Home or
 * another app while it plays takes the video into picture-in-picture ([updatePip]): Android
 * gives it a task of its own, so the browser stays in recent apps, and its other tabs can be used
 * while the video plays on.
 */
open class VideoActivity : Activity() {
    private var lent: FullScreenVideo.Lent? = null
    private lateinit var content: FrameLayout
    private lateinit var geckoView: GeckoView
    private var videoSize: Pair<Int, Int>? = null  // its video's picture size, when the page said
    private var videoBars = 0.0                    // the black bars its picture carries (VideoWindow)
    private var inPip = false
    private var started = false                    // between onStart and onStop
    private var resumed = false
    private var keptActive = false                 // runs on with the screen off (see updateKeepActive)
    private var pinnedSurface: SurfaceView? = null // the page's surface, held at full size in the small window
    private var pinnedSize: Pair<Int, Int>? = null
    private val pipEntry = VideoPipEntry()
    private var switchSource: VideoActivity? = null
    private var waitingForPipSize = false
    private var leavingFullScreen = false

    /** In front and full screen: not the small window, and not on its way out. */
    private val shown get() = resumed && !inPip && !isFinishing

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nothing to show: the page left full screen before this opened, or the app was restarted.
        val lent = FullScreenVideo.lent?.takeIf { it.session.isOpen } ?: return finishAndClose()
        val source = lent.window()
        if (this is AppSwitchVideoActivity) {
            // AndroidX's app-switch approach. Only a fresh, separate video task may move
            // behind the app the user picked. Keep ownership with the old window until entry succeeds.
            if (source == null || !isTaskRoot || taskId == source.taskId ||
                !source.canTransfer(switchId())) return finishAndClose()
            // Hide the whole window, including Gecko's separate video surface and the black
            // background. A translucent theme alone lets both flash over the chosen app.
            waitingForPipSize = true
            window.attributes = window.attributes.apply { alpha = 0f }
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else withoutAnimation()
            switchSource = source
        } else {
            if (source != null) return finishAndClose()
            this.lent = lent
            lent.window = WeakReference(this)
        }
        videoSize = lent.size
        videoBars = lent.bars
        keptActive = true   // the browser kept the page running while it moved here
        // A temporary tab's video stays out of the recent-apps screen, as the browser keeps the tab.
        if (lent.temporary) {
            if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
            else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        window.decorView.setBackgroundColor(Color.BLACK)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        content = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        geckoView = GeckoView(this)
        // Game view owns its pinch and always starts with the complete 16:9 surface.
        val display = if (lent.fitted) DesktopFrame(geckoView).apply { fitted = true } else geckoView
        content.addView(display, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // The small window takes the page's shape once full screen has settled (bars gone, phone turned).
        geckoView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (!inPip && (r - l != or - ol || b - t != ob - ot)) updatePip()
        }
        // The small window resized (a pinch, or Android settling it): the page fits it again.
        content.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (inPip && (r - l != or - ol || b - t != ob - ot)) content.post { fitPipPage() }
        }
        if (Build.VERSION.SDK_INT >= 30) content.setOnApplyWindowInsetsListener { v, insets ->
            // Zoomed to fill, every pixel, the strip beside the camera too; the whole picture keeps
            // clear of the camera (fitCutout). Bars brought back by a swipe lie over the video, not
            // beside it, and go again shortly.
            val cutout = if (this.lent?.fill?.on == true) android.graphics.Insets.NONE
                else insets.getInsets(WindowInsets.Type.displayCutout())
            v.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
            content.removeCallbacks(hideBarsAgain)
            if (insets.isVisible(WindowInsets.Type.statusBars()) || insets.isVisible(WindowInsets.Type.navigationBars()))
                content.postDelayed(hideBarsAgain, 3000)
            WindowInsets.CONSUMED
        }
        setContentView(content)
        // The page moves here once this window is laid out, at the size it had full screen in the
        // browser: it never sees its size jump on the way.
        geckoView.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (r <= l || b <= t) return
                v.removeOnLayoutChangeListener(this)
                v.post { takePage() }
            }
        })
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leaveFullScreen() }
        }
        if (switchSource != null) {
            // Don't ask Android to rotate or show this window over the chosen app.
            if (!moveTaskToBack(true)) finishAndClose()
            return
        }
        systemBars()
        fitCutout()
        turnForVideo()
        keepScreenOn()
        updatePip()
    }

    /** The browser lets go of the page, and this window shows it. */
    private fun takePage() {
        val lent = lent ?: return
        if (geckoView.session != null) return
        if (this !is AppSwitchVideoActivity) lent.handOver()
        if (!lent.session.isOpen) return returnToBrowser()
        geckoView.setSession(lent.session)
        updateKeepActive()
        updatePip()
    }

    // ---- what the browser tells this window --------------------------------------------------

    /**
     * The page says what picture size its shown video has: the window takes that shape, now if it's
     * the small window (the next video may be upright), and the screen turns for it in full screen.
     */
    fun videoShape(size: Pair<Int, Int>, bars: Double) {
        if (videoSize == size && videoBars == bars) return
        videoSize = size
        videoBars = bars
        turnForVideo()
        updatePip()
        if (inPip) fitPipPage()
    }

    /** Its player started or stopped. */
    fun playingChanged() {
        if (lent?.playing != true) pipEntry.cancel()
        keepScreenOn()
        updateKeepActive()
        updatePip()
    }

    /**
     * Lets go of the page for the browser, and closes. True if this was in front, full screen (the
     * browser then shows the page's tab).
     */
    fun giveBack(): Boolean {
        val lent = lent ?: return false
        val wasShown = shown
        this.lent = null
        content.removeCallbacks(hideBarsAgain)
        content.removeCallbacks(notLeaving)
        pinnedSurface?.holder?.setSizeFromLayout()
        pinnedSurface = null
        pinnedSize = null
        lent.fill.pip = false
        // Still kept running as it moves (the browser decides then): it isn't hidden on the way, so a
        // site such as YouTube doesn't pause.
        if (lent.session.isOpen) FullScreenVideo.keepActive(lent.session, true)
        keptActive = false
        geckoView.releaseSession()
        if (lent.window() === this) lent.window = null
        if (!isFinishing) {
            // Android 11 and earlier leave a window expanded from the small window in a task of its
            // own: closing it would show whatever was behind, so the browser comes forward instead.
            if (wasShown && isTaskRoot) startActivity(MainActivity.launcherIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            withoutAnimation()
        }
        return wasShown
    }

    /** Lets go of the page by itself, and tells the browser. */
    private fun returnToBrowser() {
        val lent = lent ?: return
        val wasShown = giveBack()
        lent.returned(wasShown)
    }

    // ---- leaving -------------------------------------------------------------------------------

    /** Back: the page leaves full screen, and the browser takes it back when it has ([FullScreenVideo]). */
    private fun leaveFullScreen() {
        val session = lent?.session ?: return finishAndClose()
        if (!session.isOpen) return returnToBrowser()
        leavingFullScreen = true
        updatePip()
        session.exitFullScreen()
        content.removeCallbacks(notLeaving)
        content.postDelayed(notLeaving, LEAVE_WAIT)
    }

    /** A page that doesn't leave full screen when asked still goes back to the browser. */
    private val notLeaving = Runnable { returnToBrowser() }

    private fun finishAndClose() { finish(); withoutAnimation() }

    @Deprecated("Used only below Android 13; newer versions use the callback in onCreate.")
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() = leaveFullScreen()

    /** The small window's ✕: the video stops, and the page goes back to the browser out of full screen. */
    private fun dismiss() {
        val lent = lent ?: return
        lent.media()?.pause()
        if (lent.session.isOpen) runCatching { lent.session.exitFullScreen() }
        returnToBrowser()
    }

    private fun withoutAnimation() {
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    // ---- the screen --------------------------------------------------------------------------

    /**
     * Android's bars hidden. From Android 12 one swipe up from the bottom goes home (into the small
     * window) rather than first bringing the bars back, so the page never gets that swipe: YouTube
     * would take it to open its list of videos up next. A swipe down from the top shows the bars
     * over the video, without resizing the page, until [hideBarsAgain].
     */
    private fun systemBars() {
        content.removeCallbacks(hideBarsAgain)
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = if (Build.VERSION.SDK_INT >= 31) WindowInsetsController.BEHAVIOR_DEFAULT
                else WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") window.decorView.run {
            systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private val hideBarsAgain = Runnable {
        if (!inPip && Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    // Back from the small window, a dialog or another app: Android may have shown the bars again.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 11 on; earlier, the sticky full-screen flags stay set by themselves.
        if (hasFocus && lent != null && !inPip && Build.VERSION.SDK_INT >= 30) systemBars()
    }

    /**
     * Sideways for a wide video; otherwise however the phone is held (and its rotation setting
     * allows). With auto-rotate off the screen stays as it is, so a wide video can be watched
     * upright, zoomed to fill on its middle.
     */
    private fun turnForVideo() {
        val lent = lent ?: return
        if (inPip) return
        if (lent.rotation != DesktopRotation.PHONE || lent.fitted) {
            requestedOrientation = lent.rotation.orientation
            lent.turned = false
            return
        }
        val sideways = VideoWindow.landscape(videoSize) && !rotationLocked()
        requestedOrientation = if (sideways) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        lent.turned = sideways
    }

    private fun rotationLocked() =
        android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 1) == 0

    /** Auto-rotate turned on or off during the video turns the screen at once. */
    private val rotationSetting = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { turnForVideo() }
    }

    private fun keepScreenOn() {
        if (lent?.playing == true) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /**
     * The engine treats a page whose view goes as hidden, and sites such as YouTube pause themselves
     * then. Its view goes for a moment as this window shrinks to the small one, so while this window
     * is on screen a video that's playing, and the small window, are kept running.
     *
     * Background play: only while on screen. Once this window is out of sight ([onStop]: the screen
     * went off) the page is told so, as any browser tells it ([pageOffScreen]); nothing here keeps
     * it running then, even if its video is started again from the lock screen.
     */
    private fun updateKeepActive() {
        val lent = lent ?: return
        val keep = lent.session.isOpen && started && (inPip || lent.playing)
        if (keep == keptActive) return
        if (lent.session.isOpen) FullScreenVideo.keepActive(lent.session, keep)
        keptActive = keep
    }

    /**
     * Background play: the page stops running as though on screen, and is hidden, as any page off
     * screen is. Its sound goes on (Settings › Music) unless the site pauses itself now, as YouTube
     * does for viewers without Premium; this browser doesn't hide the screen being off to stop that.
     */
    private fun pageOffScreen(session: GeckoSession) {
        keptActive = false
        if (!session.isOpen) return
        FullScreenVideo.keepActive(session, false)
        if (!started) session.setActive(false)
    }

    // ---- zoom to fill ------------------------------------------------------------------------

    /**
     * Spreading two fingers makes the video cover the whole screen, its edges trimmed; pinching them
     * together shows the whole picture again ([VideoFill]). The two fingers are the browser's, not
     * the page's: the page's touch is cancelled when the second finger lands, so it neither zooms
     * the page nor presses the player's buttons.
     */
    private val fillPinch by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var total = 1f
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { total = 1f; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean { total *= detector.scaleFactor; return true }
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                if (total > 1.1f) setVideoFill(true) else if (total < 0.9f) setVideoFill(false)
            }
        }).apply { isQuickScaleEnabled = false }   // double taps belong to the player (YouTube seeks with them)
    }
    private var pinching = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (inPip || lent == null || lent?.fitted == true) {
            pinching = false
            return super.dispatchTouchEvent(event)
        }
        fillPinch.onTouchEvent(event)
        if (!pinching && event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            pinching = true
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
        if (!pinching) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false
        return true
    }

    private fun setVideoFill(on: Boolean) {
        val fill = lent?.fill ?: return
        if (fill.on == on) return
        fill.set(on)
        fitCutout()
    }

    /**
     * Zoomed to fill, the video uses every pixel, the strip beside the camera too. Showing the whole
     * picture, it keeps clear of the camera.
     */
    private fun fitCutout() {
        val under = lent?.fill?.on == true
        if (Build.VERSION.SDK_INT in 28..34) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (under) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        content.requestApplyInsets()
    }

    // ---- picture in picture ------------------------------------------------------------------

    /** A video that's playing can become a picture-in-picture window. */
    private fun pipReady() = lent?.fitted != true && !leavingFullScreen && !isFinishing && lent?.playing == true &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /**
     * The small window has the video's shape, and grows from where the video is on the screen. In
     * the window the page shows its video whole and centred, and [fitPipPage] makes it cover the
     * window, so there are no bars.
     */
    private fun pipParams(): PictureInPictureParams {
        val page = pinnedSize ?: (geckoView.width to geckoView.height).takeIf { it.first > 0 && it.second > 0 }
        val (w, h) = videoSize?.let { VideoWindow.ratio(it, videoBars) } ?: VideoWindow.ratio(page)
        return PictureInPictureParams.Builder().setAspectRatio(Rational(w, h)).apply {
            // Android's automatic PiP controls omit custom media actions such as Back 15.
            setActions(MediaService.videoActions(this@VideoActivity, lent?.media?.invoke()))
            if (page != null && videoSize != null && !inPip) {
                val at = IntArray(2).also { geckoView.getLocationInWindow(it) }
                val v = VideoWindow.videoInPage(page, videoSize, videoBars)
                setSourceRectHint(android.graphics.Rect(at[0] + v.left, at[1] + v.top, at[0] + v.right, at[1] + v.bottom))
            }
            if (Build.VERSION.SDK_INT >= 31) {
                setAutoEnterEnabled(pipReady())
                setSeamlessResizeEnabled(false)   // a video: Android cross-fades it as the window resizes
            }
        }.build()
    }

    /** Android 12 on shrinks to the window by itself on the swipe home, when told it may. */
    internal fun updatePip() {
        if (lent == null || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    // Android 12+ normally enters automatically for Home. A horizontal switch or choosing
    // another task from Overview can instead deliver a leave hint and refuse in-place PiP.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val id = pipEntry.onLeave(
            ready = shown && pipReady() && !isInPictureInPictureMode && !isChangingConfigurations,
            sdk = Build.VERSION.SDK_INT, requestId = SystemClock.elapsedRealtimeNanos(),
        ) {
            pinPage(true)
            runCatching { enterPictureInPictureMode(pipParams()) }.getOrNull()
        } ?: return
        if (!canTransfer(id)) return
        // Start as part of this user action while the outgoing activity is still in front.
        val intent = Intent(this, AppSwitchVideoActivity::class.java).putExtra(SWITCH_REQUEST, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val options = ActivityOptions.makeCustomAnimation(this, 0, 0)
        runCatching { startActivity(intent, options.toBundle()) }.onFailure { pipEntry.cancel() }
    }

    private fun switchId() = intent.getLongExtra(SWITCH_REQUEST, 0L)

    private fun canTransfer(id: Long): Boolean {
        val video = lent ?: return false
        if (!pipEntry.matches(id) || !started || inPip || isInPictureInPictureMode ||
            !pipReady() || pinnedSize == null || !video.session.isOpen || geckoView.session !== video.session ||
            FullScreenVideo.lent !== video || video.window() !== this) return false
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        @Suppress("DEPRECATION")
        return getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_PICTURE_IN_PICTURE, applicationInfo.uid, packageName,
        ) == AppOpsManager.MODE_ALLOWED
    }

    /** Move the already playing session, including its held drawing size. Never issue Play. */
    private fun acceptSwitch(source: VideoActivity): Boolean {
        if (source.resumed || !source.canTransfer(switchId())) return false
        val video = source.lent ?: return false
        val size = source.pinnedSize ?: return false
        source.pipEntry.cancel()
        if (!holdSurface(size)) return false
        if (!runCatching { enterPictureInPictureMode(source.pipParams()) }.getOrDefault(false)) return false
        inPip = true
        lent = video
        video.window = WeakReference(this)
        source.lent = null
        source.content.removeCallbacks(source.hideBarsAgain)
        source.geckoView.releaseSession()
        source.finishAndClose()
        content.post { fitPipPage() }
        return true
    }

    override fun onPictureInPictureUiStateChanged(pipState: android.app.PictureInPictureUiState) {
        if (Build.VERSION.SDK_INT >= 31) super.onPictureInPictureUiStateChanged(pipState)
        if (Build.VERSION.SDK_INT >= 35 && pipState.isTransitioningToPip && pipReady()) pinPage(true)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (lent == null) return
        // From Recents, Android can report PiP before onPause, especially after expanding it.
        if (isInPictureInPictureMode && !inPip) pinPage(true)
        inPip = isInPictureInPictureMode
        if (inPip) {
            pipEntry.cancel()
            content.post { fitPipPage() }
        } else {
            pinPage(false)
            // Still started: the expand button, and the page is back as it was. Stopped: the ✕.
            if (!started) { dismiss(); return }
            if (this is AppSwitchVideoActivity && Build.VERSION.SDK_INT >= 31) {
                revealSwitchWindow()
                setTranslucent(false)
                fitCutout()
            }
            // Full screen again, without Android's bars that came back with the window.
            systemBars()
            turnForVideo()
        }
        keepScreenOn()
        updateKeepActive()
    }

    /**
     * In the small window the page keeps its full-screen size: its drawing surface is held at that
     * size and Android scales the picture down. The page never sees its window get small, so sites
     * such as YouTube don't leave full screen and pause, as they do when their window shrinks.
     * Pinned once, before the window shrinks; let go when it closes or expands. While pinned the
     * page shows only its video, without the player's buttons or lists over it ([VideoFill.pip]).
     */
    private fun pinPage(on: Boolean) {
        val fill = lent?.fill ?: return
        fill.pip = on
        if (!on) {
            val surface = pinnedSurface
            val held = pinnedSize
            pinnedSurface = null
            pinnedSize = null
            (geckoView.layoutParams as? FrameLayout.LayoutParams)?.takeIf { it.width != MATCH_PARENT || it.height != MATCH_PARENT }
                ?.let { geckoView.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT) }
            surface?.let { releaseWhenFull(it, held) }
            return
        }
        if (pinnedSurface != null || inPip || geckoView.width == 0 || geckoView.height == 0) return
        holdSurface(geckoView.width to geckoView.height)
    }

    private fun holdSurface(size: Pair<Int, Int>): Boolean {
        val surface = (0 until geckoView.childCount).map(geckoView::getChildAt)
            .firstOrNull { it is SurfaceView } as? SurfaceView ?: return false
        surface.holder.setFixedSize(size.first, size.second)
        pinnedSurface = surface
        pinnedSize = size
        return true
    }

    /**
     * Back from the small window, the page lets go of its held size only once it's laid out full
     * size again, so it never sees the small window's size on the way: the engine could miss the
     * size after that one and leave the bottom of the screen black. After a second and a half it
     * lets go anyway. Screen off and on again, the page is already full size and lets go at once.
     */
    private fun releaseWhenFull(surface: SurfaceView, held: Pair<Int, Int>?) {
        fun full() = !inPip && held != null &&
            VideoWindow.isFullSize(geckoView.width, geckoView.height, held.first, held.second)
        var done = false
        var listener: View.OnLayoutChangeListener? = null
        val release = Runnable {
            if (done) return@Runnable
            done = true
            listener?.let(geckoView::removeOnLayoutChangeListener)
            if (pinnedSurface == null) surface.holder.setSizeFromLayout()   // unless held again meanwhile
        }
        if (held == null || full()) { release.run(); return }
        listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (full()) geckoView.post(release) }
        geckoView.addOnLayoutChangeListener(listener)
        geckoView.postDelayed(release, 1500)
    }

    /**
     * In the small window: the page, held at its full-screen size, is laid out larger than the
     * window and centred, scaled evenly so its video covers the window ([VideoWindow.pageInWindow]).
     * The rest of the page falls outside the window.
     */
    private fun fitPipPage() {
        val page = pinnedSize ?: return
        if (!inPip || content.width == 0 || content.height == 0) return
        if (waitingForPipSize && Build.VERSION.SDK_INT >= 31) {
            // The mode change can arrive while the window still fills the display. Both the
            // mode callback and the next layout call fitPipPage, in either order.
            if (!isInPictureInPictureMode) return
            val full = windowManager.maximumWindowMetrics.bounds
            if (VideoWindow.isFullSize(content.width, content.height, full.width(), full.height())) return
            revealSwitchWindow()
        }
        val (w, h) = VideoWindow.pageInWindow(page, videoSize, content.width to content.height, videoBars)
        val now = geckoView.layoutParams as? FrameLayout.LayoutParams
        if (now != null && now.width == w && now.height == h && now.gravity == Gravity.CENTER) return
        geckoView.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }

    private fun revealSwitchWindow() {
        if (!waitingForPipSize) return
        waitingForPipSize = false
        window.attributes = window.attributes.apply { alpha = 1f }
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        switchSource?.let { source ->
            switchSource = null
            if (!acceptSwitch(source)) return finishAndClose()
        }
        started = true
        lent?.visible = true
        contentResolver.registerContentObserver(
            android.provider.Settings.System.getUriFor(android.provider.Settings.System.ACCELEROMETER_ROTATION), false, rotationSetting,
        )
        if (lent != null) { updateKeepActive(); turnForVideo() }
    }

    override fun onResume() {
        super.onResume()
        pipEntry.cancel()
        resumed = true
        if (!inPip) pinPage(false)   // paused without becoming the small window (the screen went off)
    }

    override fun onPause() {
        resumed = false
        // Leaving a playing video: Android is about to shrink this window to the small one.
        if (pipReady()) pinPage(true)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        pipEntry.cancel()
        if (!started) return
        started = false
        lent?.visible = false
        contentResolver.unregisterContentObserver(rotationSetting)
        // Background play: this window is out of sight (the screen went off, or the small window's
        // ✕), so the page is told it's hidden. A site that pauses itself then, as YouTube does
        // without Premium, pauses. The small window on screen over another app isn't stopped, so it plays on.
        lent?.let { pageOffScreen(it.session) }
    }

    override fun onDestroy() {
        // Closed without giving the page back: Android closed it, or a link brought the browser over it.
        returnToBrowser()
        super.onDestroy()
    }

    private companion object {
        const val SWITCH_REQUEST = "video-switch-request"
        const val LEAVE_WAIT = 1500L   // ms for a page to leave full screen when Back asks
    }
}

/** A translucent launch lets Android finish showing the chosen app while the video enters PiP. */
class AppSwitchVideoActivity : VideoActivity()
