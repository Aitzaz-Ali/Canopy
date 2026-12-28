package app.topline

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.provider.Settings
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Chronometer
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Full-screen window content: quick settings, media and notifications. */
@SuppressLint("ViewConstructor")
class ShadeView(private val host: Host, c: Context) : FrameLayout(c) {
    interface Host {
        val tiles: Tiles
        fun openSettings(i: Intent)
        fun powerMenu()
        /** False when Wi-Fi is connected but has no internet. */
        val wifiOnline: Boolean
        /** Type of the mobile connection itself, even while calls go over Wi-Fi. */
        val mobileType: Int
        fun onShadeProgress(p: Float)
        /** A small, already blurred picture of the screen, or null if it can't be taken. */
        fun snapshot(done: (Bitmap?) -> Unit)
    }

    private enum class Panel { BOTH, NOTIFS, QS, DETAIL }
    private enum class Drag { NONE, SHEET, QS }

    private val look = Look(c)
    private val pal = Palette(c, look)
    val night get() = pal.night
    val popup = look.popup
    private val slop = ViewConfiguration.get(c).scaledTouchSlop * .8f
    private val screen = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
    private val fullHeight = screen.height().toFloat()
    // The popup: a card as wide as [cardWidth], from [cardTop] down to wherever its content ends, but never more than [cardMax].
    private val portrait = screen.height() > screen.width()
    private val cardWidth = if (popup) (screen.width() - dp(16)).coerceAtMost(dp(if (portrait) 440 else 600)) else screen.width().coerceAtMost(dp(600))
    private var cardTop = 0
    private var cardMax = screen.height()
    /** How far down the lower edge is when fully open. */
    private val travel get() = if (!popup) fullHeight else (cardTop + (if (list.measuredHeight > 0) list.measuredHeight else screen.height() / 2)).toFloat()

    private fun springOf(set: (Float) -> Unit) = SpringAnimation(FloatValueHolder()).apply {
        spring = SpringForce().setStiffness(480f).setDampingRatio(.95f)
        minimumVisibleChange = .001f
        addUpdateListener { _, v, _ -> set(v) }
    }
    private val sheetSpring = springOf { progress = it }
    private val qsSpring = springOf { qs.expansion = it }

    /** How far the sheet's lower edge is down the screen. It sits exactly under the finger while dragging. */
    var progress = 0f
        private set(v) {
            field = v.coerceIn(0f, 1f)
            visibility = if (field > 0f) VISIBLE else GONE
            list.translationY = -(1 - field) * dp(48)
            list.alpha = (field * 5f).coerceAtMost(1f)
            if (popup) placeSwitcher()
            if (field == 0f) { backdrop = null; backdropAlpha = 0f; detail?.stop() }
            invalidate()
            host.onShadeProgress(field)
        }

    private val qs: QsPanel = QsPanel(c, host, look, pal, { settle(false); host.openSettings(it) }, { closeNow(); host.powerMenu() },
        { expandQs(qsOpen().not()) }, ::openDetail)
    private val media = MediaCard()
    private val notifs = NotifAdapter()
    private val footer = Footer()
    private val sorter = Sorter(c)
    private val tabs = Tabs()
    private val switcher = Switcher()
    private val qsA = OneView(qs); private val mediaA = OneView(media); private val footerA = OneView(footer); private val tabsA = OneView(tabs)
    private var panel: Panel? = null
    private val list = object : RecyclerView(c) {
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, if (popup) MeasureSpec.makeMeasureSpec(cardMax, MeasureSpec.AT_MOST) else h)
    }.apply {
        layoutManager = LinearLayoutManager(c)
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        // An updated card is redrawn in place. Fading in a second copy would flicker, and take the focus from a reply.
        (itemAnimator as androidx.recyclerview.widget.DefaultItemAnimator).supportsChangeAnimations = false
    }
    private var replying: String? = null

    init {
        addView(list, LayoutParams(cardWidth, if (popup) WRAP_CONTENT else MATCH_PARENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        if (popup) list.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) { placeSwitcher(); invalidate() } }
        addView(switcher, LayoutParams(WRAP_CONTENT, dp(48), (if (popup) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL))
        setOnApplyWindowInsetsListener { _, i ->
            val bars = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = i.getInsets(WindowInsets.Type.ime()).bottom
            if (ime > 0) keepReplyInView()
            if (popup) {
                val room = if (look.switcher && look.separate) dp(64) else 0
                cardTop = bars.top + dp(4)
                // In portrait some of the app always stays visible below. The keyboard takes its space first.
                cardMax = minOf(screen.height() - cardTop - maxOf(bars.bottom, ime) - dp(12) - room, if (portrait) (screen.height() * .78f).toInt() else Int.MAX_VALUE)
                list.setPadding(dp(12), dp(8), dp(12), dp(8))
                (list.layoutParams as LayoutParams).topMargin = cardTop; list.requestLayout(); placeSwitcher(); return@setOnApplyWindowInsetsListener i
            }
            list.setPadding(dp(12), bars.top + dp(8), dp(12), maxOf(bars.bottom, ime) + dp(if (look.switcher && look.separate) 76 else 16))
            (switcher.layoutParams as LayoutParams).bottomMargin = bars.bottom + dp(16); i
        }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun getSwipeDirs(rv: RecyclerView, h: RecyclerView.ViewHolder) = if (h is NotifHolder) super.getSwipeDirs(rv, h) else 0
            // Rows that can't be dismissed still move a little, then spring back. Ignoring the swipe
            // would let it count as a tap and open the notification.
            private fun fixed(h: RecyclerView.ViewHolder) = (h as? NotifHolder)?.row?.items?.none { it.clearable } != false
            override fun getSwipeThreshold(h: RecyclerView.ViewHolder) = if (fixed(h)) 2f else .4f
            override fun onChildDraw(cv: Canvas, rv: RecyclerView, h: RecyclerView.ViewHolder, dx: Float, dy: Float, state: Int, active: Boolean) =
                super.onChildDraw(cv, rv, h, if (fixed(h)) dx * .15f else dx, dy, state, active)
            override fun onMove(a: RecyclerView, b: RecyclerView.ViewHolder, d: RecyclerView.ViewHolder) = false
            override fun onSwiped(h: RecyclerView.ViewHolder, dir: Int) {
                if (fixed(h)) { h.bindingAdapterPosition.let { if (it >= 0) notifs.notifyItemChanged(it) }; return }
                val row = (h as NotifHolder).row ?: return
                if (row.items.any { it.key == replying }) replying = null
                notifs.submitList(notifs.currentList.filter { it.key != row.key })
                NotifService.dismiss(row.items)
            }
        }).attachToRecyclerView(list)
        var downPanel: Panel? = null // The tiles may turn into a panel under the finger.
        val tap = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (list.findChildViewUnder(e.x, e.y) == null && panel == downPanel) settle(false)
                return false
            }
        })
        list.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) downPanel = panel
                tap.onTouchEvent(e); return false
            }
        })
        show(Panel.BOTH)
        progress = 0f
        refreshNotifs()
    }

    /** In a popup the switch sits just below the card and moves with its edge. */
    private fun placeSwitcher() { if (popup) { switcher.translationY = progress * travel + dp(12); switcher.alpha = progress } }

    /** Brings the card being answered to the top, so the keyboard can't push it out of the list. */
    private fun keepReplyInView() {
        val i = notifs.currentList.indexOfFirst { it.key == replying }; if (i < 0) return
        val before = (list.adapter as ConcatAdapter).adapters.takeWhile { it !== notifs }.sumOf { it.itemCount }
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(before + i, 0)
    }

    /** The panel of the held tile, and what it covered. */
    private var detail: Detail? = null
    private var under = Panel.BOTH

    private fun openDetail(id: String): Boolean {
        val s = object : Detail.Shade {
            override fun back() = leaveDetail()
            override fun close() = settle(false)
            override fun launch(i: Intent) { settle(false); host.openSettings(i) }
            override fun card() = cardColor()
        }
        val d = when (id) {
            "wifi", "data" -> InternetDetail(context, host, look, pal, s)
            "bt" -> BluetoothDetail(context, host, look, pal, s)
            "sound" -> SoundDetail(context, host, look, pal, s)
            "torch" -> if (host.tiles.torchSteps > 1) TorchDetail(context, host, look, pal, s) else return false
            else -> return false
        }
        if (panel != Panel.DETAIL) under = panel ?: Panel.BOTH
        detail?.stop(); detail = d; panel = null
        qsSpring.cancel(); show(Panel.DETAIL); d.start(); slideIn(1)
        return true
    }

    private fun leaveDetail() { show(under); qs.refresh(); slideIn(-1) }

    private fun slideIn(dir: Int) {
        list.scrollToPosition(0)
        list.translationX = dir * dp(40).toFloat(); list.alpha = 0f
        list.animate().translationX(0f).alpha(1f).setDuration(180).start()
    }

    private fun show(p: Panel) {
        if (panel == p) return
        panel = p
        if (p != Panel.DETAIL) { detail?.stop(); detail = null }
        switcher.update()
        // A new adapter swaps the sections at once, with no leftover animations.
        list.adapter = ConcatAdapter(when (p) {
            Panel.BOTH -> listOf(qsA, mediaA, tabsA, notifs, footerA)
            Panel.NOTIFS -> listOf(tabsA, notifs, footerA)
            Panel.QS -> listOf(qsA, mediaA)
            Panel.DETAIL -> detail!!.let { listOf(OneView(it.header), it.list, OneView(it.footer)) }
        })
    }

    // --- drawing: a sheet whose lower edge is at [progress], over a blurred picture of the app ---

    private var backdrop: Bitmap? = null
    private var backdropAlpha = 0f
    private var backdropTint = 1f
    private val path = Path()
    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun requestBackdrop() {
        if (!look.blur) return
        host.snapshot { b ->
            if (b == null) return@snapshot
            backdrop = b
            // A backdrop that fights the text colour gets a heavier tint, so text stays readable.
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            val lum = px.sumOf { Color.luminance(it).toDouble() }.toFloat() / px.size
            backdropTint = look.opacity?.div(100f) ?: look.tint + (.88f - look.tint).coerceAtLeast(0f) * (if (night) lum else 1 - lum)
            ValueAnimator.ofFloat(0f, 1f).apply { duration = 160; addUpdateListener { backdropAlpha = it.animatedValue as Float; invalidate() }; start() }
        }
    }

    override fun dispatchDraw(cv: Canvas) {
        val edge = progress * travel
        cv.drawColor(withAlpha(Color.BLACK, (if (popup) .32f else .45f) * progress))
        path.reset()
        if (popup) {
            if (edge <= cardTop) return
            val r = minOf(dp(32).toFloat(), (edge - cardTop) / 2); val l = (width - cardWidth) / 2f
            rect.set(l, cardTop.toFloat(), l + cardWidth, edge); path.addRoundRect(rect, r, r, Path.Direction.CW)
            if (!look.clear) { paint.color = pal.scrim; paint.setShadowLayer(dp(12).toFloat(), 0f, dp(4).toFloat(), withAlpha(Color.BLACK, .35f)); cv.drawPath(path, paint); paint.clearShadowLayer() }
        } else {
            val r = dp(32) * ((1 - progress) * 8).coerceAtMost(1f)
            rect.set(0f, -r - 1, width.toFloat(), edge); path.addRoundRect(rect, r, r, Path.Direction.CW)
        }
        cv.save(); cv.clipPath(path)
        val b = backdrop
        if (b != null) {
            cv.drawColor(pal.scrim)
            paint.alpha = (255 * backdropAlpha).toInt(); rect.set(0f, 0f, width.toFloat(), fullHeight); cv.drawBitmap(b, null, rect, paint)
            cv.drawColor(withAlpha(pal.scrim, backdropTint))
        } else cv.drawColor(if (look.clear) withAlpha(pal.scrim, look.tint) else pal.scrim)
        if (popup) drawChild(cv, list, drawingTime) else super.dispatchDraw(cv)
        if (progress < .97f) {
            paint.color = withAlpha(pal.sub, .7f); rect.set(width / 2f - dp(18), edge - dp(14), width / 2f + dp(18), edge - dp(10))
            cv.drawRoundRect(rect, dp(2).toFloat(), dp(2).toFloat(), paint)
        }
        cv.restore()
        if (popup) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = maxOf(border, dp(1) * .75f); paint.color = if (border > 0) pal.line else withAlpha(pal.text, .12f); cv.drawPath(path, paint); paint.style = Paint.Style.FILL
            if (switcher.visibility == VISIBLE) drawChild(cv, switcher, drawingTime)
        }
    }

    // --- gestures ---

    /** Vertical speed over the last 100 ms, from the raw samples. Zero if the finger had stopped. */
    private class Speed {
        private val s = ArrayDeque<Pair<Long, Float>>()
        fun start(e: MotionEvent) { s.clear(); add(e) }
        fun add(e: MotionEvent) {
            val off = e.rawY - e.y
            for (i in 0 until e.historySize) s += e.getHistoricalEventTime(i) to e.getHistoricalY(i) + off
            s += e.eventTime to e.rawY
            while (s.size > 60) s.removeFirst()
        }
        fun get(): Float {
            val last = s.last(); val ref = s.first { it.first >= last.first - 100 }
            val dt = last.first - ref.first
            return if (dt <= 0) 0f else (last.second - ref.second) * 1000f / dt
        }
    }
    private val speed = Speed()
    private var drag = Drag.NONE
    private var downX = 0f; private var downY = 0f
    private var startP = 0f; private var startQ = 0f

    private fun qsOpen(): Boolean = qs.expansion > .5f

    /** Touches on the status bar strip. */
    fun barTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                speed.start(e); drag = Drag.NONE; downX = e.rawX; downY = e.rawY; startP = progress; startQ = qs.expansion
                if (progress == 0f) requestBackdrop()
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (startP == 0f && panel == Panel.BOTH) qs.expansion = 1f // Two fingers: straight to all tiles.
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speed.add(e)
                val dy = e.rawY - downY
                if (drag == Drag.NONE && abs(dy) > slop) {
                    if (startP == 0f) opening(if (!look.separate) Panel.BOTH else if (look.pullsQs(downX / screen.width())) Panel.QS else Panel.NOTIFS)
                    drag = if (startP > .99f && dy > 0 && panel == Panel.BOTH) Drag.QS else Drag.SHEET
                    sheetSpring.cancel(); qsSpring.cancel()
                    if (e.pointerCount > 1 && panel == Panel.BOTH) qs.expansion = 1f
                }
                move(dy, e.rawY)
                if (e.actionMasked != MotionEvent.ACTION_MOVE) release(e.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
    }

    private fun move(dy: Float, rawY: Float) {
        when (drag) {
            Drag.SHEET -> {
                val was = progress
                progress = (if (startP == 0f) rawY / travel else startP + dy / travel).coerceAtLeast(.004f)
                // A tick where letting go would open it instead of closing it.
                if (look.haptic && startP == 0f && (was < .25f) != (progress < .25f)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            Drag.QS -> qs.expansion = startQ + dy / qs.extraHeight
            Drag.NONE -> {}
        }
    }

    private fun release(cancelled: Boolean) {
        val v = speed.get(); val fast = abs(v) > dp(350)
        Log.d("Topline", "release $drag startP=$startP p=$progress v=$v cancelled=$cancelled")
        when (drag) {
            Drag.SHEET -> when {
                // Android can cancel the touch while it reveals a hidden bar. Finish the pull anyway.
                cancelled -> settle(startP == 0f || progress > .5f)
                fast -> settle(v > 0, v)
                look.hold && progress in 0.08f..0.97f -> {} // Stay exactly where the finger left it.
                else -> settle(progress > if (startP < .5f) .25f else .75f, v)
            }
            Drag.QS -> expandQs(if (fast) v > 0 else qsOpen(), v)
            Drag.NONE -> if (progress == 0f) backdrop = null
        }
        drag = Drag.NONE
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                speed.start(e); drag = Drag.NONE; downX = e.rawX; downY = e.rawY; startP = progress; startQ = qs.expansion
                val out = e.y > progress * travel || popup && (e.y < cardTop || abs(e.x - width / 2f) > cardWidth / 2f)
                val onSwitch = popup && switcher.visibility == VISIBLE && e.y - switcher.y in 0f..switcher.height.toFloat() && e.x - switcher.x in 0f..switcher.width.toFloat()
                if (onSwitch) return false
                if (out) { settle(false); return true } // Tapped the app around the sheet.
            }
            MotionEvent.ACTION_MOVE -> {
                speed.add(e)
                val dy = e.rawY - downY
                if (abs(dy) < slop || abs(dy) < abs(e.rawX - downX) * 1.3f) return false
                val both = panel == Panel.BOTH
                val tall = height < width && list.canScrollVertically(1)
                drag = when {
                    progress < .99f -> Drag.SHEET
                    dy > 0 && both && qs.expansion < 1f && !list.canScrollVertically(-1) -> Drag.QS
                    dy < 0 && both && qs.expansion > 0f && !tall -> Drag.QS
                    dy < 0 && !list.canScrollVertically(1) -> Drag.SHEET
                    else -> Drag.NONE
                }
                if (drag != Drag.NONE) { downY = e.rawY; sheetSpring.cancel(); qsSpring.cancel(); return true }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speed.add(e); move(e.rawY - downY, e.rawY)
                if (e.actionMasked != MotionEvent.ACTION_MOVE) release(e.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
        return true
    }

    /** [velocity] is in pixels per second, positive when moving down. */
    fun settle(open: Boolean, velocity: Float = 0f) {
        if (open && progress == 0f) { requestBackdrop(); opening(Panel.BOTH) }
        if (!open) {
            replying = null
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        }
        sheetSpring.cancel()
        sheetSpring.setStartValue(progress).setStartVelocity(velocity / travel)
        sheetSpring.animateToFinalPosition(if (open) 1f else 0f)
    }

    private fun expandQs(open: Boolean, velocity: Float = 0f) {
        if (panel != Panel.BOTH) return
        if (open) list.scrollToPosition(0)
        qsSpring.cancel()
        qsSpring.setStartValue(qs.expansion).setStartVelocity(velocity / qs.extraHeight)
        qsSpring.animateToFinalPosition(if (open) 1f else 0f)
    }

    fun closeNow() { sheetSpring.cancel(); replying = null; progress = 0f }
    /** The blurred background with its tint, to hand to a rebuilt shade. */
    fun keepBackdrop() = backdrop?.let { it to backdropTint }

    /** Opens without animation, reusing the background of the shade it replaces. */
    fun openNow(kept: Pair<Bitmap, Float>? = null) {
        opening(Panel.BOTH); progress = 1f
        if (look.blur && kept != null) { backdrop = kept.first; backdropTint = look.opacity?.div(100f) ?: maxOf(look.tint, kept.second.takeIf { it < 1f } ?: 0f); backdropAlpha = 1f; invalidate() }
    }

    private fun opening(p: Panel) {
        show(p); qsSpring.cancel(); qs.expansion = if (p == Panel.QS) 1f else 0f
        list.scrollToPosition(0); replying = null; tabs.reset(); notifs.reset(); refreshNotifs(); refreshTimes(); NotifService.seen(); qs.refresh(); media.attach()
        // A closed shade isn't laid out, but the pull needs to know how tall the card will be.
        if (popup) list.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY), 0)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) when {
                replying != null -> { replying = null; refreshNotifs(force = true) }
                notifs.closeMenu() -> {}
                panel == Panel.DETAIL -> if (detail?.back() != true) leaveDetail()
                panel == Panel.BOTH && qsOpen() -> expandQs(false)
                else -> settle(false)
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** Clicks the control whose description starts with [name], as a tap would. Used by the adb test hook. */
    fun press(name: String): Boolean {
        if (name == "#open") { settle(true); return true }
        if (name == "#close") { settle(false); return true }
        val hold = name.startsWith("hold:"); val want = name.removePrefix("hold:")
        media.attach()
        fun find(v: View): View? = if (v.contentDescription?.startsWith(want) == true && v.isClickable) v else
            (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val v = (if (panel == Panel.DETAIL) find(list) else null) ?: find(qs) ?: find(media) ?: find(this) ?: return false
        return if (hold) v.performLongClick() else v.performClick()
    }

    // --- data ---

    fun refreshNotifs(force: Boolean = false) {
        // Rebinding a row would wipe a reply that is being typed.
        if (replying != null && !force) return
        val all = sorter.visible(NotifService.items)
        val shown = tabs.filter(all)
        notifs.show(shown)
        if (force) notifs.notifyDataSetChanged()
        footer.update(shown)
    }
    /** "5 min ago" moves on even when nothing else changes. */
    fun refreshTimes() { if (progress > 0f || panel != null) notifs.notifyItemRangeChanged(0, notifs.itemCount, TIME) }
    fun refreshTiles() { if (progress > 0f) { if (panel == Panel.DETAIL) detail?.refresh() else qs.refresh() } }
    fun dispose() { detail?.stop(); media.detach(); sheetSpring.cancel(); qsSpring.cancel() }

    private fun cardColor() = if (look.glass) withAlpha(pal.card, if (look.clear) .88f else .72f) else pal.card
    private val border get() = look.border * resources.displayMetrics.density
    private fun dp(v: Number) = context.dp(v)
    private fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

    /**
     * Adapter holding one permanent view, so everything scrolls as a single list. Each holder gets its own
     * container and the view moves between them: the list may still be animating the previous holder.
     */
    private class OneView(val v: View) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 1
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
            val box = FrameLayout(p.context)
            box.layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = p.context.dp(8) }
            return object : RecyclerView.ViewHolder(box) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val box = h.itemView as ViewGroup
            if (v.parent === box) return
            (v.parent as? ViewGroup)?.removeView(v)
            box.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    // --- media ---

    private inner class MediaCard : LinearLayout(context) {
        private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = round(pal.scrim, dp(12).toFloat()) }
        private val title = context.label(15f, pal.text, true)
        private val artist = context.label(13f, pal.sub)
        private val play: ImageView
        private val prev: ImageView
        private val next: ImageView
        private var ctl: MediaController? = null
        private var listening = false
        private val msm = context.getSystemService(MediaSessionManager::class.java)
        private val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(s: PlaybackState?) = show()
            override fun onMetadataChanged(m: MediaMetadata?) = show()
            override fun onSessionDestroyed() = pick(null)
        }
        private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

        init {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(12), dp(4), dp(12))
            background = ripple(context, cardColor(), look.style.card, pal.text).apply { (getDrawable(0) as GradientDrawable).setStroke(Math.round(border), pal.line) }; visibility = GONE
            addView(art, lp(dp(56), dp(56)))
            addView(LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(12), 0, 0, 0); addView(title); addView(artist) }, lp(0, WRAP_CONTENT, 1f))
            prev = context.iconButton(R.drawable.ic_prev, "Previous", pal.text) { ctl?.transportControls?.skipToPrevious() }
            addView(prev, lp(dp(48), dp(48)))
            play = context.iconButton(R.drawable.ic_play, "Play", pal.onAccent) {
                if (playing()) ctl?.transportControls?.pause() else ctl?.transportControls?.play()
            }
            play.background = ripple(context, pal.accent, 18, pal.onAccent)
            addView(play, lp(dp(48), dp(48)))
            next = context.iconButton(R.drawable.ic_next, "Next", pal.text) { ctl?.transportControls?.skipToNext() }
            addView(next, lp(dp(48), dp(48)))
            setOnClickListener { ctl?.sessionActivity?.fire(context); settle(false) }
        }

        private fun playing() = ctl?.playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

        fun attach() = runCatching {
            val me = ComponentName(context, NotifService::class.java)
            if (!listening) { msm.addOnActiveSessionsChangedListener(sessions, me); listening = true }
            pick(msm.getActiveSessions(me))
        }.getOrElse { visibility = GONE } // Notification access has not been granted yet.

        fun detach() { ctl?.unregisterCallback(cb); ctl = null; if (listening) msm.removeOnActiveSessionsChangedListener(sessions); listening = false }

        private fun pick(l: List<MediaController>?) {
            ctl?.unregisterCallback(cb)
            ctl = l?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l?.firstOrNull { it.metadata != null }
            ctl?.registerCallback(cb); show()
        }

        private fun show() {
            val m = ctl?.metadata
            visibility = if (m == null) GONE else VISIBLE
            if (m == null) return
            title.text = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m.description.title ?: "Playing"
            artist.text = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.description.subtitle
            val b: Bitmap? = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m.description.iconBitmap
            art.setImageBitmap(b); art.visibility = if (b == null) GONE else VISIBLE
            play.setImageResource(if (playing()) R.drawable.ic_pause else R.drawable.ic_play)
            play.contentDescription = if (playing()) "Pause" else "Play"
            // Only offer what the player supports; some, such as audio relays, support nothing.
            val can = ctl?.playbackState?.actions ?: 0L
            fun offer(v: View, a: Long) { v.visibility = if (can and a != 0L) VISIBLE else GONE }
            offer(prev, PlaybackState.ACTION_SKIP_TO_PREVIOUS); offer(next, PlaybackState.ACTION_SKIP_TO_NEXT)
            offer(play, PlaybackState.ACTION_PLAY_PAUSE or if (playing()) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY)
        }
    }

    // --- notifications ---

    private inner class Footer : FrameLayout(context) {
        private val clear = context.label(14f, pal.text, true).apply {
            text = "Clear all"; gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0)
            background = ripple(context, cardColor(), 24, pal.text)
            setOnClickListener {
                // With a tab or a filter active, only what is on screen goes.
                NotifService.dismiss(shown); settle(false)
            }
        }
        private val empty = context.label(14f, pal.sub).apply { gravity = Gravity.CENTER }
        init {
            addView(clear, LayoutParams(WRAP_CONTENT, dp(48), Gravity.CENTER).apply { topMargin = dp(8) })
            addView(empty, LayoutParams(MATCH_PARENT, dp(80)))
        }
        private var shown = emptyList<Item>()
        fun update(l: List<Item>) {
            shown = l; clear.text = if (tabs.selected == null) "Clear all" else "Clear ${tabs.selected}"
            clear.visibility = if (l.any { it.sbn.isClearable }) VISIBLE else GONE
            empty.visibility = if (l.isEmpty()) VISIBLE else GONE
            empty.text = if (NotifService.connected) "No notifications" else if (Access.ready(context)) "Connecting to notifications…" else "Notification access is off. Open Topline to turn it on."
        }
    }

    /** Filter chips above the notifications. Hidden unless there are at least two kinds to choose from. */
    private inner class Tabs : HorizontalScrollView(context) {
        var selected: String? = null; private set
        private var shown: List<Pair<String, Int>>? = null; private var drawn: String? = null
        private val row = LinearLayout(context)
        init { isHorizontalScrollBarEnabled = false; visibility = GONE; addView(row) }
        fun reset() { selected = null }
        fun filter(l: List<Item>): List<Item> {
            if (!sorter.on) return l
            val t = sorter.tabs(l)
            if (t.none { it.first == selected }) selected = null
            visibility = if (t.size > 1) VISIBLE else GONE
            if (t != shown || selected != drawn) { shown = t; drawn = selected; draw(t, l.size) }
            return if (selected == null) l else l.filter { sorter.tab(it) == selected }
        }
        private fun draw(t: List<Pair<String, Int>>, total: Int) {
            row.removeAllViews()
            (listOf<Pair<String?, Int>>(null to total) + t).forEach { (name, n) ->
                val on = name == selected
                row.addView(context.label(13f, if (on) pal.onAccent else pal.text, true).apply {
                    text = "${name ?: "All"}  $n"; gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
                    background = ripple(context, if (on) pal.accent else cardColor(), 20, pal.text)
                    contentDescription = "${name ?: "All"}, $n notifications${if (on) ", selected" else ""}"
                    setOnClickListener { selected = name; replying = null; refreshNotifs() }
                }, lp(WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
            }
        }
    }

    /** Pill at the bottom that swaps the two separate panels. */
    private inner class Switcher : LinearLayout(context) {
        private val items = listOf(Panel.NOTIFS to "Notifications", Panel.QS to "Quick settings").map { (p, name) ->
            p to context.label(14f, pal.text, true).apply {
                text = name; contentDescription = "Show ${name.lowercase()}"; gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0)
                setOnClickListener { if (panel != p) { opening(p); media.attach(); slideIn(if (p == Panel.QS) 1 else -1) } }
            }
        }
        init { setPadding(dp(4), dp(4), dp(4), dp(4)); background = round(pal.card, dp(24).toFloat()); visibility = GONE; items.forEach { addView(it.second, LayoutParams(WRAP_CONTENT, MATCH_PARENT)) } }
        fun update() {
            visibility = if (look.switcher && look.separate && (panel == Panel.NOTIFS || panel == Panel.QS)) VISIBLE else GONE
            items.forEach { (p, v) -> val on = p == panel; v.setTextColor(if (on) pal.onAccent else pal.text); v.background = ripple(context, if (on) pal.accent else Color.TRANSPARENT, 20, pal.text) }
        }
    }

    /** One line of the list: a heading, a closed or open group, or a single notification. */
    private sealed class Row(val key: String, val items: List<Item>) {
        class Head(items: List<Item>) : Row("head", items)
        class Bundle(key: String, items: List<Item>, val open: Boolean) : Row(key, items)
        class Note(val item: Item) : Row(item.key, listOf(item))
    }

    private inner class NotifHolder(val box: LinearLayout) : RecyclerView.ViewHolder(box) { var row: Row? = null; var time: TextView? = null }
    private inner class HeadHolder(val clear: ImageView, v: View) : RecyclerView.ViewHolder(v)

    private inner class NotifAdapter : ListAdapter<Row, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(a: Row, b: Row) = a.key == b.key
        override fun areContentsTheSame(a: Row, b: Row) = (a as? Row.Bundle)?.open == (b as? Row.Bundle)?.open &&
            a.items.size == b.items.size && a.items.indices.all { a.items[it].key == b.items[it].key && a.items[it].looksLike(b.items[it]) }
    }) {
        private val open = HashSet<String>()
        /** The card whose long press menu is showing. */
        private var menu: String? = null
        private var last = emptyList<Item>()
        private val tight = look.density == "compact"; private val roomy = look.density == "expansive"

        fun reset() { open.clear(); if (menu != null) { menu = null; notifyDataSetChanged() } }
        fun closeMenu(): Boolean { val m = menu ?: return false; menu = null; touch(m); return true }
        private fun touch(key: String) { val i = currentList.indexOfFirst { it.key == key }; if (i >= 0) notifyItemChanged(i) }
        private fun flip(key: String) { if (!open.remove(key)) open += key; if (key.startsWith("g:")) show(last) else touch(key) }

        /** Turns the notifications into rows: groups together, silent ones last under their own heading. */
        fun show(l: List<Item>) {
            last = l
            fun section(s: List<Item>, tag: String) = buildList {
                val groups = if (look.bundle) s.filter { it.group != null }.groupBy { it.group!! }.filter { it.value.size > 1 } else emptyMap()
                val done = HashSet<String>()
                for (i in s) {
                    val kids = groups[i.group]
                    if (kids == null) { add(Row.Note(i)); continue }
                    if (!done.add(i.group!!)) continue
                    val key = "g:$tag:${i.group}"; val on = key in open
                    add(Row.Bundle(key, kids, on)); if (on) kids.forEach { add(Row.Note(it)) }
                }
            }
            val quiet = if (look.silentApart && !sorter.on) l.filter { it.silent } else emptyList()
            submitList(section(if (quiet.isEmpty()) l else l.filter { !it.silent }, "a") + if (quiet.isEmpty()) emptyList() else listOf(Row.Head(quiet)) + section(quiet, "s"))
        }

        override fun getItemViewType(i: Int) = if (getItem(i) is Row.Head) 1 else 0
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
            if (t == 1) {
                val clear = context.iconButton(R.drawable.ic_close, "Clear silent notifications", pal.sub) {}
                return HeadHolder(clear, LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(4), 0, 0); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                    addView(context.label(14f, pal.text, true).apply { text = "Silent"; isAccessibilityHeading = true }, lp(0, WRAP_CONTENT, 1f)); addView(clear, lp(dp(48), dp(48)))
                })
            }
            return NotifHolder(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; dp(if (tight) 6 else if (roomy) 16 else 12).let { setPadding(dp(if (tight) 12 else 16), it, dp(if (tight) 12 else 16), it) }
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(look.style.cardGap) }
            })
        }

        // Neighbouring cards form one block: big corners outside, small ones where they meet.
        private fun shape(h: NotifHolder, i: Int) {
            val big = dp(look.style.card).toFloat(); val small = dp(look.style.cardInner).toFloat()
            val a = if (i == 0 || getItem(i - 1) is Row.Head) big else small; val b = if (i == itemCount - 1 || getItem(i + 1) is Row.Head) big else small
            fun d(c: Int) = GradientDrawable().apply { setColor(c); cornerRadii = floatArrayOf(a, a, a, a, b, b, b, b); if (border > 0) setStroke(Math.round(border), pal.line) }
            h.box.background = RippleDrawable(ColorStateList.valueOf(withAlpha(pal.text, .15f)), d(cardColor()), d(Color.WHITE))
        }
        override fun onCurrentListChanged(p: List<Row>, c: List<Row>) { if (c.isNotEmpty()) notifyItemRangeChanged(0, c.size, SHAPE) }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int, p: MutableList<Any>) {
            if (p.isEmpty() || p.any { it != SHAPE && it != TIME }) return onBindViewHolder(h, i)
            if (h is NotifHolder) { if (SHAPE in p) shape(h, i); if (TIME in p) h.time?.text = byline(getItem(i)) }
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val row = getItem(i)
            if (h is HeadHolder) {
                h.clear.visibility = if (row.items.any { it.clearable }) VISIBLE else INVISIBLE
                h.clear.setOnClickListener { NotifService.dismiss(row.items) }; return
            }
            h as NotifHolder; h.row = row; h.time = null
            h.box.removeAllViews(); h.box.setOnLongClickListener(null); shape(h, i)
            ViewCompat.removeAccessibilityAction(h.box, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS.id)
            if (row.items.any { it.clearable }) ViewCompat.replaceAccessibilityAction(h.box, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS, "Dismiss") { _, _ -> NotifService.dismiss(row.items); true }
            if (menu == row.key) controls(h, row) else if (row is Row.Bundle) bundle(h, row) else note(h, (row as Row.Note).item)
            h.box.setOnLongClickListener { if (replying == null) { val was = menu; menu = row.key; was?.let(::touch); touch(row.key) }; true }
        }

        private fun byline(r: Row): String {
            val i = r.items.maxBy { it.n.`when` }; val app = i.content.app
            if (r is Row.Bundle) return "$app · ${r.items.size}" + ago(i)
            return app + if (i.n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) "" else ago(i)
        }
        private fun ago(i: Item) = if (i.n.extras.getBoolean(Notification.EXTRA_SHOW_WHEN, true) && i.n.`when` > 0)
            " · " + if (System.currentTimeMillis() - i.n.`when` in 0..59_999) "now" else DateUtils.getRelativeTimeSpanString(i.n.`when`, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE) else ""

        /** App icon, name and time, and the arrow that opens the card. */
        private fun head(h: NotifHolder, r: Row, isOpen: Boolean, arrow: Boolean = true) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(if (tight) 28 else 36)
            val i = r.items.first()
            addView(ImageView(context).apply { setImageDrawable(i.content.appIcon) }, lp(dp(20), dp(20)))
            addView(context.label(12f, pal.sub).apply { text = byline(r); setPadding(dp(8), 0, dp(8), 0); h.time = this })
            val x = i.n.extras
            // Calls and timers count on their own, without a new notification every second.
            if (r is Row.Note && x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) addView(Chronometer(context).apply {
                setTextColor(pal.sub); textSize = 12f; base = SystemClock.elapsedRealtime() + i.n.`when` - System.currentTimeMillis()
                isCountDown = x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN); start()
            })
            addView(View(context), lp(0, 1, 1f))
            if (arrow) addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_expand); imageTintList = ColorStateList.valueOf(pal.sub)
                rotation = if (isOpen) 180f else 0f; setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = if (isOpen) "Collapse" else "Expand"
                setOnClickListener { flip(r.key) }
            }, lp(dp(if (tight) 28 else 36), dp(if (tight) 28 else 36)))
        }

        /** A closed group previews its newest members, one line each. */
        private fun bundle(h: NotifHolder, r: Row.Bundle) {
            h.box.addView(head(h, r, r.open)); h.box.setOnClickListener { flip(r.key) }
            if (r.open) return
            val n = if (tight) 1 else if (roomy) 4 else 2
            r.items.take(n).forEach { i ->
                h.box.addView(context.label(14f, pal.sub).apply {
                    text = SpannableStringBuilder().apply {
                        i.content.title?.let { append(it.toString(), ForegroundColorSpan(pal.text), 0); append("  ") }
                        i.content.short?.let { append(it.toString().replace('\n', ' ')) }
                    }
                }, lp(MATCH_PARENT, WRAP_CONTENT, top = 2))
            }
            if (r.items.size > n) h.box.addView(context.label(13f, pal.sub).apply { text = "+${r.items.size - n} more" }, lp(MATCH_PARENT, WRAP_CONTENT, top = 2))
        }

        /** Long press: what this notification is, how long to put it off, and its settings. */
        private fun controls(h: NotifHolder, r: Row) {
            val i = r.items.first(); val box = h.box
            box.setOnClickListener { closeMenu() }
            box.addView(head(h, r, false, arrow = false))
            box.addView(context.label(15f, pal.text, true).apply { text = i.channel ?: i.content.app })
            box.addView(context.label(14f, pal.sub, lines = 2).apply { text = if (i.silent) "Silent: no sound or vibration" else "Alerting: may make a sound or vibrate" })
            // Android doesn't let running calls, music or services be put off.
            if (r.items.all { it.clearable }) {
                box.addView(context.label(13f, pal.sub, true).apply { text = "Snooze for" }, lp(WRAP_CONTENT, WRAP_CONTENT, top = 12))
                box.addView(LinearLayout(context).apply {
                    listOf(15 to "15 min", 60 to "1 hour", 120 to "2 hours", 480 to "8 hours").forEachIndexed { k, (m, t) ->
                        addView(chip(t, "Snooze for $t") { menu = null; NotifService.snooze(r.items, m) }, lp(0, dp(48), 1f).apply { if (k > 0) marginStart = dp(6) })
                    }
                }, lp(MATCH_PARENT, WRAP_CONTENT, top = 6))
            }
            box.addView(LinearLayout(context).apply {
                gravity = Gravity.END
                addView(textButton("Settings") {
                    settle(false)
                    host.openSettings((if (i.channelId != null && r.items.all { it.channelId == i.channelId }) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, i.channelId)
                        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)).putExtra(Settings.EXTRA_APP_PACKAGE, i.sbn.packageName))
                })
                addView(textButton("Done") { closeMenu() })
            }, lp(MATCH_PARENT, dp(48), top = 8))
        }

        private fun chip(t: CharSequence, desc: String, f: () -> Unit) = context.label(13f, pal.text, true).apply {
            text = t; contentDescription = desc; gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), 0); background = ripple(context, withAlpha(pal.text, .1f), 16, pal.text); setOnClickListener { f() }
        }
        private fun textButton(t: CharSequence, f: () -> Unit) = context.label(14f, pal.accent, true).apply {
            text = t; contentDescription = t; gravity = Gravity.CENTER; minWidth = dp(48); setPadding(dp(12), 0, dp(12), 0); layoutParams = lp(WRAP_CONTENT, dp(48))
            background = ripple(context, Color.TRANSPARENT, 20, pal.accent); setOnClickListener { f() }
        }

        private fun note(h: NotifHolder, it: Item) {
            val n = it.n; val x = n.extras; val c = it.content; val box = h.box
            val isOpen = it.key in open || replying == it.key
            box.addView(head(h, h.row!!, isOpen))

            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            c.title?.let { t -> texts.addView(context.label(15f, pal.text, true, if (isOpen) 3 else 1).apply { text = t.toString() }) }
            (if (isOpen || roomy) c.full else c.short)?.let { t -> texts.addView(context.label(14f, pal.sub, lines = if (isOpen) 14 else if (tight) 1 else if (roomy) 5 else 2).apply { text = t.toString() }) }
            row.addView(texts, lp(0, WRAP_CONTENT, 1f))
            c.large?.let { d ->
                row.addView(ImageView(context).apply {
                    setImageDrawable(d); scaleType = ImageView.ScaleType.CENTER_CROP
                    background = round(pal.scrim, dp(20).toFloat()); clipToOutline = true
                }, lp(dp(if (tight) 28 else 40), dp(if (tight) 28 else 40)).apply { marginStart = dp(12) })
            }
            box.addView(row)

            if (isOpen || roomy) c.picture?.let { b ->
                box.addView(ImageView(context).apply {
                    setImageDrawable(b); scaleType = ImageView.ScaleType.CENTER_CROP
                    background = round(pal.scrim, dp(16).toFloat()); clipToOutline = true
                }, lp(MATCH_PARENT, dp(180), top = 8))
            }
            val max = x.getInt(Notification.EXTRA_PROGRESS_MAX); val ind = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
            if (max > 0 || ind) box.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = ind; this.max = max; progress = x.getInt(Notification.EXTRA_PROGRESS)
                progressTintList = ColorStateList.valueOf(pal.accent)
            }, lp(MATCH_PARENT, WRAP_CONTENT, top = 4))

            val answer = n.actions?.firstOrNull { a -> a.remoteInputs?.any { r -> r.allowFreeFormInput } == true }
            if (replying == it.key && answer != null) box.addView(replyBox(it, answer))
            // Calls and other ongoing items show their buttons without being expanded.
            else if (isOpen || roomy || !it.clearable) {
                if (answer != null && it.replies.isNotEmpty()) box.addView(strip(it.replies.map { t -> chip(t, "Reply $t") { send(answer, t, RemoteInput.SOURCE_CHOICE) }.apply { setPadding(dp(14), 0, dp(14), 0) } }), lp(MATCH_PARENT, WRAP_CONTENT, top = 8))
                if (!n.actions.isNullOrEmpty()) box.addView(strip(n.actions.map { a ->
                    textButton(a.title ?: "") {
                        if (a === answer) { menu?.let { m -> menu = null; touch(m) }; replying = it.key; touch(it.key); keepReplyInView() }
                        else { a.actionIntent?.fire(context); if (a.actionIntent?.isActivity == true) settle(false) }
                    }
                }), lp(MATCH_PARENT, WRAP_CONTENT, top = 4))
            }

            box.setOnClickListener { _ ->
                val pi = n.contentIntent ?: n.fullScreenIntent
                if (pi == null) { flip(it.key); return@setOnClickListener }
                pi.fire(context); settle(false)
                if (n.flags and Notification.FLAG_AUTO_CANCEL != 0) NotifService.dismiss(listOf(it))
            }
        }

        private fun strip(l: List<View>) = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply { l.forEach { addView(it, lp(WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) }) } })
        }

        /** Hands [text] to the app the way Android's own reply box does. False if the app no longer accepts it. */
        private fun send(a: Notification.Action, text: CharSequence, source: Int): Boolean {
            val input = a.remoteInputs.first { r -> r.allowFreeFormInput }
            val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            RemoteInput.addResultsToIntent(a.remoteInputs, fill, Bundle().apply { putCharSequence(input.resultKey, text) })
            RemoteInput.setResultsSource(fill, source)
            return a.actionIntent.fire(context, fill)
        }

        private fun replyBox(it: Item, action: Notification.Action): View {
            val edit = EditText(context).apply {
                hint = action.remoteInputs.first { r -> r.allowFreeFormInput }.label ?: "Reply"; setTextColor(pal.text); setHintTextColor(pal.sub); textSize = 15f; maxLines = 4
                backgroundTintList = ColorStateList.valueOf(pal.accent)
            }
            val send = textButton("Send") {
                if (edit.text.isBlank()) return@textButton
                if (send(action, edit.text.toString(), RemoteInput.SOURCE_FREE_FORM_INPUT)) {
                    context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
                    replying = null; touch(it.key); refreshNotifs()
                } else edit.error = "Couldn't send. Open the app to reply."
            }
            edit.post { edit.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(edit, 0) }
            return LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(edit, lp(0, WRAP_CONTENT, 1f)); addView(send) }
        }
    }

    private companion object { const val SHAPE = "shape"; const val TIME = "time" }
}
