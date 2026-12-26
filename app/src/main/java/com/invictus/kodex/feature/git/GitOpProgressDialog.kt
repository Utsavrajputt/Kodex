package com.invictus.kodex.feature.git

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.invictus.kodex.R
import com.invictus.kodex.ui.icons.XIcons
import kotlinx.coroutines.delay

private const val PROGRESS_DIALOG_DELAY_MS = 1500L

private enum class OpKind { MERGE, REBASE, OTHER }

/**
 * Non-dismissible "working" dialog for long local git ops. Merge and rebase show at once with an
 * animated commit graph; the rest appear only after 1.5s so fast ops never flash it.
 */
@Composable
internal fun GitOpProgressDialog(progress: GitViewModel.GitOpProgress) {
    val kind = when (progress.titleRes) {
        R.string.git_merging -> OpKind.MERGE
        R.string.git_rebasing, R.string.git_progress_continuing -> OpKind.REBASE
        else -> OpKind.OTHER
    }
    val started = remember { SystemClock.elapsedRealtime() }
    var elapsed by remember { mutableLongStateOf(0L) }
    var visible by remember { mutableStateOf(kind != OpKind.OTHER) }
    LaunchedEffect(Unit) {
        if (!visible) {
            delay(PROGRESS_DIALOG_DELAY_MS)
            visible = true
        }
        while (true) {
            elapsed = (SystemClock.elapsedRealtime() - started) / 1000
            delay(250)
        }
    }
    if (!visible) return

    val colors = MaterialTheme.colorScheme
    val determinate = progress.total > 0
    val fraction = if (determinate) (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) else 0f
    val animated by animateFloatAsState(fraction, label = "gitOpProgress")

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 400.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                Modifier.padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 6.dp, bottomEnd = 6.dp),
                    color = colors.primaryContainer.copy(alpha = 0.35f),
                ) {
                    if (kind == OpKind.OTHER) {
                        Ring(progress.titleRes, determinate, animated)
                    } else {
                        CommitGraph(kind)
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 24.dp, bottomEnd = 24.dp),
                    color = colors.surfaceContainerLow,
                ) {
                    Column(
                        Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            stringResource(progress.titleRes),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        if (progress.from != null && progress.into != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BranchChip(progress.from, colors.tertiary, Modifier.weight(1f, fill = false))
                                Text("→", color = colors.onSurfaceVariant)
                                BranchChip(progress.into, colors.primary, Modifier.weight(1f, fill = false))
                            }
                        }
                        val bar = Modifier.fillMaxWidth().height(8.dp)
                        if (determinate) {
                            LinearProgressIndicator(progress = { animated }, modifier = bar)
                        } else {
                            LinearProgressIndicator(bar)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                if (determinate) stringResource(R.string.git_progress_count, progress.done, progress.total)
                                else stringResource(R.string.git_progress_wait),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.weight(1f).padding(end = 12.dp),
                            )
                            Text(
                                "%d:%02d".format(elapsed / 60, elapsed % 60),
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = FontFamily.Monospace,
                                color = colors.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BranchChip(name: String, accent: Color, modifier: Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(50), color = accent.copy(alpha = 0.16f)) {
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = FontFamily.Monospace,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Spinner (or percentage ring) around the operation's icon. */
@Composable
private fun Ring(titleRes: Int, determinate: Boolean, fraction: Float) {
    val icon = when (titleRes) {
        R.string.git_progress_committing -> XIcons.Commit
        R.string.git_progress_resetting, R.string.git_progress_aborting -> XIcons.Restore
        R.string.git_progress_switching -> XIcons.Branch
        R.string.git_progress_removing -> XIcons.Delete
        else -> XIcons.Sync
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
        val ring = Modifier.size(96.dp)
        if (determinate) {
            CircularProgressIndicator(progress = { fraction }, modifier = ring, strokeWidth = 7.dp)
        } else {
            CircularProgressIndicator(modifier = ring, strokeWidth = 7.dp)
        }
        if (determinate) {
            Text(
                "${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
        }
    }
}

/** Merge: the branch flows into the base. Rebase: its commits are replayed, one by one, on the base tip. */
@Composable
private fun CommitGraph(kind: OpKind) {
    val colors = MaterialTheme.colorScheme
    val base = colors.primary
    val branch = colors.tertiary
    val hole = colors.surfaceContainerHigh
    val phase by rememberInfiniteTransition(label = "graph").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    Canvas(Modifier.fillMaxWidth().height(132.dp).padding(horizontal = 22.dp)) {
        val w = size.width
        val low = size.height * 0.70f
        val high = size.height * 0.28f
        val line = 4.dp.toPx()
        drawLine(base, Offset(0f, low), Offset(w, low), line, StrokeCap.Round)
        val fork = Path().apply {
            moveTo(w * 0.12f, low)
            cubicTo(w * 0.22f, low, w * 0.22f, high, w * 0.34f, high)
            lineTo(w * 0.52f, high)
        }
        if (kind == OpKind.MERGE) {
            val join = Path().apply {
                addPath(fork)
                cubicTo(w * 0.66f, high, w * 0.66f, low, w * 0.78f, low)
            }
            drawPath(join, branch, style = Stroke(line, cap = StrokeCap.Round))
            listOf(0f, 0.12f, 0.95f).forEach { node(Offset(w * it, low), base, hole) }
            listOf(0.34f, 0.52f).forEach { node(Offset(w * it, high), branch, hole) }
            val measure = PathMeasure().apply { setPath(join, false) }
            drawCircle(branch, 6.dp.toPx(), measure.getPosition(measure.length * phase))
            val tip = Offset(w * 0.78f, low)
            drawCircle(base.copy(alpha = 0.35f * (1f - phase)), 9.dp.toPx() + 14.dp.toPx() * phase, tip)
            node(tip, base, base, 10.dp.toPx())
        } else {
            drawPath(fork, branch.copy(alpha = 0.3f), style = Stroke(line, cap = StrokeCap.Round))
            listOf(0f, 0.12f, 0.36f, 0.56f).forEach { node(Offset(w * it, low), base, hole) }
            listOf(0.34f, 0.52f).forEach { node(Offset(w * it, high), branch.copy(alpha = 0.3f), hole) }
            listOf(0.70f, 0.84f, 0.98f).forEachIndexed { i, x ->
                // Each commit arcs from the old branch onto the tip in its own third of the loop.
                val t = ((phase * 4f) - i).coerceIn(0f, 1f)
                val from = Offset(w * 0.43f, high)
                val to = Offset(w * x, low)
                val lift = 26.dp.toPx() * 4f * t * (1f - t)
                val at = Offset(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t - lift)
                if (t > 0f) node(at, branch, if (t >= 1f) branch else hole)
            }
        }
    }
}

private fun DrawScope.node(at: Offset, ring: Color, fill: Color, radius: Float = 7.dp.toPx()) {
    drawCircle(fill, radius, at)
    drawCircle(ring, radius, at, style = Stroke(3.dp.toPx()))
}
