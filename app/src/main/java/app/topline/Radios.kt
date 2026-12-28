package app.topline

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.net.wifi.ScanResult
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.IBinder
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Wi-Fi and Bluetooth access, run as the shell user, which already holds the permissions the Settings
 * app uses. Nothing here runs unless a panel is open. Passwords are passed straight to Android and never logged.
 */
@SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
@Suppress("DEPRECATION")
class Radios(base: Context) {
    /** Android checks that the package name matches the caller, and this process is the shell. */
    private class ShellContext(b: Context) : ContextWrapper(b) {
        override fun getPackageName() = PKG
        override fun getOpPackageName() = PKG
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource() = SOURCE
        override fun getAttributionTag(): String? = null
    }

    private val wifi: WifiManager by lazy {
        base.getSystemService(WifiManager::class.java).also {
            WifiManager::class.java.getDeclaredField("mContext").apply { isAccessible = true }.set(it, ShellContext(base))
        }
    }

    // --- Wi-Fi ---

    private val timer by lazy { Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "wifi-scan").apply { isDaemon = true } } }
    private var stopWatch: (() -> Unit)? = null

    @Synchronized fun watchWifi(cb: IChanged?) {
        stopWatch?.invoke(); stopWatch = null
        if (cb == null) return
        val death = IBinder.DeathRecipient { watchWifi(null) }
        val results = object : WifiManager.ScanResultsCallback() {
            override fun onScanResultsAvailable() { runCatching { cb.onChanged() } }
        }
        cb.asBinder().linkToDeath(death, 0)
        wifi.registerScanResultsCallback(timer, results)
        val scan: ScheduledFuture<*> = timer.scheduleWithFixedDelay({ runCatching { wifi.startScan() } }, 0, SCAN_SECONDS, TimeUnit.SECONDS)
        stopWatch = {
            scan.cancel(false)
            runCatching { wifi.unregisterScanResultsCallback(results) }
            runCatching { cb.asBinder().unlinkToDeath(death, 0) }
        }
    }

    private fun typeOf(r: ScanResult): String = r.capabilities.orEmpty().let {
        when {
            "EAP" in it -> "eap"
            "PSK" in it -> "psk"
            "SAE" in it -> "sae"
            "WEP" in it -> "wep"
            "OWE" in it -> "owe"
            else -> "open"
        }
    }

    private fun typeOf(c: WifiConfiguration): String = c.allowedKeyManagement.let {
        when {
            it[WifiConfiguration.KeyMgmt.WPA_EAP] || it[WifiConfiguration.KeyMgmt.IEEE8021X] -> "eap"
            it[WifiConfiguration.KeyMgmt.WPA_PSK] -> "psk"
            it[WifiConfiguration.KeyMgmt.SAE] -> "sae"
            it[WifiConfiguration.KeyMgmt.OWE] -> "owe"
            c.wepKeys?.any { k -> k != null } == true -> "wep"
            else -> "open"
        }
    }

    /** WPA2 and WPA3 entries of one name are one network to a person, and so are open and enhanced-open. */
    private fun key(ssid: String, type: String) = ssid + "\n" + when (type) { "sae" -> "psk"; "owe" -> "open"; else -> type }
    private fun plain(s: String?) = s?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }?.substring(1, s.length - 1)

    /** One entry per network name, strongest signal first. */
    fun wifiList(): List<Bundle> {
        if (!wifi.isWifiEnabled) return emptyList()
        val best = HashMap<String, ScanResult>()
        for (r in wifi.scanResults) {
            val ssid = r.SSID?.takeIf { it.isNotBlank() } ?: continue
            val k = key(ssid, typeOf(r)); val old = best[k]
            if (old == null || r.level > old.level) best[k] = r
        }
        val saved = HashMap<String, WifiConfiguration>()
        for (c in wifi.configuredNetworks) {
            val k = key(plain(c.SSID) ?: continue, typeOf(c))
            if (k in best && k !in saved) saved[k] = c
        }
        val now = wifi.connectionInfo
        val nowSsid = plain(now?.ssid)
        val state = when {
            nowSsid == null -> 0
            now.supplicantState == SupplicantState.COMPLETED && now.ipAddress != 0 -> 2
            now.supplicantState == SupplicantState.DISCONNECTED || now.supplicantState == SupplicantState.INACTIVE -> 0
            else -> 1
        }
        return best.entries.sortedByDescending { it.value.level }.take(MAX).map { (k, r) ->
            val id = saved[k]?.networkId ?: -1
            val current = r.SSID == nowSsid && (now.networkId < 0 || id < 0 || now.networkId == id)
            Bundle().apply {
                putString("ssid", r.SSID); putString("type", typeOf(r)); putInt("id", id)
                putInt("level", wifi.calculateSignalLevel(if (current && state == 2) now.rssi else r.level) * 4 / wifi.maxSignalLevel.coerceAtLeast(1))
                putInt("state", if (current) state else 0)
            }
        }
    }

    /** Null means Android accepted the request; the connection itself follows in the background. */
    fun wifiJoin(id: Int, ssid: String, type: String, password: String?): String? {
        if (id >= 0 && password == null) return act("connect", Int::class.javaPrimitiveType!!, id)
        val c = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            setSecurityParams(when (type) {
                "psk" -> WifiConfiguration.SECURITY_TYPE_PSK
                "sae" -> WifiConfiguration.SECURITY_TYPE_SAE
                "owe" -> WifiConfiguration.SECURITY_TYPE_OWE
                "open" -> WifiConfiguration.SECURITY_TYPE_OPEN
                else -> return "unsupported security"
            })
            if (password != null) preSharedKey = if (password.length == 64 && password.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) password else "\"$password\""
        }
        return act("connect", WifiConfiguration::class.java, c)
    }

    fun wifiForget(id: Int): String? = act("forget", Int::class.javaPrimitiveType!!, id)

    /** Calls a WifiManager method that reports through its hidden ActionListener, and waits for the answer. */
    private fun act(name: String, type: Class<*>, arg: Any): String? {
        val l = Class.forName("android.net.wifi.WifiManager\$ActionListener")
        val done = CountDownLatch(1); var err: String? = null
        val listener = Proxy.newProxyInstance(l.classLoader, arrayOf(l)) { p, m, a ->
            when (m.name) {
                "onSuccess" -> { done.countDown(); null }
                "onFailure" -> { err = "refused (${a?.firstOrNull()})"; done.countDown(); null }
                "hashCode" -> System.identityHashCode(p)
                "equals" -> p === a?.firstOrNull()
                "toString" -> "ToplineListener"
                else -> null
            }
        }
        WifiManager::class.java.getMethod(name, type, l).invoke(wifi, arg, listener)
        done.await(4, TimeUnit.SECONDS)
        return err
    }

    // --- Bluetooth: paired devices only, so no radio scan is needed ---

    private val bt: BluetoothAdapter by lazy {
        fun make() = BluetoothAdapter::class.java.getDeclaredMethod("createAdapter", AttributionSource::class.java)
            .apply { isAccessible = true }.invoke(null, SOURCE) as BluetoothAdapter?
        runCatching { make() }.getOrNull() ?: run {
            // Normal apps get this set up at launch; a bare shell process has to ask for it.
            Class.forName("android.app.ActivityThread").getDeclaredMethod("initializeMainlineModules").apply { isAccessible = true }.invoke(null)
            make()
        } ?: throw IllegalStateException("no Bluetooth")
    }

    private fun BluetoothDevice.ask(m: String): Any? = runCatching { BluetoothDevice::class.java.getMethod(m).invoke(this) }.getOrNull()

    fun btList(): List<Bundle> = bt.bondedDevices.orEmpty().map { d ->
        val on = d.ask("isConnected") == true
        Bundle().apply {
            putString("address", d.address); putString("name", d.alias ?: d.name ?: d.address)
            putBoolean("on", on); putInt("battery", if (on) d.ask("getBatteryLevel") as? Int ?: -1 else -1)
        }
    }

    fun btConnect(address: String, on: Boolean): String? {
        val d = bt.bondedDevices.orEmpty().firstOrNull { it.address == address } ?: return "not paired"
        // Android 13 moved this call from the adapter to the device.
        val r = try { BluetoothDevice::class.java.getMethod(if (on) "connect" else "disconnect").invoke(d) } catch (_: NoSuchMethodException) {
            BluetoothAdapter::class.java.getMethod(if (on) "connectAllEnabledProfiles" else "disconnectAllEnabledProfiles", BluetoothDevice::class.java).invoke(bt, d)
        }
        return if (r == false || (r is Int && r != 0)) "refused ($r)" else null
    }

    companion object {
        private const val PKG = "com.android.shell"
        private const val MAX = 30
        private const val SCAN_SECONDS = 15L
        private val SOURCE: AttributionSource = AttributionSource.Builder(android.os.Process.myUid()).setPackageName(PKG).build()

        /** Runs [f], turning any failure into its message. */
        inline fun tryTo(f: () -> String?): String? = try { f() } catch (e: InvocationTargetException) { (e.cause ?: e).toString() } catch (e: Exception) { e.toString() }
    }
}
