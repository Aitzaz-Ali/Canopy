package app.topline

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs in a separate process as the shell user, started by Shizuku. */
class ShellService(context: Context?) : IShellService.Stub() {
    constructor() : this(null) // Older Shizuku versions pass no context; the panels then report an error.

    private val radios by lazy { Radios(context ?: throw IllegalStateException("update Shizuku to use this")) }

    // system_server drops our disable flags when this token's process dies, so a crash,
    // force-stop or uninstall always brings the stock status bar back.
    private val token: IBinder = Binder()

    override fun destroy() { exitProcess(0) }

    override fun exec(cmd: Array<String>): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        p.outputStream.close()
        val killer = Thread {
            try { if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly() } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; start() }
        val out = p.inputStream.bufferedReader().readText().trim()
        val code = p.waitFor()
        killer.interrupt()
        if (code == 0) out else "ERROR $code: $out"
    } catch (e: Exception) { "ERROR: $e" }

    override fun setStockHidden(hidden: Boolean): String? = try {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "statusbar") as IBinder
        val sb = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        Class.forName("com.android.internal.statusbar.IStatusBarService")
            .getMethod("disable", Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
            .invoke(sb, if (hidden) FLAGS else 0, token, "com.android.shell")
        null
    } catch (e: Exception) { (e.cause ?: e).toString() }

    private var watcher: BarWatcher? = null

    override fun watchBar(cb: IBarTouch?, w: Int, h: Int, rotation: Int, bar: Int): String? = try {
        watcher?.stop(); watcher = null
        if (cb != null) watcher = BarWatcher(cb, w, h, rotation, bar)
        null
    } catch (e: Exception) { (e.cause ?: e).toString() }

    override fun watchWifi(cb: IChanged?) = Radios.tryTo { radios.watchWifi(cb); null }
    override fun wifiList(): List<Bundle> = radios.wifiList()
    override fun wifiJoin(id: Int, ssid: String, type: String, password: String?) = Radios.tryTo { radios.wifiJoin(id, ssid, type, password) }
    override fun wifiForget(id: Int) = Radios.tryTo { radios.wifiForget(id) }
    override fun btList(): List<Bundle> = radios.btList()
    override fun btConnect(address: String, on: Boolean) = Radios.tryTo { radios.btConnect(address, on) }

    private companion object {
        // StatusBarManager.DISABLE_EXPAND | NOTIFICATION_ICONS | SYSTEM_INFO | CLOCK.
        // NOTIFICATION_ALERTS (0x40000) is left out on purpose: it also mutes notification
        // sound and vibration, and incoming-call popups must keep working.
        const val FLAGS = 0x00010000 or 0x00020000 or 0x00100000 or 0x00800000
    }
}
