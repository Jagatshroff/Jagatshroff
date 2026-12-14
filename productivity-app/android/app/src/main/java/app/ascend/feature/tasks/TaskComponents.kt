package app.ascend.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import app.ascend.designsystem.AscendColors
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ascend.core.data.TaskInstanceEntity
import app.ascend.core.util.Dates
import app.ascend.core.util.minutesLabel

@Composable
fun priorityColor(priority: String): Color = when (priority) {
    "critical" -> MaterialTheme.colorScheme.error
    "high" -> AscendColors.amber
    "medium" -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> AscendColors.textMuted
}

data class TaskMenu(
    val onSkip: (() -> Unit)? = null,
    val onTomorrow: (() -> Unit)? = null,
    val onPickDate: (() -> Unit)? = null,
    val onDuplicate: (() -> Unit)? = null,
    val onDelete: (() -> Unit)? = null,
    val onFocus: (() -> Unit)? = null,
)

@Composable
fun TaskRow(task: TaskInstanceEntity, onToggle: () -> Unit, menu: TaskMenu, modifier: Modifier = Modifier, showDate: Boolean = false) {
    val done = task.status == "completed"
    val skipped = task.status == "skipped"
    // Each task is its own card, as in the designs: a square check, the title, then its details.
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = done,
            onCheckedChange = { onToggle() },
            enabled = !skipped,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.secondary,
                checkmarkColor = MaterialTheme.colorScheme.onSecondary,
                uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            modifier = Modifier.semantics { contentDescription = if (done) "Mark ${task.title} as not done" else "Mark ${task.title} as done" },
        )
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                task.title,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done || skipped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PRIORITIES[task.priority]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = priorityColor(task.priority)) }
                val details = listOfNotNull(
                    if (showDate) Dates.friendly(Dates.parse(task.date)) else null,
                    task.startTime?.let { Dates.clock(it) },
                    task.estimatedMinutes?.let { minutesLabel(it) },
                    "repeats".takeIf { task.recurring },
                    "skipped".takeIf { skipped },
                    "waiting to sync".takeIf { task.pendingSync },
                )
                if (details.isNotEmpty()) {
                    Text("· " + details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More for ${task.title}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (task.status == "pending") {
                menu.onFocus?.let { a -> DropdownMenuItemCompat("Focus on this") { open = false; a() } }
                menu.onSkip?.let { a -> DropdownMenuItemCompat("Skip today") { open = false; a() } }
                menu.onTomorrow?.let { a -> DropdownMenuItemCompat("Move to tomorrow") { open = false; a() } }
                menu.onPickDate?.let { a -> DropdownMenuItemCompat("Move to another day…") { open = false; a() } }
            }
            menu.onDuplicate?.let { a -> DropdownMenuItemCompat("Duplicate") { open = false; a() } }
            menu.onDelete?.let { a -> DropdownMenuItemCompat("Delete…") { open = false; a() } }
        }
    }
    }
}

@Composable
private fun DropdownMenuItemCompat(label: String, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(label) }, onClick = onClick)
