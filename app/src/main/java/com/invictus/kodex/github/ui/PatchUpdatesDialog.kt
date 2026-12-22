package com.invictus.kodex.github.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.github.data.PatchSetup
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Enable / disable patch updates for the project's workflows (GitHub screen top bar). */
@Composable
fun PatchUpdatesDialog(projectPath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val status by produceState<PatchSetup.Status?>(null, projectPath, tick) {
        value = withContext(Dispatchers.IO) { PatchSetup.status(File(projectPath)) }
    }

    fun run(change: () -> Int) {
        busy = true
        scope.launch {
            result = withContext(Dispatchers.IO) { runCatching(change).getOrDefault(-1) }
            busy = false
            tick++
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gh_patch_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gh_patch_body))
                status?.let { s ->
                    Text(
                        if (s.missing == 0 && s.enabled == 0) {
                            stringResource(R.string.gh_patch_none)
                        } else {
                            stringResource(R.string.gh_patch_status, s.enabled, s.missing)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                result?.let { n ->
                    Text(
                        if (n < 0) stringResource(R.string.gh_patch_failed) else stringResource(R.string.gh_patch_changed, n),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(
                    enabled = !busy && (status?.enabled ?: 0) > 0,
                    onClick = { run { PatchSetup.disable(File(projectPath)) } },
                ) { Text(stringResource(R.string.gh_patch_disable)) }
                TextButton(
                    enabled = !busy && (status?.missing ?: 0) > 0,
                    onClick = { run { PatchSetup.enable(File(projectPath), context.assets) } },
                ) { Text(stringResource(R.string.gh_patch_enable)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gh_patch_close)) } },
    )
}
