package com.invictus.kodex.feature.zipapply

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.invictus.kodex.KodexApp
import com.invictus.kodex.R
import com.invictus.kodex.ai.AiRuntime
import com.invictus.kodex.ai.AiSwitch
import com.invictus.kodex.ai.Redactor
import com.invictus.kodex.ai.diff.DiffEngine
import com.invictus.kodex.ai.diff.DiffLine
import com.invictus.kodex.ai.diff.LineType
import com.invictus.kodex.ai.provider.AiEvent
import com.invictus.kodex.ai.provider.AiException
import com.invictus.kodex.ai.tasks.CommitMessageTask
import com.invictus.kodex.core.git.GitRemoteWork
import com.invictus.kodex.core.git.GitResult
import com.invictus.kodex.core.git.GitSession
import com.invictus.kodex.core.git.GitSessionRegistry
import com.invictus.kodex.core.git.GitTokenCredentialsProvider
import com.invictus.kodex.core.git.GitWorkOp
import com.invictus.kodex.core.git.model.GitStageState
import com.invictus.kodex.core.git.normalizeHost
import com.invictus.kodex.core.zipapply.ZipApplyEngine
import com.invictus.kodex.core.zipapply.ZipChange
import com.invictus.kodex.core.zipapply.ZipContents
import com.invictus.kodex.core.zipapply.ZipUndoStore
import com.invictus.kodex.github.notify.GitPushEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ZipStep { LOADING, REVIEW, APPLIED, COMMITTED, PUSHED, UNDONE }

/** [diff] is null for binary or very large files. */
data class ZipItem(
    val change: ZipChange,
    val diff: List<DiffLine>?,
    val added: Int,
    val removed: Int,
    val dirty: Boolean,
    val included: Boolean,
)

data class ZipUiState(
    val step: ZipStep = ZipStep.LOADING,
    val zipName: String = "",
    val projects: List<File> = emptyList(),
    val project: File? = null,
    val isRepo: Boolean = false,
    val items: List<ZipItem> = emptyList(),
    val unchanged: Int = 0,
    val message: String = "",
    val busy: Boolean = false,
    val generating: Boolean = false,
    val error: String? = null,
    val note: String? = null,
    /** Files already staged by hand: a commit takes them too. */
    val extraStaged: Int = 0,
    val canUndo: Boolean = false,
    /** Name of an earlier applied zip that can still be undone. */
    val previousApply: String? = null,
)

class ZipApplyViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as KodexApp).container
    private val undo = ZipUndoStore(File(app.filesDir, "zip-apply-undo"))
    private val _state = MutableStateFlow(ZipUiState())
    val state: StateFlow<ZipUiState> = _state.asStateFlow()

    private var contents: ZipContents? = null
    private var loadJob: Job? = null
    private var appliedPaths: List<String> = emptyList()

    private fun text(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    fun load(uri: Uri) {
        if (contents != null || loadJob != null) return
        loadJob = viewModelScope.launch {
            try {
                val zip = withContext(Dispatchers.IO) { readZip(uri) }
                val projects = container.projectRepository.recents.first().map { it.file }
                    .filter { it.isDirectory }
                contents = zip
                val guess = withContext(Dispatchers.IO) { ZipApplyEngine.guess(zip, projects) }
                val picked = guess?.let { projects[it.index] }
                    ?: container.projectRepository.latestRecent()?.takeIf { it.isDirectory }
                    ?: projects.firstOrNull()
                _state.update { it.copy(zipName = zip.name, projects = projects) }
                if (picked == null) {
                    _state.update { it.copy(step = ZipStep.REVIEW, error = text(R.string.zip_no_project)) }
                } else {
                    review(picked)
                }
            } catch (e: Exception) {
                _state.update { it.copy(step = ZipStep.REVIEW, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun readZip(uri: Uri): ZipContents {
        val resolver = getApplication<Application>().contentResolver
        val name = if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } else null
        val input = resolver.openInputStream(uri) ?: error(text(R.string.zip_cannot_read))
        return input.use { ZipApplyEngine.read(it, name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "changes.zip") }
    }

    fun selectProject(dir: File) {
        if (_state.value.busy || _state.value.step != ZipStep.REVIEW) return
        viewModelScope.launch { review(dir) }
    }

    private suspend fun review(dir: File) {
        val zip = contents ?: return
        _state.update { it.copy(step = ZipStep.LOADING, project = dir, error = null) }
        try {
            val isRepo = File(dir, ".git").isDirectory
            val dirtyPaths = if (isRepo) {
                when (val r = withSession(dir) { it.status() }) {
                    is GitResult.Ok -> r.value.changes.map { it.repoRelativePath }.toSet()
                    is GitResult.Err -> error(r.error.message)
                }
            } else emptySet()
            val (items, unchanged) = withContext(Dispatchers.IO) {
                val plan = ZipApplyEngine.plan(zip, dir, ZipApplyEngine.fit(zip, dir).first)
                plan.changes.map { item(it, dirtyPaths) } to plan.unchanged
            }
            val previous = withContext(Dispatchers.IO) { undo.info() }
            _state.update {
                it.copy(
                    step = ZipStep.REVIEW, isRepo = isRepo, items = items, unchanged = unchanged,
                    previousApply = previous?.zipName,
                )
            }
        } catch (e: Exception) {
            _state.update { it.copy(step = ZipStep.REVIEW, items = emptyList(), error = e.message) }
        }
    }

    private fun item(c: ZipChange, dirtyPaths: Set<String>): ZipItem {
        val dirty = c.paths.any { it in dirtyPaths }
        val oldText = textOf(c.old)
        val newText = textOf(c.new)
        val diff = if (oldText == null || newText == null) null else DiffEngine.diff(oldText, newText).flatMap { it.lines }
        return ZipItem(
            c, diff,
            added = diff?.count { it.type == LineType.ADD } ?: 0,
            removed = diff?.count { it.type == LineType.REMOVE } ?: 0,
            dirty = dirty,
            included = !dirty,
        )
    }

    /** "" for a missing side, null when the bytes are not reasonably-sized text. */
    private fun textOf(bytes: ByteArray?): String? = when {
        bytes == null -> ""
        bytes.size > MAX_DIFF_BYTES || bytes.take(8_000).contains(0.toByte()) -> null
        else -> String(bytes, Charsets.UTF_8)
    }

    fun toggle(path: String, on: Boolean) = _state.update { s ->
        s.copy(items = s.items.map { if (it.change.path == path) it.copy(included = on) else it })
    }

    fun applySelected() {
        val s = _state.value
        val dir = s.project ?: return
        val chosen = s.items.filter { it.included }.map { it.change }
        if (s.busy || chosen.isEmpty()) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val head = if (s.isRepo) head(dir) else ""
                withContext(Dispatchers.IO) { undo.apply(dir, s.zipName, head, chosen) }
                appliedPaths = chosen.flatMap { it.paths }
                val extra = if (s.isRepo) {
                    (withSession(dir) { it.status() } as? GitResult.Ok)?.value?.changes
                        ?.count { it.staged != GitStageState.NONE && it.repoRelativePath !in appliedPaths } ?: 0
                } else 0
                val fromZip = contents?.manifest?.commit
                _state.update {
                    it.copy(
                        step = ZipStep.APPLIED, busy = false, canUndo = true, previousApply = null,
                        message = fromZip.orEmpty(), extraStaged = extra,
                        note = if (s.isRepo) null else text(R.string.zip_not_a_repo),
                    )
                }
                if (fromZip == null && s.isRepo) generateMessage()
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    fun setMessage(value: String) = _state.update { it.copy(message = value) }

    /** Describes only the files that came from this zip; anything secret-looking stays out. */
    fun generateMessage() {
        if (_state.value.generating || !AiSwitch.enabled) return
        val items = _state.value.items.filter { it.included }
        _state.update { it.copy(generating = true) }
        viewModelScope.launch {
            try {
                val runtime = AiRuntime(getApplication())
                val globs = runtime.globs()
                val changes = withContext(Dispatchers.Default) {
                    buildString {
                        for (i in items) {
                            if (length > MAX_PROMPT) break
                            append(i.change.kind.name).append(' ').append(i.change.path)
                            i.change.toPath?.let { append(" -> ").append(it) }
                            append('\n')
                            if (Redactor.isExcluded(i.change.path, globs)) continue
                            i.diff?.filter { it.type != LineType.CONTEXT }?.take(MAX_PROMPT_LINES)?.forEach {
                                append(if (it.type == LineType.ADD) '+' else '-').append(it.text).append('\n')
                            }
                        }
                    }.take(MAX_PROMPT).let { Redactor.scrub(it) }
                }
                val (provider, model, key) = runtime.resolve()
                val out = StringBuilder()
                CommitMessageTask(provider, key, model).stream(changes, CommitMessageTask.Style.CONVENTIONAL).collect { ev ->
                    when (ev) {
                        is AiEvent.Delta -> out.append(ev.text)
                        AiEvent.Done -> Unit
                        is AiEvent.Error -> throw AiException(ev.error)
                    }
                }
                val result = out.toString().trim().removePrefix("```").removeSuffix("```").trim()
                // Never overwrite something typed while the model was answering.
                _state.update { it.copy(generating = false, message = it.message.ifBlank { result }) }
            } catch (e: Exception) {
                _state.update { it.copy(generating = false, error = text(R.string.zip_ai_failed, e.message.orEmpty())) }
            }
        }
    }

    fun undoApply() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { undo.info() } ?: error(text(R.string.zip_undo_gone))
                // Once committed, "undo" would only create surprise changes on top of the commit.
                if (info.head.isNotEmpty() && head(File(info.root)) != info.head) {
                    withContext(Dispatchers.IO) { undo.clear() }
                    error(text(R.string.zip_undo_committed))
                }
                val skipped = withContext(Dispatchers.IO) { undo.undo() }
                val note = if (skipped.isEmpty()) text(R.string.zip_undone)
                else text(R.string.zip_undone_skipped, skipped.joinToString())
                if (_state.value.step == ZipStep.APPLIED) {
                    _state.update { it.copy(step = ZipStep.UNDONE, busy = false, canUndo = false, note = note) }
                } else {
                    // An older apply was undone from the review screen: plan this zip again.
                    _state.update { it.copy(busy = false, note = note, previousApply = null) }
                    _state.value.project?.let { review(it) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, canUndo = false, previousApply = null, error = e.message) }
            }
        }
    }

    fun commitAndPush() {
        val s = _state.value
        val dir = s.project ?: return
        val message = s.message.trim()
        if (s.busy || message.isEmpty()) return
        _state.update { it.copy(busy = true, error = null, note = null) }
        viewModelScope.launch {
            val failure = runCatching { commit(dir, message) }.exceptionOrNull()
            if (failure != null) {
                _state.update { it.copy(busy = false, error = failure.message) }
            } else {
                _state.update { it.copy(step = ZipStep.COMMITTED, canUndo = false) }
                push(dir)
            }
        }
    }

    private suspend fun commit(dir: File, message: String) = withSession(dir) { session ->
        val status = when (val r = session.status()) {
            is GitResult.Ok -> r.value
            is GitResult.Err -> error(r.error.message)
        }
        // A commit now would conclude a merge or rebase with half-resolved state.
        val snapshot = (session.headSnapshot() as? GitResult.Ok)?.value
        if (snapshot?.mergeInProgress == true || snapshot?.rebaseInProgress == true) {
            error(text(R.string.zip_merge_in_progress))
        }
        // Only what git reports as changed: ignored files (local.properties and the like) are never staged.
        val changed = status.changes.map { it.repoRelativePath }.toSet()
        val stage = appliedPaths.filter { it in changed }
        if (stage.isEmpty()) error(text(R.string.zip_nothing_to_commit))
        (session.stagePaths(stage) as? GitResult.Err)?.let { error(it.error.message) }
        (session.commit(message, false) as? GitResult.Err)?.let { error(it.error.message) }
        withContext(Dispatchers.IO) { undo.clear() }
    }

    fun retryPush() {
        val dir = _state.value.project ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        push(dir)
    }

    /** Runs in [GitRemoteWork], so leaving this screen does not stop the push. */
    private fun push(dir: File) {
        GitRemoteWork.launch(R.string.git_work_push, dir) {
            withSession(dir) { session ->
                val snapshot = (session.headSnapshot() as? GitResult.Ok)?.value
                val remotes = (session.listRemotes() as? GitResult.Ok)?.value.orEmpty()
                val remote = snapshot?.trackingInfo?.remote
                    ?: remotes.firstOrNull { it.name == "origin" }?.name
                    ?: remotes.firstOrNull()?.name
                if (remote == null) {
                    pushFailed(text(R.string.zip_no_remote))
                    return@withSession
                }
                val host = session.remoteUrl(remote)?.let(::normalizeHost)
                val credential = host?.let { container.gitCredentialStore.get(it) }
                if (host != null && credential == null) {
                    pushFailed(text(R.string.zip_no_token))
                    return@withSession
                }
                val provider = credential?.let { GitTokenCredentialsProvider(it.username, it.token) }
                when (val r = session.push(remote, provider)) {
                    is GitResult.Ok -> {
                        GitPushEvents.emit(dir.path) // starts the build watch and its notification
                        GitRemoteWork.notifyDone(R.string.git_work_done_push, dir.name, ok = true)
                        _state.update { it.copy(step = ZipStep.PUSHED, busy = false, error = null) }
                    }
                    is GitResult.Err -> {
                        GitRemoteWork.notifyFailure(
                            GitWorkOp.PUSH, r.error, dir, remote,
                            snapshot?.trackingInfo?.branch ?: snapshot?.headName,
                        )
                        pushFailed(r.error.message)
                    }
                }
            }
        }
    }

    private fun pushFailed(reason: String) = _state.update { it.copy(busy = false, error = reason) }

    private suspend fun head(dir: File): String =
        withSession(dir) { (it.headSnapshot() as? GitResult.Ok)?.value?.headId.orEmpty() }

    private suspend fun <T> withSession(dir: File, block: suspend (GitSession) -> T): T {
        val session = GitSessionRegistry.acquire(dir, container.gitGlobalIdentityFile)
        try {
            return block(session)
        } finally {
            GitSessionRegistry.release(dir)
        }
    }

    private companion object {
        const val MAX_DIFF_BYTES = 512 * 1024
        const val MAX_PROMPT = 12_000
        const val MAX_PROMPT_LINES = 80
    }
}
