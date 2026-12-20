package com.invictus.kodex.core.git.nativegit

import android.content.Context
import com.invictus.kodex.core.git.GitResult
import com.invictus.kodex.core.git.GitSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Self-test for the native git binary, shown in Settings > Diagnostics > Git logs (native edition only).
 * Proves, on the actual device, that git starts, can commit / branch / merge / rebase, can reach
 * GitHub over HTTPS, and how its speed compares with JGit on a real repo.
 */
object NativeGitSpike {
    private val IDENT = listOf(
        "-c", "user.name=Kodex", "-c", "user.email=kodex@example.invalid",
        "-c", "commit.gpgsign=false", "-c", "init.defaultBranch=main",
    )

    /** [repoPath] (optional) is a work tree to time `git status` on, native vs JGit. [log] gets one line at a time. */
    suspend fun run(context: Context, repoPath: String?, log: (String) -> Unit) {
        val bin = NativeGit.binary(context)
        if (bin == null) {
            log("FAIL  native git is not bundled (libgit.so missing in ${context.applicationInfo.nativeLibraryDir})")
            return
        }
        log("binary  ${bin.path}")

        suspend fun step(name: String, dir: File?, vararg args: String, show: Boolean = false): NativeGit.Output {
            val r = NativeGit.run(context, IDENT + args.toList(), dir)
            val head = if (r.ok) "OK    " else "FAIL  "
            log("$head$name  (${r.millis} ms)")
            val text = (if (r.ok && show) r.stdout else if (!r.ok) (r.stderr.ifBlank { r.stdout }) else "").trim()
            if (text.isNotEmpty()) text.lines().take(12).forEach { log("        $it") }
            return r
        }

        step("git --version", null, "--version", show = true)
        step("git version --build-options", null, "version", "--build-options", show = true)

        // Scratch repo: commit, branch, merge, rebase.
        val dir = File(context.cacheDir, "native-git-spike").apply { deleteRecursively(); mkdirs() }
        withContext(Dispatchers.IO) { File(dir, "a.txt").writeText("a\n") }
        step("init", dir, "init", "-q")
        step("add a", dir, "add", "-A")
        step("commit c1", dir, "commit", "-q", "-m", "c1")
        step("branch feature", dir, "checkout", "-q", "-b", "feature")
        withContext(Dispatchers.IO) { File(dir, "b.txt").writeText("b\n") }
        step("add b", dir, "add", "-A")
        step("commit f1", dir, "commit", "-q", "-m", "f1")
        step("back to main", dir, "checkout", "-q", "main")
        withContext(Dispatchers.IO) { File(dir, "c.txt").writeText("c\n") }
        step("add c", dir, "add", "-A")
        step("commit m1", dir, "commit", "-q", "-m", "m1")
        step("merge --no-ff feature", dir, "merge", "--no-ff", "-m", "merge feature", "feature")
        step("checkout feature", dir, "checkout", "-q", "feature")
        step("rebase main", dir, "rebase", "main")
        step("log", dir, "log", "--oneline", "--graph", "--all", "-n", "6", show = true)
        withContext(Dispatchers.IO) { dir.deleteRecursively() }

        // HTTPS: proves git-remote-https, TLS and the system CA store.
        step("ls-remote https (public repo)", null, "ls-remote", "--heads", "https://github.com/octocat/Hello-World.git", show = true)

        // Speed on a real repo, native vs JGit.
        val repo = repoPath?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }
        if (repo != null) {
            if (!File(repo, ".git").exists()) {
                log("FAIL  $repo is not a git work tree")
                return
            }
            log("--- git status on $repo")
            repeat(2) { i ->
                val r = NativeGit.run(context, listOf("status", "--porcelain=v2", "--branch"), repo)
                val n = r.stdout.lines().count { it.isNotBlank() && !it.startsWith("#") }
                log("native  run ${i + 1}: ${r.millis} ms  exit ${r.exitCode}  $n changed paths")
                if (!r.ok) r.stderr.trim().lines().take(5).forEach { log("        $it") }
            }
            statusBreakdown(context, repo, log)
            log("--- git log -n 300 on $repo")
            repeat(2) { i ->
                val r = NativeGit.run(context, listOf("log", "--format=%H", "-n", "300"), repo)
                log("native  log run ${i + 1}: ${r.millis} ms  exit ${r.exitCode}  ${r.stdout.lines().count { it.isNotBlank() }} commits")
            }
            val session = GitSession(repo)
            try {
                repeat(2) { i ->
                    val t0 = System.nanoTime()
                    val r = session.log(300)
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val what = when (r) {
                        is GitResult.Ok -> "${r.value.size} commits"
                        is GitResult.Err -> "error: ${r.error.message}"
                    }
                    log("session log run ${i + 1}: $ms ms  $what  (native first, JGit fallback)")
                }
                repeat(2) { i ->
                    val t0 = System.nanoTime()
                    val r = session.status()
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val what = when (r) {
                        is GitResult.Ok -> "${r.value.changes.size} changed paths"
                        is GitResult.Err -> "error: ${r.error.message}"
                    }
                    log("JGit    run ${i + 1}: $ms ms  $what")
                }
            } finally {
                session.close()
            }
        }
        log("done")
    }

    /**
     * Where does `git status` spend its time on this repo? Read-only except that status refreshes the index.
     * Compare the lines: -uall vs -unormal/-uno shows the cost of untracked folders; the "stat minimal" lines show
     * whether git re-reads file contents because shared storage reports unstable inode/ctime/uid values.
     */
    private suspend fun statusBreakdown(context: Context, repo: File, log: (String) -> Unit) {
        log("--- status breakdown on $repo")
        suspend fun timed(label: String, vararg args: String): NativeGit.Output {
            val r = NativeGit.run(context, args.toList(), repo)
            val n = r.stdout.lines().count { it.isNotBlank() }
            log("  $label: ${r.millis} ms (git ${r.runMillis} ms)  exit ${r.exitCode}  $n lines")
            if (!r.ok) r.stderr.trim().lines().take(3).forEach { log("        $it") }
            return r
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val idx = File(repo, ".git/index")
                if (idx.exists()) {
                    val bytes = idx.readBytes()
                    val version = if (bytes.size >= 8) bytes[7].toInt() and 0xff else -1
                    val untr = String(bytes, Charsets.ISO_8859_1).contains("UNTR")
                    log("  index: version $version, ${bytes.size / 1024} KB, untracked cache ${if (untr) "present" else "absent"}")
                }
            }
        }
        timed("tracked files (ls-files)", "ls-files", "-z")
        timed("untracked files, all (ls-files -o)", "ls-files", "-z", "--others", "--exclude-standard")
        timed("untracked, folders collapsed", "ls-files", "-z", "--others", "--exclude-standard", "--directory")
        timed("tracked files changed? (ls-files -m)", "ls-files", "-z", "--modified")
        val base = listOf("status", "--porcelain=v2", "--branch", "-z", "--no-renames")
        val minimal = listOf("-c", "core.checkStat=minimal", "-c", "core.trustctime=false")
        for (i in 1..2) {
            timed("status -uall            run $i", *(base + "--untracked-files=all").toTypedArray())
            timed("status -unormal         run $i", *(base + "--untracked-files=normal").toTypedArray())
            timed("status -uno             run $i", *(base + "--untracked-files=no").toTypedArray())
            timed("status -uall  stat-min  run $i", *(minimal + base + "--untracked-files=all").toTypedArray())
            timed("status -uno   stat-min  run $i", *(minimal + base + "--untracked-files=no").toTypedArray())
        }
        log("  how to read: -uno slow => tracked files (stat/hash) cost; -uall >> -uno => untracked folders cost;")
        log("  stat-min much faster than plain => storage reports unstable stat values (the checkStat fix helps).")
    }
}
