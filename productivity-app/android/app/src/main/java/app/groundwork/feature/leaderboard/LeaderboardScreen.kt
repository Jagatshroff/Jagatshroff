package app.groundwork.feature.leaderboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.Leaderboard
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.InfoNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.NumericStyle
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.Stat
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LeaderboardUi(val loading: Boolean = true, val board: Leaderboard? = null, val error: String? = null)

@HiltViewModel
class LeaderboardViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(LeaderboardUi())
    val ui = _ui.asStateFlow()
    init { load() }
    fun load() = viewModelScope.launch {
        _ui.value = apiCall { api.leaderboard() }.fold(
            onSuccess = { LeaderboardUi(false, it) },
            onFailure = { e -> LeaderboardUi(false, _ui.value.board, e.failure.message) },
        )
    }
}

@Composable
fun LeaderboardScreen(onBack: () -> Unit, vm: LeaderboardViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    ScreenFrame("Leaderboard", onBack = onBack) {
        item {
            Text(
                "All time. Each completed task earns 10 points, counted once and checked by our server. Tied scores share a rank.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        val board = ui.board ?: return@ScreenFrame
        board.me?.let { me ->
            item {
                Panel {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Stat("Your points", "${me.points}")
                        Stat("Your rank", me.rank?.let { "#$it of ${board.total}" } ?: "—")
                    }
                    if (!me.visible) InfoNotice("You're hidden from the leaderboard. Others can't see you; change this in Settings.")
                }
            }
        }
        if (board.entries.isEmpty()) item { EmptyState("No one here yet", "Complete a task to be the first.") }
        items(board.entries, key = { "${it.rank}-${it.displayName}-${it.points}-${it.isCurrentUser}" }) { e ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .background(if (e.isCurrentUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background, MaterialTheme.shapes.small)
                    .padding(horizontal = 12.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Rank ${e.rank}, ${e.displayName}${if (e.isCurrentUser) " (you)" else ""}, ${e.points} points" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${e.rank}", style = MaterialTheme.typography.titleMedium.merge(NumericStyle), modifier = Modifier.width(48.dp))
                Text(e.displayName + if (e.isCurrentUser) " (you)" else "", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("${e.points}", style = MaterialTheme.typography.titleMedium.merge(NumericStyle))
            }
        }
    }
}
