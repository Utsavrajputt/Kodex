@file:OptIn(ExperimentalMaterial3Api::class)

package com.invictus.kodex.feature.zipapply

import androidx.compose.material3.FilterChip
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.ai.ui.chat.DiffLineRow
import com.invictus.kodex.core.zipapply.ZipChangeKind
import com.invictus.kodex.ui.icons.XIcons
import java.io.File

private const val MAX_LINES_SHOWN = 300
private const val SHEET_HALF = 0.55f
private const val SHEET_TALL = 0.88f

@Composable
fun ZipApplySheet(state: ZipUiState, vm: ZipApplyViewModel, onClose: () -> Unit) {
    var listOpen by rememberSaveable { mutableStateOf(true) }
    var openDiff by rememberSaveable { mutableStateOf<String?>(null) }
    // Half the screen; it only grows while the file list is open.
    ZipSheetFrame(busy = state.busy, onClose = onClose, heightFraction = if (listOpen || state.exploring) SHEET_TALL else SHEET_HALF) {
        Header(state, vm)
        if (state.step == ZipStep.LOADING || state.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        }
        if (state.entries.isNotEmpty()) ModeTabs(state.exploring, vm::setExploring)
        if (state.exploring) {
            ZipExploreBody(state, vm)
        } else {
        LazyColumn(
            Modifier.weight(1f, fill = false).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Messages(state, vm) }
            if (state.step == ZipStep.PICK) {
                items(state.projects, key = { it.path }) { dir -> ProjectCard(dir) { vm.selectProject(dir) } }
            } else if (state.items.isNotEmpty()) {
                item { ChangesHeader(state.items, listOpen) { listOpen = !listOpen } }
                if (listOpen && state.step == ZipStep.REVIEW) item {
                    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.zip_select_all), Modifier.weight(1f).padding(start = 12.dp))
                        Checkbox(state.items.all { it.included }, vm::toggleAll, enabled = !state.busy)
                    }
                }
                if (listOpen) {
                    items(state.items, key = { it.change.path }) { item ->
                        val path = item.change.path
                        ChangeRow(
                            item,
                            editable = state.step == ZipStep.REVIEW && !state.busy,
                            expanded = openDiff == path,
                            onExpand = { openDiff = if (openDiff == path) null else path },
                            onToggle = { vm.toggle(path, it) },
                        )
                    }
                }
            }
        }
        BottomActions(state, vm, onClose)
        }
    }
}

@Composable
private fun ModeTabs(exploring: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(false to R.string.zip_tab_apply, true to R.string.zip_tab_explore).forEach { (mode, label) ->
            FilterChip(selected = exploring == mode, onClick = { onSelect(mode) }, label = { Text(stringResource(label)) })
        }
    }
}

/** The bottom sheet itself; it cannot be swiped away while files are being written. */
@Composable
fun ZipSheetFrame(
    busy: Boolean,
    onClose: () -> Unit,
    heightFraction: Float = SHEET_HALF,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isBusy by rememberUpdatedState(busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !isBusy },
    )
    val maxHeight = (LocalConfiguration.current.screenHeightDp * heightFraction).dp
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxHeight).animateContentSize().navigationBarsPadding(),
            content = content,
        )
    }
}

@Composable
private fun IconTile(icon: ImageVector, container: Color, tint: Color) {
    Surface(color = container, shape = RoundedCornerShape(14.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(11.dp).size(22.dp))
    }
}

@Composable
private fun Header(state: ZipUiState, vm: ZipApplyViewModel) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val done = state.step == ZipStep.APPLIED
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(
            if (done) XIcons.CheckCircle else XIcons.Archive,
            container = if (done) colors.tertiaryContainer else colors.primaryContainer,
            tint = if (done) colors.onTertiaryContainer else colors.onPrimaryContainer,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                state.zipName.ifEmpty { stringResource(R.string.zip_title) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val project = state.project
            if (state.step == ZipStep.PICK) {
                Muted(stringResource(R.string.zip_pick_project))
            } else if (project != null) {
                val canSwitch = state.step == ZipStep.REVIEW && !state.busy && state.projects.size > 1
                Box {
                    Row(
                        Modifier.clickable(enabled = canSwitch) { menu = true }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(XIcons.Folder, null, tint = colors.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(project.name, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                        if (canSwitch) {
                            Icon(XIcons.KeyboardArrowDown, null, tint = colors.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        state.projects.forEach { dir ->
                            DropdownMenuItem(text = { Text(dir.name) }, onClick = { menu = false; vm.selectProject(dir) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Messages(state: ZipUiState, vm: ZipApplyViewModel) {
    Column(Modifier.fillMaxWidth()) {
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        state.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (state.unchanged > 0) Muted(stringResource(R.string.zip_unchanged, state.unchanged))
        if (state.step == ZipStep.REVIEW) {
            if (state.items.isEmpty() && state.error == null) Muted(stringResource(R.string.zip_no_changes))
            state.previousApply?.let { name ->
                OutlinedButton(onClick = vm::undoApply, enabled = !state.busy) {
                    Icon(XIcons.Undo, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.zip_undo_previous, name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ProjectCard(dir: File, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(dir.name, style = MaterialTheme.typography.titleSmall)
            Muted(dir.path)
        }
    }
}

/** Collapsed summary of everything in the zip; tap to see the files. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangesHeader(items: List<ZipItem>, open: Boolean, onClick: () -> Unit) {
    val added = items.sumOf { it.added }
    val removed = items.sumOf { it.removed }
    val dirty = items.count { it.dirty && !it.included }
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.zip_changes, items.size), style = MaterialTheme.typography.titleSmall)
                if (added + removed > 0) Muted("+$added  −$removed")
                if (dirty > 0) {
                    Text(
                        stringResource(R.string.zip_dirty_skipped, dirty),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Icon(if (open) XIcons.KeyboardArrowUp else XIcons.KeyboardArrowDown, contentDescription = null)
        }
    }
}

@Composable
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ChangeRow(
    item: ZipItem,
    editable: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val path = item.change.toPath ?: item.change.path
    val colors = MaterialTheme.colorScheme
    val (letter, tint) = when (item.change.kind) {
        ZipChangeKind.CREATE -> "N" to colors.tertiary
        ZipChangeKind.MODIFY -> "M" to colors.primary
        ZipChangeKind.DELETE -> "D" to colors.error
        ZipChangeKind.RENAME -> "R" to colors.secondary
    }
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().clickable(enabled = item.diff != null, onClick = onExpand)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(color = tint.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        letter,
                        color = tint,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(
                        path.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val from = item.change.toPath?.let { "${item.change.path} →" }
                    (from ?: path.substringBeforeLast('/', "").ifEmpty { null })?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.StartEllipsis,
                        )
                    }
                    if (item.dirty) {
                        Text(stringResource(R.string.zip_dirty), style = MaterialTheme.typography.labelSmall, color = colors.error)
                    }
                }
                if (item.diff != null) Muted("+${item.added} −${item.removed}")
                Checkbox(checked = item.included, onCheckedChange = onToggle, enabled = editable)
            }
            if (expanded) {
                val lines = item.diff.orEmpty()
                lines.take(MAX_LINES_SHOWN).forEach { DiffLineRow(it) }
                if (lines.size > MAX_LINES_SHOWN) Muted(stringResource(R.string.zip_truncated))
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** Git sits beside the main action, so both are within thumb reach. */
@Composable
private fun BottomActions(state: ZipUiState, vm: ZipApplyViewModel, onClose: () -> Unit) {
    if (state.step == ZipStep.LOADING || state.step == ZipStep.PICK) {
        Spacer(Modifier.height(16.dp))
        return
    }
    val button = Modifier.height(52.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.step == ZipStep.APPLIED && state.canUndo) {
            OutlinedButton(onClick = vm::undoApply, enabled = !state.busy, modifier = button) {
                Text(stringResource(R.string.zip_undo))
            }
        }
        if (state.isRepo) {
            FilledTonalButton(onClick = vm::openGit, enabled = !state.busy, modifier = button) {
                Icon(XIcons.Branch, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.zip_open_git))
            }
        }
        if (state.step == ZipStep.REVIEW) {
            val count = state.items.count { it.included }
            Button(onClick = vm::applySelected, enabled = count > 0 && !state.busy, modifier = button.weight(1f)) {
                Text(stringResource(R.string.zip_apply, count), maxLines = 1)
            }
        } else {
            Button(onClick = onClose, enabled = !state.busy, modifier = button.weight(1f)) {
                Text(stringResource(R.string.zip_done))
            }
        }
    }
}
