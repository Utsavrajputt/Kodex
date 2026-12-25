package com.invictus.kodex.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invictus.kodex.core.editor.EditorActionRegistry
import com.invictus.kodex.ui.icons.XIcons

/**
 * Plan 3.2 "quick actions menu" (top bar entry point). Lists every action registered in
 * [EditorActionRegistry] -- adding a new [com.invictus.kodex.core.editor.EditorAction] to
 * that list is enough for it to show up here, no separate UI wiring per action.
 */
@Composable
fun QuickActionsMenu(
    expanded: Boolean,
    handle: EditorHandle,
    activePath: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val editor = handle.editor
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val (folds, others) = EditorActionRegistry.actions.partition { it.id in FOLD_IDS }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            folds.forEach { action ->
                IconButton(
                    enabled = editor != null && action.isAvailable(editor, activePath, context),
                    onClick = {
                        onDismiss()
                        editor?.let { action.perform(it, activePath, context) }
                    },
                ) {
                    iconFor(action.id)?.let { Icon(it, contentDescription = stringResource(action.labelRes)) }
                }
            }
        }
        HorizontalDivider()
        others.forEach { action ->
            val available = editor != null && action.isAvailable(editor, activePath, context)
            DropdownMenuItem(
                text = { Text(stringResource(action.labelRes)) },
                leadingIcon = iconFor(action.id)?.let { icon -> { Icon(icon, contentDescription = null) } },
                enabled = available,
                onClick = {
                    onDismiss()
                    editor?.let { action.perform(it, activePath, context) }
                },
            )
        }
    }
}

private val FOLD_IDS = setOf("toggle_fold", "fold_all", "unfold_all")

private fun iconFor(id: String) = when (id) {
    "copy_file" -> XIcons.FileCopy
    "duplicate_line" -> XIcons.ContentCopy
    "delete_line" -> XIcons.Delete
    "move_line_up" -> XIcons.ArrowUpward
    "move_line_down" -> XIcons.ArrowDownward
    "toggle_comment" -> XIcons.Comment
    "toggle_fold" -> XIcons.UnfoldLess
    "fold_all" -> XIcons.CollapseAll
    "unfold_all" -> XIcons.UnfoldMore
    else -> null
}
