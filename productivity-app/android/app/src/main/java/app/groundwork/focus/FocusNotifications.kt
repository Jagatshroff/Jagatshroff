package app.groundwork.focus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object FocusNotifications {
    const val CHANNEL_SESSION = "focus_session"
    const val CHANNEL_RESULT = "focus_result"
    const val CHANNEL_REMINDERS = "reminders"
    const val ONGOING_ID = 41
    const val RESULT_ID = 42

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_SESSION, "Focus session in progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows the time left while a focus session runs."
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_RESULT, "Focus session finished", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Tells you when a focus session ends."
                },
                NotificationChannel(CHANNEL_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Task, routine and habit reminders you turned on."
                },
            ),
        )
    }
}
