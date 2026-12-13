package app.groundwork.focus

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.groundwork.MainActivity
import app.groundwork.R
import app.groundwork.core.reminders.ReminderScheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps a focus session running while the app is in the background. Every
 * second it checks which app is in the foreground (through Usage Access) and,
 * if it is one the person chose to block, brings up [BlockActivity].
 *
 * It uses only public APIs: no accessibility service, no device admin, no
 * root. It cannot stop the person from force-stopping this app, removing Usage
 * Access or uninstalling it; FOCUS_TIMER_LIMITATIONS.md explains this.
 */
@AndroidEntryPoint
class FocusService : LifecycleService() {
    @Inject lateinit var store: FocusStore
    @Inject lateinit var apps: DeviceApps
    @Inject lateinit var controller: FocusController

    private var loop: Job? = null
    private var allowed: Set<String> = emptySet()
    private var lastBlockLaunchMs = 0L
    private var permissionLossRecorded = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val session = store.current()
        if (session == null || !session.isRunning) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, FocusNotifications.ONGOING_ID, ongoing(session, System.currentTimeMillis()), type)
        allowed = apps.alwaysAllowed()
        if (loop?.isActive != true) loop = lifecycleScope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        val nm = getSystemService(NotificationManager::class.java)
        var tick = 0
        while (lifecycleScope.isActive) {
            val now = System.currentTimeMillis()
            val session = store.current()
            if (session == null || !session.isRunning) break
            if (session.hasElapsed(now)) {
                store.update { it?.finish("completed", now) }
                controller.enqueueSync()
                if (ReminderScheduler.isEnabled(this, ReminderScheduler.FOCUS_END)) {
                    nm?.notify(FocusNotifications.RESULT_ID, finished(session))
                }
                break
            }
            if (session.blockedPackages.isNotEmpty()) enforce(session, now)
            if (tick % 15 == 0) nm?.notify(FocusNotifications.ONGOING_ID, ongoing(session, now))
            tick++
            delay(1_000)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun enforce(session: ActiveFocus, now: Long) {
        if (!apps.hasUsageAccess()) {
            if (!permissionLossRecorded) {
                permissionLossRecorded = true
                store.update { it?.record("permission_lost", now) }
            }
            return
        }
        permissionLossRecorded = false
        val foreground = apps.foregroundPackage(now) ?: return
        if (!shouldBlock(foreground, session, allowed, now)) return
        store.update { it?.blockedAttempt(foreground, now) }
        // Re-launching the block screen every tick would fight the person; once every 2 s is enough.
        if (now - lastBlockLaunchMs < 2_000) return
        lastBlockLaunchMs = now
        if (apps.canDrawOverlays()) {
            startActivity(BlockActivity.intent(this, foreground))
        } else {
            store.update { it?.record("enforcement_failed", now, foreground) }
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_ROUTE, "focus"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ongoing(session: ActiveFocus, now: Long): Notification {
        val minutesLeft = (session.remainingSeconds(now) + 59) / 60
        return NotificationCompat.Builder(this, FocusNotifications.CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(session.taskTitle ?: session.focusMode.label)
            .setContentText(if (minutesLeft <= 1) "Less than a minute left" else "$minutesLeft minutes left")
            .setWhen(session.endsAtMs)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .build()
    }

    private fun finished(session: ActiveFocus): Notification =
        NotificationCompat.Builder(this, FocusNotifications.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Focus session complete")
            .setContentText("${session.plannedSeconds / 60} minutes of ${session.taskTitle ?: "focus"}. Nice work.")
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
}
