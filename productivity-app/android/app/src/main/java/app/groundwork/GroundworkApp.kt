package app.groundwork

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.groundwork.core.auth.ClerkAuthRepository
import app.groundwork.focus.FocusNotifications
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class GroundworkApp : Application(), Configuration.Provider {
    @Inject lateinit var auth: ClerkAuthRepository
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override fun onCreate() {
        super.onCreate()
        auth.initialize()
        FocusNotifications.createChannels(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()
}
