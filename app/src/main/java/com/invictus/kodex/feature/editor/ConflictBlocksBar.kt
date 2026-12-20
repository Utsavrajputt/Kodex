package com.invictus.kodex.feature.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.core.git.ConflictParser
import com.invictus.kodex.ui.icons.XIcons
import io.github.rosemoe.sora.widget.CodeEditor

/** Longest side preview shown in the resolve sheet before "+N more lines". */
private const val MAX_PREVIEW_LINES = 14

/**
 * Block-level conflicts: a rounded Material 3 Expressive bar above the editor shows how many
 * conflicts are left, jumps between them, and "Resolve" opens a sheet with Accept ours / theirs /
 * both. Editing a block by hand is always possible; staging stays the drawer's job.
 *
 * The bar slides in when the file has conflicts and out again once the last one is resolved.
 */
@Composable
internal fun ConflictBlocksBar(
    blocks: List<ConflictParser.Block>,
    handle: EditorHandle,
    onEdited: () -> Unit,
) {
    var current by rememberSaveable { mutableIntStateOf(0) }
    var sheetBlock by rememberSaveable(blocks.size) { mutableIntStateOf(-1) }
    // Remember the last non-empty list so the bar can animate out instead of blinking away.
    var shown by remember { mutableStateOf(blocks) }
    LaunchedEffect(blocks) { if (blocks.isNotEmpty()) shown = blocks }
    if (blocks.isNotEmpty()) current = current.coerceIn(0, blocks.lastIndex)

    AnimatedVisibility(
        visible = blocks.isNotEmpty(),
        enter = expandVertically(
            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        ) + fadeIn(),
        exit = shrinkVertically(
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        ) + fadeOut(),
    ) {
        ConflictBar(
            count = shown.size,
            current = current.coerceIn(0, (shown.size - 1).coerceAtLeast(0)),
            onPrev = {
                if (blocks.isNotEmpty()) {
                    current = (current - 1 + blocks.size) % blocks.size
                    jumpToBlock(handle.editor, blocks[current])
                }
            },
            onNext = {
                if (blocks.isNotEmpty()) {
                    current = (current + 1) % blocks.size
                    jumpToBlock(handle.editor, blocks[current])
                }
            },
            onResolve = { sheetBlock = current },
        )
    }

    if (sheetBlock in blocks.indices) {
        ConflictBlockSheet(
            block = blocks[sheetBlock],
            onApply = { replacement ->
                applyConflictReplacement(handle.editor, blocks[sheetBlock], replacement)
                onEdited()
                sheetBlock = -1
            },
            onDismiss = { sheetBlock = -1 },
        )
    }
}

/** The bar itself: [count badge] "conflicts left"   [‹ 1/2 ›]  [Resolve]. */
@Composable
private fun ConflictBar(
    count: Int,
    current: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onResolve: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val label = LocalContext.current.resources.getQuantityString(R.plurals.conflicts_left_label, count)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        shape = RoundedCornerShape(28.dp),
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // "2 conflicts left": the number sits in a bold circle, the words follow it.
            Row(
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) { contentDescription = "$count $label" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(colors.error),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = count,
                        transitionSpec = {
                            val spec = spring<androidx.compose.ui.unit.IntOffset>(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            )
                            (slideInVertically(spec) { it } + fadeIn()) togetherWith
                                (slideOutVertically(spec) { -it } + fadeOut())
                        },
                        label = "conflictCount",
                    ) { n ->
                        Text(
                            n.toString(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.onError,
                        )
                    }
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Previous / position / next, in one pill.
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(colors.onErrorContainer.copy(alpha = 0.10f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PagerArrow(XIcons.ChevronLeft, stringResource(R.string.conflict_prev), onPrev)
                AnimatedContent(
                    targetState = current,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "conflictPos",
                ) { index ->
                    Text(
                        "${index + 1}/$count",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 26.dp),
                    )
                }
                PagerArrow(XIcons.ChevronRight, stringResource(R.string.conflict_next), onNext)
            }

            MorphButton(
                onClick = onResolve,
                containerColor = colors.error,
                contentColor = colors.onError,
                height = 34.dp,
                horizontalPadding = 14.dp,
            ) {
                Text(
                    stringResource(R.string.conflict_resolve),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PagerArrow(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(22.dp))
    }
}

/**
 * Expressive button: fully rounded at rest, squares off while pressed and springs back.
 * Colors are passed in so the same shape language serves the bar and the sheet.
 */
@Composable
private fun MorphButton(
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    horizontalPadding: Dp = 20.dp,
    border: BorderStroke? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 10.dp else height / 2,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "buttonCorner",
    )
    Button(
        onClick = onClick,
        modifier = modifier.height(height),
        shape = RoundedCornerShape(corner),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor, contentColor = contentColor),
        border = border,
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        interactionSource = interaction,
        content = content,
    )
}

private fun jumpToBlock(editor: CodeEditor?, block: ConflictParser.Block) {
    runCatching { editor?.setSelection(block.startLine, 0) }
}

/** Replaces the marker region with the chosen side; fires ContentChangeEvent -> dirty. */
internal fun applyConflictChoice(
    editor: CodeEditor?,
    block: ConflictParser.Block,
    choice: ConflictParser.Choice,
) = applyConflictReplacement(editor, block, block.replacement(choice))

/**
 * Replaces the marker region with [repl] (a side, both, or the user's own edit), then scrolls to the
 * written code and flashes it so the person sees exactly what landed. Fires ContentChangeEvent -> dirty.
 */
internal fun applyConflictReplacement(
    editor: CodeEditor?,
    block: ConflictParser.Block,
    repl: String,
) {
    editor ?: return
    runCatching {
        val content = editor.text
        val start = content.getCharIndex(block.startLine, 0)
        val end = content.getCharIndex(
            block.endLine,
            content.getColumnCount(block.endLine),
        )
        content.delete(start, end)
        if (repl.isNotEmpty()) content.insert(block.startLine, 0, repl)
        val firstLine = block.startLine.coerceIn(0, content.lineCount - 1)
        editor.setSelection(firstLine, 0, true) // scroll there
        if (repl.isNotEmpty()) {
            val lastLine = (block.startLine + repl.count { it == '\n' }).coerceIn(firstLine, content.lineCount - 1)
            val lastCol = content.getColumnCount(lastLine)
            // After layout, so the scroll above has settled before the highlight starts.
            editor.post { editor.post { flashRegion(editor, firstLine, 0, lastLine, lastCol) } }
        }
    }
}

/**
 * Resolve sheet: the code comes first (ours, then theirs, in the scrollable body), then one row with
 * Accept ours / Accept theirs, and a pinned footer with Accept both + Cancel so actions never scroll away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConflictBlockSheet(
    block: ConflictParser.Block,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val onChoice = { choice: ConflictParser.Choice -> onApply(block.replacement(choice)) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Scrollable body: compact title, then ours and theirs code.
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier.size(32.dp).clip(CircleShape).background(colors.errorContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(XIcons.Merge, contentDescription = null, tint = colors.onErrorContainer, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        stringResource(R.string.conflict_block_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.conflict_lines_range, block.startLine + 1, block.endLine + 1),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                SideCard(
                    label = stringResource(R.string.conflict_ours_label, block.labelOurs),
                    text = block.oursText,
                    containerColor = colors.primaryContainer,
                    onContainerColor = colors.onPrimaryContainer,
                    accentColor = colors.primary,
                )
                SideCard(
                    label = stringResource(R.string.conflict_theirs_label, block.labelTheirs),
                    text = block.theirsText,
                    containerColor = colors.tertiaryContainer,
                    onContainerColor = colors.onTertiaryContainer,
                    accentColor = colors.tertiary,
                )
            }
            // One line: Accept ours | Accept theirs, colored to match their cards.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MorphButton(
                    onClick = { onChoice(ConflictParser.Choice.OURS) },
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    modifier = Modifier.weight(1f),
                    height = 48.dp,
                    horizontalPadding = 12.dp,
                ) {
                    Text(
                        stringResource(R.string.conflict_accept_ours),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                MorphButton(
                    onClick = { onChoice(ConflictParser.Choice.THEIRS) },
                    containerColor = colors.tertiary,
                    contentColor = colors.onTertiary,
                    modifier = Modifier.weight(1f),
                    height = 48.dp,
                    horizontalPadding = 12.dp,
                ) {
                    Text(
                        stringResource(R.string.conflict_accept_theirs),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            // Below: Accept both (wider) and Cancel.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MorphButton(
                    onClick = onDismiss,
                    containerColor = Color.Transparent,
                    contentColor = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    height = 48.dp,
                    horizontalPadding = 12.dp,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                ) {
                    Text(stringResource(R.string.action_cancel), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                MorphButton(
                    onClick = { onChoice(ConflictParser.Choice.BOTH) },
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                    modifier = Modifier.weight(1.4f),
                    height = 48.dp,
                    horizontalPadding = 12.dp,
                ) {
                    Text(
                        stringResource(R.string.conflict_accept_both),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** One side of the conflict: a colored label strip above its code preview. */
@Composable
private fun SideCard(
    label: String,
    text: String,
    containerColor: Color,
    onContainerColor: Color,
    accentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        contentColor = onContainerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CodePreview(text)
        }
    }
}

/** Monospace preview of one side: first lines only, scrolls sideways instead of wrapping. */
@Composable
private fun CodePreview(text: String) {
    val colors = MaterialTheme.colorScheme
    val lines = text.trimEnd('\n').split('\n')
    val visible = lines.take(MAX_PREVIEW_LINES)
    val hidden = lines.size - visible.size
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLowest,
        contentColor = colors.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (text.isBlank()) {
                Text(
                    stringResource(R.string.conflict_side_empty),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = colors.onSurfaceVariant,
                )
            } else {
                Text(
                    visible.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
                if (hidden > 0) {
                    Text(
                        stringResource(R.string.conflict_more_lines, hidden),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
