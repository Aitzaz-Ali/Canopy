package app.topline

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import android.view.View
import java.util.Date

data class Status(
    val battery: Int = 100, val charging: Boolean = false, val saver: Boolean = false,
    /** 0..4, or -1 when off. */
    val wifi: Int = -1, val cell: Int = -1,
    val airplane: Boolean = false, val bluetooth: Boolean = false, val alarm: Boolean = false,
    val dnd: Boolean = false, val ringer: Int = 2,
)

/** The whole status bar, painted in one pass. */
class BarView(c: Context) : View(c) {
    var status = Status(); set(v) { if (field != v) { field = v; invalidate(); describe() } }
    var icons: List<Drawable> = emptyList(); set(v) { field = v; invalidate() }
    var tint = Color.WHITE; set(v) { if (field != v) { field = v; invalidate() } }
    var solid = false; set(v) { field = v; invalidate() }
    var content = true; set(v) { if (field != v) { field = v; invalidate() } }
    /** Horizontal pixels taken by the camera or a pill around it. */
    var reserved: IntRange? = null; set(v) { if (field != v) { field = v; invalidate() } }

    var batteryStyle = "pill"; set(v) { field = v; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()
    private val cache = HashMap<Int, Drawable>()
    private fun res(id: Int) = cache.getOrPut(id) { context.getDrawable(id)!!.mutate() }
    private fun d(v: Float) = v * resources.displayMetrics.density

    fun describe() {
        val s = status
        contentDescription = "Status bar. ${clock()}. Battery ${s.battery} percent" + if (s.charging) ", charging" else ""
    }

    private fun clock() = DateFormat.getTimeFormat(context).format(Date()).let {
        if (DateFormat.is24HourFormat(context)) it else it.replace(Regex("[\\s\\u202f]*[AaPp]\\.?[Mm]\\.?"), "")
    }

    private fun icon(cv: Canvas, dr: Drawable, x: Float, size: Float) {
        val y = (height - size) / 2
        dr.setTint(tint); dr.setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt()); dr.draw(cv)
    }

    override fun onDraw(cv: Canvas) {
        if (!content) return
        if (solid) reserved?.takeIf { it.last - it.first > width / 8 }.let { gap ->
            // A pill window can sit below ours, so paint around it rather than over it.
            p.color = Color.BLACK
            if (gap == null) cv.drawColor(Color.BLACK) else {
                cv.drawRect(0f, 0f, gap.first.toFloat(), height.toFloat(), p)
                cv.drawRect(gap.last.toFloat(), 0f, width.toFloat(), height.toFloat(), p)
            }
        }
        val pad = d(20f); val gap = d(4f); val size = d(15f); val cy = height / 2f
        p.color = tint; p.style = Paint.Style.FILL
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); p.textSize = d(14f)

        // Right side, drawn right to left.
        var x = width - pad
        x = (if (batteryStyle == "pill") battery(cv, x, cy) else cell(cv, x, cy, batteryStyle == "percent")) - gap * 1.5f
        if (status.airplane) { x -= size; icon(cv, res(R.drawable.ic_airplane), x, size); x -= gap }
        else if (status.cell >= 0) { x -= d(14f); bars(cv, x, cy, status.cell); x -= gap }
        if (status.wifi >= 0) { x -= d(16f); wifi(cv, x, cy, status.wifi); x -= gap }
        val small = buildList {
            if (status.ringer == 0) add(R.drawable.ic_mute) else if (status.ringer == 1) add(R.drawable.ic_vibrate)
            if (status.dnd) add(R.drawable.ic_dnd)
            if (status.bluetooth) add(R.drawable.ic_bluetooth)
            if (status.alarm) add(R.drawable.ic_alarm)
        }
        val rightLimit = reserved?.last?.takeIf { it < width - pad }?.toFloat() ?: (width / 2f)
        for (id in small) { if (x - size < rightLimit + gap) break; x -= size; icon(cv, res(id), x, size); x -= gap }

        // Left side.
        val t = clock(); p.color = tint
        cv.drawText(t, pad, cy - (p.ascent() + p.descent()) / 2, p)
        var lx = pad + p.measureText(t) + d(8f)
        val limit = minOf(reserved?.first?.takeIf { it > pad }?.toFloat() ?: (width / 2f), x) - gap
        for ((i, dr) in icons.withIndex()) {
            val more = i < icons.lastIndex
            if (lx + size + (if (more) d(7f) else 0f) > limit) {
                if (lx + d(4f) <= limit) cv.drawCircle(lx + d(2f), cy, d(2f), p)
                break
            }
            icon(cv, dr, lx, size); lx += size + gap
        }
    }

    private fun battery(cv: Canvas, right: Float, cy: Float): Float {
        val w = d(27f); val h = d(14f); val l = right - w
        r.set(l, cy - h / 2, right, cy + h / 2)
        p.color = withAlpha(tint, .3f); cv.drawRoundRect(r, h / 2, h / 2, p)
        cv.save(); path.reset(); path.addRoundRect(r, h / 2, h / 2, Path.Direction.CW); cv.clipPath(path)
        p.color = when {
            status.charging -> 0xFF35A853.toInt()
            status.battery <= 15 -> 0xFFE5484D.toInt()
            status.saver -> 0xFFE8A317.toInt()
            else -> tint
        }
        val coloured = p.color != tint
        cv.drawRect(l, r.top, l + w * status.battery / 100f, r.bottom, p); cv.restore()
        val size = p.textSize
        p.textSize = d(10.5f); p.textAlign = Paint.Align.CENTER
        // The number sits over the filled part, so it needs the opposite of the bar tint.
        p.color = if (coloured || status.battery < 45) tint else if (tint == Color.WHITE) Color.BLACK else Color.WHITE
        cv.drawText("${status.battery}", r.centerX(), cy - (p.ascent() + p.descent()) / 2, p)
        p.textAlign = Paint.Align.LEFT; p.textSize = size
        return l
    }

    /** Upright battery, with the number beside it if [text]. */
    private fun cell(cv: Canvas, right: Float, cy: Float, text: Boolean): Float {
        val w = d(8.5f); val h = d(13f); val l = right - w; val top = cy - h / 2
        path.reset(); r.set(l, top + d(1.5f), right, top + h); path.addRoundRect(r, d(1.8f), d(1.8f), Path.Direction.CW)
        r.set(l + w * .28f, top, right - w * .28f, top + d(2f)); path.addRect(r, Path.Direction.CW)
        cv.save(); cv.clipPath(path); cv.drawColor(withAlpha(tint, .3f))
        p.color = if (status.charging) 0xFF35A853.toInt() else if (status.battery <= 15) 0xFFE5484D.toInt() else tint
        cv.drawRect(l, top + h * (1 - status.battery / 100f), right, top + h, p); cv.restore()
        if (!text) return l
        val t = "${status.battery}%"; p.color = tint
        val x = l - d(4f) - p.measureText(t)
        cv.drawText(t, x, cy - (p.ascent() + p.descent()) / 2, p)
        return x
    }

    private fun bars(cv: Canvas, x: Float, cy: Float, level: Int) {
        val w = d(2.6f); val step = d(3.7f); val bottom = cy + d(5.5f)
        for (i in 0 until 4) {
            p.color = if (i < level) tint else withAlpha(tint, .3f)
            r.set(x + i * step, bottom - d(3.5f + i * 2.5f), x + i * step + w, bottom)
            cv.drawRoundRect(r, d(1f), d(1f), p)
        }
    }

    private fun wifi(cv: Canvas, x: Float, cy: Float, level: Int) {
        val cx = x + d(8f); val by = cy + d(5.5f)
        fun wedge(rad: Float) { r.set(cx - rad, by - rad, cx + rad, by + rad); cv.drawArc(r, 225f, 90f, true, p) }
        p.color = withAlpha(tint, .3f); wedge(d(11.5f))
        p.color = tint; if (level > 0) wedge(d(11.5f) * (level + 1) / 5f)
    }
}
