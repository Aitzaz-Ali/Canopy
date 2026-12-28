package app.topline

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Region
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.AccessNetworkConstants
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.Executors

/**
 * Owns the two overlay windows. Accessibility overlays are the only app windows drawn above the
 * system status bar. The stock bar is in charge whenever Shizuku is down or the phone is locked.
 */
class BarService : AccessibilityService(), ShadeView.Host {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var bar: BarView? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var shade: ShadeView? = null
    private var pending = false
    private var fullscreen = false
    private var ready = false
    private var status = Status()
    private var sampled = Color.WHITE
    private var lastShot = 0L
    override lateinit var tiles: Tiles
    override var wifiOnline = true; private set
    override var mobileType = 0; private set

    private val shellListener: () -> Unit = { update() }
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "hideFailed", "torchLevel", "setupDone" -> {}
            "enabled" -> update()
            else -> { main.removeCallbacks(restyle); main.postDelayed(restyle, 120) }
        }
    }
    private val restyle = Runnable { rebuild() }

    override fun onServiceConnected() {
        wm = getSystemService(WindowManager::class.java)
        tiles = Tiles(this) { refreshStatus(); shade?.refreshTiles() }
        Shell.start(); Shell.listeners += shellListener
        prefs().registerOnSharedPreferenceChangeListener(prefListener)
        NotifService.listener = { shade?.refreshNotifs(); refreshIcons() }
        NotifService.rebindSoon(this)
        val f = IntentFilter().apply {
            listOf(Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT,
                Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_AIRPLANE_MODE_CHANGED,
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS, "android.bluetooth.adapter.action.STATE_CHANGED",
                WifiManager.WIFI_STATE_CHANGED_ACTION, AudioManager.RINGER_MODE_CHANGED_ACTION,
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED).forEach { addAction(it) }
        }
        registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        // For testing over adb: presses a shade button by name. Only adb and the system hold DUMP.
        if (BuildConfig.DEBUG) registerReceiver(presser, IntentFilter("app.topline.PRESS"), android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCb, main)
        runCatching { getSystemService(TelephonyManager::class.java).registerTelephonyCallback(mainExecutor, cellCb) }
            .onFailure { Log.w("Topline", "no signal strength", it) }
        ready = true; live = this
        update()
    }

    override fun onUnbind(i: Intent?): Boolean { teardown(); return super.onUnbind(i) }
    override fun onDestroy() { teardown(); super.onDestroy() }

    private fun teardown() {
        if (!ready) return
        ready = false; live = null
        removeWindows(); watching = false; Shell.watchBar(null) {}; Shell.hideStock(false)
        Shell.listeners -= shellListener
        prefs().unregisterOnSharedPreferenceChangeListener(prefListener)
        NotifService.listener = null
        unregisterReceiver(receiver)
        if (BuildConfig.DEBUG) unregisterReceiver(presser)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiCb)
        getSystemService(TelephonyManager::class.java).unregisterTelephonyCallback(cellCb)
        tiles.close(); main.removeCallbacksAndMessages(null)
    }

    // --- deciding whether our bar or the stock one is showing ---

    private fun wanted() = ready && prefs().getBoolean("enabled", false) && Shell.connected &&
        getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun update() {
        if (!wanted()) {
            if (bar != null) { removeWindows(); watching = false; Shell.watchBar(null) {}; Shell.hideStock(false) }
            return
        }
        if (bar != null || pending) return
        pending = true
        // Only draw ours once the stock bar is confirmed hidden, so the two never overlap.
        Shell.hideStock(true) { ok ->
            pending = false
            if (ok && wanted()) addWindows() else Shell.hideStock(false)
            prefs().edit().putBoolean("hideFailed", !ok).apply()
        }
    }

    private fun barHeight(): Int {
        val top = wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        return if (top > 0) top else dp(28)
    }

    private fun params(h: Int, flags: Int, name: String) = WindowManager.LayoutParams(
        MATCH_PARENT, h, TYPE_ACCESSIBILITY_OVERLAY, flags or FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS or FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP; title = name; layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0); softInputMode = SOFT_INPUT_ADJUST_NOTHING
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addWindows() {
        if (bar != null) return
        fullscreen = false
        val s = ShadeView(this, this)
        val b = BarView(this).apply {
            solid = prefs().getBoolean("solid", false); batteryStyle = Look(context).battery
            setOnTouchListener { _, e -> windowTouch(e); true }
        }
        val p = params(barHeight(), FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL, "ToplineBar")
        try {
            wm.addView(s, params(MATCH_PARENT, 0, "ToplineShade")); shade = s
            wm.addView(b, p); bar = b; barParams = p
        } catch (e: Exception) {
            Log.e("Topline", "overlay failed", e); removeWindows(); Shell.hideStock(false); return
        }
        b.reserved = reservedCentre()
        b.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateTouchRegion() }
        main.removeCallbacks(poll); main.post(poll)
        val area = wm.maximumWindowMetrics.bounds
        val rotation = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
        Shell.watchBar(watchCb, area.width(), area.height(), rotation, barHeight()) { watching = it && bar != null }
        refreshStatus(); refreshIcons(); applyTint(); sampleSoon()
    }

    private fun removeWindows() {
        main.removeCallbacks(poll); handedOver = false; seen.clear()
        bar?.let { runCatching { wm.removeViewImmediate(it) } }
        shade?.let { it.dispose(); runCatching { wm.removeViewImmediate(it) } }
        bar = null; barParams = null; shade = null
    }

    /** Another app's pill sits at the camera; keep our icons and touches out of its way. */
    private fun pill() = prefs().getBoolean("pill", isletOn(this))

    /** Horizontal pixels in the middle that the camera (or a pill around it) takes up. */
    private fun reservedCentre(): IntRange? {
        val w = wm.maximumWindowMetrics.bounds.width()
        if (pill()) return (w / 2 - dp(62))..(w / 2 + dp(62))
        val r = wm.maximumWindowMetrics.windowInsets.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty } ?: return null
        // Samsung reports the cutout at the panel's full resolution even when the screen runs at a lower one.
        val mode = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode
        val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val full = if (portrait) mode.physicalWidth else mode.physicalHeight
        val k = w.toFloat() / full
        return (r.left * k).toInt()..(r.right * k).toInt()
    }

    private fun updateTouchRegion() {
        val b = bar ?: return
        if (Build.VERSION.SDK_INT < 33) return
        val region = Region(0, 0, b.width, b.height)
        if (pill()) reservedCentre()?.let { region.op(it.first, 0, it.last, b.height, Region.Op.DIFFERENCE) }
        b.rootSurfaceControl?.setTouchableRegion(region)
    }

    // Overlay windows are not reliably told when an app hides or shows the status bar, so ask.
    private val poll = object : Runnable {
        override fun run() { if (bar == null) return; checkFullscreen(); main.postDelayed(this, 1000) }
    }

    private fun checkFullscreen() {
        // While our shade has focus, the answer describes the shade and not the app underneath.
        if (bar == null || (shade?.progress ?: 0f) > 0f) return
        val on = !wm.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.statusBars())
        if (on == fullscreen) return
        fullscreen = on
        applyTint(); sampleSoon()
    }

    /** In full-screen apps, only a thin invisible strip stays, to catch the pull-down swipe. */
    private fun fitHeight(full: Boolean) {
        val b = bar ?: return; val p = barParams ?: return
        val h = if (full) barHeight() else dp(10)
        if (p.height != h) { p.height = h; runCatching { wm.updateViewLayout(b, p) } }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        rebuild()
    }

    private fun rebuild() {
        if (bar == null) return
        // Size, theme or orientation or style changed: rebuild, keeping the shade open if it was.
        val old = shade?.takeIf { it.progress > .5f }
        val keep = old?.keepBackdrop()
        removeWindows(); addWindows()
        if (old != null) shade?.openNow(keep)
    }

    // --- pulling the shade ---
    // Touches come from our own window until Android takes the gesture away, then from the monitor.

    private var watching = false
    private var handedOver = false
    private var lastTime = 0L
    private val seen = ArrayList<MotionEvent>()
    private val watchCb = object : IBarTouch.Stub() {
        override fun onTouch(action: Int, time: Long, x: Float, y: Float) {
            main.post { monitorTouch(MotionEvent.obtain(time, time, action, x, y, 0)) }
        }
    }

    private fun windowTouch(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) handedOver = false
        if (handedOver) return
        if (e.actionMasked == MotionEvent.ACTION_CANCEL && watching) {
            handedOver = true
            // Nothing seen means this isn't a finger on the screen (a mouse, say), so there is nothing to follow.
            if (seen.isEmpty()) { handedOver = false; shade?.barTouch(e); return }
            val rest = seen.filter { it.eventTime > lastTime }
            seen.clear(); rest.forEach { follow(it) }
            return
        }
        lastTime = e.eventTime
        shade?.barTouch(e)
        if (e.actionMasked == MotionEvent.ACTION_UP) seen.clear()
    }

    private fun monitorTouch(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) seen.clear()
        if (handedOver) follow(e) else seen += e
    }

    private fun follow(e: MotionEvent) {
        shade?.barTouch(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) handedOver = false
    }

    override fun onShadeProgress(p: Float) { applyTint() }
    override fun powerMenu() { performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) }
    override fun openSettings(i: Intent) {
        runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun openShade() { shade?.settle(true) }

    override fun snapshot(done: (Bitmap?) -> Unit) = takeScreenshot(Display.DEFAULT_DISPLAY, blurThread, object : TakeScreenshotCallback {
        override fun onSuccess(r: ScreenshotResult) {
            val b = runCatching {
                val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)!!
                blurred(hw.copy(Bitmap.Config.ARGB_8888, false)).also { hw.recycle() }
            }.getOrNull()
            r.hardwareBuffer.close()
            main.post { done(b) }
        }
        override fun onFailure(code: Int) { main.post { done(null) } } // Protected window: the shade uses a solid background.
    })
    private val blurThread = Executors.newSingleThreadExecutor()

    // --- icon colour: read one row of pixels above the icons ---

    override fun onAccessibilityEvent(e: AccessibilityEvent?) { checkFullscreen(); sampleSoon() }
    override fun onInterrupt() {}

    private val sample = Runnable { takeSample() }
    private fun sampleSoon() {
        main.removeCallbacks(sample)
        if (bar == null) return
        main.postDelayed(sample, 350); main.postDelayed(sample, 1500)
    }

    private fun takeSample() {
        if (bar == null || fullscreen || prefs().getBoolean("solid", false) || (shade?.progress ?: 0f) > 0f) return
        val now = SystemClock.uptimeMillis()
        if (now - lastShot < 400) return
        lastShot = now
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val hw = r.hardwareBuffer
                val lum = runCatching {
                    val wrapped = Bitmap.wrapHardwareBuffer(hw, r.colorSpace) ?: return@runCatching null
                    val soft = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                    val y = 2.coerceAtMost(soft.height - 1)
                    val l = (1..15).map { Color.luminance(soft.getPixel(soft.width * it / 16, y)) }.sorted()[7]
                    soft.recycle(); wrapped.recycle(); l
                }.getOrNull()
                hw.close()
                if (lum != null) { sampled = if (lum > .4f) Color.BLACK else Color.WHITE; applyTint() }
            }
            override fun onFailure(code: Int) {} // Protected window: keep the last colour.
        })
    }

    private fun applyTint() {
        val b = bar ?: return
        val open = (shade?.progress ?: 0f) > .35f
        val full = !fullscreen || (shade?.progress ?: 0f) > 0f
        fitHeight(full); b.content = !fullscreen || open
        b.tint = when {
            // A popup leaves the app behind the bar visible, so its icons keep matching the app.
            open && shade?.popup == true && !b.solid -> if (fullscreen) Color.WHITE else sampled
            open && !b.solid -> if (shade?.night == true) Color.WHITE else Color.BLACK
            b.solid -> Color.WHITE
            else -> sampled
        }
    }

    // --- status ---

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    status = status.copy(battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale,
                        charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                    bar?.status = status
                }
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> update()
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> shade?.let { if (it.progress > 0f) it.settle(false) }
                Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                    bar?.invalidate(); bar?.describe(); shade?.refreshTiles(); shade?.refreshTimes(); update()
                }
                else -> { refreshStatus(); shade?.refreshTiles() }
            }
        }
    }

    private val presser = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val name = i.getStringExtra("name") ?: return
            Log.d("Topline", "press $name: ${shade?.press(name)}")
        }
    }

    private val wifiCb = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
            val rssi = c.signalStrength
            val lvl = if (rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) 4 else
                getSystemService(WifiManager::class.java).run { calculateSignalLevel(rssi) * 4 / maxSignalLevel.coerceAtLeast(1) }
            val online = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (online != wifiOnline) { wifiOnline = online; shade?.refreshTiles() }
            status = status.copy(wifi = lvl); bar?.status = status
        }
        override fun onLost(n: Network) { status = status.copy(wifi = -1); bar?.status = status }
    }

    private val cellCb = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener, TelephonyCallback.DisplayInfoListener, TelephonyCallback.ServiceStateListener {
        private var nr = false; private var radio = 0
        override fun onDisplayInfoChanged(i: TelephonyDisplayInfo) {
            nr = i.overrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA || i.overrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED
            publish()
        }
        override fun onServiceStateChanged(s: ServiceState) {
            // Only the mobile radio: the general network type reads "IWLAN" while calls go over Wi-Fi.
            radio = s.networkRegistrationInfoList.filter { it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN }
                .map { it.accessNetworkTechnology }.filter { it != TelephonyManager.NETWORK_TYPE_IWLAN }.maxOrNull() ?: 0
            publish()
        }
        private fun publish() {
            val t = if (nr) TelephonyManager.NETWORK_TYPE_NR else radio
            if (t != mobileType) { mobileType = t; shade?.refreshTiles() }
        }
        override fun onSignalStrengthsChanged(s: SignalStrength) { status = status.copy(cell = s.level); bar?.status = status }
    }

    private fun refreshStatus() {
        status = status.copy(airplane = tiles.airplane(), bluetooth = tiles.bluetooth(), dnd = tiles.dnd(), saver = tiles.saver(),
            ringer = tiles.ringer(), alarm = getSystemService(AlarmManager::class.java).nextAlarmClock != null)
        bar?.status = status
    }

    private fun refreshIcons() {
        bar?.icons = NotifService.items.filter { !it.minimal && it.inBar && it.inList }.distinctBy { it.sbn.packageName }.mapNotNull { it.content.barIcon }
    }

    companion object { var live: BarService? = null; private set }
}
