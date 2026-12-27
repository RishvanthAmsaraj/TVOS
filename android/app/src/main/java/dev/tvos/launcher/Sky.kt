package dev.tvos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import java.util.concurrent.Executors

/**
 * The weather over the scenery: a still, neutral veil that is only there when the weather is. Rain and storms darken
 * the lake, cloud cover takes the edge off its light, fog and snow fill the air between us and what is far away. In fine
 * weather there is no veil at all, just the picture for the time of day (see [Live]), and never over a photo of the user's
 * own: that has a light and a weather of its own, and a veil would only look laid on top. Drawn once, off the main thread.
 */
object SkyScene {
    /** A veil, or none ([bitmap] null) in fine weather. */
    class Scene(val key: String, val bitmap: Bitmap?)

    // half of 1080p: everything in it is soft, so the display's scaling loses nothing
    private const val W = 960
    private const val H = 540
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var current: Scene? = null
        private set

    /** Weather being previewed whatever it is outside (see MainActivity.onNewIntent), until Home is left. */
    @Volatile var preview: String? = null

    /** The veil for now, from cache when nothing changed; [done] on the main thread. */
    fun prepare(c: Context, done: (Scene) -> Unit) {
        val app = c.applicationContext
        val kind = if (Live.isPhoto(Live.key(app))) "fine" else kind()
        val look = Live.look()
        // fog and snow take the light of the time of day
        val air = kind == "fog" || kind == "snow"
        val key = if (air) "$kind-$look" else kind
        current?.takeIf { it.key == key }?.let { done(it); return }
        worker.execute {
            val old = current
            Backdrop.guard {
                val s = if (old != null && old.key == key) old else Scene(key, if (air) air(app, look, kind == "snow") else render(kind))
                current = s
                main.post { done(s) }
            }
        }
    }

    private fun kind(): String {
        preview?.let { return it }
        val n = Weather.now ?: return "fine"
        if (!Weather.enabled) return "fine"
        return when (n.code) {
            0, 1, 2 -> "fine"
            45, 48 -> "fog"
            in 51..67, 80, 81, 82 -> "rain"
            in 71..77, 85, 86 -> "snow"
            95, 96, 99 -> "storm"
            else -> "cloud"
        }
    }

    /**
     * Fog, or air full of snow: as thick as the way to each thing is long (assets/scene/fog.png, made with the scenery by
     * tools/scenery/fog.py), in the light of the time of day.
     */
    private fun air(c: Context, look: String, snow: Boolean): Bitmap? {
        val far = c.assets.open("scene/fog.png").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) } ?: return null
        val px = IntArray(far.width * far.height)
        far.getPixels(px, 0, far.width, 0, 0, far.width, far.height)
        val col = when (look) {
            "dawn" -> if (snow) 0xE4DAD8 else 0xD4C9C6
            "day" -> if (snow) 0xE4E8ED else 0xCDD0D4
            "dusk" -> if (snow) 0xAAA2AE else 0x968E98
            else -> if (snow) 0x626874 else 0x3E434D
        }
        val k = if (snow) 0.72f else 1f
        for (i in px.indices) px[i] = (((px[i] and 0xFF) * k + 0.5f).toInt() shl 24) or col
        return Bitmap.createBitmap(px, far.width, far.height, Bitmap.Config.ARGB_8888).gpuOnly()
    }

    /** An even veil: how dense it is at the top and at the bottom. */
    private fun render(kind: String): Bitmap? {
        val col: Int; val top: Float; val low: Float
        when (kind) {
            "cloud" -> { col = 0x2A2D31; top = 0.14f; low = 0.06f }
            "rain" -> { col = 0x1B1E22; top = 0.32f; low = 0.16f }
            "storm" -> { col = 0x0E1012; top = 0.44f; low = 0.24f }
            else -> return null
        }
        val px = IntArray(W * H)
        var seed = 0x2545F491
        for (y in 0 until H) {
            val v = y / H.toFloat()
            val a = (top + (low - top) * v * v * (3 - 2 * v)) * 255f
            for (x in 0 until W) {
                // dithered by half a step, so the slow gradient doesn't band
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                px[y * W + x] = ((a + (seed and 0xFF) / 255f).toInt().coerceIn(0, 255) shl 24) or col
            }
        }
        return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888).gpuOnly()
    }
}

/** The weather's view, full screen over the scenery: one still veil, crossfaded (2.5 s) when it changes; gone in fine weather. */
class SkyView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()
    private var cur: Bitmap? = null
    private var prev: Bitmap? = null
    private var fade = 1f
    private var anim: ValueAnimator? = null
    private var shownKey: String? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    override fun hasOverlappingRendering() = false
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = dst.set(0, 0, w, h)

    /** Bring the weather up to date: no change, no work. */
    fun update(animate: Boolean) {
        SkyScene.prepare(context) { s -> show(s, animate) }
    }

    private fun show(s: SkyScene.Scene, animate: Boolean) {
        if (s.key == shownKey) return
        val first = shownKey == null
        shownKey = s.key
        anim?.cancel()
        prev = cur
        cur = s.bitmap
        if (prev == null && cur == null) { visibility = GONE; return }
        visibility = VISIBLE
        if (!animate || first || Fx.reduced) { settle(); return }
        fade = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.real(2500)
            interpolator = Motion.decelerate
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) = settle()
            })
            start()
        }
    }

    private fun settle() {
        prev = null
        fade = 1f
        if (cur == null) visibility = GONE
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        prev?.let { paint.alpha = ((1f - fade) * 255).toInt(); c.drawBitmap(it, null, dst, paint) }
        cur?.let { paint.alpha = (fade * 255).toInt(); c.drawBitmap(it, null, dst, paint) }
        paint.alpha = 255
    }
}

/**
 * The screensaver's frost: the whole background seen through frosted glass (the menus' glass, darkened evenly), so its
 * colours glow softly behind the time and the text on top reads clearly. Worked out once per background.
 */
class FrostVeil @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs), Backdrop.Piece {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = Rect()
    private var cur: Bitmap? = Backdrop.now?.veil
    private var prev: Bitmap? = null
    private var fade = 1f
    private var anim: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun hasOverlappingRendering() = false
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = dst.set(0, 0, w, h)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Backdrop.listen(this)
        backdropChanged(0)
    }

    override fun onDetachedFromWindow() {
        Backdrop.forget(this)
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    /** The time of day moved on: ease over to its colours when the screensaver is showing. */
    override fun backdropChanged(fadeMs: Long) {
        val b = Backdrop.now?.veil
        if (b === cur) return
        anim?.cancel()
        prev = cur
        cur = b
        if (fadeMs <= 0 || Fx.reduced || !isShown || alpha == 0f) { prev = null; fade = 1f; invalidate(); return }
        fade = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.real(fadeMs)
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { prev = null; fade = 1f; invalidate() }
            })
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        paint.alpha = 255
        val p = prev
        val b = cur
        if (b == null || (fade < 1f && p == null)) c.drawColor(PLAIN)
        if (p != null) c.drawBitmap(p, null, dst, paint)
        if (b != null) { paint.alpha = (fade * 255f + 0.5f).toInt(); c.drawBitmap(b, null, dst, paint) }
    }

    private companion object {
        /** Before the background is known: the glass's plain neutral grey. */
        const val PLAIN = 0xF0121316.toInt()
    }
}
