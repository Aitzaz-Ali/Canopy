package app.topline

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import java.util.Date
import java.util.Locale
import kotlin.math.pow

/** Chunky slider. A SeekBar underneath, so accessibility works, with its own drawing. */
@SuppressLint("AppCompatCustomView")
class PillSlider(c: Context, private val pal: Palette, private val handle: Boolean, icon: Int, desc: String, private val moved: (Float) -> Unit) : SeekBar(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()
    private val sun = c.getDrawable(icon)!!.mutate()

    init {
        max = 1000; thumb = null; background = null; progressDrawable = null
        setPadding(0, 0, 0, 0); contentDescription = desc
        setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) {
                invalidate()
                if (user) moved(v / 1000f)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    /** Shows [v], 0 to 1, unless a finger is on the slider. */
    fun show(v: Float) { if (!isPressed) progress = (v * 1000).toInt() }

    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val h = height.toFloat()
        val track = if (handle) 40 * d else 44 * d
        val top = (h - track) / 2
        val x = w * progress / max
        val icon = (20 * d).toInt(); val iy = ((h - icon) / 2).toInt(); val pad = (14 * d).toInt()
        if (handle) {
            // Material 3 Expressive: two track pieces with a tall bar between them.
            val gap = 6 * d; val big = 14 * d; val small = 3 * d
            val hx = x.coerceIn(2 * d, w - 2 * d)
            fun piece(l: Float, rt: Float, a: Float, b: Float, color: Int) {
                if (rt - l < 1) return
                r.set(l, top, rt, top + track); path.reset()
                path.addRoundRect(r, floatArrayOf(a, a, b, b, b, b, a, a), Path.Direction.CW)
                p.color = color; cv.drawPath(path, p)
            }
            piece(0f, hx - gap, big, small, pal.accent)
            piece(hx + gap, w, small, big, withAlpha(pal.accent, .28f))
            p.color = pal.accent; r.set(hx - 2 * d, (h - 52 * d) / 2, hx + 2 * d, (h + 52 * d) / 2); cv.drawRoundRect(r, 2 * d, 2 * d, p)
            val inside = hx - gap > pad * 2 + icon
            sun.setTint(if (inside) pal.onAccent else pal.accent)
            val ix = if (inside) pad else (w - pad - icon).toInt()
            sun.setBounds(ix, iy, ix + icon, iy + icon)
        } else {
            r.set(0f, top, w, top + track); path.reset(); path.addRoundRect(r, track / 2, track / 2, Path.Direction.CW)
            cv.save(); cv.clipPath(path)
            cv.drawColor(withAlpha(pal.accent, .28f)); p.color = pal.accent; cv.drawRect(0f, top, x, top + track, p); cv.restore()
            sun.setTint(if (x > pad + icon) pal.onAccent else pal.text); sun.setBounds(pad, iy, pad + icon, iy + icon)
        }
        sun.draw(cv)
    }
}

/** Date row, tiles and brightness. [expansion] runs from the compact view (0) to everything (1). */
@SuppressLint("ViewConstructor")
class QsPanel(c: Context, private val host: ShadeView.Host, private val look: Look, private val pal: Palette,
              private val launch: (Intent) -> Unit, private val power: () -> Unit, private val toggle: () -> Unit,
              /** Opens the panel for a held tile. False if it has none. */ private val detail: (String) -> Boolean) : LinearLayout(c) {
    private val style = look.style
    private val clock = c.label(38f, pal.text)
    private val dots = if (style.dots) DotClock(c, pal.text) else null
    private val date = c.label(if (style.bigClock) 14f else 16f, if (style.bigClock) pal.sub else pal.text, !style.bigClock)
    private val more: ImageView
    private val bright = PillSlider(c, pal, style.handle, R.drawable.ic_sun, "Brightness") { v ->
        runCatching { Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (1 + 254 * v.pow(2.2f)).toInt()) }
    }
    private val refreshers = mutableListOf<() -> Unit>()
    private val first = LinearLayout(c).apply { orientation = VERTICAL }
    private val extra = LinearLayout(c).apply { orientation = VERTICAL }
    private val clip = object : FrameLayout(c) {
        override fun onMeasure(w: Int, h: Int) {
            extra.measure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(MeasureSpec.getSize(w), (extra.measuredHeight * expansion).toInt())
        }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) = extra.layout(0, 0, r - l, extra.measuredHeight)
    }.apply { addView(extra) }

    var expansion = 0f
        set(v) {
            val n = v.coerceIn(0f, 1f); if (n == field) return
            field = n; extra.alpha = n; more.rotation = 180 * n
            more.contentDescription = if (n > .5f) "Show fewer quick settings" else "Show more quick settings"
            clip.requestLayout()
        }
    val extraHeight get() = extra.measuredHeight.coerceAtLeast(1)

    init {
        orientation = VERTICAL
        val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, 0, dp(4)) }
        top.addView(LinearLayout(c).apply { orientation = VERTICAL; if (style.bigClock) addView(dots ?: clock, lp(WRAP, WRAP)); addView(date) }, lp(0, WRAP, 1f))
        more = c.iconButton(R.drawable.ic_expand, "Show more quick settings", pal.text) { toggle() }
        top.addView(more, lp(dp(48), dp(48)))
        top.addView(c.iconButton(R.drawable.ic_power, "Power menu", pal.text) { power() }, lp(dp(48), dp(48)))
        top.addView(c.iconButton(R.drawable.ic_settings, "Settings", pal.text) { launch(Intent(Settings.ACTION_SETTINGS)) }, lp(dp(48), dp(48)))
        addView(top)

        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val cols = if (land) look.columns + 2 else look.columns
        val rows = rows(cols)
        val compact = if (land) 1 else 2
        if (look.brightAlways) addBright(first) else addBright(extra)
        rows.take(compact).forEach { first.addView(row(it, cols), lp(MATCH, WRAP, top = style.gap)) }
        rows.drop(compact).forEach { extra.addView(row(it, cols), lp(MATCH, WRAP, top = style.gap)) }
        if (look.devices != "never") devices(if (look.devices == "always") first else extra)
        extra.addView(c.label(14f, pal.text, true).apply {
            text = "Edit tiles and style"; gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(20), 0)
            background = ripple(c, tileOff(), 24, pal.text)
            setOnClickListener { launch(Intent(context, MainActivity::class.java)) }
        }, lp(WRAP, dp(44), top = 10).apply { gravity = Gravity.CENTER_HORIZONTAL })
        extra.alpha = 0f
        addView(first); addView(clip, lp(MATCH, WRAP))
        refresh()
    }

    /** Shortcuts to the phone's own media output and connected devices screens. */
    private fun devices(to: LinearLayout) = to.addView(LinearLayout(context).apply {
        fun pill(t: String, i: () -> Intent) = addView(context.label(14f, pal.text, true).apply {
            text = t; gravity = Gravity.CENTER; contentDescription = t; background = ripple(context, tileOff(), 24, pal.text); setOnClickListener { launch(i()) }
        }, lp(0, dp(48), 1f).apply { marginStart = dp(style.gap) / 2; marginEnd = dp(style.gap) / 2 })
        pill("Media output") { Intent("com.samsung.android.mdx.quickboard.action.OPEN_MEDIA_PANEL").takeIf { it.resolveActivity(context.packageManager) != null } ?: Intent(Settings.ACTION_SOUND_SETTINGS) }
        pill("Devices") { context.packageManager.getLaunchIntentForPackage("com.samsung.android.oneconnect") ?: Intent("android.settings.CONNECTED_DEVICES_SETTINGS").takeIf { it.resolveActivity(context.packageManager) != null } ?: Intent(Settings.ACTION_BLUETOOTH_SETTINGS) }
    }, lp(MATCH, WRAP, top = 8))

    private fun addBright(to: LinearLayout) = to.addView(bright, lp(MATCH, dp(60), top = 2))

    private fun rows(cols: Int) = packTiles(look, cols).map { r -> r.map { (id, span) -> host.tiles.all.first { it.id == id } to span } }

    private fun row(r: List<Pair<Tile, Int>>, cols: Int) = LinearLayout(context).apply {
        var used = 0
        r.forEach { (t, span) ->
            used += span
            addView(tile(t, span), LayoutParams(0, WRAP, span.toFloat()).apply { marginStart = dp(style.gap) / 2; marginEnd = dp(style.gap) / 2 })
        }
        if (used < cols) addView(View(context), LayoutParams(0, 1, (cols - used).toFloat()))
    }

    private fun tileOff() = if (style.outline) Color.TRANSPARENT else if (look.glass) withAlpha(pal.text, .12f) else pal.card

    private val cramped = look.columns > 4

    private fun tile(t: Tile, span: Int): View {
        val circle = look.mode == TileMode.CIRCLE
        val wide = !circle && span > 1
        val icon = ImageView(context)
        val name = context.label(if (circle) 12f else 14f, pal.text, !circle)
        val sub = context.label(12f, pal.sub)
        // Clover and burst need a roughly square tile.
        val shape = Shaped(if (wide && (look.kind == "clover" || look.kind == "burst")) "round" else look.kind)
        val bg = RippleDrawable(ColorStateList.valueOf(withAlpha(pal.text, .2f)), shape, null)
        val body: View
        val box: View
        if (circle) {
            icon.setPadding(dp(16), dp(16), dp(16), dp(16)); name.gravity = Gravity.CENTER; body = icon
            box = LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, dp(4))
                addView(icon, lp(dp(56), dp(56))); addView(name, lp(MATCH, WRAP, top = 4))
            }
        } else {
            box = LinearLayout(context).apply {
                gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.CENTER
                if (wide) setPadding(dp(if (cramped) 10 else 16), 0, dp(8), 0)
                addView(icon, lp(dp(24), dp(24)))
                if (wide) addView(LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(12), 0, 0, 0); addView(name); addView(sub) }, lp(0, WRAP, 1f))
                minimumHeight = dp(look.height)
            }
            body = box
        }
        body.background = bg
        var shown: Boolean? = null
        var radius = 0f
        var anim: ValueAnimator? = null
        fun setRadius(v: Float) { radius = v; shape.radius = v }
        fun paint(on: Boolean) {
            val fg = if (on) pal.onAccent else pal.text
            icon.setImageResource(t.icon()); icon.imageTintList = ColorStateList.valueOf(fg)
            val state = t.sub()
            name.text = if (circle && t.id == "sound") state else t.label
            sub.text = state ?: if (on) "On" else "Off"
            if (!circle) { name.setTextColor(fg); sub.setTextColor(if (on) withAlpha(pal.onAccent, .8f) else pal.sub) }
            shape.setColor(if (on) pal.accent else tileOff())
            shape.setStroke(if (on && !style.neon) 0f else look.border * resources.displayMetrics.density, pal.line)
            val to = dp(if (on) look.onRadius else look.offRadius).coerceAtMost((if (circle) dp(56) else dp(look.height)) / 2).toFloat()
            if (shown == null) setRadius(to) else if (shown != on) {
                anim?.cancel()
                anim = ValueAnimator.ofFloat(radius, to).apply {
                    duration = 280; interpolator = OvershootInterpolator(2f)
                    addUpdateListener { setRadius((it.animatedValue as Float).coerceAtLeast(0f)) }; start()
                }
            }
            shown = on
            box.contentDescription = "${t.label}, ${state ?: if (on) "on" else "off"}"
        }
        box.setOnClickListener {
            val set = t.set
            if (set == null || t.locked()) launch(Intent(t.settings)) else {
                val want = !t.isOn()
                if (t.id != "sound") paint(want) // Show the change at once; refresh corrects it if it fails.
                set(want)
            }
        }
        box.setOnLongClickListener { if (!detail(t.id)) launch(Intent(t.settings)); true }
        @SuppressLint("ClickableViewAccessibility")
        if (!circle) box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(OvershootInterpolator(3f)).start()
            }
            false
        }
        refreshers += { paint(runCatching { t.isOn() }.getOrDefault(false)) }
        return box
    }

    fun refresh() {
        val now = Date()
        clock.text = DateFormat.getTimeFormat(context).format(now)
        dots?.text = clock.text.filter { it.isDigit() || it == ':' }.toString()
        date.text = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), if (style.bigClock) "EEEEMMMMd" else "EEEMMMd"), now)
        refreshers.forEach { it() }
        val b = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        bright.show(((b - 1) / 254f).coerceIn(0f, 1f).pow(1 / 2.2f))
    }

    private fun dp(v: Number) = context.dp(v)
    private fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0) = LayoutParams(w, h, weight).apply { topMargin = dp(top) }
    private companion object { const val MATCH = LayoutParams.MATCH_PARENT; const val WRAP = LayoutParams.WRAP_CONTENT }
}
