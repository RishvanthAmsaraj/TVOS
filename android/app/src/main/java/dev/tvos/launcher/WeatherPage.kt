package dev.tvos.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import java.text.DateFormatSymbols
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What is on the weather pill's page: now and the next 24 hours; the week; the details. Up and Down turn between them,
 * Left and Right run along the hours. Each is a finished picture ([Sheets], made as soon as new weather comes in), and
 * turning only moves and fades the pictures. (Text drawn while it moves snaps to whole pixels, each line by itself: it was
 * at 60 frames a second and still looked jittery.)
 */
class WeatherPage @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val dp = resources.displayMetrics.density
    private var sheets: Sheets? = null

    /** Which view is shown; between whole numbers while turning. */
    private var page = 0f
    private var pageTo = 0
    private var turning: ValueAnimator? = null
    /** How far the hours have been run along, in columns. */
    private var run = 0f
    private var runTo = 0
    private var running: ValueAnimator? = null

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = RectF()

    init {
        isFocusable = true
        isSoundEffectsEnabled = false
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    }

    fun bind(n: Weather.Now?) {
        sheets = n?.let { Sheets.of(context, it) }
        contentDescription = n?.let { "${Weather.temp(it.tempC)} ${Weather.words(context, it)}" } ?: context.getString(R.string.wx_none)
        invalidate()
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> turn(pageTo + 1)
            KeyEvent.KEYCODE_DPAD_UP -> turn(pageTo - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> run(runTo + STEP)
            KeyEvent.KEYCODE_DPAD_LEFT -> run(runTo - STEP)
            else -> return super.onKeyDown(code, e)
        }
        return true
    }

    private fun turn(to: Int) {
        val t = to.coerceIn(0, PAGES - 1)
        if (t == pageTo || sheets == null) return
        pageTo = t
        Sounds.tick()
        turning?.cancel()
        turning = ease(page, t.toFloat(), 420) { page = it }
    }

    private fun run(to: Int) {
        val hours = sheets?.count ?: return
        if (pageTo != 0) return
        val t = to.coerceIn(0, (hours - SEEN).coerceAtLeast(0))
        if (t == runTo) return
        runTo = t
        Sounds.tick()
        running?.cancel()
        running = ease(run, t.toFloat(), 520) { run = it }
    }

    private fun ease(from: Float, to: Float, ms: Long, set: (Float) -> Unit): ValueAnimator? {
        if (Fx.reduced) { set(to); invalidate(); return null }
        return ValueAnimator.ofFloat(from, to).apply {
            duration = Motion.real(ms)
            interpolator = Motion.emphasized
            addUpdateListener { set(it.animatedValue as Float); this@WeatherPage.invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        turning?.cancel()
        running?.cancel()
        super.onDetachedFromWindow()
    }

    override fun hasOverlappingRendering() = false

    override fun onDraw(c: Canvas) {
        val s = sheets
        if (s == null) {
            dot.color = withAlpha(WHITE, 0.9f)
            dot.textSize = 15f * dp
            dot.textAlign = Paint.Align.CENTER
            c.drawText(context.getString(R.string.wx_none), width / 2f, height / 2f, dot)
            return
        }
        // a short way up or down and a fade, one giving way to the other: nothing has to race across the page
        for (p in 0 until PAGES) {
            val off = p - page
            val k = 1f - abs(off) * 1.7f
            if (k <= 0f) continue
            val y = off * WAY * dp
            if (p == 0) hours(c, s, y, k)
            paint.alpha = (k * 255f).roundToInt()
            c.drawBitmap(if (p == 0) s.now else if (p == 1) s.week else s.details, 0f, y, paint)
        }
        // where you are: three dots at the right edge
        for (p in 0 until PAGES) {
            dot.color = withAlpha(WHITE, 0.28f + 0.62f * (1f - abs(p - page)).coerceIn(0f, 1f))
            c.drawCircle(width - 5 * dp, height / 2f + (p - (PAGES - 1) / 2f) * 10 * dp, 2.1f * dp, dot)
        }
    }

    /** The strip of hours, run along by [run] columns. At the page's edges the columns fade instead of being cut off. */
    private fun hours(c: Canvas, s: Sheets, y: Float, k: Float) {
        val w = s.column
        val first = floor(run).toInt()
        for (i in first..first + SEEN) {
            if (i < 0 || i >= s.count) continue
            val at = i - run
            val e = k * min((at + 1f).coerceIn(0f, 1f), (SEEN - at).coerceIn(0f, 1f))
            if (e <= 0f) continue
            src.set(i * w, 0, (i + 1) * w, s.hours.height)
            dst.set(s.left + at * w, y + s.top, s.left + at * w + w, y + s.top + s.hours.height)
            paint.alpha = (e * 255f).roundToInt()
            c.drawBitmap(s.hours, src, dst, paint)
        }
    }

    /** One forecast as pictures the size of the page; the hours as one long strip of [count] columns, [column] pixels each. */
    class Sheets private constructor(
        private val of: Weather.Now, private val clock24: Boolean,
        val now: Bitmap, val week: Bitmap, val details: Bitmap, val hours: Bitmap, val column: Int, val count: Int, val left: Float, val top: Float,
    ) {
        companion object {
            @Volatile private var last: Sheets? = null

            /** For forecast [n]: ready if they were made before (any thread). */
            fun of(c: Context, n: Weather.Now): Sheets {
                val h24 = DateFormat.is24HourFormat(c)
                last?.takeIf { it.of === n && it.clock24 == h24 }?.let { return it }
                val dp = c.resources.displayMetrics.density
                // the page inside its panel (weather_page.xml: 10dp of padding, 34dp for the title)
                val w = c.resources.getDimensionPixelSize(R.dimen.panel_w) - (20 * dp).roundToInt()
                val h = c.resources.getDimensionPixelSize(R.dimen.panel_h) - (54 * dp).roundToInt()
                val d = Painter(c, w, h, h24)
                fun picture(pw: Int, ph: Int, draw: (Canvas) -> Unit): Bitmap {
                    val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                    draw(Canvas(b))
                    return b.gpuOnly()
                }
                val column = ((w - 2 * PAD * dp) / SEEN).toInt()
                val top = 110 * dp
                return Sheets(
                    n, h24, picture(w, h) { d.now(it, n) }, picture(w, h) { d.week(it, n) }, picture(w, h) { d.details(it, n) },
                    picture(column * n.hours.size.coerceAtLeast(1), (96 * dp).toInt()) { d.hours(it, n, column, top) },
                    column, n.hours.size, (w - column * SEEN) / 2f, top,
                ).also { last = it }
            }
        }
    }

    /** Draws the pictures. */
    private class Painter(private val context: Context, private val width: Int, private val height: Int, private val clock24: Boolean) {
        private val dp = context.resources.displayMetrics.density
        private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
        private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val icons = HashMap<Int, Drawable>()
        private val weekdays = DateFormatSymbols.getInstance().shortWeekdays

        fun now(c: Canvas, n: Weather.Now) {
            val x = PAD * dp
            icon(c, Weather.icon(n), x + 25 * dp, 42 * dp, 50 * dp)
            val big = Weather.temp(n.tempC)
            text(c, big, x + 60 * dp, 59 * dp, 48f, light, 1f, Paint.Align.LEFT)
            val tx = x + 60 * dp + measure(big, 48f, light) + 16 * dp
            text(c, Weather.words(context, n), tx, 28 * dp, 16.5f, medium, 1f, Paint.Align.LEFT)
            text(c, context.getString(R.string.wx_feels, Weather.temp(n.feelsC)), tx, 46 * dp, 13f, regular, 0.78f, Paint.Align.LEFT)
            n.days.firstOrNull()?.let {
                text(c, context.getString(R.string.wx_high_low, Weather.temp(it.hiC), Weather.temp(it.loC)), tx, 63 * dp, 13f, regular, 0.78f, Paint.Align.LEFT)
            }
            header(c, R.string.wx_hours, 99 * dp)
        }

        /** The strip: its top is [top] down the page. */
        fun hours(c: Canvas, n: Weather.Now, column: Int, top: Float) {
            for ((i, h) in n.hours.withIndex()) {
                val cx = (i + 0.5f) * column
                text(c, if (i == 0) context.getString(R.string.wx_now) else hour(h.hour), cx, 126 * dp - top, 11.5f, medium, 0.72f, Paint.Align.CENTER)
                icon(c, Weather.icon(h.code, h.day), cx, 149 * dp - top, 25 * dp)
                text(c, Weather.temp(h.tempC), cx + 2 * dp, 183 * dp - top, 15f, medium, 1f, Paint.Align.CENTER)
                if (h.rain >= 10) text(c, "${h.rain.roundToInt()}%", cx, 201 * dp - top, 11f, regular, 0.72f, Paint.Align.CENTER)
            }
        }

        fun week(c: Canvas, n: Weather.Now) {
            header(c, R.string.wx_week, 14 * dp)
            val lo = n.days.minOfOrNull { if (it.loC.isNaN()) 99.0 else it.loC } ?: return
            val hi = n.days.maxOf { if (it.hiC.isNaN()) -99.0 else it.hiC }
            val span = (hi - lo).coerceAtLeast(1.0)
            val x = PAD * dp
            val right = width - x - 8 * dp
            val from = x + 158 * dp
            val to = right - 44 * dp
            for ((i, d) in n.days.withIndex()) {
                val y = (39 + i * ROW) * dp
                text(c, if (i == 0) context.getString(R.string.wx_today) else weekdays[d.weekday], x, y + 5 * dp, 14.5f, medium, 1f, Paint.Align.LEFT)
                icon(c, Weather.icon(d.code, true), x + 70 * dp, y, 21 * dp)
                if (d.rain >= 10) text(c, "${d.rain.roundToInt()}%", x + 90 * dp, y + 4.5f * dp, 11.5f, regular, 0.72f, Paint.Align.LEFT)
                text(c, Weather.temp(d.loC), from - 12 * dp, y + 5 * dp, 14.5f, regular, 0.72f, Paint.Align.RIGHT)
                text(c, Weather.temp(d.hiC), right, y + 5 * dp, 14.5f, medium, 1f, Paint.Align.RIGHT)
                // the day's range against the week's
                bar.shader = null
                bar.color = withAlpha(WHITE, 0.16f)
                c.drawRoundRect(from, y - 2 * dp, to, y + 2 * dp, 2 * dp, 2 * dp, bar)
                if (!d.loC.isNaN() && !d.hiC.isNaN()) {
                    val a = from + (to - from) * ((d.loC - lo) / span).toFloat()
                    val b = maxOf(from + (to - from) * ((d.hiC - lo) / span).toFloat(), a + 4 * dp)
                    bar.color = WHITE // (a paint's own alpha thins its shader too)
                    bar.shader = LinearGradient(a, 0f, b, 0f, withAlpha(WHITE, 0.45f), withAlpha(WHITE, 0.92f), Shader.TileMode.CLAMP)
                    c.drawRoundRect(a, y - 2 * dp, b, y + 2 * dp, 2 * dp, 2 * dp, bar)
                    bar.shader = null
                    if (i == 0) {
                        val t = from + (to - from) * ((n.tempC - lo) / span).toFloat().coerceIn(0f, 1f)
                        bar.color = withAlpha(DARK, 0.9f)
                        c.drawCircle(t, y, 5 * dp, bar)
                        bar.color = WHITE
                        c.drawCircle(t, y, 3.4f * dp, bar)
                    }
                }
            }
        }

        fun details(c: Canvas, n: Weather.Now) {
            header(c, R.string.wx_details, 14 * dp)
            val f = Weather.fahrenheit
            val today = n.days.firstOrNull()
            fun num(v: Double, unit: String) = if (v.isNaN()) "–" else "${v.roundToInt()} $unit"
            val speed = if (f) 0.621371 else 1.0
            val unit = if (f) "mph" else "km/h"
            val cells = listOf(
                R.string.wx_wind to if (n.wind.isNaN()) "–" else "${(n.wind * speed).roundToInt()} $unit ${compass(n.windFrom)}".trim(),
                R.string.wx_gusts to num(n.gust * speed, unit),
                R.string.wx_humidity to if (n.humidity.isNaN()) "–" else "${n.humidity.roundToInt()}%",
                R.string.wx_dew to Weather.temp(n.dewC),
                R.string.wx_chance to if (today == null || today.rain.isNaN()) "–" else "${today.rain.roundToInt()}%",
                R.string.wx_uv to uv(today?.uv ?: Double.NaN),
                R.string.wx_sunrise to time(today?.sunrise ?: -1),
                R.string.wx_sunset to time(today?.sunset ?: -1),
                R.string.wx_visibility to num(n.visibilityM / if (f) 1609.344 else 1000.0, if (f) "mi" else "km"),
                R.string.wx_pressure to if (n.pressure.isNaN()) "–" else if (f) "%.2f in".format(n.pressure * 0.02953) else num(n.pressure, "hPa"),
            )
            val x = PAD * dp
            val col = (width - 2 * x) / 2f
            for ((i, cell) in cells.withIndex()) {
                val cx = x + (i % 2) * col
                val y = (31 + (i / 2) * CELL) * dp
                text(c, context.getString(cell.first), cx, y + 11 * dp, 11.5f, regular, 0.7f, Paint.Align.LEFT)
                text(c, cell.second, cx, y + 28 * dp, 15.5f, medium, 1f, Paint.Align.LEFT)
            }
        }

        private fun header(c: Canvas, label: Int, y: Float) {
            ink.letterSpacing = 0.16f
            text(c, context.getString(label).uppercase(), PAD * dp, y, 10.5f, medium, 0.6f, Paint.Align.LEFT)
            ink.letterSpacing = 0f
        }

        private fun text(c: Canvas, s: String, x: Float, y: Float, sp: Float, face: Typeface, alpha: Float, align: Paint.Align) {
            ink.typeface = face
            ink.textSize = sp * dp
            ink.textAlign = align
            ink.color = withAlpha(WHITE, alpha)
            c.drawText(s, x, y, ink)
        }

        private fun measure(s: String, sp: Float, face: Typeface): Float {
            ink.typeface = face
            ink.textSize = sp * dp
            return ink.measureText(s)
        }

        private fun icon(c: Canvas, id: Int, cx: Float, cy: Float, size: Float) {
            val d = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }
            d.setBounds((cx - size / 2).roundToInt(), (cy - size / 2).roundToInt(), (cx + size / 2).roundToInt(), (cy + size / 2).roundToInt())
            d.draw(c)
        }

        private fun hour(h: Int) = if (clock24) "%02d".format(h) else "${(h + 11) % 12 + 1} ${if (h < 12) "AM" else "PM"}"

        private fun time(minutes: Int): String {
            if (minutes < 0) return "–"
            val h = minutes / 60
            val m = minutes % 60
            return if (clock24) "%02d:%02d".format(h, m) else "%d:%02d %s".format((h + 11) % 12 + 1, m, if (h < 12) "AM" else "PM")
        }

        private fun compass(deg: Double) = if (deg.isNaN()) "" else listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((deg / 45.0).roundToInt() % 8 + 8) % 8]

        private fun uv(v: Double) = if (v.isNaN()) "–" else "${v.roundToInt()} " + context.getString(
            when { v < 2.5 -> R.string.wx_uv_low; v < 5.5 -> R.string.wx_uv_moderate; v < 7.5 -> R.string.wx_uv_high; else -> R.string.wx_uv_very_high },
        )
    }

    private companion object {
        const val PAGES = 3
        /** How far apart the views are while one gives way to the next (dp). */
        const val WAY = 46f
        /** Hours in view at once, and how many a press runs along. */
        const val SEEN = 7
        const val STEP = 4
        /** Room at the sides (dp): the text starts where a menu's rows start theirs. */
        const val PAD = 14f
        /** The week's rows and the details' cells, in dp. */
        const val ROW = 26.5f
        const val CELL = 36.5f
        const val WHITE = 0xFFFFFFFF.toInt()
        const val DARK = 0xFF22242C.toInt()
    }
}
