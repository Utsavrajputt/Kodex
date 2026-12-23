@file:OptIn(ExperimentalMaterial3Api::class)

package com.invictus.kodex.feature.zipapply

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.ai.ui.chat.DiffLineRow
import com.invictus.kodex.core.zipapply.ZipChangeKind
import com.invictus.kodex.ui.icons.XIcons

private const val MAX_LINES_SHOWN = 300

@Composable
fun ZipApplySheet(state: ZipUiState, vm: ZipApplyViewModel, onClose: () -> Unit) {
    ZipSheetFrame(busy = state.busy, onClose = onClose) {
        Header(state, vm)
        if (state.step == ZipStep.LOADING || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 16.dp)) {
            if (state.step == ZipStep.PICK) {
                items(state.projects, key = { it.path }) { dir ->
                    Column(Modifier.fillMaxWidth().clickable { vm.selectProject(dir) }.padding(vertical = 10.dp)) {
                        Text(dir.name, style = MaterialTheme.typography.titleSmall)
                        Muted(dir.path)
                    }
                }
            } else {
                items(state.items, key = { it.change.path }) { item ->
                    ChangeRow(item, editable = state.step == ZipStep.REVIEW && !state.busy) {
                        vm.toggle(item.change.path, it)
                    }
                }
            }
        }
        BottomActions(state, vm, onClose)
    }
}

/** The bottom sheet itself; it cannot be swiped away while files are being written. */
@Composable
fun ZipSheetFrame(busy: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val isBusy by rememberUpdatedState(busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !isBusy },
    )
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), content = content)
    }
}

@Composable
private fun Header(state: ZipUiState, vm: ZipApplyViewModel) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.zipName.ifEmpty { stringResource(R.string.zip_title) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.step != ZipStep.PICK && state.items.isNotEmpty()) Summary(state.items)
            }
            if (state.isRepo && state.step != ZipStep.PICK) {
                FilledTonalButton(onClick = vm::openGit, enabled = !state.busy) {
                    Text(stringResource(R.string.zip_open_git))
                }
            }
        }
        if (state.step == ZipStep.PICK) {
            Muted(stringResource(R.string.zip_pick_project))
        } else {
            Box {
                TextButton(
                    onClick = { menu = true },
                    enabled = state.step == ZipStep.REVIEW && !state.busy && state.projects.size > 1,
                ) {
                    Text(stringResource(R.string.zip_project, state.project?.name ?: "-"))
                    Icon(XIcons.KeyboardArrowDown, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    state.projects.forEach { dir ->
                        DropdownMenuItem(text = { Text(dir.name) }, onClick = { menu = false; vm.selectProject(dir) })
                    }
                }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        state.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (state.unchanged > 0) Muted(stringResource(R.string.zip_unchanged, state.unchanged))
        if (state.step == ZipStep.REVIEW) {
            if (state.items.isEmpty() && state.error == null) Muted(stringResource(R.string.zip_no_changes))
            state.previousApply?.let { name ->
                TextButton(onClick = vm::undoApply, enabled = !state.busy) {
                    Text(stringResource(R.string.zip_undo_previous, name))
                }
            }
        }
    }
}

@Composable
private fun Summary(items: List<ZipItem>) {
    val files = stringResource(R.string.zip_files, items.size)
    val added = items.sumOf { it.added }
    val removed = items.sumOf { it.removed }
    Muted(if (added + removed == 0) files else "$files  ·  +$added −$removed")
}

@Composable
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ChangeRow(item: ZipItem, editable: Boolean, onToggle: (Boolean) -> Unit) {
    var expanded by rememberSaveable(item.change.path) { mutableStateOf(false) }
    val path = item.change.toPath ?: item.change.path
    val colors = MaterialTheme.colorScheme
    val (letter, tint) = when (item.change.kind) {
        ZipChangeKind.CREATE -> "N" to colors.tertiary
        ZipChangeKind.MODIFY -> "M" to colors.primary
        ZipChangeKind.DELETE -> "D" to colors.error
        ZipChangeKind.RENAME -> "R" to colors.secondary
    }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = item.diff != null) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(letter, color = tint, style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(24.dp))
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    path.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val folder = path.substringBeforeLast('/', "")
                val from = item.change.toPath?.let { item.change.path }
                (from?.let { "$it →" } ?: folder.ifEmpty { null })?.let { Muted(it) }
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
        }
    }
}

@Composable
private fun BottomActions(state: ZipUiState, vm: ZipApplyViewModel, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state.step) {
            ZipStep.LOADING, ZipStep.PICK -> Unit
            ZipStep.REVIEW -> {
                val count = state.items.count { it.included }
                Button(onClick = vm::applySelected, enabled = count > 0 && !state.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.zip_apply, count))
                }
            }
            ZipStep.APPLIED, ZipStep.UNDONE -> {
                if (state.applied != null) {
                    OutlinedButton(onClick = vm::undoApply, enabled = !state.busy) {
                        Text(stringResource(R.string.zip_undo))
                    }
                }
                Button(onClick = onClose, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.zip_done))
                }
            }
        }
    }
}
