package app.groundwork.focus

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.telecom.TelecomManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class LaunchableApp(val packageName: String, val label: String)

/**
 * Everything the focus feature needs to know about other apps. It only sees
 * apps that have a launcher icon (declared with a <queries> intent filter, not
 * QUERY_ALL_PACKAGES) and only reads which app is in the foreground through
 * Usage Access, which the person grants in system settings.
 */
@Singleton
class DeviceApps @Inject constructor(@ApplicationContext private val context: Context) {
    private val pm = context.packageManager

    /** Packages that are never blocked: calls, emergency, settings, home screen, this app. */
    fun alwaysAllowed(): Set<String> {
        val result = mutableSetOf(context.packageName, "com.android.settings", "com.android.systemui", "android")
        result += EMERGENCY_PACKAGES
        runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()?.let(result::add)
        runCatching { Settings.Secure.getString(context.contentResolver, "sms_default_application") }.getOrNull()?.let(result::add)
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        pm.queryIntentActivities(home, 0).forEach { result += it.activityInfo.packageName }
        val dial = Intent(Intent.ACTION_DIAL)
        pm.queryIntentActivities(dial, 0).forEach { result += it.activityInfo.packageName }
        return result
    }

    /** Apps the person may choose to block, without the always-allowed ones. */
    fun blockableApps(): List<LaunchableApp> {
        val allowed = alwaysAllowed()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName !in allowed }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun label(packageName: String): String = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    /**
     * The package most recently moved to the foreground in the last [lookbackMs],
     * or null when that can't be determined (no Usage Access, or no events).
     */
    fun foregroundPackage(nowMs: Long, lookbackMs: Long = 10_000L): String? {
        if (!hasUsageAccess()) return null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val events = usm.queryEvents(nowMs - lookbackMs, nowMs)
        val event = UsageEvents.Event()
        var latest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) latest = event.packageName
        }
        return latest
    }

    /** Foreground time per app for one day, from the system's usage records. */
    fun usageForDay(startMs: Long, endMs: Long): List<Pair<String, Long>> {
        if (!hasUsageAccess()) return emptyList()
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val events = usm.queryEvents(startMs, endMs)
        val event = UsageEvents.Event()
        val totals = mutableMapOf<String, Long>()
        val opened = mutableMapOf<String, Long>()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> opened[event.packageName] = event.timeStamp
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val from = opened.remove(event.packageName) ?: continue
                    totals[event.packageName] = (totals[event.packageName] ?: 0L) + (event.timeStamp - from)
                }
            }
        }
        val now = minOf(endMs, System.currentTimeMillis())
        opened.forEach { (pkg, from) -> totals[pkg] = (totals[pkg] ?: 0L) + (now - from) }
        return totals.filterKeys { it != context.packageName && it !in alwaysAllowed() }
            .toList()
            .sortedByDescending { it.second }
    }

    companion object {
        val EMERGENCY_PACKAGES = setOf(
            "com.android.emergency",
            "com.google.android.apps.safetyhub",
            "com.android.phone",
            "com.android.server.telecom",
            "com.google.android.dialer",
            "com.samsung.android.emergencymode.service",
        )
    }
}

