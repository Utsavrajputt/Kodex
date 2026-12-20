package com.invictus.kodex.core.git.nativegit

import android.util.Log
import com.invictus.kodex.core.diagnostics.GitLog
import com.invictus.kodex.core.git.model.GitCommitFile
import com.invictus.kodex.core.git.model.GitCommitFileChange
import com.invictus.kodex.core.git.model.GitCommitSummary
import com.invictus.kodex.core.git.model.GitPathChange
import com.invictus.kodex.core.git.model.GitRepoSnapshot
import com.invictus.kodex.core.git.model.GitResetMode
import com.invictus.kodex.core.git.model.GitStageState
import com.invictus.kodex.core.git.model.GitStashInfo
import com.invictus.kodex.core.git.model.GitTagInfo
import com.invictus.kodex.core.git.model.GitTrackingInfo
import com.invictus.kodex.core.git.model.GitWorkingState
import com.invictus.kodex.core.git.model.GitWorkingTreeStatus
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Author/committer for commits that native git creates (same identity JGit's path uses). Passed by env, never written to config. */
class NativeIdentity(val name: String, val email: String) {
    fun env(): Map<String, String> = mapOf(
        "GIT_AUTHOR_NAME" to name, "GIT_AUTHOR_EMAIL" to email,
        "GIT_COMMITTER_NAME" to name, "GIT_COMMITTER_EMAIL" to email,
    )
}

/**
 * Native git ran and changed (or may have changed) the repo, then failed. Unlike a plain null result this must NOT
 * be retried with JGit on top of a half-done operation; the session lets it surface as a normal error.
 */
class NativeGitException(message: String) : Exception(message)

enum class NativeMerge { FAST_FORWARD, MERGED, UP_TO_DATE, CONFLICTS }
enum class NativeRebase { FAST_FORWARD, OK, UP_TO_DATE, CONFLICTS, NOTHING_TO_COMMIT }
enum class NativePick { OK, CONFLICTS }

/** Snapshot + status from ONE `git status` call. [snapshot].trackingInfo is null when git reported no upstream. */
class NativeStatus(
    val snapshot: GitRepoSnapshot,
    val status: GitWorkingTreeStatus,
    /** Untracked folders `git status` reported collapsed (trailing "/"); [statusFull] expands them to files. */
    val untrackedDirs: List<String> = emptyList(),
)

/**
 * Native-git side of one [com.invictus.kodex.core.git.GitSession]. Every method returns null when native git
 * can't be used or fails (not bundled, switch off, non-zero exit, timeout, parse error); the caller then
 * runs its JGit path. [MAX_FAILURES] failures in a row switch native off for this session.
 * Callers hold the session's per-repo mutex, so native and JGit never touch the repo at the same time.
 */
class NativeGitBackend(private val workTree: File) {
    private val failures = AtomicInteger(0)

    /**
     * Runs one git command and parses its stdout, or returns null (caller uses JGit). Counts a failure
     * (non-zero exit, timeout, parse error) toward [MAX_FAILURES]; success resets the count.
     * An empty repo ("does not have any commits yet") is not a failure: JGit answers that case too.
     */
    private suspend fun <T> call(
        op: String,
        args: List<String>,
        env: Map<String, String> = READ_ENV,
        refusalExits: Set<Int> = emptySet(),
        hooksOff: Boolean = false,
        timeoutMs: Long = 60_000,
        config: List<String> = emptyList(),
        parse: (String) -> T,
    ): T? {
        val ctx = NativeGit.contextIfUsable() ?: return null
        if (failures.get() >= MAX_FAILURES) return null
        // Hooks stay off like JGit's checkout/add/reset (git would run post-checkout etc. from .git/hooks).
        val out = NativeGit.run(ctx, globalArgs(hooksOff, config) + args, workTree, env, timeoutMs = timeoutMs)
        logTiming(op, out)
        if (!out.ok) {
            if (out.exitCode == 128 && "does not have any commits yet" in out.stderr) return null
            if (out.exitCode in refusalExits && !out.timedOut) {
                // Git refused the operation (local changes in the way, unknown branch...). Not a native
                // problem: JGit runs next and raises its own, familiar error. Nothing was changed.
                Log.i("KodexGit", "native git $op refused (exit ${out.exitCode}), JGit takes over: ${out.stderr.trim().take(160)}")
                return null
            }
            fail(op, "exit ${out.exitCode}${if (out.timedOut) " (timeout)" else ""}: ${out.stderr.trim().take(200)}", out)
            return null
        }
        val value = try {
            parse(out.stdout)
        } catch (t: Throwable) {
            fail(op, "parse error: $t", out)
            return null
        }
        failures.set(0)
        return value
    }

    /**
     * One Git-logs line per native call: `total` = whole call, `wait` = our own setup/teardown around git,
     * `run` = the git process itself. If total is high but run is low, the delay is not git.
     */
    private fun logTiming(op: String, out: NativeGit.Output) {
        if (out.exitCode == 126 || out.exitCode == 127) return
        GitLog.record(
            "native $op", out.ok, out.millis, (out.millis - out.runMillis).coerceAtLeast(0), "native", workTree.path, null, null,
            conflict = isConflictStop(out),
        )
    }

    /** Non-zero exit because the merge / rebase / pick / stash-apply stopped on conflicts (an expected outcome). */
    private fun isConflictStop(out: NativeGit.Output): Boolean {
        if (out.ok || out.timedOut || out.cancelled) return false
        val text = out.stdout + out.stderr
        return "CONFLICT (" in text || "Automatic merge failed" in text || "could not apply" in text
    }

    private fun globalArgs(hooksOff: Boolean, config: List<String>): List<String> = buildList {
        add("--literal-pathspecs")
        add("-c"); add("core.quotepath=false")
        if (hooksOff) { add("-c"); add("core.hooksPath=/dev/null") }
        for (c in config) { add("-c"); add(c) }
    }

    /**
     * Raw run for operations whose exit code carries meaning (merge conflicts, rebase stops, network errors).
     * Null = native can't be used at all (not bundled, switched off, too many launch failures): caller uses JGit.
     * Otherwise the finished [NativeGit.Output] comes back and the caller decides what the exit code means.
     * Only launch failures (126/127) count toward [MAX_FAILURES].
     */
    private suspend fun exec(
        op: String,
        args: List<String>,
        env: Map<String, String> = emptyMap(),
        config: List<String> = emptyList(),
        hooksOff: Boolean = true,
        timeoutMs: Long = 600_000,
        onStderr: ((String) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): NativeGit.Output? {
        val ctx = NativeGit.contextIfUsable() ?: return null
        if (failures.get() >= MAX_FAILURES) return null
        val out = NativeGit.run(ctx, globalArgs(hooksOff, config) + args, workTree, env, timeoutMs, onStderr, isCancelled)
        logTiming(op, out)
        if (out.exitCode == 126 || out.exitCode == 127) {
            fail(op, "launch failed (exit ${out.exitCode}): ${out.stderr.trim().take(200)}", out)
            return null
        }
        failures.set(0)
        return out
    }

    /** Index/work-tree writers (callers hold the session mutex). True = native did it; false = caller runs JGit. */
    private suspend fun mutate(
        op: String,
        args: List<String>,
        env: Map<String, String> = emptyMap(),
        config: List<String> = emptyList(),
    ): Boolean =
        call(op, args, env = env, refusalExits = setOf(1, 128), hooksOff = true, timeoutMs = 600_000, config = config) { true } == true

    private val gitDir: File get() = File(workTree, ".git")

    /** Refs/ids that start with '-' would be read as options; never pass them, let JGit deal with them. */
    private fun safeArg(v: String): Boolean = v.isNotBlank() && !v.startsWith("-") && '\u0000' !in v

    /** `git add -A`: new, modified and deleted files in one pass (JGit needed two whole-tree `add .` walks). */
    suspend fun stageAll(): Boolean = mutate("stage-all", listOf("add", "-A"))

    /** Mixed reset to HEAD: empties the index changes, leaves the working tree alone. */
    suspend fun unstageAll(): Boolean = mutate("unstage-all", listOf("reset", "-q"))

    /** Switch to the existing local branch [name], or create it from HEAD and switch ([create]). No remote guessing. */
    suspend fun switchBranch(name: String, create: Boolean): Boolean =
        mutate("switch", if (create) listOf("switch", "-q", "-c", name) else listOf("switch", "-q", "--no-guess", name))

    /** Status writes the refreshed index back (that is what makes run 2 fast), so no GIT_OPTIONAL_LOCKS=0 here. */
    suspend fun statusFull(): NativeStatus? {
        // `-unormal` (untracked folders as one entry) lets git's untracked cache skip unchanged folders: measured
        // 0.3 s instead of 5 s with `-uall` on a repo with no untracked files. Then only the folders it reported are
        // listed file by file, so the result is the same file list `-uall` gave.
        val n = call(
            "status",
            listOf("status", "--porcelain=v2", "--branch", "-z", "--untracked-files=normal", "--no-renames"),
            env = emptyMap(),
        ) { parse(it) } ?: return null
        if (n.untrackedDirs.isEmpty()) return n
        val files = ArrayList<String>()
        for (chunk in n.untrackedDirs.chunked(100)) {
            val got = call("untracked-expand", listOf("ls-files", "-z", "--others", "--exclude-standard", "--") + chunk) { raw ->
                raw.split('\u0000').filter { it.isNotEmpty() }
            } ?: return null // can't expand: JGit answers the whole status instead of a partial list
            files += got
        }
        val extra = files.distinct().map { GitPathChange(it, GitStageState.NONE, GitWorkingState.UNTRACKED) }
        val merged = (n.status.changes + extra).sortedBy { it.repoRelativePath }
        return NativeStatus(n.snapshot, GitWorkingTreeStatus(merged, n.status.hasUnmerged))
    }

    /** `git log` as [GitCommitSummary]s. Empty list for an empty repo. */
    suspend fun log(max: Int, skip: Int, path: String?): List<GitCommitSummary>? {
        val args = buildList {
            add("log"); add("--no-color"); add("-z")
            add("--format=%H%x1f%an%x1f%ae%x1f%at%x1f%B")
            add("--max-count=$max")
            if (skip > 0) add("--skip=$skip")
            if (path != null) { add("--"); add(path) }
        }
        return call("log", args) { raw ->
            raw.split('\u0000').filter { it.isNotBlank() }.map { rec ->
                val f = rec.trimStart('\n').split('\u001f', limit = 5)
                if (f.size < 5) error("bad log record")
                GitCommitSummary(
                    id = f[0],
                    shortId = f[0].take(7),
                    message = f[4],
                    author = f[1],
                    timeMs = f[3].toLong() * 1000L,
                    authorEmail = f[2],
                )
            }
        }
    }

    /** Tags with the commit they point at (peeled once) and that commit's subject / author time, sorted by name. */
    suspend fun tags(): List<GitTagInfo>? {
        val sep = "%1f"
        val fmt = listOf(
            "%(refname:lstrip=2)", "%(if)%(*objectname)%(then)%(*objectname)%(else)%(objectname)%(end)",
            "%(if)%(*objectname)%(then)%(*contents:subject)%(else)%(contents:subject)%(end)",
            "%(if)%(*objectname)%(then)%(*authordate:unix)%(else)%(authordate:unix)%(end)",
        ).joinToString(sep)
        return call("tags", listOf("for-each-ref", "--format=$fmt", "refs/tags")) { raw ->
            raw.lineSequence().filter { it.isNotEmpty() }.map { line ->
                val f = line.split('\u001f', limit = 4)
                if (f.size < 4) error("bad tag record")
                GitTagInfo(
                    name = f[0],
                    commitId = f[1],
                    message = f[2],
                    timeMs = (f[3].toLongOrNull() ?: 0L) * 1000L,
                )
            }.toList()
        }
    }

    /** (ahead, behind) of [local] against [remote]: commits only on local, commits only on remote. */
    suspend fun divergence(local: String, remote: String): Pair<Int, Int>? =
        call("divergence", listOf("rev-list", "--left-right", "--count", "$local...$remote")) { raw ->
            val p = raw.trim().split(Regex("\\s+"))
            if (p.size != 2) error("bad count '$raw'")
            p[0].toInt() to p[1].toInt()
        }


    // ---- diffs -----------------------------------------------------------------------------

    private val DIFF_FLAGS = listOf("--no-color", "--no-ext-diff", "--no-textconv", "--no-renames")

    /**
     * `git diff HEAD -- path` text for one file. Null (JGit runs) for an unborn HEAD, an unmatched path, or an EMPTY
     * result: JGit's tree-vs-worktree diff also shows untracked files as added, `git diff HEAD` doesn't.
     */
    suspend fun fileDiffRaw(path: String): String? {
        if (path.isBlank()) return null
        val raw = call("file-diff", listOf("diff", "HEAD") + DIFF_FLAGS + listOf("--", path), refusalExits = setOf(128)) { it }
        return raw?.takeIf { it.isNotBlank() }
    }

    /** `git diff [--cached] [-U<context>]`. Empty string is a real answer (nothing changed), null means JGit runs. */
    suspend fun diffText(cached: Boolean, context: Int?): String? {
        val args = buildList {
            add("diff"); addAll(DIFF_FLAGS)
            if (cached) add("--cached")
            if (context != null) add("-U$context")
        }
        return call("diff", args, refusalExits = setOf(128)) { it }
    }

    /** Files touched by [id] versus its first parent (root commit: versus nothing). Same shape as JGit's name-status scan. */
    suspend fun commitFiles(id: String): List<GitCommitFile>? {
        if (!safeArg(id)) return null
        val args = listOf("show", "--diff-merges=first-parent", "--format=", "--name-status", "--no-renames", "-z", id, "--")
        return call("commit-files", args, refusalExits = setOf(128)) { raw ->
            val tokens = raw.split('\u0000').map { it.trimStart('\n') }.filter { it.isNotEmpty() }
            val out = ArrayList<GitCommitFile>()
            var i = 0
            while (i < tokens.size) {
                val status = tokens[i++]
                val path = tokens.getOrNull(i++) ?: error("name-status without path")
                val change = when (status.firstOrNull()) {
                    'A' -> GitCommitFileChange.ADDED
                    'D' -> GitCommitFileChange.DELETED
                    'M', 'T' -> GitCommitFileChange.MODIFIED
                    else -> error("unexpected status '$status'")
                }
                out += GitCommitFile(path, null, change)
            }
            out.sortedBy { it.path }
        }
    }

    /** Total (added, removed) lines of [id] versus its first parent; binary files count 0 like the JGit path. */
    suspend fun commitLineStats(id: String): Pair<Int, Int>? {
        if (!safeArg(id)) return null
        val args = listOf("show", "--diff-merges=first-parent", "--format=", "--numstat", "--no-renames", "-z", id, "--")
        return call("commit-stats", args, refusalExits = setOf(128)) { raw ->
            var added = 0
            var removed = 0
            for (rec in raw.split('\u0000')) {
                val t = rec.trimStart('\n')
                if (t.isEmpty()) continue
                val f = t.split('\t', limit = 3)
                if (f.size < 3) error("bad numstat '$t'")
                added += f[0].toIntOrNull() ?: 0
                removed += f[1].toIntOrNull() ?: 0
            }
            added to removed
        }
    }

    /** Unified diff text of one [path] inside commit [id] (first parent -> commit). Empty text is a real answer, null means JGit runs. */
    suspend fun commitFileDiffRaw(id: String, path: String): String? {
        if (!safeArg(id) || path.isBlank()) return null
        val args = listOf("show", "--diff-merges=first-parent", "--format=") + DIFF_FLAGS + listOf(id, "--", path)
        return call("commit-file-diff", args, refusalExits = setOf(128)) { it }
    }

    // ---- commit / reset / discard ------------------------------------------------------------

    /**
     * `git commit`. [amend] mirrors the JGit path: empty amend allowed, author reset to [who] (JGit sets it too).
     * Nothing staged (exit 1) and every early refusal return false, so JGit raises its usual EmptyCommitException etc.
     */
    suspend fun commit(message: String, amend: Boolean, who: NativeIdentity): Boolean {
        val args = buildList {
            add("commit"); add("-q"); add("--no-verify"); add("--cleanup=verbatim"); add("--allow-empty-message")
            add("-m"); add(message)
            if (amend) { add("--amend"); add("--allow-empty"); add("--reset-author") }
        }
        return mutate("commit", args, env = who.env(), config = listOf("commit.gpgsign=false"))
    }

    /** `git reset --soft|--mixed|--hard <ref>`. False = refused/unavailable, JGit runs. */
    suspend fun reset(ref: String, mode: GitResetMode): Boolean {
        if (!safeArg(ref)) return false
        val flag = when (mode) {
            GitResetMode.SOFT -> "--soft"
            GitResetMode.MIXED -> "--mixed"
            GitResetMode.HARD -> "--hard"
        }
        return mutate("reset", listOf("reset", "-q", flag, ref, "--"))
    }

    /** Puts one tracked file's work-tree copy back to the index version (what JGit's `checkout -- path` did). */
    suspend fun discardPath(path: String): Boolean {
        if (path.isBlank()) return false
        return mutate("discard", listOf("restore", "--worktree", "--", path))
    }

    // ---- merge / rebase / cherry-pick -----------------------------------------------------------

    private fun mergeInProgress(): Boolean = File(gitDir, "MERGE_HEAD").exists()

    /**
     * `git merge` of the commit [commitId] ([label] only names it in the merge message). Null = nothing changed and
     * JGit should run (refused before touching anything: dirty files in the way, unrelated histories...).
     */
    suspend fun merge(commitId: String, label: String, who: NativeIdentity?): NativeMerge? {
        if (!safeArg(commitId)) return null
        val args = listOf("merge", "--no-edit", "--ff", "--no-stat", "-m", "Merge branch '$label'", commitId)
        val out = exec("merge", args, env = who?.env().orEmpty(), config = listOf("commit.gpgsign=false", "merge.autoStash=false")) ?: return null
        if (out.ok) {
            val text = out.stdout + out.stderr
            return when {
                "Already up to date" in text || "Already up-to-date" in text -> NativeMerge.UP_TO_DATE
                "Fast-forward" in text -> NativeMerge.FAST_FORWARD
                else -> NativeMerge.MERGED
            }
        }
        if (out.timedOut || out.cancelled) throw NativeGitException("Merge timed out; the repository may be mid-merge (use Abort merge).")
        if (mergeInProgress()) return NativeMerge.CONFLICTS
        Log.i("KodexGit", "native git merge refused (exit ${out.exitCode}), JGit takes over: ${out.stderr.trim().take(160)}")
        return null
    }

    private val rebaseMarker: File get() = File(gitDir, "kodex-native-rebase")
    private fun rebaseDirExists(): Boolean = File(gitDir, "rebase-merge").exists() || File(gitDir, "rebase-apply").exists()

    /**
     * True when the rebase in progress was started by native git. JGit and git keep different state inside
     * rebase-merge/, so a rebase must be continued by the engine that started it; the marker records which.
     */
    fun ownsRebase(): Boolean {
        if (!rebaseMarker.exists()) return false
        if (rebaseDirExists()) return true
        rebaseMarker.delete() // stale: the rebase ended some other way (terminal, abort...)
        return false
    }

    private fun rebaseOutcome(out: NativeGit.Output, op: String): NativeRebase {
        val text = out.stdout + out.stderr
        if (out.ok) {
            rebaseMarker.delete()
            return when {
                "is up to date" in text -> NativeRebase.UP_TO_DATE
                "Fast-forwarded" in text -> NativeRebase.FAST_FORWARD
                else -> NativeRebase.OK
            }
        }
        if (out.timedOut || out.cancelled) throw NativeGitException("Rebase $op timed out; check the repository state.")
        if ("No changes" in text || "nothing to commit" in text) return NativeRebase.NOTHING_TO_COMMIT
        if (rebaseDirExists()) {
            runCatching { rebaseMarker.writeText("native") }
            return NativeRebase.CONFLICTS
        }
        throw NativeGitException(text.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: "Rebase $op failed (exit ${out.exitCode}).")
    }

    /** `git rebase <onto>`. Null = refused before changing anything (dirty tree...), JGit runs. */
    suspend fun rebase(ontoId: String, who: NativeIdentity): NativeRebase? {
        if (!safeArg(ontoId)) return null
        val out = exec("rebase", listOf("rebase", "--no-stat", "--no-autostash", ontoId), env = who.env(), config = listOf("commit.gpgsign=false")) ?: return null
        if (!out.ok && !out.timedOut && !out.cancelled && !rebaseDirExists()) {
            Log.i("KodexGit", "native git rebase refused (exit ${out.exitCode}), JGit takes over: ${out.stderr.trim().take(160)}")
            return null
        }
        return rebaseOutcome(out, "start")
    }

    /** `rebase --continue` / `--skip` (only when [ownsRebase]). */
    suspend fun rebaseStep(skip: Boolean, who: NativeIdentity): NativeRebase? {
        val flag = if (skip) "--skip" else "--continue"
        val out = exec("rebase$flag", listOf("rebase", flag), env = who.env(), config = listOf("commit.gpgsign=false")) ?: return null
        return rebaseOutcome(out, flag.removePrefix("--"))
    }

    /** `rebase --abort` (only when [ownsRebase]). False = could not run natively. */
    suspend fun rebaseAbort(): Boolean {
        val out = exec("rebase-abort", listOf("rebase", "--abort")) ?: return false
        if (!out.ok) throw NativeGitException(out.stderr.trim().ifBlank { "Rebase abort failed (exit ${out.exitCode})." }.take(300))
        rebaseMarker.delete()
        return true
    }

    /** `git cherry-pick <id>`. Null = refused before changing anything (merge commit, dirty files...), JGit runs. */
    suspend fun cherryPick(id: String, who: NativeIdentity): NativePick? {
        if (!safeArg(id)) return null
        val out = exec("cherry-pick", listOf("cherry-pick", id), env = who.env(), config = listOf("commit.gpgsign=false")) ?: return null
        if (out.ok) return NativePick.OK
        if (out.timedOut || out.cancelled) throw NativeGitException("Cherry-pick timed out; check the repository state.")
        if (File(gitDir, "CHERRY_PICK_HEAD").exists()) {
            if ("now empty" in out.stdout + out.stderr) {
                exec("cherry-pick-abort", listOf("cherry-pick", "--abort"))
                throw NativeGitException("That commit's changes are already in this branch; nothing to cherry-pick.")
            }
            return NativePick.CONFLICTS
        }
        Log.i("KodexGit", "native git cherry-pick refused (exit ${out.exitCode}), JGit takes over: ${out.stderr.trim().take(160)}")
        return null
    }

    // ---- stash -------------------------------------------------------------------------------

    /** `git stash push [-m msg]`. "No local changes to save" is a clean exit 0, same as JGit returning nothing. */
    suspend fun stashPush(message: String?, who: NativeIdentity?): Boolean {
        val args = buildList {
            add("stash"); add("push"); add("-q")
            if (!message.isNullOrBlank()) { add("-m"); add(message.trim()) }
        }
        return mutate("stash-push", args, env = who?.env().orEmpty(), config = listOf("commit.gpgsign=false"))
    }

    suspend fun stashList(): List<GitStashInfo>? =
        call("stash-list", listOf("stash", "list", "--format=%at%x1f%s%x00")) { raw ->
            raw.split('\u0000').map { it.trimStart('\n') }.filter { it.isNotEmpty() }.mapIndexed { index, rec ->
                val f = rec.split('\u001f', limit = 2)
                if (f.size < 2) error("bad stash record")
                GitStashInfo(ref = "stash@{$index}", index = index, message = f[1], timeMs = (f[0].toLongOrNull() ?: 0L) * 1000L)
            }
        }

    /**
     * `git stash apply stash@{index}`. True = applied; false = refused before touching files (JGit runs and raises its
     * own error). A conflicting apply already changed the work tree, so that throws instead of falling back.
     */
    suspend fun stashApply(index: Int, who: NativeIdentity?): Boolean {
        val out = exec("stash-apply", listOf("stash", "apply", "stash@{$index}"), env = who?.env().orEmpty()) ?: return false
        if (out.ok) return true
        if (out.timedOut || out.cancelled) throw NativeGitException("Stash apply timed out; check the working tree.")
        if ("CONFLICT" in out.stdout + out.stderr) {
            throw NativeGitException("Applying the stash caused conflicts. Resolve them in the drawer (the stash was kept).")
        }
        Log.i("KodexGit", "native git stash apply refused (exit ${out.exitCode}), JGit takes over: ${out.stderr.trim().take(160)}")
        return false
    }

    suspend fun stashDrop(index: Int): Boolean = mutate("stash-drop", listOf("stash", "drop", "-q", "stash@{$index}"))


    // ---- network (HTTPS only; SSH and anything unusual stays on JGit) -----------------------------

    private fun progressSink(onProgress: (NativeNet.Line) -> Unit): (String) -> Unit = { raw ->
        NativeNet.parseProgress(raw)?.let(onProgress)
    }

    /**
     * `git fetch --prune`. False = native can't run (JGit fetches). A started fetch that fails throws
     * (auth, network...): no second attempt with JGit, that would repeat a possibly huge transfer.
     */
    suspend fun fetch(remote: String, url: String, auth: NativeNet.Auth?, onProgress: (NativeNet.Line) -> Unit): Boolean {
        if (!safeArg(remote) || !NativeNet.isHttp(url)) return false
        val out = exec(
            "fetch", listOf("fetch", "--prune", "--progress", remote),
            env = NativeNet.authEnv(url, auth), timeoutMs = NET_TIMEOUT_MS, onStderr = progressSink(onProgress),
        ) ?: return false
        if (out.ok) return true
        throw NativeNet.failure(out, auth)
    }

    /**
     * Pushes the current [branch] to the same-named remote branch. [forceLeaseOn] = the remote-tracking commit we last
     * saw: with [force] the push only overwrites the remote when it still has exactly that commit (JGit path's
     * "refuse when the remote has commits we never fetched"); null means no tracking ref, plain force.
     */
    suspend fun push(
        remote: String,
        url: String,
        auth: NativeNet.Auth?,
        branch: String,
        force: Boolean,
        forceLeaseOn: String?,
        onProgress: (NativeNet.Line) -> Unit,
    ): Boolean {
        if (!safeArg(remote) || !safeArg(branch) || !NativeNet.isHttp(url)) return false
        val ref = "refs/heads/$branch"
        val args = buildList {
            add("push"); add("--progress")
            if (force) add(if (forceLeaseOn != null) "--force-with-lease=$ref:$forceLeaseOn" else "--force")
            add(remote); add("$ref:$ref")
        }
        val out = exec("push", args, env = NativeNet.authEnv(url, auth), timeoutMs = NET_TIMEOUT_MS, onStderr = progressSink(onProgress)) ?: return false
        if (out.ok) return true
        val text = out.stderr
        if (!out.timedOut && "[rejected]" in text) {
            if ("stale info" in text) throw com.invictus.kodex.core.git.GitUnfetchedCommitsException(remote, branch)
            if ("non-fast-forward" in text || "fetch first" in text) throw com.invictus.kodex.core.git.GitPushRejectedException()
        }
        throw NativeNet.failure(out, auth)
    }

    /**
     * `git pull` (merge, or [rebase]) with a pruning fetch. Conflicts are a normal outcome (state is left for the
     * conflict screens, like the JGit path). False = native can't run, or git has no identity to commit with
     * (JGit then finishes; the fetch it repeats is a no-op). Other failures throw.
     */
    suspend fun pull(
        remote: String,
        url: String,
        auth: NativeNet.Auth?,
        branch: String?,
        rebase: Boolean,
        who: NativeIdentity?,
        onProgress: (NativeNet.Line) -> Unit,
    ): Boolean {
        if (!safeArg(remote) || !NativeNet.isHttp(url) || (branch != null && !safeArg(branch))) return false
        val args = buildList {
            add("pull"); add("--no-edit"); add("--no-stat"); add("--prune"); add("--progress")
            add(if (rebase) "--rebase" else "--no-rebase")
            add("--no-autostash")
            add(remote)
            if (branch != null) add(branch)
        }
        val env = NativeNet.authEnv(url, auth) + who?.env().orEmpty()
        val out = exec("pull", args, env = env, config = listOf("commit.gpgsign=false"), timeoutMs = NET_TIMEOUT_MS, onStderr = progressSink(onProgress)) ?: return false
        if (out.ok) return true
        if (!out.timedOut) {
            if (mergeInProgress()) return true
            if (rebaseDirExists()) { runCatching { rebaseMarker.writeText("native") }; return true }
            val text = out.stdout + out.stderr
            if ("Please tell me who you are" in text || "unable to auto-detect email" in text || "empty ident name" in text) return false
        }
        throw NativeNet.failure(out, auth)
    }

    private fun fail(op: String, reason: String, out: NativeGit.Output) {
        val n = failures.incrementAndGet()
        val msg = "native git $op failed, using JGit ($n/$MAX_FAILURES): $reason"
        Log.w("KodexGit", msg)
        GitLog.record(
            op = "native-fallback", ok = false, totalMs = out.millis, waitMs = 0,
            trigger = "native", repo = workTree.path, branch = null, error = RuntimeException(msg),
        )
    }

    private fun parse(raw: String): NativeStatus {
        var oid: String? = null
        var head: String? = null
        var upstream: String? = null
        var ahead = 0
        var behind = 0
        var hasAb = false
        val staged = HashMap<String, GitStageState>()
        val unstaged = HashMap<String, GitWorkingState>()
        var conflicts = false
        val untrackedDirs = ArrayList<String>()

        fun apply(xy: String, path: String) {
            if (xy.length < 2) error("bad XY '$xy'")
            when (xy[0]) {
                'A' -> staged[path] = GitStageState.ADDED
                'M', 'T', 'R', 'C' -> staged[path] = GitStageState.MODIFIED
                'D' -> staged[path] = GitStageState.DELETED
            }
            when (xy[1]) {
                'M', 'T' -> unstaged[path] = GitWorkingState.MODIFIED
                'D' -> unstaged[path] = GitWorkingState.DELETED
            }
        }

        val tokens = raw.split('\u0000')
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i++]
            if (t.isEmpty()) continue
            when (t[0]) {
                '#' -> when {
                    t.startsWith("# branch.oid ") -> oid = t.removePrefix("# branch.oid ")
                    t.startsWith("# branch.head ") -> head = t.removePrefix("# branch.head ")
                    t.startsWith("# branch.upstream ") -> upstream = t.removePrefix("# branch.upstream ")
                    t.startsWith("# branch.ab ") -> {
                        val p = t.removePrefix("# branch.ab ").split(' ')
                        ahead = p[0].removePrefix("+").toInt()
                        behind = p[1].removePrefix("-").toInt()
                        hasAb = true
                    }
                }
                '1' -> {
                    val p = t.split(' ', limit = 9)
                    if (p.size < 9) error("bad entry '$t'")
                    apply(p[1], p[8])
                }
                '2' -> {
                    val p = t.split(' ', limit = 10)
                    if (p.size < 10) error("bad entry '$t'")
                    apply(p[1], p[9])
                    i++ // the original path follows as its own NUL token
                }
                'u' -> {
                    val p = t.split(' ', limit = 11)
                    if (p.size < 11) error("bad entry '$t'")
                    staged[p[10]] = GitStageState.CONFLICT
                    unstaged[p[10]] = GitWorkingState.CONFLICT
                    conflicts = true
                }
                '?' -> {
                    val path = t.substring(2)
                    if (path.endsWith("/")) untrackedDirs += path else unstaged[path] = GitWorkingState.UNTRACKED
                }
                '!' -> Unit
                else -> error("unexpected entry '$t'")
            }
        }

        // Same shape as GitSession.statusToChanges: one entry per path, sorted.
        val changes = (staged.keys + unstaged.keys).distinct().sorted().map {
            GitPathChange(
                repoRelativePath = it,
                staged = staged[it] ?: GitStageState.NONE,
                unstaged = unstaged[it] ?: GitWorkingState.NONE,
            )
        }
        val hasCommits = oid != null && oid != "(initial)"
        // JGit's Repository.branch is the commit id on a detached HEAD; match it.
        val headName = when (head) {
            null -> null
            "(detached)" -> oid?.takeIf { hasCommits }
            else -> head
        }
        val tracking = if (hasAb && upstream != null) {
            val slash = upstream.indexOf('/')
            if (slash > 0) GitTrackingInfo(upstream.substring(0, slash), upstream.substring(slash + 1), ahead, behind) else null
        } else null

        val gitDir = File(workTree, ".git")
        val snapshot = GitRepoSnapshot(
            gitRoot = workTree,
            hasCommits = hasCommits,
            headId = oid?.takeIf { hasCommits },
            headName = headName,
            trackingInfo = tracking,
            mergeInProgress = File(gitDir, "MERGE_HEAD").exists(),
            rebaseInProgress = File(gitDir, "rebase-merge").exists() || File(gitDir, "rebase-apply/rebasing").exists(),
        )
        return NativeStatus(snapshot, GitWorkingTreeStatus(changes, hasUnmerged = conflicts), untrackedDirs)
    }

    companion object {
        const val MAX_FAILURES = 3
        private const val NET_TIMEOUT_MS = 2L * 60 * 60 * 1000

        /** Read-only queries must never take index.lock, so they cannot fight a concurrent write. */
        private val READ_ENV = mapOf("GIT_OPTIONAL_LOCKS" to "0")
    }
}
