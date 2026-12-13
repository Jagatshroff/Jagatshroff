package app.groundwork.core.auth

import android.content.Context
import androidx.work.WorkManager
import app.groundwork.core.data.OutboxDao
import app.groundwork.core.data.TaskDao
import app.groundwork.core.prefs.SettingsStore
import app.groundwork.focus.FocusStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Removes everything this account left on the device, for sign-out and account deletion. */
@Singleton
class SessionCleaner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tasks: TaskDao,
    private val outbox: OutboxDao,
    private val settings: SettingsStore,
    private val focus: FocusStore,
) {
    suspend fun clear() {
        WorkManager.getInstance(context).cancelAllWork()
        tasks.clear()
        outbox.clear()
        // A running session is stopped by its service once the stored session is gone.
        focus.update { null }
        settings.markReachedMain(false)
    }
}
