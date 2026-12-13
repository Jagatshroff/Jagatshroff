package app.ascend.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Where a streak stands within its current seven-day run. */
data class StreakWeek(val streak: Int) {
    /** Completed days in the current week, 0..7. A finished week shows as full. */
    val daysThisWeek: Int = when {
        streak <= 0 -> 0
        streak % 7 == 0 -> 7
        else -> streak % 7
    }
    /** 1 for the first week, 2 for the second, and so on. */
    val week: Int = if (streak <= 0) 1 else (streak - 1) / 7 + 1

    fun label(): String = when {
        streak <= 0 -> "Day one starts with your next check-in"
        daysThisWeek == 7 -> if (week == 1) "Full week. That's a real habit forming." else "Week $week complete"
        else -> "${StreakPalette.names[daysThisWeek - 1]}" + if (week > 1) " of week $week" else ""
    }
}

/**
 * Seven cells, one per day of the current run. Each completed day takes its own
 * shade, from pale grey to black to orange, so day seven is unmistakable.
 * Upcoming days are outlined and quiet.
 */
@Composable
fun SevenDayStreak(streak: Int, modifier: Modifier = Modifier, compact: Boolean = false) {
    val week = StreakWeek(streak)
    val days = LocalStreakDays.current
    val reduceMotion = rememberReduceMotion()
    Column(
        modifier.clearAndSetSemantics { contentDescription = "Streak: $streak ${if (streak == 1) "day" else "days"}. ${week.label().removeSuffix(".")}." },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
            for (index in 0 until 7) {
                val done = index < week.daysThisWeek
                val shade = days[index]
                val fill by animateColorAsState(
                    if (done) shade.fill else Color.Transparent,
                    animationSpec = tween(if (reduceMotion) 0 else 260),
                    label = "streak-day",
                )
                val shape = RoundedCornerShape(if (compact) 6.dp else 10.dp)
                Surface(
                    color = fill,
                    shape = shape,
                    modifier = Modifier
                        .weight(1f)
                        .height(if (compact) 10.dp else 36.dp)
                        .let { if (done) it else it.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) },
                ) {
                    if (!compact) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 36.dp)) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelMedium.merge(NumericStyle),
                                fontWeight = if (done) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (done) shade.onFill else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (!compact) {
            Text(
                week.label(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (week.daysThisWeek == 7) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
