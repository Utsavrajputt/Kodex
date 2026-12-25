package com.invictus.kodex.feature.zipapply

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.invictus.kodex.KodexApp
import com.invictus.kodex.R
import com.invictus.kodex.ai.diff.DiffEngine
import com.invictus.kodex.ai.diff.DiffLine
import com.invictus.kodex.ai.diff.LineType
import com.invictus.kodex.core.git.GitResult
import com.invictus.kodex.core.git.model.GitWorkingState
import com.invictus.kodex.core.zipapply.ZipApplyEngine
import com.invictus.kodex.core.zipapply.ZipChange
import com.invictus.kodex.core.zipapply.ZipContents
import com.invictus.kodex.core.zipapply.ZipPrefs
import com.invictus.kodex.core.zipapply.ZipProjectMode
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

enum class ZipStep { LOADING, PICK, REVIEW, APPLIED, UNDONE }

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
    val busy: Boolean = false,
    val error: String? = null,
    val note: String? = null,
    /** Set while the last apply can still be undone from this sheet. */
    val canUndo: Boolean = false,
    /** Name of an earlier applied zip that can still be undone. */
    val previousApply: String? = null,
    val leaveForGit: Boolean = false,
)

class ZipApplyViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as KodexApp).container
    private val undo = ZipUndo.store(app)
    private val instant = ZipPrefs.instant
    private val _state = MutableStateFlow(ZipUiState())
    val state: StateFlow<ZipUiState> = _state.asStateFlow()

    private var contents: ZipContents? = null
    private var loadJob: Job? = null
    private var source: Uri? = null

    private fun text(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    fun load(uri: Uri) {
        if (contents != null || loadJob != null) return
        source = uri
        loadJob = viewModelScope.launch {
            val projects = runCatching {
                container.projectRepository.recents.first().map { it.file }.filter { it.isDirectory }
            }.getOrDefault(emptyList())
            try {
                val zip = withContext(Dispatchers.IO) { readZip(uri) }
                contents = zip
                _state.update { it.copy(zipName = zip.name, projects = projects) }
                val target = withContext(Dispatchers.IO) { ZipApplyEngine.guess(zip, projects) }
                val manifest = zip.manifest
                val matched = (target?.score ?: 0.0) >= MATCH_SCORE ||
                    manifest.delete.isNotEmpty() || manifest.rename.isNotEmpty()
                val guess = target?.let { projects[it.index] }
                val latest = container.projectRepository.latestRecent()?.takeIf { it.isDirectory }
                // Instant mode never writes a zip that does not look like it belongs to a project.
                val picked = if (!instant) guess ?: latest ?: projects.firstOrNull() else if (!matched) null
                else when (ZipPrefs.projectMode) {
                    ZipProjectMode.AUTO -> guess
                    ZipProjectMode.LAST -> latest
                    ZipProjectMode.ASK -> null
                }
                when {
                    picked != null -> open(picked)
                    projects.isEmpty() ->
                        _state.update { it.copy(step = ZipStep.REVIEW, error = text(R.string.zip_no_project)) }
                    else -> _state.update { it.copy(step = ZipStep.PICK) }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(step = ZipStep.REVIEW, projects = projects, error = e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private suspend fun open(dir: File) {
        review(dir)
        if (instant && _state.value.error == null) applySelected()
    }

    private fun readZip(uri: Uri): ZipContents {
        val resolver = getApplication<Application>().contentResolver
        val name = if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } else null
        val shown = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "changes.zip"
        if (name != null && !name.endsWith(".zip", true) && !name.endsWith(".kodex", true)) {
            error(text(R.string.zip_wrong_type))
        }
        val input = resolver.openInputStream(uri) ?: error(text(R.string.zip_cannot_read))
        return input.use { ZipApplyEngine.read(it, shown) }
    }

    fun toggleAll(on: Boolean) = _state.update { s -> s.copy(items = s.items.map { it.copy(included = on) }) }

    fun selectProject(dir: File) {
        val step = _state.value.step
        if (_state.value.busy || (step != ZipStep.REVIEW && step != ZipStep.PICK)) return
        viewModelScope.launch { open(dir) }
    }

    private suspend fun review(dir: File) {
        val zip = contents ?: return
        _state.update { it.copy(step = ZipStep.LOADING, project = dir, error = null) }
        try {
            val isRepo = File(dir, ".git").isDirectory
            // Instant mode replaces whatever is there, so it needs no status and no diffs.
            val dirtyPaths = if (isRepo && !instant) {
                when (val r = ZipUndo.withSession(getApplication(), dir) { it.status() }) {
                    is GitResult.Ok -> r.value.changes.map { it.repoRelativePath }.toSet()
                    is GitResult.Err -> error(r.error.message)
                }
            } else emptySet()
            val (items, unchanged) = withContext(Dispatchers.IO) {
                val plan = ZipApplyEngine.plan(zip, dir, ZipApplyEngine.fit(zip, dir).first)
                plan.changes.map {
                    if (instant) ZipItem(it, null, 0, 0, dirty = false, included = true) else item(it, dirtyPaths)
                } to plan.unchanged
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
            included = true,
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
                val head = if (s.isRepo) ZipUndo.head(getApplication(), dir) else ""
                withContext(Dispatchers.IO) { undo.apply(dir, s.zipName, head, chosen) }
                val notes = mutableListOf(text(R.string.zip_applied, chosen.size))
                if (s.isRepo && ZipPrefs.autoStage) notes += stage(dir, chosen.flatMap { it.paths })
                if (ZipPrefs.deleteAfter) notes += deleteSource()
                _state.update {
                    it.copy(
                        step = ZipStep.APPLIED, busy = false, previousApply = null, canUndo = true,
                        note = notes.joinToString("\n"),
                    )
                }
                if (s.isRepo && ZipPrefs.openGit) openGit()
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    /** Stages exactly the applied files; ignored ones and conflicts stay out. Returns the line to show. */
    private suspend fun stage(dir: File, paths: List<String>): String = try {
        ZipUndo.withSession(getApplication(), dir) { session ->
            val status = when (val r = session.status()) {
                is GitResult.Ok -> r.value
                is GitResult.Err -> error(r.error.message)
            }
            val wanted = paths.toHashSet()
            val changed = status.changes.filter {
                it.repoRelativePath in wanted &&
                    it.unstaged != GitWorkingState.NONE && it.unstaged != GitWorkingState.CONFLICT
            }.map { it.repoRelativePath }
            if (changed.isNotEmpty()) {
                val r = session.stagePaths(changed) { _, _ -> }
                if (r is GitResult.Err) error(r.error.message)
            }
            text(R.string.zip_staged, changed.size)
        }
    } catch (e: Exception) {
        text(R.string.zip_stage_failed, e.message.orEmpty())
    }

    /** Best effort: many apps share a read-only copy that cannot be deleted. */
    private suspend fun deleteSource(): String = withContext(Dispatchers.IO) {
        val uri = source ?: return@withContext text(R.string.zip_delete_failed)
        val resolver = getApplication<Application>().contentResolver
        val deleted = runCatching {
            if (uri.scheme == ContentResolver.SCHEME_FILE) File(uri.path!!).delete()
            else if (DocumentsContract.isDocumentUri(getApplication(), uri)) DocumentsContract.deleteDocument(resolver, uri)
            else resolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
        text(if (deleted) R.string.zip_deleted else R.string.zip_delete_failed)
    }

    /** Hands over to the Git screen; the activity starts MainActivity and closes. */
    fun openGit() {
        val s = _state.value
        val dir = s.project ?: return
        if (s.busy || !s.isRepo) return
        ZipHandoff.openGit.value = dir.path
        _state.update { it.copy(leaveForGit = true) }
    }

    fun undoApply() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val note = ZipUndo.undoLast(getApplication())
                if (_state.value.step == ZipStep.APPLIED) {
                    _state.update { it.copy(step = ZipStep.UNDONE, busy = false, canUndo = false, note = note) }
                } else {
                    // An older apply was undone from the review screen: plan this zip again.
                    _state.update { it.copy(busy = false, note = note, previousApply = null) }
                    _state.value.project?.let { review(it) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, previousApply = null, canUndo = false, error = e.message) }
            }
        }
    }

    private companion object {
        const val MAX_DIFF_BYTES = 512 * 1024
        const val MATCH_SCORE = 0.5
    }
}
