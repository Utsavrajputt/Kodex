package com.invictus.kodex.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.invictus.kodex.KodexApp
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.invictus.kodex.R
import com.invictus.kodex.core.external.TermuxSetupPrefs
import com.invictus.kodex.core.zipapply.ZipPrefs
import com.invictus.kodex.core.zipapply.ZipProjectMode
import com.invictus.kodex.feature.editor.EditorViewModel
import com.invictus.kodex.ui.icons.XIcons

/** Workspace settings: files and tabs, project search. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsBehaviorScreen(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val autoReloadExternal by viewModel.autoReloadExternalChanges.collectAsStateWithLifecycle()
    val restoreTabsOnOpen by viewModel.restoreTabsOnOpen.collectAsStateWithLifecycle()
    val searchDefaultStringsOnly by viewModel.searchDefaultStringsOnly.collectAsStateWithLifecycle()
    val fileTreeHScroll by viewModel.fileTreeHScrollLongNames.collectAsStateWithLifecycle()
    val showProjectBrowse by viewModel.showProjectBrowse.collectAsStateWithLifecycle()
    val findAtBottom by viewModel.findPanelAtBottom.collectAsStateWithLifecycle()
    val searchExtraExcludes by viewModel.searchExtraExcludes.collectAsStateWithLifecycle()
    val searchMaxFileMb by viewModel.searchMaxFileMb.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var excludesText by remember(searchExtraExcludes) { mutableStateOf(searchExtraExcludes) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = { Text(stringResource(R.string.settings_section_behavior)) },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            SettingsSectionHeader(stringResource(R.string.settings_group_files))
            SettingsSectionCard {
                RadioSettingRow(
                    title = stringResource(R.string.settings_external_changes_ask),
                    subtitle = stringResource(R.string.settings_external_changes_ask_desc),
                    selected = !autoReloadExternal,
                    onClick = { viewModel.setAutoReloadExternalChanges(false) },
                )
                SettingsDivider()
                RadioSettingRow(
                    title = stringResource(R.string.settings_external_changes_auto),
                    subtitle = stringResource(R.string.settings_external_changes_auto_desc),
                    selected = autoReloadExternal,
                    onClick = { viewModel.setAutoReloadExternalChanges(true) },
                )
                SettingsDivider()
                SwitchSettingRow(
                    title = stringResource(R.string.settings_restore_tabs),
                    subtitle = stringResource(R.string.settings_restore_tabs_desc),
                    checked = restoreTabsOnOpen,
                    onCheckedChange = viewModel::setRestoreTabsOnOpen,
                )
                SettingsDivider()
                SwitchSettingRow(
                    title = stringResource(R.string.settings_tree_hscroll),
                    subtitle = stringResource(R.string.settings_tree_hscroll_desc),
                    checked = fileTreeHScroll,
                    onCheckedChange = viewModel::setFileTreeHScrollLongNames,
                )
                SettingsDivider()
                SwitchSettingRow(
                    title = stringResource(R.string.settings_project_browse),
                    subtitle = stringResource(R.string.settings_project_browse_desc),
                    checked = showProjectBrowse,
                    onCheckedChange = viewModel::setShowProjectBrowse,
                )
            }

            SettingsSectionHeader(stringResource(R.string.zip_title))
            SettingsSectionCard {
                SwitchSettingRow(
                    title = stringResource(R.string.settings_zip_enabled),
                    subtitle = stringResource(R.string.settings_zip_enabled_desc),
                    checked = ZipPrefs.enabled,
                    onCheckedChange = { ZipPrefs.setEnabled(appContext, it) },
                )
                if (ZipPrefs.enabled) {
                    SettingsDivider()
                    SwitchSettingRow(
                        title = stringResource(R.string.settings_zip_open_git),
                        subtitle = stringResource(R.string.settings_zip_open_git_desc),
                        checked = ZipPrefs.openGit,
                        onCheckedChange = { ZipPrefs.setOpenGit(appContext, it) },
                    )
                    SettingsDivider()
                    SwitchSettingRow(
                        title = stringResource(R.string.settings_zip_instant),
                        subtitle = stringResource(R.string.settings_zip_instant_desc),
                        checked = ZipPrefs.instant,
                        onCheckedChange = { ZipPrefs.setInstant(appContext, it) },
                    )
                    if (ZipPrefs.instant) {
                        listOf(
                            Triple(ZipProjectMode.AUTO, R.string.settings_zip_auto, R.string.settings_zip_auto_desc),
                            Triple(ZipProjectMode.LAST, R.string.settings_zip_last, R.string.settings_zip_last_desc),
                            Triple(ZipProjectMode.ASK, R.string.settings_zip_ask, R.string.settings_zip_ask_desc),
                        ).forEach { (mode, title, desc) ->
                            SettingsDivider()
                            RadioSettingRow(
                                title = stringResource(title),
                                subtitle = stringResource(desc),
                                selected = ZipPrefs.projectMode == mode,
                                onClick = { ZipPrefs.setProjectMode(appContext, mode) },
                            )
                        }
                    }
                }
            }

            SettingsSectionHeader(stringResource(R.string.settings_group_search))
            SettingsSectionCard {
                SwitchSettingRow(
                    title = stringResource(R.string.settings_find_at_bottom),
                    subtitle = stringResource(R.string.settings_find_at_bottom_desc),
                    checked = findAtBottom,
                    onCheckedChange = viewModel::setFindPanelAtBottom,
                )
                SettingsDivider()
                SwitchSettingRow(
                    title = stringResource(R.string.settings_search_default_strings),
                    subtitle = stringResource(R.string.settings_search_default_strings_desc),
                    checked = searchDefaultStringsOnly,
                    onCheckedChange = viewModel::setSearchDefaultStringsOnly,
                )
                SettingsDivider()
                Column(Modifier.settingsSearchTarget(stringResource(R.string.settings_search_excludes)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        stringResource(R.string.settings_search_excludes),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.settings_search_excludes_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = excludesText,
                        onValueChange = {
                            excludesText = it
                            viewModel.setSearchExtraExcludes(it)
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text(stringResource(R.string.settings_search_excludes_label)) },
                        placeholder = { Text(stringResource(R.string.settings_search_excludes_hint)) },
                        singleLine = true,
                    )
                }
                SettingsDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        stringResource(R.string.settings_search_max_size),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.settings_search_max_size_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf(1, 2, 5, 10, 25).forEach { mb ->
                            FilterChip(
                                selected = searchMaxFileMb == mb,
                                onClick = { viewModel.setSearchMaxFileMb(mb) },
                                label = { Text("$mb MB") },
                            )
                        }
                    }
                }
                SettingsDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = {
                        val app = appContext as KodexApp
                        scope.launch { app.container.searchHistoryStore.clearAll() }
                    }) { Text(stringResource(R.string.settings_search_clear_history)) }
                    TextButton(onClick = viewModel::clearRecentFiles) {
                        Text(stringResource(R.string.settings_search_clear_recent))
                    }
                }
            }
        }
    }
}
