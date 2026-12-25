package com.invictus.kodex.feature.settings

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.invictus.kodex.R
import com.invictus.kodex.feature.diagnostics.CrashLogsScreen
import com.invictus.kodex.feature.diagnostics.GitLogsScreen
import com.invictus.kodex.feature.editor.EditorViewModel
import com.invictus.kodex.ui.adaptive.AdaptiveTwoPaneLayout
import com.invictus.kodex.ui.adaptive.isTabletLayout
import com.invictus.kodex.ui.icons.XIcons

enum class SettingsCategory {
    Appearance,
    Editing,
    Behavior,
    GitHub,
    Ai,
    Diagnostics,
    About,
}

private enum class SettingsSubScreen {
    None,
    Keybindings,
    GitHubAccount,
    CrashLogs,
    GitLogs,
    Libraries,
    Terminal,
}

private class RootRow(
    val category: SettingsCategory,
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val open: () -> Unit,
)

/** Root of the Settings screen. Order: Appearance, Editor, Workspace | GitHub, AI Assistant | Tools, About. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsRootScreen(
    onBack: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenEditing: () -> Unit,
    onOpenBehavior: () -> Unit,
    onOpenKeybindings: () -> Unit = {},
    onOpenDiagnostics: () -> Unit,
    onOpenGitHub: () -> Unit,
    onOpenAbout: () -> Unit,
    /** Opens the in-app terminal settings (search result shortcut). */
    onOpenTerminal: () -> Unit = {},
    /** M17: null in the normal flavor hides the row. */
    onOpenAi: (() -> Unit)? = null,
    /** Whether AI is switched on (the switch lives on the AI screen, so the row stays visible when off). */
    aiEnabled: Boolean = true,
    viewModel: EditorViewModel? = null,
    modifier: Modifier = Modifier,
    onOpenTermuxSetup: () -> Unit = {},
) {
    val isTablet = isTabletLayout()
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.Appearance) }
    var activeSubScreen by rememberSaveable { mutableStateOf(SettingsSubScreen.None) }
    val effectiveEditorVm: EditorViewModel = viewModel ?: viewModel(factory = EditorViewModel.Factory)
    var searching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    fun closeSearch() { searching = false; searchQuery = "" }
    val showShortcuts = showKeyboardShortcuts(effectiveEditorVm)
    androidx.activity.compose.BackHandler(enabled = searching) { closeSearch() }

    // A tapped result stores its title (the target row pulses once its screen shows) and opens that screen.
    val openSearchResult: (SettingsDest, String) -> Unit = { dest, title ->
        SettingsSearchNavigation.open(title)
        closeSearch()
        if (isTablet) {
            activeSubScreen = when (dest) {
                SettingsDest.Terminal -> SettingsSubScreen.Terminal
                SettingsDest.Keybindings -> SettingsSubScreen.Keybindings
                else -> SettingsSubScreen.None
            }
            selectedCategory = when (dest) {
                SettingsDest.Appearance -> SettingsCategory.Appearance
                SettingsDest.Editing -> SettingsCategory.Editing
                SettingsDest.Behavior -> SettingsCategory.Behavior
                SettingsDest.Keybindings -> SettingsCategory.Editing
                SettingsDest.GitHub -> SettingsCategory.GitHub
                SettingsDest.Ai -> SettingsCategory.Ai
                SettingsDest.Diagnostics, SettingsDest.Terminal -> SettingsCategory.Diagnostics
                SettingsDest.About -> SettingsCategory.About
            }
        } else {
            when (dest) {
                SettingsDest.Appearance -> onOpenAppearance()
                SettingsDest.Editing -> onOpenEditing()
                SettingsDest.Behavior -> onOpenBehavior()
                SettingsDest.Keybindings -> onOpenKeybindings()
                SettingsDest.GitHub -> onOpenGitHub()
                SettingsDest.Ai -> onOpenAi?.invoke()
                SettingsDest.Diagnostics -> onOpenDiagnostics()
                SettingsDest.Terminal -> onOpenTerminal()
                SettingsDest.About -> onOpenAbout()
            }
        }
    }

    val categoryList: @Composable (Boolean) -> Unit = { inTabletMode ->
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { if (searching) closeSearch() else onBack() }) {
                            Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    title = {
                        if (searching) {
                            SettingsSearchField(query = searchQuery, onQueryChange = { searchQuery = it })
                        } else {
                            Text(stringResource(R.string.settings_title))
                        }
                    },
                    actions = { SettingsSearchAction(searching = searching, onStart = { searching = true }) },
                )
            },
        ) { innerPadding ->
            if (searching) {
                SettingsSearchPage(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onOpen = openSearchResult,
                    modifier = Modifier.padding(innerPadding),
                    aiAvailable = onOpenAi != null,
                    shortcutsAvailable = showShortcuts,
                )
            } else Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                val ai = if (onOpenAi != null || (inTabletMode && com.invictus.kodex.ai.AiFlavor.gate != null)) {
                    RootRow(
                        SettingsCategory.Ai, XIcons.AutoAwesome, "AI Assistant",
                        if (aiEnabled) "Provider, model, memory" else "Off",
                    ) { onOpenAi?.invoke() }
                } else null
                val groups = listOf(
                    listOf(
                        RootRow(
                            SettingsCategory.Appearance, XIcons.Palette, stringResource(R.string.settings_section_appearance),
                            stringResource(R.string.settings_category_appearance_desc), onOpenAppearance,
                        ),
                        RootRow(
                            SettingsCategory.Editing, XIcons.Edit, stringResource(R.string.settings_section_editing),
                            stringResource(R.string.settings_category_editing_desc), onOpenEditing,
                        ),
                        RootRow(
                            SettingsCategory.Behavior, XIcons.Folder, stringResource(R.string.settings_section_behavior),
                            stringResource(R.string.settings_category_behavior_desc), onOpenBehavior,
                        ),
                    ),
                    listOfNotNull(
                        RootRow(
                            SettingsCategory.GitHub, XIcons.Commit, stringResource(R.string.settings_section_github),
                            stringResource(R.string.settings_category_github_desc), onOpenGitHub,
                        ),
                        ai,
                    ),
                    listOf(
                        RootRow(
                            SettingsCategory.Diagnostics, XIcons.Tools, stringResource(R.string.settings_section_diagnostics),
                            stringResource(R.string.settings_category_diagnostics_desc), onOpenDiagnostics,
                        ),
                        RootRow(
                            SettingsCategory.About, XIcons.Info, stringResource(R.string.about_title),
                            stringResource(R.string.settings_category_about_desc), onOpenAbout,
                        ),
                    ),
                )
                groups.forEach { rows ->
                    SettingsSectionCard(modifier = Modifier.padding(bottom = 14.dp)) {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) CategoryRowGap()
                            CategoryRow(
                                icon = row.icon,
                                chevron = XIcons.ChevronRight,
                                title = row.title,
                                subtitle = row.subtitle,
                                isFirst = index == 0,
                                isLast = index == rows.lastIndex,
                                isSelected = inTabletMode && selectedCategory == row.category &&
                                    activeSubScreen == SettingsSubScreen.None,
                                onClick = {
                                    if (inTabletMode) {
                                        selectedCategory = row.category
                                        activeSubScreen = SettingsSubScreen.None
                                    } else {
                                        row.open()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (isTablet) {
        AdaptiveTwoPaneLayout(
            modifier = modifier,
            isDualPane = true,
            firstPane = { categoryList(true) },
            secondPane = {
                Crossfade(targetState = Pair(selectedCategory, activeSubScreen), label = "settings_detail") { (cat, sub) ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (sub) {
                            SettingsSubScreen.Keybindings -> SettingsKeybindingsScreen(
                                viewModel = effectiveEditorVm,
                                onBack = { activeSubScreen = SettingsSubScreen.None },
                            )
                            SettingsSubScreen.GitHubAccount -> SettingsGitHubAccountScreen(onBack = { activeSubScreen = SettingsSubScreen.None })
                            SettingsSubScreen.CrashLogs -> CrashLogsScreen(onBack = { activeSubScreen = SettingsSubScreen.None })
                            SettingsSubScreen.GitLogs -> GitLogsScreen(onBack = { activeSubScreen = SettingsSubScreen.None })
                            SettingsSubScreen.Libraries -> LibrariesScreen(onBack = { activeSubScreen = SettingsSubScreen.None })
                            SettingsSubScreen.Terminal -> SettingsTerminalScreen(
                                onBack = { activeSubScreen = SettingsSubScreen.None },
                                onOpenTermuxSetup = onOpenTermuxSetup,
                            )
                            SettingsSubScreen.None -> {
                                when (cat) {
                                    SettingsCategory.Appearance -> SettingsAppearanceScreen(
                                        viewModel = effectiveEditorVm,
                                        onBack = onBack,
                                    )
                                    SettingsCategory.Editing -> SettingsEditingScreen(
                                        viewModel = effectiveEditorVm,
                                        onOpenKeybindings = { activeSubScreen = SettingsSubScreen.Keybindings },
                                        onBack = onBack,
                                    )
                                    SettingsCategory.Behavior -> SettingsBehaviorScreen(
                                        viewModel = effectiveEditorVm,
                                        onBack = onBack,
                                    )
                                    SettingsCategory.GitHub -> SettingsGitHubScreen(
                                        onBack = onBack,
                                        onOpenAccount = { activeSubScreen = SettingsSubScreen.GitHubAccount },
                                    )
                                    SettingsCategory.Ai -> {
                                        com.invictus.kodex.ai.AiFlavor.gate?.SettingsAiScreen(onBack = onBack)
                                            ?: Text("AI is not available", modifier = Modifier.padding(24.dp))
                                    }
                                    SettingsCategory.Diagnostics -> SettingsDiagnosticsScreen(
                                        viewModel = effectiveEditorVm,
                                        onBack = onBack,
                                        onOpenCrashLogs = { activeSubScreen = SettingsSubScreen.CrashLogs },
                                        onOpenGitLogs = { activeSubScreen = SettingsSubScreen.GitLogs },
                                        onOpenTerminalSettings = { activeSubScreen = SettingsSubScreen.Terminal },
                                        onOpenTermuxSetup = onOpenTermuxSetup,
                                    )
                                    SettingsCategory.About -> AboutScreen(
                                        onBack = onBack,
                                        onOpenLibraries = { activeSubScreen = SettingsSubScreen.Libraries },
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )
    } else {
        categoryList(false)
    }
}
