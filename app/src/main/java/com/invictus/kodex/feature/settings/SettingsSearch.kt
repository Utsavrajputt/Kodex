package com.invictus.kodex.feature.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.ui.icons.XIcons

/** Which Settings screen a search result lives on. */
internal enum class SettingsDest { Appearance, Editing, Behavior, Keybindings, GitHub, Ai, Diagnostics, Terminal, About }

/** One searchable setting: its label, the category it lives in, and the screen to open. */
internal data class SettingsSearchEntry(
    @StringRes val title: Int,
    @StringRes val category: Int,
    val dest: SettingsDest,
    @StringRes val hint: Int? = null,
)

private data class ResolvedEntry(
    val entry: SettingsSearchEntry,
    val title: String,
    val category: String,
    val hint: String?,
)

private typealias E = SettingsSearchEntry

private val C_APPEARANCE = R.string.settings_section_appearance
private val C_EDITING = R.string.settings_section_editing
private val C_BEHAVIOR = R.string.settings_section_behavior
private val C_KEYS = R.string.keybindings_title
private val C_GITHUB = R.string.settings_github_title
private val C_AI = R.string.ssearch_cat_ai
private val C_TERMINAL = R.string.terminal_title
private val C_DIAG = R.string.settings_section_diagnostics
private val C_ABOUT = R.string.about_title

/** Static index of settings: one row per user-facing setting, pointing at the screen that owns it. */
internal val settingsSearchIndex: List<SettingsSearchEntry> = listOf(
    // Appearance
    E(R.string.settings_app_theme, C_APPEARANCE, SettingsDest.Appearance),
    E(R.string.settings_editor_theme, C_APPEARANCE, SettingsDest.Appearance),
    E(R.string.settings_language, C_APPEARANCE, SettingsDest.Appearance),
    // Editing
    E(R.string.settings_autocomplete, C_EDITING, SettingsDest.Editing, R.string.settings_autocomplete_desc),
    E(R.string.settings_pair_cursor, C_EDITING, SettingsDest.Editing, R.string.settings_pair_cursor_desc),
    E(R.string.settings_magnifier, C_EDITING, SettingsDest.Editing, R.string.settings_magnifier_desc),
    E(R.string.settings_symbol_bar_visible, C_EDITING, SettingsDest.Editing, R.string.settings_symbol_bar_visible_desc),
    E(R.string.settings_symbol_bar, C_EDITING, SettingsDest.Editing),
    E(R.string.settings_auto_preview, C_EDITING, SettingsDest.Editing, R.string.settings_auto_preview_desc),
    E(R.string.settings_highlight_current_line, C_EDITING, SettingsDest.Editing, R.string.settings_highlight_current_line_desc),
    E(R.string.settings_line_spacing, C_EDITING, SettingsDest.Editing),
    E(R.string.settings_word_wrap, C_EDITING, SettingsDest.Editing, R.string.settings_word_wrap_desc),
    E(R.string.settings_indent_guides, C_EDITING, SettingsDest.Editing, R.string.settings_indent_guides_desc),
    E(R.string.settings_code_folding, C_EDITING, SettingsDest.Editing, R.string.settings_code_folding_desc),
    E(R.string.settings_bracket_colorization, C_EDITING, SettingsDest.Editing, R.string.settings_bracket_colorization_desc),
    E(R.string.settings_tab_size, C_EDITING, SettingsDest.Editing),
    E(R.string.settings_show_status_bar, C_EDITING, SettingsDest.Editing, R.string.settings_show_status_bar_desc),
    E(R.string.settings_show_breadcrumbs, C_EDITING, SettingsDest.Editing, R.string.settings_show_breadcrumbs_desc),
    E(R.string.settings_trim_trailing_ws, C_EDITING, SettingsDest.Editing, R.string.settings_trim_trailing_ws_desc),
    E(R.string.settings_insert_final_newline, C_EDITING, SettingsDest.Editing, R.string.settings_insert_final_newline_desc),
    // Behavior
    E(R.string.settings_external_changes_ask, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_external_changes_ask_desc),
    E(R.string.settings_external_changes_auto, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_external_changes_auto_desc),
    E(R.string.settings_restore_tabs, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_restore_tabs_desc),
    E(R.string.settings_project_browse, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_project_browse_desc),
    E(R.string.settings_tree_hscroll, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_tree_hscroll_desc),
    E(R.string.settings_find_at_bottom, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_find_at_bottom_desc),
    E(R.string.settings_search_default_strings, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_search_default_strings_desc),
    E(R.string.settings_search_excludes, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_search_excludes_desc),
    E(R.string.settings_zip_enabled, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_zip_enabled_desc),
    E(R.string.settings_zip_open_git, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_zip_open_git_desc),
    E(R.string.settings_zip_instant, C_BEHAVIOR, SettingsDest.Behavior, R.string.settings_zip_instant_desc),
    // Keyboard shortcuts
    E(R.string.keybindings_title, C_KEYS, SettingsDest.Keybindings),
    // GitHub
    E(R.string.settings_github_default_parent_title, C_GITHUB, SettingsDest.GitHub, R.string.settings_github_default_parent_desc),
    // AI Assistant
    E(R.string.settings_ai_enable, C_AI, SettingsDest.Ai),
    E(R.string.ai_settings_provider, C_AI, SettingsDest.Ai),
    E(R.string.ai_settings_model, C_AI, SettingsDest.Ai),
    E(R.string.ai_settings_api_key_connection, C_AI, SettingsDest.Ai),
    E(R.string.ai_settings_universal, C_AI, SettingsDest.Ai, R.string.ai_settings_universal_sub),
    E(R.string.ai_settings_editing, C_AI, SettingsDest.Ai, R.string.ai_settings_editing_sub),
    E(R.string.ai_settings_notifications, C_AI, SettingsDest.Ai, R.string.ai_settings_notifications_sub),
    E(R.string.ai_settings_privacy, C_AI, SettingsDest.Ai),
    E(R.string.ai_settings_usage_this_session, C_AI, SettingsDest.Ai),
    // Terminal
    E(R.string.termux_enable, C_TERMINAL, SettingsDest.Terminal, R.string.termux_enable_desc),
    E(R.string.terminal_set_in_app, C_TERMINAL, SettingsDest.Terminal),
    E(R.string.termux_run_clear_history, C_TERMINAL, SettingsDest.Terminal, R.string.terminal_set_run_history_desc),
    // Advanced / diagnostics
    E(R.string.settings_always_shortcuts, C_DIAG, SettingsDest.Diagnostics, R.string.settings_always_shortcuts_desc),
    E(R.string.settings_backup_title, C_DIAG, SettingsDest.Diagnostics, R.string.settings_backup_desc),
    E(R.string.terminal_title, C_DIAG, SettingsDest.Diagnostics, R.string.terminal_settings_row_desc),
    E(R.string.menu_termux_setup, C_DIAG, SettingsDest.Diagnostics, R.string.termux_setup_row_desc),
    E(R.string.settings_section_crash_logs, C_DIAG, SettingsDest.Diagnostics, R.string.settings_category_crash_logs_desc),
    E(R.string.settings_section_git_logs, C_DIAG, SettingsDest.Diagnostics, R.string.settings_category_git_logs_desc),
    // About
    E(R.string.update_section, C_ABOUT, SettingsDest.About),
    E(R.string.about_support_title, C_ABOUT, SettingsDest.About),
    E(R.string.about_license_title, C_ABOUT, SettingsDest.About),
)

private fun destIcon(dest: SettingsDest): ImageVector = when (dest) {
    SettingsDest.Appearance -> XIcons.Palette
    SettingsDest.Editing -> XIcons.Edit
    SettingsDest.Behavior -> XIcons.Folder
    SettingsDest.Keybindings -> XIcons.Code
    SettingsDest.GitHub -> XIcons.Sync
    SettingsDest.Ai -> XIcons.AutoAwesome
    SettingsDest.Terminal -> XIcons.Terminal
    SettingsDest.Diagnostics, SettingsDest.About -> XIcons.Info
}

/** Top-bar action: the search icon (hidden while the search page is open). */
@Composable
internal fun SettingsSearchAction(searching: Boolean, onStart: () -> Unit) {
    AnimatedVisibility(
        visible = !searching,
        enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = 0.7f),
        exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.7f),
    ) {
        IconButton(onClick = onStart) {
            Icon(XIcons.Search, contentDescription = stringResource(R.string.ssearch_action))
        }
    }
}

/** Pill-shaped search field that lives in the top bar's title slot while search is open. */
@Composable
internal fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(end = 12.dp)
            .height(44.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(XIcons.Search, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_search_hint),
                    style = textStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = textStyle,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        AnimatedVisibility(
            visible = query.isNotEmpty(),
            enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.6f),
            exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.6f),
        ) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(XIcons.Close, contentDescription = stringResource(R.string.action_clear), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Title with every matched query term picked out in the accent colour. */
@Composable
private fun highlighted(text: String, terms: List<String>): AnnotatedString {
    val accent = MaterialTheme.colorScheme.primary
    val marks = BooleanArray(text.length)
    val lower = text.lowercase()
    terms.forEach { t ->
        if (t.isEmpty()) return@forEach
        var i = lower.indexOf(t)
        while (i >= 0) {
            for (k in i until minOf(i + t.length, marks.size)) marks[k] = true
            i = lower.indexOf(t, i + t.length)
        }
    }
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            var j = i
            while (j < text.length && marks[j] == marks[i]) j++
            val chunk = text.substring(i, j)
            if (marks[i]) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.ExtraBold)) { append(chunk) } else append(chunk)
            i = j
        }
    }
}

@Composable
private fun ResultCard(r: ResolvedEntry, terms: List<String>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cs.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(destIcon(r.entry.dest), contentDescription = null, modifier = Modifier.size(20.dp), tint = cs.onPrimaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = highlighted(r.title, terms),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val accent = cs.primary
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(r.category) }
                    if (!r.hint.isNullOrBlank()) append("  \u2022  ${r.hint}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Icon(XIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = cs.onSurfaceVariant.copy(alpha = 0.6f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueryChips(items: List<String>, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { q ->
            Box(
                modifier = Modifier.clip(CircleShape).background(cs.surfaceContainerHigh).clickable { onPick(q) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(text = q, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SearchPrompt(history: List<String>, suggestions: List<String>, onPick: (String) -> Unit, onClearHistory: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        if (history.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.ssearch_history), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onClearHistory) {
                    Icon(
                        XIcons.Delete,
                        contentDescription = stringResource(R.string.settings_search_clear_history),
                        modifier = Modifier.size(20.dp),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
            QueryChips(history, onPick)
            Spacer(Modifier.height(14.dp))
        }
        Text(
            stringResource(R.string.ssearch_suggestions),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        QueryChips(suggestions, onPick)
    }
}

private const val HISTORY_PREFS = "settings_search"
private const val HISTORY_KEY = "history"

private fun loadHistory(context: android.content.Context): List<String> =
    context.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE)
        .getString(HISTORY_KEY, "").orEmpty().split("|").filter { it.isNotEmpty() }

private fun saveHistory(context: android.content.Context, items: List<String>) {
    context.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE)
        .edit().putString(HISTORY_KEY, items.joinToString("|")).apply()
}

/** Search page: highlighted result cards; tapping one calls [onOpen] with its screen and title. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsSearchPage(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (dest: SettingsDest, title: String) -> Unit,
    modifier: Modifier = Modifier,
    aiAvailable: Boolean = true,
    shortcutsAvailable: Boolean = true,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val resolved = remember(context, aiAvailable, shortcutsAvailable) {
        settingsSearchIndex
            .filter { aiAvailable || it.dest != SettingsDest.Ai }
            .filter { shortcutsAvailable || it.dest != SettingsDest.Keybindings }
            .map {
                ResolvedEntry(
                    entry = it,
                    title = context.getString(it.title),
                    category = context.getString(it.category),
                    hint = it.hint?.let(context::getString),
                )
            }
    }
    var history by remember { mutableStateOf(loadHistory(context)) }
    val suggestions = remember(resolved) {
        listOf(
            R.string.settings_word_wrap, R.string.settings_find_at_bottom, R.string.settings_app_theme,
            R.string.settings_autocomplete, R.string.settings_symbol_bar, R.string.settings_tab_size,
        ).mapNotNull { res -> resolved.firstOrNull { it.entry.title == res }?.title }
    }
    val q = query.trim()
    val terms = remember(q) { if (q.isEmpty()) emptyList() else q.lowercase().split(Regex("\\s+")) }
    val matches = remember(q, resolved) {
        if (terms.isEmpty()) emptyList() else {
            resolved.filter { r ->
                val hay = "${r.title} ${r.category} ${r.hint.orEmpty()}".lowercase()
                terms.all { hay.contains(it) }
            }.sortedBy { r ->
                val t = r.title.lowercase()
                when {
                    t.startsWith(terms.first()) -> 0
                    terms.all { t.contains(it) } -> 1
                    else -> 2
                }
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) focusManager.clearFocus()
    }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        when {
            q.isEmpty() -> SearchPrompt(
                history = history,
                suggestions = suggestions,
                onPick = onQueryChange,
                onClearHistory = { history = emptyList(); saveHistory(context, emptyList()) },
            )
            matches.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(XIcons.Settings, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.52f))
                Text(
                    text = stringResource(R.string.settings_search_no_results),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "count") {
                    Text(
                        text = context.resources.getQuantityString(R.plurals.ssearch_count, matches.size, matches.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                items(matches, key = { "${it.entry.dest}:${it.entry.title}:${it.entry.category}" }) { r ->
                    ResultCard(
                        r = r,
                        terms = terms,
                        onClick = {
                            focusManager.clearFocus()
                            history = (listOf(q) + history.filter { it != q }).take(10)
                            saveHistory(context, history)
                            onOpen(r.entry.dest, r.title)
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}
