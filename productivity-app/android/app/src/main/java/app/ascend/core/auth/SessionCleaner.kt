package app.ascend.core.auth

import android.content.Context
import androidx.work.WorkManager
import app.ascend.core.billing.BillingRepository
import app.ascend.core.data.OutboxDao
import app.ascend.core.data.TaskDao
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.prefs.SettingsStore
import app.ascend.focus.FocusStore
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
    private val premium: PremiumRepository,
    private val billing: BillingRepository,
) {
    suspend fun clear() {
        WorkManager.getInstance(context).cancelAllWork()
        tasks.clear()
        outbox.clear()
        // A running session is stopped by its service once the stored session is gone.
        focus.update { null }
        settings.markReachedMain(false)
        premium.clear()
        billing.clear()
    }
}
