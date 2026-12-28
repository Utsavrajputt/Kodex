package com.invictus.kodex.feature.diagnostics

import com.invictus.kodex.ui.components.KodexAlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.invictus.kodex.BuildConfig
import com.invictus.kodex.R
import com.invictus.kodex.core.diagnostics.GitLog
import com.invictus.kodex.ui.icons.XIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Slow threshold used to tint a duration and for the "Slow" filter (see [GitLog]). */
private const val SLOW_MS = 1_000L

private val ConflictAmber = Color(0xFFFFB300)

private enum class LogFilter { ALL, FAILED, CONFLICT, SLOW, NATIVE, JGIT }

private fun GitLog.Entry.matches(filter: LogFilter): Boolean = when (filter) {
    LogFilter.ALL -> true
    LogFilter.FAILED -> status == GitLog.Status.FAIL
    LogFilter.CONFLICT -> status == GitLog.Status.CONFLICT
    LogFilter.SLOW -> totalMs >= SLOW_MS
    LogFilter.NATIVE -> isNative
    LogFilter.JGIT -> !isNative
}

private fun formatMs(ms: Long): String =
    if (ms < SLOW_MS) "$ms ms" else String.format("%.1f s", ms / 1000.0)

/**
 * Every git operation the app ran (see [GitLog]) as a card: status, op, duration with a bar scaled to the
 * slowest visible entry, and — on tap — lock wait / run time, trigger, branch, repo and the error.
 * Filter chips and a summary sit on top; recording can be switched off here. Newest first.
 * Failed entries are red, merge-conflict stops amber (an expected outcome, not an error).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitLogsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var entries by remember { mutableStateOf<List<GitLog.Entry>>(emptyList()) }
    var enabled by remember { mutableStateOf(GitLog.enabled) }
    var filter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    var expandedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val copiedLabel = stringResource(R.string.diagnostics_copied)
    val entryCopiedLabel = stringResource(R.string.git_logs_entry_copied)

    suspend fun reload() {
        entries = withContext(Dispatchers.IO) { GitLog.entries(context) }
    }
    LaunchedEffect(Unit) { reload() }

    fun copyText(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("git logs", text))
    }

    val visible = remember(entries, filter) { entries.filter { it.matches(filter) } }
    val maxMs = remember(visible) { (visible.maxOfOrNull { it.totalMs } ?: 1L).coerceAtLeast(1L) }

    if (confirmClear) {
        KodexAlertDialog(
            compact = true,
            glyph = com.invictus.kodex.ui.icons.XIcons.Delete,
            danger = true,
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.git_logs_clear_title)) },
            text = { Text(stringResource(R.string.git_logs_clear_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { GitLog.clear(context) }
                        reload()
                    }
                }) { Text(stringResource(R.string.action_clear), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = { Text(stringResource(R.string.git_logs_title)) },
                actions = {
                    IconButton(onClick = { scope.launch { reload() } }) {
                        Icon(XIcons.Refresh, contentDescription = null)
                    }
                    if (entries.isNotEmpty()) {
                        IconButton(onClick = {
                            scope.launch {
                                copyText(withContext(Dispatchers.IO) { GitLog.exportText(context) })
                                snackbarHostState.showSnackbar(copiedLabel)
                            }
                        }) {
                            Icon(XIcons.ContentCopy, contentDescription = stringResource(R.string.action_copy))
                        }
                        IconButton(onClick = {
                            scope.launch {
                                val text = withContext(Dispatchers.IO) { GitLog.exportText(context) }
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(send, null))
                            }
                        }) {
                            Icon(XIcons.Share, contentDescription = stringResource(R.string.action_share))
                        }
                        IconButton(onClick = { confirmClear = true }) {
                            Icon(XIcons.Delete, contentDescription = stringResource(R.string.action_clear))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            if (BuildConfig.NATIVE_GIT) {
                item(key = "native-card") {
                    NativeGitTestCard()
                    HorizontalDivider()
                }
            }
            item(key = "toggle") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.git_logs_toggle)) },
                    supportingContent = { Text(stringResource(R.string.git_logs_toggle_desc)) },
                    trailingContent = {
                        Switch(
                            checked = enabled,
                            onCheckedChange = {
                                enabled = it
                                GitLog.setEnabled(context, it)
                            },
                        )
                    },
                )
                HorizontalDivider()
            }
            if (entries.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.git_logs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                }
            } else {
                item(key = "summary") {
                    val failed = entries.count { it.status == GitLog.Status.FAIL }
                    val slowest = entries.maxOf { it.totalMs }
                    val avg = entries.sumOf { it.totalMs } / entries.size
                    Text(
                        stringResource(
                            R.string.git_logs_summary,
                            entries.size, failed, formatMs(slowest), formatMs(avg),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                item(key = "filters") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LogFilter.entries.forEach { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = { filter = f },
                                label = {
                                    Text(
                                        stringResource(
                                            when (f) {
                                                LogFilter.ALL -> R.string.git_logs_filter_all
                                                LogFilter.FAILED -> R.string.git_logs_filter_failed
                                                LogFilter.CONFLICT -> R.string.git_logs_filter_conflict
                                                LogFilter.SLOW -> R.string.git_logs_filter_slow
                                                LogFilter.NATIVE -> R.string.git_logs_filter_native
                                                LogFilter.JGIT -> R.string.git_logs_filter_jgit
                                            },
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
                if (visible.isEmpty()) {
                    item(key = "no-match") {
                        Text(
                            stringResource(R.string.git_logs_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                        )
                    }
                }
                itemsIndexed(visible, key = { i, e -> "${e.raw}#$i" }) { i, entry ->
                    val key = "${entry.raw}#$i"
                    LogEntryCard(
                        entry = entry,
                        maxMs = maxMs,
                        expanded = expandedKey == key,
                        onToggle = { expandedKey = if (expandedKey == key) null else key },
                        onCopy = {
                            copyText(entry.raw)
                            scope.launch { snackbarHostState.showSnackbar(entryCopiedLabel) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun statusColor(status: GitLog.Status): Color = when (status) {
    GitLog.Status.OK -> MaterialTheme.colorScheme.primary
    GitLog.Status.FAIL -> MaterialTheme.colorScheme.error
    GitLog.Status.CONFLICT -> ConflictAmber
}

@Composable
private fun LogEntryCard(
    entry: GitLog.Entry,
    maxMs: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    val color = statusColor(entry.status)
    val durationColor = when {
        entry.status != GitLog.Status.OK -> color
        entry.totalMs >= SLOW_MS -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .clickable(onClick = onToggle)
            .animateContentSize(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(
                        when (entry.status) {
                            GitLog.Status.OK -> R.string.git_logs_status_ok
                            GitLog.Status.FAIL -> R.string.git_logs_status_fail
                            GitLog.Status.CONFLICT -> R.string.git_logs_status_conflict
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(color.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Spacer(Modifier.size(10.dp))
                Text(
                    entry.op,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatMs(entry.totalMs),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = durationColor,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(shortTime(entry.time), entry.repo.substringAfterLast('/'), entry.trigger)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { (entry.totalMs.toFloat() / maxMs).coerceIn(0.02f, 1f) },
                color = color,
                trackColor = color.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
            )
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                DetailRow(stringResource(R.string.git_logs_f_total), formatMs(entry.totalMs))
                DetailRow(stringResource(R.string.git_logs_f_wait), formatMs(entry.waitMs))
                DetailRow(stringResource(R.string.git_logs_f_run), formatMs(entry.runMs))
                DetailRow(stringResource(R.string.git_logs_f_trigger), entry.trigger)
                DetailRow(stringResource(R.string.git_logs_f_branch), entry.branch.takeUnless { it == "-" }.orEmpty())
                DetailRow(stringResource(R.string.git_logs_f_repo), entry.repo)
                if (entry.error.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.git_logs_f_error),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    SelectionContainer {
                        Text(
                            entry.error,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onCopy) {
                        Icon(XIcons.ContentCopy, contentDescription = stringResource(R.string.action_copy))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp).size(width = 84.dp, height = 18.dp),
        )
        SelectionContainer(Modifier.weight(1f)) {
            Text(value, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** "2026-12-20 11:28:38.467" -> "12-20 11:28:38" */
private fun shortTime(t: String): String = if (t.length >= 19) t.substring(5, 19) else t
