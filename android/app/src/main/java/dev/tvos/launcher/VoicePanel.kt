package dev.tvos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.View
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The voice controls on screen: one small capsule at the top, between Home's two pills. On Home it is the same liquid glass
 * as they are ([glass]: the scenery behind it, softened), a touch darker so its words read well; over an app, whose picture
 * TV OS doesn't look at, it is the plain smoke of that glass. It grows and shrinks with what it says; four bars move with
 * your voice. It draws all of itself, and only while something changes: as a view on Home, or by itself on
 * a surface of its own (see [onSurface]).
 */
class VoicePanel(ctx: Context) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = 17f * dp; setShadowLayer(3f * dp, 0f, 1f * dp, 0x59000000) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var glass: BitmapShader? = null
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dp }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x01000000; setShadowLayer(12f * dp, 0f, 4f * dp, 0x4D000000) }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    /** Where the four bars are, with room to grow. */
    private val bars = Rect()

    private var text = ""
    private var before = ""
    private var dim = true
    private var mix = 1f                    // the new words over the old
    private var wide = 0f                   // the capsule's width now
    private var here = 0f                   // 0 away, 1 in place
    private var going = false
    private var mode = LISTEN
    private var loud = 0f                   // the voice, smoothed
    private var loudTo = 0f
    private var last = 0L
    private var after: (() -> Unit)? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    /** What the capsule is made of: the strip of glass at the top of Home (see [strip]), or null over an app. */
    fun glass(strip: Bitmap?) = synchronized(lock) {
        glass = strip?.let {
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val k = resources.displayMetrics.widthPixels / it.width.toFloat()
                setLocalMatrix(Matrix().apply { setScale(k, k) })
            }
        }
    }

    fun listening(prompt: String) = synchronized(lock) { mode = LISTEN; loudTo = 0f; say(prompt, true) }
    fun heard(words: String) = synchronized(lock) { say(words.replaceFirstChar { it.uppercase() }, false) }
    fun thinking() = synchronized(lock) { mode = THINK; wake() }
    fun reply(words: String) { synchronized(lock) { mode = REST; say(words, false) }; announceForAccessibility(words) }
    fun level(v: Float) = synchronized(lock) { loudTo = v; if (mode == LISTEN && last == 0L) wake() }       // (else it is moving already)

    /** Slip away, then [done]; [now]: nobody is looking, so at once (a screen that isn't shown doesn't draw, and it would never end). */
    fun leave(now: Boolean = false, done: () -> Unit) = synchronized(lock) {
        after = done
        going = true
        if (now || Fx.reduced || !isAttachedToWindow) { here = 0f; finish() } else wake()
    }

    private fun say(words: String, quiet: Boolean) {
        going = false
        after = null
        if (words != text) {
            // words that only grow (someone is speaking) just stand there; different ones ease over
            val grows = here > 0f && !dim && !quiet && words.startsWith(text.take(4), true)
            before = if (grows) "" else text
            mix = if (grows || here == 0f) 1f else 0f
            text = words
        }
        dim = quiet
        contentDescription = words
        wake()
    }

    private fun wake() { if (last == 0L) last = SystemClock.uptimeMillis(); next() }

    // --- drawing -----------------------------------------------------------------------------------------------

    /** What is said comes from the main thread, and the drawing may be on another. */
    private val lock = Any()
    private var painter: Painter? = null

    private fun next(calm: Boolean = false) { val p = painter; if (p != null) p.ask(calm) else postInvalidateOnAnimation() }

    /**
     * Draw on [h] instead of as a view, with the processor: no graphics driver, which would take some 30 MB in a process that is
     * always there and should stay small. And on a thread of its own, so the panel is there at once and keeps moving while the
     * main thread is busy waking up the ear.
     */
    fun onSurface(h: SurfaceHolder) { painter = Painter().also { h.addCallback(it) } }

    /** The surface is gone for good. */
    fun close() { painter?.end() }

    private inner class Painter : SurfaceHolder.Callback2 {
        private val thread = HandlerThread("tvos-voice-draw", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        private val hand = Handler(thread.looper)
        private var on: SurfaceHolder? = null
        private var asked = false
        private var part: Rect? = null
        private val step = Choreographer.FrameCallback { synchronized(lock) { asked = false; paint(part) } }

        fun ask(calm: Boolean) {
            if (!calm) part = null
            if (asked || on == null) return
            asked = true
            // with only the four bars moving, only they are painted, and thirty times a second is plenty
            part = if (calm) bars else null
            hand.post { Choreographer.getInstance().let { if (calm) it.postFrameCallbackDelayed(step, 25) else it.postFrameCallback(step) } }
        }

        fun end() { synchronized(lock) { on = null }; thread.quitSafely() }

        private fun paint(only: Rect? = null) {
            val s = on?.surface ?: return
            if (!s.isValid || width == 0) return
            val c = try { s.lockCanvas(only?.let { Rect(it) }) } catch (e: Exception) { return }
            try {
                c.drawColor(0, PorterDuff.Mode.CLEAR)
                paint(c)
            } finally {
                try { s.unlockCanvasAndPost(c) } catch (e: Exception) { }
            }
        }

        override fun surfaceCreated(h: SurfaceHolder) = synchronized(lock) { on = h; asked = false }
        override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, t: Int) = synchronized(lock) { ask(false) }
        override fun surfaceRedrawNeeded(h: SurfaceHolder) = synchronized(lock) { paint() }
        override fun surfaceDestroyed(h: SurfaceHolder) = synchronized(lock) { on = null }
    }

    private fun finish() = synchronized(lock) { last = 0L; wide = 0f; after.also { after = null } }?.invoke()

    override fun onDraw(c: Canvas) = synchronized(lock) { if (painter == null) paint(c) }

    private fun paint(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (askedAt > 0L && here == 0f && !going) Log.i("TvOs", "voice: panel ${now - askedAt} ms after the button, drawn ${if (c.isHardwareAccelerated) "by the graphics chip" else "without the graphics chip"}")
        val dt = min((now - (if (last == 0L) now else last)) / 1000f, 0.05f)
        last = now
        // everything eases towards where it should be, so anything can change at any moment
        fun near(v: Float, to: Float, speed: Float) = to + (v - to) * exp(-dt * speed)
        val room = width - 40 * dp
        val shown = fit(text, room - (LEAD + TAIL) * dp)
        val target = (LEAD + TAIL) * dp + ink.measureText(shown)
        here = if (Fx.reduced) (if (going) 0f else 1f) else near(here, if (going) 0f else 1f, if (going) 17f else 12f)
        wide = if (wide == 0f || Fx.reduced) target else near(wide, target, 14f)
        mix = min(1f, mix + dt / 0.17f)
        loud = near(loud, if (mode == LISTEN) loudTo else 0f, 16f)
        if (going && here < 0.02f) {
            // gone. Whoever waits for that may take this view away, which must not happen while its layer is being drawn: with
            // anything standing above it there, Android falls over
            here = 0f
            last = 0L
            post { if (going) finish() }
            return
        }

        val h = TALL * dp
        val cx = width / 2f
        val y = TOP * dp - (1f - here) * 26f * dp
        val a = here.coerceIn(0f, 1f)
        val s = 0.9f + 0.1f * here
        c.save()
        c.scale(s, s, cx, y)
        box.set(cx - wide / 2f, y, cx + wide / 2f, y + h)
        bars.set((box.left + 14 * dp).toInt(), (y + h / 2f - 14 * dp).toInt(), (box.left + 42 * dp).toInt(), (y + h / 2f + 14 * dp).toInt())
        val r = h / 2f
        shade.alpha = 1
        if (a > 0.6f) c.drawRoundRect(box, r, r, shade)
        // the glass (or its smoke), a sheen from the top left, and light on the rim, as on the pills
        fill.color = withAlpha(-1, if (glass != null) a else 1f)
        fill.shader = glass ?: LinearGradient(0f, box.top, 0f, box.bottom, withAlpha(0xFF5A5D66.toInt(), 0.62f * a), withAlpha(0xFF2A2C34.toInt(), 0.74f * a), Shader.TileMode.CLAMP)
        c.drawRoundRect(box, r, r, fill)
        fill.color = -1
        fill.shader = LinearGradient(box.left, box.top, box.left + box.width() * 0.6f, box.bottom, withAlpha(-1, 0.14f * a), withAlpha(-1, 0.015f * a), Shader.TileMode.CLAMP)
        c.drawRoundRect(box, r, r, fill)
        rim.shader = LinearGradient(box.left, box.top, box.right, box.bottom, withAlpha(-1, 0.55f * a), withAlpha(-1, 0.14f * a), Shader.TileMode.CLAMP)
        rim.color = -1
        val i = rim.strokeWidth / 2f
        c.drawRoundRect(box.left + i, box.top + i, box.right - i, box.bottom - i, r - i, r - i, rim)
        // the voice
        val t = now / 1000f
        for (n in 0 until 4) {
            val k = when (mode) {
                LISTEN -> 0.10f + loud * (0.62f + 0.38f * sin(t * (9f + n * 2.3f) + n * 1.9f)) + 0.05f * sin(t * 3f + n)
                THINK -> 0.16f + 0.13f * sin(t * 7f - n * 0.9f)
                else -> 0f
            }
            val bh = (4f + 20f * k.coerceIn(0f, 1f)) * dp
            val bx = box.left + (17f + n * 6.2f) * dp
            bar.color = withAlpha(-1, (if (mode == REST) 0.45f else 0.95f) * a)
            c.drawRoundRect(bx, y + r - bh / 2f, bx + 3.2f * dp, y + r + bh / 2f, 1.6f * dp, 1.6f * dp, bar)
        }
        // the words
        val x = box.left + LEAD * dp
        val base = y + r + 6.1f * dp
        c.clipRect(box.left + 12 * dp, box.top, box.right - 10 * dp, box.bottom)
        if (mix < 1f && before.isNotEmpty()) { ink.color = withAlpha(-1, (1f - mix) * 0.8f * a); c.drawText(fit(before, room), x, base - mix * 6 * dp, ink) }
        ink.color = withAlpha(-1, (if (dim) 0.72f else 1f) * mix * a)
        c.drawText(shown, x, base + (1f - mix) * 6 * dp, ink)
        c.restore()
        val still = mode == REST && mix >= 1f && here > 0.995f && Math.abs(wide - target) < 0.5f && !going
        if (still) last = 0L else next(calm = mix >= 1f && here > 0.995f && Math.abs(wide - target) < 0.5f && !going)
    }

    /** What is being said right now matters most: too long, its beginning goes; an answer keeps its beginning. */
    private fun fit(s: String, room: Float) = TextUtils.ellipsize(s, ink, room, if (mode == REST) TextUtils.TruncateAt.END else TextUtils.TruncateAt.START).toString()

    companion object {
        /** When the voice button was pressed, until TV OS listens; 0 otherwise. For the log only. */
        @Volatile var askedAt = 0L

        /**
         * The glass of Home's pills for the whole strip of screen the capsule can lie in, darkened a little for words; null
         * while Home's background isn't there yet. Half of 1080p: everything in it is soft. Home's process, any thread.
         */
        fun strip(): Bitmap? {
            val back = Backdrop.now ?: return null
            if (Fx.reduced) return null
            return Bitmap.createBitmap(Glass.panel(back.clear, STRIP_W, 0, 0, STRIP_W, STRIP_H, 1f, dim = 0.20f), STRIP_W, STRIP_H, Bitmap.Config.ARGB_8888)
        }

        private const val STRIP_W = 960
        private const val STRIP_H = 96
        private const val LISTEN = 0
        private const val THINK = 1
        private const val REST = 2
        /** In dp: how tall the capsule is, how far from the top (level with Home's pills), and the room before and after the words. */
        private const val TALL = 44f
        private const val TOP = 23f
        /** The height of everything it ever draws, shadow included. */
        const val ROOM = 96
        private const val LEAD = 52f
        private const val TAIL = 22f
    }
}
