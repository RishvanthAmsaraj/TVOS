package dev.tvos.launcher

import android.app.Activity
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.Calendar

class MainActivity : Activity() {
    private lateinit var home: ViewGroup
    private lateinit var rvDock: RecyclerView
    private lateinit var dockLm: CarouselLayoutManager
    private lateinit var greeting: TextView
    private lateinit var blackout: View
    private lateinit var onboarding: Onboarding
    private lateinit var hero: HeroView
    private lateinit var heroLayer: View
    private lateinit var ambRoot: View
    private lateinit var amb: AmbientPanel
    private val liveStill by lazy { findViewById<ImageView>(R.id.liveStill) }
    private val sky by lazy { findViewById<SkyView>(R.id.sky) }
    /** The big glass clock behind the mountains (not over a photo of the user's own). */
    private val clock by lazy { findViewById<SceneClock>(R.id.clock) }
    /** The screensaver's frosted glass, between the scenery and the clock. */
    private val veil by lazy { findViewById<View>(R.id.veil) }
    /** The date over the dock, and what stands in its place while an app is being moved. */
    private val dateText by lazy { findViewById<View>(R.id.dateText) }
    private val moveHint by lazy { findViewById<TextView>(R.id.moveHint) }
    /** The two pills: the weather, top left, and the voice controls with TV OS settings, top right. */
    private val weatherPill by lazy { findViewById<GlassFrame>(R.id.weatherPill) }
    private val menuPill by lazy { findViewById<GlassFrame>(R.id.menuPill) }
    private val pills by lazy { listOf(weatherPill, menuPill) }
    private val btnWeather by lazy { findViewById<View>(R.id.btnWeather) }
    private val btnProfile by lazy { findViewById<View>(R.id.btnProfile) }
    /** The weather pill's icon and temperature, which glide into the screensaver's weather line. */
    private val wxMini by lazy { findViewById<View>(R.id.wxMini) }
    /** The pill used last: Up from the dock comes back to it. */
    private var lastPill: View? = null
    /** The weather page, while it is open: told when new weather comes in. */
    private var weatherOpen: ((Weather.Now?) -> Unit)? = null
    private val hero2 by lazy { findViewById<HeroView>(R.id.hero2) }
    private val heroes by lazy { listOf(hero, hero2) }
    private var player: LivePlayer? = null
    /** The screen just came back on: the first start of the live video waits a little (see [startLive]). */
    private var liveAfterWake = false
    private val liveLater = Runnable { startLive() }
    /** The live video doesn't start before this moment (see [startLive]). */
    private var liveFrom = 0L
    private var liveSurface: Surface? = null
    private var started = false
    private var resumed = false
    /** Home's own screensaver is showing (see [enterAmbient]). */
    private var ambientOn = false
    private var lastInputAt = 0L
    /** The app picked up to move (hold OK > Move): Left and Right carry it along the dock, OK or Back puts it down. */
    private var moving: AppItem? = null
    /** The app focus is on its way to (see [focusDock]); focus landing on others meanwhile is ignored. */
    private var focusTarget: String? = null
    private var moveSince = 0L
    /** The picked-up app, floating in the middle of the dock while the row glides under it. */
    private var moveFloat: TileView? = null
    /** Where the picked-up app's own (hidden) tile is in the row, as an adapter position. */
    private var movePos = -1
    /** OK pressed while the row was still gliding: the app is put down once it comes to rest (see [endMove]). */
    private var moveLanding = false
    private val landMove = Runnable { putDown() }
    /** The background's still fades into the video a moment after the video's first frame (see [startLive]). */
    private val hideStill = Runnable { fadeStill() }
    /** When Home last came into view, for the live background's timing in the log. */
    private var startedAt = 0L
    /** The background on screen: a time of day, or a photo put on the TV (see [Live.key]). */
    private var shownKey = ""
    /** The background is easing over to another time of day (see [turnScene]). */
    private var turning = false
    /** How long remote presses take to reach Home, in the log now and then (see [KeyLag]). */
    private val keyLag = KeyLag("Home")
    /** A restart under way (its fade to black): the signed-in line to the box's shell it will restart through. */
    private var restartLink: BoxShell.Link? = null
    /** Home was stopped (an app was in front, or the box slept): coming back, its parts ease in (see [enterFromApp]). */
    private var wasStopped = false
    /** A box with memory to spare (2.5 GB or more): there Home can move as it comes back without stuttering. */
    private val roomy by lazy {
        ActivityManager.MemoryInfo().also { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem >= 2_500_000_000L
    }
    /** The TV at the end of the HDMI cable, as its EDID names it, learned while Home is on screen (see [tvNow]). */
    private var tvKnown: String? = null
    /** When the TV last came (back) onto the HDMI link, in elapsed time; 0 while it isn't linked. */
    private var tvLinkedAt = 0L
    /** A wake greeting is waiting for the TV to answer on HDMI (see [wakeWait]). */
    private var waitingForTv = false
    private var wokeAt = 0L
    private val displays by lazy { getSystemService(DISPLAY_SERVICE) as DisplayManager }
    private val displayWatch = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) onTvLink() }
    }
    /** The profile photo last shown (its size and time), so it is only decoded again when it changes. */
    private var photoStamp = ""

    private var dockItems = emptyList<AppItem>()
    private var systemItems = emptyList<AppItem>()
    private var carousel: CarouselAdapter? = null
    private var selected: AppItem? = null
    private var lastNavAt = 0L
    /** The open glass menu, drawn in Home's own window (see [showMenu]). */
    private var menu: OpenMenu? = null
    private var moment = Moment.NONE
    private val dp by lazy { resources.displayMetrics.density }
    private val bottom by lazy { findViewById<View>(R.id.bottom) }
    private val handler = Handler(Looper.getMainLooper())
    private val rotate = object : Runnable {
        override fun run() {
            Weather.refresh(this@MainActivity)
            turnScene()
            sky.update(animate = true)
            handler.postDelayed(this, untilNextTurn())
        }
    }

    /** Until the clock next shows a full ten minutes: the scenery changes right on the hour. */
    private fun untilNextTurn() = ROTATE_MS - System.currentTimeMillis() % ROTATE_MS + 300L

    private val helloMove = Runnable { settle(1f) }
    private val helloChime = Runnable { Sounds.hello() }
    /** Held Back on Home: the goodbye, then off. */
    private val holdBack = Runnable { backHeld = true; playGoodbye() }
    private var backHeld = false
    /** The greeting in progress follows a power-on (longer, its chime later: the TV is still waking up). */
    private var wakeHello = false
    private val weatherListener: (Weather.Now?) -> Unit = { showWeather(it) }
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            i.data?.schemeSpecificPart?.let { TileArt.forget(it) } // an update may bring new art
            reload()
        }
    }
    private val powerListener: (Boolean) -> Unit = { on -> if (!on) onScreenOff() }
    private val ambientCheck = object : Runnable {
        override fun run() {
            val idle = SystemClock.uptimeMillis() - lastInputAt
            val after = ambientAfterMs()
            if (idle >= after && canAmbient()) enterAmbient()
            else if (!ambientOn) handler.postDelayed(this, maxOf(5_000L, after - idle))
        }
    }

    /** The power-on greeting and the goodbye: while one plays, keys are handled by it. */
    private enum class Moment { NONE, HELLO, GOODBYE }

    /** Lay out as if the screen were 960dp wide on every TV resolution (720p, 1080p, 4K). */
    override fun attachBaseContext(base: Context) {
        val cfg = Configuration(base.resources.configuration)
        cfg.densityDpi = base.resources.displayMetrics.widthPixels * 160 / 960
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_main)

        // Effects reduce automatically when the system animations are off (opaque panels, no motion).
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val animationsOff = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        Fx.reduced = prefs.getBoolean("reduced", animationsOff)
        Weather.enabled = prefs.getBoolean("weather", true)
        Sounds.enabled = prefs.getBoolean("sounds", true)
        Sounds.init(this)

        home = findViewById(R.id.home)
        rvDock = findViewById(R.id.rvDock)
        greeting = findViewById(R.id.greeting)
        blackout = findViewById(R.id.blackout)
        hero = findViewById(R.id.hero)
        heroLayer = findViewById(R.id.heroLayer)
        ambRoot = findViewById(R.id.ambient)
        amb = AmbientPanel(ambRoot, clock)
        for (v in listOf(amb.time, amb.date, amb.mini, amb.words)) v.alpha = 0f

        // The dock's glass and its frosted ends are finished pictures (see GlassFrame), so turning the carousel costs
        // the GPU the moving tiles and little else. The pills carry text too: they live in cached hardware layers.
        val shelfCorner = resources.getDimension(R.dimen.shelf_corner)
        findViewById<GlassFrame>(R.id.shelfGlass).cornerRadius = shelfCorner
        for ((id, side) in listOf(R.id.frostL to -1, R.id.frostR to 1)) {
            findViewById<GlassFrame>(id).apply {
                cornerRadius = shelfCorner
                frostSide = side
            }
        }
        for (pill in pills) pill.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        // No working assistant on Fire TV (no Google Assistant; Alexa closes the moment an app opens it).
        if (!voiceWorks()) findViewById<View>(R.id.mic).visibility = View.GONE

        dockLm = CarouselLayoutManager(this)
        rvDock.layoutManager = dockLm
        rvDock.itemAnimator = null
        rvDock.setHasFixedSize(true)
        rvDock.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE && moveLanding) putDown()
            }
        })

        for (b in listOf(btnWeather, btnProfile)) {
            b.setOnFocusChangeListener { v, f -> if (f) { lastPill = v; if (navigating()) Sounds.tick() } }
        }
        btnWeather.setOnClickListener { Sounds.select(); weatherPanel() }
        btnProfile.setOnClickListener { Sounds.select(); settingsPanel() }
        onboarding = Onboarding(this, { showLook(it) }) { loadProfile(); lockHome(false); focusDock() }
        loadProfile()
        // the background: its picture as a stand-in, then the same picture as video on the video plane
        findViewById<SurfaceView>(R.id.live).holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { liveSurface = h.surface; startLive() }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) { stopLive(); liveSurface = null }
        })
        loadStill()
        Live.tidy(this)
        Live.ensure(this) { startLive() }
        Weather.load(this)
        Weather.listener = weatherListener
        showWeather(Weather.now)
        reload()
        // apps installed or removed while Home is out of sight (from the Play Store, say) must show up too, so the
        // dock listens for as long as Home exists, not only while it is on screen
        val pf = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, pf)
        Power.listener = powerListener
        tvKnown = prefs.getString("tv", null)
        if (tvKnown != null && tvNow() == tvKnown) tvLinkedAt = SystemClock.elapsedRealtime() - 60_000L
        displays.registerDisplayListener(displayWatch, handler)
        if (!Profile.done(this)) beginOnboarding(tour = false)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        HomeState.homeInFront = true
        lastInputAt = SystemClock.uptimeMillis()
        handler.removeCallbacks(ambientCheck)
        handler.postDelayed(ambientCheck, ambientAfterMs())
        if (onboarding.showing) {
            blackout.alpha = 0f
            return
        }
        val sinceWake = Power.consumeWake()
        if (sinceWake >= 0) {
            playHello(sinceWake)
            Weather.refresh(this)
        } else if (moment == Moment.HELLO) {
            // a greeting is under way: Android sometimes pauses and resumes Home again a moment after a wake, and
            // starting over then would skip the wait for the TV (it greeted a TV that was still dark)
            Log.i(TAG, "resumed again during the greeting: it carries on")
        } else if (blackout.alpha > 0.5f) {
            playHello()
        } else if (ambientOn) {
            // back from the system screensaver, which took over this same view: glide home
            exitAmbient()
        }
        if (moment == Moment.NONE && Power.awakeFor() > 10_000L) rememberTv()
    }

    override fun onPause() {
        resumed = false
        HomeState.homeInFront = false
        handler.removeCallbacks(ambientCheck)
        super.onPause()
    }

    override fun onDestroy() {
        stopLive()
        try { unregisterReceiver(packageReceiver) } catch (e: IllegalArgumentException) { }
        displays.unregisterDisplayListener(displayWatch)
        if (Power.listener === powerListener) Power.listener = null
        if (Weather.listener === weatherListener) Weather.listener = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun voiceWorks() = Build.VERSION.SDK_INT >= 23 && !FireOs.isFireTv(this) && SpeechRecognizer.isRecognitionAvailable(this)

    private fun beginOnboarding(tour: Boolean) {
        lockHome(true)
        onboarding.start(tour)
    }

    /** While the welcome flow is up, Home must not take focus or key presses. */
    private fun lockHome(on: Boolean) {
        home.descendantFocusability = if (on) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
    }

    /**
     * The profile circle: a photo when one has been put on the TV (profile.jpg in TV OS's files folder, pushed by the
     * setup script, never part of the app), otherwise the saved initial and colour.
     */
    private fun loadProfile() {
        Profile.importName(this)
        val name = Profile.name(this)
        findViewById<TextView>(R.id.avatarInitial).apply {
            text = name.take(1).uppercase().ifEmpty { getString(R.string.profile_initial) }
            if (Profile.done(this@MainActivity)) {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Profile.COLORS[Profile.colorIndex(this@MainActivity)])
                }
            }
        }
        val avatar = findViewById<ImageView>(R.id.avatar)
        val photo = File(getExternalFilesDir(null), "profile.jpg")
        val stamp = "${photo.length()}:${photo.lastModified()}"
        if (stamp == photoStamp) return
        photoStamp = stamp
        val bmp = if (photo.length() > 0) try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(photo.path, bounds)
            BitmapFactory.decodeFile(photo.path, BitmapFactory.Options().apply { inSampleSize = maxOf(1, bounds.outWidth / 192) })
        } catch (e: Exception) { null } else null
        if (bmp == null) { avatar.visibility = View.GONE; return }
        avatar.apply {
            setImageBitmap(bmp)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height)
            }
            clipToOutline = true
            visibility = View.VISIBLE
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        lastInputAt = SystemClock.uptimeMillis()
        keyLag.note(e)
        // moving an app: Left and Right carry it along, OK or Back puts it down (not the press that picked it up;
        // nothing while it is being put down)
        moving?.let { app ->
            if (e.downTime < moveSince || moveLanding) return true
            if (e.action == KeyEvent.ACTION_DOWN) {
                when (e.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> moveApp(app, -1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> moveApp(app, 1)
                }
            } else if (e.action == KeyEvent.ACTION_UP) {
                when (e.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK -> endMove()
                }
            }
            return true
        }
        // the voice panel on Home: any key sends it away
        voice?.let { v ->
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) v.close()
            return true
        }
        // a menu open: Back closes it (with its own motion); everything else goes to its rows
        menu?.let { m ->
            if (e.keyCode == KeyEvent.KEYCODE_BACK) {
                if (e.action == KeyEvent.ACTION_UP && !m.closing) m.back()
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        // any key wakes the screensaver (and does nothing else)
        if (ambientOn) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) exitAmbient()
            return true
        }
        when (moment) {
            // Back during the goodbye keeps the TV on (not the release of the Back that was held to start it)
            Moment.GOODBYE -> {
                // Back during a restart's fade keeps the box on
                if (restartLink != null) {
                    if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) cancelRestart()
                    return true
                }
                if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                    if (backHeld) backHeld = false else cancelGoodbye()
                }
                return true
            }
            // any key during the greeting skips straight to Home
            Moment.HELLO -> if (e.action == KeyEvent.ACTION_DOWN) {
                finishHello()
                return true
            }
            Moment.NONE -> Unit
        }
        // hold Back on Home to turn off with the goodbye (the remote's power button can't wait for it)
        if (e.keyCode == KeyEvent.KEYCODE_BACK && !onboarding.showing) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                backHeld = false
                handler.postDelayed(holdBack, HOLD_OFF_MS)
            } else if (e.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(holdBack)
            }
        }
        if (e.action == KeyEvent.ACTION_DOWN) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> {
                    lastNavAt = SystemClock.uptimeMillis()
                    focusTarget = null // you moved on: wherever focus goes now is the selection
                    val onPill = pills.any { it.hasFocus() }
                    val to = when {
                        // up from the dock: the pill used last; from one pill, the other
                        e.keyCode == KeyEvent.KEYCODE_DPAD_UP -> if (!onPill && rvDock.hasFocus()) lastPill?.takeIf { it.isShown } ?: btnProfile else null
                        !onPill -> null
                        e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> btnWeather
                        else -> btnProfile
                    }
                    if (to != null || onPill) {
                        if (to != null && to.isShown && !to.hasFocus()) to.requestFocus()
                        return true
                    }
                }
                // down from a pill comes back to the selected app, not whichever tile happens to be underneath
                KeyEvent.KEYCODE_DPAD_DOWN -> if (pills.any { it.hasFocus() }) {
                    lastNavAt = SystemClock.uptimeMillis()
                    focusDock()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun navigating() = SystemClock.uptimeMillis() - lastNavAt < 500

    // --- the greeting ----------------------------------------------------------------------------------

    private fun greetingText(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hello = getString(
            when (h) {
                in 4..11 -> R.string.good_morning
                in 12..16 -> R.string.good_afternoon
                in 17..20 -> R.string.good_evening
                else -> R.string.good_night
            },
        )
        return named(hello)
    }

    private fun goodbyeText() = named(getString(R.string.goodbye))

    /** With the name, when one was given. */
    private fun named(words: String) = Profile.name(this).let { if (it.isEmpty()) words else "$words, ${it.uppercase()}" }

    /** [v]'s top-left on screen, and its centre. */
    private fun screenPos(v: View): FloatArray {
        val p = IntArray(2)
        v.getLocationOnScreen(p)
        return floatArrayOf(p[0].toFloat(), p[1].toFloat())
    }

    /** Where [v]'s centre is on screen, at its resting place (ignoring every movement under way, its parents' too). */
    private fun restingCenter(v: View): FloatArray {
        val at = GlassFrame.place(v)
        return floatArrayOf(at[0] + v.width / 2f, at[1] + v.height / 2f)
    }

    /** Put picture [h] with its centre at ([cx], [cy]) on screen, scaled [s] (its pivot stays in its middle). */
    private fun place(h: HeroView, cx: Float, cy: Float, s: Float) {
        val lp = screenPos(heroLayer)
        h.pivotX = h.width / 2f
        h.pivotY = h.height / 2f
        h.translationX = cx - lp[0] - h.width / 2f
        h.translationY = cy - lp[1] - h.height / 2f
        h.scaleX = s
        h.scaleY = s
    }

    private fun moveTo(h: HeroView, cx: Float, cy: Float, s: Float): android.view.ViewPropertyAnimator {
        val lp = screenPos(heroLayer)
        return h.animate().translationX(cx - lp[0] - h.width / 2f).translationY(cy - lp[1] - h.height / 2f).scaleX(s).scaleY(s)
    }

    /**
     * Picture [h] travels to ([cx], [cy]) and scale [s] on a curve: along its own side of the screen first and then in to
     * the middle ([inward]), or out to the side first and then along it, so it never crosses the lines in between.
     */
    private fun moveAround(h: HeroView, cx: Float, cy: Float, s: Float, ms: Long, inward: Boolean, landed: () -> Unit) {
        val lp = screenPos(heroLayer)
        fun leg(property: android.util.Property<View, Float>, to: Float, side: Boolean) = ObjectAnimator.ofFloat(h, property, to).apply {
            // the leg along the side comes first on the way in, last on the way out
            val first = side == inward
            startDelay = Motion.real(if (first) 0 else ms * 27 / 100)
            duration = Motion.real(ms * (if (first) 70 else 73) / 100)
            interpolator = if (inward) Motion.inOut else Motion.emphasized
        }
        around?.cancel()
        var cut = false
        around = android.animation.AnimatorSet().apply {
            playTogether(
                leg(View.TRANSLATION_Y, cy - lp[1] - h.height / 2f, side = true), leg(View.TRANSLATION_X, cx - lp[0] - h.width / 2f, side = false),
                leg(View.SCALE_X, s, side = false), leg(View.SCALE_Y, s, side = false),
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: Animator) { cut = true }
                override fun onAnimationEnd(a: Animator) { if (!cut) landed() }
            })
            start()
        }
    }

    private var around: Animator? = null

    /** One of Home's lines travels to the screensaver's middle ([inward]) or back: the date straight, the weather around it. */
    private fun travel(i: Int, h: HeroView, cx: Float, cy: Float, s: Float, ms: Long, inward: Boolean, landed: () -> Unit) {
        if (i == 0) moveTo(h, cx, cy, s).setStartDelay(0).setDuration(Motion.real(ms)).setInterpolator(if (inward) Motion.inOut else Motion.emphasized).withEndAction(landed).start()
        else moveAround(h, cx, cy, s, ms, inward, landed)
    }

    private fun hideHero() {
        around?.cancel()
        for (h in heroes) {
            h.animate().cancel()
            h.visibility = View.GONE
            h.set(null)
        }
    }

    // --- Home's parts, coming and going ------------------------------------------------------------------------
    //
    // Each has one way in and one way out: the dock and the date come up from below, the pills down from above, and the
    // clock rises from behind the mountains. They always start from wherever they are, so any of it can turn back midway.
    // Times are real time, whatever speed the box's own animation setting has.

    /** [v] eases to [alpha] and [dy] below its place; on a cached layer, so it is only composited on the way. */
    private fun glide(v: View, alpha: Float, dy: Float, ms: Long, delay: Long = 0, curve: android.animation.TimeInterpolator = Motion.inOut) {
        if (Fx.reduced) { v.alpha = alpha; v.translationY = dy; return }
        v.animate().alpha(alpha).translationY(dy).setStartDelay(Motion.real(delay)).setDuration(Motion.real(ms)).setInterpolator(curve).withLayer().start()
    }

    /** Everything comes in, one after the other; [k] below 1 hurries it. */
    private fun arrive(k: Float = 1f) {
        if (Fx.reduced) { rest(); return }
        fun t(ms: Int) = (ms * k).toLong()
        clock.sink(0f, t(1350), t(60))
        glide(bottom, 1f, 0f, t(950), t(160), Motion.emphasized)
        for (pill in pills) glide(pill, 1f, 0f, t(800), t(320), Motion.emphasized)
    }

    /** Everything goes the way it came. */
    private fun leave() {
        clock.sink(1f, 950)
        glide(bottom, 0f, DOWN * dp, 600, 0, Motion.accelerate)
        for (pill in pills) glide(pill, 0f, -UP * dp, 480, 0, Motion.accelerate)
    }

    /** Everything out of sight at once, ready to [arrive]. */
    private fun away() {
        clock.animate().cancel()
        clock.alpha = 1f
        clock.rest(down = true)
        for (v in pills + bottom) { v.animate().cancel(); v.alpha = 0f; v.translationY = if (v === bottom) DOWN * dp else -UP * dp }
        clearAmbient()
    }

    /** Everything in its place at once. */
    private fun rest() {
        clock.animate().cancel()
        clock.alpha = 1f
        clock.rest(down = menu != null)
        for (v in pills + bottom) { v.animate().cancel(); v.alpha = 1f; v.translationY = 0f }
        clearAmbient()
    }

    /** Nothing of the screensaver on screen; Home's own date and weather are. */
    private fun clearAmbient() {
        for (v in listOf(veil, amb.time, amb.date, amb.mini, amb.words)) { v.animate().cancel(); v.alpha = 0f }
        wxMini.alpha = 1f
        dateText.animate().cancel()
        moveHint.animate().cancel()
        dateText.alpha = if (moving == null && (menu?.side ?: 0) == 0) 1f else 0f
        moveHint.alpha = if (moving == null) 0f else 1f
        dateText.translationY = 0f
        moveHint.translationY = 0f
    }

    /**
     * Power on: out of black, the greeting fades up large in the middle of the screen and holds; then it drifts away
     * as the clock rises and the dock and the pills come in. The greeting is a picture (a [HeroView]), so moving it is
     * only transforms. After a wake ([sinceWakeMs] since the screen came on) the TV
     * itself is still switching on: a TV may show its picture only some four seconds after the box wakes it over
     * HDMI-CEC. So the black holds until then, the greeting rises slowly, stays longer, and its chime comes once
     * the sound system is up. Any key skips straight to Home.
     */
    private fun playHello(sinceWakeMs: Long = -1L) {
        handler.removeCallbacks(helloMove)
        handler.removeCallbacks(helloStart)
        handler.removeCallbacks(helloChime)
        wakeHello = sinceWakeMs >= 0
        if (wakeHello && !Fx.reduced) {
            moment = Moment.HELLO
            blackout.animate().cancel()
            blackout.visibility = View.VISIBLE
            blackout.alpha = 1f
            wokeAt = SystemClock.elapsedRealtime() - sinceWakeMs
            handler.postDelayed(helloStart, wakeWait(sinceWakeMs))
            return
        }
        startHello()
    }

    /**
     * How long the black holds after a wake before the greeting rises. Many TVs drop their HDMI link in standby
     * (the box then shows a stand-in display) and brings it back as it boots, reconnecting two or three times over a
     * few seconds; its picture appears a moment after the link settles. So the greeting waits for the TV it knows to
     * be back and steady for [TV_SETTLE_MS] (re-timed by [onTvLink] at each change), [TV_MAX_MS] at most. With no TV
     * learned yet, or a link that never dropped, it waits the fixed [TV_WARMUP_MS] as before.
     */
    private fun wakeWait(sinceWakeMs: Long): Long {
        val tv = tvKnown
        val now = SystemClock.elapsedRealtime()
        waitingForTv = tv != null && Build.VERSION.SDK_INT >= 31
        val wait = when {
            !waitingForTv -> TV_WARMUP_MS - sinceWakeMs
            tvNow() != tv || tvLinkedAt == 0L -> TV_MAX_MS - sinceWakeMs
            tvLinkedAt < wokeAt -> TV_WARMUP_MS - sinceWakeMs
            else -> TV_SETTLE_MS - (now - tvLinkedAt)
        }.coerceIn(250L, TV_MAX_MS)
        Log.i(TAG, "wake: greeting in ${wait}ms (${sinceWakeMs}ms after the wake; display ${tvNow()}, TV $tv)")
        return wait
    }

    /** The display changed: if the known TV just came back on the HDMI link, a waiting greeting starts soon. */
    private fun onTvLink() {
        val now = tvNow()
        val linked = now != null && now == tvKnown
        tvLinkedAt = if (linked) SystemClock.elapsedRealtime() else 0L
        if (!waitingForTv || moment != Moment.HELLO) return
        handler.removeCallbacks(helloStart)
        val wait = if (linked) TV_SETTLE_MS else (wokeAt + TV_MAX_MS - SystemClock.elapsedRealtime()).coerceAtLeast(250L)
        Log.i(TAG, "TV link: $now (${if (linked) "back" else "gone"}), greeting in ${wait}ms")
        handler.postDelayed(helloStart, wait)
    }

    /** The TV's identity from its EDID right now ("ABC 1234"), or null when the box can't tell. */
    private fun tvNow(): String? {
        if (Build.VERSION.SDK_INT < 31) return null
        val p = displays.getDisplay(Display.DEFAULT_DISPLAY)?.deviceProductInfo ?: return null
        return "${p.manufacturerPnpId} ${p.productId}"
    }

    /** Learn the TV while Home is on screen and the box has been awake a while (the link is steady by then). */
    private fun rememberTv() {
        val now = tvNow() ?: return
        if (now == tvKnown) return
        tvKnown = now
        tvLinkedAt = SystemClock.elapsedRealtime() - 60_000L
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("tv", now).apply()
        Log.i(TAG, "learned the TV: $now")
    }

    private val helloStart = Runnable { startHello() }

    private fun startHello() {
        waitingForTv = false
        Log.i(TAG, "greeting")
        handler.removeCallbacks(helloMove)
        if (Fx.reduced) {
            restAll()
            return
        }
        moment = Moment.HELLO
        blackout.animate().cancel()
        hideHero()
        away()
        blackout.visibility = View.VISIBLE
        hero.set(HeroView.text(greeting, greetingText(), HERO_SCALE), margin = HeroView.textPad(greeting, HERO_SCALE))
        hero.alpha = 0f
        hero.visibility = View.VISIBLE
        hero.post {
            val slow = wakeHello
            place(hero, middleX(), HERO_Y * window.decorView.height, 0.94f)
            blackout.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(if (slow) 1500 else 900)).setInterpolator(Motion.decelerate).start()
            hero.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(Motion.real(if (slow) 300 else 200))
                .setDuration(Motion.real(if (slow) 1700 else 1200)).setInterpolator(Motion.decelerate).start()
            handler.postDelayed(helloChime, if (slow) WAKE_CHIME_MS else 300L)
            handler.postDelayed(helloMove, if (slow) WAKE_HOLD_MS else 2700L)
        }
    }

    private fun middleX() = window.decorView.width / 2f

    /** The greeting drifts away and Home comes in; [speed] 1 for the full move, less to hurry it. */
    private fun settle(speed: Float) {
        handler.removeCallbacks(helloMove)
        handler.removeCallbacks(helloStart)
        waitingForTv = false
        wakeHello = false
        val k = speed.coerceIn(0.2f, 1f)
        blackout.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real((450 * k).toLong())).setInterpolator(Motion.decelerate).start()
        if (hero.visibility == View.VISIBLE && hero.width > 0) {
            moveTo(hero, middleX(), HERO_Y * window.decorView.height - 26 * dp, 1.02f).alpha(0f).setStartDelay(0)
                .setDuration(Motion.real((650 * k).toLong())).setInterpolator(Motion.inOut).withEndAction { hideHero() }.start()
        } else {
            hideHero()
        }
        // Home is yours again from here: a key while things come in simply does what it does
        if (moment == Moment.HELLO) moment = Moment.NONE
        arrive(k)
    }

    private fun finishHello() = settle(0.35f)

    /**
     * Turn off: the clock sinks behind the mountains and the rest slips away, the goodbye fades up in the middle, and
     * the screen goes to black; then the box sleeps. Back at any point keeps the TV on ([cancelGoodbye]).
     */
    private fun playGoodbye() {
        if (moment == Moment.GOODBYE) return
        Log.i(TAG, "goodbye")
        handler.removeCallbacks(helloMove)
        moment = Moment.GOODBYE
        Sounds.goodbye()
        blackout.animate().cancel()
        blackout.visibility = View.VISIBLE
        if (Fx.reduced) {
            if (ambientOn) dropAmbient()
            blackout.animate().alpha(1f).setStartDelay(0).setDuration(300).withEndAction { sleepNow() }.start()
            return
        }
        if (ambientOn) {
            // from the screensaver: its lines and clock fade where they are, over the same frosted scenery
            endAmbient()
            hideHero()
            for (v in listOf(clock, amb.time, amb.date, amb.mini, amb.words)) {
                v.animate().cancel()
                v.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(420)).setInterpolator(Motion.accelerate).start()
            }
        } else {
            leave()
        }
        hero.set(HeroView.text(greeting, goodbyeText(), HERO_SCALE), margin = HeroView.textPad(greeting, HERO_SCALE))
        hero.alpha = 0f
        hero.visibility = View.VISIBLE
        hero.post {
            place(hero, middleX(), HERO_Y * window.decorView.height, 0.95f)
            hero.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(Motion.real(380)).setDuration(Motion.real(1000)).setInterpolator(Motion.decelerate).start()
            blackout.alpha = 0f
            blackout.animate().alpha(1f).setStartDelay(Motion.real(1650)).setDuration(Motion.real(850)).setInterpolator(Motion.accelerate)
                .withEndAction { sleepNow() }.start()
        }
    }

    private fun sleepNow() {
        if (KeysBridge.sleep(this)) return // the screen goes off; onScreenOff readies the next hello
        // not allowed to sleep the box: say how, and come back
        Toast.makeText(this, R.string.power_needs_service, Toast.LENGTH_LONG).show()
        handler.postDelayed({
            moment = Moment.NONE
            playHello()
        }, 1500)
    }

    /** Back during the goodbye: it drifts away again and Home comes back, each part from where it had got to. */
    private fun cancelGoodbye() {
        Sounds.back()
        blackout.animate().cancel()
        hero.animate().cancel()
        // it came from the screensaver: the clock comes up from behind the mountains as the frost clears
        if (clock.forward > 0f) {
            clock.animate().cancel()
            clock.rest(down = true)
            clock.alpha = 1f
            wxMini.alpha = 1f
            dateText.alpha = 1f
            veil.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(700)).setInterpolator(Motion.inOut).start()
        }
        moment = Moment.HELLO
        settle(0.75f)
    }

    /** The box went to sleep (remote power button or Turn off): reset, so waking up greets from black. */
    private fun onScreenOff() {
        liveAfterWake = true
        waitingForTv = false
        endMove(now = true)
        Log.i(TAG, "screen off")
        closeMenuNow()
        handler.removeCallbacks(helloMove)
        handler.removeCallbacks(helloStart)
        handler.removeCallbacks(helloChime)
        handler.removeCallbacks(holdBack)
        if (ambientOn) dropAmbient()
        hideHero()
        moment = Moment.NONE
        rest()
        blackout.animate().cancel()
        blackout.visibility = View.VISIBLE
        blackout.alpha = 1f
    }

    /** Everything in its resting place, no animation (effects reduced). */
    private fun restAll() {
        moment = Moment.NONE
        hideHero()
        rest()
        blackout.animate().cancel()
        blackout.alpha = 0f
    }

    // --- the screensaver -----------------------------------------------------------------------------------

    /** Home goes ambient just before the system screensaver would start (and then keeps it from starting). */
    private fun ambientAfterMs(): Long {
        val t = try { Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) } catch (e: Exception) { 600_000L }
        return (t - 25_000L).coerceIn(45_000L, 24 * 3600_000L)
    }

    /** When the box would have gone to sleep from the screensaver (the TV's own setting); -1 for never. */
    private fun sleepAfterMs(): Long {
        val t = try { Settings.Secure.getLong(contentResolver, "sleep_timeout") } catch (e: Exception) { 1_200_000L }
        return if (t <= 0) -1L else t
    }

    private fun canAmbient() = resumed && !ambientOn && moment == Moment.NONE && menu == null && !onboarding.showing

    /** Home's date and weather, the screensaver's line each one turns into, and how much larger that is. */
    private fun ambientPairs(): List<Triple<View, View, Float>> =
        listOf(Triple(dateText, amb.date, DATE_BIG), Triple(wxMini, amb.mini, WEATHER_BIG)).filter { (from, line, _) -> from.isShown && line.isShown }

    /** The centre of [v] on screen as it is drawn now (its transforms and its parents' included). */
    private fun drawnCenter(v: View): FloatArray {
        val p = screenPos(v)
        return floatArrayOf(p[0] + v.width / 2f, p[1] + v.height / 2f)
    }

    /**
     * The screensaver, Home's own. The scenery goes behind frosted glass; the clock comes down out of the sky to the
     * middle of the screen, whole, as the mountains in front of it dissolve; the date comes up from over the dock and
     * the weather in from its pill to stand under it; the dock and the pills slip away. The date and the weather travel
     * as pictures, so all of it is only transforms. While it shows, the system screensaver is kept from starting (this is
     * the same thing); when the TV's sleep time comes, it fades to black and sleeps the box, as the system one would.
     */
    private fun enterAmbient() {
        ambientOn = true
        HomeState.ambientShowing = true
        handler.removeCallbacks(holdBack)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val sleepAfter = sleepAfterMs()
        if (sleepAfter > 0) handler.postDelayed(ambientSleep, maxOf(60_000L, sleepAfter - (SystemClock.uptimeMillis() - lastInputAt)))
        amb.bind()
        amb.place()
        // over a photo of the user's own there is no clock to bring forward: the screensaver's own fades in instead
        val own = clock.visibility != View.VISIBLE
        amb.time.awake = own
        ambientMoved = false
        // its digits are worked out before anything moves: on a small box that takes all of its cores for a moment
        if (own && !Fx.reduced) amb.time.whenReady(700) { goAmbient(own) } else goAmbient(own)
    }

    /** Whether the screensaver has begun to move Home's parts. */
    private var ambientMoved = false

    private fun goAmbient(own: Boolean) {
        ambRoot.post {
            if (!ambientOn || ambientMoved) return@post
            ambientMoved = true
            val t = restingCenter(amb.time)
            clock.aim(t[0], t[1])
            if (Fx.reduced) {
                for (v in pills + bottom) v.alpha = 0f
                clock.rush()
                for (v in listOf(veil, amb.date, amb.mini, amb.words)) v.alpha = 1f
                if (own) amb.time.alpha = 1f
                return@post
            }
            val pairs = ambientPairs()
            pairs.forEachIndexed { i, (from, _, big) ->
                val h = heroes[i]
                h.animate().cancel()
                h.set(HeroView.snapshot(from, big, LINE_PAD), margin = LINE_PAD * big)
                h.alpha = 1f
                h.visibility = View.VISIBLE
            }
            hero.post {
                if (!ambientOn) return@post
                pairs.forEachIndexed { i, (from, line, _) ->
                    val h = heroes[i]
                    val a = restingCenter(from)
                    place(h, a[0], a[1], from.width / h.contentWidth)
                    // the picture stands in for it, pixel for pixel (a menu that just closed may still be bringing the date back:
                    // left alone, that showed it a second time on the way home)
                    from.animate().cancel()
                    from.translationY = 0f
                    from.alpha = 0f
                    val b = drawnCenter(line)
                    travel(i, h, b[0], b[1], line.width / h.contentWidth, 1500, inward = true) {
                        if (!ambientOn) return@travel
                        line.alpha = 1f
                        h.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(200)).withEndAction { h.visibility = View.GONE; h.set(null) }.start()
                    }
                }
                clock.come(1f, 1500)
                // the frosted picture, all of the screen, is about what a small box's graphics chip can do in one frame: there things
                // follow one another, the dock and the pills out of the way first and the clock last
                fade(veil, 1f, if (roomy) 1300 else 1000, if (roomy) 0 else 380)
                fade(amb.words, 1f, 550, 1350)
                if (own) fade(amb.time, 1f, 900, if (roomy) 500 else 1300)
                glide(bottom, 0f, DOWN * dp, if (roomy) 650 else 420, 0, Motion.accelerate)
                for (pill in pills) glide(pill, 0f, -UP * dp, if (roomy) 550 else 380, 0, Motion.accelerate)
                handler.postDelayed(ambientDrift, 2000)
            }
        }
    }

    /** Once everything stands in the middle it starts its slow wander. */
    private val ambientDrift = Runnable { if (ambientOn) amb.drift(true) }

    private fun fade(v: View, to: Float, ms: Long, delay: Long = 0, curve: android.animation.TimeInterpolator = Motion.inOut) {
        v.animate().alpha(to).setStartDelay(Motion.real(delay)).setDuration(Motion.real(ms)).setInterpolator(curve).start()
    }

    /** Woken: the clock goes back up behind the mountains, the date and the weather to their places, and the dock returns. */
    private fun exitAmbient() {
        if (!ambientOn) return
        endAmbient()
        lastInputAt = SystemClock.uptimeMillis()
        handler.removeCallbacks(ambientCheck)
        handler.postDelayed(ambientCheck, ambientAfterMs())
        showWeather(Weather.now)
        // (woken before anything had moved: everything is still in its place)
        if (Fx.reduced || !ambientMoved) { dropAmbient(); return }
        val pairs = ambientPairs()
        // woken while things were still on their way: they turn back from where they are, on the same pictures
        val flying = pairs.indices.map { i -> heroes[i].run { visibility == View.VISIBLE && alpha == 1f && width > 0 } }
        pairs.forEachIndexed { i, (from, _, big) ->
            val h = heroes[i]
            h.animate().cancel()
            if (i > 0) around?.cancel()
            if (flying[i]) return@forEachIndexed
            h.set(HeroView.snapshot(from, big, LINE_PAD), margin = LINE_PAD * big)
            h.alpha = 1f
            h.visibility = View.VISIBLE
        }
        hero.post {
            if (ambientOn) return@post
            pairs.forEachIndexed { i, (from, line, _) ->
                val h = heroes[i]
                if (!flying[i]) {
                    val a = drawnCenter(line)
                    place(h, a[0], a[1], line.width / h.contentWidth)
                }
                line.animate().cancel()
                line.alpha = 0f
                from.animate().cancel()
                from.translationY = 0f
                from.alpha = 0f
                val b = restingCenter(from)
                travel(i, h, b[0], b[1], from.width / h.contentWidth, 1200, inward = false) {
                    if (ambientOn) return@travel
                    from.alpha = 1f
                    h.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(160)).withEndAction { h.visibility = View.GONE; h.set(null) }.start()
                }
            }
            // a key was pressed: everything answers at once, then settles
            clock.come(0f, 1200, curve = Motion.emphasized)
            fade(veil, 0f, 1000, curve = Motion.emphasized)
            fade(amb.words, 0f, 280)
            fade(amb.time, 0f, 350)
            glide(bottom, 1f, 0f, 850, 140, Motion.emphasized)
            for (pill in pills) glide(pill, 1f, 0f, 780, 180, Motion.emphasized)
        }
    }

    /** The screensaver is over, however it goes from here. */
    private fun endAmbient() {
        ambientOn = false
        HomeState.ambientShowing = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.removeCallbacks(ambientSleep)
        handler.removeCallbacks(ambientDrift)
        amb.drift(false)
        amb.time.awake = false
    }

    /** Leave the screensaver at once (the screen went off, or effects are off). */
    private fun dropAmbient() {
        endAmbient()
        hideHero()
        rest()
    }

    /** The TV's sleep time came while the screensaver showed: fade to black and sleep, as the system would have. */
    private val ambientSleep = Runnable {
        if (!ambientOn) return@Runnable
        blackout.animate().cancel()
        blackout.visibility = View.VISIBLE
        blackout.alpha = 0f
        blackout.animate().alpha(1f).setStartDelay(0).setDuration(1500).setInterpolator(Motion.accelerate).withEndAction {
            if (!KeysBridge.sleep(this)) {
                // can't sleep the box ourselves: hand back to the system, which will
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                blackout.alpha = 0f
            }
        }.start()
    }

    // --- the live background -------------------------------------------------------------------------------

    /**
     * The background's picture, standing in until its video plays on the display's video plane: the lake at this time
     * of day, or the photo put on the TV (see [Live]). Everything made of glass, and the clock, are made for it too.
     */
    private fun loadStill() {
        val key = Live.key(this)
        shownKey = key
        turning = false
        val pic = Live.still(this, key)
        if (pic != null) liveStill.setImageBitmap(pic) else liveStill.setImageDrawable(ColorDrawable(0xFF121316.toInt()))
        // the big clock belongs to the scenery: it would stand in front of the faces in a photo. There, the time is in
        // the pill, in the microphone's place
        val photo = Live.isPhoto(key)
        clock.visibility = if (photo) View.GONE else View.VISIBLE
        val mic = !photo && voiceWorks()
        findViewById<View>(R.id.pillTime).visibility = if (photo) View.VISIBLE else View.GONE
        findViewById<View>(R.id.mic).visibility = if (mic) View.VISIBLE else View.GONE
        findViewById<View>(R.id.pillLead).visibility = if (photo || mic) View.VISIBLE else View.GONE
        // both pills are always the same size: the right one's
        val wide = resources.getDimensionPixelSize(if (photo) R.dimen.pill_w_time else R.dimen.pill_w)
        for (pill in pills) if (pill.layoutParams.width != wide) pill.layoutParams = pill.layoutParams.apply { width = wide }
        Backdrop.prepare(this, key)
    }

    /**
     * The time of day moved on while Home is in view: the lake's new light eases in over the old (as a picture over the
     * playing video), the glass and the clock with it, and then the new picture's own video takes over underneath.
     */
    private fun turnScene() {
        val key = Live.key(this)
        if (key == shownKey || turning || !started) return
        if (Fx.reduced || player == null || liveStill.visibility == View.VISIBLE || Live.isPhoto(key) || Live.isPhoto(shownKey)) {
            stopLive()
            loadStill()
            Live.ensure(this) { startLive() }
            return
        }
        turning = true
        // the glass first, so it eases over together with the picture
        Backdrop.prepare(this, key, SCENE_FADE_MS)
        Backdrop.work(quick = false) {
            val pic = Live.still(this, key)
            handler.post {
                if (!turning) return@post
                if (pic == null || !started || player == null) { turning = false; return@post }
                shownKey = key
                handler.removeCallbacks(hideStill)
                liveStill.animate().cancel()
                liveStill.setImageBitmap(pic)
                liveStill.alpha = 0f
                liveStill.visibility = View.VISIBLE
                liveStill.animate().alpha(1f).setStartDelay(0).setDuration(Motion.real(SCENE_FADE_MS)).setInterpolator(Motion.decelerate).withEndAction {
                    turning = false
                    if (started && player != null) {
                        stopLive()
                        Live.ensure(this) { startLive() }
                    }
                }.start()
            }
        }
    }

    private fun startLive() {
        val s = liveSurface ?: return
        if (!started || player != null || Fx.reduced) return
        val clip = Live.source(this, shownKey) ?: return
        if (liveAfterWake) {
            // just woken: the TV is still syncing to the box's HDMI output, so don't start video decoding (and the
            // display's video plane) in the middle of it; the greeting's black hold covers the wait, and the still
            // shows the same picture meanwhile
            liveAfterWake = false
            handler.removeCallbacks(liveLater)
            handler.postDelayed(liveLater, LIVE_AFTER_WAKE_MS)
            return
        }
        // back from an app: that one is still on its way out and needs the box for itself, and the still shows the same picture
        val wait = liveFrom - SystemClock.uptimeMillis()
        if (wait > 0) {
            handler.removeCallbacks(liveLater)
            handler.postDelayed(liveLater, wait)
            return
        }
        val surfaceAt = SystemClock.uptimeMillis() - startedAt
        player = LivePlayer(clip, s) { p ->
            if (p !== player) return@LivePlayer // stopped again in the meantime
            // the video is the same picture as the still, so it takes over unseen. The decoder reports a frame a moment
            // before the display's video plane shows it (cutting the still at once left a black flash), so the still
            // waits a beat and then fades out
            Log.i(TAG, "live: surface +$surfaceAt ms, first frame +${SystemClock.uptimeMillis() - startedAt} ms after Home came into view (${p.startup})")
            handler.removeCallbacks(hideStill)
            handler.postDelayed(hideStill, STILL_HOLD_MS)
        }.also { it.start() }
    }

    /** The still gives way to the video: a short crossfade in real time, whatever the TV's animation speed. */
    private fun fadeStill() {
        if (player == null) return
        if (Fx.reduced) { liveStill.visibility = View.INVISIBLE; return }
        liveStill.animate().cancel()
        liveStill.animate().alpha(0f).setStartDelay(0).setDuration(Motion.real(STILL_FADE_MS)).setInterpolator(Motion.accelerate)
            .withEndAction {
                if (player != null) liveStill.visibility = View.INVISIBLE
                liveStill.alpha = 1f
            }.start()
    }

    private fun stopLive() {
        handler.removeCallbacks(liveLater)
        handler.removeCallbacks(hideStill)
        player?.stop()
        player = null
        liveStill.animate().cancel()
        liveStill.alpha = 1f
        liveStill.visibility = View.VISIBLE
    }

    // --- the carousel ----------------------------------------------------------------------------------

    private fun reload() {
        val keep = moving?.pkg ?: selected?.pkg
        val lists = AppRepository.load(this)
        systemItems = lists.system
        dockItems = lists.dock
        val c = CarouselAdapter(dockItems, onFocus = ::onSelect, onClick = ::launch, onLongClick = ::appMenu)
        carousel = c
        val keepAt = dockItems.indexOfFirst { it.pkg == keep }.coerceAtLeast(0)
        // the old tiles go now and focus lands anywhere for a moment: that mustn't change which app is selected
        focusTarget = dockItems.getOrNull(keepAt)?.pkg
        rvDock.adapter = c
        // a plain row (few apps) needs room at both ends to bring its first and last app to the middle
        rvDock.post {
            val pitch = resources.getDimensionPixelSize(R.dimen.tile_w) + 2 * resources.getDimensionPixelSize(R.dimen.tile_gap)
            val pad = if (c.endless) 0 else ((rvDock.width - pitch) / 2).coerceAtLeast(0)
            if (rvDock.paddingLeft != pad) rvDock.setPadding(pad, rvDock.paddingTop, pad, rvDock.paddingBottom)
        }
        val idx = keepAt
        selected = dockItems.getOrNull(idx)
        if (moving != null) {
            movePos = c.startFor(idx)
            dockLm.hiddenPos = movePos
        }
        if (moment != Moment.GOODBYE) focusDock(idx)
    }

    /** Centre item [index] under the selection frame and give it focus. */
    private fun focusDock(index: Int = dockItems.indexOfFirst { it.pkg == selected?.pkg }.coerceAtLeast(0)) {
        val c = carousel ?: return
        if (c.size == 0) return
        val pos = c.startFor(index)
        focusTarget = dockItems.getOrNull(index)?.pkg
        rvDock.post {
            val pitch = resources.getDimensionPixelSize(R.dimen.tile_w) + 2 * resources.getDimensionPixelSize(R.dimen.tile_gap)
            // a glide still under way (focus had landed on another tile first) would carry on from the new place and end beside the middle
            rvDock.stopScroll()
            dockLm.scrollToPositionWithOffset(pos, if (c.endless) (rvDock.width - pitch) / 2 else 0)
            focusWhenLaidOut(pos)
        }
    }

    /**
     * Focus the tile at [pos] once a layout has put it on screen. Right after a new list (an app moved, installed or
     * removed) it isn't there yet, and asking too early left focus on whatever tile Android picked instead.
     */
    private fun focusWhenLaidOut(pos: Int) {
        if (!rvDock.isLayoutRequested) dockLm.findViewByPosition(pos)?.let { if (!it.requestFocus()) focusTarget = null; return }
        rvDock.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                rvDock.viewTreeObserver.removeOnGlobalLayoutListener(this)
                val v = dockLm.findViewByPosition(pos)
                if (v == null || !v.requestFocus()) focusTarget = null
            }
        })
    }

    private fun onSelect(app: AppItem) {
        // focus passing through other tiles on its way to the one asked for (a new list, a scroll) changes nothing
        focusTarget?.let { t -> if (app.pkg != t) return else focusTarget = null }
        selected = app
        if (moving == null && navigating()) Sounds.tick()
    }

    /**
     * The app's window zooms out of its tile (the system's animation, on the compositor); coming back, the system
     * takes the app away over a Home that is already in place. Nothing of Home's moves either way: on this box a
     * heavy app starting or leaving takes everything for a second, and anything Home animated then would stutter.
     */
    private fun launch(app: AppItem) {
        Sounds.select()
        open(app.launch, tileRect(app.pkg))
    }

    /** Where [pkg]'s tile in the middle of the dock is on screen, as drawn (spotlight scale included). */
    private fun tileRect(pkg: String): android.graphics.RectF? {
        val loc = IntArray(2)
        rvDock.getLocationOnScreen(loc)
        val mid = loc[0] + rvDock.width / 2f
        var best: View? = null
        var bestD = Float.MAX_VALUE
        for (i in 0 until rvDock.childCount) {
            val v = rvDock.getChildAt(i) as? TileView ?: continue
            if (v.item?.pkg != pkg) continue
            val d = Math.abs(loc[0] + v.left + v.translationX + v.width / 2f - mid)
            if (d < bestD) { bestD = d; best = v }
        }
        val v = best ?: return null
        if (bestD > v.width / 2f) return null // it isn't the one in the spotlight
        val w = v.width * v.scaleX
        val h = v.height * v.scaleY
        val cx = loc[0] + v.left + v.translationX + v.width / 2f
        val cy = loc[1] + v.top + v.translationY + v.height / 2f
        return android.graphics.RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /** While an app is being moved, how to move it stands in the date's place ([text]); then the date comes back. */
    private fun showHint(text: String?) {
        if (text != null) moveHint.text = text
        val on = text != null
        if (Fx.reduced) { moveHint.alpha = if (on) 1f else 0f; dateText.alpha = if (on) 0f else 1f; return }
        if (on) moveHint.translationY = 7 * dp
        glide(moveHint, if (on) 1f else 0f, if (on) 0f else 7 * dp, 320, if (on) 80 else 0)
        glide(dateText, if (on) 0f else 1f, if (on) -7 * dp else 0f, 320, if (on) 0 else 80)
    }

    /**
     * Hold OK on an app: move it (Left and Right carry it, OK puts it down), uninstall it if you added it, take a
     * built-in one off the dock (it stays in TV OS settings > System apps), or see its info.
     */
    private fun appMenu(app: AppItem) = showMenu(app.label, {
        buildList {
            if (dockItems.size > 1) add(Row(getString(R.string.move)) { startMove(app) })
            add(Row(getString(R.string.restart)) { restartApp(app) })
            if (!app.system) {
                add(Row(getString(R.string.uninstall)) { open(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg))) })
            } else {
                add(Row(getString(R.string.remove_from_dock)) { AppRepository.hide(this@MainActivity, app.pkg); reload() })
            }
            add(Row(getString(R.string.app_info)) { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg))) })
        }
    }, above = dateText)

    /**
     * Hold OK > Restart: [app] is stopped completely through the box's own shell ([BoxShell]) and opened again,
     * fresh. Without the shell (network debugging off, or not allowed) its open screens are closed and it opens
     * again from the start; on Android 13 and older its background processes end too (Android 14 lets no app stop
     * another).
     */
    private fun restartApp(app: AppItem) {
        if (!app.pkg.matches(PKG_NAME)) return
        Sounds.select()
        BoxShell.connect(this, onAsk = ::askToAllowShell) { link ->
            if (link == null) reopen(app, stopped = false)
            else link.run("shell:am force-stop ${app.pkg}") { ok -> reopen(app, ok) }
        }
    }

    private fun reopen(app: AppItem, stopped: Boolean) {
        if (isDestroyed) return
        if (!stopped) {
            try { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(app.pkg) } catch (e: Exception) { }
        }
        Log.i(TAG, "restart ${app.label}: ${if (stopped) "stopped" else "its screens closed"}, opening it again")
        val from = if (resumed && selected?.pkg == app.pkg) tileRect(app.pkg) else null
        open(Intent(app.launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), from)
    }

    /** The TV is about to ask whether TV OS may use the box's shell: say what for. */
    private fun askToAllowShell() {
        Toast.makeText(this, R.string.allow_shell, Toast.LENGTH_LONG).show()
    }

    /**
     * TV OS settings > Restart: a short fade to black with the goodbye's chord, then the box restarts through its own
     * shell ([BoxShell]). Back during the fade keeps it on. Without the shell, Android's About page opens instead,
     * where Restart is.
     */
    private fun restartBox() {
        if (moment != Moment.NONE) return
        BoxShell.connect(this, onAsk = ::askToAllowShell) { link ->
            when {
                isDestroyed -> link?.close()
                link == null -> restartInSettings()
                moment != Moment.NONE -> link.close()
                else -> fadeToRestart(link)
            }
        }
    }

    private fun fadeToRestart(link: BoxShell.Link) {
        Log.i(TAG, "restart the box")
        if (ambientOn) dropAmbient()
        closeMenuNow()
        moment = Moment.GOODBYE
        restartLink = link
        Sounds.goodbye()
        blackout.animate().cancel()
        blackout.visibility = View.VISIBLE
        blackout.alpha = 0f
        blackout.animate().alpha(1f).setStartDelay(0).setDuration(if (Fx.reduced) 300 else RESTART_FADE_MS)
            .setInterpolator(Motion.accelerate).withEndAction {
                val l = restartLink ?: return@withEndAction
                restartLink = null
                l.run("reboot:") { ok ->
                    if (!ok) {
                        backFromRestart()
                        restartInSettings()
                    }
                }
            }.start()
    }

    private fun cancelRestart() {
        restartLink?.close()
        restartLink = null
        Sounds.back()
        backFromRestart()
    }

    private fun backFromRestart() {
        blackout.animate().cancel()
        blackout.animate().alpha(0f).setStartDelay(0).setDuration(450).setInterpolator(Motion.decelerate)
            .withEndAction { moment = Moment.NONE; focusDock() }.start()
    }

    private fun restartInSettings() {
        Toast.makeText(this, R.string.restart_in_settings, Toast.LENGTH_LONG).show()
        open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
    }

    /**
     * Pick [app] up: it floats in the middle of the dock at its usual size (nothing grows past the dock), its own
     * tile in the row is left empty under it, and the other apps dim a little.
     */
    private fun startMove(app: AppItem) {
        val pos = centrePos()
        if (pos == RecyclerView.NO_POSITION) return
        moving = app
        moveSince = SystemClock.uptimeMillis()
        movePos = pos
        val f = moveFloat ?: TileView(this).also { t ->
            t.isFocusable = false
            t.isClickable = false
            t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val lp = android.widget.FrameLayout.LayoutParams(
                resources.getDimensionPixelSize(R.dimen.tile_w), resources.getDimensionPixelSize(R.dimen.tile_h), Gravity.CENTER,
            )
            (rvDock.parent as ViewGroup).addView(t, lp)
            moveFloat = t
        }
        f.setArt(TileArt.peek(app.pkg))
        f.scaleX = CarouselLayoutManager.CENTER_SCALE
        f.scaleY = CarouselLayoutManager.CENTER_SCALE
        f.visibility = View.VISIBLE
        moveLanding = false
        Log.i(TAG, "move: picked up ${app.label}; order ${dockItems.joinToString(",") { it.label }}")
        dockLm.hiddenPos = pos
        dockLm.dimOthers = true
        dockLm.reshape()
        showHint(getString(R.string.moving_hint, app.label))
    }

    /** The adapter position of the tile in the middle of the dock (the focused one, or else the nearest). */
    private fun centrePos(): Int {
        rvDock.focusedChild?.let { return rvDock.getChildAdapterPosition(it) }
        val mid = rvDock.width / 2f
        var best = RecyclerView.NO_POSITION
        var bestD = Float.MAX_VALUE
        for (i in 0 until rvDock.childCount) {
            val v = rvDock.getChildAt(i)
            val d = Math.abs((v.left + v.right) / 2f - mid)
            if (d < bestD) { bestD = d; best = rvDock.getChildAdapterPosition(v) }
        }
        return best
    }

    /**
     * OK or Back while moving: put the app down. If the row is still gliding it lands first (showing its tile
     * mid-glide would jump), unless Home is going away ([now]).
     */
    private fun endMove(now: Boolean = false) {
        if (moving == null) return
        if (!now && !Fx.reduced && rvDock.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
            if (!moveLanding) {
                moveLanding = true
                Sounds.select()
                // the row's scroll listener puts it down when the glide ends; this only if that never comes
                handler.postDelayed(landMove, MOVE_STEP_MS + 240)
            }
            return
        }
        if (!now && !moveLanding) Sounds.select()
        putDown()
    }

    private fun putDown() {
        handler.removeCallbacks(landMove)
        moveLanding = false
        val app = moving ?: return
        rvDock.stopScroll()
        // exactly in the middle (a glide cut short leaves it a little off), so its tile shows where the app floats
        dockLm.findViewByPosition(movePos)?.let { v ->
            val dx = (v.left + v.right) / 2 - rvDock.width / 2
            if (dx != 0) rvDock.scrollBy(dx, 0)
        }
        moving = null
        movePos = -1
        dockLm.hiddenPos = -1
        dockLm.dimOthers = false
        dockLm.reshape()
        moveFloat?.let { it.visibility = View.GONE; it.setArt(null) }
        showHint(null)
        Log.i(TAG, "move: put down; order ${dockItems.joinToString(",") { it.label }}")
    }

    /**
     * Left or Right while moving: the app trades places with its neighbour at once (saved), and the row glides one
     * place under it, the same glide as any step along the dock; the neighbour passes behind the floating app to
     * its other side as it goes (see [CarouselLayoutManager.hiddenPos]). What's drawn depends only on where the row
     * is, so the swap itself changes nothing on screen, nothing reloads when a step ends, and quick presses carry
     * the glide on from wherever it is.
     */
    private fun moveApp(app: AppItem, delta: Int) {
        val c = carousel ?: return
        if (movePos < 0 || c.size < 2) return
        val (i, j) = AppRepository.move(this, app.pkg, delta, dockItems, wrap = c.endless) ?: return
        Sounds.tick()
        c.swap(i, j)
        dockItems = c.apps
        Log.i(TAG, "move: ${app.label} to place ${j + 1} of ${c.size}")
        selected = app
        redrawSwapped(c, i, j)
        movePos += delta
        dockLm.hiddenPos = movePos
        dockLm.reshape()
        val v = dockLm.findViewByPosition(movePos) ?: return
        if (Fx.reduced) rvDock.scrollBy((v.left + v.right) / 2 - rvDock.width / 2, 0)
        // focus follows the app's own tile; bringing a focused tile to the middle is the dock's usual glide
        focusTarget = app.pkg
        if (!v.requestFocus()) focusTarget = null
    }

    /**
     * After two apps (list indexes [i] and [j]) trade places: the tiles on screen showing either are bound again
     * now, so this frame already shows the new order, and the adapter is told so the tiles RecyclerView keeps just
     * off screen are redone too.
     */
    private fun redrawSwapped(c: CarouselAdapter, i: Int, j: Int) {
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        for (k in 0 until rvDock.childCount) {
            val v = rvDock.getChildAt(k) as? TileView ?: continue
            val pos = rvDock.getChildAdapterPosition(v)
            if (pos == RecyclerView.NO_POSITION) continue
            lo = minOf(lo, pos)
            hi = maxOf(hi, pos)
            val now = c.itemAt(pos)
            if (v.item?.pkg != now.pkg) c.onBindViewHolder(rvDock.getChildViewHolder(v) as CarouselAdapter.VH, pos)
        }
        if (lo > hi) return
        for (pos in (lo - CACHE_MARGIN).coerceAtLeast(0)..(hi + CACHE_MARGIN)) {
            val k = pos % c.size
            if (k == i || k == j) c.notifyItemChanged(pos)
        }
    }

    /**
     * Back from an app, on a box with memory to spare: the dock and the date rise and fade into place under the system's own
     * close animation. Only they do, and only for a moment: an app on its way out needs the box for itself, and anything
     * more here made its leaving less smooth. (On a 1.5 GB box even this is too much, so there Home is simply in place.)
     */
    private fun enterFromApp() {
        if (!roomy || Fx.reduced || moment != Moment.NONE || blackout.alpha > 0.5f || ambientOn || onboarding.showing || menu != null) return
        bottom.animate().cancel()
        bottom.alpha = 0f
        bottom.translationY = 16f * dp
        glide(bottom, 1f, 0f, 280, 20, Motion.emphasized)
    }

    // --- glass menus -----------------------------------------------------------------------------------

    /** A menu row: an action, a section label (no action), or a choice / toggle that keeps the menu open. */
    private class Row(val label: String, val checked: Boolean = false, val keepOpen: Boolean = false, val icon: Int = 0, val action: (() -> Unit)?)

    private fun header(label: String) = Row(label, action = null)

    /** The open menu: its view in [R.id.menuLayer], which pill it hangs from (-1 left, 1 right, 0 neither), what Back
     *  does, and where focus goes back to. */
    private class OpenMenu(val view: View, val side: Int, val back: () -> Unit, val returnFocus: View?) {
        var closing = false
    }

    /** While one menu gives way to another: where focus was before the first. */
    private var cameFrom: View? = null
    private val menuLayer by lazy { findViewById<android.widget.FrameLayout>(R.id.menuLayer) }

    /**
     * Put [v] up as the open menu: under the left (-1) or right (1) pill as a panel, otherwise in the middle. Home's own
     * focus is held back.
     */
    private fun mountMenu(v: View, side: Int, above: View? = null, back: () -> Unit): OpenMenu {
        val returnFocus = menu?.returnFocus ?: cameFrom ?: currentFocus
        closeMenuNow(restoreFocus = false)
        val lp = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (side != 0) {
                width = resources.getDimensionPixelSize(R.dimen.panel_w)
                if (v.layoutParams?.height ?: 0 > 0) height = v.layoutParams.height
                gravity = Gravity.TOP or if (side < 0) Gravity.START else Gravity.END
                topMargin = resources.getDimensionPixelSize(R.dimen.panel_top)
                marginStart = (48 * dp).toInt()
                marginEnd = (48 * dp).toInt()
            } else if (above != null) {
                // just above [above] (the date over the dock), so it stays readable
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                val a = IntArray(2)
                val l = IntArray(2)
                above.getLocationInWindow(a)
                menuLayer.getLocationInWindow(l)
                bottomMargin = (menuLayer.height - (a[1] - l[1]) + 14 * dp).toInt().coerceAtLeast(0)
            } else {
                gravity = Gravity.CENTER
            }
        }
        menuLayer.addView(v, lp)
        for (g in pills + home) g.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        return OpenMenu(v, side, back, returnFocus).also { menu = it; makeWay(true, side) }
    }

    /**
     * The clock makes way for a menu, which opens over it: it sinks behind the mountains, and rises again afterwards. A
     * panel under a pill ([side]) reaches down past the end of the date, so the date steps aside with it.
     */
    private fun makeWay(open: Boolean, side: Int) {
        if (moment != Moment.NONE || ambientOn) return
        if (open) clock.sink(1f, 620) else clock.sink(0f, 950, 80)
        if (moving == null) { if (open && side != 0) glide(dateText, 0f, 7 * dp, 300) else glide(dateText, 1f, 0f, 480, 170) }
    }

    /**
     * Close the open menu with its own motion, then [then] (which may open another; if not, focus goes back where it was,
     * or to the dock if [toDock]).
     */
    private fun closeMenu(toDock: Boolean = false, then: () -> Unit = {}) {
        val m = menu ?: return then()
        if (m.closing) return
        m.closing = true
        fun done() {
            if (menu === m) closeMenuNow(restoreFocus = false)
            // a page opened from this one goes back to where this one was opened from
            cameFrom = m.returnFocus
            then()
            cameFrom = null
            if (menu == null) { if (toDock) focusDock() else (m.returnFocus?.takeIf { it.isAttachedToWindow } ?: rvDock).requestFocus() }
        }
        if (Fx.reduced) { done(); return }
        makeWay(false, m.side)
        // on a cached layer: the panel is drawn once and only faded and scaled
        m.view.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f).translationY(if (m.side != 0) -8 * dp else 6 * dp).setStartDelay(0)
            .setDuration(Motion.real(190)).setInterpolator(Motion.accelerate).withLayer().withEndAction { done() }.start()
    }

    /** Take the open menu down at once (no animation); focus goes back where it was unless another menu follows. */
    private fun closeMenuNow(restoreFocus: Boolean = true) {
        val m = menu ?: return
        menu = null
        m.view.animate().cancel()
        menuLayer.removeView(m.view)
        weatherOpen = null
        makeWay(false, m.side)
        for (g in pills + home) g.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        if (restoreFocus) (m.returnFocus?.takeIf { it.isAttachedToWindow } ?: rvDock).requestFocus()
    }

    /**
     * One glass menu for everything: hold-OK options (centred) and the TV OS settings panel and its pages (top right).
     * Long lists scroll inside the glass. [rows] is read again after a keep-open row runs, so ticks stay current.
     * Back from a sub-page returns to [parent].
     */
    private fun showMenu(title: String, rows: () -> List<Row>, panel: Boolean = false, parent: (() -> Unit)? = null, above: View? = null) {
        val glass = layoutInflater.inflate(R.layout.dialog_menu, menuLayer, false) as GlassFrame
        glass.findViewById<TextView>(R.id.menuTitle).text = title
        val list = glass.findViewById<LinearLayout>(R.id.menuRows)
        val scroll = glass.findViewById<ScrollView>(R.id.menuScroll)
        // where the list goes on, its last row fades out instead of being cut off
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength((30 * dp).toInt())
        val shownAt = SystemClock.uptimeMillis()
        var shown = emptyList<Row>()

        fun fill(focusAt: Int) {
            list.removeAllViews()
            var first: View? = null
            val now = rows()
            shown = now
            now.forEachIndexed { n, row ->
                val action = row.action
                val v = if (action == null) sectionView(row.label) else rowView(row, shownAt) {
                    Sounds.select()
                    if (row.keepOpen) {
                        action()
                        refresh(n)
                    } else {
                        closeMenu(then = action)
                    }
                }
                list.addView(v)
                if (action != null && first == null) first = v
                if (n == focusAt) v.post { v.requestFocus() }
            }
            if (focusAt < 0) first?.requestFocus()
            val maxH = if (panel) {
                // end above the dock: what the panel covers is redrawn on every frame of its motion
                val dockTop = GlassFrame.place(findViewById(R.id.shelfGlass))[1]
                (dockTop - resources.getDimension(R.dimen.panel_top) - 80 * dp).toInt().coerceAtLeast((160 * dp).toInt())
            } else {
                (resources.displayMetrics.heightPixels * 0.80f).toInt()
            }
            list.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            scroll.layoutParams = scroll.layoutParams.apply {
                height = if (list.measuredHeight > maxH) maxH else ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
        // after a toggle, change just the rows that changed, in place: no rebuild, no jump of focus
        refreshRows = { focusAt ->
            val now = rows()
            if (now.size != shown.size || now.indices.any { (now[it].action == null) != (shown[it].action == null) }) {
                fill(focusAt)
            } else {
                now.forEachIndexed { n, row ->
                    val old = shown[n]
                    if (row.action != null && (row.label != old.label || row.checked != old.checked)) {
                        (list.getChildAt(n) as? TextView)?.apply {
                            text = row.label
                            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, if (row.checked) getDrawable(R.drawable.ic_check) else null, null)
                        }
                    }
                }
                shown = now
            }
        }
        val side = if (panel) 1 else 0
        mountMenu(glass, side, above) {
            Sounds.back()
            closeMenu { parent?.invoke() }
        }
        fill(-1)
        Sounds.menu()
        popIn(glass, side)
    }

    /** Set by the open menu: update its rows after a keep-open row ran. */
    private var refreshRows: ((Int) -> Unit)? = null

    private fun refresh(focusAt: Int) { refreshRows?.invoke(focusAt) }

    private fun rowView(row: Row, shownAt: Long, click: () -> Unit) = TextView(this).apply {
        text = row.label
        setTextColor(Color.WHITE)
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setSingleLine()
        setPadding((14 * dp).toInt(), (9 * dp).toInt(), (14 * dp).toInt(), (9 * dp).toInt())
        isFocusable = true
        isClickable = true
        isSoundEffectsEnabled = false
        background = rowBackground()
        if (row.checked) setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, getDrawable(R.drawable.ic_check), null)
        if (row.icon != 0) {
            val size = (22 * dp).toInt()
            setCompoundDrawablesRelative(null, null, getDrawable(row.icon)?.apply { setBounds(0, 0, size, size) }, null)
        }
        setOnClickListener { click() }
        setOnFocusChangeListener { _, f -> if (f && SystemClock.uptimeMillis() - shownAt > 200) Sounds.tick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun rowBackground(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), SquircleDrawable(14 * dp, fill = 0x40FFFFFF, stroke = 0xE6FFFFFF.toInt(), strokeWidth = 1.5f * dp))
        addState(IntArray(0), ColorDrawable(Color.TRANSPARENT))
    }

    private fun sectionView(label: String) = TextView(this).apply {
        text = label.uppercase()
        setTextColor(0x99FFFFFF.toInt())
        textSize = 10.5f
        letterSpacing = 0.16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (4 * dp).toInt())
    }

    /**
     * A panel grows down out of its pill, an app's options up from over the dock: quickly at first, then settling. On a
     * cached hardware layer: the panel and its rows are drawn once, then only scaled and faded.
     */
    private fun popIn(v: View, side: Int) {
        if (Fx.reduced) return
        v.alpha = 0f
        v.post {
            val pill = (if (side < 0) weatherPill else menuPill).width / 2f
            v.pivotX = when { side < 0 -> pill; side > 0 -> v.width - pill; else -> v.width / 2f }
            v.pivotY = if (side != 0) 0f else v.height.toFloat()
            v.scaleX = 0.9f
            v.scaleY = 0.9f
            v.translationY = (if (side != 0) -12 else 10) * dp
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(0).setDuration(Motion.real(340)).setInterpolator(Motion.emphasized)
                .withLayer().start()
        }
    }

    // --- the voice controls ------------------------------------------------------------------------------------

    /** The voice controls showing on Home itself (see [voiceHere]). */
    private var voice: VoiceControl? = null

    /** TV OS settings > Voice control: the same as the remote's voice button. The first time, the TV asks about the microphone. */
    private fun startVoice() {
        if (Build.VERSION.SDK_INT < 23) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), ASK_MIC)
            return
        }
        if (!VoiceService.isOurs(this) || !showAssist(Bundle())) voiceHere()
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, answers: IntArray) {
        super.onRequestPermissionsResult(code, asked, answers)
        if (code == ASK_MIC && answers.firstOrNull() == PackageManager.PERMISSION_GRANTED) handler.postDelayed({ startVoice() }, 400)
    }

    /** The voice controls on Home itself, where TV OS isn't the TV's assistant. [said]: as if it had been said. */
    private fun voiceHere(said: String? = null) {
        // one bar at a time: asked again while it is up (or on its way out), the same one starts over
        val v = voice ?: VoicePanel(this).let { panel ->
            panel.glass(VoicePanel.strip())
            menuLayer.addView(panel, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            VoiceControl(this, panel) { menuLayer.removeView(panel); voice = null }.also { voice = it }
        }
        if (said == null) v.start() else v.hear(said)
    }

    // --- TV OS settings panel (the right pill) ---------------------------------------------------------------

    private fun settingsPanel() = showMenu(getString(R.string.app_name), {
        buildList {
            // the voice controls open the list in the heading's place, so the panel still ends on a whole row
            if (voiceWorks()) add(Row(getString(R.string.voice_control), icon = R.drawable.ic_mic) { startVoice() })
            else add(header(getString(if (FireOs.isFireTv(this@MainActivity)) R.string.sec_fire_tv else R.string.sec_system)))
            // what is still missing for the Home button, set up from here
            val c = this@MainActivity
            if (!HomeApp.isOurs(c) && !HomeApp.buttonsOn(c)) {
                if (HomeApp.canAsk(c)) add(Row(getString(R.string.set_home)) { if (!HomeApp.ask(c)) toast(R.string.cant_open) })
            }
            if (!HomeApp.buttonsOn(c) && HomeApp.canAskButtons(c)) add(Row(getString(R.string.set_buttons)) { HomeApp.askButtons(c) })
            add(Row(getString(R.string.settings)) { openSettings() })
            add(Row(getString(R.string.wifi)) { open(Intent(Settings.ACTION_WIFI_SETTINGS)) })
            FireOs.quickMenu(this@MainActivity)?.let { quick -> add(Row(getString(R.string.quick_menu)) { open(quick) }) }
            HomeApp.other(c)?.let { home -> add(Row(getString(R.string.other_home)) { open(home) }) }
            add(Row(getString(R.string.restart)) { restartBox() })
            add(header(getString(R.string.app_name)))
            add(Row(getString(Look.label(Look.now(c))), keepOpen = true) { showLook(Look.next(c)) })
            add(Row(getString(R.string.start_screensaver)) { handler.postDelayed({ if (canAmbient()) enterAmbient() }, 150) })
            add(Row(getString(R.string.system_apps, systemItems.size)) { systemAppsMenu() })
            add(Row(getString(if (Sounds.enabled) R.string.sounds_on else R.string.sounds_off), keepOpen = true) { toggleSounds() })
            add(Row(getString(if (Weather.enabled) R.string.weather_on else R.string.weather_off), keepOpen = true) { toggleWeather() })
            if (Weather.enabled) add(Row(weatherPlaceLabel()) { weatherPlaceMenu() })
            add(Row(getString(if (Fx.reduced) R.string.effects_reduced else R.string.effects_full)) { toggleEffects() })
            add(Row(getString(R.string.edit_profile)) { beginOnboarding(tour = false) })
            add(Row(getString(R.string.replay_tour)) { beginOnboarding(tour = true) })
        }
    }, panel = true)

    /** The system's Settings, grown from the pill. On Fire TV, Amazon's grid opened directly (see [FireOs]). */
    private fun openSettings() {
        try {
            startActivity(FireOs.settings(this), launchOptions())
        } catch (e: Exception) {
            open(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun systemAppsMenu() = showMenu(getString(R.string.system_apps_title), {
        buildList {
            if (AppRepository.hidden(this@MainActivity).isNotEmpty()) {
                add(Row(getString(R.string.restore_dock_apps)) { AppRepository.unhideAll(this@MainActivity); reload() })
            }
            systemItems.forEach { app -> add(Row(app.label) { open(app.launch) }) }
        }
    }, panel = true, parent = ::settingsPanel)

    private fun toast(words: Int) = Toast.makeText(this, words, Toast.LENGTH_SHORT).show()

    /** Another look (see [Look]): its picture at once, and everything made of glass eases over to it. */
    private fun showLook(look: String) {
        if (look == Look.now(this) && Live.key(this) == shownKey) { Look.choose(this, look); return }
        Look.choose(this, look)
        stopLive()
        loadStill()
        sky.update(animate = false)
        Live.ensure(this) { startLive() }
    }

    private fun toggleSounds() {
        Sounds.enabled = !Sounds.enabled
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putBoolean("sounds", Sounds.enabled).apply()
    }

    private fun toggleEffects() {
        Fx.reduced = !Fx.reduced
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putBoolean("reduced", Fx.reduced).apply()
        stopLive()
        recreate()
    }

    // --- weather -------------------------------------------------------------------------------------------

    /** The weather pill, the veil over the scenery and, if it is open, the weather page, for [n]. */
    private fun showWeather(n: Weather.Now?) {
        sky.update(animate = true)
        weatherPill.visibility = if (Weather.enabled) View.VISIBLE else View.GONE
        findViewById<ImageView>(R.id.wxIcon).setImageResource(if (n == null) R.drawable.ic_wx_cloud else Weather.icon(n))
        findViewById<TextView>(R.id.wxTemp).text = if (n == null) "–°" else Weather.temp(n.tempC)
        btnWeather.contentDescription = if (n == null) getString(R.string.weather) else "${getString(R.string.weather)}: ${Weather.temp(n.tempC)}, ${Weather.words(this, n)}"
        if (n != null && Weather.enabled) Backdrop.work(quick = false) { WeatherPage.Sheets.of(this, n) }
        weatherOpen?.invoke(n)
    }

    /** The weather pill's page: now and the coming hours, the week, the details (see [WeatherPage]). */
    private fun weatherPanel() {
        val glass = layoutInflater.inflate(R.layout.weather_page, menuLayer, false) as GlassFrame
        val page = glass.findViewById<WeatherPage>(R.id.wxPage)
        val fill = { n: Weather.Now? ->
            page.bind(n)
            // just the city: a place chosen by hand is "city, region", too long for the line
            glass.findViewById<TextView>(R.id.wxPlace).text = Weather.place(this)?.substringBefore(',') ?: getString(R.string.wx_here)
            glass.findViewById<TextView>(R.id.wxUpdated).text =
                n?.let { getString(R.string.wx_updated, android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(it.at))) } ?: ""
        }
        fill(Weather.now)
        mountMenu(glass, -1) {
            Sounds.back()
            closeMenu()
        }
        weatherOpen = fill
        Sounds.menu()
        popIn(glass, -1)
        page.requestFocus()
        Weather.refresh(this)
    }

    private fun toggleWeather() {
        Weather.enabled = !Weather.enabled
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putBoolean("weather", Weather.enabled).apply()
        if (Weather.enabled) Weather.refresh(this, force = true)
        showWeather(Weather.now)
    }

    private fun weatherPlaceLabel(): String {
        val place = Weather.place(this)
        return when {
            Weather.chosen(this) && place != null -> getString(R.string.weather_place, place)
            place != null -> getString(R.string.weather_place_auto, place)
            else -> getString(R.string.weather_place_auto_unknown)
        }
    }

    /** Type a city or ZIP code (the TV's keyboard opens), or leave it empty to find the place automatically. */
    private fun weatherPlaceMenu() {
        val glass = layoutInflater.inflate(R.layout.dialog_menu, menuLayer, false) as GlassFrame
        glass.findViewById<TextView>(R.id.menuTitle).text = getString(R.string.weather_place_title)
        val list = glass.findViewById<LinearLayout>(R.id.menuRows)
        list.addView(TextView(this).apply {
            text = getString(R.string.weather_place_hint)
            setTextColor(0xB3FFFFFF.toInt())
            textSize = 12.5f
            setPadding((14 * dp).toInt(), (2 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        })
        val field = EditText(this).apply {
            setText(if (Weather.chosen(this@MainActivity)) Weather.place(this@MainActivity) else "")
            hint = getString(R.string.weather_place_field)
            background = getDrawable(R.drawable.menu_row)
            setTextColor(Color.WHITE)
            setHintTextColor(0x80FFFFFF.toInt())
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSoundEffectsEnabled = false
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        list.addView(field)
        field.setOnEditorActionListener { _, id, ev ->
            val enter = ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN
            if (id != EditorInfo.IME_ACTION_DONE && id != EditorInfo.IME_ACTION_GO && !enter) return@setOnEditorActionListener false
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(field.windowToken, 0)
            Sounds.select()
            closeMenuNow()
            Weather.choose(this, field.text.toString()) { name ->
                val msg = when {
                    name == null -> getString(R.string.weather_not_found)
                    name.isEmpty() -> getString(R.string.weather_auto)
                    else -> getString(R.string.weather_found, name)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            true
        }
        mountMenu(glass, 1) {
            Sounds.back()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(field.windowToken, 0)
            closeMenuNow(restoreFocus = false)
            settingsPanel()
        }
        Sounds.menu()
        popIn(glass, 1)
        field.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field, 0)
    }

    // --- plumbing ---------------------------------------------------------------------------------------

    /**
     * Apps zoom out of the tile (or pill) that launched them, from [from] (on screen) when given: the system's own
     * animation of the app's real window, so it costs Home nothing and runs at the compositor's pace.
     */
    private fun launchOptions(from: android.graphics.RectF? = null): Bundle? {
        if (Fx.reduced) return null
        if (from != null) {
            return ActivityOptions.makeScaleUpAnimation(window.decorView, from.left.toInt(), from.top.toInt(), from.width().toInt(), from.height().toInt()).toBundle()
        }
        val src = currentFocus ?: return null
        return ActivityOptions.makeScaleUpAnimation(src, 0, 0, src.width, src.height).toBundle()
    }

    private fun open(intent: Intent, from: android.graphics.RectF? = null) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), launchOptions(from))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.cant_open, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        HomeState.inView = true
        startedAt = SystemClock.uptimeMillis()
        liveFrom = if (wasStopped) startedAt + LIVE_AFTER_APP_MS else 0L
        // another time of day than when Home was last in view, or a photo put on (or taken off) the TV
        if (Live.key(this) != shownKey) {
            stopLive()
            loadStill()
            Live.ensure(this) { startLive() }
        }
        startLive()
        sky.update(animate = false)
        if (wasStopped) { wasStopped = false; enterFromApp() }
        BoxShell.refresh(this) // once a day at most, so the TV's permission for Restart doesn't lapse
        loadProfile() // a photo put on the TV since the last visit shows up
        Weather.refresh(this)
        handler.postDelayed(rotate, untilNextTurn())
    }

    override fun onStop() {
        started = false
        HomeState.inView = false
        voice?.close(now = true)
        stopLive()
        Live.preview = null
        SkyScene.preview = null
        handler.removeCallbacks(rotate)
        endMove(now = true)
        wasStopped = true
        // an entrance cut short: everything back in its place for next time
        if (moment == Moment.NONE && !ambientOn) rest()
        super.onStop()
    }

    /** Brought back by the Home key: close any menu, finish a greeting, and keep the selected app centred. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        when (intent.getStringExtra(REMOTE_EXTRA)) {
            "off" -> { remoteOff(); return }
            "settings" -> { remoteSettings(); return }
            // asked for by voice, from anywhere
            "weather" -> { handler.postDelayed({ if (resumed && menu == null && !ambientOn && moment == Moment.NONE && Weather.enabled) weatherPanel() }, 450); return }
            "screensaver" -> { handler.postDelayed({ if (canAmbient()) enterAmbient() }, 600); return }
            "voice" -> { startVoice(); return }
        }
        // check the box shell's sign-in without any prompt (see BoxShell.check)
        if (intent.getBooleanExtra("shellcheck", false)) {
            BoxShell.check(this)
            return
        }
        // preview a time of day (dawn, day, dusk, night) and the weather (fine, cloud, rain, storm, fog, snow) until
        // Home is left: adb shell am start -n dev.tvos.launcher/.MainActivity --es look dusk --es weather rain
        intent.getStringExtra("look")?.let { look ->
            Live.preview = look.takeIf { it in Live.LOOKS }
            SkyScene.preview = intent.getStringExtra("weather")
            handler.postDelayed({ turnScene(); sky.update(animate = true) }, 300)
            return
        }
        // as if something had been said to the remote: adb shell am start -n dev.tvos.launcher/.MainActivity --es say "open\ netflix"
        intent.getStringExtra("say")?.let { voiceHere(it); return }
        // preview the screensaver now: adb shell am start -n dev.tvos.launcher/.MainActivity --ez ambient true
        if (intent.getBooleanExtra("ambient", false)) {
            handler.postDelayed({ if (canAmbient()) enterAmbient() }, 600)
            return
        }
        if (onboarding.showing) return
        endMove(now = true)
        if (menu != null) { closeMenu(toDock = true); return }
        if (moment == Moment.HELLO) finishHello()
        if (moment != Moment.GOODBYE) focusDock()
    }

    /** The remote's star button (from anywhere): the goodbye, then off, as holding Back on Home does. */
    private fun remoteOff() {
        if (onboarding.showing || moment == Moment.GOODBYE) return
        endMove(now = true)
        closeMenuNow()
        if (moment == Moment.HELLO) finishHello()
        // Home may only just have come to the front: let it settle for a beat first
        handler.postDelayed({ if (moment != Moment.GOODBYE) playGoodbye() }, 300)
    }

    /** The remote's settings button on Home: the options for the app in the middle, or TV OS settings elsewhere. */
    private fun remoteSettings() {
        lastInputAt = SystemClock.uptimeMillis()
        if (onboarding.showing || moment != Moment.NONE) return
        // like any key, it first wakes Home's screensaver
        if (ambientOn) { exitAmbient(); return }
        if (moving != null) { endMove(); return }
        if (menu != null) { closeMenu(); return }
        val app = selected
        if (rvDock.hasFocus() && app != null) appMenu(app) else settingsPanel()
    }

    // Back on Home has nowhere to go; it only steps back through the welcome flow.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (onboarding.showing) onboarding.onBack()
    }

    companion object {
        /** How far down (dp) the dock and the date go when they leave, and how far up the pills. */
        private const val DOWN = 56f
        private const val UP = 22f
        /** Where the greeting and the goodbye stand, down the screen. */
        private const val HERO_Y = 0.46f
        /** One time of day easing into the next while Home is in view. */
        private const val SCENE_FADE_MS = 2500L
        /** One step of moving an app: as long as a normal step along the dock. */
        private const val MOVE_STEP_MS = 260L
        /** Moving an app: tiles this many places beyond those on screen are redone too (RecyclerView keeps a few). */
        private const val CACHE_MARGIN = 6
        /** TV OS settings > Restart: the fade to black before the box restarts (Back during it keeps the box on). */
        private const val RESTART_FADE_MS = 1100L
        /** What a package name can be made of (it goes into a shell command). */
        private val PKG_NAME = Regex("[A-Za-z0-9._]+")
        /** After the video's first frame, the background's still waits this long, then fades out over [STILL_FADE_MS]. */
        private const val STILL_HOLD_MS = 120L
        private const val STILL_FADE_MS = 450L
        private const val ASK_MIC = 7
        /**
         * Set by PowerService when the remote's star ("off") or settings ("settings") button is pressed, and by the voice
         * controls ("off", "weather", "screensaver").
         */
        const val REMOTE_EXTRA = "remote"
        private const val HERO_SCALE = 2.7f
        /**
         * After a wake, when the greeting starts, counted from the screen coming on. Measured on one TV: it
         * reports itself on over HDMI-CEC 2.5-4.5 s after the box wakes it, and its picture follows a moment later.
         */
        private const val TV_WARMUP_MS = 4000L
        private const val TAG = "TvOs"
        /** After a wake, the TV's HDMI link holds this long before the greeting rises (its picture follows the link). */
        private const val TV_SETTLE_MS = 1500L
        /** ...but the greeting never waits longer than this after a wake. */
        private const val TV_MAX_MS = 9000L
        /** After a wake: the chime this long into the greeting, and the glide home this long into it. */
        private const val WAKE_CHIME_MS = 900L
        private const val WAKE_HOLD_MS = 3800L
        /** How much larger the date and the weather are in the screensaver (ambient_panel.xml matches it). */
        private const val DATE_BIG = 1.75f
        private const val WEATHER_BIG = 1.8f
        /** Room around each line's picture for its shadow (in Home's pixels). */
        private const val LINE_PAD = 12f
        /** After a wake, the live video starts this long after Home shows (the HDMI link settles first). */
        private const val LIVE_AFTER_WAKE_MS = 3500L
        /** Back from an app, it starts this long after Home shows: when the app is gone. */
        private const val LIVE_AFTER_APP_MS = 650L
        /** Holding Back on Home this long turns the TV off with the goodbye. */
        private const val HOLD_OFF_MS = 900L
        private const val ROTATE_MS = 10 * 60 * 1000L
    }
}
