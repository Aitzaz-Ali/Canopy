package app.topline

import android.os.SystemClock
import android.view.MotionEvent
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs in the shell process. Android hands any swipe from the top edge over to the stock status bar
 * part-way through, so our own window stops seeing the finger. This follows the same finger straight
 * from the touchscreen. Gestures that start anywhere below the status bar are dropped here, unread.
 */
class BarWatcher(private val cb: IBarTouch, private val w: Int, private val h: Int, private val rotation: Int, private val bar: Int) {
    @Volatile private var running = true
    private val device: File
    private var maxX = 4095f; private var maxY = 4095f

    // First finger only. Panels leave out values that did not change, so these persist between touches.
    private var slot = 0; private var rawX = 0; private var rawY = 0
    private var down = false; private var wasDown = false; private var following = false; private var moved = false

    init {
        device = findTouchscreen() ?: throw IllegalStateException("no touchscreen found")
        val input = FileInputStream(device)
        Thread({ input.use { read(it) } }, "bar-watch").apply { isDaemon = true; start() }
    }

    private fun findTouchscreen(): File? {
        val out = ProcessBuilder("getevent", "-pl").redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        for (block in out.split("add device ").drop(1)) {
            // Direct means the surface is the screen itself, which rules out touchpads and pens.
            if ("ABS_MT_TRACKING_ID" !in block || "INPUT_PROP_DIRECT" !in block) continue
            fun max(axis: String) = Regex("$axis\\s*:.*?max (\\d+)").find(block)?.groupValues?.get(1)?.toFloat()
            maxX = max("ABS_MT_POSITION_X") ?: continue; maxY = max("ABS_MT_POSITION_Y") ?: continue
            return File(block.lineSequence().first().substringAfter(": ").trim())
        }
        return null
    }

    private fun read(s: FileInputStream) {
        val b = ByteArray(24 * 64); val buf = ByteBuffer.wrap(b).order(ByteOrder.nativeOrder())
        try {
            while (running) {
                val n = s.read(b); if (n < 0) return
                // struct input_event on 64-bit: 16 bytes of time, then type, code and value.
                for (o in 0..n - 24 step 24) event(buf.getShort(o + 16).toInt(), buf.getShort(o + 18).toInt(), buf.getInt(o + 20))
            }
        } catch (_: Exception) {}
    }

    private fun event(type: Int, code: Int, value: Int) {
        if (type == 3) when (code) {
            0x2f -> slot = value
            0x35 -> if (slot == 0) { rawX = value; moved = true }
            0x36 -> if (slot == 0) { rawY = value; moved = true }
            0x39 -> if (slot == 0) down = value >= 0
        } else if (type == 0 && code == 0) frame()
    }

    private fun frame() {
        if (!running) return
        val nx = rawX / (maxX + 1); val ny = rawY / (maxY + 1)
        val x: Float; val y: Float
        when (rotation) {
            1 -> { x = ny * w; y = (1 - nx) * h }
            2 -> { x = (1 - nx) * w; y = (1 - ny) * h }
            3 -> { x = (1 - ny) * w; y = nx * h }
            else -> { x = nx * w; y = ny * h }
        }
        val action = when {
            down && !wasDown -> { following = y <= bar; MotionEvent.ACTION_DOWN }
            !down && wasDown -> MotionEvent.ACTION_UP
            down && moved -> MotionEvent.ACTION_MOVE
            else -> -1
        }
        wasDown = down; moved = false
        if (following && action >= 0) cb.onTouch(action, SystemClock.uptimeMillis(), x, y)
        if (!down) following = false
    }

    fun stop() { running = false }
}
