package dev.tvos.launcher

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The saved profile: a name and one of [COLORS] for the circle top right on Home. */
object Profile {
    val COLORS = intArrayOf(
        0xFF6C8CFF.toInt(), 0xFF8E7CFF.toInt(), 0xFFE56B9A.toInt(), 0xFFF2705A.toInt(),
        0xFFF2A93B.toInt(), 0xFF4FBF8B.toInt(), 0xFF38B6C9.toInt(), 0xFF8A94A8.toInt(),
    )

    private fun prefs(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    fun done(c: Context) = prefs(c).getBoolean("onboarded", false)
    fun name(c: Context) = prefs(c).getString("profile_name", "").orEmpty().ifEmpty { c.getString(R.string.default_profile_name) }
    fun colorIndex(c: Context) = prefs(c).getInt("profile_color", 0).coerceIn(0, COLORS.lastIndex)
    fun save(c: Context, name: String, color: Int) =
        prefs(c).edit().putString("profile_name", name.trim()).putInt("profile_color", color).putBoolean("onboarded", true).apply()

    /**
     * A name put on the TV (profile-name.txt in TV OS's files folder, copied there by the setup script, never part
     * of the app): taken in once as the profile name, then the file goes (Edit profile changes the name from then on).
     */
    fun importName(c: Context) {
        val f = java.io.File(c.getExternalFilesDir(null) ?: return, "profile-name.txt")
        if (!f.exists()) return
        val name = try { f.readText().trim().take(40) } catch (e: Exception) { "" }
        if (name.isNotEmpty()) prefs(c).edit().putString("profile_name", name).apply()
        f.delete()
    }
}

/**
 * First-run flow over Home: welcome, the look, name, icon, what the Home button needs (where something is still missing), three tour
 * pages, done. Also reachable from TV OS settings.
 */
class Onboarding(private val a: Activity, private val onLook: (String) -> Unit, private val onFinish: () -> Unit) {
    private val root = a.findViewById<View>(R.id.onboarding)
    private val dots = a.findViewById<LinearLayout>(R.id.obDots)
    private val icon = a.findViewById<ImageView>(R.id.obIcon)
    private val key = a.findViewById<TextView>(R.id.obKey)
    private val nameField = a.findViewById<EditText>(R.id.obName)
    private val avatars = a.findViewById<LinearLayout>(R.id.obAvatars)
    private val looks = a.findViewById<LinearLayout>(R.id.obLooks)
    private val cards = ArrayList<ImageView>()
    private val lookNames = listOf(Look.LAKE, Look.PHOTO)
    private val title = a.findViewById<TextView>(R.id.obTitle)
    private val body = a.findViewById<TextView>(R.id.obBody)
    private val back = a.findViewById<TextView>(R.id.obBack)
    private val next = a.findViewById<TextView>(R.id.obNext)
    private val skip = a.findViewById<TextView>(R.id.obSkip)
    private val dp = a.resources.displayMetrics.density
    private val swatches = ArrayList<TextView>()
    private var step = 0
    private var picked = 0
    private var tourOnly = false

    val showing get() = root.visibility == View.VISIBLE

    init {
        icon.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 14 * dp)
        }
        icon.clipToOutline = true
        repeat(STEPS) {
            dots.addView(View(a).apply {
                layoutParams = LinearLayout.LayoutParams((8 * dp).toInt(), (8 * dp).toInt()).apply { marginStart = (4 * dp).toInt(); marginEnd = (4 * dp).toInt() }
            })
        }
        Profile.COLORS.forEachIndexed { n, _ ->
            val v = TextView(a).apply {
                layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply { marginStart = (5 * dp).toInt(); marginEnd = (5 * dp).toInt() }
                gravity = Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt()); textSize = 18f
                isFocusable = true; isClickable = true
                nextFocusDownId = R.id.obNext
                setOnClickListener { picked = n; paintSwatches() }
                setOnFocusChangeListener { _, f -> if (f) { picked = n; paintSwatches() } }
            }
            swatches.add(v); avatars.addView(v)
        }
        lookNames.forEachIndexed { n, look ->
            val v = ImageView(a).apply {
                layoutParams = LinearLayout.LayoutParams((166 * dp).toInt(), (96 * dp).toInt()).apply { marginStart = (8 * dp).toInt(); marginEnd = (8 * dp).toInt() }
                setPadding((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt())
                scaleType = ImageView.ScaleType.FIT_XY
                isFocusable = true; isClickable = true
                nextFocusDownId = R.id.obNext
                setOnClickListener { pick(n) }
                setOnFocusChangeListener { _, f -> if (f) pick(n) }
            }
            cards.add(v); looks.addView(v)
        }
        nameField.nextFocusDownId = R.id.obNext
        next.setOnClickListener { if (step == HOME) HomeApp.ask(a) else if (step == KEYS) HomeApp.askButtons(a); go(1) }
        back.setOnClickListener { go(-1) }
        skip.setOnClickListener { if (step == HOME || step == KEYS) go(1) else finish() }
        nameField.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { go(1); true } else false }
    }

    /** [tour] true replays only the three tour pages and leaves the profile alone. */
    fun start(tour: Boolean = false) {
        picked = Profile.colorIndex(a)
        nameField.setText(Profile.name(a))
        tourOnly = tour
        root.visibility = View.VISIBLE
        step = if (tour) TOUR_FIRST else 0
        render()
    }

    fun onBack() { if (step > (if (tourOnly) TOUR_FIRST else 0)) go(-1) }

    private fun go(d: Int) {
        hideIme()
        if (d > 0 && step == STEPS - 1) { finish(); return }
        step = (step + d).coerceIn(0, STEPS - 1)
        // nothing to ask for when it is already on, or when this box has no screen to turn it on
        if (skips(step)) {
            go(if (d == 0) 1 else d); return
        }
        render()
        slideIn(d)
    }

    /** Nothing to ask for: it is so already, or this TV has no screen for it (Fire TV gives neither to other apps). */
    private fun skips(s: Int): Boolean = when (s) {
        HOME -> HomeApp.isOurs(a) || HomeApp.buttonsOn(a) || !HomeApp.canAsk(a)
        KEYS -> HomeApp.buttonsOn(a) || !HomeApp.canAskButtons(a)
        else -> false
    }

    /** A look, tried on at once behind this panel. */
    private fun pick(n: Int) {
        onLook(lookNames[n])
        paintCards()
        body.setText(if (n == 0) R.string.ob_look_lake else R.string.ob_look_photo)
    }

    private fun paintCards() {
        val now = lookNames.indexOf(Look.now(a))
        cards.forEachIndexed { n, v ->
            if (v.drawable == null) v.setImageBitmap(rounded(if (n == 0) "day" else Live.PHOTO))
            v.background = if (n == now) GradientDrawable().apply { cornerRadius = 17 * dp; setStroke((2.5f * dp).toInt(), 0xFFFFFFFF.toInt()) } else null
            v.alpha = if (n == now) 1f else 0.6f
        }
    }

    /** The picture of background [key], small, with round corners. */
    private fun rounded(key: String): android.graphics.Bitmap? {
        val w = (160 * dp).toInt()
        val h = (90 * dp).toInt()
        val pic = Live.decode(a, key, w, h) ?: return null
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            shader = android.graphics.BitmapShader(pic, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setScale(w / pic.width.toFloat(), h / pic.height.toFloat()) })
            }
        }
        android.graphics.Canvas(out).drawRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), 14 * dp, 14 * dp, paint)
        return out
    }

    /** Content eases in from the side the user is heading, each piece a beat after the last. */
    private fun slideIn(d: Int) {
        if (Fx.reduced) return
        listOf<View>(icon, key, looks, nameField, avatars, title, body).filter { it.visibility == View.VISIBLE }.forEachIndexed { n, v ->
            v.animate().cancel()
            v.alpha = 0f; v.translationX = d * 28 * dp
            v.animate().alpha(1f).translationX(0f).setStartDelay(n * 35L).setDuration(300)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun finish() {
        hideIme()
        Profile.save(a, if (tourOnly) Profile.name(a) else nameField.text.toString(), picked)
        root.visibility = View.GONE
        onFinish()
    }

    private fun hideIme() =
        (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(nameField.windowToken, 0)

    private fun render() {
        for (v in listOf<View>(icon, key, looks, nameField, avatars)) v.visibility = View.GONE
        val name = nameField.text.toString().trim()
        val (t, b) = when (step) {
            0 -> R.string.ob_welcome_title to R.string.ob_welcome_body
            LOOK -> R.string.ob_look_title to if (Look.now(a) == Look.LAKE) R.string.ob_look_lake else R.string.ob_look_photo
            NAME -> R.string.ob_name_title to R.string.ob_name_body
            ICON -> R.string.ob_icon_title to R.string.ob_icon_body
            HOME -> R.string.ob_p1_title to R.string.ob_p1_body
            KEYS -> R.string.ob_p2_title to R.string.ob_p2_body
            TOUR_FIRST -> R.string.ob_t1_title to R.string.ob_t1_body
            TOUR_FIRST + 1 -> R.string.ob_t2_title to R.string.ob_t2_body
            TOUR_FIRST + 2 -> R.string.ob_t3_title to R.string.ob_t3_body
            else -> R.string.ob_done_title to R.string.ob_done_body
        }
        title.text = a.getString(t) + if (step == STEPS - 1 && name.isNotEmpty() && !tourOnly) ", $name" else ""
        body.setText(b)
        when (step) {
            0, HOME -> icon.apply { setImageResource(R.drawable.ic_launcher); visibility = View.VISIBLE }
            LOOK -> { looks.visibility = View.VISIBLE; paintCards() }
            NAME -> nameField.visibility = View.VISIBLE
            ICON -> { avatars.visibility = View.VISIBLE; paintSwatches() }
            KEYS, TOUR_FIRST + 2 -> icon.apply { setImageResource(R.drawable.ic_apps); visibility = View.VISIBLE }
            TOUR_FIRST -> icon.apply { setImageResource(R.drawable.ic_chevron_up); visibility = View.VISIBLE }
            TOUR_FIRST + 1 -> key.apply { text = "OK"; setBackgroundResource(R.drawable.avatar_bg); visibility = View.VISIBLE }
            else -> key.apply { text = initial(); background = circle(Profile.COLORS[picked]); visibility = View.VISIBLE }
        }
        for (i in 0 until dots.childCount) dots.getChildAt(i).background = circle(if (i == step) 0xFFFFFFFF.toInt() else 0x55FFFFFF)
        back.visibility = if (step == (if (tourOnly) TOUR_FIRST else 0)) View.GONE else View.VISIBLE
        skip.visibility = if (step == STEPS - 1) View.GONE else View.VISIBLE
        skip.setText(if (step == HOME || step == KEYS) R.string.ob_later else R.string.ob_skip)
        next.setText(when (step) { 0 -> R.string.ob_start; HOME -> R.string.ob_choose; KEYS -> R.string.ob_allow; STEPS - 1 -> R.string.ob_done; else -> R.string.ob_next })
        when (step) { LOOK -> cards[lookNames.indexOf(Look.now(a)).coerceAtLeast(0)]; NAME -> nameField; ICON -> swatches[picked]; else -> next }.requestFocus()
    }

    private fun initial() = nameField.text.toString().trim().take(1).uppercase().ifEmpty { a.getString(R.string.profile_initial) }

    private fun paintSwatches() {
        swatches.forEachIndexed { n, v ->
            v.text = if (n == picked) initial() else ""
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Profile.COLORS[n])
                if (n == picked) setStroke((3 * dp).toInt(), 0xFFFFFFFF.toInt())
            }
        }
    }

    private fun circle(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }

    private companion object {
        const val STEPS = 10
        const val LOOK = 1
        const val NAME = 2
        const val ICON = 3
        const val HOME = 4
        const val KEYS = 5
        const val TOUR_FIRST = 6
    }
}
