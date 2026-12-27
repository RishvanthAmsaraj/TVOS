package dev.tvos.launcher

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** A picture as plain ARGB pixels. */
class Pixels(val w: Int, val h: Int, val px: IntArray)

/**
 * Liquid glass, the one material all of TV OS is made of: the dock, its frosted ends, the pills, every menu and the
 * clock's digits. What lies behind shows through softly; near an edge the glass curves and bends it inwards, as a
 * thick pane does; a neutral grey tint (no colour of its own), a sheen from the top left, and a thin rim that
 * catches the light on the side facing it. The recipe follows Couch TV OS's liquid dock (its tint, its 26 px bend).
 *
 * The picture behind Home doesn't move, so each piece is worked out once, per pixel, and is then an ordinary
 * bitmap: the graphics chip never blurs or bends anything while the apps glide over it. Plain Kotlin with nothing of
 * Android in it, so it can be run and looked at on a PC. Sizes below are for a screen 1920 pixels wide.
 */
object Glass {
    // the tint: a neutral, very slightly cool grey, a quarter of what is seen
    private const val TINT_R = 34f / 255f
    private const val TINT_G = 36f / 255f
    private const val TINT_B = 44f / 255f
    private const val TINT = 0.24f
    /** Colours behind the glass come through a little richer, as through real glass. */
    private const val RICH = 1.35f
    /** How far in from an edge the glass curves, and how far the curve bends what is behind it. */
    private const val BAND = 26f
    private const val DEPTH = 34f
    /** Where the light comes from: the top left. */
    private const val LIGHT_X = -0.55f
    private const val LIGHT_Y = -0.83f
    /** Panels are squircles, the shape of the app tiles (see [Squircle]): its reach along the edge and exponent. */
    private const val REACH = 1.52866f
    private const val SQUIRCLE = 3.28f

    /**
     * A panel of glass whose top-left corner is at ([x], [y]) on a [screenW]-wide screen, over [back] (the whole
     * screen's picture, already softened, at any size). A [corner] of half its height or more makes a capsule. [dim]
     * darkens it a little for panels carrying a lot of text. Only columns [from] to [to] are worked out. [melt]: this
     * is a frosted end laid over the dock's apps: solid at the panel's outer edge (left: -1, right: 1) and gone
     * [meltW] further in, so the apps sink into the glass. [quick] uses every core (something is waiting for it);
     * otherwise it stays on the calling thread, out of the way of what is moving. Straight (not premultiplied) ARGB.
     */
    fun panel(
        back: Pixels, screenW: Int, x: Int, y: Int, w: Int, h: Int, corner: Float, dim: Float = 0f,
        from: Int = 0, to: Int = w, melt: Int = 0, meltW: Float = 0f, quick: Boolean = true,
    ): IntArray {
        val u = screenW / 1920f
        val cw = to - from
        val out = IntArray(cw * h)
        val hw = w / 2f
        val hh = h / 2f
        val capsule = corner * 2 >= min(w, h)
        val r = if (capsule) min(hw, hh) else min(corner * REACH, min(hw, hh))
        // small pieces (the pills) curve over a narrower band, so their middle stays calm
        val band = min(BAND * u, min(hw, hh) * 0.45f)
        val depth = DEPTH * u * (band / (BAND * u))
        val sheenLen = w * 0.34f + h * 0.94f
        val keep = 1f - dim
        val melting = melt != 0
        // columns whose rows' middle is flat glass: past the curve at the sides, and past the corners in their rows
        val inBand = band.toInt() + 1
        val inCorner = r.toInt() + 1
        rows(h, quick) { j, scratch ->
            val c = scratch.c
            val yy = j + 0.5f
            val dy = yy - hh
            val qy = abs(dy) - hh + r
            var seed = (j + 1) * 0x2545F491
            var o = j * cw
            var a0 = to
            var a1 = to
            if (yy > band && h - yy > band) {
                val side = if (qy > 0f) inCorner else inBand
                a0 = max(from, side)
                a1 = min(to, w - side)
                if (a1 <= a0) { a0 = to; a1 = to }
            }
            var i = from
            while (i < to) {
                if (i == a0) {
                    seed = flat(back, screenW, x, y + yy, a0, a1, yy, w, sheenLen, keep, melt, meltW, out, o, scratch, seed)
                    o += a1 - a0
                    i = a1
                    continue
                }
                val xx = i + 0.5f
                i++
                val dx = xx - hw
                val qx = abs(dx) - hw + r
                // how far inside the edge, and which way the nearest edge faces
                val d: Float
                var nx = 0f
                var ny = 0f
                if (qx > 0f && qy > 0f) {
                    val ax = qx / r
                    val ay = qy / r
                    if (capsule) {
                        val len = sqrt(ax * ax + ay * ay)
                        d = r * (1f - len)
                        if (len > 1e-4f) { nx = ax / len; ny = ay / len }
                    } else {
                        val px = ax.pow(SQUIRCLE - 1f)
                        val py = ay.pow(SQUIRCLE - 1f)
                        val s = px * ax + py * ay
                        val g = sqrt(px * px + py * py)
                        if (g > 1e-6f) {
                            val len = s.pow(1f / SQUIRCLE)
                            // the distance: how far off the edge's value it is, over how fast that value changes
                            d = r * (1f - len) / (g * len / s)
                            nx = px / g
                            ny = py / g
                        } else {
                            d = r
                        }
                    }
                    if (dx < 0f) nx = -nx
                    if (dy < 0f) ny = -ny
                } else if (qx > qy) {
                    d = r - qx
                    nx = if (dx < 0f) -1f else 1f
                } else {
                    d = r - qy
                    ny = if (dy < 0f) -1f else 1f
                }
                if (d <= -0.5f) { out[o++] = 0; continue }

                if (d < band) {
                    val k = (1f - max(d, 0f) / band).let { it * it } * depth
                    sample(back, screenW, x + xx - nx * k, y + yy - ny * k, c)
                } else {
                    sample(back, screenW, x + xx, y + yy, c)
                }
                tint(c, RICH, 1f, TINT)
                // the sheen, then the rim and a soft glow just inside it
                val s = (xx * 0.34f + yy * 0.94f) / sheenLen
                val sheen = sheen(s)
                val e = d / u
                var shine = 0f
                if (e < 40f) {
                    val f = nx * LIGHT_X + ny * LIGHT_Y
                    if (e < 2.4f) shine = rim(e, 1.0f, 1.25f, 0.20f, 0.62f, f, 2.2f, 0.62f)
                    shine += exp(-max(e, 0f) / 7f) * (0.05f + 0.10f * max(f, 0f))
                }
                val white = 1f - (1f - sheen) * (1f - min(shine, 1f))
                for (n in 0..2) { val v = c[n] * keep; c[n] = v + (1f - v) * white }
                var a = min(d + 0.5f, 1f)
                if (melting) a *= 0.98f * (1f - smooth(0f, meltW, if (melt < 0) xx else w - xx))
                seed = noise(seed)
                out[o++] = argb(a, c, seed)
            }
        }
        return out
    }

    /** A panel's flat middle, columns [a0] to [a1] of one row: the picture behind, tinted once per pixel of it, and the sheen. */
    private fun flat(
        back: Pixels, screenW: Int, x: Int, sy: Float, a0: Int, a1: Int, yy: Float, w: Int, sheenLen: Float, keep: Float,
        melt: Int, meltW: Float, out: IntArray, at: Int, scratch: Scratch, seed0: Int,
    ): Int {
        val k = back.w.toFloat() / screenW
        val fy = (sy * k - 0.5f).coerceIn(0f, back.h - 1.001f)
        val iy = fy.toInt()
        val ty = fy - iy
        fun fx(i: Int) = ((x + i + 0.5f) * k - 0.5f).coerceIn(0f, back.w - 1.001f)
        val t0 = fx(a0).toInt()
        val t1 = fx(a1 - 1).toInt() + 1
        val line = scratch.line((t1 - t0 + 1) * 3)
        val c = scratch.c
        var n = 0
        for (t in t0..t1) {
            val p = back.px[iy * back.w + t]
            val q = back.px[(iy + 1) * back.w + t]
            c[0] = ((p ushr 16 and 255) * (1f - ty) + (q ushr 16 and 255) * ty) / 255f
            c[1] = ((p ushr 8 and 255) * (1f - ty) + (q ushr 8 and 255) * ty) / 255f
            c[2] = ((p and 255) * (1f - ty) + (q and 255) * ty) / 255f
            tint(c, RICH, 1f, TINT)
            line[n++] = c[0] * keep
            line[n++] = c[1] * keep
            line[n++] = c[2] * keep
        }
        var seed = seed0
        var o = at
        for (i in a0 until a1) {
            val f = fx(i)
            val t = f.toInt()
            val b = f - t
            val m = (t - t0) * 3
            val xx = i + 0.5f
            val white = sheen((xx * 0.34f + yy * 0.94f) / sheenLen)
            val dark = 1f - white
            seed = noise(seed)
            val hair = (seed and 0xFF) / 255f
            val r = ((line[m] + (line[m + 3] - line[m]) * b) * dark + white) * 255f + hair
            val g = ((line[m + 1] + (line[m + 4] - line[m + 1]) * b) * dark + white) * 255f + hair
            val u = ((line[m + 2] + (line[m + 5] - line[m + 2]) * b) * dark + white) * 255f + hair
            var alpha = 255
            if (melt != 0) alpha = (0.98f * (1f - smooth(0f, meltW, if (melt < 0) xx else w - xx)) * 255f + 0.5f).toInt()
            out[o++] = (alpha shl 24) or (min(r.toInt(), 255) shl 16) or (min(g.toInt(), 255) shl 8) or min(u.toInt(), 255)
        }
        return seed
    }

    /** The light lying on the glass from the top left, [s] of the way across it. */
    private fun sheen(s: Float) = if (s < 0.42f) 0.17f - (0.17f - 0.035f) * (s / 0.42f) else 0.035f + 0.04f * ((s - 0.42f) / 0.58f)

    /** The clock's glyphs, laid out by [clock] (assets/scene/digits.png, made by tools/scenery/build_assets.py). */
    class Digits(val sheet: Pixels)

    /** A finished piece: its pixels, and where its top-left corner is from where the text was asked for. */
    class Piece(val w: Int, val h: Int, val px: IntArray)

    /** Room around the clock's digits for their shadow. */
    const val CLOCK_MARGIN = 40
    /** The height of the digits in the sheet. */
    const val DIGIT_H = 360
    private const val CELL_PAD = 4
    private val STARTS = intArrayOf(0, 176, 352, 528, 704, 880, 1056, 1232, 1408, 1584, 1760, 1872)
    private const val DIGIT_W = 167.88f
    private const val COLON_W = 103.12f

    /** How wide [text] (digits and colons) is at digit height [height], without the margin. */
    fun clockWidth(text: String, height: Float) = text.fold(0f) { a, ch -> a + if (ch == ':') COLON_W else DIGIT_W } * height / DIGIT_H

    /**
     * [text] (digits and colons) as liquid glass, its digits [height] tall, centred on [cx] with their tops at [top] on
     * a [screenW]-wide screen. The strokes are glass tubes: they bend what is behind them on both sides. With a
     * soft shadow, in a margin of [CLOCK_MARGIN] (at the text's scale) all round. Straight ARGB.
     */
    fun clock(back: Pixels, screenW: Int, digits: Digits, text: String, cx: Float, top: Float, height: Float, quick: Boolean = true): Piece {
        // this clock's size against the sheet's
        val z = (height / DIGIT_H).let { if (abs(it - 1f) < 0.004f) 1f else it }
        val m = (CLOCK_MARGIN * z).toInt()
        val tw = clockWidth(text, height)
        val w = (tw + 0.999f).toInt() + 2 * m
        val h = (height + 0.999f).toInt() + 2 * m
        val x0 = cx - w / 2f
        val y0 = top - m
        val cover = FloatArray(w * h)
        val glyph = IntArray(w * h)
        var pen = m + (w - 2 * m - tw) / 2f
        for (ch in text) {
            val g = if (ch == ':') 10 else ch - '0'
            val adv = (if (ch == ':') COLON_W else DIGIT_W) * z
            // at the sheet's own size a digit starts on a whole pixel, and stays exactly as sharp as it was drawn
            val left = if (z == 1f) (pen + 0.5f).toInt().toFloat() else pen
            stamp(digits.sheet, STARTS[g], STARTS[g + 1] - STARTS[g], left - CELL_PAD * z, m - CELL_PAD * z, z, w, h, glyph, cover)
            pen += adv
        }
        val shadow = shadow(cover, w, h, (7 * z).toInt(), max(1, (12 * z).toInt()), quick)
        val out = IntArray(w * h)
        val sheenLen = (w - 2 * m) * 0.34f + (h - 2 * m) * 0.94f
        rows(h, quick) { j, scratch ->
            val c = scratch.c
            var seed = (j + 1) * 0x2545F491
            for (i in 0 until w) {
                val o = j * w + i
                val a = cover[o]
                val sh = shadow[o] * 0.30f
                if (a <= 0.002f) {
                    out[o] = if (sh < 0.002f) 0 else (sh * 255f + 0.5f).toInt() shl 24
                    continue
                }
                val p = glyph[o]
                val nx = ((p ushr 16 and 255) - 128) / 127f
                val ny = ((p ushr 8 and 255) - 128) / 127f
                val d = (p and 255) / 8f               // inside the edge, in the sheet's pixels
                val k = (1f - d / HALF).coerceIn(0f, 1f).pow(1.6f) * 30f * z
                sample(back, screenW, x0 + i + 0.5f - nx * k, y0 + j + 0.5f - ny * k, c)
                tint(c, 1.3f, 1.16f, 0f)
                val f = nx * LIGHT_X + ny * LIGHT_Y
                val s = ((i - m) * 0.34f + (j - m) * 0.94f) / sheenLen
                val sheen = when {
                    s < 0.5f -> 0.42f - 0.32f * max(s, 0f) / 0.5f
                    s < 0.75f -> 0.10f - 0.02f * (s - 0.5f) / 0.25f
                    else -> 0.08f + 0.12f * min((s - 0.75f) / 0.25f, 1f)
                }
                val shine = min(1f, rim(d, 1.2f, 1.5f, 0.28f, 0.66f, f, 1.8f, 0.75f) + exp(-d / 4f) * (0.06f + 0.16f * max(f, 0f)))
                // a little milk in the glass, so the time reads from across the room
                val white = 1f - (1f - 0.20f) * (1f - sheen) * (1f - shine)
                val shade = 1f - 0.16f * exp(-((d - 5f) / 3f).let { it * it }) * max(-f, 0f)
                // over its own shadow, which shows only where the glass isn't solid
                val all = a + sh * (1f - a)
                for (n in 0..2) c[n] = (c[n] + (1f - c[n]) * white) * shade * a / all
                seed = noise(seed)
                out[o] = argb(all, c, seed)
            }
        }
        return Piece(w, h, out)
    }

    /** About half the width of the digits' strokes: where the glass tube is flat again. */
    private const val HALF = 20f

    /** One glyph from the sheet into the clock's planes at ([left], [top]), at [z] times its size. */
    private fun stamp(s: Pixels, sx: Int, sw: Int, left: Float, top: Float, z: Float, w: Int, h: Int, glyph: IntArray, cover: FloatArray) {
        if (z == 1f && left >= 0f && top >= 0f && left == left.toInt().toFloat() && top == top.toInt().toFloat()) {
            val x = left.toInt()
            val y = top.toInt()
            for (j in 0 until min(s.h, h - y)) for (i in 0 until min(sw, w - x)) {
                val p = s.px[j * s.w + sx + i]
                val a = (p ushr 24) / 255f
                val o = (y + j) * w + x + i
                if (a > cover[o]) { cover[o] = a; glyph[o] = p and 0xFFFFFF }
            }
            return
        }
        val x1 = min(w, (left + sw * z).toInt() + 1)
        val y1 = min(h, (top + s.h * z).toInt() + 1)
        for (j in max(0, top.toInt()) until y1) {
            for (i in max(0, left.toInt()) until x1) {
                val fx = (i + 0.5f - left) / z - 0.5f
                val fy = (j + 0.5f - top) / z - 0.5f
                if (fx <= -1f || fy <= -1f || fx >= sw || fy >= s.h) continue
                val ix = kotlin.math.floor(fx + 0.0001f).toInt()
                val iy = kotlin.math.floor(fy + 0.0001f).toInt()
                val tx = (fx - ix).coerceIn(0f, 1f)
                val ty = (fy - iy).coerceIn(0f, 1f)
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (n in 0..3) {
                    val u = ix + (n and 1)
                    val v = iy + (n shr 1)
                    if (u < 0 || v < 0 || u >= sw || v >= s.h) continue
                    val p = s.px[v * s.w + sx + u]
                    val pa = (p ushr 24) / 255f * (if (n and 1 == 0) 1f - tx else tx) * (if (n shr 1 == 0) 1f - ty else ty)
                    a += pa
                    r += (p ushr 16 and 255) * pa
                    g += (p ushr 8 and 255) * pa
                    b += (p and 255) * pa
                }
                val o = j * w + i
                if (a <= cover[o]) continue
                cover[o] = min(a, 1f)
                glyph[o] = ((r / a + 0.5f).toInt() shl 16) or ((g / a + 0.5f).toInt() shl 8) or (b / a + 0.5f).toInt()
            }
        }
    }

    /** The digits' shadow: their shape, [down] pixels lower and blurred. */
    private fun shadow(cover: FloatArray, w: Int, h: Int, down: Int, radius: Int, quick: Boolean): FloatArray {
        var a = FloatArray(w * h)
        System.arraycopy(cover, 0, a, down * w, (h - down) * w)
        var b = FloatArray(w * h)
        repeat(3) {
            boxAcross(a, b, w, h, radius, quick)
            boxDown(b, a, w, h, radius, quick)
        }
        return a
    }

    // --- softening what is behind the glass -----------------------------------------------------------------

    /** [p] blurred: three box blurs of [radius], close to a gaussian of about 1.1 times the radius. */
    fun blur(p: Pixels, radius: Int, quick: Boolean = true): Pixels {
        val n = p.w * p.h
        val out = IntArray(n) { 0xFF shl 24 }
        for (shift in intArrayOf(16, 8, 0)) {
            var a = FloatArray(n) { (p.px[it] ushr shift and 255).toFloat() }
            var b = FloatArray(n)
            repeat(3) {
                boxAcross(a, b, p.w, p.h, radius, quick)
                boxDown(b, a, p.w, p.h, radius, quick)
            }
            for (i in 0 until n) out[i] = out[i] or ((a[i] + 0.5f).toInt().coerceIn(0, 255) shl shift)
        }
        return Pixels(p.w, p.h, out)
    }

    /** [p] at a [by]th of its size, each pixel the average of the ones it stands for. */
    fun shrink(p: Pixels, by: Int): Pixels {
        val w = p.w / by
        val h = p.h / by
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for (j in 0 until by) for (i in 0 until by) {
                val c = p.px[(y * by + j) * p.w + x * by + i]
                r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255
            }
            val n = by * by
            out[y * w + x] = (0xFF shl 24) or ((r + n / 2) / n shl 16) or ((g + n / 2) / n shl 8) or ((b + n / 2) / n)
        }
        return Pixels(w, h, out)
    }

    private fun boxAcross(a: FloatArray, b: FloatArray, w: Int, h: Int, r: Int, quick: Boolean) {
        val k = 1f / (2 * r + 1)
        rows(h, quick) { y, _ ->
            val o = y * w
            var sum = a[o] * (r + 1)
            for (i in 1..r) sum += a[o + min(i, w - 1)]
            for (x in 0 until w) {
                b[o + x] = sum * k
                sum += a[o + min(x + r + 1, w - 1)] - a[o + max(x - r, 0)]
            }
        }
    }

    private fun boxDown(a: FloatArray, b: FloatArray, w: Int, h: Int, r: Int, quick: Boolean) {
        val k = 1f / (2 * r + 1)
        // in blocks of columns, side by side in memory
        val blocks = (w + 63) / 64
        rows(blocks, quick, 1) { n, _ ->
            val x0 = n * 64
            val bw = min(64, w - x0)
            val sum = FloatArray(bw) { a[x0 + it] * (r + 1) }
            for (i in 1..r) { val o = min(i, h - 1) * w + x0; for (x in 0 until bw) sum[x] += a[o + x] }
            for (y in 0 until h) {
                val o = y * w + x0
                val add = min(y + r + 1, h - 1) * w + x0
                val sub = max(y - r, 0) * w + x0
                for (x in 0 until bw) {
                    b[o + x] = sum[x] * k
                    sum[x] += a[add + x] - a[sub + x]
                }
            }
        }
    }

    /**
     * The screensaver's veil, [w] x [h]: the whole picture behind frosted glass, darkened evenly so the text on it
     * reads clearly, a touch lighter through the middle. [back] is the picture, already softened. Opaque ARGB.
     */
    fun veil(back: Pixels, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        rows(h, false) { j, scratch ->
            val c = scratch.c
            var seed = (j + 1) * 0x2545F491
            val v = (j + 0.5f) / h
            for (i in 0 until w) {
                val u = (i + 0.5f) / w
                sample(back, w, i + 0.5f, j + 0.5f, c)
                tint(c, 1.2f, 1f, TINT)
                val edge = (u - 0.5f) * (u - 0.5f) + (v - 0.48f) * (v - 0.48f)
                val keep = 0.62f - 0.24f * edge
                for (n in 0..2) c[n] = c[n] * keep + 0.02f
                seed = noise(seed)
                out[j * w + i] = argb(1f, c, seed)
            }
        }
        return out
    }

    // --- small parts -------------------------------------------------------------------------------------------

    /** The colour of [p] (which covers the screen) at screen position ([x], [y]), into [c]. */
    private fun sample(p: Pixels, screenW: Int, x: Float, y: Float, c: FloatArray) {
        val k = p.w.toFloat() / screenW
        var fx = x * k - 0.5f
        var fy = y * k - 0.5f
        if (fx < 0f) fx = 0f else if (fx > p.w - 1.001f) fx = p.w - 1.001f
        if (fy < 0f) fy = 0f else if (fy > p.h - 1.001f) fy = p.h - 1.001f
        val ix = fx.toInt()
        val iy = fy.toInt()
        val tx = fx - ix
        val ty = fy - iy
        val o = iy * p.w + ix
        val p0 = p.px[o]
        val p1 = p.px[o + 1]
        val p2 = p.px[o + p.w]
        val p3 = p.px[o + p.w + 1]
        val k0 = (1f - tx) * (1f - ty) / 255f
        val k1 = tx * (1f - ty) / 255f
        val k2 = (1f - tx) * ty / 255f
        val k3 = tx * ty / 255f
        c[0] = (p0 ushr 16 and 255) * k0 + (p1 ushr 16 and 255) * k1 + (p2 ushr 16 and 255) * k2 + (p3 ushr 16 and 255) * k3
        c[1] = (p0 ushr 8 and 255) * k0 + (p1 ushr 8 and 255) * k1 + (p2 ushr 8 and 255) * k2 + (p3 ushr 8 and 255) * k3
        c[2] = (p0 and 255) * k0 + (p1 and 255) * k1 + (p2 and 255) * k2 + (p3 and 255) * k3
    }

    /** Richer ([rich]) and brighter ([bright]) colour, then the glass's own neutral grey mixed in ([amount]). */
    private fun tint(c: FloatArray, rich: Float, bright: Float, amount: Float) {
        val l = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
        val keep = 1f - amount
        c[0] = ((l + (c[0] - l) * rich) * bright).coerceIn(0f, 1f) * keep + TINT_R * amount
        c[1] = ((l + (c[1] - l) * rich) * bright).coerceIn(0f, 1f) * keep + TINT_G * amount
        c[2] = ((l + (c[2] - l) * rich) * bright).coerceIn(0f, 1f) * keep + TINT_B * amount
    }

    /** The bright line along the edge, [at] pixels in: strongest facing the light ([f] 1), next strongest opposite. */
    private fun rim(d: Float, at: Float, width: Float, base: Float, gain: Float, f: Float, power: Float, far: Float): Float {
        val line = 1f - abs(d - at) / width
        if (line <= 0f) return 0f
        return line * (base + gain * abs(f).pow(power) * if (f > 0f) 1f else far)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun noise(s: Int): Int {
        var v = s
        v = v xor (v shl 13); v = v xor (v ushr 17); v = v xor (v shl 5)
        return v
    }

    /** Pack, with a hair of noise in the colour so slow gradients never show steps. */
    private fun argb(a: Float, c: FloatArray, seed: Int): Int {
        val n = (seed and 0xFF) / 255f
        val r = (c[0] * 255f + n).toInt().coerceIn(0, 255)
        val g = (c[1] * 255f + n).toInt().coerceIn(0, 255)
        val b = (c[2] * 255f + n).toInt().coerceIn(0, 255)
        return ((a * 255f + 0.5f).toInt().coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b
    }

    // --- all the processor's cores ----------------------------------------------------------------------------

    /** One core's working space: a colour, and a row of the picture behind. */
    private class Scratch {
        val c = FloatArray(3)
        private var row = FloatArray(0)
        fun line(n: Int): FloatArray { if (row.size < n) row = FloatArray(n + 64); return row }
    }

    private val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    private val pool = Executors.newFixedThreadPool(max(1, cores - 1)) { r -> Thread(r, "tvos-glass-rows").apply { isDaemon = true } }

    /**
     * [body] for each of [h] rows, [run] at a time. [quick]: shared out between the cores (the calling thread works
     * too); otherwise on the calling thread alone.
     */
    private fun rows(h: Int, quick: Boolean, run: Int = 8, body: (Int, Scratch) -> Unit) {
        val next = AtomicInteger(0)
        fun work() {
            val s = Scratch()
            while (true) {
                val a = next.getAndAdd(run)
                if (a >= h) return
                for (j in a until min(h, a + run)) body(j, s)
            }
        }
        val helpers = if (!quick || h <= run) 0 else cores - 1
        val done = CountDownLatch(helpers)
        repeat(helpers) { pool.execute { try { work() } finally { done.countDown() } } }
        work()
        done.await()
    }
}
