package app.groundwork.feature.discipline

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.util.minutesLabel
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.InfoNotice
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.SectionLabel
import app.groundwork.designsystem.SingleChoice
import app.groundwork.designsystem.Stat
import app.groundwork.focus.DeviceApps
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppUsage(val label: String, val minutes: Int)
data class DisciplineUi(val hasAccess: Boolean = false, val range: Int = 1, val apps: List<AppUsage> = emptyList(), val totalMinutes: Int = 0)

/**
 * Screen time read on the device from Android's usage records. It never
 * leaves the phone: nothing here is sent to the server.
 */
@HiltViewModel
class DisciplineViewModel @Inject constructor(private val apps: DeviceApps) : ViewModel() {
    private val _ui = MutableStateFlow(DisciplineUi())
    val ui = _ui.asStateFlow()

    fun load(range: Int = _ui.value.range) = viewModelScope.launch {
        val access = apps.hasUsageAccess()
        if (!access) return@launch _ui.update { it.copy(hasAccess = false, range = range) }
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now().minusDays(range - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = System.currentTimeMillis()
        val usage = withContext(Dispatchers.IO) {
            apps.usageForDay(start, end).map { (pkg, ms) -> AppUsage(apps.label(pkg), (ms / 60_000).toInt()) }.filter { it.minutes > 0 }
        }
        _ui.value = DisciplineUi(true, range, usage.take(15), usage.sumOf { it.minutes })
    }
}

@Composable
fun DisciplineScreen(onBack: () -> Unit, vm: DisciplineViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    ScreenFrame("Screen time", onBack = onBack) {
        if (!ui.hasAccess) {
            item {
                Panel {
                    Text("See where your phone time goes", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Allow Usage access to see which apps you used and for how long. This stays on your phone. " +
                            "Groundwork can't see what you do inside apps.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    PrimaryButton("Open usage access settings", { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, Modifier.fillMaxWidth())
                }
            }
            return@ScreenFrame
        }
        item { SingleChoice(listOf(1, 7), ui.range, { if (it == 1) "Today" else "Last 7 days" }, { vm.load(it) }) }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Total", minutesLabel(ui.totalMinutes))
                    if (ui.range == 7) Stat("Daily average", minutesLabel(ui.totalMinutes / 7))
                }
            }
        }
        item { SectionLabel("Most used") }
        if (ui.apps.isEmpty()) item { EmptyState("Nothing yet", "No app use recorded for this period.") }
        val max = ui.apps.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
        items(ui.apps, key = { it.label }) { a ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(a.label, style = MaterialTheme.typography.bodyLarge)
                Text(minutesLabel(a.minutes), style = MaterialTheme.typography.bodyMedium)
            }
            LinearProgressIndicator(progress = { a.minutes / max.toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        item {
            InfoNotice("Times are estimates from Android's usage records and can differ slightly from the system's Digital Wellbeing screen.")
        }
    }
}
