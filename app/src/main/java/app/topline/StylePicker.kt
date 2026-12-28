package app.topline

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.R as M

/** A row of small shades, one per style, to choose from by eye. */
@SuppressLint("ViewConstructor")
class StylePicker(private val act: BaseScreen) : LinearLayout(act) {
    private val line = LinearLayout(act)
    private val scroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(12), 0, dp(12), 0); addView(line) }
    private val about = act.styled(M.style.TextAppearance_Material3_BodyMedium, act.onSurfaceDim)
    private var first = true

    init {
        orientation = VERTICAL; setPadding(0, dp(16), 0, dp(16))
        STYLES.forEach { s ->
            val frame = FrameLayout(act).apply { setPadding(dp(5), dp(5), dp(5), dp(5)); addView(PreviewView(act, s.id, true), FrameLayout.LayoutParams(dp(120), dp(208))) }
            line.addView(LinearLayout(act).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = "${s.name}. ${s.about}"
                addView(frame)
                addView(act.styled(M.style.TextAppearance_Material3_LabelLarge, act.onSurface, s.name.substringBefore(" (")).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LayoutParams(dp(130), -2).apply { topMargin = dp(6) })
                setOnClickListener { act.prefs().edit().putString("style", s.id).apply() }
                ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(h: View, i: AccessibilityNodeInfoCompat) { super.onInitializeAccessibilityNodeInfo(h, i); i.className = "android.widget.RadioButton"; i.isCheckable = true; i.isChecked = h.isSelected }
                })
            }, LayoutParams(-2, -2).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        addView(scroll)
        addView(about, LayoutParams(-1, -2).apply { topMargin = dp(12); marginStart = dp(16); marginEnd = dp(16) })
    }

    fun sync() {
        val now = Look(act).style
        STYLES.forEachIndexed { i, s ->
            val v = line.getChildAt(i) as LinearLayout; val on = s.id == now.id; v.isSelected = on
            v.getChildAt(0).background = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(16).toFloat(); if (on) setStroke(dp(3), act.primary) }
            (v.getChildAt(1) as TextView).setTextColor(if (on) act.primary else act.onSurface)
        }
        about.text = now.about
        if (first) { first = false; scroll.post { val v = line.getChildAt(STYLES.indexOf(now)); scroll.scrollTo((v.left - (scroll.width - v.width) / 2).coerceAtLeast(0), 0) } }
    }
    private fun dp(v: Number) = act.dp(v)
}
