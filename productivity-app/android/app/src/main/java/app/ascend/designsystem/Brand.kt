package app.ascend.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The Ascend mark: two rising bars and an upward arrow, drawn on a 28-unit grid. */
@Composable
fun AscendMark(modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val u = this.size.width / 28f
        val r = CornerRadius(1.5f * u, 1.5f * u)
        drawRoundRect(color.copy(alpha = 0.45f), Offset(3 * u, 17 * u), Size(5 * u, 8 * u), r)
        drawRoundRect(color.copy(alpha = 0.72f), Offset(11.5f * u, 11 * u), Size(5 * u, 14 * u), r)
        val arrow = Path().apply {
            moveTo(20 * u, 4.5f * u)
            lineTo(25 * u, 9.5f * u)
            lineTo(22 * u, 9.5f * u)
            lineTo(22 * u, 25 * u)
            lineTo(18 * u, 25 * u)
            lineTo(18 * u, 9.5f * u)
            lineTo(15 * u, 9.5f * u)
            close()
        }
        drawPath(arrow, color)
    }
}

/** The mark and the name, as at the top of Welcome. */
@Composable
fun AscendWordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AscendMark(size = 26.dp)
        Text("Ascend", style = MaterialTheme.typography.titleMedium)
    }
}

/** The mark on its own tile, as on the splash screen. */
@Composable
fun AscendTile(modifier: Modifier = Modifier, size: Dp = 72.dp) {
    Surface(
        modifier = modifier.size(size),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(contentAlignment = Alignment.Center) { AscendMark(size = size * 0.5f) }
    }
}

/**
 * Welcome's illustration: four bars climbing from muted to purple, with a mint
 * trend line over them. Decorative, so hidden from screen readers.
 */
@Composable
fun GrowthIllustration(modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.surfaceContainerHigh
    val primary = MaterialTheme.colorScheme.primary
    val mint = MaterialTheme.colorScheme.secondary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(Modifier.padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(width = 180.dp, height = 116.dp).clearAndSetSemantics { }) {
                val w = size.width
                val h = size.height
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                drawLine(grid, Offset(0f, h * 0.32f), Offset(w, h * 0.32f), strokeWidth = 2f, pathEffect = dash)
                drawLine(grid, Offset(0f, h * 0.6f), Offset(w, h * 0.6f), strokeWidth = 2f, pathEffect = dash)
                drawLine(grid, Offset(0f, h), Offset(w, h), strokeWidth = 2f)
                val bar = w * 0.13f
                val gap = (w - bar * 4) / 5
                val heights = listOf(0.2f, 0.37f, 0.57f, 0.80f)
                val colors = listOf(muted, muted, primary.copy(alpha = 0.45f), primary)
                heights.forEachIndexed { i, f ->
                    val x = gap + i * (bar + gap)
                    drawRoundRect(colors[i], Offset(x, h - h * f), Size(bar, h * f), CornerRadius(6f, 6f))
                }
                val pts = listOf(Offset(gap * 0.6f, h * 0.67f), Offset(w * 0.37f, h * 0.48f), Offset(w * 0.62f, h * 0.31f), Offset(w * 0.86f, h * 0.06f))
                val line = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(line, mint, style = Stroke(width = 4f, cap = StrokeCap.Round))
                drawCircle(mint, radius = 7f, center = pts.last())
            }
        }
    }
}

/** A thin, short progress pill, as under the splash mark. */
@Composable
fun LoadingPill(modifier: Modifier = Modifier) {
    ProgressBar(0.5f, modifier.size(width = 32.dp, height = 4.dp), color = MaterialTheme.colorScheme.primary, height = 4.dp)
}
