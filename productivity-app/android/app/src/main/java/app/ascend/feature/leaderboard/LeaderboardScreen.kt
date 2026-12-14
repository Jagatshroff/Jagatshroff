package app.ascend.feature.leaderboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import app.ascend.core.network.LeaderboardEntry
import app.ascend.core.network.ReportName
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
import androidx.compose.foundation.layout.size
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ascend.core.network.AscendApi
import app.ascend.core.network.Leaderboard
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.Panel
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.Stat
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LeaderboardUi(val loading: Boolean = true, val board: Leaderboard? = null, val error: String? = null)

/** Why someone reports a name; the API's reason codes, in plain words. */
val REPORT_REASONS = listOf(
    "offensive" to "Offensive or hateful",
    "impersonation" to "Pretends to be someone else",
    "spam" to "Spam or advertising",
    "other" to "Something else",
)

@HiltViewModel
class LeaderboardViewModel @Inject constructor(private val api: AscendApi) : ViewModel() {
    private val _ui = MutableStateFlow(LeaderboardUi())
    val ui = _ui.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val messages = _messages.asSharedFlow()
    init { load() }

    fun report(entryId: String, reason: String) = viewModelScope.launch {
        apiCall { api.reportName(ReportName(entryId, reason)) }.fold(
            onSuccess = {
                _messages.tryEmit("Thanks for reporting. You won't see this name again.")
                load()
            },
            onFailure = { e -> _messages.tryEmit(e.failure.message) },
        )
    }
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
    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var reporting by remember { mutableStateOf<LeaderboardEntry?>(null) }
    ScreenFrame("Leaderboard", onBack = onBack, snackbar = snackbar, subtitle = "Points from completed tasks") {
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
                        // A hidden account isn't counted in the total, so never show a rank past it.
                        Stat("Your rank", me.rank?.let { "#$it of ${maxOf(board.total, it)}" } ?: "—")
                    }
                    if (!me.visible) InfoNotice("You're hidden from the leaderboard. Others can't see you; change this in Settings.")
                    if (board.entries.any { it.isCurrentUser && it.hiddenFromOthers }) {
                        InfoNotice("Others reported your display name, so they see \"Ascend member\" instead. Choose a new name in your profile to show it again.")
                    }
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
                if (!e.isCurrentUser && !e.nameHidden && e.entryId != null) {
                    IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.ContextClick); reporting = e }) {
                        Icon(Icons.Outlined.Flag, contentDescription = "Report ${e.displayName}'s name", tint = app.ascend.designsystem.AscendColors.textMuted, modifier = Modifier.size(20.dp))
                    }
                } else {
                    Spacer(Modifier.width(48.dp))
                }
            }
        }
    }
    reporting?.let { entry ->
        var reason by remember(entry) { mutableStateOf(REPORT_REASONS.first().first) }
        AlertDialog(
            onDismissRequest = { reporting = null },
            title = { Text("Report this name?") },
            text = {
                Column(Modifier.selectableGroup()) {
                    Text(
                        "\"${entry.displayName}\" will be hidden for you straight away. If others report it too, it's hidden for everyone.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    REPORT_REASONS.forEach { (code, label) ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = reason == code, role = Role.RadioButton, onClick = { reason = code }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = reason == code, onClick = null)
                            Text(label, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    entry.entryId?.let { vm.report(it, reason) }
                    reporting = null
                }) { Text("Report") }
            },
            dismissButton = { TextButton(onClick = { reporting = null }) { Text("Cancel") } },
        )
    }
}
