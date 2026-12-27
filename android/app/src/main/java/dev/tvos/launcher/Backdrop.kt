package dev.tvos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * What is behind Home right now, softened for the glass to show through it (see [Glass]). Worked out once per
 * background, off the main thread; every piece of glass on screen then makes itself again and eases over.
 */
object Backdrop {
    /** The picture behind, softened a little ([clear], for the dock, the pills and the clock) and a lot ([frost], under text). */
    class Soft(val key: String, val clear: Pixels, val frost: Pixels, val veil: Bitmap)

    /** Something made of glass: told when what is behind it changed. */
    interface Piece { fun backdropChanged(fadeMs: Long) }

    @Volatile var now: Soft? = null
        private set
    @Volatile private var wanted = ""
    private val main = Handler(Looper.getMainLooper())
    private val pieces: MutableSet<Piece> = Collections.newSetFromMap(WeakHashMap())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "tvos-glass") }

    fun listen(p: Piece) { pieces += p }
    fun forget(p: Piece) { pieces -= p }

    /** Make the glass for background [key] (see [Live.key]) unless it is there; it eases in over [fadeMs]. Main thread. */
    fun prepare(c: Context, key: String, fadeMs: Long = 250) {
        if (wanted == key) return
        wanted = key
        val app = c.applicationContext
        val first = now == null
        work(quick = first) {
            val s = if (wanted == key) soften(app, key, first) else null
            if (s != null) main.post {
                if (wanted == key) {
                    now = s
                    for (p in pieces.toList()) p.backdropChanged(fadeMs)
                }
            }
        }
    }

    /** Run [job] on the glass's own thread: at full pace when something waits for it, otherwise behind everything else. */
    fun work(quick: Boolean, job: () -> Unit) = worker.execute {
        Process.setThreadPriority(if (quick) Process.THREAD_PRIORITY_DEFAULT else Process.THREAD_PRIORITY_BACKGROUND)
        guard(job)
    }

    /** Glass is only decoration: whatever goes wrong with it, Home carries on (with plain glass). */
    fun guard(job: () -> Unit) = try { job() } catch (e: Throwable) { Log.w("TvOs", "glass", e); Unit }

    private fun soften(c: Context, key: String, quick: Boolean): Soft? {
        val pic = Live.decode(c, key, W, H) ?: return null
        // the same crop as on screen: filled, centred
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val k = maxOf(W / pic.width.toFloat(), H / pic.height.toFloat())
        val sw = (W / k).toInt().coerceIn(1, pic.width)
        val sh = (H / k).toInt().coerceIn(1, pic.height)
        val src = Rect((pic.width - sw) / 2, (pic.height - sh) / 2, (pic.width + sw) / 2, (pic.height + sh) / 2)
        Canvas(b).drawBitmap(pic, src, Rect(0, 0, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
        pic.recycle()
        val px = IntArray(W * H)
        b.getPixels(px, 0, W, 0, 0, W, H)
        b.recycle()
        val half = Pixels(W, H, px)
        val frost = Glass.blur(Glass.shrink(half, 4), 2, quick)
        val veil = Bitmap.createBitmap(Glass.veil(frost, W / 2, H / 2), W / 2, H / 2, Bitmap.Config.ARGB_8888).gpuOnly()
        return Soft(key, Glass.blur(half, 3, quick), frost, veil)
    }

    // half of 1080p: blurred, it holds nothing finer
    private const val W = 960
    private const val H = 540
}
