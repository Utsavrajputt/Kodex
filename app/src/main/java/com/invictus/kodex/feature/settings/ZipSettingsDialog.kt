package com.invictus.kodex.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.invictus.kodex.R
import com.invictus.kodex.core.zipapply.ZipPrefs
import com.invictus.kodex.core.zipapply.ZipProjectMode

/** Every apply-zip option in one place. */
@Composable
fun ZipSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.zip_title)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.zip_dialog_done)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Toggle(context, R.string.settings_zip_enabled, R.string.settings_zip_enabled_desc, ZipPrefs.enabled, ZipPrefs::setEnabled)
                if (ZipPrefs.enabled) {
                    Toggle(context, R.string.settings_zip_stage, R.string.settings_zip_stage_desc, ZipPrefs.autoStage, ZipPrefs::setAutoStage)
                    Toggle(context, R.string.settings_zip_open_git, R.string.settings_zip_open_git_desc, ZipPrefs.openGit, ZipPrefs::setOpenGit)
                    Toggle(context, R.string.settings_zip_delete, R.string.settings_zip_delete_desc, ZipPrefs.deleteAfter, ZipPrefs::setDeleteAfter)
                    Toggle(context, R.string.settings_zip_collapse, R.string.settings_zip_collapse_desc, ZipPrefs.collapseList, ZipPrefs::setCollapseList)
                    Toggle(context, R.string.settings_zip_instant, R.string.settings_zip_instant_desc, ZipPrefs.instant, ZipPrefs::setInstant)
                    if (ZipPrefs.instant) {
                        listOf(
                            Triple(ZipProjectMode.AUTO, R.string.settings_zip_auto, R.string.settings_zip_auto_desc),
                            Triple(ZipProjectMode.LAST, R.string.settings_zip_last, R.string.settings_zip_last_desc),
                            Triple(ZipProjectMode.ASK, R.string.settings_zip_ask, R.string.settings_zip_ask_desc),
                        ).forEach { (mode, title, desc) ->
                            RadioSettingRow(
                                title = stringResource(title),
                                subtitle = stringResource(desc),
                                selected = ZipPrefs.projectMode == mode,
                                onClick = { ZipPrefs.setProjectMode(context, mode) },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun Toggle(context: Context, title: Int, desc: Int, checked: Boolean, set: (Context, Boolean) -> Unit) {
    SwitchSettingRow(
        title = stringResource(title),
        subtitle = stringResource(desc),
        checked = checked,
        onCheckedChange = { set(context, it) },
    )
}
