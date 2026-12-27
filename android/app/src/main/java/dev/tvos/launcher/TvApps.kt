package dev.tvos.launcher

import android.content.Context

/** What the remote's app buttons and "free TV" open: the first of these that is installed. */
object TvApps {
    val YOUTUBE = listOf("com.google.android.youtube.tv", "com.amazon.firetv.youtube")
    val FREE = listOf("tv.pluto.android", "com.tubitv", "com.tubitv.ott", "com.plexapp.android", "org.xbmc.kodi")
    val LIVE = listOf("com.google.android.youtube.tvunplugged", "com.sling", "com.google.android.tv", "tv.pluto.android", "com.amazon.amazonvideo.livingroom")

    fun first(c: Context, of: List<String>): String? = of.firstOrNull {
        c.packageManager.getLeanbackLaunchIntentForPackage(it) != null || c.packageManager.getLaunchIntentForPackage(it) != null
    }
}
