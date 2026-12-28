package com.invictus.kodex.github.ui

import com.invictus.kodex.ui.components.KodexAlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.github.data.PatchSetup
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Choose which APK variants of the project get patch updates (GitHub screen top bar). */
@Composable
fun PatchUpdatesDialog(projectPath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var uploads by remember { mutableStateOf<List<PatchSetup.Upload>?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var result by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(projectPath, tick) {
        val found = withContext(Dispatchers.IO) { PatchSetup.uploads(File(projectPath)) }
        uploads = found
        val on = found.filter { it.enabled }.map { it.name }
        // Nothing set up yet: suggest the arm64 variants (the phone's), or all when none says arm64.
        selected = when {
            on.isNotEmpty() || tick > 0 -> on
            else -> found.map { it.name }.filter { it.contains("arm64", true) }.ifEmpty { found.map { it.name } }
        }.toSet()
    }

    val changed = uploads?.any { it.enabled != (it.name in selected) } == true

    KodexAlertDialog(
        glyph = com.invictus.kodex.ui.icons.XIcons.Download,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gh_patch_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gh_patch_body))
                uploads?.let { list ->
                    Text(
                        stringResource(if (list.isEmpty()) R.string.gh_patch_none else R.string.gh_patch_pick),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    list.forEach { u ->
                        val on = u.name in selected
                        Row(
                            Modifier.fillMaxWidth().toggleable(value = on, enabled = !busy, role = Role.Checkbox) {
                                selected = if (it) selected + u.name else selected - u.name
                                result = null
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, enabled = !busy)
                            // "app-arm64-v8a-${{ env.SHA }}" reads better without the expression.
                            Text(u.name.replace(Regex("""[-_]?\$\{\{.*?\}\}"""), "").trim('"', '\''))
                        }
                    }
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
            TextButton(
                enabled = !busy && changed,
                onClick = {
                    busy = true
                    val chosen = selected
                    scope.launch {
                        result = withContext(Dispatchers.IO) {
                            runCatching { PatchSetup.apply(File(projectPath), chosen, context.assets) }.getOrDefault(-1)
                        }
                        busy = false
                        tick++
                    }
                },
            ) { Text(stringResource(R.string.gh_patch_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gh_patch_close)) } },
    )
}
