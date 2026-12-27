package dev.tvos.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/**
 * A frame of liquid glass (see [Glass]) over what is behind Home: the dock, its frosted ends, the pills, every menu.
 * The glass is a picture, worked out once for the frame's size and place and then simply drawn, so it costs nothing
 * while the apps move. Panels are squircles (the tile shape), pills are true capsules. Until the background has been
 * softened (a moment after Home first starts) it is plain neutral glass; with effects off, a solid panel.
 */
class GlassFrame @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : FrameLayout(ctx, attrs), Backdrop.Piece {
    private val density = resources.displayMetrics.density

    /** Corner of a panel. A frame shorter than twice this becomes a capsule. */
    var cornerRadius = 22f * density
        set(v) { field = v; rebuild(width, height); refresh(0) }

    /** -1 or 1: this is the left or right frosted end of the glass its parent shows, laid over the apps there. */
    var frostSide = 0
        set(v) { field = v; rebuild(width, height); refresh(0) }

    /** Carries text over whatever is behind (a menu): softer and a little darker, and ready the moment it is laid out. */
    private val forText: Boolean

    private var glass: Bitmap? = null
    private var before: Bitmap? = null
    private var mix = 1f
    private var easing: ValueAnimator? = null
    /** What the glass was last asked for: the background, and the frame's size and place. */
    private var asked = ""
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val fit = RectF()
    private val placeWatch = ViewTreeObserver.OnGlobalLayoutListener { refresh(0) }

    // the plain glass
    private val path = Path()
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    init {
        setWillNotDraw(false)
        val a = ctx.obtainStyledAttributes(attrs, R.styleable.GlassFrame)
        forText = a.getBoolean(R.styleable.GlassFrame_forText, false)
        a.recycle()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Backdrop.listen(this)
        Ready.load(context)
        viewTreeObserver.addOnGlobalLayoutListener(placeWatch)
        refresh(0)
    }

    override fun onDetachedFromWindow() {
        Backdrop.forget(this)
        viewTreeObserver.removeOnGlobalLayoutListener(placeWatch)
        easing?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = rebuild(w, h)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (forText) refresh(0)
    }

    override fun backdropChanged(fadeMs: Long) = refresh(fadeMs)

    /** Make the glass again if the background, the frame's size or its place changed. */
    private fun refresh(fadeMs: Long) {
        val back = Backdrop.now ?: return
        if (Fx.reduced || width == 0 || height == 0 || !isAttachedToWindow) return
        val host = if (frostSide != 0) parent as View else this
        val at = place(host)
        val want = "${back.key} ${at[0]} ${at[1]} ${host.width} ${host.height} $width $cornerRadius"
        if (want == asked) return
        asked = want
        val screen = resources.displayMetrics.widthPixels
        val w = width
        val h = height
        val full = host.width
        val side = frostSide
        val corner = cornerRadius
        fun make(quick: Boolean): Bitmap {
            val from = if (side > 0) full - w else 0
            if (forText) return panel(back, screen, Shape(at[0], at[1], w, h, corner), quick)
            val px = Glass.panel(
                back.clear, screen, at[0], at[1], full, h, corner,
                from = from, to = from + w, melt = side, meltW = w * 0.95f, quick = quick,
            )
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).gpuOnly()
        }
        if (forText) {
            // a menu mustn't wait for its glass: the ones opened before have theirs ready (see [Ready])
            val shape = Shape(at[0], at[1], w, h, corner)
            Backdrop.guard { show(Ready.get(back, shape) ?: make(quick = true).also { Ready.put(back, shape, it) }, 0) }
            Ready.remember(context, shape)
            return
        }
        // the first glass after a start is waited for; later ones stay out of the way
        val first = glass == null
        Backdrop.work(quick = first) {
            val b = make(quick = first)
            post { if (asked == want) show(b, if (first) FIRST_MS else fadeMs) }
        }
    }

    private fun show(b: Bitmap, fadeMs: Long) {
        easing?.cancel()
        before = glass
        glass = b
        if (fadeMs <= 0 || !isShown) { before = null; mix = 1f; invalidate(); return }
        mix = 0f
        easing = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.real(fadeMs)
            addUpdateListener { mix = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { before = null; mix = 1f; invalidate() }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val g = glass
        if (g == null || Fx.reduced) { plain(canvas); return }
        val a = (mix * 255f + 0.5f).toInt()
        val old = before
        if (mix < 1f && old != null) {
            // the two add up exactly in a layer of their own (only while the glass eases over): nothing dims halfway
            val n = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            picture.alpha = 255 - a
            draw(canvas, old)
            picture.alpha = a
            picture.xfermode = add
            draw(canvas, g)
            picture.xfermode = null
            canvas.restoreToCount(n)
            return
        }
        if (mix < 1f) plain(canvas)
        picture.alpha = a
        draw(canvas, g)
    }

    /** The glass, pixel for pixel; stretched for the moment it takes to be made again at a new size. */
    private fun draw(canvas: Canvas, g: Bitmap) {
        if (g.width == width && g.height == height) canvas.drawBitmap(g, 0f, 0f, picture)
        else { fit.set(0f, 0f, width.toFloat(), height.toFloat()); canvas.drawBitmap(g, null, fit, picture) }
    }

    // --- plain neutral glass: before the background is known, and with effects off ------------------------------

    private fun rebuild(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val i = rim.strokeWidth / 2
        val side = frostSide
        // one end of a wider glass: lay the whole glass's shape out around this view (it clips to itself)
        val full = if (side != 0) maxOf(w, (parent as? View)?.width ?: w) else w
        val ox = if (side > 0) (w - full).toFloat() else 0f
        path.reset()
        if (cornerRadius * 2 >= h) path.addRoundRect(RectF(ox + i, i, ox + full - i, h - i), (h - 2 * i) / 2f, (h - 2 * i) / 2f, Path.Direction.CW)
        else Squircle.path(path, ox + i, i, ox + full - i, h - i, cornerRadius)
        if (side != 0) {
            val clear = SOLID and 0x00FFFFFF
            body.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, if (side < 0) SOLID else clear, if (side < 0) clear else SOLID, Shader.TileMode.CLAMP)
            return
        }
        body.shader = null
        body.color = if (Fx.reduced) SOLID else PLAIN
        sheen.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0x2EFFFFFF, 0x0DFFFFFF, 0x12FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(0xB3FFFFFF.toInt(), 0x33FFFFFF, 0x73FFFFFF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        invalidate()
    }

    private fun plain(canvas: Canvas) {
        if (frostSide != 0) {
            if (Fx.reduced) return
            canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawPath(path, body)
            canvas.restore()
            return
        }
        canvas.drawPath(path, body)
        canvas.drawPath(path, sheen)
        canvas.drawPath(path, rim)
    }

    /** Where a menu's glass is on screen, and its size. */
    private data class Shape(val x: Int, val y: Int, val w: Int, val h: Int, val corner: Float)

    /**
     * Finished glass for the menus. They open at the same few sizes and places (the settings panel, the options of an
     * app), so those are remembered and made ahead, in the background: after TV OS starts, and again whenever the
     * background changes. Main thread, except where it says [Backdrop.work].
     */
    private object Ready : Backdrop.Piece {
        private const val MOST = 6
        private val done = LruCache<String, Bitmap>(MOST)
        private val shapes = LinkedHashSet<Shape>()
        private var screen = 0
        private var loaded = false

        private fun key(back: Backdrop.Soft, s: Shape) = "${back.key} $s"
        fun get(back: Backdrop.Soft, s: Shape): Bitmap? = done.get(key(back, s))
        fun put(back: Backdrop.Soft, s: Shape, b: Bitmap) { done.put(key(back, s), b) }

        /** The shapes used before, from the last time TV OS ran. */
        fun load(c: Context) {
            if (loaded) return
            loaded = true
            screen = c.resources.displayMetrics.widthPixels
            for (one in c.getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("menuGlass", "")!!.split(';')) {
                val v = one.split(',').mapNotNull { it.toFloatOrNull() }
                if (v.size == 5) shapes += Shape(v[0].toInt(), v[1].toInt(), v[2].toInt(), v[3].toInt(), v[4])
            }
            Backdrop.listen(this)
        }

        fun remember(c: Context, s: Shape) {
            if (shapes.lastOrNull() == s) return
            val known = shapes.remove(s)
            shapes += s
            while (shapes.size > MOST) shapes.remove(shapes.first())
            if (!known) c.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
                .putString("menuGlass", shapes.joinToString(";") { "${it.x},${it.y},${it.w},${it.h},${it.corner}" }).apply()
        }

        override fun backdropChanged(fadeMs: Long) {
            val back = Backdrop.now ?: return
            if (Fx.reduced) return
            for (s in shapes) if (get(back, s) == null) Backdrop.work(quick = false) {
                if (Backdrop.now === back && get(back, s) == null) put(back, s, panel(back, screen, s, quick = false))
            }
        }
    }

    companion object {
        /** A menu's glass: over the softer picture, a little darker, so text on it reads well. */
        private fun panel(back: Backdrop.Soft, screen: Int, s: Shape, quick: Boolean): Bitmap =
            Bitmap.createBitmap(Glass.panel(back.frost, screen, s.x, s.y, s.w, s.h, s.corner, dim = TEXT_DIM, quick = quick), s.w, s.h, Bitmap.Config.ARGB_8888).gpuOnly()

        /** The glass's own neutral grey, see-through and solid. */
        private const val PLAIN = 0x8A22242C.toInt()
        private const val SOLID = 0xF022242C.toInt()
        /** How much darker the glass is under a menu's text. */
        private const val TEXT_DIM = 0.16f
        private const val FIRST_MS = 250L

        /** Where [v] rests on screen: its own and its parents' places, without any movement under way. */
        fun place(v: View): IntArray {
            var x = 0
            var y = 0
            var at = v
            while (true) {
                x += at.left
                y += at.top
                val p = at.parent as? View ?: break
                x -= p.scrollX
                y -= p.scrollY
                at = p
            }
            return intArrayOf(x, y)
        }
    }
}
