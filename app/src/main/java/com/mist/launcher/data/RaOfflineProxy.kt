package com.mist.launcher.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONObject

/**
 * A thin client for RAOfflineProxy (https://github.com/misantronic/RAOfflineProxy, GPL-3.0), a separate
 * app that lets emulators keep earning RetroAchievements while offline, queuing unlocks locally until it
 * can upload them. Mist's own achievement progress ([MainViewModel.syncRetroAchievements]) is read straight
 * from RetroAchievements' own server, so a queued-but-not-yet-uploaded unlock won't show there until the
 * proxy actually uploads it \u2014 which might be a while, if the device stays offline. This fills that gap
 * by reading the proxy's own pending-award queue (for whichever game it's currently tracking, the only
 * thing its content provider exposes) through that provider, so the sync can overlay those unlocks onto
 * what the server still thinks is true.
 */
object RaOfflineProxy {
    private const val AUTHORITY = "com.raofflineproxy.config"
    private val URI: Uri = Uri.parse("content://$AUTHORITY")
    private val AWARDS_URI: Uri = Uri.parse("content://$AUTHORITY/awards")

    private var observing = false

    /** A "dangerous" permission the proxy's own manifest declares; Mist has to ask for it like any other. */
    const val READ_AWARDS_PERMISSION = "com.raofflineproxy.permission.READ_AWARDS"

    /** One achievement the proxy has queued for upload, keyed the same way RetroAchievements' own API
     * ids achievements, so it lines up directly with [AchievementEntry.id]. */
    class Pending(val gameId: Int, val achievementIds: Set<String>)

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.resolveContentProvider(AUTHORITY, 0) != null }.getOrDefault(false)

    fun hasPermission(context: Context) =
        context.checkSelfPermission(READ_AWARDS_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The achievements RAOfflineProxy has queued but hasn't yet sent to RetroAchievements' own server, for
     * whichever game it's currently tracking \u2014 null if it's not installed, not permitted, or has
     * nothing queued right now. */
    fun pending(context: Context): Pending? {
        if (!isInstalled(context) || !hasPermission(context)) return null
        return runCatching {
            val result = context.contentResolver.call(URI, "awards", null, null) ?: return null
            val json = result.getString("awards") ?: return null
            val o = JSONObject(json)
            val gameId = o.getJSONObject("game").getInt("id")
            val pendingArr = o.getJSONArray("pending")
            val ids = (0 until pendingArr.length()).map { pendingArr.getJSONObject(it).getInt("achievementId").toString() }.toSet()
            if (ids.isEmpty()) null else Pending(gameId, ids)
        }.getOrNull()
    }

    /** RAOfflineProxy has no broadcast for a new award, only `ContentResolver.notifyChange` on this URI
     * (its docs say that reaches an active observer right away, and one in the background within ~10s) \u2014
     * so this is as close to instant as its own API gets. A no-op once already watching, or before the
     * proxy is installed and permitted (call again later, e.g. on resume, once it might be). */
    fun observeAwards(context: Context, onChange: () -> Unit) {
        if (observing || !isInstalled(context) || !hasPermission(context)) return
        observing = true
        context.contentResolver.registerContentObserver(
            AWARDS_URI,
            false,
            object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = onChange()
            },
        )
    }
}
