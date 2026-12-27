package dev.tvos.launcher

import android.content.res.Configuration
import android.os.Build
import android.service.dreams.DreamService
import android.view.LayoutInflater
import android.view.View

/**
 * TV OS's screensaver for the whole box (set as the system screensaver by the setup script), for when another app
 * is in front: the same background as Home's, frosted over, with the time, the date and the weather in
 * the middle. On Home, TV OS shows this itself (and keeps the system one from starting), so its clock, date and weather
 * can glide there from their places. Fades in and out.
 */
class AmbientDream : DreamService() {
    private var root: View? = null
    private var panel: AmbientPanel? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        // the same 960dp-wide layout as Home, whatever the TV's resolution
        val cfg = Configuration(resources.configuration).apply { densityDpi = resources.displayMetrics.widthPixels * 160 / 960 }
        val ctx = createConfigurationContext(cfg)
        val v = LayoutInflater.from(ctx).inflate(R.layout.dream_screen, null)
        setContentView(v)
        root = v
        val p = AmbientPanel(v.findViewById(R.id.dreamAmbient))
        panel = p
        p.bind()
        p.place()
        p.time.awake = true
        // the same frosted background as Home's, made now if Home hasn't
        Backdrop.prepare(this, Live.key(this))
        if (!Fx.reduced) v.alpha = 0f
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        current = this
        panel?.drift(true)
        root?.let { if (it.alpha < 1f) it.animate().alpha(1f).setDuration(1200).setInterpolator(Motion.decelerate).withLayer().start() }
    }

    override fun onDreamingStopped() {
        if (current === this) current = null
        panel?.drift(false)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        if (current === this) current = null
        super.onDetachedFromWindow()
    }

    companion object {
        /** The screensaver while it's showing, so a remote button that opens something can wake it first. */
        @Volatile var current: AmbientDream? = null
    }

    /** A short fade first, then the app underneath. */
    override fun onWakeUp() {
        val r = root
        if (r == null || Fx.reduced || Build.VERSION.SDK_INT < 31) { finish(); return }
        r.animate().alpha(0f).setDuration(450).setInterpolator(Motion.accelerate).withLayer().withEndAction { finish() }.start()
    }
}

/** What Home is showing, for the screensaver (same process). */
object HomeState {
    @Volatile var ambientShowing = false
    /** Home is on screen (the voice panel may lie over it). */
    @Volatile var inView = false
    /** Home is the app in front (so the remote's settings button is TV OS's to answer). */
    @Volatile var homeInFront = false
}
