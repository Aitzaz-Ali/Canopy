package app.topline

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

/** One line in a panel. Compared by value, so an unchanged line is never redrawn. */
data class Row(
    val key: String, val title: String, val sub: String?, val icon: Int, val level: Int = -1,
    val lock: Boolean = false, val on: Boolean = false, val busy: Boolean = false, val ask: Boolean = false,
)

/** The panel that replaces the tiles while one is held. All work starts in [start] and ends in [stop]. */
@SuppressLint("ViewConstructor")
abstract class Detail(protected val c: Context, protected val host: ShadeView.Host, protected val look: Look, protected val pal: Palette, private val shade: Shade) {
    interface Shade { fun back(); fun close(); fun launch(i: Intent); fun card(): Int }

    protected abstract val title: String
    protected fun launchSettings() = shade.launch(Intent(settings))
    protected abstract val settings: String
    /** The tile whose switch the heading shows, if any. */
    protected open val tile: Tile? = null
    protected val main = Handler(Looper.getMainLooper())
    protected var live = false; private set

    protected val rows = Rows()
    protected val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val note = c.label(14f, pal.sub, lines = 3).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(20), dp(16), dp(20)) }
    private val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true; indeterminateTintList = ColorStateList.valueOf(pal.accent); visibility = View.INVISIBLE
    }
    private var switch: Toggle? = null
    val header: View by lazy { LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(c.iconButton(R.drawable.ic_back, "Back", pal.text) { shade.back() }, lp(dp(48), dp(48)))
            addView(c.label(20f, pal.text, true).apply { text = title }, lp(0, WRAP_CONTENT, 1f))
            tile?.let { t -> switch = Toggle(t).also { addView(it, lp(WRAP_CONTENT, dp(48))) } }
        }, lp(MATCH_PARENT, WRAP_CONTENT))
        addView(bar, lp(MATCH_PARENT, dp(4)))
        addView(body, lp(MATCH_PARENT, WRAP_CONTENT)); addView(note, lp(MATCH_PARENT, WRAP_CONTENT))
    } }
    val footer: View by lazy { LinearLayout(c).apply {
        fun button(t: String, bg: Int, fg: Int, f: () -> Unit) = addView(c.label(14f, fg, true).apply {
            text = t; gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0); background = ripple(c, bg, 24, fg); contentDescription = t
            setOnClickListener { f() }
        }, lp(WRAP_CONTENT, dp(48)))
        setPadding(0, dp(8), 0, 0)
        button(more, shade.card(), pal.text) { shade.launch(Intent(settings)) }
        addView(View(c), lp(0, 1, 1f))
        button("Done", pal.accent, pal.onAccent) { shade.close() }
    } }
    protected open val more = "Settings"
    val list: RecyclerView.Adapter<*> get() = rows

    private val receiver = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { if (live) event(i) } }
    protected abstract val events: List<String>
    protected open fun event(i: Intent) = reloadSoon()

    private val reload = Runnable { if (live) load() }
    /** Several changes usually arrive together, so they share one refresh. */
    protected fun reloadSoon(ms: Long = 120) { main.removeCallbacks(reload); main.postDelayed(reload, ms) }

    fun start() {
        if (live) return
        live = true
        c.registerReceiver(receiver, IntentFilter().apply { events.forEach { addAction(it) } }, Context.RECEIVER_EXPORTED)
        header; opened(); refresh(); load()
    }
    fun stop() {
        if (!live) return
        live = false
        c.unregisterReceiver(receiver); main.removeCallbacksAndMessages(null); closed(); hideKeyboard()
    }
    protected open fun opened() {}
    protected open fun closed() {}
    protected abstract fun load()
    /** Called when any tile changes. */
    open fun refresh() { switch?.sync() }
    /** Lets the panel use the back gesture first. */
    open fun back() = false
    protected open fun clicked(r: Row) {}
    protected open fun entered(r: Row, text: String) {}

    protected fun busy(b: Boolean) { bar.visibility = if (b) View.VISIBLE else View.INVISIBLE }
    protected fun note(t: String?) { note.text = t; note.visibility = if (t == null) View.GONE else View.VISIBLE }
    protected fun hideKeyboard() { c.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(header.windowToken, 0) }
    protected fun dp(v: Number) = c.dp(v)
    protected fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0) = LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }
    protected fun card() = shade.card()

    /** A switch that drives a tile and shows its real state. */
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    protected inner class Toggle(private val t: Tile) : Switch(c) {
        private var syncing = false
        init {
            contentDescription = "${t.label} switch"; setPadding(dp(8), 0, dp(8), 0)
            val st = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(st, intArrayOf(pal.accent, pal.sub)); trackTintList = ColorStateList(st, intArrayOf(withAlpha(pal.accent, .5f), withAlpha(pal.sub, .4f)))
            setOnCheckedChangeListener { _, on -> if (!syncing) { t.set?.invoke(on); reloadSoon(400) } }
        }
        fun sync() { val on = t.isOn(); if (isChecked != on) { syncing = true; isChecked = on; syncing = false } }
    }

    private inner class Holder(val box: LinearLayout) : RecyclerView.ViewHolder(box) {
        val icon = ImageView(c); val wifi = WifiLevel()
        val name = c.label(16f, pal.text, true); val sub = c.label(13f, pal.sub)
        val lock = ImageView(c).apply { setImageResource(R.drawable.ic_lock); imageTintList = ColorStateList.valueOf(pal.sub) }
        val spin = ProgressBar(c, null, android.R.attr.progressBarStyleSmall).apply { indeterminateTintList = ColorStateList.valueOf(pal.accent) }
        val field by lazy { field() }
        var row: Row? = null
        init {
            box.orientation = LinearLayout.VERTICAL; box.setPadding(dp(16), dp(10), dp(16), dp(10)); box.minimumHeight = dp(64); box.gravity = Gravity.CENTER_VERTICAL
            box.layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) }
            box.addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(icon, lp(dp(24), dp(24)))
                addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(8), 0); addView(name); addView(sub) }, lp(0, WRAP_CONTENT, 1f))
                addView(spin, lp(dp(20), dp(20))); addView(lock, lp(dp(18), dp(18)))
            }, lp(MATCH_PARENT, WRAP_CONTENT))
            box.setOnClickListener { row?.let { clicked(it) } }
        }
        private fun field() = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            val edit = EditText(c).apply {
                hint = "Password"; textSize = 15f; setTextColor(pal.text); setHintTextColor(pal.sub); backgroundTintList = ColorStateList.valueOf(pal.accent)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                isSingleLine = true; tag = "edit"
            }
            fun go() { val r = row ?: return; if (edit.text.length < 8) edit.error = "At least 8 characters" else { entered(r, edit.text.toString()); edit.text.clear() } }
            edit.setOnEditorActionListener { _, _, _ -> go(); true }
            addView(edit, lp(0, WRAP_CONTENT, 1f))
            addView(c.label(14f, pal.accent, true).apply { text = "Connect"; gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0)
                background = ripple(c, Color.TRANSPARENT, 20, pal.accent); setOnClickListener { go() } }, lp(WRAP_CONTENT, dp(44)))
        }

        fun bind(r: Row) {
            val old = row; row = r
            val fg = if (r.on) pal.onAccent else pal.text; val dim = if (r.on) withAlpha(pal.onAccent, .8f) else pal.sub
            if (old?.on != r.on) box.background = ripple(c, if (r.on) pal.accent else card(), look.style.card.coerceAtMost(24), fg)
            name.text = r.title; name.setTextColor(fg); sub.text = r.sub; sub.setTextColor(dim); sub.visibility = if (r.sub == null) View.GONE else View.VISIBLE
            if (r.level >= 0) { wifi.set(r.level, fg); if (icon.drawable !== wifi) { icon.imageTintList = null; icon.setImageDrawable(wifi) } }
            else { if (old?.icon != r.icon) icon.setImageResource(r.icon); icon.imageTintList = ColorStateList.valueOf(fg) }
            lock.visibility = if (r.lock && !r.busy) View.VISIBLE else View.GONE; lock.imageTintList = ColorStateList.valueOf(dim)
            spin.visibility = if (r.busy) View.VISIBLE else View.GONE
            box.contentDescription = listOfNotNull(r.title, r.sub, if (r.lock) "secured" else null, if (r.level >= 0) "signal ${r.level} of 4" else null).joinToString(", ")
            if (r.ask) {
                if (field.parent == null) box.addView(field, lp(MATCH_PARENT, WRAP_CONTENT, top = 4))
                if (old?.ask != true || old.key != r.key) field.findViewWithTag<EditText>("edit").let { e ->
                    e.text.clear(); e.error = null
                    e.post { e.requestFocus(); c.getSystemService(InputMethodManager::class.java).showSoftInput(e, 0) }
                }
            } else if (old?.ask == true) { field.findViewWithTag<EditText>("edit").text.clear(); box.removeView(field) }
        }
    }

    /** Lines are reused while scrolling, and updated in place so typing and ripples are not interrupted. */
    protected inner class Rows : ListAdapter<Row, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(a: Row, b: Row) = a.key == b.key
        override fun areContentsTheSame(a: Row, b: Row) = a == b
        override fun getChangePayload(a: Row, b: Row) = Unit
    }) {
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder = Holder(LinearLayout(c))
        @Suppress("UNCHECKED_CAST")
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) = (h as Detail.Holder).bind(getItem(i))
    }
}

/** Wi-Fi fan filled up to the signal level, 0 to 4. */
private class WifiLevel : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF()
    private var level = -1; private var color = 0
    fun set(l: Int, c: Int) { if (l != level || c != color) { level = l; color = c; invalidateSelf() } }
    override fun draw(cv: Canvas) {
        val u = bounds.width() / 24f; val x = bounds.left + 12 * u; val y = bounds.top + 20 * u
        fun fan(rad: Float, a: Float) { p.color = withAlpha(color, a); r.set(x - rad, y - rad, x + rad, y + rad); cv.drawArc(r, 225f, 90f, true, p) }
        fan(16 * u, .3f); if (level > 0) fan(16 * u * (level.coerceAtMost(4) / 4f).coerceAtLeast(.3f), 1f)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Nearby Wi-Fi networks and mobile data, like Android's own Internet panel. */
@SuppressLint("MissingPermission")
class InternetDetail(c: Context, host: ShadeView.Host, look: Look, pal: Palette, shade: Shade) : Detail(c, host, look, pal, shade) {
    override val title = "Internet"
    override val settings = Settings.ACTION_WIFI_SETTINGS
    override val more = "Wi-Fi settings"
    override val tile = host.tiles.all.first { it.id == "wifi" }
    override val events = listOf(WifiManager.WIFI_STATE_CHANGED_ACTION, WifiManager.NETWORK_STATE_CHANGED_ACTION, WifiManager.SUPPLICANT_STATE_CHANGED_ACTION)

    private class Net(b: Bundle) {
        val ssid = b.getString("ssid")!!; val type = b.getString("type")!!; val id = b.getInt("id"); val level = b.getInt("level"); val state = b.getInt("state")
        val key = "$ssid\n$type"
        val locked get() = type != "open" && type != "owe"
    }
    private var nets = emptyList<Net>()
    private var scanned = false
    private var asking: String? = null
    private var joining: String? = null
    /** The network being joined was not saved before, so a wrong password should leave nothing behind. */
    private var fresh = false
    private var failed: Pair<String, String>? = null
    private val phone = c.getSystemService(TelephonyManager::class.java)
    private val dataTile = host.tiles.all.first { it.id == "data" }
    private val carrier = c.label(16f, pal.text, true); private val carrierSub = c.label(13f, pal.sub)
    private val dataSwitch = Toggle(dataTile)

    init {
        if (phone.simState == TelephonyManager.SIM_STATE_READY) body.addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(8), dp(8)); background = round(card(), dp(look.style.card.coerceAtMost(24)).toFloat())
            addView(ImageView(c).apply { setImageResource(R.drawable.ic_data); imageTintList = ColorStateList.valueOf(pal.text) }, lp(dp(24), dp(24)))
            addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, 0, 0); addView(carrier); addView(carrierSub) }, lp(0, WRAP_CONTENT, 1f))
            addView(dataSwitch, lp(WRAP_CONTENT, dp(48)))
        }, lp(MATCH_PARENT, WRAP_CONTENT, top = 4))
    }

    private val scanCb = object : IChanged.Stub() { override fun onChanged() { main.post { if (live) { scanned = true; reloadSoon() } } } }
    private val giveUp = Runnable { joining?.let { failed = it to "Couldn't connect"; joining = null; show() } }

    override fun opened() {
        scanned = false; asking = null; joining = null; failed = null
        Shell.call("scan", { it.watchWifi(scanCb) })
        main.postDelayed({ scanned = true; show() }, 6000) // Android may refuse a scan; don't look busy forever.
    }
    override fun closed() { Shell.call("scan off", { it.watchWifi(null) }) }

    override fun refresh() {
        super.refresh(); dataSwitch.sync()
        carrier.text = phone.networkOperatorName.ifBlank { "Mobile data" }
        val kind = when (host.mobileType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"; TelephonyManager.NETWORK_TYPE_LTE, 19 -> "LTE" // 19 is LTE with carrier aggregation.
            TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP -> "3G"
            else -> null
        }
        carrierSub.text = if (!dataTile.isOn()) "Mobile data is off" else listOfNotNull("Mobile data on", kind).joinToString(" · ")
    }

    override fun load() = Shell.call("wifi list", { s -> s.wifiList().map { Net(it) } }) { r ->
        if (!live) return@call
        r.onSuccess { l ->
            nets = l
            if (l.any { it.key == joining && it.state == 2 }) { joining = null; main.removeCallbacks(giveUp) }
        }
        show(r.isFailure)
    }

    private fun show(broken: Boolean = false) {
        if (!live) return
        val on = tile.isOn()
        busy(on && !scanned)
        note(when { !on -> "Wi-Fi is off"; broken && nets.isEmpty() -> "Can't read networks. Check that Shizuku is running."
            nets.isEmpty() -> if (scanned) "No networks found" else "Searching for networks…"; else -> null })
        rows.submitList(if (!on) emptyList() else nets.sortedWith(compareBy({ -it.state }, { it.key != joining }, { it.id < 0 }, { -it.level }, { it.ssid.lowercase() })).map {
            val busy = it.key == joining || (it.state == 1 && joining == null)
            Row(it.key, it.ssid, when {
                it.key == failed?.first -> failed?.second
                busy -> "Connecting…"
                it.state == 2 -> if (host.wifiOnline) "Connected" else "Connected, no internet"
                it.id >= 0 -> "Saved"; else -> null
            }, R.drawable.ic_wifi, it.level, it.locked, it.state == 2 && !busy, busy, it.key == asking)
        })
    }

    override fun clicked(r: Row) {
        val n = nets.firstOrNull { it.key == r.key } ?: return
        when {
            n.state == 2 || n.type == "eap" && n.id < 0 || n.type == "wep" && n.id < 0 -> { launchSettings(); return }
            n.id >= 0 && failed?.first != n.key -> join(n, null)
            !n.locked -> join(n, null)
            asking == n.key -> { asking = null; hideKeyboard() }
            else -> asking = n.key
        }
        show()
    }
    override fun entered(r: Row, text: String) { nets.firstOrNull { it.key == r.key }?.let { hideKeyboard(); join(it, text); show() } }
    override fun back(): Boolean { if (asking == null) return false; asking = null; hideKeyboard(); show(); return true }

    private fun join(n: Net, password: String?) {
        asking = null; failed = null; joining = n.key; fresh = n.id < 0
        main.removeCallbacks(giveUp); main.postDelayed(giveUp, 20000)
        Shell.call("join", { it.wifiJoin(n.id, n.ssid, n.type, password) }) { r ->
            if (r.isFailure || r.getOrNull() != null) { main.removeCallbacks(giveUp); if (live) giveUp.run() }
        }
    }

    override fun event(i: Intent) {
        @Suppress("DEPRECATION")
        if (i.action == WifiManager.SUPPLICANT_STATE_CHANGED_ACTION && i.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, 0) == WifiManager.ERROR_AUTHENTICATING) joining?.let { k ->
            main.removeCallbacks(giveUp); joining = null; failed = k to "Wrong password"; asking = k
            if (fresh) Shell.call("wifi drop", { s -> s.wifiList().map { Net(it) }.firstOrNull { it.key == k && it.id >= 0 }?.let { s.wifiForget(it.id) } })
        }
        if (i.action == WifiManager.WIFI_STATE_CHANGED_ACTION) refresh()
        reloadSoon()
    }
}

/** Paired Bluetooth devices. Tap to connect or disconnect. */
class BluetoothDetail(c: Context, host: ShadeView.Host, look: Look, pal: Palette, shade: Shade) : Detail(c, host, look, pal, shade) {
    override val title = "Bluetooth"
    override val settings = Settings.ACTION_BLUETOOTH_SETTINGS
    override val more = "Pair new device"
    override val tile = host.tiles.all.first { it.id == "bt" }
    override val events = listOf("android.bluetooth.adapter.action.STATE_CHANGED")
    private class Dev(b: Bundle) { val address = b.getString("address")!!; val name = b.getString("name")!!; val on = b.getBoolean("on"); val battery = b.getInt("battery") }
    private var devs = emptyList<Dev>()
    private var loaded = false
    private var pending: Pair<String, Boolean>? = null
    private var failed: String? = null
    private val giveUp = Runnable { pending?.let { failed = it.first; pending = null; show() } }

    override fun opened() { loaded = false; pending = null; failed = null }
    override fun event(i: Intent) { refresh(); reloadSoon() }
    override fun load() = Shell.call("bt list", { s -> s.btList().map { Dev(it) } }) { r ->
        if (!live) return@call
        r.onSuccess { l -> devs = l; loaded = true; if (l.any { it.address == pending?.first && it.on == pending?.second }) { pending = null; main.removeCallbacks(giveUp) } }
        show(r.isFailure)
        // Connection news needs a permission we don't ask for, so look again now and then while the panel is open.
        if (tile.isOn()) reloadSoon(if (pending != null) 800 else 4000)
    }
    private fun show(broken: Boolean = false) {
        if (!live) return
        val on = tile.isOn(); busy(on && !loaded && !broken)
        note(when { !on -> "Bluetooth is off"; broken -> "Can't read devices"; loaded && devs.isEmpty() -> "No paired devices"; else -> null })
        rows.submitList(if (!on) emptyList() else devs.sortedWith(compareBy({ !it.on }, { it.name.lowercase() })).map {
            val busy = it.address == pending?.first
            Row(it.address, it.name, when {
                busy -> if (pending!!.second) "Connecting…" else "Disconnecting…"
                it.address == failed -> "Couldn't connect"
                it.on -> if (it.battery in 0..100) "Connected · ${it.battery}% battery" else "Connected"; else -> null
            }, R.drawable.ic_bluetooth, on = it.on && !busy, busy = busy)
        })
    }
    override fun clicked(r: Row) {
        val d = devs.firstOrNull { it.address == r.key } ?: return
        failed = null; pending = d.address to !d.on; show()
        main.removeCallbacks(giveUp); main.postDelayed(giveUp, 12000)
        Shell.call("bt connect", { it.btConnect(d.address, !d.on) }) { x ->
            if (x.isFailure || x.getOrNull() != null) { main.removeCallbacks(giveUp); if (live) giveUp.run() } else reloadSoon(500)
        }
    }
}

/** Volume sliders and the sound, vibrate and mute modes. */
class SoundDetail(c: Context, host: ShadeView.Host, look: Look, pal: Palette, shade: Shade) : Detail(c, host, look, pal, shade) {
    override val title = "Sound"
    override val settings = Settings.ACTION_SOUND_SETTINGS
    override val events = listOf(AudioManager.RINGER_MODE_CHANGED_ACTION, "android.media.VOLUME_CHANGED_ACTION")
    private val audio = c.getSystemService(AudioManager::class.java)
    private val syncs = mutableListOf<() -> Unit>()

    init {
        val modes = LinearLayout(c)
        listOf(Triple(2, "Sound", R.drawable.ic_sound), Triple(1, "Vibrate", R.drawable.ic_vibrate), Triple(0, "Mute", R.drawable.ic_mute)).forEach { (mode, name, icon) ->
            val b = c.iconButton(icon, name, pal.text) { runCatching { audio.ringerMode = mode }; refresh() }
            modes.addView(b, lp(0, dp(52), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
            syncs += { val on = host.tiles.ringer() == mode
                b.background = ripple(c, if (on) pal.accent else card(), 24, pal.text); b.imageTintList = ColorStateList.valueOf(if (on) pal.onAccent else pal.text)
                b.isEnabled = !host.tiles.dnd(); b.alpha = if (b.isEnabled) 1f else .5f }
        }
        body.addView(modes, lp(MATCH_PARENT, WRAP_CONTENT, top = 4))
        slider("Media", AudioManager.STREAM_MUSIC, R.drawable.ic_music)
        slider("Ringtone", AudioManager.STREAM_RING, R.drawable.ic_sound)
        slider("Notifications", AudioManager.STREAM_NOTIFICATION, R.drawable.ic_bell)
        slider("Alarm", AudioManager.STREAM_ALARM, R.drawable.ic_alarm)
    }

    private fun slider(name: String, stream: Int, icon: Int) {
        val lo = audio.getStreamMinVolume(stream); val hi = audio.getStreamMaxVolume(stream).coerceAtLeast(lo + 1)
        // Changing the ringer during Do Not Disturb would make Android end it.
        val ring = stream == AudioManager.STREAM_RING || stream == AudioManager.STREAM_NOTIFICATION
        val bar = PillSlider(c, pal, look.style.handle, icon, "$name volume") { v ->
            val step = lo + Math.round(v * (hi - lo))
            if (step != audio.getStreamVolume(stream)) runCatching { audio.setStreamVolume(stream, step, 0) }
        }
        body.addView(c.label(13f, pal.sub).apply { text = name; setPadding(dp(8), 0, 0, 0) }, lp(WRAP_CONTENT, WRAP_CONTENT, top = 10))
        body.addView(bar, lp(MATCH_PARENT, dp(56)))
        syncs += { bar.isEnabled = !(ring && host.tiles.dnd()); bar.alpha = if (bar.isEnabled) 1f else .5f; bar.show((audio.getStreamVolume(stream) - lo).toFloat() / (hi - lo)) }
    }
    override fun load() = refresh()
    override fun refresh() { super.refresh(); syncs.forEach { it() }; note(if (host.tiles.dnd()) "Ringtone and notifications are locked while Do Not Disturb is on" else null) }
}

/** Flashlight brightness, on phones whose flash supports it. */
class TorchDetail(c: Context, host: ShadeView.Host, look: Look, pal: Palette, shade: Shade) : Detail(c, host, look, pal, shade) {
    override val title = "Flashlight"
    override val settings = Settings.ACTION_SETTINGS
    override val tile = host.tiles.all.first { it.id == "torch" }
    override val events = emptyList<String>()
    private val steps = host.tiles.torchSteps
    private var last = 0
    private val bar = PillSlider(c, pal, look.style.handle, R.drawable.ic_torch, "Flashlight brightness") { v ->
        val l = 1 + Math.round(v * (steps - 1)); if (l != last) { last = l; host.tiles.torch(l) }
    }
    init { body.addView(bar, lp(MATCH_PARENT, dp(64), top = 8)) }
    override fun load() { note(null); refresh() }
    override fun refresh() { super.refresh(); last = host.tiles.torchLevel.coerceAtLeast(1); bar.show((last - 1f) / (steps - 1)) }
}
