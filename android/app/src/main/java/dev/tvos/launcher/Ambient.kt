package dev.tvos.launcher

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/** Shared timing for the screensaver's slow drift, from the wall clock, so every view of it agrees. */
object AmbientClock {
    /** The centre's drift: a slow ellipse, a full turn every six minutes. */
    fun drift(density: Float): FloatArray {
        val a = (System.currentTimeMillis() % 360_000L) / 360_000.0 * 2 * Math.PI
        return floatArrayOf((kotlin.math.cos(a) * 28 * density).toFloat(), (kotlin.math.sin(2 * a) * 12 * density).toFloat())
    }
}

/**
 * The screensaver's lines (ambient_panel.xml): the time, the date and the weather in the middle of the screen. Used by
 * Home's own screensaver, whose clock is Home's own ([clock]; the one here only keeps its place), and by the system
 * screensaver ([AmbientDream]), so the two look identical.
 */
class AmbientPanel(private val root: View, private val clock: SceneClock? = null) {
    val center: View = root.findViewById(R.id.ambCenter)
    val time: SceneClock = root.findViewById(R.id.ambTime)
    val date: View = root.findViewById(R.id.ambDate)
    /** The weather's icon and temperature, as in Home's pill, and the words after them. */
    val mini: View = root.findViewById(R.id.ambWxMini)
    val words: TextView = root.findViewById(R.id.ambWxWords)
    private val weather: View = root.findViewById(R.id.ambWeather)
    private val icon: ImageView = root.findViewById(R.id.ambWxIcon)
    private val temp: TextView = root.findViewById(R.id.ambWxTemp)
    private val handler = Handler(Looper.getMainLooper())
    private var x = 0f
    private var y = 0f
    private val driftStep = object : Runnable {
        override fun run() {
            // at most one whole pixel at a time (it wanders less than one a second): too little to be seen moving, and
            // never between two pixels, where text would soften
            val to = where()
            put(x + (to[0] - x).coerceIn(-1f, 1f), y + (to[1] - y).coerceIn(-1f, 1f))
            handler.postDelayed(this, STEP_MS)
        }
    }

    /** Fill in the weather for now. */
    fun bind() {
        val n = Weather.now
        weather.visibility = if (n == null || !Weather.enabled) View.GONE else View.VISIBLE
        if (n == null) return
        icon.setImageResource(Weather.icon(n))
        temp.text = Weather.temp(n.tempC)
        words.text = Weather.words(root.context, n)
    }

    /** At once where the drift has the centre now. */
    fun place() { val to = where(); put(to[0], to[1]) }

    private fun where(): FloatArray {
        if (Fx.reduced) return floatArrayOf(0f, 0f)
        val d = AmbientClock.drift(root.resources.displayMetrics.density)
        return floatArrayOf(Math.round(d[0]).toFloat(), Math.round(d[1]).toFloat())
    }

    private fun put(toX: Float, toY: Float) {
        x = toX
        y = toY
        center.translationX = x
        center.translationY = y
        clock?.drift(x, y)
    }

    /** Drift the centre slowly, so nothing sits on the same pixels for hours. Off: the screensaver is over. */
    fun drift(on: Boolean) {
        handler.removeCallbacks(driftStep)
        if (on) handler.postDelayed(driftStep, STEP_MS)
    }

    private companion object { const val STEP_MS = 500L }
}
