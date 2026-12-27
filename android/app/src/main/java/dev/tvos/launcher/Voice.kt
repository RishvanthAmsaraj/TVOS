package dev.tvos.launcher

import android.Manifest
import android.annotation.TargetApi
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * TV OS as the TV's assistant: the remote's voice button brings up TV OS's own voice controls, over whatever is on
 * screen. (Google's assistant on these boxes is Gemini, which lives in Google TV's own home screen; with that switched off
 * the button only made the screen blink.) It is told not to be given the screen's contents or a picture of it.
 */
@TargetApi(23)
class VoiceService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        if (Build.VERSION.SDK_INT >= 23) setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        ready = this
    }

    override fun onShutdown() {
        if (ready === this) ready = null
        super.onShutdown()
    }

    companion object {
        private var ready: VoiceService? = null

        /** Bring up the voice controls (from this process). False if TV OS isn't the TV's assistant, or not yet. */
        fun show(): Boolean {
            val s = ready ?: return false
            s.showSession(Bundle(), 0)
            return true
        }

        /** Whether the remote's voice button is TV OS's. */
        fun isOurs(c: Context) = isActiveService(c, ComponentName(c, VoiceService::class.java))
    }
}

/**
 * What Android starts when the remote's voice button is pressed: with an assistant other than Google's the button is an
 * ordinary key (VOICE_ASSIST), and that means "a search by voice" (android.speech.action.WEB_SEARCH). It shows nothing
 * itself: it brings up the voice controls over the app in front and is gone.
 */
class VoiceButton : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        VoicePanel.askedAt = SystemClock.uptimeMillis()
        if (!VoiceService.show()) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.REMOTE_EXTRA, "voice"))
        finish()
    }
}

/**
 * The voice panel lives in the buttons' small process (":keys"), which is always there: a process of its own took a small box
 * more than a second to start and 40 MB it had to push other apps out for. It stays small because the panel draws without the
 * graphics driver (see [VoicePanel.onSurface]).
 */
class VoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = VoiceSession(this)
}

/**
 * One press of the voice button. The panel stands in a strip across the top of the screen, in a window of the buttons' service
 * ([PowerService]: the kind of window an accessibility service may show). An assistant's own window would cover all of the
 * screen, take the focus from the app in front (which many apps answer by stopping what they do), and be drawn with the graphics
 * driver whatever TV OS says. Only without that service the panel is in the assistant's window.
 */
@TargetApi(23)
class VoiceSession(c: Context) : VoiceInteractionSession(c) {
    private var control: VoiceControl? = null
    private var panel: VoicePanel? = null
    private val handler = Handler(Looper.getMainLooper())
    private val end = Runnable { finish() }
    private var strip: View? = null

    override fun onCreate() {
        setTheme(R.style.Theme_TvOs_Voice)
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26 && PowerService.instance != null) setUiEnabled(false)
        Sounds.enabled = context.getSharedPreferences("prefs", Context.MODE_PRIVATE).getBoolean("sounds", true)
        Sounds.initTick(context)
    }

    private fun make(): VoicePanel {
        // the same 960dp-wide layout as Home, whatever the TV's resolution
        val cfg = Configuration(context.resources.configuration).apply { densityDpi = context.resources.displayMetrics.widthPixels * 160 / 960 }
        val p = VoicePanel(context.createConfigurationContext(cfg))
        panel = p
        control = VoiceControl(context, p) { hide() }
        return p
    }

    override fun onCreateContentView(): View = make()

    /** The panel's strip over the app in front; it takes no focus and no touch, and its keys come from the buttons' service ([key]). */
    private fun showStrip(service: PowerService) {
        if (strip != null) return
        val p = panel ?: make()
        val v = FrameLayout(p.context).apply {
            addView(SurfaceView(p.context).apply { setZOrderOnTop(true); holder.setFormat(PixelFormat.TRANSLUCENT); p.onSurface(holder) })
            (p.parent as? ViewGroup)?.removeView(p)
            addView(p)
        }
        try {
            service.getSystemService(WindowManager::class.java).addView(v, WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, (VoicePanel.ROOM * p.resources.displayMetrics.density).toInt(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP; title = "TV OS voice" })
            strip = v
            shown = this
        } catch (e: Exception) {
            Log.w("TvOs", "voice: no window", e)
        }
    }

    private fun dropStrip() {
        val v = strip ?: return
        strip = null
        if (shown === this) shown = null
        panel?.close()
        try { PowerService.instance?.getSystemService(WindowManager::class.java)?.removeViewImmediate(v) } catch (e: Exception) { }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        handler.removeCallbacks(end)
        if (Build.VERSION.SDK_INT >= 26) PowerService.instance?.let { showStrip(it) }
        // on Home it is Home's own glass; Home answers in a few milliseconds, or isn't what is on screen
        panel?.glass(try { asker.submit(Callable { HomeBridge.glass(context) }).get(150, TimeUnit.MILLISECONDS) } catch (e: Exception) { null })
        control?.start()
    }

    override fun onHide() {
        control?.stop()
        dropStrip()
        super.onHide()
        handler.postDelayed(end, STAY_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacks(end)
        dropStrip()
        Sounds.close()
        super.onDestroy()
    }

    override fun onBackPressed() { control?.close() }

    companion object {
        /** The session whose strip is on screen. */
        private var shown: VoiceSession? = null

        /** From the buttons' service: with the panel up, Back, OK and the arrows send it away; every other key is none of its business. */
        fun key(e: KeyEvent): Boolean {
            val s = shown ?: return false
            if (e.keyCode != KeyEvent.KEYCODE_BACK && e.keyCode !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) return false
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) s.control?.close()
            return true
        }

        /** Ready for another word this long; then the panel and its sound go. */
        private const val STAY_MS = 45_000L
        private val asker = Executors.newSingleThreadExecutor { r -> Thread(r, "tvos-voice-glass").apply { isDaemon = true } }
    }

    /** Any other key of the remote: the panel goes. */
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_BACK) return super.onKeyDown(code, e)
        if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) { control?.close(); return true }
        return super.onKeyDown(code, e)
    }
}

/** An assistant has to name a speech recognizer of its own; TV OS listens with Google's (see [VoiceControl]), so nobody asks this one. */
class VoiceRecognition : RecognitionService() {
    override fun onStartListening(i: Intent?, callback: Callback?) { try { callback?.error(SpeechRecognizer.ERROR_CLIENT) } catch (e: Exception) { } }
    override fun onCancel(callback: Callback?) = Unit
    override fun onStopListening(callback: Callback?) = Unit
}

/**
 * Listens through the remote's microphone, understands ([Commands]) and does it. The listening is Google's speech
 * service (the one other apps' microphone buttons use), asked to work on the box itself where it can; what it heard is kept
 * nowhere. Used by the voice button ([VoiceSession]) and by Home's own menu.
 */
@TargetApi(23)
class VoiceControl(private val c: Context, private val panel: VoicePanel, private val gone: () -> Unit) : RecognitionListener {
    private val handler = Handler(Looper.getMainLooper())
    private val audio = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var ear: SpeechRecognizer? = null
    private var apps: Future<List<Commands.App>>? = null
    private var focus: AudioFocusRequest? = null
    private var answered = false
    /** What was understood, a moment before it is done. */
    private var todo: Runnable? = null
    private val leave = Runnable { close() }

    fun start() {
        begin()
        if (Build.VERSION.SDK_INT >= 23 && c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reply(c.getString(R.string.voice_no_mic), 6000)
            return
        }
        val google = try { c.packageManager.getServiceInfo(GOOGLE, 0); true } catch (e: PackageManager.NameNotFoundException) { false }
        if (!google && !SpeechRecognizer.isRecognitionAvailable(c)) { reply(c.getString(R.string.voice_no_ear), 5000); return }
        hush(true)
        val r = if (google) SpeechRecognizer.createSpeechRecognizer(c, GOOGLE) else SpeechRecognizer.createSpeechRecognizer(c)
        ear = r
        r.setRecognitionListener(this)
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                // on the box itself: what is said stays there, and it is the lighter way too (asked for the other, Google's service
                // runs both at once)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra("android.speech.extra.BIASING_STRINGS", arrayListOf("Netflix", "YouTube", "Prime Video", "Kodi", "Free TV", "Play Store")),
        )
        handler.postDelayed(leave, 20_000)
    }

    /** As if [text] had been said (Home's menu can't be spoken to from adb). */
    fun hear(text: String) { begin(); heard(listOf(text)) }

    private fun begin() {
        stop()
        forget()
        answered = false
        apps = worker.submit(Callable { installed() })
        panel.listening(c.getString(R.string.voice_ready))
    }

    /** Stop listening, at once. */
    fun stop() {
        handler.removeCallbacks(leave)
        ear?.let { it.setRecognitionListener(null); try { it.cancel(); it.destroy() } catch (e: Exception) { } }
        ear = null
        hush(false)
    }

    fun close(now: Boolean = false) {
        stop()
        forget()
        panel.leave(now) { gone() }
    }

    private fun forget() { todo?.let { handler.removeCallbacks(it) }; todo = null }

    // --- listening ---------------------------------------------------------------------------------------------

    /** The microphone is open: now is the moment to speak. */
    override fun onReadyForSpeech(p: Bundle?) {
        if (answered) return
        if (VoicePanel.askedAt > 0L) Log.i(TAG, "voice: listening ${SystemClock.uptimeMillis() - VoicePanel.askedAt} ms after the button")
        VoicePanel.askedAt = 0L
        panel.listening(c.getString(R.string.voice_listening))
        Sounds.tick()
    }

    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rms: Float) = panel.level(((rms + 2f) / 12f).coerceIn(0f, 1f))
    override fun onBufferReceived(b: ByteArray?) = Unit
    override fun onEndOfSpeech() = panel.thinking()
    override fun onEvent(type: Int, p: Bundle?) = Unit

    override fun onPartialResults(p: Bundle?) {
        val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!t.isNullOrBlank() && !answered) panel.heard(t)
    }

    override fun onResults(p: Bundle?) = heard(p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())

    override fun onError(error: Int) {
        if (answered) return
        Log.i(TAG, "voice: nothing heard (code $error)")
        val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        reply(c.getString(if (quiet) R.string.voice_again else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) R.string.voice_no_mic else R.string.voice_failed), 3200)
    }

    private fun heard(list: List<String>) {
        if (answered) return
        val first = list.firstOrNull { it.isNotBlank() } ?: run { reply(c.getString(R.string.voice_again), 3200); return }
        stop()
        val names = try { apps?.get(2, TimeUnit.SECONDS).orEmpty() } catch (e: Exception) { emptyList() }
        val what = Commands.understand(list, names, Calendar.getInstance().get(Calendar.DAY_OF_WEEK))
        Log.i(TAG, "voice: ${Commands.kind(what)}")          // (what was said itself isn't written down anywhere)
        panel.heard(first)
        todo = Runnable { todo = null; act(what) }.also { handler.postDelayed(it, 220) }
    }

    /** What is playing goes quieter while TV OS listens. */
    private fun hush(on: Boolean) {
        if (Build.VERSION.SDK_INT < 26) return
        if (on) {
            val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
            focus = f
            audio.requestAudioFocus(f)
        } else {
            focus?.let { audio.abandonAudioFocusRequest(it) }
            focus = null
        }
    }

    // --- doing -------------------------------------------------------------------------------------------------

    private fun reply(text: String, ms: Long) {
        answered = true
        stop()
        panel.reply(text)
        handler.postDelayed(leave, ms)
    }

    private fun act(d: Commands.Do) {
        when (d) {
            is Commands.Do.Open -> { if (openApp(d.pkg)) reply(c.getString(R.string.voice_opening, d.name), DONE_MS) else reply(c.getString(R.string.cant_open), 2500) }
            is Commands.Do.NoApp -> reply(c.getString(R.string.voice_no_app, d.name), 3500)
            is Commands.Do.Search -> look(d)
            is Commands.Do.Volume -> {
                val up = d.steps > 0
                repeat(Math.abs(d.steps)) { i -> handler.postDelayed({ audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }, 90L * i) }
                reply(c.getString(if (up) R.string.voice_louder else R.string.voice_quieter), DONE_MS)
            }
            is Commands.Do.Mute -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (d.on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                reply(c.getString(if (d.on) R.string.voice_muted else R.string.voice_unmuted), DONE_MS)
            }
            is Commands.Do.Media -> {
                val key = when (d.key) {
                    "play" -> KeyEvent.KEYCODE_MEDIA_PLAY; "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "forward" -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD; "rewind" -> KeyEvent.KEYCODE_MEDIA_REWIND; else -> KeyEvent.KEYCODE_MEDIA_PAUSE
                }
                // once the app that was hushed has its sound back: some start playing again by themselves then
                handler.postDelayed({ for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(a, key)) }, 450)
                reply(c.getString(when (d.key) { "play" -> R.string.voice_play; "next" -> R.string.voice_next; "previous" -> R.string.voice_previous; "forward" -> R.string.voice_forward; "rewind" -> R.string.voice_rewind; else -> R.string.voice_pause }), DONE_MS)
            }
            is Commands.Do.Tell -> when (d.what) {
                "time" -> reply(c.getString(R.string.voice_time, DateFormat.getTimeFormat(c).format(Date())), ANSWER_MS)
                "date" -> reply(DateFormat.format("EEEE, MMMM d", Date()).toString(), ANSWER_MS)
                else -> worker.execute { val t = HomeBridge.weather(c, d.what == "rain", d.day) ?: c.getString(R.string.wx_none); handler.post { if (!answered) reply(t, ANSWER_MS + 1500) } }
            }
            is Commands.Do.Go -> {
                when (d.where) {
                    "home" -> open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
                    "settings" -> open(Intent(Settings.ACTION_SETTINGS))
                    "wifi" -> open(Intent(Settings.ACTION_WIFI_SETTINGS))
                    else -> toHome(d.where)
                }
                close()
            }
            Commands.Do.Off -> { toHome("off"); close() }
            Commands.Do.FreeTv -> {
                val pkg = TvApps.first(c, TvApps.FREE)
                if (pkg != null && openApp(pkg)) reply(c.getString(R.string.voice_opening, names[pkg] ?: c.getString(R.string.voice_free_tv)), DONE_MS)
                else look(Commands.Do.Search(c.getString(R.string.voice_free_tv), "store"))
            }
            Commands.Do.Help -> reply(c.getString(R.string.voice_help), 9000)
            Commands.Do.Cancel -> close()
        }
    }

    private fun look(d: Commands.Do.Search) {
        // these take no search from outside (Kodi says it does, and crashes on one): the app opens, and the bar says to look there
        when (d.where) { "netflix" -> Commands.NETFLIX to "Netflix"; "prime" -> Commands.PRIME to "Prime Video"; "kodi" -> Commands.KODI to "Kodi"; else -> null }?.let { (pkg, name) ->
            if (openApp(pkg)) reply(c.getString(R.string.voice_look_there, name), 4000) else reply(c.getString(R.string.cant_open), 2500)
            return
        }
        val q = Uri.encode(d.query)
        val (i, place) = when (d.where) {
            "store" -> Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q&c=apps")) to R.string.voice_in_store
            else -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$q")).setPackage(Commands.YOUTUBE) to R.string.voice_in_youtube
        }
        if (open(i)) reply(c.getString(place, d.query), DONE_MS + 500) else reply(c.getString(R.string.cant_open), 2500)
    }

    private fun toHome(what: String) = open(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.REMOTE_EXTRA, what))

    private fun openApp(pkg: String): Boolean {
        val i = c.packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return open(i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    }

    private fun open(i: Intent): Boolean = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        Log.w(TAG, "voice: can't open ${i.component ?: i.`package` ?: i.action}")
        false
    }

    private fun installed(): List<Commands.App> {
        val pm = c.packageManager
        val seen = HashSet<String>()
        return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .filter { it.activityInfo.packageName != c.packageName && seen.add(it.activityInfo.packageName) }
            // (a name is looked up in the app's own files: once is enough)
            .map { i -> Commands.App(names.getOrPut(i.activityInfo.packageName) { i.loadLabel(pm).toString() }, i.activityInfo.packageName) }
    }

    private companion object {
        const val TAG = "TvOs"
        const val DONE_MS = 1300L
        val names = java.util.concurrent.ConcurrentHashMap<String, String>()
        const val ANSWER_MS = 4500L
        /** Google's speech service, a separate app from its assistant. */
        val GOOGLE = ComponentName("com.google.android.tts", "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService")
        val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "tvos-voice").apply { isDaemon = true } }
    }
}
