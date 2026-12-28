package app.topline

import android.app.NotificationManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager

class Tile(
    val id: String, val label: String, val icon: () -> Int, val settings: String,
    val isOn: () -> Boolean, val sub: () -> String? = { null },
    /** When true, a tap opens settings instead of switching. */
    val locked: () -> Boolean = { false },
    /** Receives the wanted state. Null means the tile only opens its settings page. */
    val set: ((Boolean) -> Unit)?,
)

@android.annotation.SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE covers isDataEnabled.
class Tiles(private val c: Context, private val onChange: () -> Unit) {
    private val audio = c.getSystemService(AudioManager::class.java)
    private val nm = c.getSystemService(NotificationManager::class.java)
    private val camera = c.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var torch = false
    private val flashId = runCatching {
        camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) { if (id == flashId) { torch = on; onChange() } }
    }
    init { camera.registerTorchCallback(torchCb, main) }
    fun close() = camera.unregisterTorchCallback(torchCb)

    fun airplane() = Settings.Global.getInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
    // The value is 2 when Bluetooth was turned back on during airplane mode.
    fun bluetooth() = Settings.Global.getInt(c.contentResolver, Settings.Global.BLUETOOTH_ON, 0).let { it == 1 || it == 2 }
    fun dnd() = nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    fun saver() = c.getSystemService(PowerManager::class.java).isPowerSaveMode
    // audio.ringerMode always reads as silent during Do Not Disturb; the setting holds the real mode.
    fun ringer() = Settings.Global.getInt(c.contentResolver, Settings.Global.MODE_RINGER, audio.ringerMode)

    /** Number of flashlight brightness steps; 1 when it can only be on or off. */
    val torchSteps: Int = if (android.os.Build.VERSION.SDK_INT < 33 || flashId == null) 1 else
        runCatching { camera.getCameraCharacteristics(flashId!!).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) }.getOrNull() ?: 1
    val torchLevel get() = c.prefs().getInt("torchLevel", 0).coerceIn(0, torchSteps)
    /** Turns the flashlight on at [level], from 1 to [torchSteps], and remembers it. */
    fun torch(level: Int) { c.prefs().edit().putInt("torchLevel", level).apply(); light(true) }
    private fun light(on: Boolean) {
        val id = flashId ?: return
        runCatching { if (on && torchLevel > 0 && android.os.Build.VERSION.SDK_INT >= 33) camera.turnOnTorchWithStrengthLevel(id, torchLevel) else camera.setTorchMode(id, on) }
    }

    private fun sh(vararg cmd: String) = Shell.exec(*cmd) { onChange(); main.postDelayed(onChange, 1200) }

    val all: List<Tile> = listOf(
        Tile("wifi", "Wi-Fi", { R.drawable.ic_wifi }, Settings.ACTION_WIFI_SETTINGS,
            { c.getSystemService(WifiManager::class.java).isWifiEnabled }) { sh("svc", "wifi", if (it) "enable" else "disable") },
        Tile("bt", "Bluetooth", { R.drawable.ic_bluetooth }, Settings.ACTION_BLUETOOTH_SETTINGS, ::bluetooth) {
            sh("svc", "bluetooth", if (it) "enable" else "disable") },
        Tile("data", "Mobile data", { R.drawable.ic_data }, Settings.ACTION_DATA_USAGE_SETTINGS,
            { runCatching { c.getSystemService(TelephonyManager::class.java).isDataEnabled }.getOrDefault(false) }) {
            sh("svc", "data", if (it) "enable" else "disable") },
        Tile("sound", "Sound", { when (ringer()) { 0 -> R.drawable.ic_mute; 1 -> R.drawable.ic_vibrate; else -> R.drawable.ic_sound } },
            Settings.ACTION_SOUND_SETTINGS, { ringer() == 2 },
            { when (ringer()) { 0 -> "Mute"; 1 -> "Vibrate"; else -> "Sound" } },
            // Android ends Do Not Disturb when an app changes the ringer, so leave that to the user.
            ::dnd) {
            runCatching { audio.ringerMode = if (ringer() == 2) 1 else 2 }; onChange() },
        Tile("torch", "Flashlight", { R.drawable.ic_torch }, Settings.ACTION_SETTINGS, { torch }, set = ::light),
        Tile("rotate", "Auto rotate", { R.drawable.ic_rotate }, Settings.ACTION_DISPLAY_SETTINGS,
            { Settings.System.getInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1 }) {
            runCatching { Settings.System.putInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (it) 1 else 0) }; onChange() },
        Tile("dnd", "Do not disturb", { R.drawable.ic_dnd }, "android.settings.ZEN_MODE_SETTINGS", ::dnd) {
            sh("cmd", "notification", "set_dnd", if (it) "priority" else "off") },
        Tile("airplane", "Airplane mode", { R.drawable.ic_airplane }, Settings.ACTION_AIRPLANE_MODE_SETTINGS, ::airplane) {
            sh("cmd", "connectivity", "airplane-mode", if (it) "enable" else "disable") },
        Tile("dark", "Dark mode", { R.drawable.ic_dark }, Settings.ACTION_DISPLAY_SETTINGS, { systemNight(c) }) {
            sh("cmd", "uimode", "night", if (it) "yes" else "no") },
        Tile("location", "Location", { R.drawable.ic_location }, Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            { c.getSystemService(LocationManager::class.java).isLocationEnabled }) {
            sh("cmd", "location", "set-location-enabled", it.toString()) },
        Tile("saver", "Power saving", { R.drawable.ic_saver }, Settings.ACTION_BATTERY_SAVER_SETTINGS, ::saver) {
            sh("cmd", "power", "set-mode", if (it) "1" else "0") },
        Tile("hotspot", "Hotspot", { R.drawable.ic_hotspot }, Settings.ACTION_WIRELESS_SETTINGS, { false }, { "Settings" }, set = null),
    )
}
