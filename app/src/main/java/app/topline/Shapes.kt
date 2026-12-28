package app.topline

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A tile background. The outline is only rebuilt when its size, radius or shape changes. */
class Shaped(private val kind: String) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path(); private val r = RectF(); private var stale = true
    private var color = 0; private var stroke = 0f; private var strokeColor = 0
    var radius = 0f; set(v) { if (field != v) { field = v; stale = true; invalidateSelf() } }

    fun setColor(c: Int) { if (c != color) { color = c; invalidateSelf() } }
    fun setStroke(w: Float, c: Int) { if (w != stroke || c != strokeColor) { stroke = w; strokeColor = c; stale = true; invalidateSelf() } }
    override fun onBoundsChange(b: android.graphics.Rect) { stale = true }

    private fun build() {
        stale = false; path.reset(); r.set(bounds); r.inset(stroke / 2, stroke / 2)
        val q = radius.coerceAtMost(minOf(r.width(), r.height()) / 2); val s = q * .28f
        when (kind) {
            "leaf" -> path.addRoundRect(r, floatArrayOf(q, q, s, s, q, q, s, s), Path.Direction.CW)
            "cut" -> path.apply {
                val c = q.coerceAtMost(r.height() * .3f)
                moveTo(r.left + c, r.top); lineTo(r.right, r.top); lineTo(r.right, r.bottom - c); lineTo(r.right - c, r.bottom)
                lineTo(r.left, r.bottom); lineTo(r.left, r.top + c); close()
            }
            "clover" -> {
                path.addRect(.25f, .25f, .75f, .75f, Path.Direction.CW)
                for (x in listOf(.28f, .72f)) for (y in listOf(.28f, .72f)) path.op(Path().apply { addCircle(x, y, .28f, Path.Direction.CW) }, Path.Op.UNION)
                fit()
            }
            "burst" -> {
                for (i in 0..120) { val a = i / 120f * 2 * PI; val d = .46 + .04 * cos(10 * a); val x = (.5 + d * cos(a)).toFloat(); val y = (.5 + d * sin(a)).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                path.close(); fit()
            }
            else -> path.addRoundRect(r, q, q, Path.Direction.CW)
        }
    }
    private fun fit() = path.transform(Matrix().apply { setRectToRect(RectF(0f, 0f, 1f, 1f), r, Matrix.ScaleToFit.FILL) })

    override fun draw(cv: Canvas) {
        if (stale) build()
        p.style = Paint.Style.FILL; p.color = color; cv.drawPath(path, p)
        if (stroke > 0) { p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.color = strokeColor; cv.drawPath(path, p) }
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Clock drawn from dots, 5 by 7 per digit. */
@SuppressLint("ViewConstructor")
class DotClock(c: Context, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var text = ""; set(v) { if (field != v) { field = v; contentDescription = v; requestLayout(); invalidate() } }
    private val step get() = resources.displayMetrics.density * 5f
    private fun cols(ch: Char) = if (ch == ':') 2 else 6
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((text.sumOf { cols(it) } * step).toInt() + 1, (step * 8).toInt())
    override fun onDraw(cv: Canvas) {
        var x = 0
        for (ch in text) {
            val g = GLYPHS[ch]
            if (ch == ':') { p.color = 0xFFD71921.toInt(); dot(cv, x, 2); dot(cv, x, 4) }
            else if (g != null) for (row in 0 until 7) for (col in 0 until 5) { p.color = if (g[row] shr (4 - col) and 1 == 1) color else withAlpha(color, .1f); dot(cv, x + col, row) }
            x += cols(ch)
        }
    }
    private fun dot(cv: Canvas, col: Int, row: Int) = cv.drawCircle((col + .5f) * step, (row + 1f) * step, step * .4f, p)
    private companion object {
        val GLYPHS = mapOf(
            '0' to intArrayOf(14, 17, 19, 21, 25, 17, 14), '1' to intArrayOf(4, 12, 4, 4, 4, 4, 14), '2' to intArrayOf(14, 17, 1, 2, 4, 8, 31),
            '3' to intArrayOf(31, 2, 4, 2, 1, 17, 14), '4' to intArrayOf(2, 6, 10, 18, 31, 2, 2), '5' to intArrayOf(31, 16, 30, 1, 1, 17, 14),
            '6' to intArrayOf(6, 8, 16, 30, 17, 17, 14), '7' to intArrayOf(31, 1, 2, 4, 8, 8, 8), '8' to intArrayOf(14, 17, 17, 14, 17, 17, 14),
            '9' to intArrayOf(14, 17, 17, 15, 1, 2, 12))
    }
}
