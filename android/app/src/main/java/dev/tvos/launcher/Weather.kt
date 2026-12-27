package dev.tvos.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The weather: the pill top left, its page ([WeatherPage]), the screensaver's line and the veil over the scenery
 * ([SkyScene]). The forecast comes from Open-Meteo (free, no key, no account). The place is the
 * one chosen in TV OS settings, or else the approximate city of the home's internet connection (ipinfo.io, looked
 * up once and remembered for a month). Plain HTTPS requests while Home is on screen, at most every 30 minutes; coordinates are
 * rounded to about a kilometre, and nothing about the TV or its user is sent.
 */
object Weather {
    /** The weather now, and what is coming. Temperatures in Celsius, wind in km/h, NaN for what the service left out. */
    class Now(
        val tempC: Double, val code: Int, val day: Boolean, val at: Long,
        val feelsC: Double, val humidity: Double, val dewC: Double, val wind: Double, val windFrom: Double, val gust: Double,
        val pressure: Double, val visibilityM: Double, val hours: List<Hour>, val days: List<Day>,
    )

    /** One hour to come: [hour] of the day (0-23, there), and the chance of rain or snow in percent. */
    class Hour(val hour: Int, val tempC: Double, val code: Int, val day: Boolean, val rain: Double)

    /** One day, today first: [weekday] as in [Calendar], sunrise and sunset in minutes after midnight (-1: unknown). */
    class Day(val weekday: Int, val code: Int, val hiC: Double, val loC: Double, val rain: Double, val uv: Double, val sunrise: Int, val sunset: Int)

    var enabled = true

    /** The latest weather, or null when there is none worth showing. */
    @Volatile var now: Now? = null
        private set

    /** Home, while it exists: told whenever [now] changes. */
    var listener: ((Now?) -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    private fun prefs(c: Context) = c.getSharedPreferences("weather", Context.MODE_PRIVATE)

    /** The place the weather is for (a city, or "city, region" when chosen), if known. */
    fun place(c: Context): String? = prefs(c).getString("place", null)

    /** Whether the place was chosen by hand rather than found automatically. */
    fun chosen(c: Context) = prefs(c).getBoolean("manual", false)

    /** Temperatures in Fahrenheit where that is the everyday scale. */
    val fahrenheit get() = Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH")

    /** The last weather saved on the TV, so it is there at once after a restart (if still recent). */
    fun load(c: Context) {
        val p = prefs(c)
        val at = p.getLong("at", 0L)
        if (at == 0L || System.currentTimeMillis() - at > MAX_AGE_MS) return
        now = try { parse(p.getString("json", null) ?: return, at) } catch (e: Exception) { null }
    }

    /** Fetch new weather if what is shown is older than half an hour (or [force]). */
    fun refresh(c: Context, force: Boolean = false) {
        if (!enabled || busy) return
        val shown = now
        if (!force && shown != null && System.currentTimeMillis() - shown.at < STALE_MS) return
        busy = true
        val app = c.applicationContext
        io.execute {
            val got = try { fetch(app) } catch (e: Exception) { null }
            main.post {
                busy = false
                if (got != null) {
                    now = got
                } else if (shown != null && System.currentTimeMillis() - shown.at > MAX_AGE_MS) {
                    now = null
                }
                if (enabled) listener?.invoke(now)
            }
        }
    }

    /**
     * Use [query] (a city or a ZIP / postal code) as the place, or go back to finding it automatically when it is
     * blank. [done] gets the place's name, or null when nothing matched (the old place is then kept).
     */
    fun choose(c: Context, query: String, done: (String?) -> Unit) {
        val app = c.applicationContext
        val q = query.trim()
        if (q.isEmpty()) {
            prefs(app).edit().putBoolean("manual", false).remove("placeAt").apply()
            refresh(app, force = true)
            done("")
            return
        }
        io.execute {
            val found = try {
                var url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" +
                    URLEncoder.encode(q, "UTF-8")
                // a bare number is a postal code: look in this TV's own country
                if (q.all { it.isDigit() }) url += "&countryCode=" + Locale.getDefault().country
                JSONObject(get(url)).optJSONArray("results")?.optJSONObject(0)
            } catch (e: Exception) {
                null
            }
            val name = found?.let { r ->
                listOf(r.optString("name"), r.optString("admin1")).filter { it.isNotBlank() }.distinct().joinToString(", ")
            }
            main.post {
                if (found != null && !name.isNullOrBlank()) {
                    prefs(app).edit()
                        .putBoolean("manual", true)
                        .putFloat("lat", round2(found.optDouble("latitude")).toFloat())
                        .putFloat("lon", round2(found.optDouble("longitude")).toFloat())
                        .putString("place", name)
                        .apply()
                    refresh(app, force = true)
                    done(name)
                } else {
                    done(null)
                }
            }
        }
    }

    /** [celsius] in this TV's scale: "72°". */
    fun temp(celsius: Double) = if (celsius.isNaN()) "–" else "${(if (fahrenheit) celsius * 9.0 / 5.0 + 32.0 else celsius).roundToInt()}°"

    /**
     * The answer to a question about the weather ([rain]: about rain or snow), [day] days from today: "36° and sunny in
     * Denver. High 45°, low 28°", "28% chance of rain or snow tomorrow". Any thread.
     */
    fun tell(c: Context, rain: Boolean, day: Int): String {
        if (now == null) load(c)
        val n = now ?: return c.getString(R.string.wx_none)
        val d = n.days.getOrNull(day) ?: return c.getString(R.string.wx_tell_far)
        val name = java.text.DateFormatSymbols.getInstance().weekdays[d.weekday]
        if (rain) {
            val on = when (day) { 0 -> c.getString(R.string.wx_day_today); 1 -> c.getString(R.string.wx_day_tomorrow); else -> c.getString(R.string.wx_day_on, name) }
            return if (d.rain.isNaN() || d.rain < 10) c.getString(R.string.wx_tell_dry, on) else c.getString(R.string.wx_tell_rain, d.rain.roundToInt(), on)
        }
        fun low(id: Int) = c.getString(id).replaceFirstChar { it.lowercase() }
        if (day == 0) {
            val at = place(c)?.substringBefore(',')
            return if (at == null) c.getString(R.string.wx_tell_now_here, temp(n.tempC), low(condition(n.code, n.day)), temp(d.hiC), temp(d.loC))
            else c.getString(R.string.wx_tell_now, temp(n.tempC), low(condition(n.code, n.day)), at, temp(d.hiC), temp(d.loC))
        }
        return c.getString(R.string.wx_tell_day, if (day == 1) c.getString(R.string.wx_tomorrow) else name, low(condition(d.code, true)), temp(d.loC), temp(d.hiC))
    }

    /** "Partly cloudy" */
    fun words(c: Context, n: Now): String = c.getString(condition(n.code, n.day))

    /** WMO weather code to words. */
    private fun condition(code: Int, day: Boolean) = when (code) {
        0 -> if (day) R.string.wx_sunny else R.string.wx_clear
        1 -> if (day) R.string.wx_mostly_sunny else R.string.wx_mostly_clear
        2 -> R.string.wx_partly
        3 -> R.string.wx_cloudy
        45, 48 -> R.string.wx_fog
        51, 53, 55 -> R.string.wx_drizzle
        56, 57, 66, 67 -> R.string.wx_freezing
        61, 63 -> R.string.wx_rain
        65 -> R.string.wx_heavy_rain
        71, 73, 77 -> R.string.wx_snow
        75 -> R.string.wx_heavy_snow
        80, 81, 82 -> R.string.wx_showers
        85, 86 -> R.string.wx_snow_showers
        95, 96, 99 -> R.string.wx_storm
        else -> R.string.wx_cloudy
    }

    fun icon(n: Now) = icon(n.code, n.day)

    /** WMO weather code to an icon. */
    fun icon(code: Int, day: Boolean) = when (code) {
        0, 1 -> if (day) R.drawable.ic_wx_clear_day else R.drawable.ic_wx_clear_night
        2 -> if (day) R.drawable.ic_wx_partly_day else R.drawable.ic_wx_partly_night
        45, 48 -> R.drawable.ic_wx_fog
        in 51..67, 80, 81, 82 -> R.drawable.ic_wx_rain
        in 71..77, 85, 86 -> R.drawable.ic_wx_snow
        95, 96, 99 -> R.drawable.ic_wx_storm
        else -> R.drawable.ic_wx_cloud
    }

    // --- network (on [io] only) -------------------------------------------------------------------

    private fun fetch(c: Context): Now? {
        val p = prefs(c)
        var lat = p.getFloat("lat", Float.NaN).toDouble()
        var lon = p.getFloat("lon", Float.NaN).toDouble()
        val manual = p.getBoolean("manual", false)
        val placeAt = p.getLong("placeAt", 0L)
        if (!manual && (lat.isNaN() || System.currentTimeMillis() - placeAt > PLACE_MS)) {
            // where the home's internet connection is, roughly (city level)
            val j = JSONObject(get("https://ipinfo.io/json"))
            val loc = j.optString("loc").split(",")
            if (loc.size == 2) {
                lat = round2(loc[0].trim().toDouble())
                lon = round2(loc[1].trim().toDouble())
                p.edit()
                    .putFloat("lat", lat.toFloat())
                    .putFloat("lon", lon.toFloat())
                    .putString("place", j.optString("city").ifBlank { null })
                    .putLong("placeAt", System.currentTimeMillis())
                    .apply()
            }
        }
        if (lat.isNaN() || lon.isNaN()) return null
        val text = get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,weather_code,is_day," +
                "wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,visibility" +
                "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max,sunrise,sunset" +
                "&timezone=auto&forecast_days=7&forecast_hours=25",
        )
        val at = System.currentTimeMillis()
        // only what can be read is kept
        return parse(text, at).also { p.edit().putString("json", text).putLong("at", at).apply() }
    }

    /** The service's answer, as it came. */
    private fun parse(text: String, at: Long): Now {
        val j = JSONObject(text)
        val cur = j.getJSONObject("current")
        val h = j.getJSONObject("hourly")
        val d = j.getJSONObject("daily")
        fun JSONObject.n(name: String, i: Int) = optJSONArray(name)?.optDouble(i) ?: Double.NaN
        /** Minutes after midnight in "2026-12-26T07:18". */
        fun clock(s: String?) = if (s == null || s.length < 16) -1 else s.substring(11, 13).toInt() * 60 + s.substring(14, 16).toInt()
        val hours = h.getJSONArray("time").let { t ->
            (0 until t.length()).map { i ->
                Hour(clock(t.getString(i)) / 60, h.n("temperature_2m", i), h.n("weather_code", i).toCode(), h.n("is_day", i) != 0.0, h.n("precipitation_probability", i))
            }
        }
        val days = d.getJSONArray("time").let { t ->
            (0 until t.length()).map { i ->
                val (y, m, day) = t.getString(i).split("-").map { it.toInt() }
                Day(
                    GregorianCalendar(y, m - 1, day).get(Calendar.DAY_OF_WEEK), d.n("weather_code", i).toCode(),
                    d.n("temperature_2m_max", i), d.n("temperature_2m_min", i), d.n("precipitation_probability_max", i), d.n("uv_index_max", i),
                    clock(d.optJSONArray("sunrise")?.optString(i)), clock(d.optJSONArray("sunset")?.optString(i)),
                )
            }
        }
        return Now(
            cur.getDouble("temperature_2m"), cur.getInt("weather_code"), cur.optInt("is_day", 1) == 1, at,
            cur.optDouble("apparent_temperature"), cur.optDouble("relative_humidity_2m"), cur.optDouble("dew_point_2m"),
            cur.optDouble("wind_speed_10m"), cur.optDouble("wind_direction_10m"), cur.optDouble("wind_gusts_10m"),
            cur.optDouble("pressure_msl"), cur.optDouble("visibility"), hours, days,
        )
    }

    private fun Double.toCode() = if (isNaN()) 3 else toInt()

    /** A small HTTPS GET: short timeouts, no cookies, a generic client name, at most 64 KB read. */
    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.useCaches = false
        c.instanceFollowRedirects = false
        c.setRequestProperty("User-Agent", "TV-OS-launcher")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val buf = CharArray(64 * 1024)
            var n = 0
            c.inputStream.bufferedReader().use { r ->
                while (n < buf.size) {
                    val k = r.read(buf, n, buf.size - n)
                    if (k < 0) break
                    n += k
                }
            }
            return String(buf, 0, n)
        } finally {
            c.disconnect()
        }
    }

    private fun round2(v: Double) = (v * 100.0).roundToInt() / 100.0

    private const val STALE_MS = 30 * 60 * 1000L
    private const val MAX_AGE_MS = 3 * 60 * 60 * 1000L
    private const val PLACE_MS = 30 * 24 * 60 * 60 * 1000L
}
