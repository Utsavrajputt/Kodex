package com.invictus.kodex.core.git.nativegit

import android.util.Base64
import com.invictus.kodex.core.git.GitCloneLogLine
import com.invictus.kodex.core.git.GitCloneProgress
import org.eclipse.jgit.api.errors.TransportException
import java.io.File
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Shared bits of native HTTPS network work (clone / fetch / pull / push): token auth, progress parsing and
 * mapping git's errors onto the exception types the UI already understands (auth failure, network error,
 * push rejected...). SSH remotes never come here: the bundled git has no ssh client, JGit keeps them.
 */
object NativeNet {
    private const val NET_TIMEOUT_MS = 2L * 60 * 60 * 1000

    class Auth(val username: String, val token: String)

    /** One parsed `--progress` line, e.g. `Receiving objects:  45% (450/1000), 1.2 MiB | 2.00 MiB/s`. */
    class Line(
        val remote: Boolean,
        val name: String,
        val current: Int,
        val total: Int,
        val percent: Int?,
        val done: Boolean,
        val text: String,
    ) {
        /** Same names JGit's monitor used ("remote: Counting objects", "Receiving objects"...) so the UI keeps working. */
        val task: String get() = (if (remote) "remote: " else "") + name
    }

    fun isHttp(url: String?): Boolean = url != null && (url.startsWith("https://") || url.startsWith("http://"))

    private val PROGRESS = Regex("""^(remote: )?([A-Za-z][A-Za-z ]*?):\s+(?:(\d+)% \((\d+)/(\d+)\)|(\d+))(.*)$""")

    fun parseProgress(raw: String): Line? {
        val text = raw.trim()
        val m = PROGRESS.find(text) ?: return null
        val g = m.groupValues
        val percent = g[3].toIntOrNull()
        val current = g[4].toIntOrNull() ?: g[6].toIntOrNull() ?: 0
        val total = g[5].toIntOrNull() ?: 0
        val tail = g[7]
        val done = percent == 100 || "done" in tail || "completed" in tail
        return Line(g[1].isNotEmpty(), g[2], current, total, percent, done, text)
    }

    /**
     * Env that makes git send the token as HTTP basic auth to this server only
     * (`http.<scheme://host/>.extraheader`). The token never goes on the command line or into the repo config.
     */
    fun authEnv(url: String, auth: Auth?): Map<String, String> {
        if (auth == null || auth.token.isBlank()) return emptyMap()
        val origin = runCatching {
            val u = URI(url)
            val port = if (u.port > 0) ":${u.port}" else ""
            "${u.scheme}://${u.host}$port/"
        }.getOrNull() ?: return emptyMap()
        val user = auth.username.ifBlank { "x-access-token" }
        val b64 = Base64.encodeToString("$user:${auth.token}".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return mapOf(
            "GIT_CONFIG_COUNT" to "1",
            "GIT_CONFIG_KEY_0" to "http.$origin.extraheader",
            "GIT_CONFIG_VALUE_0" to "Authorization: Basic $b64",
        )
    }

    private val NETWORK_HINTS = listOf(
        "unable to access", "could not resolve host", "failed to connect", "authentication failed",
        "could not read username", "invalid username", "requested url returned error", "repository not found",
        "timed out", "ssl", "connection", "permission to", "recv failure", "early eof", "the remote end hung up",
    )

    /** Readable one-or-few-line message from git's stderr: drops progress noise, keeps fatal/error/remote lines. */
    fun cleanMessage(stderr: String, auth: Auth?, exit: Int): String {
        val lines = stderr.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() && parseProgress(it) == null }
        val key = lines.filter { it.startsWith("fatal:") || it.startsWith("error:") || it.startsWith("remote:") }
            .map { it.removePrefix("fatal: ").removePrefix("error: ") }
        var msg = (key.ifEmpty { lines.takeLast(3) }).joinToString("\n").ifBlank { "git exited with code $exit" }
        if (auth != null && auth.token.isNotBlank()) msg = msg.replace(auth.token, "***")
        return msg.take(600)
    }

    /**
     * The exception for a failed network command. Network/auth problems become [TransportException] (what the UI's
     * auth-failure and offline handling look at); anything else is a plain [IllegalStateException] with git's message.
     */
    fun failure(out: NativeGit.Output, auth: Auth?): Exception {
        if (out.timedOut) return TransportException("Timed out waiting for the remote (git was stopped).")
        var msg = cleanMessage(out.stderr, auth, out.exitCode)
        val low = msg.lowercase()
        if (NETWORK_HINTS.none { it in low }) return IllegalStateException(msg)
        // The classifier reads these words: make sure the usual git phrasings carry them.
        if ("could not read username" in low || "terminal prompts disabled" in low) msg += "\n(authentication required)"
        if ("repository not found" in low || "repository '" in low && "not found" in low) msg += " (404)"
        return when {
            "could not resolve host" in low || "failed to connect" in low || "network is unreachable" in low ->
                TransportException(msg, UnknownHostException(msg))
            "ssl" in low || "certificate" in low -> TransportException(msg, SSLException(msg))
            else -> TransportException(msg)
        }
    }

    /**
     * `git clone` over HTTPS into [directory]. Null = native can't run (JGit clones instead). On failure or cancel an
     * exception is thrown and the caller discards the half-made folder, exactly as after a failed JGit clone.
     */
    suspend fun clone(
        url: String,
        auth: Auth?,
        directory: File,
        branch: String?,
        isCancelled: () -> Boolean,
        onProgress: (GitCloneProgress) -> Unit,
    ): Boolean? {
        if (!isHttp(url)) return null
        val ctx = NativeGit.contextIfUsable() ?: return null
        val parent = directory.absoluteFile.parentFile ?: return null
        parent.mkdirs()
        val args = buildList {
            add("-c"); add("core.quotepath=false")
            add("-c"); add("core.hooksPath=/dev/null")
            add("clone"); add("--progress")
            if (!branch.isNullOrBlank()) add("--branch=${branch.trim()}")
            add("--"); add(url); add(directory.absolutePath)
        }
        val lines = ArrayList<GitCloneLogLine>()
        val out = NativeGit.run(
            ctx, args, parent, authEnv(url, auth), NET_TIMEOUT_MS,
            onStderrLine = { raw ->
                val p = parseProgress(raw)
                if (p != null) {
                    val line = GitCloneLogLine(p.task, p.text, p.done, p.percent)
                    val isNew = lines.isEmpty() || lines.last().taskName != p.task || lines.last().done
                    if (isNew) lines.add(line) else lines[lines.lastIndex] = line
                    onProgress(GitCloneProgress(lines.toList()))
                }
            },
            isCancelled = isCancelled,
        )
        if (out.exitCode == 126 || out.exitCode == 127) return null
        if (out.cancelled) throw IllegalStateException("Clone cancelled")
        if (!out.ok) throw failure(out, auth)
        return true
    }
}
