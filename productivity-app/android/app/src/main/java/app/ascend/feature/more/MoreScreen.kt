package app.ascend.feature.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ascend.core.data.TaskRepository
import app.ascend.core.prefs.SettingsStore
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.premium.PremiumState
import app.ascend.core.util.plural
import app.ascend.designsystem.AscendColors
import app.ascend.designsystem.GroupLabel
import app.ascend.designsystem.ListGroup
import app.ascend.designsystem.Panel
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.Tag
import app.ascend.designsystem.ThemeMode
import app.ascend.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val premium: PremiumRepository,
    private val settings: SettingsStore,
    tasks: TaskRepository,
) : ViewModel() {
    val premiumState = premium.state
    val theme = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.Dark)
    val pending = tasks.pendingChanges.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    fun refresh() = viewModelScope.launch { premium.refresh() }

    /** Dark → Light → Match phone → Dark. */
    fun nextTheme() = viewModelScope.launch {
        settings.setTheme(
            when (theme.value) {
                ThemeMode.Dark -> ThemeMode.Light
                ThemeMode.Light -> ThemeMode.System
                ThemeMode.System -> ThemeMode.Dark
            },
        )
    }
}

private data class Module(val route: String, val title: String)

private val modules = listOf(
    Module(Routes.ROUTINES, "Routines"),
    Module(Routes.GOALS, "Goals"),
    Module(Routes.ATTENTION, "Attention training"),
    Module(Routes.DISCIPLINE, "Screen time"),
    Module(Routes.CYCLE, "Break the Cycle"),
    Module(Routes.CHALLENGES, "Challenges"),
    Module(Routes.LEADERBOARD, "Leaderboard"),
    Module(Routes.REPORTS, "Reports"),
    Module(Routes.PLAN, "Plan"),
)

/** The fifth tab: who you are, every other part of Ascend, and settings. */
@Composable
fun MoreScreen(
    onOpen: (String) -> Unit,
    displayName: String? = null,
    onSignOut: () -> Unit = {},
    vm: ProfileViewModel = hiltViewModel(),
) {
    val premiumState by vm.premiumState.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }

    ScreenFrame("Profile", subtitle = "Account, preferences and tools") {
        item { AccountCard(displayName, premiumState, onUpgrade = { onOpen(Routes.PREMIUM) }) }
        item {
            GroupLabel("Modules")
            ListGroup(Modifier.padding(top = 8.dp)) {
                modules.forEach { m -> NavRow(m.title, onClick = { onOpen(m.route) }) }
            }
        }
        item {
            GroupLabel("Settings")
            ListGroup(Modifier.padding(top = 8.dp)) {
                Row(onClick = vm::nextTheme) {
                    Text("Theme", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Tag(
                        when (theme) { ThemeMode.Dark -> "Dark"; ThemeMode.Light -> "Light"; ThemeMode.System -> "Match phone" },
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                NavRow(
                    "Ascend Premium",
                    onClick = { onOpen(Routes.PREMIUM) },
                    value = when {
                        premiumState.isLifetime -> "Lifetime"
                        premiumState.hasPremium -> "Premium"
                        premiumState is PremiumState.Known -> "Free plan"
                        else -> null
                    },
                    valueColor = if (premiumState.hasPremium) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NavRow("Redeem code", onClick = { onOpen(Routes.REDEEM) })
                NavRow("Settings", onClick = { onOpen(Routes.SETTINGS) })
            }
        }
        item {
            SecondaryButton(
                "Sign out",
                { confirmSignOut = true },
                Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = {
                Text(
                    if (pending > 0) "${plural(pending, "change", "changes")} made offline ${if (pending == 1) "hasn't" else "haven't"} synced yet and will be lost if you sign out now."
                    else "Your data stays in your account. Anything saved on this phone is cleared.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }) {
                    Text("Sign out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AccountCard(displayName: String?, premium: PremiumState, onUpgrade: () -> Unit) {
    val name = displayName?.takeIf { it.isNotBlank() } ?: "Your account"
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(48.dp).clearAndSetSemantics { },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(initials(displayName), style = MaterialTheme.typography.titleMedium)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        premium.isLifetime -> "Lifetime Premium"
                        premium.hasPremium -> "Premium"
                        else -> "Signed in"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (premium.hasPremium) AscendColors.mint else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (premium is PremiumState.Known && !premium.hasPremium) {
                Surface(
                    onClick = onUpgrade,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        "Upgrade",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** "Tess Ng" → "TN"; a single name gives one letter; no name gives "A" for Ascend. */
internal fun initials(name: String?): String {
    val parts = name?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
    return when {
        parts.isEmpty() -> "A"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts.first().take(1) + parts.last().take(1)).uppercase()
    }
}
