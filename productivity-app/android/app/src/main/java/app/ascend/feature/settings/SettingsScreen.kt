package app.ascend.feature.settings

import app.ascend.core.util.plural
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ascend.BuildConfig
import app.ascend.core.auth.SessionCleaner
import app.ascend.core.billing.BillingRepository
import app.ascend.core.data.TaskRepository
import app.ascend.core.network.ApiJson
import app.ascend.core.network.AscendApi
import app.ascend.core.network.Preferences
import app.ascend.core.network.PreferencesPatch
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import app.ascend.core.prefs.SettingsStore
import app.ascend.core.reminders.ReminderScheduler
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.Panel
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.SwitchRow
import app.ascend.designsystem.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement

data class SettingsUi(val loading: Boolean = true, val prefs: Preferences? = null, val error: String? = null, val busy: Boolean = false, val restoring: Boolean = false)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: AscendApi,
    private val settings: SettingsStore,
    private val cleaner: SessionCleaner,
    private val reminders: app.ascend.core.reminders.ReminderScheduler,
    private val billing: BillingRepository,
    tasks: TaskRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(SettingsUi())
    val ui = _ui.asStateFlow()
    val theme = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.Dark)
    val pending = tasks.pendingChanges.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private var exported: JsonElement? = null

    init { load() }

    /** Restores a Google Play subscription; the answer comes back as a snackbar. */
    fun restorePurchases() {
        if (_ui.value.restoring) return
        _ui.update { it.copy(restoring = true) }
        viewModelScope.launch {
            val report = billing.restore()
            _ui.update { it.copy(restoring = false) }
            messages.tryEmit(report.message)
        }
    }

    fun load() = viewModelScope.launch {
        apiCall { api.me() }.fold(
            onSuccess = { me ->
                val p = me.preferences ?: Preferences()
                reminders.setEnabled("tasks", p.remindTasks)
                reminders.setEnabled("routines", p.remindRoutines)
                reminders.setEnabled(ReminderScheduler.FOCUS_END, p.remindFocusEnd)
                _ui.update { it.copy(loading = false, prefs = p, error = null) }
            },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }

    fun setTheme(mode: ThemeMode) = viewModelScope.launch {
        settings.setTheme(mode)
        apiCall { api.updatePreferences(PreferencesPatch(theme = mode.name.lowercase())) }
    }

    fun update(patch: PreferencesPatch, local: Preferences.() -> Preferences) {
        val before = _ui.value.prefs ?: return
        val after = before.local()
        _ui.update { it.copy(prefs = after) }
        reminders.setEnabled("tasks", after.remindTasks)
        reminders.setEnabled("routines", after.remindRoutines)
        reminders.setEnabled(ReminderScheduler.FOCUS_END, after.remindFocusEnd)
        viewModelScope.launch {
            apiCall { api.updatePreferences(patch) }.onFailure { e ->
                _ui.update { it.copy(prefs = before) }
                messages.tryEmit(e.failure.message)
            }
        }
    }

    /** Fetches the export first; the screen then asks where to save it. */
    fun prepareExport(onReady: () -> Unit) = viewModelScope.launch {
        _ui.update { it.copy(busy = true) }
        apiCall { api.export() }.fold(
            onSuccess = { exported = it; onReady() },
            onFailure = { e -> messages.tryEmit(e.failure.message) },
        )
        _ui.update { it.copy(busy = false) }
    }

    fun writeExport(uri: Uri) = viewModelScope.launch {
        val data = exported ?: return@launch
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(ApiJson.encodeToString(JsonElement.serializer(), data).toByteArray()) }
            }.isSuccess
        }
        exported = null
        messages.tryEmit(if (ok) "Your data was saved." else "Couldn't save the file.")
    }

    fun deleteAccount(onDeleted: () -> Unit) = viewModelScope.launch {
        _ui.update { it.copy(busy = true) }
        apiCall { api.deleteAccount() }.fold(
            onSuccess = { cleaner.clear(); onDeleted() },
            onFailure = { e -> messages.tryEmit(e.failure.message) },
        )
        _ui.update { it.copy(busy = false) }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onSignedOut: () -> Unit, onOpenPremium: () -> Unit = {}, vm: SettingsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> uri?.let(vm::writeExport) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val context = LocalContext.current
    // Turning a reminder on is the moment to ask, if the phone hasn't allowed notifications yet.
    fun askIfNeeded(on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    ScreenFrame("Settings", onBack = onBack, snackbar = snackbar, subtitle = "Appearance, reminders and your data") {
        item {
            SectionLabel("Appearance")
            SingleChoice(ThemeMode.entries, theme, { when (it) { ThemeMode.System -> "Match phone"; ThemeMode.Light -> "Light"; ThemeMode.Dark -> "Dark" } }, vm::setTheme)
        }
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        ui.prefs?.let { p ->
            item {
                SectionLabel("Reminders")
                SwitchRow("Tasks", p.remindTasks, { v -> askIfNeeded(v); vm.update(PreferencesPatch(remindTasks = v)) { copy(remindTasks = v) } }, detail = "10 minutes before tasks that have a time")
                SwitchRow("Routines", p.remindRoutines, { v -> askIfNeeded(v); vm.update(PreferencesPatch(remindRoutines = v)) { copy(remindRoutines = v) } }, detail = "10 minutes before today's routine activities")
                SwitchRow("Habits", p.remindHabits, { v -> vm.update(PreferencesPatch(remindHabits = v)) { copy(remindHabits = v) } }, detail = "Saved for later: habit reminders aren't sent yet")
                SwitchRow("When focus ends", p.remindFocusEnd, { v -> askIfNeeded(v); vm.update(PreferencesPatch(remindFocusEnd = v)) { copy(remindFocusEnd = v) } })
            }
            item {
                SectionLabel("Privacy")
                SwitchRow(
                    "Show me on the leaderboard", p.leaderboardVisible,
                    { v -> vm.update(PreferencesPatch(leaderboardVisible = v)) { copy(leaderboardVisible = v) } },
                    detail = "Only your display name and points are shown. Break the Cycle is never included.",
                )
                SwitchRow("Reduce motion", p.reduceMotion, { v -> vm.update(PreferencesPatch(reduceMotion = v)) { copy(reduceMotion = v) } })
            }
        }
        item {
            SectionLabel("Premium")
            Panel {
                Text("See your plan, subscribe, or redeem a code.", style = MaterialTheme.typography.bodyMedium)
                SecondaryButton("Premium", onOpenPremium, Modifier.fillMaxWidth())
                QuietButton(
                    if (ui.restoring) "Restoring…" else "Restore purchases",
                    { vm.restorePurchases() },
                    Modifier.fillMaxWidth(),
                    enabled = !ui.restoring,
                )
            }
        }
        item {
            SectionLabel("Your data")
            Panel {
                Text("Download a copy of everything stored for your account, as a JSON file.", style = MaterialTheme.typography.bodyMedium)
                SecondaryButton("Export my data", { vm.prepareExport { save.launch("ascend-export-${LocalDate.now()}.json") } }, Modifier.fillMaxWidth(), enabled = !ui.busy)
            }
        }
        item {
            SectionLabel("Account")
            Column {
                QuietButton("Sign out", { confirmSignOut = true }, Modifier.fillMaxWidth())
                QuietButton("Delete my account…", { confirmDelete = true }, Modifier.fillMaxWidth())
            }
            val uri = LocalUriHandler.current
            QuietButton("Privacy policy", { uri.openUri(BuildConfig.PRIVACY_POLICY_URL) }, Modifier.fillMaxWidth())
            val context = androidx.compose.ui.platform.LocalContext.current
            QuietButton(
                "About Ascend",
                { context.startActivity(android.content.Intent(context, app.ascend.about.AboutActivity::class.java)) },
                Modifier.fillMaxWidth(),
            )
            Text("Ascend ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignedOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        var typed by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your account?") },
            text = {
                Column {
                    Text("This permanently deletes your account, plan, tasks, habits, focus history, points and Break the Cycle data. It can't be undone. Consider exporting your data first.")
                    OutlinedTextField(typed, { typed = it }, label = { Text("Type DELETE to confirm") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = typed == "DELETE" && !ui.busy, onClick = { vm.deleteAccount { confirmDelete = false; onSignedOut() } }) { Text("Delete forever") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
