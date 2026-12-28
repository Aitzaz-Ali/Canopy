package app.topline

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.TextView

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun Context.prefs(): SharedPreferences = getSharedPreferences("topline", Context.MODE_PRIVATE)

/** Lettering of the current style; null means Android's own. */
var uiFont: android.graphics.Typeface? = null

fun mix(a: Int, b: Int, t: Float): Int {
    fun m(x: Int, y: Int) = (x + (y - x) * t).toInt()
    return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
}

fun withAlpha(c: Int, a: Float) = Color.argb((255 * a).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }
fun ripple(c: Context, color: Int, radiusDp: Number, on: Int) =
    RippleDrawable(ColorStateList.valueOf(withAlpha(on, .2f)), round(color, c.dp(radiusDp).toFloat()), round(Color.WHITE, c.dp(radiusDp).toFloat()))

fun Context.label(size: Float, color: Int, bold: Boolean = false, lines: Int = 1) = TextView(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(color)
    typeface = uiFont?.let { if (bold) android.graphics.Typeface.create(it, android.graphics.Typeface.BOLD) else it }
        ?: android.graphics.Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", android.graphics.Typeface.NORMAL)
    maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END
}

fun Context.iconButton(res: Int, desc: String, tint: Int, click: (View) -> Unit) = ImageView(this).apply {
    setImageResource(res); imageTintList = ColorStateList.valueOf(tint); contentDescription = desc
    setPadding(dp(12), dp(12), dp(12), dp(12))
    background = ripple(this@iconButton, Color.TRANSPARENT, 24, tint)
    setOnClickListener(click)
}

/** Sends a notification's intent, allowing it to open an activity from our overlay. */
fun PendingIntent.fire(c: Context, fill: Intent? = null): Boolean = try {
    val opts: Bundle? = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
    send(c, 0, fill, null, null, null, opts); true
} catch (_: PendingIntent.CanceledException) { false }

/** True when the Islet pill app, which draws around the camera, is switched on. */
fun isletOn(c: Context) = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_accessibility_services")
    .orEmpty().split(':').any { it.startsWith("app.islet/") }

/** Shrinks and blurs a screenshot. The full-size picture is freed straight away. */
fun blurred(src: android.graphics.Bitmap): android.graphics.Bitmap {
    val half = android.graphics.Bitmap.createScaledBitmap(src, src.width / 4, src.height / 4, true); src.recycle()
    val b = android.graphics.Bitmap.createScaledBitmap(half, half.width / 3, half.height / 3, true); half.recycle()
    val w = b.width; val h = b.height
    var a = IntArray(w * h); b.getPixels(a, 0, w, 0, 0, w, h)
    val rad = 5
    // Three box blurs per axis look like a Gaussian. Each pass also swaps rows and columns.
    fun pass(s: IntArray, w: Int, h: Int): IntArray {
        val o = IntArray(s.size); val n = 2 * rad + 1
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var bl = 0
            for (k in -rad..rad) { val c = s[y * w + (x + k).coerceIn(0, w - 1)]; r += c shr 16 and 255; g += c shr 8 and 255; bl += c and 255 }
            o[x * h + y] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or (bl / n)
        }
        return o
    }
    repeat(3) { a = pass(a, w, h); a = pass(a, h, w) }
    return android.graphics.Bitmap.createBitmap(a, w, h, android.graphics.Bitmap.Config.ARGB_8888).also { b.recycle() }
}
