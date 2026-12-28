package app.topline

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.transition.TransitionManager
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.transition.MaterialSharedAxis

/** First run, one decision per screen. It can be left at any point and opened again from settings. */
class SetupActivity : BaseScreen() {
    private var step = 0
    private var busy = false
    private val last = 4
    private lateinit var column: LinearLayout
    private lateinit var next: MaterialButton
    private lateinit var back: MaterialButton

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        step = b?.getInt("step") ?: 0
        setContentView(R.layout.setup)
        column = findViewById(R.id.column); next = findViewById(R.id.next); back = findViewById(R.id.back)
        val root = column.parent.parent as View
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, i ->
            val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()); v.setPadding(s.left, s.top, s.right, s.bottom); i
        }
        val spare = ((resources.displayMetrics.widthPixels - dp(640)) / 2).coerceAtLeast(dp(24))
        column.setPadding(spare, column.paddingTop, spare, column.paddingBottom)
        next.setOnClickListener { forward() }
        back.setOnClickListener { if (step == 0) leave() else show(step - 1) }
        onBackPressedDispatcher.addCallback(this) { if (step == 0) { if (Access.ready(this@SetupActivity) || prefs().getBoolean("setupDone", false)) finish() else finishAffinity() } else show(step - 1) }
        show(step, animate = false)
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("step", step) }

    private fun leave() { prefs().edit().putBoolean("setupDone", true).apply(); finish() }

    private fun forward() {
        when (step) {
            1 -> Access.shizukuStep(this)?.let { it.action(this); return }
            2 -> if (!Access.ready(this)) { busy = true; synced(); Access.grant(this) { busy = false }; return }
            last -> { prefs().edit().putBoolean("enabled", true).putBoolean("setupDone", true).apply(); finish(); return }
        }
        show(step + 1)
    }

    private fun show(n: Int, animate: Boolean = true) {
        if (animate) TransitionManager.beginDelayedTransition(column, MaterialSharedAxis(MaterialSharedAxis.X, n > step))
        step = n; clearSyncs(); column.removeAllViews()
        val scroll = findViewById<NestedScrollView>(R.id.scroll); scroll.scrollTo(0, 0)
        findViewById<LinearProgressIndicator>(R.id.progress).apply { max = last + 1; setProgressCompat(n + 1, animate); contentDescription = "Step ${n + 1} of ${last + 1}" }
        when (n) {
            0 -> page("Welcome to Topline", "A new status bar and notification shade that look the way you want.") {
                picture(); points(R.drawable.ic_palette to "Six styles, with colors, shapes and tiles you can change", R.drawable.ic_swipe to "Follows your finger, like Android's own shade", R.drawable.ic_shield to "No internet access, so your notifications stay on your phone")
            }
            1 -> page("Connect Shizuku", "Shizuku lets Topline replace the status bar without rooting your phone.", R.drawable.ic_phone) {
                val c = Column(this)
                c.group {
                    item("Installed", trailing = tick { Shell.running || packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null }, summary = { "The free Shizuku app" })
                    item("Running", trailing = tick { Shell.running }, summary = { "Started from inside the Shizuku app" })
                    item("Allowed", trailing = tick { Shell.connected }, summary = { "Topline may use it" })
                }
                c.note("After you restart your phone, start Shizuku again. Until then you see your phone's own status bar.")
                add(c)
            }
            2 -> page("Give access", "Topline turns these on for you through Shizuku. You can turn them off in Android settings at any time.", R.drawable.ic_shield) {
                val c = Column(this); c.group { Access.needs.forEach { a -> item(a.name, a.icon, { a.why }, trailing = tick { a.ok(this@SetupActivity) }) } }; add(c)
            }
            3 -> page("Pick a style", "This is a starting point. You can change every part of it later.", R.drawable.ic_palette) {
                val c = Column(this); c.group { val p = StylePicker(this@SetupActivity); custom(p, sync = p::sync) }; add(c)
            }
            4 -> page("You're all set", if (prefs().getBoolean("enabled", false)) "Topline is on. Here is how to use it." else "Turn on Topline to replace your status bar.") {
                picture(); points(R.drawable.ic_swipe to "Swipe down from the top to open the shade, and again for all tiles", R.drawable.ic_wifi to "Touch and hold Wi-Fi, Bluetooth, Sound or Flashlight for more controls", R.drawable.ic_settings to "Open the Topline app to change anything")
            }
        }
        syncSoon(); synced()
        // Screen readers start at the new title.
        if (animate) column.findViewWithTag<View>("title")?.let { t -> t.post { t.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) } }
    }

    override fun synced() {
        if (!::next.isInitialized) return
        val shizuku = if (step == 1) Access.shizukuStep(this) else null
        val ready = step != 2 || Access.ready(this)
        next.text = when (step) { 0 -> "Get started"; 1 -> if (shizuku == null) "Next" else shizuku.button ?: "Connecting…"; 2 -> if (busy) "Working…" else if (ready) "Next" else "Give access"
            last -> if (prefs().getBoolean("enabled", false)) "Done" else "Turn on"; else -> "Next" }
        next.isEnabled = !busy && (shizuku == null || shizuku.button != null) && (step != 2 || ready || Shell.connected) && (step != last || Access.ready(this))
        back.text = if (step == 0) "Not now" else "Back"; back.isEnabled = !busy
    }

    private fun add(v: View, top: Int = 0) = column.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    private fun page(title: String, text: String, icon: Int = 0, body: () -> Unit) {
        if (icon != 0) column.addView(ImageView(this).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(primary) }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { bottomMargin = dp(16) })
        add(styled(M.style.TextAppearance_Material3_HeadlineLarge, onSurface, title).apply { tag = "title"; ViewCompat.setAccessibilityHeading(this, true) })
        add(styled(M.style.TextAppearance_Material3_BodyLarge, onSurfaceDim, text), 12)
        add(View(this).apply { minimumHeight = dp(24) })
        body()
    }

    private fun picture() {
        val p = PreviewView(this, full = false)
        val f = FrameLayout(this).apply { background = round(themed(M.attr.colorPrimaryContainer), dp(28).toFloat()); setPadding(0, dp(24), 0, dp(24)); addView(p, FrameLayout.LayoutParams(dp(232), dp(232), Gravity.CENTER)) }
        add(f); onSync(p::refresh)
    }

    private fun points(vararg l: Pair<Int, String>) = l.forEachIndexed { i, (icon, t) -> add(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(context).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(primary) }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        addView(styled(M.style.TextAppearance_Material3_BodyLarge, onSurface, t), LinearLayout.LayoutParams(0, -2, 1f))
    }, if (i == 0) 24 else 16) }

    /** Fills in once [ok]; described in words so it isn't colour alone. */
    private fun tick(ok: () -> Boolean) = ImageView(this).apply {
        setPadding(dp(4), dp(4), dp(4), dp(4)); minimumWidth = dp(24); minimumHeight = dp(24); maxWidth = dp(24); maxHeight = dp(24); adjustViewBounds = true
        onSync {
            val on = ok(); contentDescription = if (on) "Done" else "Not done yet"
            setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(if (on) themed(M.attr.colorOnPrimary) else 0)
            background = if (on) round(primary, dp(12).toFloat()) else android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(dp(2), themed(M.attr.colorOutline)) }
        }
    }
}
