package dev.tvos.launcher

import android.content.Context

/**
 * TV OS's looks. The lake: a mountain lake in the light of the hour, the clock standing behind its peak. The photo: one picture that
 * stays, with the time in the right pill: the one that comes with TV OS, or the user's own (background.jpg in TV OS's files folder).
 */
object Look {
    const val LAKE = "lake"
    const val PHOTO = "photo"
    const val OWN = "own"

    private fun prefs(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** The looks this TV has. */
    fun all(c: Context) = if (Live.photo(c).length() > 0) listOf(LAKE, PHOTO, OWN) else listOf(LAKE, PHOTO)

    /** The chosen one. A photo of the user's own, put on the TV, is shown until another look is chosen. */
    fun now(c: Context): String {
        val has = all(c)
        return prefs(c).getString("look", null)?.takeIf { it in has } ?: if (OWN in has) OWN else LAKE
    }

    fun choose(c: Context, look: String) = prefs(c).edit().putString("look", look).apply()

    fun next(c: Context): String { val l = all(c); return l[(l.indexOf(now(c)) + 1) % l.size] }

    fun label(look: String) = when (look) { LAKE -> R.string.look_lake; PHOTO -> R.string.look_photo; else -> R.string.look_own }
}
