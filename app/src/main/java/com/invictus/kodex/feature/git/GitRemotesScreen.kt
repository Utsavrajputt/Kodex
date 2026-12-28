package com.invictus.kodex.feature.git

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.invictus.kodex.ui.icons.XIcons
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.invictus.kodex.R
import com.invictus.kodex.KodexApp
import com.invictus.kodex.core.git.GitCredential
import com.invictus.kodex.core.git.GitResult
import com.invictus.kodex.core.git.GitSessionRegistry
import com.invictus.kodex.core.git.model.GitErrorDetails
import com.invictus.kodex.core.git.model.GitRemoteInfo
import com.invictus.kodex.core.git.normalizeHost
import com.invictus.kodex.core.security.GitCredentialStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

// ============================== Remotes ======================================

class GitRemotesViewModel(
    private val projectPath: String,
    globalIdentityFile: File,
    private val credentialStore: com.invictus.kodex.core.security.GitCredentialStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val session = GitSessionRegistry.acquire(File(projectPath), globalIdentityFile, io)

    override fun onCleared() {
        GitSessionRegistry.release(File(projectPath))
    }

    data class UiState(
        val loading: Boolean = true,
        val remotes: List<GitRemoteInfo> = emptyList(),
        /** Parent repo of a fork (clone URL / "owner/repo"), found while the Add dialog is open; prefilled as `upstream`. */
        val forkUrl: String? = null,
        val forkLabel: String? = null,
        val editTarget: String? = null,      // null + showEditor -> add
        val showEditor: Boolean = false,
        val editorName: String = "",
        val editorUrl: String = "",
        val renameTarget: String? = null,
        val renameName: String = "",
        val deleteTarget: String? = null,
        val error: GitErrorDetails? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _messages = MutableStateFlow<String?>(null)
    val messages: StateFlow<String?> = _messages.asStateFlow()

    init { load() }
    fun messageHandled() { _messages.value = null }

    fun load() {
        viewModelScope.launch(io) {
            when (val r = session.listRemotes()) {
                is GitResult.Ok -> _ui.update { it.copy(loading = false, remotes = r.value) }
                is GitResult.Err -> _ui.update { it.copy(loading = false, error = r.error) }
            }
        }
    }

    fun openAdd() {
        _ui.update {
            it.copy(showEditor = true, editTarget = null, editorName = "", editorUrl = "", forkUrl = null, forkLabel = null)
        }
        detectFork()
    }

    private var forkChecked = false
    private var forkFound: Pair<String, String>? = null // clone URL to "owner/repo"

    /** If the main remote is a GitHub fork whose parent isn't linked yet, offer the parent as `upstream`. */
    private fun detectFork() {
        val remotes = _ui.value.remotes
        if (remotes.any { it.name == "upstream" }) return
        if (forkChecked) { forkFound?.let(::offerFork); return }
        val source = (remotes.firstOrNull { it.name == "origin" } ?: remotes.firstOrNull())?.url ?: return
        val repo = com.invictus.kodex.core.github.GitHubRepoApi.parseRepo(source) ?: return
        viewModelScope.launch(io) {
            runCatching {
                com.invictus.kodex.core.github.GitHubRepoApi.forkParentCloneUrl(
                    repo.first, repo.second, credentialStore.get("github.com")?.token,
                )
            }.onSuccess { url ->
                forkChecked = true // a failed lookup (offline, rate limit) is retried on the next Add
                val label = url?.let { u -> com.invictus.kodex.core.github.GitHubRepoApi.parseRepo(u)?.let { "${it.first}/${it.second}" } }
                if (url != null && label != null) {
                    forkFound = url to label
                    offerFork(url to label)
                }
            }
        }
    }

    private fun offerFork(fork: Pair<String, String>) {
        val alreadyLinked = _ui.value.remotes.any { r ->
            com.invictus.kodex.core.github.GitHubRepoApi.parseRepo(r.url)
                ?.let { "${it.first}/${it.second}".equals(fork.second, ignoreCase = true) } == true
        }
        if (alreadyLinked) return
        _ui.update { if (it.showEditor && it.editTarget == null) it.copy(forkUrl = fork.first, forkLabel = fork.second) else it }
    }

    fun openEdit(remote: GitRemoteInfo) = _ui.update {
        it.copy(showEditor = true, editTarget = remote.name, editorName = remote.name, editorUrl = remote.url)
    }

    fun onEditorName(v: String) = _ui.update { it.copy(editorName = v) }
    fun onEditorUrl(v: String) = _ui.update { it.copy(editorUrl = v) }
    fun dismissEditor() = _ui.update { it.copy(showEditor = false) }

    fun saveEditor() {
        val name = _ui.value.editorName.trim()
        val url = _ui.value.editorUrl.trim()
        if (name.isEmpty() || url.isEmpty()) return
        viewModelScope.launch(io) {
            val r = when (val target = _ui.value.editTarget) {
                null -> session.addRemote(name, url)
                else -> session.setRemoteUrl(target, url)
            }
            when (r) {
                is GitResult.Ok -> {
                    _ui.update { it.copy(showEditor = false) }
                    _messages.value = "Remote saved"
                    load()
                }
                is GitResult.Err -> _ui.update { it.copy(error = r.error) }
            }
        }
    }

    fun openRename(remote: GitRemoteInfo) =
        _ui.update { it.copy(renameTarget = remote.name, renameName = remote.name) }

    fun onRenameChange(v: String) = _ui.update { it.copy(renameName = v) }
    fun dismissRename() = _ui.update { it.copy(renameTarget = null) }

    fun rename() {
        val target = _ui.value.renameTarget ?: return
        val name = _ui.value.renameName.trim()
        if (name.isEmpty() || name == target) return
        viewModelScope.launch(io) {
            when (val r = session.renameRemote(target, name)) {
                is GitResult.Ok -> {
                    _ui.update { it.copy(renameTarget = null) }
                    _messages.value = "Remote renamed"
                    load()
                }
                is GitResult.Err -> _ui.update { it.copy(error = r.error) }
            }
        }
    }

    fun openDelete(name: String) = _ui.update { it.copy(deleteTarget = name) }
    fun dismissDelete() = _ui.update { it.copy(deleteTarget = null) }

    fun delete() {
        val target = _ui.value.deleteTarget ?: return
        viewModelScope.launch(io) {
            when (val r = session.removeRemote(target)) {
                is GitResult.Ok -> {
                    _ui.update { it.copy(deleteTarget = null) }
                    _messages.value = "Remote removed"
                    load()
                }
                is GitResult.Err -> _ui.update { it.copy(error = r.error) }
            }
        }
    }

    fun dismissError() = _ui.update { it.copy(error = null) }

    companion object {
        fun factory(projectPath: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KodexApp
                GitRemotesViewModel(projectPath, app.container.gitGlobalIdentityFile, app.container.gitCredentialStore)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitRemotesScreen(
    projectPath: String,
    onBack: () -> Unit,
    onOpenCredentials: () -> Unit,
) {
    val vm: GitRemotesViewModel = viewModel(
        key = "remotes:$projectPath",
        factory = GitRemotesViewModel.factory(projectPath),
    )
    val ui by vm.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMsg = stringResource(R.string.git_remote_url_copied)
    val defaultName = (ui.remotes.firstOrNull { it.name == "origin" } ?: ui.remotes.firstOrNull())?.name

    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> msg?.let { snackbar.showSnackbar(it); vm.messageHandled() } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.git_remotes_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = onOpenCredentials,
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(XIcons.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.git_remote_manage_tokens))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { vm.openAdd() },
                        modifier = Modifier.height(40.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(XIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.git_remote_add))
                    }
                    Spacer(Modifier.width(12.dp))
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(ui.remotes, key = { it.name }) { r ->
                RemoteCard(
                    remote = r,
                    isDefault = r.name == defaultName,
                    onEdit = { vm.openEdit(r) },
                    onRename = { vm.openRename(r) },
                    onDelete = { vm.openDelete(r.name) },
                    onCopied = { scope.launch { snackbar.showSnackbar(copiedMsg) } },
                )
            }
            if (!ui.loading && ui.remotes.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                XIcons.Cloud,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            stringResource(R.string.git_remotes_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (ui.showEditor) {
        val used = ui.remotes.map { it.name }.toSet()
        GitRemoteEditorDialog(
            title = stringResource(
                if (ui.editTarget == null) R.string.git_remote_add else R.string.git_remote_edit,
            ),
            isAdd = ui.editTarget == null,
            initialName = ui.editorName,
            initialUrl = ui.editorUrl,
            nameHint = stringResource(R.string.git_remote_name_hint),
            urlHint = stringResource(R.string.git_remote_url_hint),
            suggestions = listOf("upstream", "origin", "backup", "mirror").filter { it !in used },
            forkUrl = ui.forkUrl,
            forkLabel = ui.forkLabel,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { name, url ->
                vm.onEditorName(name)
                vm.onEditorUrl(url)
                vm.saveEditor()
            },
            onDismiss = vm::dismissEditor,
        )
    }
    ui.renameTarget?.let { target ->
        GitFieldsDialog(
            title = stringResource(R.string.git_remote_rename),
            fields = listOf(stringResource(R.string.git_remote_name_hint) to ui.renameName),
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { v, _ -> vm.onRenameChange(v[0]); vm.rename() },
            onDismiss = vm::dismissRename,
        )
    }
    ui.deleteTarget?.let { target ->
        GitConfirmDialog(
            title = stringResource(R.string.git_remote_delete),
            glyph = com.invictus.kodex.ui.icons.XIcons.Delete,
            text = stringResource(R.string.git_remote_delete_confirm, target),
            confirmLabel = stringResource(R.string.git_remote_delete),
            danger = true,
            onConfirm = vm::delete,
            onDismiss = vm::dismissDelete,
        )
    }
    ui.error?.let { GitErrorDialog(details = it, onDismiss = vm::dismissError) }
}

@Composable
private fun RemoteCard(
    remote: GitRemoteInfo,
    isDefault: Boolean,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCopied: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val isGitHub = remember(remote.url) { remote.url.contains("github.com", ignoreCase = true) }
    val cs = MaterialTheme.colorScheme

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isGitHub) XIcons.GitHub else XIcons.Cloud,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = cs.onSurface,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            remote.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isDefault) {
                            Spacer(Modifier.width(8.dp))
                            Surface(shape = CircleShape, color = cs.primaryContainer) {
                                Text(
                                    stringResource(R.string.git_remote_default),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onPrimaryContainer,
                                )
                            }
                        }
                    }
                    Text(
                        remote.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                        Icon(XIcons.MoreVert, contentDescription = null, tint = cs.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.git_remote_copy_url)) },
                            leadingIcon = { Icon(XIcons.ContentCopy, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                clipboard.setText(AnnotatedString(remote.url))
                                onCopied()
                            },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteAction(XIcons.Edit, stringResource(R.string.git_remote_edit), onEdit)
                RemoteAction(XIcons.ContentCopy, stringResource(R.string.git_remote_rename), onRename)
                RemoteAction(
                    XIcons.Delete,
                    stringResource(R.string.git_remote_delete),
                    onDelete,
                    danger = true,
                )
            }
        }
    }
}

@Composable
private fun RowScope.RemoteAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.weight(1f).height(36.dp),
        contentPadding = PaddingValues(horizontal = 8.dp),
        colors = if (danger) {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = cs.errorContainer.copy(alpha = 0.45f),
                contentColor = cs.error,
            )
        } else {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = cs.surfaceContainerHighest,
                contentColor = cs.onSurface,
            )
        },
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

// ========================= Credentials manager ================================

data class CredentialEntry(
    val host: String,
    val username: String,
    val linkedRemotes: List<String>,   // repo remotes whose URL host matches
)

class GitCredentialsViewModel(
    private val projectPath: String,
    private val credentialStore: GitCredentialStore,
    globalIdentityFile: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val session = GitSessionRegistry.acquire(File(projectPath), globalIdentityFile, io)

    override fun onCleared() {
        GitSessionRegistry.release(File(projectPath))
    }

    data class UiState(
        val entries: List<CredentialEntry> = emptyList(),
        val showEditor: Boolean = false,
        val editHost: String? = null,     // null -> add
        val editorHost: String = "",
        val editorUser: String = "",
        val editorToken: String = "",
        val deleteTarget: String? = null,
        val error: GitErrorDetails? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _messages = MutableStateFlow<String?>(null)
    val messages: StateFlow<String?> = _messages.asStateFlow()

    init { load() }
    fun messageHandled() { _messages.value = null }

    fun load() {
        viewModelScope.launch(io) {
            val remotes = (session.listRemotes() as? GitResult.Ok)?.value.orEmpty()
            val entries = credentialStore.hosts().map { host ->
                val cred = credentialStore.get(host)
                CredentialEntry(
                    host = host,
                    username = cred?.username.orEmpty(),
                    linkedRemotes = remotes
                        .filter { runCatching { normalizeHost(it.url) }.getOrDefault("") == host }
                        .map { it.name },
                )
            }
            _ui.update { it.copy(entries = entries) }
        }
    }

    fun openAdd() = _ui.update {
        it.copy(
            showEditor = true, editHost = null, editorHost = "",
            editorUser = "x-access-token", editorToken = "",
        )
    }

    fun openEdit(entry: CredentialEntry) = _ui.update {
        it.copy(
            showEditor = true, editHost = entry.host, editorHost = entry.host,
            editorUser = entry.username, editorToken = "",
        )
    }

    fun onHost(v: String) = _ui.update { it.copy(editorHost = v) }
    fun onUser(v: String) = _ui.update { it.copy(editorUser = v) }
    fun onToken(v: String) = _ui.update { it.copy(editorToken = v) }
    fun dismissEditor() = _ui.update { it.copy(showEditor = false) }

    fun save() {
        val host = (_ui.value.editHost ?: _ui.value.editorHost).trim().lowercase()
        val token = _ui.value.editorToken
        if (host.isEmpty() || token.isBlank()) return
        credentialStore.put(
            GitCredential(
                host = host,
                username = _ui.value.editorUser.ifBlank { "x-access-token" },
                token = token,
            ),
        )
        _ui.update { it.copy(showEditor = false, editHost = null) }
        _messages.value = "Token saved for $host"
        load()
    }

    fun openDelete(host: String) = _ui.update { it.copy(deleteTarget = host) }
    fun dismissDelete() = _ui.update { it.copy(deleteTarget = null) }

    fun delete() {
        val target = _ui.value.deleteTarget ?: return
        credentialStore.remove(target)
        _ui.update { it.copy(deleteTarget = null) }
        _messages.value = "Token removed for $target"
        load()
    }

    fun dismissError() = _ui.update { it.copy(error = null) }

    companion object {
        fun factory(projectPath: String) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KodexApp
                GitCredentialsViewModel(
                    projectPath = projectPath,
                    credentialStore = app.container.gitCredentialStore,
                    globalIdentityFile = app.container.gitGlobalIdentityFile,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitCredentialsScreen(projectPath: String, onBack: () -> Unit) {
    val vm: GitCredentialsViewModel = viewModel(
        key = "creds:$projectPath",
        factory = GitCredentialsViewModel.factory(projectPath),
    )
    val ui by vm.ui.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg -> msg?.let { snackbar.showSnackbar(it); vm.messageHandled() } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.git_credentials_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(XIcons.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    TextButton(onClick = { vm.openAdd() }) {
                        Text(stringResource(R.string.git_cred_add))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(ui.entries, key = { it.host }) { e ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(e.host, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (e.linkedRemotes.isEmpty()) {
                                e.username
                            } else {
                                "${e.username} · ${e.linkedRemotes.joinToString()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            TextButton(onClick = { vm.openEdit(e) }) {
                                Text(stringResource(R.string.git_cred_edit))
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { vm.openDelete(e.host) }) {
                                Text(
                                    stringResource(R.string.git_cred_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
            if (ui.entries.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.git_credentials_empty),
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (ui.showEditor) {
        GitFieldsDialog(
            title = stringResource(
                if (ui.editHost == null) R.string.git_cred_add else R.string.git_cred_edit,
            ),
            fields = listOf(
                stringResource(R.string.git_cred_host_hint) to ui.editorHost,
                stringResource(R.string.git_cred_user_hint) to ui.editorUser,
                stringResource(R.string.git_cred_token_hint) to ui.editorToken,
            ),
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { v, _ ->
                vm.onHost(v[0])
                vm.onUser(v[1])
                vm.onToken(v[2])
                vm.save()
            },
            onDismiss = vm::dismissEditor,
        )
    }
    ui.deleteTarget?.let { target ->
        GitConfirmDialog(
            title = stringResource(R.string.git_cred_delete),
            glyph = com.invictus.kodex.ui.icons.XIcons.Delete,
            text = stringResource(R.string.git_cred_delete_confirm, target),
            confirmLabel = stringResource(R.string.git_cred_delete),
            danger = true,
            onConfirm = vm::delete,
            onDismiss = vm::dismissDelete,
        )
    }
    ui.error?.let { GitErrorDialog(details = it, onDismiss = vm::dismissError) }
}
