package com.invictus.kodex.github.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.invictus.kodex.R
import com.invictus.kodex.KodexApp
import com.invictus.kodex.core.github.GitHubProfileRepository
import com.invictus.kodex.github.api.GhRepoRef
import com.invictus.kodex.github.api.GhRun
import com.invictus.kodex.github.api.GitHubError
import com.invictus.kodex.github.auth.GitHubTokenProvider
import com.invictus.kodex.github.data.GitHubProjectResolver
import com.invictus.kodex.github.data.GitHubRepository
import com.invictus.kodex.github.data.GitHubResolution
import com.invictus.kodex.github.data.RunStatusFilter
import com.invictus.kodex.github.notify.ArmBuildWatch
import com.invictus.kodex.github.notify.RunCompletionWatch
import com.invictus.kodex.github.prefs.GitHubPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** State holder for the per-project GitHub Manager (plan section 3 / 6). */
class GitHubManagerViewModel(
    val projectPath: String,
    private val resolver: GitHubProjectResolver,
    private val repoFactory: (GhRepoRef) -> GitHubRepository,
    private val prefs: GitHubPrefs,
    private val tokens: GitHubTokenProvider,
    private val profiles: GitHubProfileRepository,
    private val appContext: Context,
    /** The "all runs" screen: only runs + workflows, none of the APK / artifact / profile loading. */
    private val lite: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(GitHubManagerState())
    val state: StateFlow<GitHubManagerState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<GhEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<GhEvent> = _events.asSharedFlow()

    private var repository: GitHubRepository? = null

    /** M16: Run Workflow, APK, artifacts, deployments, cleanup. */
    val tools = GitHubToolsController(
        scope = viewModelScope,
        appContext = appContext.applicationContext,
        projectPath = projectPath,
        prefs = prefs,
        repoProvider = { repository },
        repoRefProvider = { _state.value.repo },
        workflowsProvider = { _state.value.workflows },
        emit = { _events.tryEmit(it) },
        onError = { applyBanner(it) },
        onRunsChanged = { loadRuns(reset = true) },
    )

    private var runsJob: Job? = null
    private var page = 1
    private var resumed = false

    init {
        if (!lite) ArmBuildWatch.schedule(appContext)
        viewModelScope.launch {
            prefs.sectionExpanded(projectPath, SECTION_RUNS).collect { v -> _state.update { it.copy(runsExpanded = v) } }
        }
        load()
    }

    /** Re-detect on every return to the screen (Remotes / Settings may have changed the answer). */
    fun onResume() {
        if (!lite) tools.onResume()
        startLive()
        if (!resumed) { resumed = true; return }
        if (_state.value.gate != GitHubGate.Resolving) load()
        // Coming back (e.g. from a notification): pull the newest runs right now instead of waiting for the next poll.
        if (_state.value.gate == GitHubGate.Ready && repository != null) loadRuns(reset = true)
    }

    /** The screen left the foreground: stop polling GitHub (the completion watcher keeps running on its own). */
    fun onPause() = stopLive()

    fun load() {
        viewModelScope.launch {
            val resolution = resolver.resolve(projectPath)
            when (resolution) {
                GitHubResolution.NotGit -> setGate(GitHubGate.NotGit)
                GitHubResolution.NoGitHubRemote -> setGate(GitHubGate.NoGitHubRemote)
                GitHubResolution.NoToken -> setGate(GitHubGate.NoToken)
                is GitHubResolution.Ready -> {
                    val changed = _state.value.repo?.fullName != resolution.repo.fullName
                    // Returning from Remotes/Settings with nothing changed: keep what is on screen.
                    if (!changed && repository != null && _state.value.gate == GitHubGate.Ready) return@launch
                    if (changed || repository == null) repository = repoFactory(resolution.repo)
                    // Filters live only on the "all runs" screen and are not remembered between visits.
                    val filters = if (changed || _state.value.gate != GitHubGate.Ready) GitHubPrefs.RunFilters()
                    else _state.value.filters
                    _state.update {
                        it.copy(
                            gate = GitHubGate.Ready,
                            repo = if (changed) resolution.repo else it.repo ?: resolution.repo,
                            filters = filters,
                            banner = null,
                        )
                    }
                    if (!lite) loadProfile()
                    loadOverview()
                    loadRuns(reset = true)
                    if (!lite) tools.onRepoReady(changed)
                }
            }
        }
    }

    private fun setGate(gate: GitHubGate) {
        repository = null
        tools.onGateLost()
        _state.update { GitHubManagerState(gate = gate, runsExpanded = it.runsExpanded) }
    }

    private fun loadProfile() {
        val cached = profiles.cached(GitHubTokenProvider.HOST)
        _state.update { it.copy(login = cached?.login, avatarUrl = cached?.avatarUrl) }
        if (cached == null || profiles.isStale(cached)) {
            val token = tokens.token() ?: return
            viewModelScope.launch {
                profiles.fetch(GitHubTokenProvider.HOST, token)?.let { p ->
                    _state.update { it.copy(login = p.login, avatarUrl = p.avatarUrl) }
                }
            }
        }
    }

    private fun loadOverview() {
        val repo = repository ?: return
        viewModelScope.launch {
            try {
                val info = repo.repoInfo()
                val wf = repo.workflows()
                _state.update { it.copy(repo = info, workflows = wf, rateLimit = repo.rateLimit) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
            }
        }
    }

    /** Pull-to-refresh. */
    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        loadOverview()
        loadRuns(reset = true)
        if (!lite) tools.refresh()
    }

    fun loadMore() {
        val s = _state.value
        if (s.hasMore && !s.loadingMore && !s.runsLoading) loadRuns(reset = false)
    }

    fun retryRuns() = loadRuns(reset = true)

    private fun loadRuns(reset: Boolean) {
        val repo = repository ?: return
        runsJob?.cancel()
        if (reset) page = 1
        val filters = _state.value.filters
        _state.update {
            if (reset) it.copy(runsLoading = it.runs.isEmpty(), runsError = null)
            else it.copy(loadingMore = true)
        }
        runsJob = viewModelScope.launch {
            try {
                val result = repo.runs(page, filters.status, filters.workflowId)
                page = result.page + 1
                // Announce the moment any queued / running build finishes (also when the app is in the background).
                _state.value.repo?.let { ref -> result.items.filter { it.isActive }.forEach { RunCompletionWatch.watch(appContext, ref, it, projectPath) } }
                _state.update {
                    it.copy(
                        runs = if (reset) result.items else (it.runs + result.items).distinctBy { r -> r.id },
                        hasMore = result.hasMore,
                        runsLoading = false, loadingMore = false, refreshing = false, runsError = null,
                        rateLimit = repo.rateLimit,
                        banner = if (it.banner is GhBanner.Offline) null else it.banner,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
                _state.update {
                    it.copy(
                        runsLoading = false, loadingMore = false, refreshing = false,
                        runsError = if (e is GitHubError.Offline && it.runs.isNotEmpty()) null else describe(e),
                    )
                }
            }
        }
    }

    // ---- live build (progress card) ---------------------------------------------

    private var liveJob: Job? = null

    private fun startLive() {
        if (lite || liveJob?.isActive == true) return
        liveJob = viewModelScope.launch { liveLoop() }
    }

    private fun stopLive() {
        liveJob?.cancel()
        liveJob = null
    }

    /**
     * While the screen is visible: follow the newest queued / running run (status + steps every few seconds)
     * and, when nothing is running, look for a new run now and then so a build started elsewhere shows up.
     */
    private suspend fun liveLoop() {
        var idleChecked = false
        while (true) {
            val repo = repository
            val s = _state.value
            if (repo == null || s.gate != GitHubGate.Ready || s.runsLoading) { delay(LIVE_WAIT_MS); continue }
            val active = s.runs.firstOrNull { it.isActive }
            try {
                if (active != null) {
                    val latest = repo.run(active.id)
                    if (latest.isCompleted) {
                        _state.update { st -> st.copy(live = null, settling = !tools.showsBuildOf(latest.id), runs = st.runs.map { r -> if (r.id == latest.id) latest else r }) }
                        try {
                            delay(AFTER_DONE_MS) // artifacts show up a moment after the run completes
                            loadRuns(reset = true)
                            tools.loadArtifactsAndApk()
                            tools.awaitArtifactsLoad() // APK card re-appears together with the fresh artifacts, no gap
                        } finally {
                            _state.update { it.copy(settling = false) }
                        }
                    } else {
                        val progress = RunProgress.of(repo.jobs(active.id))
                        _state.update { st ->
                            st.copy(live = LiveBuild(latest, progress), runs = st.runs.map { r -> if (r.id == latest.id) latest else r })
                        }
                        // The APK is uploaded before the run is marked finished: show it as soon as it is there.
                        tools.showUploadedBuild(active.id)
                        delay(LIVE_ACTIVE_MS)
                    }
                } else {
                    if (s.live != null) _state.update { it.copy(live = null) }
                    // First pass after the screen opens checks straight away; later passes wait.
                    if (idleChecked) delay(LIVE_IDLE_MS)
                    idleChecked = true
                    val page = repo.runs(1, RunStatusFilter.All, null)
                    val newest = page.items.firstOrNull()?.id
                    if (page.items.any { it.isActive } || newest != _state.value.runs.firstOrNull()?.id) loadRuns(reset = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
                delay(LIVE_IDLE_MS)
            }
        }
    }

    fun setStatusFilter(status: RunStatusFilter) = updateFilters(_state.value.filters.copy(status = status))

    fun setWorkflowFilter(workflowId: Long?) = updateFilters(_state.value.filters.copy(workflowId = workflowId))

    private fun updateFilters(f: GitHubPrefs.RunFilters) {
        if (f == _state.value.filters) return
        _state.update { it.copy(filters = f, runs = emptyList(), hasMore = false) }
        loadRuns(reset = true)
    }

    fun setRunsExpanded(expanded: Boolean) {
        viewModelScope.launch { prefs.setSectionExpanded(projectPath, SECTION_RUNS, expanded) }
    }

    // ---- run actions (plan 6.4) -------------------------------------------------

    fun cancelRun(run: GhRun) = action(run, success = R.string.gh_cancel_requested) {
        if (!run.canCancel) return@action
        it.cancel(run.id)
    }

    fun rerun(run: GhRun, failedOnly: Boolean) = action(run, success = R.string.gh_rerun_started) {
        if (!run.canRerun) return@action
        if (failedOnly) it.rerunFailed(run.id) else it.rerunAll(run.id)
    }

    /** Optimistic: the row disappears at once and comes back (same position) if GitHub refuses. */
    fun deleteRun(run: GhRun) {
        val repo = repository ?: return
        if (!run.canDelete) return
        val index = _state.value.runs.indexOfFirst { it.id == run.id }.takeIf { it >= 0 } ?: return
        _state.update { it.copy(runs = it.runs.filterNot { r -> r.id == run.id }) }
        viewModelScope.launch {
            try {
                repo.delete(run.id)
                _events.tryEmit(GhEvent.Snack(GhText.Res(R.string.gh_run_deleted, listOf(run.runNumber))))
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                _state.update {
                    val list = it.runs.toMutableList()
                    list.add(index.coerceAtMost(list.size), run)
                    it.copy(runs = list)
                }
                applyBanner(e)
                _events.tryEmit(GhEvent.Snack(describe(e)))
            }
        }
    }

    private fun action(run: GhRun, success: Int, block: suspend (GitHubRepository) -> Unit) {
        val repo = repository ?: return
        if (run.id in _state.value.busyRunIds) return
        _state.update { it.copy(busyRunIds = it.busyRunIds + run.id) }
        viewModelScope.launch {
            try {
                block(repo)
                _events.tryEmit(GhEvent.Snack(GhText.Res(success)))
                delay(REFRESH_AFTER_MS) // the API needs a moment to reflect the new state
                loadRuns(reset = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
                _events.tryEmit(GhEvent.Snack(describe(e)))
            } finally {
                _state.update { it.copy(busyRunIds = it.busyRunIds - run.id) }
            }
        }
    }

    /** Long-press on a failed run: copy only the failure excerpt (plan 6.4). */
    fun copyError(run: GhRun) {
        val repo = repository ?: return
        if (run.id in _state.value.busyRunIds) return
        _state.update { it.copy(busyRunIds = it.busyRunIds + run.id) }
        viewModelScope.launch {
            var file: File? = null
            try {
                val log = repo.loadRunLog(run, _state.value.workflowName(run))
                file = log.file
                _events.tryEmit(GhEvent.Copy(COPY_LABEL, log.excerpt, GhText.Res(R.string.gh_error_copied)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
                _events.tryEmit(GhEvent.Snack(describe(e)))
            } finally {
                file?.delete()
                _state.update { it.copy(busyRunIds = it.busyRunIds - run.id) }
            }
        }
    }

    /** "Copy log" in the run menu: every job's log (failed jobs first), the end kept when it is too long for the clipboard. */
    fun copyLog(run: GhRun) {
        val repo = repository ?: return
        if (run.id in _state.value.busyRunIds) return
        _state.update { it.copy(busyRunIds = it.busyRunIds + run.id) }
        viewModelScope.launch {
            try {
                val text = com.invictus.kodex.github.notify.CopyRunLogActivity.fullRunLog(repo, run, COPY_LOG_CHARS)
                if (text.isBlank()) {
                    _events.tryEmit(GhEvent.Snack(GhText.Res(R.string.gh_copy_nothing)))
                } else {
                    _events.tryEmit(GhEvent.Copy(COPY_LOG_LABEL, text, GhText.Res(R.string.gh_copy_log_done)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubError) {
                applyBanner(e)
                _events.tryEmit(GhEvent.Snack(describe(e)))
            } finally {
                _state.update { it.copy(busyRunIds = it.busyRunIds - run.id) }
            }
        }
    }

    private fun applyBanner(e: GitHubError) {
        val banner = when (e) {
            is GitHubError.Unauthorized -> GhBanner.TokenInvalid
            is GitHubError.Offline -> GhBanner.Offline
            is GitHubError.RateLimited -> GhBanner.RateLimited(e.resetEpochSec)
            is GitHubError.MissingPermission -> GhBanner.MissingPermission(e.message.orEmpty())
            else -> return
        }
        _state.update { it.copy(banner = banner, rateLimit = repository?.rateLimit ?: it.rateLimit) }
    }

    override fun onCleared() {
        stopLive()
        runsJob?.cancel()
        tools.onCleared()
    }

    companion object {
        private const val SECTION_RUNS = "runs"
        private const val REFRESH_AFTER_MS = 1_500L
        private const val LIVE_ACTIVE_MS = 4_000L
        private const val LIVE_IDLE_MS = 20_000L
        private const val LIVE_WAIT_MS = 2_000L
        private const val AFTER_DONE_MS = 2_500L
        const val COPY_LABEL = "GitHub run error"
        const val COPY_LOG_LABEL = "GitHub run log"
        /** Small enough for the system clipboard (a bigger clip can be refused); the END of each job is kept. */
        const val COPY_LOG_CHARS = 150_000

        fun factory(projectPath: String, lite: Boolean = false) = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KodexApp
                val c = app.container
                GitHubManagerViewModel(
                    projectPath = projectPath,
                    resolver = c.gitHubProjectResolver,
                    repoFactory = c::gitHubRepository,
                    prefs = c.gitHubPrefs,
                    tokens = c.gitHubTokenProvider,
                    profiles = c.gitHubProfileRepository,
                    appContext = app.applicationContext,
                    lite = lite,
                )
            }
        }
    }
}

/** User-facing text for a failure (plan section 11). */
fun describe(e: GitHubError): GhText = when (e) {
    is GitHubError.Unauthorized -> GhText.Res(R.string.gh_err_unauthorized)
    is GitHubError.MissingPermission -> GhText.Res(R.string.gh_err_permission)
    is GitHubError.RateLimited -> GhText.Res(R.string.gh_err_rate_limited)
    is GitHubError.NotFound -> GhText.Res(R.string.gh_err_not_found)
    is GitHubError.Gone -> GhText.Res(R.string.gh_err_gone)
    is GitHubError.Offline -> GhText.Res(R.string.gh_err_offline)
    is GitHubError.BadDownload -> GhText.Res(
        if (e.reason == GitHubError.BadDownload.Reason.TooLarge) R.string.gh_download_too_large else R.string.gh_download_incomplete,
    )
    is GitHubError.Conflict, is GitHubError.Validation -> GhText.Raw(e.message.orEmpty())
    is GitHubError.Http -> GhText.Res(R.string.gh_err_http, listOf(e.code))
}
