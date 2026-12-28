package com.invictus.kodex.feature.settings

import com.invictus.kodex.ui.components.KodexAlertDialog
import android.content.Context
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.invictus.kodex.R
import com.invictus.kodex.feature.zipapply.ZipUndo
import com.invictus.kodex.ui.icons.XIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun storageDirs(context: Context) = listOf(context.cacheDir, File(context.filesDir, "zip-apply-undo"))

/** Size of the cache and apply-zip undo data, with a confirmed clear. */
@Composable
fun StorageCard() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var bytes by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        bytes = withContext(Dispatchers.IO) {
            storageDirs(context).sumOf { dir -> dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
        }
    }
    SettingsSectionCard {
        ClickableSettingRow(
            title = stringResource(R.string.settings_clear_cache),
            subtitle = bytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) }.orEmpty(),
            chevron = XIcons.ChevronRight,
            onClick = { confirm = true },
        )
    }
    if (confirm) {
        KodexAlertDialog(
            compact = true,
            glyph = com.invictus.kodex.ui.icons.XIcons.Delete,
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.settings_clear_cache)) },
            text = { Text(stringResource(R.string.settings_clear_cache_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            ZipUndo.store(context).clear()
                            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                        }
                        version++
                    }
                }) { Text(stringResource(R.string.settings_clear_cache_action)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
