package app.topline

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.TextAppearanceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.R as M

fun Context.themed(attr: Int) = MaterialColors.getColor(this, attr, Color.MAGENTA)
val Context.onSurface get() = themed(M.attr.colorOnSurface)
val Context.onSurfaceDim get() = themed(M.attr.colorOnSurfaceVariant)
val Context.primary get() = themed(androidx.appcompat.R.attr.colorPrimary)
val Context.cardColour get() = themed(M.attr.colorSurfaceBright)

fun Context.styled(style: Int, colour: Int, t: CharSequence? = null) = TextView(this).apply { setTextAppearance(style); setTextColor(colour); text = t }

/** One possible value of a setting. */
class Opt(val value: String, val name: String, val about: String? = null, val picture: Drawable? = null)

/** Shared base: edge to edge, and every row refreshed together when a setting or Shizuku changes. */
abstract class BaseScreen : AppCompatActivity() {
    private val syncs = mutableListOf<() -> Unit>()
    private val run = Runnable { syncs.forEach { it() }; synced() }
    private val onPref = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> syncSoon() }
    private val onShell: () -> Unit = { syncSoon() }

    override fun onCreate(b: Bundle?) { enableEdgeToEdge(); super.onCreate(b); window.decorView.setBackgroundColor(themed(M.attr.colorSurfaceContainer)); Shell.start() }
    override fun onStart() { super.onStart(); prefs().registerOnSharedPreferenceChangeListener(onPref); Shell.listeners += onShell }
    override fun onStop() { Shell.listeners -= onShell; prefs().unregisterOnSharedPreferenceChangeListener(onPref); window.decorView.removeCallbacks(run); super.onStop() }
    override fun onResume() { super.onResume(); run.run() }
    fun onSync(f: () -> Unit) { syncs += f }
    fun clearSyncs() = syncs.clear()
    fun syncSoon() { window.decorView.removeCallbacks(run); window.decorView.post(run) }
    protected open fun synced() {}

    /** Keeps lines readable on wide screens, and clear of cutouts and the navigation bar. */
    protected fun insetBody(v: View, side: Int = 16, bottom: Boolean = true) = ViewCompat.setOnApplyWindowInsetsListener(v) { x, i ->
        val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val spare = ((resources.displayMetrics.widthPixels - dp(640)) / 2).coerceAtLeast(dp(side))
        x.setPadding(maxOf(spare, s.left + dp(side)), x.paddingTop, maxOf(spare, s.right + dp(side)), if (bottom) s.bottom + dp(24) else x.paddingBottom); i
    }

    protected fun largePage(name: String, up: Boolean, build: Column.() -> Unit) {
        setContentView(R.layout.page_large); title = name
        findViewById<CollapsingToolbarLayout>(R.id.collapsing).title = name
        toolbar(up)
        findViewById<FrameLayout>(R.id.body).addView(scroller(build))
    }

    protected fun scroller(build: Column.() -> Unit) = NestedScrollView(this).apply {
        id = R.id.scroll; clipToPadding = false; insetBody(this); isFillViewport = true
        addView(Column(this@BaseScreen).apply(build), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    protected fun toolbar(up: Boolean) = findViewById<MaterialToolbar>(R.id.toolbar).apply {
        if (up) { setNavigationIcon(R.drawable.ic_back); setNavigationIconTint(onSurface); navigationContentDescription = "Back"; setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() } }
    }
}

/** Vertical list of titled groups, the way Android's own Settings app lays them out. */
@SuppressLint("ViewConstructor")
class Column(private val act: BaseScreen) : LinearLayout(act) {
    init { orientation = VERTICAL }
    fun section(t: String) = addView(act.styled(M.style.TextAppearance_Material3_LabelLarge, act.primary, t).apply {
        setPadding(dp(16), dp(24), dp(16), dp(8)); ViewCompat.setAccessibilityHeading(this, true) })
    fun group(build: Group.() -> Unit) = Group(act).also { it.build(); addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(if (getChildAt(childCount - 1) is Group) 12 else 0) }); act.onSync(it::sync) }
    fun note(t: String) = addView(act.styled(M.style.TextAppearance_Material3_BodyMedium, act.onSurfaceDim, t).apply { setPadding(dp(16), dp(16), dp(16), dp(8)) })
    private fun dp(v: Number) = act.dp(v)
}

/** Rows that share one rounded block: large corners outside, small ones where rows meet. */
@SuppressLint("ViewConstructor")
class Group(private val act: BaseScreen) : LinearLayout(act) {
    private class Entry(val v: View, val visible: () -> Boolean, val sync: () -> Unit)
    private val rows = mutableListOf<Entry>()
    private var shown: List<View>? = null
    init { orientation = VERTICAL }
    private fun dp(v: Number) = act.dp(v)

    fun sync() {
        rows.forEach { it.v.visibility = if (it.visible()) VISIBLE else GONE; it.sync() }
        val now = rows.filter { it.v.visibility == VISIBLE }.map { it.v }
        if (now == shown) return
        shown = now
        now.forEachIndexed { i, v -> v.background = rowBackground(act, i == 0, i == now.lastIndex); (v.layoutParams as LayoutParams).topMargin = if (i == 0) 0 else dp(2) }
    }

    fun custom(v: View, visible: () -> Boolean = { true }, sync: () -> Unit = {}) { rows += Entry(v, visible, sync); addView(v, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }

    fun item(title: String, icon: Int = 0, summary: () -> CharSequence? = { null }, visible: () -> Boolean = { true }, trailing: View? = null, badge: Boolean = false, enabled: () -> Boolean = { true }, sync: () -> Unit = {}, click: (() -> Unit)? = null): View {
        val sub = act.styled(M.style.TextAppearance_Material3_BodyMedium, act.onSurfaceDim)
        val v = LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(if (badge) 76 else 64); setPadding(dp(16), dp(12), dp(16), dp(12))
            if (icon != 0) addView(ImageView(act).apply {
                setImageResource(icon)
                if (badge) { background = round(act.themed(M.attr.colorPrimaryContainer), dp(20).toFloat()); setPadding(dp(10), dp(10), dp(10), dp(10)); imageTintList = ColorStateList.valueOf(act.themed(M.attr.colorOnPrimaryContainer)) }
                else imageTintList = ColorStateList.valueOf(act.onSurfaceDim)
            }, LayoutParams(dp(if (badge) 40 else 24), dp(if (badge) 40 else 24)).apply { marginEnd = dp(16) })
            addView(LinearLayout(act).apply { orientation = VERTICAL; addView(act.styled(M.style.TextAppearance_Material3_BodyLarge, act.onSurface, title)); addView(sub) }, LayoutParams(0, WRAP_CONTENT, 1f))
            trailing?.let { addView(it, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(16) }) }
            if (click != null) setOnClickListener { click() }
        }
        custom(v, visible) {
            val t = summary(); if (sub.text.toString() != t.toString()) sub.text = t; sub.visibility = if (t.isNullOrEmpty()) GONE else VISIBLE
            val e = enabled(); if (v.isEnabled != e) v.isEnabled = e; v.alpha = if (e) 1f else .5f; sync()
        }
        return v
    }

    fun toggle(title: String, key: String, default: Boolean, icon: Int = 0, summary: String? = null, visible: () -> Boolean = { true }) =
        switch(title, icon, { summary }, visible, { true }, { act.prefs().getBoolean(key, default) }) { act.prefs().edit().putBoolean(key, it).apply() }

    fun switch(title: String, icon: Int, summary: () -> String?, visible: () -> Boolean, enabled: () -> Boolean, get: () -> Boolean, set: (Boolean) -> Unit) {
        // The whole row is the touch target, and it is announced as one switch.
        val s = MaterialSwitch(act).apply { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        val v = item(title, icon, summary, visible, s, enabled = enabled, sync = { val g = get(); if (s.isChecked != g) s.isChecked = g; s.isEnabled = enabled() }) { s.isChecked = !s.isChecked; set(s.isChecked) }
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(h: View, i: AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(h, i); i.className = "android.widget.Switch"; i.isCheckable = true; i.isChecked = s.isChecked }
        })
    }

    private fun current(key: String, default: String, o: List<Opt>) = act.prefs().getString(key, default).let { v -> o.firstOrNull { it.value == v } ?: o.first() }
    private fun save(key: String, v: String, clear: String?) = act.prefs().edit().putString(key, v).apply { clear?.let { remove(it) } }.apply()

    /** Row that shows the current value and opens a list to change it. */
    fun choice(title: String, key: String, default: String, options: List<Opt>, icon: Int = 0, clear: String? = null, visible: () -> Boolean = { true }) {
        item(title, icon, { current(key, default, options).let { it.about ?: it.name } }, visible) {
            val names = options.map { o ->
                SpannableStringBuilder(o.name).apply {
                    if (o.about != null) { append("\n"); append(o.about, TextAppearanceSpan(act, M.style.TextAppearance_Material3_BodyMedium), 0); setSpan(ForegroundColorSpan(act.onSurfaceDim), o.name.length, length, 0) }
                }
            }
            val list = object : ArrayAdapter<CharSequence>(act, M.layout.mtrl_alert_select_dialog_singlechoice, android.R.id.text1, names) {
                override fun getView(p: Int, v: View?, g: ViewGroup) = super.getView(p, v, g).apply { minimumHeight = dp(56); setPadding(paddingLeft, dp(10), paddingRight, dp(10)) }
            }
            MaterialAlertDialogBuilder(act).setTitle(title).setSingleChoiceItems(list, options.indexOf(current(key, default, options))) { d, i -> save(key, options[i].value, clear); d.dismiss() }
                .setNegativeButton("Cancel", null).show()
        }
    }

    /** Two to four short values side by side. Falls back to a list when the text is enlarged. */
    fun segmented(title: String, key: String, default: String, options: List<Opt>, visible: () -> Boolean = { true }) {
        if (resources.configuration.fontScale > 1.25f) return choice(title, key, default, options, visible = visible)
        var syncing = false
        val g = MaterialButtonToggleGroup(act).apply { isSingleSelection = true; isSelectionRequired = true }
        val ids = options.associateWith { generateViewId() }
        options.forEach { o -> g.addView(MaterialButton(act, null, M.attr.materialButtonOutlinedStyle).apply {
            id = ids[o]!!; text = o.name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(4), 0, dp(4), 0); minWidth = 0; minimumWidth = 0; insetTop = 0; insetBottom = 0; minHeight = dp(48)
        }, LayoutParams(0, WRAP_CONTENT, 1f)) }
        g.addOnButtonCheckedListener { _, id, on -> if (on && !syncing) save(key, options.first { ids[it] == id }.value, null) }
        custom(titled(title, g), visible) { syncing = true; g.check(ids[current(key, default, options)]!!); syncing = false }
    }

    /** Values that are easier to recognise than to read, such as colours and shapes. */
    fun pictures(title: String, key: String, default: String, options: List<Opt>, visible: () -> Boolean = { true }) {
        val line = LinearLayout(act)
        val cells = options.map { o ->
            val ring = FrameLayout(act).apply {
                addView(ImageView(act).apply { setImageDrawable(o.picture) }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
                addView(ImageView(act).apply { setImageResource(R.drawable.ic_check); background = round(act.primary, dp(10).toFloat()); setPadding(dp(3), dp(3), dp(3), dp(3)); imageTintList = ColorStateList.valueOf(act.themed(M.attr.colorOnPrimary)) },
                    FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END))
            }
            val name = act.styled(M.style.TextAppearance_Material3_LabelMedium, act.onSurfaceDim, o.name).apply { gravity = Gravity.CENTER; maxLines = 2 }
            LinearLayout(act).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(4), dp(8), dp(4), dp(8)); contentDescription = o.name
                background = RippleDrawable(ColorStateList.valueOf(withAlpha(act.onSurface, .12f)), null, round(Color.WHITE, dp(16).toFloat()))
                addView(ring, LayoutParams(dp(48), dp(48))); addView(name, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
                setOnClickListener { save(key, o.value, null) }
                line.addView(this, LayoutParams(dp(76 * resources.configuration.fontScale.coerceIn(1f, 1.8f)), WRAP_CONTENT))
                ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(h: View, i: AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(h, i); i.className = "android.widget.RadioButton"; i.isCheckable = true; i.isChecked = h.isSelected }
                })
            }
        }
        var first = true
        val scroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(8), 0, dp(8), 0); addView(line) }
        val v = titled(title, scroll); v.setPadding(0, v.paddingTop, 0, dp(8)); v.getChildAt(0).setPadding(dp(16), 0, dp(16), 0)
        custom(v, visible) {
            val sel = options.indexOf(current(key, default, options))
            cells.forEachIndexed { i, c -> c.isSelected = i == sel; (c.getChildAt(0) as FrameLayout).getChildAt(1).visibility = if (i == sel) VISIBLE else GONE; (c.getChildAt(1) as TextView).setTextColor(if (i == sel) act.primary else act.onSurfaceDim) }
            if (first) { first = false; scroll.post { scroll.scrollTo((cells[sel].left - scroll.width / 2 + cells[sel].width / 2).coerceAtLeast(0), 0) } }
        }
    }

    fun slider(title: String, from: Int, to: Int, step: Int, unit: String, visible: () -> Boolean, get: () -> Int, set: (Int) -> Unit) {
        val s = Slider(act).apply { valueFrom = from.toFloat(); valueTo = to.toFloat(); stepSize = step.toFloat(); setLabelFormatter { "${it.toInt()}$unit" }; contentDescription = title; isTickVisible = false }
        val v = titled(title, s); val t = v.getChildAt(0) as TextView
        fun name(n: Int) { t.text = "$title: $n$unit" }
        s.addOnChangeListener { _, x, user -> if (user) { name(x.toInt()); set(x.toInt()) } }
        custom(v, visible) { if (!s.isPressed) { val n = (from + Math.round((get() - from) / step.toFloat()) * step).coerceIn(from, to); s.value = n.toFloat(); name(n) } }
    }

    private fun titled(title: String, v: View) = LinearLayout(act).apply {
        orientation = VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(act.styled(M.style.TextAppearance_Material3_BodyLarge, act.onSurface, title)); addView(v, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    companion object {
        fun rowBackground(c: Activity, first: Boolean, last: Boolean): Drawable {
            val a = c.dp(if (first) 20 else 4).toFloat(); val b = c.dp(if (last) 20 else 4).toFloat()
            fun d(col: Int) = GradientDrawable().apply { setColor(col); cornerRadii = floatArrayOf(a, a, a, a, b, b, b, b) }
            return RippleDrawable(ColorStateList.valueOf(withAlpha(c.onSurface, .12f)), d(c.cardColour), d(Color.WHITE))
        }
    }
}
