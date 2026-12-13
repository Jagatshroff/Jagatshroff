package app.groundwork.focus.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.FocusStats
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.apiCall
import app.groundwork.focus.ActiveFocus
import app.groundwork.focus.DeviceApps
import app.groundwork.focus.EarlyExit
import app.groundwork.focus.FocusController
import app.groundwork.focus.FocusMode
import app.groundwork.focus.FocusStore
import app.groundwork.focus.LaunchableApp
import app.groundwork.focus.StartRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Permissions(val usageAccess: Boolean, val overlay: Boolean)

data class FocusSetup(
    val mode: FocusMode = FocusMode.Standard,
    val minutes: Int = 25,
    val blocked: Set<String> = emptySet(),
)

@HiltViewModel
class FocusViewModel @Inject constructor(
    private val controller: FocusController,
    private val apps: DeviceApps,
    private val store: FocusStore,
    private val api: GroundworkApi,
) : ViewModel() {
    val session: StateFlow<ActiveFocus?> = controller.session
    private val _setup = MutableStateFlow(FocusSetup(blocked = store.lastBlockedPackages))
    val setup = _setup.asStateFlow()
    private val _apps = MutableStateFlow<List<LaunchableApp>?>(null)
    val installedApps = _apps.asStateFlow()
    private val _permissions = MutableStateFlow(Permissions(false, false))
    val permissions = _permissions.asStateFlow()
    private val _stats = MutableStateFlow<FocusStats?>(null)
    val stats = _stats.asStateFlow()
    /** When the person asked to end a strict session early; null when not asking. */
    private val _exitRequestedAt = MutableStateFlow<Long?>(null)
    val exitRequestedAt = _exitRequestedAt.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init {
        refreshPermissions()
        loadStats()
    }

    fun refreshPermissions() {
        _permissions.value = Permissions(apps.hasUsageAccess(), apps.canDrawOverlays())
    }

    fun loadApps() {
        if (_apps.value != null) return
        viewModelScope.launch { _apps.value = withContext(Dispatchers.IO) { apps.blockableApps() } }
    }

    fun loadStats() = viewModelScope.launch {
        val to = LocalDate.now()
        apiCall { api.focusStats(to.minusDays(6).toString(), to.toString()) }.onSuccess { _stats.value = it }
    }

    fun edit(transform: FocusSetup.() -> FocusSetup) = _setup.update(transform)

    fun start(taskInstanceId: String?, taskTitle: String?) {
        val s = _setup.value
        val mode = if (taskInstanceId != null && s.mode == FocusMode.Standard) FocusMode.TaskLock else s.mode
        val result = runCatching {
            controller.start(StartRequest(mode, s.minutes, if (mode.strict || s.blocked.isNotEmpty()) s.blocked else emptySet(), taskInstanceId, taskTitle)).getOrThrow()
        }
        result.onFailure { messages.tryEmit(it.message ?: "Couldn't start the session.") }
    }

    fun requestExit() { _exitRequestedAt.value = System.currentTimeMillis() }
    fun cancelExit() { _exitRequestedAt.value = null }

    fun confirmExit() {
        val at = _exitRequestedAt.value ?: return
        if (controller.endEarly(at)) _exitRequestedAt.value = null
        else messages.tryEmit("Wait for the countdown to finish first.")
    }

    fun emergencyExit() {
        controller.emergencyExit()
        _exitRequestedAt.value = null
    }

    fun reflect(rating: Int) = controller.setReflection(rating)

    fun dismiss() {
        controller.dismissFinished()
        loadStats()
    }

    fun cooldownSeconds(mode: FocusMode) = EarlyExit.cooldownFor(mode)
    fun label(pkg: String) = apps.label(pkg)
}
