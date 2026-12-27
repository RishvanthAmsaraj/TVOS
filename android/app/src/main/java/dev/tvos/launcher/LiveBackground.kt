package dev.tvos.launcher

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar

/**
 * The background: one mountain lake, lit for the time of day. The same picture four ways (assets/scene): sunrise
 * colours and mist from 5, daylight from 8, sunset from 17, stars from 20. The picture is Couch TV's (see
 * tools/scenery, which also relights it), and Home's clock stands behind its mountains (see [SceneClock]).
 *
 * It is not drawn by the UI at all. Each picture is a one-picture video, played on a surface behind the window. Video
 * goes to the display's own video plane, so the scenery costs the graphics chip nothing while the dock moves over it,
 * and on a 4K TV it is real 4K although the interface is drawn at 1080p. (Drawn by the graphics chip, a photo behind
 * the dock cost a small box 11 ms a frame.)
 */
object Live {
    /** How often the player shows its one picture again. */
    const val LOOP_S = 20
    val LOOKS = listOf("dawn", "day", "dusk", "night")
    private const val TAG = "TvOs"

    /** A time of day being previewed whatever the clock says (see MainActivity.onNewIntent), until Home is left. */
    @Volatile var preview: String? = null

    /** The time of day the picture shows now. */
    fun look(): String = preview ?: when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..7 -> "dawn"
        in 8..16 -> "day"
        in 17..19 -> "dusk"
        else -> "night"
    }

    /**
     * A photo of the user's own, put on the TV as the background (background.jpg in TV OS's files folder, beside the profile
     * photo; copied there by the installer). It is shown the way the scenery is, whatever the time of day, and without the big
     * clock (see [Look]).
     */
    fun photo(c: Context) = File(c.getExternalFilesDir(null) ?: c.filesDir, "background.jpg")

    /** What is behind Home: a time of day, or this very photo (its size and date, so a new photo is a new background). */
    fun key(c: Context): String = when (Look.now(c)) {
        Look.OWN -> photo(c).let { "photo-${it.length()}-${it.lastModified()}" }
        Look.PHOTO -> PHOTO
        else -> look()
    }

    /** The photo that comes with TV OS. */
    const val PHOTO = "photo"

    fun isPhoto(key: String) = key.startsWith(PHOTO)
    private fun isOwn(key: String) = key.startsWith("photo-")

    private fun dir(c: Context) = File(c.getExternalFilesDir(null) ?: c.filesDir, "live").apply { mkdirs() }
    private fun photoVideo(c: Context, key: String) = File(dir(c), "$key.mp4")

    /**
     * Points a player at the video of background [key]: the scenery's come with the app, in 4K and in 1080p; a photo's
     * is made on this box (see [ensure]). Null while there is none.
     */
    fun source(c: Context, key: String): ((MediaExtractor) -> Unit)? {
        if (isOwn(key)) {
            val f = photoVideo(c, key)
            return if (f.length() > 0) { ex -> ex.setDataSource(f.path) } else null
        }
        val app = c.applicationContext
        val name = "scene/$key-${if (uhd(c)) 2160 else 1080}.mp4"
        return { ex -> app.assets.openFd(name).use { ex.setDataSource(it.fileDescriptor, it.startOffset, it.length) } }
    }

    @Volatile private var uhd = false

    /** Whether the scenery is shown in real 4K: on a 4K TV, by a box with memory to spare that can play it. */
    private fun uhd(c: Context): Boolean {
        if (uhd) return true
        if (Build.VERSION.SDK_INT < 23) return false
        // (a TV in standby doesn't say what it can show: asked again the next time Home comes into view)
        val screen = c.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        if (screen.supportedModes.none { it.physicalWidth >= 3840 }) return false
        val mem = ActivityManager.MemoryInfo().also { (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        uhd = mem.totalMem >= 2_500_000_000L && MediaCodecList(MediaCodecList.REGULAR_CODECS)
            .findDecoderForFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 3840, 2160)) != null
        return uhd
    }

    private fun open(c: Context, key: String): InputStream =
        if (isOwn(key)) FileInputStream(photo(c)) else c.assets.open("scene/$key.jpg")

    /** The picture of background [key], halved as often as it can be and still fill [w] x [h]. */
    fun decode(c: Context, key: String, w: Int, h: Int, options: BitmapFactory.Options = BitmapFactory.Options()): Bitmap? = try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(c, key).use { BitmapFactory.decodeStream(it, null, size) }
        var sample = 1
        while (size.outWidth / (sample * 2) >= w && size.outHeight / (sample * 2) >= h) sample *= 2
        open(c, key).use { BitmapFactory.decodeStream(it, null, options.apply { inSampleSize = sample }) }
    } catch (e: Exception) {
        null
    }

    /** The picture at about the screen's size, on the graphics chip only: Home's stand-in until the video plays. */
    fun still(c: Context, key: String): Bitmap? {
        val dm = c.resources.displayMetrics
        return decode(c, key, dm.widthPixels, dm.heightPixels, gpuOnly())
    }

    private var making = false
    private var whenReady: (() -> Unit)? = null

    /**
     * [onVideo], on the main thread, once the video of what shows now is there: at once for the scenery; for a new
     * photo after making it (a second or two, once).
     */
    fun ensure(c: Context, onVideo: () -> Unit) {
        val key = key(c)
        if (source(c, key) != null) { onVideo(); return }
        whenReady = onVideo
        if (making) return
        making = true
        val app = c.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            val t0 = SystemClock.uptimeMillis()
            val ok = try {
                decode(app, key, StillVideo.W, StillVideo.H)?.let { b -> StillVideo.render(b, photoVideo(app, key)).also { b.recycle() } } ?: false
            } catch (e: Throwable) {
                Log.w(TAG, "the photo's video failed", e)
                false
            }
            Log.i(TAG, "background photo: ${if (ok) "video made" else "no video"} in ${SystemClock.uptimeMillis() - t0} ms")
            main.post {
                making = false
                tidy(app)
                val go = whenReady
                whenReady = null
                // another photo in the meantime: that one's turn
                if (go != null && key(app) != key) ensure(app, go) else if (ok) go?.invoke()
            }
        }, "tvos-live-make").start()
    }

    /** Remove the videos of earlier photos, and of the moving background older versions had. */
    fun tidy(c: Context) {
        if (making) return
        val keep = key(c).takeIf { isOwn(it) }?.let { photoVideo(c, it).name }
        dir(c).listFiles()?.forEach { if (it.name != keep) it.delete() }
    }
}

private const val PICTURE_VS = """
attribute vec2 aPos;
uniform vec2 uScale;
uniform vec2 uOffset;
varying vec2 vUv;
void main() {
    // screen top-left is the picture's first row; the scale and offset crop it to fill the screen
    vUv = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5) * uScale + uOffset;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

private const val PICTURE_FS = """
precision highp float;
uniform sampler2D uTex;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv); }
"""

/**
 * A photo as a short video (two identical frames, HEVC else H.264, at a generous bitrate so it stays crisp), drawn
 * with OpenGL into an encoder of the box, cropped to fill the screen.
 */
private object StillVideo {
    // boxes play more than they can encode: 1080p is the most even a 4K box's encoder does
    const val W = 1920
    const val H = 1080
    /** One picture takes a second or two: an encoder still silent after this long never will be done. */
    private const val PATIENCE_MS = 10_000L

    private class Encoder(val name: String, val mime: String, val bitrate: Int, val hard: Boolean)

    /**
     * The box's encoders, best first: the hardware's, HEVC if it can. A small box has none (the onn Full HD): then Android's own,
     * in software. What those say they can do is meant for filming (720 x 576 on such a box); one large picture is no trouble.
     */
    private fun encoders(): List<Encoder> {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        val found = ArrayList<Encoder>()
        for (hard in listOf(true, false)) for (mime in listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)) for (info in all) {
            if ((Build.VERSION.SDK_INT < 29 || info.isHardwareAccelerated) != hard || info.supportedTypes.none { it.equals(mime, true) }) continue
            val most = info.getCapabilitiesForType(mime).videoCapabilities?.bitrateRange?.upper ?: 20_000_000
            found += Encoder(info.name, mime, if (hard) minOf(30_000_000, most) else 12_000_000, hard)
        }
        return found
    }

    /** With the first encoder that manages it. */
    fun render(bmp: Bitmap, out: File): Boolean = encoders().any { e ->
        try { render(e, bmp, out) } catch (x: Exception) { Log.w("TvOs", "the photo's video, by ${e.name}", x); false }
    }

    private fun render(e: Encoder, bmp: Bitmap, out: File): Boolean {
        val fmt = MediaFormat.createVideoFormat(e.mime, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, e.bitrate)
            // (the software one shares its bitrate out by this: a picture a second leaves each picture all of it)
            setInteger(MediaFormat.KEY_FRAME_RATE, if (e.hard) 5 else 1)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val codec = MediaCodec.createByCodecName(e.name)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val input = codec.createInputSurface()
        codec.start()
        val tmp = File(out.path + ".tmp")
        val muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val egl = Egl(input)
        var track = -1
        var written = 0
        val info = MediaCodec.BufferInfo()

        fun drain(end: Boolean) {
            val giveUp = SystemClock.uptimeMillis() + PATIENCE_MS
            while (true) {
                check(SystemClock.uptimeMillis() < giveUp) { "the encoder stalled" }
                val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    i >= 0 -> {
                        val buf = codec.getOutputBuffer(i)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && track >= 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                            written++
                        }
                        codec.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        try {
            val prog = egl.program(PICTURE_VS, PICTURE_FS)
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            // crop to fill: the part of the picture with the screen's shape, centred
            val screen = W.toFloat() / H
            val pic = bmp.width.toFloat() / bmp.height
            val sx = if (pic > screen) screen / pic else 1f
            val sy = if (pic > screen) 1f else pic / screen
            GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uScale"), sx, sy)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uOffset"), (1f - sx) / 2f, (1f - sy) / 2f)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "uTex"), 0)
            GLES20.glViewport(0, 0, W, H)
            for (f in 0 until 2) {
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                EGLExt.eglPresentationTimeANDROID(egl.display, egl.surface, f * 200_000_000L)
                EGL14.eglSwapBuffers(egl.display, egl.surface)
                drain(false)
            }
            codec.signalEndOfInputStream()
            drain(true)
        } finally {
            egl.release()
            try { codec.stop() } catch (e: Exception) {}
            codec.release()
            try { muxer.stop() } catch (e: Exception) {}
            muxer.release()
            input.release()
        }
        if (written < 1) { tmp.delete(); return false }
        out.delete()
        return tmp.renameTo(out)
    }
}

/** A minimal EGL context drawing into a [Surface] (the encoder's input), with one full-screen quad. */
private class Egl(target: Surface) {
    val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    val context: android.opengl.EGLContext
    val surface: android.opengl.EGLSurface

    init {
        val v = IntArray(2)
        EGL14.eglInitialize(display, v, 0, v, 1)
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreateWindowSurface(display, configs[0], target, intArrayOf(EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, surface, surface, context)
    }

    fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { s ->
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glBindAttribLocation(p, 0, "aPos")
        GLES20.glLinkProgram(p)
        GLES20.glUseProgram(p)
        val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).apply { position(0) }
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        return p
    }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }
}

/**
 * Plays a background video on a surface with the hardware decoder, forever and without a seam: when the file ends the
 * reader jumps back to its start and the timestamps simply carry on, so the decoder never stops or flushes. (A
 * background is one picture, so the decoder does next to nothing: it is shown again every [Live.LOOP_S] seconds.)
 */
class LivePlayer(private val open: (MediaExtractor) -> Unit, private val surface: Surface, private val onFirstFrame: (LivePlayer) -> Unit) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** How long the decoder took to get going, for the log (filled in before [onFirstFrame]). */
    @Volatile var startup = ""
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ play() }, "tvos-live").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }

    private fun play() {
        val t0 = SystemClock.uptimeMillis()
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            open(ex)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val loopUs = Live.LOOP_S * 1_000_000L
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            val made = SystemClock.uptimeMillis() - t0
            codec = c
            var told = false
            var ready = 0L
            fun tell() {
                told = true
                startup = "decoder made in $made ms, running in $ready ms, frame shown ${SystemClock.uptimeMillis() - t0} ms after start"
                Handler(Looper.getMainLooper()).post { onFirstFrame(this) }
            }
            if (Build.VERSION.SDK_INT >= 23) {
                c.setOnFrameRenderedListener({ _, _, _ -> if (!told) tell() }, Handler(Looper.getMainLooper()))
            }
            c.configure(fmt, surface, null, 0)
            c.start()
            ready = SystemClock.uptimeMillis() - t0
            val info = MediaCodec.BufferInfo()
            var offsetUs = 0L
            var startNs = -1L
            while (running) {
                // every free input buffer at once (the decoder takes several before its first picture, and Home's
                // still waits on that), waiting a moment only for the first
                for (n in 0 until FEED_MAX) {
                    val inIdx = c.dequeueInputBuffer(if (n == 0) 4000L else 0L)
                    if (inIdx < 0) break
                    val buf = c.getInputBuffer(inIdx)!!
                    var size = ex.readSampleData(buf, 0)
                    if (size < 0) {
                        // the end of the file: start reading it again, a loop's length later
                        offsetUs += loopUs
                        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        size = ex.readSampleData(buf, 0)
                    }
                    c.queueInputBuffer(inIdx, 0, maxOf(size, 0), ex.sampleTime + offsetUs, 0)
                    ex.advance()
                }
                val outIdx = c.dequeueOutputBuffer(info, 4000)
                if (outIdx >= 0) {
                    // the first picture goes up straight away; the rest keep time from it
                    if (startNs < 0) startNs = System.nanoTime() + 12_000_000L - info.presentationTimeUs * 1000
                    val at = startNs + info.presentationTimeUs * 1000
                    // hand each frame over shortly before it is due, so the decoder never runs far ahead (in short
                    // naps: the frames are 20 s apart, and stop() mustn't wait that long)
                    var early = at - System.nanoTime() - 25_000_000L
                    while (early > 0 && running) {
                        val nap = minOf(early, 100_000_000L)
                        Thread.sleep(nap / 1_000_000, (nap % 1_000_000).toInt())
                        early = at - System.nanoTime() - 25_000_000L
                    }
                    if (!running) { c.releaseOutputBuffer(outIdx, false); break }
                    c.releaseOutputBuffer(outIdx, at)
                    if (Build.VERSION.SDK_INT < 23 && !told) tell()
                }
            }
        } catch (e: Exception) {
            // no video (decoder busy or the file is bad): the still stays up
        } finally {
            try { codec?.stop() } catch (e: Exception) {}
            codec?.release()
            ex.release()
        }
    }

    private companion object {
        /** Input buffers handed to the decoder in one go, at most. */
        const val FEED_MAX = 8
    }
}
