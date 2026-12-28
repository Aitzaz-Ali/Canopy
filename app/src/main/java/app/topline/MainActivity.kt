package app.topline

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton

/** Home of the settings: is it working, and where everything else is. */
class MainActivity : BaseScreen() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (b == null && !Access.ready(this) && !prefs().getBoolean("setupDone", false)) startActivity(Intent(this, SetupActivity::class.java))
        largePage("Topline", up = false) {
            attention(this)
            group {
                switch("Use Topline", 0, { if (Access.ready(context)) "Replaces the status bar and notification shade" else "Finish setup first" }, { true },
                    { Access.ready(context) }, { prefs().getBoolean("enabled", false) }) { prefs().edit().putBoolean("enabled", it).apply() }
                item("Open the shade", summary = { "See your changes" }, visible = { prefs().getBoolean("enabled", false) && BarService.live != null && Shell.connected }) { BarService.live?.openShade() }
            }
            section("Customize")
            group {
                page("Style and colors", "look", R.drawable.ic_palette) { Look(context).style.name }
                page("Quick settings tiles", "tiles", R.drawable.ic_grid) { "Order, shape and size" }
                page("Notifications", "notifications", R.drawable.ic_bell) { "Card size, tabs and hidden categories" }
                page("Gestures and panels", "behaviour", R.drawable.ic_swipe) { "What a pull from the top opens" }
                page("Status bar", "bar", R.drawable.ic_phone) { "Battery icon, background and camera pill" }
            }
            section("System")
            group {
                page("Setup and access", "access", R.drawable.ic_shield) { if (Access.shizukuStep(context) == null && Access.complete(context)) "Everything is ready" else "Needs attention" }
                page("About", "about", R.drawable.ic_settings) { "Version ${BuildConfig.VERSION_NAME}, privacy and reset" }
            }
        }
    }

    private fun Group.page(name: String, id: String, icon: Int, summary: () -> String) = item(name, icon, summary, badge = true) { startActivity(PageActivity.intent(context, id)) }

    /** Appears only while something stops Topline from running, with the button that fixes it. */
    private fun attention(col: Column) {
        val fg = themed(M.attr.colorOnErrorContainer)
        val title = styled(M.style.TextAppearance_Material3_TitleMedium, fg); val text = styled(M.style.TextAppearance_Material3_BodyMedium, fg)
        val go = MaterialButton(this).apply { backgroundTintList = ColorStateList.valueOf(themed(androidx.appcompat.R.attr.colorError)); setTextColor(themed(M.attr.colorOnError)) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(themed(M.attr.colorErrorContainer), dp(20).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(LinearLayout(context).apply {
                addView(ImageView(context).apply { setImageResource(R.drawable.ic_warning); imageTintList = ColorStateList.valueOf(fg) }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(text, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }) }, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(go, LinearLayout.LayoutParams(-2, -2).apply { gravity = android.view.Gravity.END; topMargin = dp(8) })
        }
        col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        onSync {
            val s = Access.shizukuStep(this) ?: when {
                !Access.ready(this) -> Access.Step("Finish setup", "Topline still needs access to notifications and the status bar.", "Continue") { it.startActivity(Intent(it, SetupActivity::class.java)) }
                prefs().getBoolean("hideFailed", false) -> Access.Step("Topline is off", "This phone refused to hide its own status bar, so Topline stayed off.", null)
                else -> null
            }
            card.visibility = if (s == null) View.GONE else View.VISIBLE
            if (s != null) { title.text = s.title; text.text = s.text; go.text = s.button; go.visibility = if (s.button == null) View.GONE else View.VISIBLE; go.setOnClickListener { s.action(this) } }
        }
    }
}
