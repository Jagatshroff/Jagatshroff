package app.groundwork.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.groundwork.core.auth.AuthRepository
import app.groundwork.core.auth.AuthState
import app.groundwork.core.auth.SessionCleaner
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.Me
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.prefs.SettingsStore
import app.groundwork.core.reminders.ReminderScheduler
import app.groundwork.designsystem.ThemeMode
import app.groundwork.focus.FocusController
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
    private val api: GroundworkApi,
    private val settings: SettingsStore,
    private val cleaner: SessionCleaner,
    private val reminders: ReminderScheduler,
    focus: FocusController,
) : ViewModel() {
    private val _state = MutableStateFlow<RootState>(RootState.Loading)
    val state: StateFlow<RootState> = _state.asStateFlow()
    val theme: StateFlow<ThemeMode> = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.System)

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
            },
            onFailure = { error ->
                // Offline after a previous successful start: let the person use their cached data.
                _state.value = if (error.failure.isOffline && settings.reachedMain()) RootState.Ready(null)
                else RootState.Problem(error.failure.message)
            },
        )
    }

    fun signOut() {
        viewModelScope.launch {
            cleaner.clear()
            auth.signOut()
        }
    }

    companion object {
        fun route(me: Me): RootState = when {
            me.onboardingStatus != "completed" -> RootState.Onboarding
            !me.hasActivePlan -> RootState.NeedsPlan
            else -> RootState.Ready(me.profile?.displayName)
        }
    }
}
