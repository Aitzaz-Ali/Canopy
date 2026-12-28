package app.topline

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** What Topline needs from the phone, and whether it has it. */
object Access {
    class Need(val name: String, val why: String, val icon: Int, val ok: (Context) -> Boolean)

    val needs = listOf(
        Need("Accessibility service", "Draws over the status bar and opens the power menu. It doesn't read what you type.", R.drawable.ic_shield, ::service),
        Need("Notification access", "Shows your notifications in the shade", R.drawable.ic_bell, ::notifications),
        Need("Do Not Disturb", "Lets the tile turn it on and off", R.drawable.ic_dnd) { it.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted },
        Need("Phone settings", "Changes brightness and rotation", R.drawable.ic_sun) { Settings.System.canWrite(it) },
        Need("Phone state", "Shows mobile signal and network type", R.drawable.ic_data) { it.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED },
    )

    private fun service(c: Context): Boolean {
        val me = ComponentName(c, BarService::class.java)
        return Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any { ComponentName.unflattenFromString(it) == me }
    }
    private fun notifications(c: Context) = c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c, NotifService::class.java))

    /** The two the bar cannot run without. */
    fun ready(c: Context) = service(c) && notifications(c)
    fun complete(c: Context) = needs.all { it.ok(c) }

    private fun shizuku(c: Context) = c.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")

    /** One step the user still has to take. A null [action] means there is only waiting to do. */
    class Step(val title: String, val text: String, val button: String?, val action: (BaseScreen) -> Unit = {})

    fun shizukuStep(c: Context): Step? = when {
        Shell.connected -> null
        shizuku(c) == null && !Shell.running -> Step("Install Shizuku", "Topline uses the free Shizuku app to replace the status bar without rooting your phone.", "Get Shizuku") { a ->
            try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=moe.shizuku.privileged.api"))) }
            catch (_: ActivityNotFoundException) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))) } }
        }
        !Shell.running -> Step("Start Shizuku", "Shizuku isn't running. Open it, tap Start, then come back here. This is needed again after each restart.", "Open Shizuku") { a -> shizuku(a)?.let { a.startActivity(it) } }
        !Shell.permitted -> Step("Allow Shizuku access", "Shizuku is running. Topline needs your permission to use it.", "Allow access") { Shell.requestPermission() }
        else -> Step("Connecting", "Shizuku is allowed. This takes a moment.", null)
    }

    /** Turns on everything in [needs] through Shizuku, and lists anything the phone refused. */
    fun grant(a: BaseScreen, done: () -> Unit) = Shell.grantAll(a) { failed ->
        // Android needs a moment before a newly enabled service is reported as on.
        a.window.decorView.postDelayed({
            if (a.isDestroyed) return@postDelayed
            done(); a.syncSoon()
            if (failed.isNotEmpty()) MaterialAlertDialogBuilder(a).setTitle("Some access wasn't granted").setMessage(failed.joinToString("\n\n")).setPositiveButton("OK", null).show()
        }, 600)
    }
}
