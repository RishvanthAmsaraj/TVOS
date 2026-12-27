package dev.tvos.launcher

import android.view.animation.PathInterpolator

/**
 * One set of curves for every move in TV OS (carousel, menus, launches, the greeting), so it all feels like one
 * system instead of each piece animating its own way.
 */
object Motion {
    /** Fast start, long gentle settle: things travelling to a new place. */
    val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)

    /** A gentle start and a gentle stop: things that leave and come back the same way (the clock and the mountains). */
    val inOut = PathInterpolator(0.45f, 0f, 0.15f, 1f)

    /** Things appearing in place (fades, pops). */
    val decelerate = PathInterpolator(0f, 0f, 0.2f, 1f)

    /** [ms] of an animation as real time, whatever speed the box's own animation setting runs them at. */
    fun real(ms: Long): Long {
        val k = if (android.os.Build.VERSION.SDK_INT >= 33) android.animation.ValueAnimator.getDurationScale() else 1f
        return if (k > 0f) (ms / k).toLong() else ms
    }

    /** Things leaving. */
    val accelerate = PathInterpolator(0.3f, 0f, 1f, 1f)
}
