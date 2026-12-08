package com.mist.launcher.data

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process

data class InstalledApp(val pkg: String, val label: String, val isGame: Boolean, val installed: Long)

object Apps {
    @Suppress("DEPRECATION")
    fun installed(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { info ->
                val game = info.category == ApplicationInfo.CATEGORY_GAME ||
                    info.flags and ApplicationInfo.FLAG_IS_GAME != 0
                val since = try {
                    pm.getPackageInfo(info.packageName, 0).firstInstallTime
                } catch (e: PackageManager.NameNotFoundException) {
                    0L
                }
                InstalledApp(info.packageName, info.loadLabel(pm).toString(), game, since)
            }
    }

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** package name -> last time it was on screen */
    fun recentlyUsed(context: Context, days: Int): Map<String, Long> {
        if (!hasUsageAccess(context)) return emptyMap()
        val now = System.currentTimeMillis()
        val since = now - days * 86_400_000L
        val stats = context.getSystemService(UsageStatsManager::class.java)
            .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, since, now) ?: return emptyMap()
        return stats.filter { it.lastTimeUsed >= since && it.totalTimeInForeground > 0 }
            .groupBy { it.packageName }
            .mapValues { (_, v) -> v.maxOf { it.lastTimeUsed } }
    }
}
