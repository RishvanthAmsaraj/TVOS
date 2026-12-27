package dev.tvos.launcher

/**
 * What was said to the remote, understood: a handful of plain rules for what people say to a TV, and everything else is
 * something to look for on YouTube. Nothing leaves the box for this. Plain Kotlin without Android, so it is tested on a PC
 * (tools/voice-test).
 */
object Commands {
    sealed class Do {
        data class Open(val name: String, val pkg: String) : Do()
        /** Look for [query] in [where]: youtube, netflix, prime, kodi or store. */
        data class Search(val query: String, val where: String) : Do()
        /** Up (above 0) or down, in presses of the volume button. */
        data class Volume(val steps: Int) : Do()
        data class Mute(val on: Boolean) : Do()
        /** What is playing: play, pause, stop, next, previous, forward or rewind. */
        data class Media(val key: String) : Do()
        /** Answer in the voice panel: time, date, weather or rain, [day] days from today. */
        data class Tell(val what: String, val day: Int = 0) : Do()
        /** home, settings, wifi, screensaver or weather (its page). */
        data class Go(val where: String) : Do()
        data class NoApp(val name: String) : Do()
        object Off : Do()
        object FreeTv : Do()
        object Help : Do()
        object Cancel : Do()
    }

    /** What kind of thing [d] is, for the log (never what was said). */
    fun kind(d: Do) = when (d) {
        is Do.Open -> "open an app"; is Do.Search -> "look in ${d.where}"; is Do.Volume, is Do.Mute -> "volume"; is Do.Media -> d.key; is Do.Tell -> "tell the ${d.what}"
        is Do.Go -> "go to ${d.where}"; is Do.NoApp -> "no such app"; Do.Off -> "turn off"; Do.FreeTv -> "free tv"; Do.Help -> "help"; Do.Cancel -> "never mind"
    }

    class App(val label: String, val pkg: String)

    const val YOUTUBE = "com.google.android.youtube.tv"
    const val PRIME = "com.amazon.amazonvideo.livingroom"
    const val NETFLIX = "com.netflix.ninja"
    const val KODI = "org.xbmc.kodi"
    const val STORE = "com.android.vending"

    /** Other names people use, and how speech recognition likes to spell them. */
    private val NAMES = mapOf(
        "youtube" to YOUTUBE, "you tube" to YOUTUBE,
        "prime" to PRIME, "prime video" to PRIME, "amazon" to PRIME, "amazon prime" to PRIME, "amazon video" to PRIME, "amazon prime video" to PRIME,
        "netflix" to NETFLIX, "net flix" to NETFLIX, "netflicks" to NETFLIX,
        "kodi" to KODI, "cody" to KODI, "codi" to KODI, "kody" to KODI, "coty" to KODI,
        "play store" to STORE, "google play" to STORE, "google play store" to STORE, "app store" to STORE, "the store" to STORE,
    )
    private val PLACES = mapOf(YOUTUBE to "youtube", NETFLIX to "netflix", PRIME to "prime", KODI to "kodi", STORE to "store")
    private val DAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")

    /** The best of what the recognizer thinks was said: the first that is more than something to look up. */
    fun understand(heard: List<String>, apps: List<App>, weekday: Int = 1): Do {
        val all = heard.filter { it.isNotBlank() }.map { understand(it, apps, weekday) }
        return all.firstOrNull { !(it is Do.Search && it.where == "youtube") && it !is Do.NoApp } ?: all.firstOrNull() ?: Do.Cancel
    }

    /** [weekday]: today, 1 for Sunday to 7 for Saturday (as Android's Calendar counts). */
    fun understand(said: String, apps: List<App>, weekday: Int = 1): Do {
        val s = tidy(said)
        if (s.isEmpty() || s.matches(CANCEL)) return Do.Cancel
        if (s.matches(HELP)) return Do.Help
        if (s.matches(OFF)) return Do.Off
        media(s)?.let { return it }
        volume(s)?.let { return it }
        if (s.matches(TIME)) return Do.Tell("time")
        if (s.matches(DATE)) return Do.Tell("date")
        weather(s, weekday)?.let { return it }
        if (s.matches(HOME)) return Do.Go("home")
        if (s.matches(SAVER)) return Do.Go("screensaver")
        if (s.matches(SETTINGS)) return Do.Go("settings")
        if (s.matches(WIFI)) return Do.Go("wifi")
        if (s.matches(FREE)) return Do.FreeTv
        INSTALL.matchEntire(s)?.let { return Do.Search(it.groupValues[1], "store") }
        // "cooking videos on youtube", "search netflix for comedies", "youtube cat videos"
        ON.matchEntire(s)?.let { m -> if (m.groupValues[1] !in setOf("put", "turn", "go")) place(m.groupValues[2])?.let { return look(m.groupValues[1], it) } }
        FOR.matchEntire(s)?.let { m -> place(m.groupValues[1])?.let { return look(m.groupValues[2], it) } }
        NAMED.matchEntire(s)?.let { return look(it.groupValues[1], "youtube") }
        app(s, apps, near = false)?.let { return it }
        OPEN.matchEntire(s)?.let { m ->
            val what = m.groupValues[1].removeSuffix(" app").removeSuffix(" application")
            return app(what, apps, near = true) ?: Do.NoApp(what)
        }
        WATCH.matchEntire(s)?.let { m -> return app(m.groupValues[1].removeSuffix(" app"), apps, near = false) ?: look(m.groupValues[1], "youtube") }
        return look(s, "youtube")
    }

    // --- the rules ---------------------------------------------------------------------------------------------

    private const val TVS = "(the |this |my )?(tv|television|telly|box|screen|everything)"
    private val CANCEL = Regex("cancel|never ?mind|nothing|forget it|stop listening|no|nope")
    private val HELP = Regex("help|commands|what can (i|you) (say|do|ask).*|what do i say")
    private val OFF = Regex("(turn|switch|shut|power) (off|down)( $TVS)?|(turn|switch|shut|power) ($TVS|it) (off|down)|good ?night|goodbye|bye|bye bye|go to sleep|sleep|shut ?down|power off|off")
    private val TIME = Regex("(what('s| is) )?(the )?time( is it)?( now)?|what time is it( now| right now)?|tell me the time")
    private val DATE = Regex("(what('s| is) )?(the |today's )?date( today| is it)?|what day is it( today)?|what('s| is) today( 's date)?|what('s| is) the day( today)?")
    private val HOME = Regex("(go |take me |back |return )*(to )?(the )?home( ?screen| page)?|(close|exit|quit|leave)( (this|it|that|the app|app|the video|this app|everything))?")
    private val SAVER = Regex("(start |show |open |turn on )?(the )?screen ?saver")
    private val SETTINGS = Regex("(open |go to |show |show me )?(the |tv |my )?(tv )?settings")
    private val WIFI = Regex("(open |go to |show |check )?(the |my )?(wifi|network|internet)( settings| connection)?")
    private val FREE = Regex("(open |go to |watch |start |play |put on |turn on |show )?(the )?(free ?tv|live ?tv)")
    private val INSTALL = Regex("(?:install|download|get me|get) (?:the )?(.+?)(?: app| from the (?:play |app )?store)?")
    private const val PLACE = "you ?tube|net ?flix|netflicks|prime video|amazon prime video|amazon prime|amazon video|prime|amazon|kodi|cody|codi|kody|(?:the )?(?:google )?play store|google play|the app store"
    private const val ASK = "(?:search|search for|look for|look up|look|find|find me|play|play me|watch|show|show me|put on|open|start)"
    private val ON = Regex("(?:$ASK )?(?:for )?(.+?) (?:on|in|from|using|with|at) ($PLACE)")
    private val FOR = Regex("(?:search|open|go to|check|look on|look in|ask|start) ($PLACE) (?:for|and (?:search|look|find|play|watch|put on|show me)(?: for)?|to (?:search|find|play)(?: for)?) (.+)")
    private val NAMED = Regex("(?:you ?tube) (.+)")
    private val OPEN = Regex("(?:open|open up|launch|start|start up|go to|switch to|run|bring up|take me to) (?:the |my )?(.+)")
    private val WATCH = Regex("$ASK (?:for )?(?:me )?(.+)")

    /** Small words said to be polite, or to a different assistant. */
    private val BEFORE = Regex("^(hey|hi|hello|ok|okay|google|gemini|alexa|siri|tv ?os|tv|please|just|can you|could you|would you|will you|can we|can i|i want to|i wanna|i would like to|i'd like to|i want you to|let's|lets|go ahead and|um|uh|so|and) ")
    private val AFTER = Regex(" (please|for me|now|right now|thanks|thank you|today please)$")

    private fun tidy(said: String): String {
        var s = said.lowercase().replace('’', '\'').replace("wi-fi", "wifi").replace("wi fi", "wifi").replace("t.v.", "tv").replace(Regex("\\bt v\\b"), "tv")
            .replace(Regex("[^\\p{L}\\p{N}'&+ ]"), " ").replace(Regex("\\s+"), " ").trim()
        while (true) { val t = s.replace(BEFORE, "").replace(AFTER, ""); if (t == s || t.isBlank()) return s; s = t.trim() }
    }

    private const val IT = "( (it|this|that|the (video|movie|show|music|song|film|episode)))?"
    private val MEDIA = listOf(
        Regex("pause$IT") to "pause", Regex("(play|resume|continue|unpause|keep (playing|watching|going))$IT") to "play",
        Regex("stop( playing| watching)?$IT") to "stop", Regex("(next|skip)( (one|song|video|track|episode|ad|this|it|to the next( one)?))?") to "next",
        Regex("(previous|last|go to the previous)( (one|song|video|track|episode))?") to "previous",
        Regex("(fast ?forward|skip (ahead|forward)|go forward)( .*)?") to "forward", Regex("(rewind|skip back(wards?)?|go back(wards?)? .*)( .*)?") to "rewind",
    )

    private fun media(s: String) = MEDIA.firstOrNull { s.matches(it.first) }?.let { Do.Media(it.second) }

    private fun volume(s: String): Do? {
        if (s.matches(Regex("mute( .{0,12})?|silence|turn (off )?(the )?sound( off)?|turn off (the )?(sound|volume)"))) return Do.Mute(true)
        if (s.matches(Regex("un ?mute( .{0,12})?|turn (on )?(the )?sound( on)?|turn on (the )?(sound|volume)"))) return Do.Mute(false)
        if (!s.matches(Regex("(turn|make|put|set|raise|lower|increase|decrease|reduce|bring) (it|the volume|volume|the sound|the tv|this) ?(up|down|louder|quieter|softer|lower|higher)?( .*)?|(the )?(volume|sound) (up|down)( .*)?|(turn (up|down) (it|the volume|volume|the sound|the tv)|louder|quieter|softer|too loud|too quiet|it's too (loud|quiet))( .*)?"))) return null
        val up = Regex("\\b(up|louder|higher|raise|increase|quiet)\\b").containsMatchIn(s)
        val down = Regex("\\b(down|quieter|softer|lower|decrease|reduce|loud)\\b").containsMatchIn(s)
        if (up == down) return null
        val n = when { Regex("\\b(a (little|bit|tad)|slightly)\\b").containsMatchIn(s) -> 2; Regex("\\b(a lot|way|much)\\b").containsMatchIn(s) -> 8; else -> 4 }
        return Do.Volume(if (up) n else -n)
    }

    private fun weather(s: String, weekday: Int): Do? {
        if (s.matches(Regex("(play|search|find|watch|look|put on|open youtube|youtube|install|download)\\b.*")) || s.endsWith("youtube")) return null
        val rain = Regex("\\b(rain|raining|rainy|umbrella|snow|snowing|snowy|storm|storms)\\b").containsMatchIn(s)
        val any = Regex("\\b(weather|forecast|temperature|degrees)\\b").containsMatchIn(s) ||
            s.matches(Regex("(how|is it|will it|what('s| is) it like).*\\b(hot|cold|warm|sunny|cloudy|windy|outside)\\b.*"))
        if (!any && !(rain && s.matches(Regex("(will|is|do|does|should|when|any|chance|how)\\b.*|rain|snow|rain (today|tomorrow)|snow (today|tomorrow)")))) return null
        if (Regex("\\b(week|weekend|next days|hourly|page|forecast)\\b").containsMatchIn(s) && !Regex("\\b(today|tomorrow|tonight)\\b").containsMatchIn(s)) return Do.Go("weather")
        val named = DAYS.indexOfFirst { Regex("\\b$it\\b").containsMatchIn(s) }
        val day = when { "tomorrow" in s -> 1; named >= 0 -> (named + 1 - weekday + 7) % 7; else -> 0 }
        return Do.Tell(if (rain) "rain" else "weather", day)
    }

    // --- names -------------------------------------------------------------------------------------------------

    private fun place(name: String) = NAMES[name.removePrefix("the ").trim()]?.let { PLACES[it] }

    private fun look(query: String, where: String) = Do.Search(query.trim().removePrefix("for ").removePrefix("videos of ").trim(), where)

    /** The installed app called [name], or close to it ([near]: a slip of the recognizer or part of the name will do). */
    private fun app(name: String, apps: List<App>, near: Boolean): Do.Open? {
        val n = name.trim()
        NAMES[n]?.let { pkg -> apps.firstOrNull { it.pkg == pkg }?.let { return Do.Open(it.label, it.pkg) } }
        val byName = apps.map { it to tidy(it.label) }
        byName.firstOrNull { it.second == n || it.second.replace(" ", "") == n.replace(" ", "") }?.let { return Do.Open(it.first.label, it.first.pkg) }
        if (!near || n.length < 3) return null
        byName.firstOrNull { (_, l) -> l.startsWith("$n ") || l.endsWith(" $n") || " $n " in " $l " }?.let { return Do.Open(it.first.label, it.first.pkg) }
        val best = byName.minByOrNull { slips(it.second, n) } ?: return null
        return if (slips(best.second, n) <= if (n.length >= 7) 2 else 1) Do.Open(best.first.label, best.first.pkg) else null
    }

    /** How many letters are different, missing or too many. */
    private fun slips(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }
}
