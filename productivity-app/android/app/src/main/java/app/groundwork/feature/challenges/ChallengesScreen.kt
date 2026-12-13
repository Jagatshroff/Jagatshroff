package app.groundwork.feature.challenges

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.Challenge
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton
import app.groundwork.designsystem.ScreenFrame
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChallengesUi(val loading: Boolean = true, val items: List<Challenge> = emptyList(), val error: String? = null)

@HiltViewModel
class ChallengesViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(ChallengesUi())
    val ui = _ui.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init { load() }

    fun load() = viewModelScope.launch {
        _ui.value = apiCall { api.challenges() }.fold(
            onSuccess = { ChallengesUi(false, it.challenges) },
            onFailure = { e -> _ui.value.copy(loading = false, error = e.failure.message) },
        )
    }

    fun join(c: Challenge) = perform("Joined. Progress counts from today.") { api.joinChallenge(c.id) }
    fun leave(c: Challenge) = perform("You left the challenge. No penalty.") { api.leaveChallenge(c.id) }

    private fun perform(ok: String, block: suspend () -> Unit) = viewModelScope.launch {
        apiCall { block() }.fold(onSuccess = { messages.tryEmit(ok); load() }, onFailure = { e -> messages.tryEmit(e.failure.message) })
    }
}

private fun metricText(c: Challenge) = when (c.metric) {
    "reading_minutes" -> "${c.dailyTarget} min of reading"
    "focus_minutes" -> "${c.dailyTarget} min of focus"
    "habit_days" -> "all your habits for the day"
    "routine_days" -> "${c.dailyTarget} routine activities"
    "task_days" -> "${c.dailyTarget} tasks"
    else -> c.metric
}

@Composable
fun ChallengesScreen(onBack: () -> Unit, vm: ChallengesViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    ScreenFrame("Challenges", onBack = onBack, snackbar = snackbar) {
        item {
            Text(
                "Optional. Progress comes from what you already log, so there's nothing extra to track. Leaving a challenge has no penalty.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        items(ui.items, key = { it.id }) { c ->
            Panel {
                Text(c.title, style = MaterialTheme.typography.titleMedium)
                Text(c.description, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Do ${metricText(c)} on ${c.requiredDays} of ${c.durationDays} days.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val p = c.progress
                when (p?.state) {
                    "in_progress" -> {
                        LinearProgressIndicator(progress = { p.qualifyingDays / p.requiredDays.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Text("${p.qualifyingDays} of ${p.requiredDays} days · ${p.daysLeft} days left", style = MaterialTheme.typography.bodySmall)
                        QuietButton("Leave", { vm.leave(c) })
                    }
                    "completed" -> {
                        Text("Completed. Well done.", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        QuietButton("Do it again", { vm.join(c) })
                    }
                    "not_reached" -> {
                        Text("Finished with ${p.qualifyingDays} of ${p.requiredDays} days. Every one of those days counted.", style = MaterialTheme.typography.bodySmall)
                        QuietButton("Try again", { vm.join(c) })
                    }
                    else -> PrimaryButton("Join", { vm.join(c) })
                }
            }
        }
    }
}
