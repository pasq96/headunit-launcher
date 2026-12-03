package com.pasq96.headunit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.util.Log
import android.os.PowerManager
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.pasq96.headunit.data.DockPos
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.embed.Embedder
import com.pasq96.headunit.system.Mirroring
import com.pasq96.headunit.ui.DockHandle
import com.pasq96.headunit.ui.DockLayer
import com.pasq96.headunit.ui.ShieldTile
import com.pasq96.headunit.ui.OverlayLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Hosts the dock and the panels (drawer, tools, settings) as overlay windows: with freeform apps the system draws those
 * windows above the launcher, so inline UI would disappear behind the map. Overlay windows are never focusable, which keeps
 * hardware keys flowing to the focused app / media session.
 */
class OverlayService : Service() {
    private val owner = ViewOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wm: WindowManager
    private val hub get() = (application as HeadUnitApp).hub
    private var dockView: ComposeView? = null
    private var panelView: View? = null
    private var brightView: View? = null
    private val shieldViews = HashMap<Int, Pair<ComposeView, String>>()

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!wanted(this)) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        owner.create()
        wm = getSystemService(WindowManager::class.java)
        startForeground(NOTIFICATION_ID, notification())
        // the overlay compose tree sleeps with the screen: no sensor polling or recomposition while the unit is off
        owner.setActive(getSystemService(PowerManager::class.java).isInteractive)
        ContextCompat.registerReceiver(this, screenRx, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { hub.loadedPrefs.map { Triple(it.dockOverlay, it.dock, it.dockDp) }.distinctUntilChanged().collect { updateDock(hub.prefs.value) } }
        scope.launch { snapshotFlow { hub.hasOverlay() }.collect { updatePanels(it) } }
        watchForeground()
        scope.launch { hub.reversing.collect { reversing = it; updateDock(hub.prefs.value); updatePanels(hub.hasOverlay()); updateShields() } }
        scope.launch { snapshotFlow { hub.brightOverride }.collect { updateBrightness(it) } }
        scope.launch { hub.loadedPrefs.map { listOf(it.embedWindows, it.panels, it.navPkg, it.mediaPkg, it.mediaMode) }.distinctUntilChanged().collect { updateShields() } }
        scope.launch { snapshotFlow { Triple(hub.homeVisible, hub.hasOverlay(), hub.navRect to hub.mediaRect) }.debounce(100).collect { updateShields() } }
    }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { owner.setActive(i.action == Intent.ACTION_SCREEN_ON) }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenRx) }
        dockView?.let { runCatching { wm.removeView(it) } }
        handleView?.let { runCatching { wm.removeView(it) } }
        brightView?.let { runCatching { wm.removeView(it) } }
        panelView?.let { runCatching { wm.removeView(it) } }
        shieldViews.values.forEach { runCatching { wm.removeView(it.first) } }; shieldViews.clear()
        dockView = null; panelView = null
        hub.dockInOverlay = false; hub.overlayInWindow = false
        scope.cancel()
        owner.destroy()
        super.onDestroy()
    }

    @Volatile private var dockHidden = false
    private var reversing = false
    @Volatile private var peekUntil = 0L
    private var handleView: ComposeView? = null

    /** Edge tab while the dock is hidden; a tap or a swipe from the edge shows the dock for [PEEK_MS]. */
    private fun updateHandle(p: Prefs, show: Boolean) {
        if (!show) { handleView?.let { runCatching { wm.removeView(it) } }; handleView = null; return }
        val d = resources.displayMetrics.density
        val long = (220 * d).roundToInt(); val thick = (36 * d).roundToInt()
        val lp = when (p.dock) {
            DockPos.BOTTOM -> params(long, thick, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            DockPos.LEFT -> params(thick, long, Gravity.START or Gravity.CENTER_VERTICAL)
            DockPos.RIGHT -> params(thick, long, Gravity.END or Gravity.CENTER_VERTICAL)
        }
        val v = handleView
        if (v == null) {
            val nv = composeView { DockHandle(p.dock != DockPos.BOTTOM, if (p.dock == DockPos.RIGHT) -1 else 1) { peekUntil = System.currentTimeMillis() + PEEK_MS; dockHidden = false; updateDock(hub.prefs.value); scope.launch { delay(PEEK_MS + 100); applyDockVisibility() } } }
            if (tryAdd(nv, lp)) handleView = nv
        } else runCatching { wm.updateViewLayout(v, lp) }
    }

    /** The dock steps aside while one of the chosen apps or a phone-mirroring app (CarPlay / Android Auto / Link, own bottom bar) is in front. */
    private var fgPkg: String? = null

    /** Dock visibility from the last known foreground app; also run the instant the launcher itself comes back. */
    private fun applyDockVisibility() {
        val p = hub.prefs.value
        var hide = false
        if (p.dockOverlay && p.dockHideFull && hub.screenOn) {
            val cur = fgPkg
            // any app that took the screen over from the launcher hides the dock, plus the listed ones even when the launcher is still visible
            val fullscreen = !hub.homeVisible && cur != null && cur != packageName
            hide = (fullscreen || cur in p.dockHideApps || cur in Mirroring.PACKAGES) && System.currentTimeMillis() > peekUntil
        }
        if (hide != dockHidden) { Log.i("HUDock", "fg=$fgPkg hide=$hide"); dockHidden = hide; updateDock(p) }
    }

    private fun watchForeground() = scope.launch {
        launch { snapshotFlow { hub.homeVisible }.collect { if (it) fgPkg = packageName; applyDockVisibility() } }
        // the shared tracker in the hub does the usage-event reads; here only its result is applied
        launch { hub.tracker.resumes.collect { hub.tracker.top?.let { top -> fgPkg = top }; applyDockVisibility() } }
        launch { snapshotFlow { hub.screenOn }.collect { applyDockVisibility() } }
        launch { hub.loadedPrefs.map { Triple(it.dockOverlay, it.dockHideFull, it.dockHideApps) }.distinctUntilChanged().collect { applyDockVisibility() } }
    }

    private fun updateDock(p: Prefs) {
        if (!hub.prefsLoaded) return   // defaults would add a dock that is removed again a moment later (visible flicker)
        if (reversing) {
            // camera view: nothing of ours may sit above it; the dock stays "owned" so the in-activity one does not show
            dockView?.let { runCatching { wm.removeView(it) } }
            dockView = null
            updateHandle(p, false)
            return
        }
        if (dockHidden && p.dockOverlay) {
            // hidden but still "owned" by the service, so the in-activity dock does not pop up behind it
            dockView?.let { runCatching { wm.removeView(it) } }
            dockView = null
            updateHandle(p, true)
            return
        }
        updateHandle(p, false)
        if (!p.dockOverlay) {
            dockView?.let { runCatching { wm.removeView(it) } }
            dockView = null; hub.dockInOverlay = false
            return
        }
        val px = (p.dockDp * resources.displayMetrics.density).roundToInt()
        val lp = when (p.dock) {
            DockPos.BOTTOM -> params(WindowManager.LayoutParams.MATCH_PARENT, px, Gravity.BOTTOM)
            DockPos.LEFT -> params(px, WindowManager.LayoutParams.MATCH_PARENT, Gravity.START)
            DockPos.RIGHT -> params(px, WindowManager.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val v = dockView
        if (v == null) {
            val nv = composeView { DockLayer(hub) }
            if (tryAdd(nv, lp)) { dockView = nv; hub.dockInOverlay = true; raisePanels() }
        } else runCatching { wm.updateViewLayout(v, lp) }
    }

    /** A freshly added window lands on top of the others: re-add an open panel so the dock never covers it. */
    private fun raisePanels() {
        val v = panelView ?: return
        runCatching { wm.removeView(v) }
        panelView = null
        updatePanels(hub.hasOverlay())
    }

    /** 1px untouchable window whose screenBrightness the system applies to the whole screen. */
    private fun updateBrightness(level: Float) {
        if (level < 0f) return
        val lp = params(1, 1, Gravity.TOP or Gravity.START).also {
            it.flags = it.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            it.screenBrightness = level.coerceIn(0.01f, 1f)
        }
        val v = brightView
        if (v == null) { val nv = View(this); if (tryAdd(nv, lp)) brightView = nv }
        else runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun updatePanels(wantOpen: Boolean) {
        val open = wantOpen && !reversing
        if (open && panelView == null) {
            // focusable window: it is the one that receives the head unit's BACK key while a panel is open
            val nv = backCatcher({ hub.closeOverlays() }) { OverlayLayer(hub) }
            // not layout-in-screen: panels stay inside the area left by the system bars instead of sliding under them
            val lp = params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, Gravity.NO_GRAVITY, inScreen = false, focusable = true)
            if (tryAdd(nv, lp)) panelView = nv
        } else if (!open && panelView != null) {
            runCatching { wm.removeView(panelView) }
            panelView = null
        }
        // while the service runs panels belong to it (even when closed); if the window could not be added the activity draws them inline
        hub.overlayInWindow = !open || panelView != null
    }

    /** One transparent window per hosted panel app, above the freeform window: hides its title bar and swallows touches. */
    private fun updateShields() {
        val want = (if (reversing) emptyList() else hub.shields()).associateBy { it.slot }
        shieldViews.keys.toList().forEach { slot ->
            val cur = shieldViews[slot] ?: return@forEach
            if (want[slot]?.pkg != cur.second) { runCatching { wm.removeView(cur.first) }; shieldViews.remove(slot) }
        }
        want.values.forEach { s ->
            val lp = params(s.rect.width(), s.rect.height(), Gravity.TOP or Gravity.START).also {
                it.x = s.rect.left; it.y = s.rect.top; it.flags = it.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            }
            val cur = shieldViews[s.slot]
            if (cur == null) {
                val nv = composeView { ShieldTile(hub, s.pkg) }
                if (tryAdd(nv, lp)) shieldViews[s.slot] = nv to s.pkg
            } else runCatching { wm.updateViewLayout(cur.first, lp) }
        }
    }

    /** addView can fail (overlay permission revoked, window token gone): log it and let the caller keep its state consistent. */
    private fun tryAdd(v: View, lp: WindowManager.LayoutParams): Boolean = try { wm.addView(v, lp); true } catch (e: Exception) { Log.w("HUOverlay", "addView failed", e); false }

    private fun params(w: Int, h: Int, gravity: Int, inScreen: Boolean = true, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or (if (inScreen) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN else 0) or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).also { it.gravity = gravity }

    /** ComposeView is final: a panel window that must catch BACK wraps it in a FrameLayout that sees the key first. */
    private fun backCatcher(onBack: () -> Unit, content: @Composable () -> Unit): View = object : FrameLayout(this) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP) onBack()
            return true
        }
    }.also { owned(it); it.addView(composeView(content)) }

    /** Compose resolves its lifecycle from the window's root view, so a wrapper root needs the owners too. */
    private fun owned(v: View) {
        v.setViewTreeLifecycleOwner(owner)
        v.setViewTreeSavedStateRegistryOwner(owner)
        v.setViewTreeViewModelStoreOwner(owner)
    }

    private fun composeView(content: @Composable () -> Unit) = ComposeView(this).apply {
        owned(this)
        isSoundEffectsEnabled = false
        setContent(content)
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_MIN))
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.app_name)).setOngoing(true).build()
    }

    /** Minimal owner so Compose can live in a window that has no activity. */
    private class ViewOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        override val viewModelStore = ViewModelStore()
        fun create() { saved.performAttach(); saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
        fun setActive(on: Boolean) { if (registry.currentState != Lifecycle.State.DESTROYED) registry.currentState = if (on) Lifecycle.State.RESUMED else Lifecycle.State.CREATED }
        fun destroy() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
    }

    companion object {
        private const val NOTIFICATION_ID = 7
        private const val CHANNEL = "overlay"
        private const val PEEK_MS = 6_000L

        /** Overlay windows only make sense with the permission and with freeform apps that would cover the launcher. */
        fun wanted(ctx: Context) = Settings.canDrawOverlays(ctx) && Embedder.freeformEnabled(ctx)

        fun sync(ctx: Context) {
            val i = Intent(ctx, OverlayService::class.java)
            runCatching { if (wanted(ctx)) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i) }
        }
    }
}
