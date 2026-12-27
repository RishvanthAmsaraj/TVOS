package dev.tvos.launcher

import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Being the TV's home screen, set up from the TV itself, without a computer: Android's own question where it has one, else its list of
 * home apps. Some TVs give the Home button to their own home screen whatever is chosen (Google TV): there TV OS's buttons service
 * takes the button (see [PowerService]).
 */
object HomeApp {
    private fun home() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    /** Android's Home button brings up TV OS. */
    fun isOurs(c: Context) =
        c.packageManager.resolveActivity(home(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == c.packageName

    private fun question(c: Context): Intent? {
        if (FireOs.isFireTv(c)) return null
        if (Build.VERSION.SDK_INT >= 29) {
            val r = c.getSystemService(RoleManager::class.java)
            if (r != null && r.isRoleAvailable(RoleManager.ROLE_HOME) && !r.isRoleHeld(RoleManager.ROLE_HOME))
                r.createRequestRoleIntent(RoleManager.ROLE_HOME).takeIf { it.resolveActivity(c.packageManager) != null }?.let { return it }
        }
        return Intent(Settings.ACTION_HOME_SETTINGS).takeIf { it.resolveActivity(c.packageManager) != null }
    }

    fun canAsk(c: Context) = question(c) != null

    /** (For a result: Android only shows its question to an app that waits for the answer.) */
    fun ask(a: Activity): Boolean = try { question(a)?.let { a.startActivityForResult(it, ASK); true } ?: false } catch (e: Exception) { false }

    /** TV OS's buttons service is switched on (Settings, Accessibility). */
    fun buttonsOn(c: Context) =
        Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains(c.packageName) == true

    private fun buttonsScreen(c: Context) =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).takeIf { !FireOs.isFireTv(c) && it.resolveActivity(c.packageManager) != null }

    fun canAskButtons(c: Context) = buttonsScreen(c) != null
    fun askButtons(a: Activity): Boolean = try { buttonsScreen(a)?.let { a.startActivity(it); true } ?: false } catch (e: Exception) { false }

    /** The TV's own home screen, while it is there: inputs, live TV and the maker's extras live in it. */
    fun other(c: Context): Intent? = c.packageManager.queryIntentActivities(home(), 0)
        .firstOrNull { it.activityInfo.packageName != c.packageName && it.activityInfo.packageName !in NOT_HOMES && it.activityInfo.exported }
        ?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(ComponentName(it.activityInfo.packageName, it.activityInfo.name)) }

    /** Stand-ins Android keeps for when there is no home at all, and set-up wizards. */
    private val NOT_HOMES = setOf("com.android.settings", "com.android.tv.settings", "com.google.android.tungsten.setupwraith", "com.google.android.tv.setup", "com.android.provision")
    private const val ASK = 9
}
