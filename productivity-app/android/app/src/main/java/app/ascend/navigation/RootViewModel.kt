package app.ascend.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ascend.core.auth.AuthRepository
import app.ascend.core.auth.AuthState
import app.ascend.core.auth.SessionCleaner
import app.ascend.core.network.AscendApi
import app.ascend.core.network.Me
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import app.ascend.core.prefs.SettingsStore
import app.ascend.core.billing.BillingRepository
import app.ascend.core.network.ServerAddress
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.reminders.ReminderScheduler
import app.ascend.designsystem.ThemeMode
import app.ascend.focus.FocusController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Where the app should be, decided from the sign-in state and the account's progress. */
sealed interface RootState {
    data object Loading : RootState
    data object NotConfigured : RootState
    data class Problem(val message: String) : RootState
    data object SignedOut : RootState
    data object Onboarding : RootState
    data object NeedsPlan : RootState
    data class Ready(val displayName: String?) : RootState
}

@HiltViewModel
class RootViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val api: AscendApi,
    private val settings: SettingsStore,
    private val cleaner: SessionCleaner,
    private val reminders: ReminderScheduler,
    private val premium: PremiumRepository,
    private val billing: BillingRepository,
    val server: ServerAddress,
    focus: FocusController,
) : ViewModel() {
    private val _state = MutableStateFlow<RootState>(RootState.Loading)
    val state: StateFlow<RootState> = _state.asStateFlow()
    val theme: StateFlow<ThemeMode> = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.Dark)

    init {
        focus.resumeIfNeeded(afterRestart = false)
        viewModelScope.launch {
            auth.state.distinctUntilChanged { a, b -> a::class == b::class }.collect { onAuth(it) }
        }
    }

    private suspend fun onAuth(state: AuthState) {
        _state.value = when (state) {
            AuthState.Initializing -> RootState.Loading
            AuthState.NotConfigured -> RootState.NotConfigured
            is AuthState.Failed -> RootState.Problem(state.message)
            AuthState.SignedOut -> RootState.SignedOut
            is AuthState.SignedIn -> { loadAccount(); return }
        }
    }

    /** Re-reads the account; called after onboarding or plan approval too. */
    fun refresh() {
        viewModelScope.launch { loadAccount() }
    }

    private suspend fun loadAccount() {
        if (_state.value !is RootState.Ready) _state.value = RootState.Loading
        apiCall { api.me() }.fold(
            onSuccess = { me ->
                settings.markReachedMain(me.onboardingStatus == "completed" && me.hasActivePlan)
                // Keep the phone's reminder switches in step with what was chosen in onboarding or on another device.
                me.preferences?.let { p ->
                    reminders.setEnabled("tasks", p.remindTasks)
                    reminders.setEnabled("routines", p.remindRoutines)
                    reminders.setEnabled(ReminderScheduler.FOCUS_END, p.remindFocusEnd)
                }
                _state.value = route(me)
                // Premium is always read from the server: on launch and on every sign-in.
                premium.refresh()
                // A purchase that finished while the app was closed or offline is confirmed now.
                // Separate, so a slow Play Store never holds up sign-in.
                viewModelScope.launch { billing.confirmMissed() }
            },
            onFailure = { error ->
                // Offline after a previous successful start: let the person use their cached data.
                _state.value = when {
                    error.failure.isOffline && settings.reachedMain() -> RootState.Ready(null)
                    error.failure.isOffline -> RootState.Problem(unreachableMessage())
                    else -> RootState.Problem(error.failure.message)
                }
            },
        )
    }

    /** Called when the app comes back to the foreground, so a change made elsewhere shows up. */
    fun onResume() {
        if (_state.value is RootState.Ready) viewModelScope.launch { premium.refresh() }
    }

    /** Test builds: points the app at another server and tries again. */
    fun useServer(input: String): Result<String> = server.set(input).onSuccess { refresh() }

    fun signOut() {
        viewModelScope.launch {
            cleaner.clear()
            auth.signOut()
        }
    }

    companion object {
        /**
         * Shown when the first load after signing in can't reach the API. Debug builds say which
         * address they use: the default only exists inside the Android emulator.
         */
        fun unreachableMessage(): String =
            "You're signed in, but Ascend couldn't reach its server, so your plan and onboarding can't load. " +
                "Check your internet connection and try again."

        /**
         * Test builds only: which server the build is using and what to do about it. The
         * built-in default (10.0.2.2) only exists inside the Android emulator.
         */
        fun serverHelp(address: String): String = when {
            address.contains("10.0.2.2") ->
                "This test build looks for the server at $address. That address only exists inside the Android emulator, " +
                    "so on a phone it never connects. Run the Ascend backend on a computer on the same Wi-Fi and enter " +
                    "that computer's address below, for example http://192.168.1.20:8080."
            address.contains("localhost") || address.contains("127.0.0.1") ->
                "This test build looks for the server at $address, which on a phone means the phone itself. " +
                    "Connect the phone by USB and run adb reverse tcp:8080 tcp:8080, or enter your computer's Wi-Fi address below."
            else -> "This test build looks for the server at $address. Check that the backend is running there " +
                "and that the phone is on the same network."
        }

        fun route(me: Me): RootState = when {
            me.onboardingStatus != "completed" -> RootState.Onboarding
            !me.hasActivePlan -> RootState.NeedsPlan
            else -> RootState.Ready(me.profile?.displayName)
        }
    }
}
