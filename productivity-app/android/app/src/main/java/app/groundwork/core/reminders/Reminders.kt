package app.groundwork.core.reminders

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.groundwork.MainActivity
import app.groundwork.R
import app.groundwork.focus.FocusNotifications
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class Reminder(val key: String, val title: String, val date: LocalDate, val time: String, val kind: String)

/**
 * Schedules local reminders a few minutes before timed tasks and routine
 * activities. They are inexact (WorkManager), so they can arrive a little late
 * when the phone is dozing; nothing here needs the exact-alarm permission.
 */
@Singleton
class ReminderScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    fun setEnabled(kind: String, enabled: Boolean) = prefs.edit().putBoolean(kind, enabled).apply()
    fun isEnabled(kind: String) = prefs.getBoolean(kind, true)

    fun schedule(reminders: List<Reminder>, now: LocalDateTime = LocalDateTime.now()) {
        val wm = WorkManager.getInstance(context)
        reminders.forEach { r ->
            val name = "reminder-${r.kind}-${r.key}-${r.date}"
            val delay = delayFor(r, now)
            if (delay == null || !isEnabled(r.kind)) {
                wm.cancelUniqueWork(name)
                return@forEach
            }
            val request = OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .setInputData(Data.Builder().putString("title", r.title).putString("time", r.time).putString("kind", r.kind).build())
                .build()
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun cancel(kind: String, key: String, date: LocalDate) =
        WorkManager.getInstance(context).cancelUniqueWork("reminder-$kind-$key-$date")

    companion object {
        /** The "when a focus session ends" notification, posted by FocusService. */
        const val FOCUS_END = "focus_end"

        fun isEnabled(context: Context, kind: String) =
            context.getSharedPreferences("reminders", Context.MODE_PRIVATE).getBoolean(kind, true)

        const val LEAD_MINUTES = 10L

        /** Time until the reminder should fire, or null if that moment has passed. */
        fun delayFor(r: Reminder, now: LocalDateTime): Duration? {
            val at = runCatching { LocalDateTime.of(r.date, LocalTime.parse(r.time)).minusMinutes(LEAD_MINUTES) }.getOrNull() ?: return null
            val delay = Duration.between(now, at)
            return delay.takeIf { !it.isNegative }
        }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val title = inputData.getString("title") ?: return Result.success()
        val time = inputData.getString("time").orEmpty()
        if (ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return Result.success()
        val open = PendingIntent.getActivity(
            applicationContext, title.hashCode(),
            Intent(applicationContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "today"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, FocusNotifications.CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("Starts at ${app.groundwork.core.util.Dates.clock(time)}")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(applicationContext).notify(title.hashCode(), notification) }
        return Result.success()
    }
}
