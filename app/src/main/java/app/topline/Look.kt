package app.topline

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

enum class TileMode { SPAN, CIRCLE }

/** A complete visual preset. The user's own choices in [Look] sit on top of it. */
class Style(
    val id: String, val name: String, val about: String,
    val mode: TileMode, val allWide: Boolean = false,
    /** Corner radii in dp. */
    val on: Int, val off: Int, val height: Int, val gap: Int,
    val card: Int, val cardInner: Int, val cardGap: Int,
    val blur: Boolean, val tint: Float,
    val handle: Boolean, val outline: Boolean = false,
    /** Tile shape other than rounded, see [Shaped]. */
    val kind: String = "round", val accent: String? = null, val mono: Boolean = false, val neon: Boolean = false, val dots: Boolean = false,
    val bigClock: Boolean = false, val brightAlways: Boolean = false, val black: Boolean = false,
)

val STYLES = listOf(
    Style("pixel", "Pixel (Android 17)", "Blurred glass, resizable tiles that change shape, grouped notifications",
        TileMode.SPAN, on = 20, off = 36, height = 72, gap = 6, card = 28, cardInner = 6, cardGap = 2, blur = true, tint = .62f, handle = true),
    Style("material", "Material You (Android 12–15)", "Solid background, two columns of rounded tiles, separate cards",
        TileMode.SPAN, allWide = true, on = 28, off = 28, height = 72, gap = 8, card = 28, cardInner = 28, cardGap = 6, blur = false, tint = 1f, handle = false),
    Style("oneui", "One UI", "Round buttons with labels, big clock, brightness always visible",
        TileMode.CIRCLE, on = 28, off = 28, height = 56, gap = 4, card = 26, cardInner = 4, cardGap = 2, blur = true, tint = .72f, handle = false, bigClock = true, brightAlways = true),
    Style("minimal", "Minimal", "Pure black, thin outlines, tight corners",
        TileMode.SPAN, on = 12, off = 12, height = 60, gap = 8, card = 14, cardInner = 14, cardGap = 6, blur = false, tint = 1f, handle = true, outline = true, black = true),
    Style("nothing", "Nothing", "Monochrome with a dot clock and thin outlines",
        TileMode.SPAN, on = 36, off = 36, height = 72, gap = 8, card = 24, cardInner = 24, cardGap = 6, blur = false, tint = 1f, handle = false, outline = true, black = true,
        accent = "mono", mono = true, dots = true, bigClock = true),
    Style("cyberpunk", "Cyberpunk", "Neon cyan on black, cut corners, terminal lettering",
        TileMode.SPAN, on = 18, off = 18, height = 66, gap = 8, card = 4, cardInner = 4, cardGap = 6, blur = false, tint = 1f, handle = true, outline = true, black = true,
        kind = "cut", accent = "cyan", mono = true, neon = true),
)

/** Fixed accent hues; null means a neutral grey. */
val ACCENTS = linkedMapOf<String, Pair<String, Float?>>(
    "blue" to ("Blue" to 215f), "teal" to ("Teal" to 175f), "green" to ("Green" to 130f), "yellow" to ("Yellow" to 45f),
    "orange" to ("Orange" to 22f), "red" to ("Red" to 355f), "pink" to ("Pink" to 325f), "purple" to ("Purple" to 265f), "mono" to ("Mono" to null),
    "galaxy" to ("Galaxy blue" to 218f), "emerald" to ("Emerald" to 160f), "violet" to ("Violet" to 258f), "amber" to ("Amber" to 38f), "coral" to ("Coral" to 350f),
    "cyan" to ("Neon cyan" to 184f))

/** Tile shapes: name, corner radius in dp, and outline kind. */
val SHAPES = linkedMapOf("round" to Triple("Pill", 36, "round"), "squircle" to Triple("Squircle", 24, "round"), "rounded" to Triple("Rounded", 16, "round"),
    "soft" to Triple("Soft", 12, "round"), "square" to Triple("Sharp", 6, "round"), "circle" to Triple("Circle", 50, "round"), "leaf" to Triple("Leaf", 28, "leaf"),
    "clover" to Triple("Clover", 24, "clover"), "burst" to Triple("Soft burst", 24, "burst"), "cut" to Triple("Cut corners", 18, "cut"))

/** Backgrounds: name and how strongly the background colour covers what is behind, in percent. */
val BACKGROUNDS = linkedMapOf("frosted" to ("Frosted" to 78), "liquid" to ("Liquid" to 55), "blur" to ("Blurred" to 90), "clear" to ("Clear" to 72), "solid" to ("Solid" to 100))

val DEFAULT_TILES = "wifi:2,bt:2,data:1,sound:1,torch:1,rotate:1,dnd:2,airplane:1,dark:1,location:1,saver:1,hotspot:2"

/** Every tile there is: name and icon. */
val TILE_INFO = linkedMapOf("wifi" to ("Wi-Fi" to R.drawable.ic_wifi), "bt" to ("Bluetooth" to R.drawable.ic_bluetooth), "data" to ("Mobile data" to R.drawable.ic_data),
    "sound" to ("Sound" to R.drawable.ic_vibrate), "torch" to ("Flashlight" to R.drawable.ic_torch), "rotate" to ("Auto rotate" to R.drawable.ic_rotate),
    "dnd" to ("Do not disturb" to R.drawable.ic_dnd), "airplane" to ("Airplane mode" to R.drawable.ic_airplane), "dark" to ("Dark mode" to R.drawable.ic_dark),
    "location" to ("Location" to R.drawable.ic_location), "saver" to ("Power saving" to R.drawable.ic_saver), "hotspot" to ("Hotspot" to R.drawable.ic_hotspot))

/** Packs tiles into rows, widening a lone gap rather than leaving a hole. */
fun packTiles(look: Look, cols: Int): List<List<Pair<String, Int>>> {
    val out = mutableListOf<MutableList<Pair<String, Int>>>(); var used = cols
    look.tiles.filter { it.first in TILE_INFO }.forEach { (id, w) ->
        val span = if (look.mode == TileMode.CIRCLE) 1 else if (look.style.allWide) 2 else w
        if (used + span > cols) {
            out.lastOrNull()?.let { l -> if (used < cols) l[l.lastIndex] = l.last().first to l.last().second + cols - used }
            out += mutableListOf<Pair<String, Int>>(); used = 0
        }
        out.last() += id to span; used += span
    }
    return out
}

/** The user's current choices. [only] previews another style with everything else at its own defaults. */
class Look(c: Context, only: String? = null) {
    private val p = if (only == null) c.prefs() else c.getSharedPreferences("none", Context.MODE_PRIVATE) // Always empty.
    private val s = STYLES.firstOrNull { it.id == (only ?: p.getString("style", null)) } ?: STYLES[0]
    val style get() = s
    val accent: String = p.getString("accent", "auto")!!.let { if (it == "auto") s.accent ?: "wallpaper" else it }
    /** How much of the wallpaper colour is used, 0 to 1. */
    val strength = p.getString("strength", "100")!!.toInt() / 100f
    val theme: String = p.getString("theme", "system")!!
    private val shape = SHAPES[p.getString("shape", "auto")]
    val kind = shape?.third ?: s.kind
    val mode = if (p.getString("shape", "auto") == "circle") TileMode.CIRCLE else s.mode
    val onRadius = shape?.second ?: s.on
    val offRadius = shape?.second ?: s.off
    val height = p.getString("tileHeight", "auto")!!.toIntOrNull() ?: s.height
    val columns = p.getString("columns", "4")!!.toInt()
    private val back = p.getString("background", "auto")!!
    val blur = when (back) { "auto" -> s.blur; "clear", "solid" -> false; else -> true }
    /** Shows the app behind without blurring it. */
    val clear = back == "clear"
    /** Cards and tiles let the background through. */
    val glass = blur || clear
    /** Chosen by hand, so it is used as it is. */
    val opacity = p.getInt("opacity", -1).takeIf { it >= 0 }
    val tint = if (!glass) 1f else opacity?.div(100f) ?: BACKGROUNDS[back]?.second?.div(100f) ?: s.tint
    /** Line around cards and tiles in dp. */
    val border = p.getString("border", "auto")!!.toFloatOrNull() ?: if (s.outline || back == "liquid") 1f else 0f
    val density: String = p.getString("density", "balanced")!!
    /** Notifications of one group share a card until it is opened. */
    val bundle = p.getBoolean("bundle", true)
    /** Silent notifications get their own section. */
    val silentApart = p.getBoolean("silentApart", true)
    val devices: String = p.getString("devices", "never")!!
    val switcher = p.getBoolean("switcher", false)
    val haptic = p.getBoolean("haptic", true)
    val brightAlways = when (p.getString("bright", "auto")) { "always" -> true; "expanded" -> false; else -> s.brightAlways }
    private val panels = p.getString("panels", "combined")!!
    val separate = panels != "combined"
    /** Whether a pull starting at [x], 0 to 1 across the bar, opens quick settings rather than notifications. */
    fun pullsQs(x: Float) = when (panels) { "right30" -> x >= .7f; "left30" -> x < .3f; "qs" -> true; "notifs" -> false; else -> x >= .5f }
    /** Floats as a rounded card with the app visible around it, instead of filling the screen. */
    val popup = c.prefs().getString("window", "popup") == "popup"
    val hold = p.getString("release", "snap") == "hold"
    val battery: String = p.getString("battery", "pill")!!
    val tiles: List<Pair<String, Int>> = parseTiles(p.getString("tiles", DEFAULT_TILES)!!)
    val font: android.graphics.Typeface? = if (s.mono) android.graphics.Typeface.MONOSPACE else null
    init { if (only == null) uiFont = font }
}

fun parseTiles(s: String) = s.split(',').mapNotNull {
    val (id, w) = it.split(':').takeIf { x -> x.size == 2 } ?: return@mapNotNull null
    id to (w.toIntOrNull() ?: 1).coerceIn(1, 2)
}

fun systemNight(c: Context) = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** Wallpaper-based Material You colours, unless the user picked a fixed accent or theme. */
class Palette(c: Context, look: Look = Look(c)) {
    val black = look.theme == "black" || (look.style.black && look.theme == "system")
    val night = when (look.theme) { "light" -> false; "dark", "black" -> true; else -> look.style.black || systemNight(c) }
    val scrim = if (black) Color.BLACK else c.getColor(if (night) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_100)
    val card = if (black) 0xFF161616.toInt() else c.getColor(if (night) android.R.color.system_neutral1_800 else android.R.color.system_neutral1_10)
    val text = c.getColor(if (night) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900)
    val sub = c.getColor(if (night) android.R.color.system_neutral2_300 else android.R.color.system_neutral2_600)
    val accent: Int
    val onAccent: Int
    /** Colour of the line around cards and tiles. */
    val line: Int get() = if (neon) withAlpha(accent, .7f) else withAlpha(sub, .5f)
    private val neon = look.style.neon
    init {
        val fixed = ACCENTS[look.accent]
        if (fixed == null) {
            accent = mix(c.getColor(if (night) android.R.color.system_neutral1_200 else android.R.color.system_neutral1_600),
                c.getColor(if (night) android.R.color.system_accent1_200 else android.R.color.system_accent1_600), look.strength)
            onAccent = c.getColor(if (night) android.R.color.system_accent1_900 else android.R.color.system_accent1_0)
        } else {
            val h = fixed.second ?: 0f; val s = if (fixed.second == null) 0f else 1f
            accent = Color.HSVToColor(if (night) floatArrayOf(h, .45f * s, .95f) else floatArrayOf(h, .85f * s, .5f))
            onAccent = if (night) Color.HSVToColor(floatArrayOf(h, .8f * s, .2f)) else Color.WHITE
        }
    }
}
