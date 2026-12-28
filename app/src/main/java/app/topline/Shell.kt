package app.topline

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** App-side handle on the Shizuku helper process. State is only touched on the main thread. */
object Shell {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var started = false
    @Volatile private var service: IShellService? = null
    val listeners = LinkedHashSet<() -> Unit>()

    val connected get() = service != null
    val running get() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    val permitted get() = running && runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    private val args = Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name))
        .daemon(false).processNameSuffix("shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName, b: IBinder) {
            service = IShellService.Stub.asInterface(b); changed()
        }
        override fun onServiceDisconnected(n: ComponentName) {
            service = null; changed()
            main.postDelayed({ bind() }, 1500)
        }
    }

    fun start() {
        if (started) return
        started = true
        Shizuku.addBinderReceivedListenerSticky { main.post { bind(); changed() } }
        Shizuku.addBinderDeadListener { main.post { service = null; changed() } }
        Shizuku.addRequestPermissionResultListener { _, _ -> main.post { bind(); changed() } }
    }

    fun requestPermission() { if (running) runCatching { Shizuku.requestPermission(1) } }

    private fun bind() {
        if (!permitted || connected) return
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure { Log.e("Topline", "bind failed", it) }
    }

    private fun changed() = listeners.toList().forEach { it() }

    /** Result is null if the helper is unavailable. */
    fun exec(vararg cmd: String, done: (String?) -> Unit = {}) {
        io.execute {
            val r = runCatching { service?.exec(arrayOf(*cmd)) }.getOrNull()
            if (r?.startsWith("ERROR") == true) Log.w("Topline", "${cmd.joinToString(" ")} -> $r")
            main.post { done(r) }
        }
    }

    /** Runs [f] on the helper off the main thread. A missing helper counts as a failure. */
    fun <T> call(what: String, f: (IShellService) -> T, done: (Result<T>) -> Unit = {}) = io.execute {
        val r = runCatching { f(service ?: throw IllegalStateException("helper not connected")) }
        r.exceptionOrNull()?.let { Log.w("Topline", "$what: $it") }
        main.post { done(r) }
    }

    fun hideStock(hidden: Boolean, done: (Boolean) -> Unit = {}) {
        io.execute {
            val s = service
            val err = if (s == null) "helper not connected" else
                runCatching { s.setStockHidden(hidden) }.getOrElse { it.toString() }
            if (err != null) Log.w("Topline", "hideStock($hidden): $err")
            main.post { done(err == null) }
        }
    }

    fun watchBar(cb: IBarTouch?, w: Int = 0, h: Int = 0, rotation: Int = 0, bar: Int = 0, done: (Boolean) -> Unit) = io.execute {
        val s = service
        val err = if (s == null) "helper not connected" else runCatching { s.watchBar(cb, w, h, rotation, bar) }.getOrElse { it.toString() }
        if (err != null) Log.w("Topline", "watchBar: $err")
        main.post { done(err == null) }
    }

    /** Grants everything the app needs. Reports the steps that failed. */
    fun grantAll(c: Context, done: (List<String>) -> Unit) {
        val pkg = c.packageName
        val a11y = "$pkg/${BarService::class.java.name}"
        val notif = "$pkg/${NotifService::class.java.name}"
        io.execute {
            val s = service
            if (s == null) { main.post { done(listOf("Shizuku helper is not connected")) }; return@execute }
            val failed = mutableListOf<String>()
            fun run(name: String?, vararg cmd: String): String {
                val out = runCatching { s.exec(arrayOf(*cmd)) }.getOrElse { "ERROR: $it" }
                if (name != null && out.startsWith("ERROR")) failed += "$name: ${out.take(160)}"
                return out
            }
            run("Signal strength", "pm", "grant", pkg, "android.permission.READ_PHONE_STATE")
            run("Brightness and rotation", "appops", "set", pkg, "WRITE_SETTINGS", "allow")
            run("Do Not Disturb", "cmd", "notification", "allow_dnd", pkg)
            // Optional: only exist on newer Android versions.
            run(null, "appops", "set", pkg, "ACCESS_RESTRICTED_SETTINGS", "allow")
            run(null, "appops", "set", pkg, "RECEIVE_SENSITIVE_NOTIFICATIONS", "allow")
            run(null, "cmd", "deviceidle", "whitelist", "+$pkg")
            run("Notification access", "cmd", "notification", "allow_listener", notif)
            // Append to the list so other accessibility services stay enabled.
            val cur = run("Accessibility", "settings", "get", "secure", "enabled_accessibility_services")
            if (!cur.startsWith("ERROR")) {
                val list = cur.split(':').filter { it.isNotBlank() && it != "null" }
                if (list.none { ComponentName.unflattenFromString(it) == ComponentName.unflattenFromString(a11y) })
                    run("Accessibility", "settings", "put", "secure", "enabled_accessibility_services", (list + a11y).joinToString(":"))
                run("Accessibility", "settings", "put", "secure", "accessibility_enabled", "1")
            }
            main.post { done(failed) }
        }
    }
}
