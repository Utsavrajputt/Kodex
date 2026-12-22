@file:OptIn(ExperimentalMaterial3Api::class)

package com.invictus.kodex.feature.zipapply

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.invictus.kodex.ai.AiSwitch
import com.invictus.kodex.ai.ui.chat.DiffLineRow
import com.invictus.kodex.core.zipapply.ZipChangeKind
import com.invictus.kodex.ui.icons.XIcons

private const val MAX_LINES_SHOWN = 300

@Composable
fun ZipApplyScreen(state: ZipUiState, vm: ZipApplyViewModel, onClose: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.zip_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(XIcons.Close, stringResource(R.string.zip_close)) }
                },
            )
        },
        bottomBar = { BottomActions(state, vm, onClose) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.step == ZipStep.LOADING || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                item { Header(state, vm) }
                items(state.items, key = { it.change.path }) { item ->
                    ChangeRow(item, editable = state.step == ZipStep.REVIEW && !state.busy) {
                        vm.toggle(item.change.path, it)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(state: ZipUiState, vm: ZipApplyViewModel) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(state.zipName, style = MaterialTheme.typography.titleMedium)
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
private fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ChangeRow(item: ZipItem, editable: Boolean, onToggle: (Boolean) -> Unit) {
    var expanded by rememberSaveable(item.change.path) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = item.included, onCheckedChange = onToggle, enabled = editable)
            Column(Modifier.weight(1f)) {
                Text(
                    item.change.path + (item.change.toPath?.let { " → $it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val kind = stringResource(
                    when (item.change.kind) {
                        ZipChangeKind.CREATE -> R.string.zip_kind_new
                        ZipChangeKind.MODIFY -> R.string.zip_kind_modified
                        ZipChangeKind.DELETE -> R.string.zip_kind_deleted
                        ZipChangeKind.RENAME -> R.string.zip_kind_renamed
                    },
                )
                Muted(if (item.diff == null) "$kind · ${stringResource(R.string.zip_binary)}" else "$kind  +${item.added} −${item.removed}")
                if (item.dirty) {
                    Text(
                        stringResource(R.string.zip_dirty),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Icon(if (expanded) XIcons.KeyboardArrowUp else XIcons.KeyboardArrowDown, contentDescription = null)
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
    Column(
        Modifier.fillMaxWidth().imePadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state.step) {
            ZipStep.LOADING -> Unit
            ZipStep.REVIEW -> {
                val count = state.items.count { it.included }
                Button(onClick = vm::applySelected, enabled = count > 0 && !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.zip_apply, count))
                }
            }
            ZipStep.APPLIED -> {
                if (state.isRepo) {
                    OutlinedTextField(
                        value = state.message,
                        onValueChange = vm::setMessage,
                        label = {
                            Text(stringResource(if (state.generating) R.string.zip_generating else R.string.zip_commit_message))
                        },
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.extraStaged > 0) Muted(stringResource(R.string.zip_extra_staged, state.extraStaged))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = vm::undoApply, enabled = state.canUndo && !state.busy) {
                        Text(stringResource(R.string.zip_undo))
                    }
                    if (state.isRepo && AiSwitch.enabled) {
                        TextButton(onClick = vm::generateMessage, enabled = !state.generating && state.message.isBlank()) {
                            Text(stringResource(R.string.zip_generate))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    if (state.isRepo) {
                        Button(onClick = vm::commitAndPush, enabled = state.message.isNotBlank() && !state.busy) {
                            Text(stringResource(R.string.zip_commit_push))
                        }
                    } else {
                        Button(onClick = onClose) { Text(stringResource(R.string.zip_done)) }
                    }
                }
            }
            ZipStep.COMMITTED -> {
                Text(stringResource(if (state.busy) R.string.zip_pushing else R.string.zip_committed_not_pushed))
                if (!state.busy) {
                    Button(onClick = vm::retryPush, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.zip_retry_push))
                    }
                }
            }
            ZipStep.PUSHED, ZipStep.UNDONE -> {
                if (state.step == ZipStep.PUSHED) Text(stringResource(R.string.zip_pushed))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.zip_done)) }
            }
        }
    }
}
