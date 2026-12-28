package app.topline

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import android.view.View
import java.util.Date
import java.util.Locale

/** A small drawing of the shade with the current settings, or with [only] that style. [full] shows every tile row. */
@SuppressLint("ViewConstructor")
class PreviewView(c: Context, private val only: String? = null, private val full: Boolean = false) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path(); private val r = RectF()
    private var look = Look(c, only); private var pal = Palette(c, look)
    private val icons = HashMap<Int, Drawable>()
    private val on = setOf("wifi", "bt", "data", "location")

    init { contentDescription = "Preview of the shade"; if (only != null) importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun refresh() { look = Look(context, only); pal = Palette(context, look); invalidate() }

    private fun font(bold: Boolean) = Typeface.create(look.font ?: Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL), if (bold && look.font != null) Typeface.BOLD else Typeface.NORMAL)
    private fun text(cv: Canvas, t: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false, max: Float = 1000f) {
        p.typeface = font(bold); p.textSize = size; p.color = color; p.style = Paint.Style.FILL
        val n = p.breakText(t, true, max, null); cv.drawText(if (n < t.length) t.take((n - 1).coerceAtLeast(0)) + "…" else t, x, y, p)
    }
    private fun icon(cv: Canvas, id: Int, x: Float, y: Float, size: Float, color: Int) =
        icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }.let { it.setTint(color); it.setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt()); it.draw(cv) }
    private fun box(cv: Canvas, l: Float, t: Float, rt: Float, b: Float, rad: Float, kind: String, fill: Int, line: Float) =
        Shaped(kind).apply { radius = rad; setColor(fill); setStroke(line, pal.line); bounds = Rect(l.toInt(), t.toInt(), rt.toInt(), b.toInt()); draw(cv) }

    /** Everything below is in dp of a 400 dp wide screen, scaled to this view. */
    override fun onDraw(cv: Canvas) {
        val k = width / W; val h = height / k
        cv.save(); cv.scale(k, k)
        clip.reset(); r.set(0f, 0f, W, h); clip.addRoundRect(r, 36f, 36f, Path.Direction.CW); cv.clipPath(clip)
        if (look.glass || look.popup) {
            fun a(id: Int) = context.getColor(id)
            p.shader = LinearGradient(0f, 0f, W, h, intArrayOf(a(android.R.color.system_accent1_400), a(android.R.color.system_accent3_300), a(android.R.color.system_accent1_700)), null, Shader.TileMode.CLAMP)
            p.style = Paint.Style.FILL; p.color = Color.BLACK; cv.drawPaint(p); p.shader = null
        }
        if (look.popup) {
            status(cv)
            // Drawn once without showing it, to learn how tall the card has to be.
            val end = Picture().let { q -> content(q.beginRecording(400, 2000), 40f).also { q.endRecording() } }.coerceAtMost(h - 14)
            r.set(8f, 36f, W - 8, end); clip.reset(); clip.addRoundRect(r, 26f, 26f, Path.Direction.CW)
            cv.save(); cv.clipPath(clip); cv.drawColor(withAlpha(pal.scrim, look.tint)); content(cv, 40f); cv.restore()
        } else { cv.drawColor(withAlpha(pal.scrim, look.tint)); status(cv); content(cv, 46f) }
        cv.restore()
    }

    private fun status(cv: Canvas) {
        val color = if (look.popup) Color.WHITE else pal.text
        text(cv, DateFormat.getTimeFormat(context).format(Date()).filter { it.isDigit() || it == ':' }, 22f, 25f, 14f, color, true)
        p.color = color; r.set(350f, 13f, 378f, 27f); cv.drawRoundRect(r, 7f, 7f, p); icon(cv, R.drawable.ic_wifi, 328f, 12f, 16f, color)
    }

    /** Everything on the sheet. Returns where it ends. */
    private fun content(cv: Canvas, top: Float): Float {
        val s = look.style; var y = top
        val now = Date(); val clock = DateFormat.getTimeFormat(context).format(now); val digits = clock.filter { it.isDigit() || it == ':' }
        val day = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd"), now).toString()
        if (s.bigClock) { text(cv, if (s.dots) digits else clock, 20f, y + 34, 38f, pal.text, s.dots); text(cv, day, 20f, y + 56, 14f, pal.sub); y += 68 }
        else { text(cv, day, 20f, y + 24, 16f, pal.text, true); y += 44 }
        icon(cv, R.drawable.ic_settings, 352f, y - 38, 24f, pal.text)
        val bright = look.brightAlways
        if (bright) { slider(cv, y); y += 52 }
        val rows = packTiles(look, look.columns)
        rows.take(if (full) rows.size else 2).forEach { y = row(cv, it, y) }
        if (full && !bright) { slider(cv, y + 4); y += 56 }
        y += 10
        for (i in 0..1) {
            val big = s.card.toFloat(); val hgt = when (look.density) { "compact" -> 58f; "expansive" -> 104f; else -> 82f }
            box(cv, 12f, y, W - 12, y + hgt, big, "round", if (look.glass) withAlpha(pal.card, if (look.clear) .88f else .72f) else pal.card, look.border)
            p.style = Paint.Style.FILL; p.color = pal.accent; cv.drawCircle(38f, y + hgt / 2, 12f, p)
            text(cv, if (i == 0) "Message" else "Calendar", 62f, y + hgt / 2 - 3, 15f, pal.text, true); text(cv, if (i == 0) "See you at six" else "Starts in 15 minutes", 62f, y + hgt / 2 + 16, 13f, pal.sub)
            y += hgt + s.cardGap
        }
        return y + 8
    }

    private fun row(cv: Canvas, r: List<Pair<String, Int>>, top: Float): Float {
        val s = look.style; val circle = look.mode == TileMode.CIRCLE; val cell = (W - 24) / look.columns; var x = 12f
        val h = if (circle) 56f else look.height.toFloat(); val y = top + s.gap
        for ((id, span) in r) {
            val (name, ic) = TILE_INFO[id]!!; val active = id in on; val w = cell * span; val g = s.gap / 2f
            val fg = if (active) pal.onAccent else pal.text; val wide = !circle && span > 1
            val fill = if (active) pal.accent else if (s.outline) Color.TRANSPARENT else if (look.glass) withAlpha(pal.text, .12f) else pal.card
            val kind = if (wide && (look.kind == "clover" || look.kind == "burst")) "round" else look.kind
            val l = if (circle) x + w / 2 - 28 else x + g; val rt = if (circle) l + 56 else x + w - g
            box(cv, l, y, rt, y + h, (if (active) look.onRadius else look.offRadius).toFloat().coerceAtMost(h / 2), kind, fill, if (active && !s.neon) 0f else look.border)
            if (wide) { icon(cv, ic, l + 16, y + h / 2 - 12, 24f, fg); text(cv, name, l + 52, y + h / 2 + 5, 14f, fg, true, rt - l - 60) }
            else icon(cv, ic, (l + rt) / 2 - 12, y + h / 2 - 12, 24f, fg)
            if (circle) { p.textAlign = Paint.Align.CENTER; text(cv, name, x + w / 2, y + h + 18, 12f, pal.text, max = w - 4); p.textAlign = Paint.Align.LEFT }
            x += w
        }
        return y + h + if (circle) 26 else 0
    }

    private fun slider(cv: Canvas, y: Float) {
        p.style = Paint.Style.FILL; val mid = W * .62f
        p.color = withAlpha(pal.accent, .28f); r.set(12f, y, W - 12, y + 42); cv.drawRoundRect(r, 18f, 18f, p)
        p.color = pal.accent; r.set(12f, y, mid, y + 42); cv.drawRoundRect(r, 18f, 18f, p); icon(cv, R.drawable.ic_sun, 26f, y + 11, 20f, pal.onAccent)
    }
    private companion object { const val W = 400f }
}
