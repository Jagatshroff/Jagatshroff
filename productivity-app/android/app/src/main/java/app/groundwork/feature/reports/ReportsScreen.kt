package app.groundwork.feature.reports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.Report
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.util.Dates
import app.groundwork.core.util.minutesLabel
import app.groundwork.core.util.percent
import app.groundwork.designsystem.BarChart
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.InfoNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.SectionLabel
import app.groundwork.designsystem.SingleChoice
import app.groundwork.designsystem.Stat
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReportsUi(val period: String = "week", val anchor: LocalDate = LocalDate.now(), val loading: Boolean = true, val report: Report? = null, val error: String? = null)

@HiltViewModel
class ReportsViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(ReportsUi())
    val ui = _ui.asStateFlow()
    init { load() }

    fun setPeriod(p: String) { _ui.update { it.copy(period = p, anchor = LocalDate.now()) }; load() }
    fun shift(by: Long) {
        _ui.update {
            val next = if (it.period == "week") it.anchor.plusWeeks(by) else it.anchor.plusMonths(by)
            it.copy(anchor = minOf(next, LocalDate.now()))
        }
        load()
    }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = true, error = null) }
        val s = _ui.value
        apiCall { api.report(s.period, s.anchor.toString()) }.fold(
            onSuccess = { r -> _ui.update { it.copy(loading = false, report = r) } },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }
}

/** "+12 pts" style change against the previous period, or null when there's nothing to compare. */
fun changeText(now: Double?, before: Double?): String? {
    if (now == null || before == null) return null
    val diff = ((now - before) * 100).roundToInt()
    return when {
        diff > 0 -> "up $diff pts"
        diff < 0 -> "down ${-diff} pts"
        else -> "same as before"
    }
}

@Composable
fun ReportsScreen(onBack: () -> Unit, vm: ReportsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    ScreenFrame("Reports", onBack = onBack) {
        item { SingleChoice(listOf("week", "month"), ui.period, { if (it == "week") "Week" else "Month" }, vm::setPeriod) }
        val r = ui.report
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.shift(-1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Previous ${ui.period}") }
                Text(
                    r?.let { "${Dates.friendly(Dates.parse(it.start))} – ${Dates.friendly(Dates.parse(it.end))}" } ?: "",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { vm.shift(1) }, enabled = r?.complete == true) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next ${ui.period}")
                }
            }
        }
        if (ui.loading && r == null) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        if (r == null) return@ScreenFrame
        if (!r.complete) item { InfoNotice("This ${r.period} isn't over yet, so these numbers will still change.") }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Tasks done", "${r.tasks.completed}/${r.tasks.planned}", detail = changeText(r.tasks.completionRate, r.previous?.taskCompletionRate))
                    Stat("Routines", percent(r.routines.completionRate), detail = changeText(r.routines.completionRate, r.previous?.routineCompletionRate))
                    Stat("Habits", percent(r.habits.consistency), detail = changeText(r.habits.consistency, r.previous?.habitConsistency))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Focus", minutesLabel(r.focus.focusMinutes))
                    Stat("Sessions finished", percent(r.focus.completionRate))
                    Stat("Points", "${r.points}")
                }
            }
        }
        if (r.tasks.byWeekday.any { it > 0 }) {
            item {
                Panel {
                    SectionLabel("Tasks completed by weekday")
                    BarChart(r.tasks.byWeekday.mapIndexed { i, n -> Dates.dayNarrow(i + 1) to n.toFloat() })
                }
            }
        }
        if (r.focus.perDay.any { it.minutes > 0 }) {
            item {
                Panel {
                    SectionLabel("Focus minutes per day")
                    BarChart(r.focus.perDay.map { (if (r.period == "week") Dates.dayNarrow(Dates.parse(it.date).dayOfWeek.value) else Dates.parse(it.date).dayOfMonth.toString()) to it.minutes.toFloat() }, unit = "min")
                }
            }
        }
        item { SectionLabel("What stands out") }
        if (r.insights.isEmpty()) item { Text("Not enough activity yet to say anything reliable. Check back after a few more days.", style = MaterialTheme.typography.bodyMedium) }
        items(r.insights, key = { it.text }) { i ->
            Panel {
                Text(i.text, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Based on: ${i.evidence} · ${when (i.confidence) { "high" -> "clear pattern"; "medium" -> "likely pattern"; else -> "early sign, few data points" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
