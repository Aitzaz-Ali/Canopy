package app.topline

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Every page below the settings home. Which one is in the intent. */
class PageActivity : BaseScreen() {
    private var preview: PreviewView? = null
    private var busy = false

    companion object { fun intent(c: Context, page: String): Intent = Intent(c, PageActivity::class.java).putExtra("page", page) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        when (intent.getStringExtra("page")) {
            "look" -> look(); "tiles" -> tiles(); "edit" -> editTiles(); "notifications" -> notifications(); "apps" -> apps()
            "behaviour" -> behaviour(); "bar" -> bar(); "access" -> access(); "about" -> about(); else -> finish()
        }
    }
    override fun synced() { preview?.refresh() }

    /** Page whose preview stays in view while the options scroll underneath. */
    private fun pinnedPage(name: String, width: Int, body: View) {
        setContentView(R.layout.page_pinned); title = name
        toolbar(true).title = name
        val root = findViewById<View>(R.id.toolbar).parent as View
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, i ->
            val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()); v.setPadding(0, s.top, 0, 0); i
        }
        val pin = findViewById<FrameLayout>(R.id.pin)
        // Too short for both: the options matter more than the preview.
        if (resources.configuration.screenHeightDp < 560) pin.visibility = View.GONE
        else pin.addView(PreviewView(this, full = true).also { preview = it }, FrameLayout.LayoutParams(dp(width), dp((resources.configuration.screenHeightDp * .32f).toInt().coerceAtMost(280)), Gravity.CENTER_HORIZONTAL))
        findViewById<FrameLayout>(R.id.body).addView(body)
    }

    private fun options(l: List<Pair<String, String>>) = l.map { Opt(it.first, it.second) }

    private fun look() = pinnedPage("Style and colors", 260, scroller {
        section("Style")
        group { val p = StylePicker(this@PageActivity); custom(p, sync = p::sync) }
        section("Colors")
        group {
            fun dot(c: Int): Drawable = round(c, dp(20).toFloat())
            val night = systemNight(context)
            pictures("Accent color", "accent", "auto", listOf(
                Opt("auto", "From style", picture = dot(onSurfaceDim)),
                Opt("wallpaper", "Wallpaper", picture = dot(getColor(if (night) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)))) +
                ACCENTS.map { (k, v) -> Opt(k, v.first, picture = dot(android.graphics.Color.HSVToColor(v.second?.let { floatArrayOf(it, .55f, .85f) } ?: floatArrayOf(0f, 0f, .6f)))) })
            segmented("Wallpaper color strength", "strength", "100", options(listOf("0" to "None", "33" to "Subtle", "66" to "Medium", "100" to "Full"))) { Look(context).accent == "wallpaper" }
            choice("Theme", "theme", "system", options(listOf("system" to "Follow phone", "light" to "Light", "dark" to "Dark", "black" to "Black")))
        }
        section("Background")
        group {
            choice("Background", "background", "auto", listOf(Opt("auto", "From style"), Opt("frosted", "Frosted", "Soft blur of the app behind"), Opt("liquid", "Liquid", "Light blur with thin outlines"),
                Opt("blur", "Blurred", "Strong blur, easiest to read"), Opt("clear", "Clear", "The app behind stays sharp"), Opt("solid", "Solid", "Nothing shows through")), clear = "opacity")
            slider("Background opacity", 20, 100, 1, "%", { Look(context).glass }, { Math.round(Look(context).tint * 100) }) { prefs().edit().putInt("opacity", it).apply() }
            choice("Borders", "border", "auto", options(listOf("auto" to "From style", "0" to "None", "1" to "Subtle", "1.5" to "Distinct", "2" to "Bold")))
        }
    })

    private fun tiles() = pinnedPage("Quick settings tiles", 220, scroller {
        group { item("Arrange tiles", R.drawable.ic_grid, { "${Look(context).tiles.size} of ${TILE_INFO.size} shown" }) { startActivity(intent(context, "edit")) } }
        section("Appearance")
        group {
            fun shape(kind: String, r: Int): Drawable = Shaped(kind).apply { radius = dp(r * 40 / 72).toFloat(); setColor(onSurfaceDim) }
            val s = Look(context).style
            pictures("Shape", "shape", "auto", listOf(Opt("auto", "From style", picture = shape(s.kind, s.on))) + SHAPES.map { (k, v) -> Opt(k, v.first, picture = shape(v.third, v.second)) })
            segmented("Height", "tileHeight", "auto", options(listOf("auto" to "Style", "58" to "Short", "72" to "Medium", "84" to "Tall"))) { Look(context).mode != TileMode.CIRCLE }
            segmented("Tiles per row", "columns", "4", options(listOf("3" to "3", "4" to "4", "5" to "5")))
        }
        section("Controls")
        group {
            choice("Brightness slider", "bright", "auto", options(listOf("auto" to "From style", "always" to "Always shown", "expanded" to "Only when expanded")))
            choice("Media output and Devices buttons", "devices", "never", options(listOf("never" to "Hidden", "expanded" to "Only when expanded", "always" to "Always shown")))
        }
    })

    private fun list(a: RecyclerView.Adapter<*>) = RecyclerView(this).apply { layoutManager = LinearLayoutManager(context); adapter = a; clipToPadding = false; setHasFixedSize(true); insetBody(this) }

    private fun editTiles() {
        val a = TileEditor(this); val l = list(a); a.attach(l)
        pinnedPage("Arrange tiles", 220, l)
        toolbar(true).menu.add("Reset").setOnMenuItemClickListener {
            MaterialAlertDialogBuilder(this).setTitle("Reset tiles?").setMessage("This brings back the original tiles, sizes and order.")
                .setPositiveButton("Reset") { _, _ -> prefs().edit().remove("tiles").apply(); a.load() }.setNegativeButton("Cancel", null).show(); true
        }
    }

    private fun notifications() = largePage("Notifications", true) {
        section("Appearance")
        group {
            segmented("Card size", "density", "balanced", options(listOf("compact" to "Compact", "balanced" to "Balanced", "expansive" to "Detailed")))
            choice("Category tabs", "tabs", "off", listOf(Opt("off", "Off"), Opt("topics", "Topics", "Messages, Social, Email and more, like One UI"), Opt("priority", "Priority", "Conversations, Alerting and Silent, like Pixel"),
                Opt("essential", "Essential", "Essential and General, like Nothing"), Opt("hud", "HUD", "Comms, Tasks, Audio and System, like Cyberpunk")))
        }
        section("Order")
        group {
            toggle("Group by conversation or app", "bundle", true, summary = "Several from one group share a card you can open")
            toggle("Silent section", "silentApart", true, summary = "Keeps silent notifications below the others")
        }
        section("What to show")
        group {
            toggle("Hide ongoing notifications", "hideOngoing", false, summary = "Calls and alarms always stay")
            item("Hidden categories", summary = { hidden().let { h -> if (h.isEmpty()) "None" else Topic.entries.filter { it.name in h }.joinToString { it.label } } }) { hideDialog() }
            item("App categories", summary = { Sorter.routes(context).size.let { if (it == 0) "Chosen automatically" else if (it == 1) "1 app changed" else "$it apps changed" } }) { startActivity(intent(context, "apps")) }
        }
        section("More")
        group {
            item("Notification history", summary = { "Shows what you dismissed, in Android settings" }) { runCatching { startActivity(Intent("android.settings.NOTIFICATION_HISTORY")) } }
        }
        note("Hidden notifications stay on your phone. They just don't appear in Topline.")
    }
    private fun hidden() = prefs().getString("hiddenTopics", "")!!.split(',').filter { it.isNotEmpty() }.toSet()
    private fun hideDialog() {
        val all = Topic.entries; val h = hidden(); val on = BooleanArray(all.size) { all[it].name in h }
        MaterialAlertDialogBuilder(this).setTitle("Hidden categories").setMultiChoiceItems(all.map { it.label }.toTypedArray(), on) { _, i, v -> on[i] = v }
            .setPositiveButton("Save") { _, _ -> prefs().edit().putString("hiddenTopics", all.filterIndexed { i, _ -> on[i] }.joinToString(",") { it.name }).apply() }.setNegativeButton("Cancel", null).show()
    }

    private fun apps() {
        val a = AppList(this)
        setContentView(R.layout.page_large); title = "App categories"
        findViewById<com.google.android.material.appbar.CollapsingToolbarLayout>(R.id.collapsing).title = title; toolbar(true)
        findViewById<FrameLayout>(R.id.body).addView(list(a))
        a.load()
    }

    private fun behaviour() = largePage("Gestures and panels", true) {
        section("Pulling down")
        group {
            segmented("Shade size", "window", "popup", options(listOf("popup" to "Popup", "full" to "Full screen")))
            choice("Panels", "panels", "combined", listOf(Opt("combined", "Combined", "Notifications and quick settings together"), Opt("separate", "Split in half", "Left half for notifications, right half for quick settings"),
                Opt("right30", "Quick settings on the right", "Pull from the right 30% of the bar"), Opt("left30", "Quick settings on the left", "Pull from the left 30% of the bar"),
                Opt("notifs", "Notifications only", "Every pull opens notifications"), Opt("qs", "Quick settings only", "Every pull opens quick settings")))
            toggle("Button to switch panels", "switcher", false, summary = "At the bottom of the shade") { Look(context).separate }
            choice("When you let go halfway", "release", "snap", listOf(Opt("snap", "Open or close", "Finishes the movement, like Android"), Opt("hold", "Stay there", "The shade stays where you let go")))
        }
        section("Feedback")
        group { toggle("Vibrate at the opening point", "haptic", true, summary = "A light tick when letting go will open the shade") }
    }

    private fun bar() = largePage("Status bar", true) {
        group {
            segmented("Battery", "battery", "pill", options(listOf("pill" to "Pill", "percent" to "Icon and %", "icon" to "Icon")))
            toggle("Solid black background", "solid", false, summary = "Instead of blending with the app below")
            toggle("Leave room for a camera pill", "pill", isletOn(context), summary = "Keeps icons away from the middle of the bar")
        }
        note("Changes show at the top of the screen right away. Your phone's own status bar returns on the lock screen.")
    }

    private fun access() = largePage("Setup and access", true) {
        section("Shizuku")
        group {
            item("Shizuku", R.drawable.ic_phone, { Access.shizukuStep(context)?.text ?: "Connected" }) {
                Access.shizukuStep(context)?.action?.invoke(this@PageActivity) ?: Toast.makeText(context, "Shizuku is connected", Toast.LENGTH_SHORT).show()
            }
        }
        section("Access")
        group { Access.needs.forEach { n -> item(n.name, n.icon, { if (n.ok(context)) "On. ${n.why}" else "Off. ${n.why}" }) } }
        group {
            item("Grant missing access", R.drawable.ic_check, { if (busy) "Working…" else if (Shell.connected) "Uses Shizuku, no menus needed" else "Connect Shizuku first" },
                visible = { !Access.complete(context) }, enabled = { Shell.connected && !busy }) { busy = true; syncSoon(); Access.grant(this@PageActivity) { busy = false } }
            item("Open guided setup", R.drawable.ic_settings, { "Goes through each step again. Your settings are kept." }) { startActivity(Intent(context, SetupActivity::class.java)) }
        }
    }

    private fun about() = largePage("About", true) {
        group {
            item("Version", summary = { BuildConfig.VERSION_NAME })
            item("Privacy", summary = { "Topline has no internet access, so your notifications can't leave your phone." })
            item("After a restart", summary = { "Start Shizuku again to bring Topline back. Until then you see your phone's own status bar." })
        }
        group {
            item("Reset all settings", R.drawable.ic_rotate, { "Style, tiles, notifications and gestures" }) {
                MaterialAlertDialogBuilder(context).setTitle("Reset all settings?").setMessage("Your style, tile layout, notification and gesture choices go back to the defaults. Topline stays on, and access is kept.")
                    .setPositiveButton("Reset") { _, _ ->
                        val p = prefs(); p.edit().apply { p.all.keys.filter { it !in setOf("enabled", "setupDone", "hideFailed") }.forEach { remove(it) } }.apply()
                        Toast.makeText(context, "Settings reset", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }
}
