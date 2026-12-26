package com.invictus.kodex.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.invictus.kodex.R
import com.invictus.kodex.core.zipapply.ZipPrefs
import com.invictus.kodex.ui.icons.XIcons

/** Apply-zip options: a master switch in the header, then the options in two compact cards. */
@Composable
fun ZipSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val colors = MaterialTheme.colorScheme
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(horizontal = 20.dp).widthInDialog().heightIn(max = maxHeight),
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth().toggleable(ZipPrefs.enabled, role = Role.Switch) {
                        ZipPrefs.setEnabled(context, it)
                    }.padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = RoundedCornerShape(14.dp), color = colors.primaryContainer) {
                        Icon(
                            XIcons.Archive,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.padding(10.dp).size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.zip_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = ZipPrefs.enabled, onCheckedChange = null)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (ZipPrefs.enabled) {
                        OptionCard {
                            Option(context, XIcons.Bolt, R.string.settings_zip_instant, R.string.settings_zip_instant_desc, ZipPrefs.instant, ZipPrefs::setInstant)
                            Line()
                            Option(context, XIcons.UnfoldLess, R.string.settings_zip_collapse, R.string.settings_zip_collapse_desc, ZipPrefs.collapseList, ZipPrefs::setCollapseList)
                        }
                        OptionCard {
                            Option(context, XIcons.Add, R.string.settings_zip_stage, R.string.settings_zip_stage_desc, ZipPrefs.autoStage, ZipPrefs::setAutoStage)
                            Line()
                            Option(context, XIcons.Commit, R.string.settings_zip_open_git, R.string.settings_zip_open_git_desc, ZipPrefs.openGit, ZipPrefs::setOpenGit)
                            Line()
                            Option(context, XIcons.Delete, R.string.settings_zip_delete, R.string.settings_zip_delete_desc, ZipPrefs.deleteAfter, ZipPrefs::setDeleteAfter)
                        }
                    }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Text(stringResource(R.string.zip_dialog_done))
                }
            }
        }
    }
}

/** Full width on phones, capped on tablets. */
private fun Modifier.widthInDialog(): Modifier = this.then(Modifier.widthIn(max = 420.dp)).fillMaxWidth()

@Composable
private fun OptionCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column { content() }
    }
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(start = 48.dp, end = 12.dp))

@Composable
private fun Option(
    context: Context,
    icon: ImageVector,
    title: Int,
    desc: Int,
    checked: Boolean,
    set: (Context, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Switch) { set(context, it) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
