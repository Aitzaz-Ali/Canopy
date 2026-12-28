package app.topline

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

private fun BaseScreen.iconButton(icon: Int, desc: String) = ImageView(this).apply {
    setImageResource(icon); imageTintList = ColorStateList.valueOf(onSurfaceDim); contentDescription = desc; scaleType = ImageView.ScaleType.CENTER
    background = ripple(this@iconButton, 0, 24, onSurface); isFocusable = true
}

/** Drag to reorder, tap to resize, remove or add. Screen readers get the same as named actions. */
class TileEditor(private val act: BaseScreen) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var shown = mutableListOf<Pair<String, Int>>(); private var hidden = mutableListOf<String>()
    private lateinit var drag: ItemTouchHelper
    private fun dp(v: Number) = act.dp(v)
    private class H(v: View) : RecyclerView.ViewHolder(v)
    private class Row(val root: LinearLayout, val handle: ImageView, val icon: ImageView, val name: TextView, val size: MaterialButton, val button: ImageView) : RecyclerView.ViewHolder(root) { var actions = listOf<Int>() }

    init { load() }
    @SuppressLint("NotifyDataSetChanged") fun load() {
        shown = Look(act).tiles.filter { it.first in TILE_INFO }.toMutableList(); hidden = TILE_INFO.keys.filter { k -> shown.none { it.first == k } }.toMutableList(); notifyDataSetChanged()
    }
    private fun save() = act.prefs().edit().putString("tiles", shown.joinToString(",") { "${it.first}:${it.second}" }).apply()

    // Position 0 is the first heading, then the shown tiles, then a second heading and the hidden ones.
    override fun getItemCount() = 1 + shown.size + if (hidden.isEmpty()) 0 else 1 + hidden.size
    override fun getItemViewType(p: Int) = if (p == 0 || p == shown.size + 1) 0 else 1

    override fun onCreateViewHolder(g: ViewGroup, t: Int): RecyclerView.ViewHolder {
        if (t == 0) return H(act.styled(M.style.TextAppearance_Material3_LabelLarge, act.primary).apply {
            setPadding(dp(16), dp(16), dp(16), dp(8)); layoutParams = RecyclerView.LayoutParams(-1, -2); ViewCompat.setAccessibilityHeading(this, true) })
        val handle = act.iconButton(R.drawable.ic_drag, "").apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val icon = ImageView(act).apply { imageTintList = ColorStateList.valueOf(act.onSurface) }
        val name = act.styled(M.style.TextAppearance_Material3_BodyLarge, act.onSurface).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val size = MaterialButton(act, null, M.attr.materialButtonOutlinedStyle).apply { minWidth = dp(76); minimumWidth = dp(76); setPadding(dp(8), 0, dp(8), 0) }
        val button = act.iconButton(R.drawable.ic_remove, "")
        val root = LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(64); setPadding(dp(4), dp(4), dp(8), dp(4)); layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
            addView(handle, LinearLayout.LayoutParams(dp(48), dp(48))); addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
            addView(name, LinearLayout.LayoutParams(0, -2, 1f)); addView(size, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) }); addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        return Row(root, handle, icon, name, size, button)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onBindViewHolder(h: RecyclerView.ViewHolder, p: Int) {
        if (h !is Row) { (h.itemView as TextView).text = if (p == 0) "Shown. Drag to reorder" else "Hidden"; return }
        val on = p <= shown.size; val id = if (on) shown[p - 1].first else hidden[p - shown.size - 2]
        val (name, ic) = TILE_INFO[id]!!; val look = Look(act)
        h.icon.setImageResource(ic); h.name.text = name
        h.handle.visibility = if (on) View.VISIBLE else View.INVISIBLE
        h.handle.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) drag.startDrag(h); false }
        val wide = on && shown[p - 1].second == 2
        // These looks give every tile the same size.
        h.size.visibility = if (on && look.mode != TileMode.CIRCLE && !look.style.allWide) View.VISIBLE else View.GONE
        h.size.text = if (wide) "Wide" else "Small"; h.size.contentDescription = "$name size, ${if (wide) "wide" else "small"}"
        h.size.setOnClickListener { at(id)?.let { i -> shown[i] = id to 3 - shown[i].second; save(); notifyItemChanged(i + 1) } }
        h.button.setImageResource(if (on) R.drawable.ic_remove else R.drawable.ic_add); h.button.contentDescription = if (on) "Hide $name" else "Show $name"
        h.button.isEnabled = !on || shown.size > 1; h.button.alpha = if (h.button.isEnabled) 1f else .4f
        h.button.setOnClickListener { val i = at(id); if (i == null) { hidden.remove(id); shown += id to 1 } else { shown.removeAt(i); hidden.add(0, id) }; save(); redraw() }
        h.root.background = Group.rowBackground(act, p == 1 || p == shown.size + 2, p == shown.size || p == itemCount - 1)
        h.actions.forEach { ViewCompat.removeAccessibilityAction(h.root, it) }
        h.actions = if (!on) emptyList() else buildList {
            if (p > 1) add(ViewCompat.addAccessibilityAction(h.root, "Move up") { _, _ -> move(p, p - 1); save(); redraw(); true })
            if (p < shown.size) add(ViewCompat.addAccessibilityAction(h.root, "Move down") { _, _ -> move(p, p + 1); save(); redraw(); true })
        }
    }
    private fun at(id: String) = shown.indexOfFirst { it.first == id }.takeIf { it >= 0 }
    @SuppressLint("NotifyDataSetChanged") private fun redraw() = notifyDataSetChanged()
    private fun move(from: Int, to: Int) { shown.add(to - 1, shown.removeAt(from - 1)); notifyItemMoved(from, to) }

    fun attach(l: RecyclerView) {
        drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = true
            override fun getDragDirs(r: RecyclerView, h: RecyclerView.ViewHolder) = if (h is Row && h.bindingAdapterPosition in 1..shown.size) super.getDragDirs(r, h) else 0
            override fun canDropOver(r: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = b.bindingAdapterPosition in 1..shown.size
            override fun onMove(r: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean { move(a.bindingAdapterPosition, b.bindingAdapterPosition); return true }
            override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) {}
            override fun onSelectedChanged(h: RecyclerView.ViewHolder?, s: Int) { super.onSelectedChanged(h, s); if (s == ItemTouchHelper.ACTION_STATE_DRAG) h?.itemView?.apply { background = Group.rowBackground(act, true, true); performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } }
            override fun clearView(r: RecyclerView, h: RecyclerView.ViewHolder) { super.clearView(r, h); save(); r.post { redraw() } }
        }).also { it.attachToRecyclerView(l) }
    }
}


/** Installed apps with the category their notifications go to. Names and icons load off the main thread. */
class AppList(private val act: BaseScreen) : RecyclerView.Adapter<AppList.Row>() {
    class App(val pkg: String, val name: String, val icon: Drawable)
    class Row(val root: LinearLayout, val icon: ImageView, val name: TextView, val about: TextView) : RecyclerView.ViewHolder(root)
    private var apps = listOf<App>(); private var routes = Sorter.routes(act)
    private fun dp(v: Number) = act.dp(v)

    @SuppressLint("NotifyDataSetChanged")
    fun load() = thread {
        val pm = act.packageManager
        val l = (pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName } + routes.keys).distinct().mapNotNull { p ->
            try { pm.getApplicationInfo(p, 0).let { App(p, pm.getApplicationLabel(it).toString(), pm.getApplicationIcon(it)) } } catch (_: PackageManager.NameNotFoundException) { null }
        }.sortedBy { it.name.lowercase() }
        act.runOnUiThread { if (!act.isDestroyed) { apps = l; notifyDataSetChanged() } }
    }.let {}

    override fun getItemCount() = apps.size
    override fun onCreateViewHolder(g: ViewGroup, t: Int): Row {
        val icon = ImageView(act); val name = act.styled(M.style.TextAppearance_Material3_BodyLarge, act.onSurface); val about = act.styled(M.style.TextAppearance_Material3_BodyMedium, act.onSurfaceDim)
        return Row(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(72); setPadding(dp(16), dp(10), dp(16), dp(10)); layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
            addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(16) })
            addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(about) }, LinearLayout.LayoutParams(0, -2, 1f))
        }, icon, name, about)
    }
    override fun onBindViewHolder(h: Row, p: Int) {
        val a = apps[p]; val t = routes[a.pkg]
        h.icon.setImageDrawable(a.icon); h.name.text = a.name; h.about.text = t?.label ?: "Automatic"; h.about.setTextColor(if (t == null) act.onSurfaceDim else act.primary)
        h.root.background = Group.rowBackground(act, p == 0, p == apps.lastIndex)
        h.root.setOnClickListener {
            val all = Topic.entries
            MaterialAlertDialogBuilder(act).setTitle(a.name).setSingleChoiceItems((listOf("Automatic") + all.map { it.label }).toTypedArray(), routes[a.pkg]?.let { all.indexOf(it) + 1 } ?: 0) { d, k ->
                routes = if (k == 0) routes - a.pkg else routes + (a.pkg to all[k - 1]); Sorter.saveRoutes(act, routes); notifyItemChanged(p); d.dismiss()
            }.setNegativeButton("Cancel", null).show()
        }
    }
}
