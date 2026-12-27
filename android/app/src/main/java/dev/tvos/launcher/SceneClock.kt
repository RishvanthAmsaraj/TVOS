package dev.tvos.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.View
import java.util.Calendar

/**
 * The time in large digits of liquid glass, the same glass as the dock and the menus (see [Glass]). On Home it stands
 * in the sky behind the mountains ([behind]): the scenery's outline is cut out of it, so the peak rises in front of the
 * digits. It can [sink] out of sight behind them (a menu opens, the TV is switched off) and rise again, and for the
 * screensaver it comes [forward]: down to the middle of the screen, whole, as the mountains dissolve into the blur. All
 * of that is this one view, so it is always one continuous movement and can turn back at any point.
 *
 * Each minute's digits are worked out once, off the main thread, and ease over the last ones; between minutes and
 * movements it is only a picture.
 */
class SceneClock @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs), Backdrop.Piece {
    /** The digits stand behind the scenery. */
    private val behind: Boolean
    private val digitH: Float
    private val middle: Float

    /** 0: standing in the sky. 1: sunk out of sight behind the mountains. */
    var sunk = 0f
        private set

    /** 0: in its own place, behind the scenery. 1: in the screensaver's place (see [aim]), whole. */
    var forward = 0f
        private set

    private var sinking: ValueAnimator? = null
    private var sinkTo = 0f
    private var coming: ValueAnimator? = null
    private var aimX = 0f
    private var aimY = 0f
    private var driftX = 0f
    private var driftY = 0f

    /** Whether the time is kept up. A clock nobody sees yet (the screensaver's) isn't. */
    var awake = true
        set(v) { if (field != v) { field = v; if (v) comeBack() } }

    private class Shown(val bitmap: Bitmap, val text: String)

    private var cur: Shown? = null
    private var before: Shown? = null
    private var mix = 1f
    private var easing: ValueAnimator? = null
    private var asked = ""
    private var hill: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val cut = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val ridge = RectF()
    private val ticks = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = refresh(MINUTE_MS)
    }

    init {
        val a = ctx.obtainStyledAttributes(attrs, R.styleable.SceneClock)
        behind = a.getBoolean(R.styleable.SceneClock_behind, false)
        digitH = a.getDimension(R.styleable.SceneClock_digits, 180f * resources.displayMetrics.density)
        middle = a.getDimension(R.styleable.SceneClock_middle, -1f)
        a.recycle()
        awake = behind
        // its own layer: the scenery is cut out of the digits alone, and a fade only composites
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun hasOverlappingRendering() = false

    // --- movement ----------------------------------------------------------------------------------------------

    /**
     * Go down behind the mountains ([to] 1) or come up again (0), over [ms] of real time, from wherever it is now (or
     * [from]). Asked again for what it is already doing, it carries on.
     */
    fun sink(to: Float, ms: Long, delay: Long = 0, curve: TimeInterpolator = Motion.inOut, from: Float = sunk) {
        if (to == sinkTo && sinking?.isStarted == true) return
        sinking?.cancel()
        sinkTo = to
        sunk = from
        sinking = glide(sunk, to, ms, delay, curve) { sunk = it }
    }

    /** Come down to the screensaver's place ([to] 1), or go back up behind the mountains (0). */
    fun come(to: Float, ms: Long, delay: Long = 0, curve: TimeInterpolator = Motion.inOut) {
        coming?.cancel()
        coming = glide(forward, to, ms, delay, curve) { forward = it }
    }

    /** At once where it belongs: standing in the sky, or sunk ([down]). */
    fun rest(down: Boolean = false) {
        sinking?.cancel()
        coming?.cancel()
        sunk = if (down) 1f else 0f
        sinkTo = sunk
        forward = 0f
        invalidate()
    }

    /** At once in the screensaver's place (effects off). */
    fun rush() {
        sinking?.cancel()
        coming?.cancel()
        sunk = 0f
        sinkTo = 0f
        forward = 1f
        invalidate()
    }

    /** Where the middle of the digits goes when they come forward, on screen. */
    fun aim(x: Float, y: Float) {
        val at = GlassFrame.place(this)
        aimX = x - at[0]
        aimY = y - at[1]
        invalidate()
    }

    /** The screensaver's slow wander, in pixels, on top of its place. */
    fun drift(x: Float, y: Float) {
        if (x == driftX && y == driftY) return
        driftX = x
        driftY = y
        if (forward > 0f) invalidate()
    }

    private fun glide(from: Float, to: Float, ms: Long, delay: Long, curve: TimeInterpolator, set: (Float) -> Unit): ValueAnimator? {
        if (from == to) return null
        if (ms <= 0 || Fx.reduced) { set(to); invalidate(); return null }
        return ValueAnimator.ofFloat(from, to).apply {
            duration = Motion.real(ms)
            startDelay = Motion.real(delay)
            interpolator = curve
            addUpdateListener { set(it.animatedValue as Float); this@SceneClock.invalidate() }
            start()
        }
    }

    // --- the time ----------------------------------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Backdrop.listen(this)
        context.registerReceiver(ticks, IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        refresh(0)
    }

    override fun onDetachedFromWindow() {
        Backdrop.forget(this)
        context.unregisterReceiver(ticks)
        easing?.cancel()
        sinking?.cancel()
        coming?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { post { refresh(0) } }

    /** Back in view (Home returned to, or the screen came on): bring the time up to date. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) comeBack()
    }

    override fun onVisibilityChanged(v: View, visibility: Int) {
        super.onVisibilityChanged(v, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) comeBack()
    }

    /** The time it was when last in view isn't shown again: the right one fades in instead. */
    private fun comeBack() {
        if (cur?.text != time()) { easing?.cancel(); cur = null; before = null; asked = ""; invalidate() }
        refresh(BACK_MS)
    }

    override fun backdropChanged(fadeMs: Long) = refresh(fadeMs)

    private var waiting: (() -> Unit)? = null

    /** [then] once the time is there to be shown, or after [ms] at the latest. */
    fun whenReady(ms: Long, then: () -> Unit) {
        if (cur?.text == time()) { then(); return }
        var over = false
        val once = { if (!over) { over = true; waiting = null; then() } }
        waiting = once
        postDelayed({ once() }, ms)
    }

    private fun time(): String {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.MINUTE)
        if (DateFormat.is24HourFormat(context)) return "%02d:%02d".format(java.util.Locale.ROOT, c.get(Calendar.HOUR_OF_DAY), m)
        val h = c.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        return "%d:%02d".format(java.util.Locale.ROOT, h, m)
    }

    private fun standY() = if (middle >= 0f) middle else height / 2f

    private fun refresh(fadeMs: Long) {
        val back = Backdrop.now ?: return
        if (!awake || width == 0 || height == 0 || !isAttachedToWindow || !isShown) return
        // with an app in front Home's clock still keeps the minute, quietly: coming back, the right time is simply there, and
        // nothing has to be worked out while the app is leaving
        val seen = windowVisibility == VISIBLE
        if (!seen && (!behind || cur == null)) return
        val text = time()
        val want = "${back.key} $text $width $height"
        if (want == asked) return
        asked = want
        if (contentDescription != text) contentDescription = text
        val at = GlassFrame.place(this)
        val cx = at[0] + width / 2f
        val top = at[1] + standY() - digitH / 2f
        val screen = resources.displayMetrics.widthPixels
        val app = context.applicationContext
        // the first digits are waited for; later ones stay out of the way
        val first = cur == null && seen
        Backdrop.work(quick = first) {
            val sheet = digits(app) ?: return@work
            if (behind && hill == null) hill = outline(app)
            val p = Glass.clock(if (behind) back.clear else back.frost, screen, sheet, text, cx, top, digitH, quick = first)
            val b = Bitmap.createBitmap(p.px, p.w, p.h, Bitmap.Config.ARGB_8888).gpuOnly()
            post { if (asked == want) show(Shown(b, text), if (first) BACK_MS else fadeMs) }
        }
    }

    private fun show(s: Shown, fadeMs: Long) {
        easing?.cancel()
        before = cur
        cur = s
        waiting?.let { w -> post { w() } }
        if (fadeMs <= 0 || Fx.reduced || !isShown || windowVisibility != VISIBLE) { before = null; mix = 1f; invalidate(); return }
        mix = 0f
        easing = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.real(fadeMs)
            addUpdateListener { mix = it.animatedValue as Float; this@SceneClock.invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { before = null; mix = 1f; this@SceneClock.invalidate() }
            })
            start()
        }
    }

    // --- drawing -----------------------------------------------------------------------------------------------

    override fun onDraw(c: Canvas) {
        if (sunk >= 1f && forward <= 0f) return
        val density = resources.displayMetrics.density
        val f = forward
        val x = width / 2f + (aimX - width / 2f + driftX) * f
        val y = standY() + (aimY - standY() + driftY) * f + sunk * SINK * density
        val a = (mix * 255f + 0.5f).toInt()
        val old = before
        // the two add up exactly in this view's own layer, so a digit that stays doesn't dim while another changes
        if (old != null) draw(c, old, x, y, 255 - a)
        cur?.let {
            if (old != null) paint.xfermode = add
            draw(c, it, x, y, a)
            paint.xfermode = null
        }
        val m = hill
        if (!behind || m == null) return
        // the scenery in front: gone by the time the digits are halfway to the middle of the screen
        val there = 1f - (f / DISSOLVE).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        if (there <= 0f) return
        cut.alpha = (there * 255f + 0.5f).toInt()
        val foot = m.height * width / m.width.toFloat()
        ridge.set(0f, 0f, width.toFloat(), foot)
        c.drawBitmap(m, null, ridge, cut)
        // below the picture of the outline it is all scenery
        if (height > foot) c.drawRect(0f, foot, width.toFloat(), height.toFloat(), cut)
        // at ten, eleven and twelve the colon's lower dot is behind the summit but for a sliver beside it, like a speck:
        // there, nothing of it shows (the colon stands alone in the middle; no digit reaches it)
        if (cur?.text?.length == 5 && (old == null || old.text.length == 5)) {
            c.drawRect(width / 2f - COLON * density, SUMMIT * density, width / 2f + COLON * density, height.toFloat(), cut)
        }
    }

    private fun draw(c: Canvas, s: Shown, x: Float, y: Float, alpha: Int) {
        paint.alpha = alpha
        var l = x - s.bitmap.width / 2f
        var t = y - s.bitmap.height / 2f
        // at rest on whole pixels, so the digits stay as sharp as they were made
        if (sinking?.isRunning != true && coming?.isRunning != true) { l = Math.round(l).toFloat(); t = Math.round(t).toFloat() }
        c.drawBitmap(s.bitmap, l, t, paint)
    }

    companion object {
        private const val MINUTE_MS = 600L
        private const val BACK_MS = 250L
        /** How far down (dp) the digits go to be out of sight: from their tops to the lowest dip of the skyline. */
        private const val SINK = 183f
        /** Half the colon's column, and where the summit is from the top of the view (dp). */
        private const val COLON = 26f
        private const val SUMMIT = 165f
        /** How far into coming forward the mountains in front have dissolved. */
        private const val DISSOLVE = 0.55f

        private var sheet: Glass.Digits? = null

        /** The clock's glyphs (their colours are directions and depths, so they are read as they are). */
        private fun digits(c: Context): Glass.Digits? = sheet ?: try {
            val b = c.assets.open("scene/digits.png").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = false; inScaled = false }) }!!
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            Glass.Digits(Pixels(b.width, b.height, px)).also { b.recycle(); sheet = it }
        } catch (e: Exception) {
            null
        }

        /** The scenery's outline where Home's clock stands: solid where there is scenery. */
        private fun outline(c: Context): Bitmap? = try {
            val b = c.assets.open("scene/hill.png").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }) }!!
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            for (i in px.indices) px[i] = (px[i] and 0xFF) shl 24
            Bitmap.createBitmap(px, b.width, b.height, Bitmap.Config.ARGB_8888).also { b.recycle() }.gpuOnly()
        } catch (e: Exception) {
            null
        }
    }
}
