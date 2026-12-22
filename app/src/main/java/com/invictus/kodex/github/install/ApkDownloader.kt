package com.invictus.kodex.github.install

import com.invictus.kodex.R
import com.invictus.kodex.github.api.GhArtifact
import com.invictus.kodex.github.api.GitHubError
import com.invictus.kodex.github.data.GitHubRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/** The device does not have enough free space for this download (checked before it starts). */
class NotEnoughSpaceException(val neededBytes: Long, val freeBytes: Long) : java.io.IOException("not enough space")

/** An APK kept on disk from an earlier download (survives the app being killed, e.g. by a self-install). */
data class CachedApk(val artifactId: Long, val label: String, val file: File, val sizeBytes: Long, val modifiedAt: Long)

/**
 * Streams an artifact zip to a `.part` file in `filesDir/gh_apk`, renames it on success and extracts the
 * `.apk` to `a<artifactId>__<name>.apk`. Extracted APKs are kept: the newest [KEEP_LAST] stay until the
 * user deletes them, anything older is removed once it is more than [MAX_AGE_MS] old. Temporary files
 * (`.part`, `.zip`, half-extracted APKs) are removed once they are stale.
 */
class ApkDownloader(baseDir: File) {
    val dir: File = File(baseDir, "gh_apk")

    private fun partFile(artifactId: Long) = File(dir, "artifact-$artifactId.zip.part")

    /** Bytes of an unfinished download of [artifactId] (paused / interrupted), 0 when there is none. */
    fun partialBytes(artifactId: Long): Long = partFile(artifactId).takeIf { it.isFile }?.length() ?: 0L

    /** Drops the unfinished download of [artifactId] (the user cancelled it). */
    fun discardPartial(artifactId: Long) { partFile(artifactId).delete() }

    /**
     * Downloads [artifact]'s zip. The returned file is final (not `.part`). A `.part` left by an earlier
     * pause / lost connection is continued (see `GitHubHttp.downloadBinary`). Pause = coroutine cancel: the
     * `.part` is kept; the caller calls [discardPartial] when the user really cancels. Any other failure
     * (bad response, too large, ...) removes the `.part` so a broken file is never resumed.
     */
    suspend fun downloadZip(repo: GitHubRepository, artifact: GhArtifact, onProgress: (Long) -> Unit): File {
        withContext(Dispatchers.IO) { dir.mkdirs() }
        val part = partFile(artifact.id)
        val zip = File(dir, "artifact-${artifact.id}.zip")
        // The zip and the extracted APK sit on disk together for a moment, so ~2x the size must be free.
        if (artifact.sizeBytes > 0) {
            val need = (artifact.sizeBytes - partialBytes(artifact.id)).coerceAtLeast(0L) + artifact.sizeBytes + SPACE_MARGIN
            val free = withContext(Dispatchers.IO) { dir.usableSpace }
            if (free in 1 until need) throw NotEnoughSpaceException(need, free)
        }
        try {
            repo.downloadArtifact(artifact, part, keepPartial = true, onProgress = onProgress)
            val ok = withContext(Dispatchers.IO) { zip.delete(); part.renameTo(zip) }
            if (!ok) throw java.io.IOException("rename failed")
            return zip
        } catch (e: CancellationException) {
            throw e
        } catch (e: GitHubError.Offline) {
            throw e
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** Extracts the `.apk` from [zip] (zip-slip / size safe), names it after [artifact], removes the zip. */
    suspend fun extract(zip: File, artifact: GhArtifact): File = withContext(Dispatchers.IO) {
        try {
            val raw = ArtifactZip.extractApk(zip, dir)
            val target = File(dir, "a${artifact.id}__${safeLabel(artifact.name)}.apk")
            target.delete()
            if (!raw.renameTo(target)) {
                raw.delete()
                throw java.io.IOException("rename failed")
            }
            target
        } finally {
            zip.delete()
        }
    }

    /**
     * Updates from a patch instead of the full APK: the build uploads one small artifact per earlier build, named
     * after that build's APK checksum. When one matches an APK on the phone (a kept download or one of
     * [installed]), only it is downloaded and the new APK is rebuilt and checksum-verified. Returns the APK
     * (named like [extract] does) and the patch size, or null when there is no usable patch: the caller then does
     * the normal full download. [onProgress] gets (downloaded, patch size).
     */
    suspend fun tryPatch(
        repo: GitHubRepository,
        artifact: GhArtifact,
        installed: List<File>,
        onApplying: () -> Unit = {},
        onProgress: (Long, Long) -> Unit,
    ): Patched? = withContext(Dispatchers.IO) {
        lastPatchMissed = false
        lastPatchError = null
        val target = File(dir, "a${artifact.id}__${safeLabel(artifact.name)}.apk")
        val part = File(dir, target.name + ".patching")
        var zip: File? = null
        try {
            // Usually already known from the card, so the download starts at once.
            val known = foundPatches[artifact.id]?.takeIf { it.ref.isFile && cachedSha(it.ref) == it.sha }
            val (hasPatches, found) = if (known != null) true to known else findPatch(repo, artifact, installed)
            if (found == null) {
                lastPatchMissed = hasPatches
                return@withContext null
            }
            val (ref, sha, patchArtifact) = found
            val downloaded = downloadZip(repo, patchArtifact) { onProgress(it, patchArtifact.sizeBytes) }
            zip = downloaded
            val bytes = ZipFile(downloaded).use { z ->
                val entry = z.getEntry("$sha.kdp")?.takeIf { it.size <= MAX_PATCH_BYTES } ?: return@withContext null
                z.getInputStream(entry).use { it.readBytes() }
            }
            onApplying()
            ApkPatch.apply(ref, bytes, part)
            target.delete()
            if (!part.renameTo(target)) return@withContext null
            Patched(target, patchArtifact.sizeBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The full download takes over; say why the patch was not used.
            lastPatchError = (e.message ?: e.javaClass.simpleName).take(100)
            null
        } finally {
            part.delete()
            zip?.delete()
        }
    }

    /** The build had patches, but none starting from an APK on this phone (the last [tryPatch]). */
    @Volatile var lastPatchMissed: Boolean = false
        private set

    /** Why the last [tryPatch] gave up on a patch it had found. */
    @Volatile var lastPatchError: String? = null
        private set

    class Patched(val apk: File, val patchBytes: Long)

    private data class FoundPatch(val ref: File, val sha: String, val artifact: GhArtifact)

    /** Whether the build has patches at all, and the one that starts from an APK on this phone. */
    private suspend fun findPatch(repo: GitHubRepository, artifact: GhArtifact, installed: List<File>): Pair<Boolean, FoundPatch?> {
        val prefix = ApkPatch.artifactName(artifact.name) + "."
        val patches = repo.artifacts(1).items
            .filter { it.name.startsWith(prefix) && it.runId == artifact.runId && !it.expired }
            .associateBy { it.name.removePrefix(prefix) }
        if (patches.isEmpty()) return false to null
        for (ref in (installed + listCached().map { it.file }).filter { it.isFile && it.canRead() }) {
            val sha = cachedSha(ref)
            val patch = patches[sha.take(16)] ?: continue
            val found = FoundPatch(ref, sha, patch)
            foundPatches[artifact.id] = found
            return true to found
        }
        return true to null
    }

    private val foundPatches = ConcurrentHashMap<Long, FoundPatch>()
    private val shas = ConcurrentHashMap<String, String>()

    /** Hashing an APK takes a moment; the same unchanged file is hashed once. */
    private fun cachedSha(file: File): String =
        shas.getOrPut("${file.path}:${file.length()}:${file.lastModified()}") { ApkPatch.sha256(file) }

    /** Download size of the update when [artifact] can be installed from a patch, else null. */
    suspend fun patchSize(repo: GitHubRepository, artifact: GhArtifact, installed: List<File>): Long? =
        withContext(Dispatchers.IO) {
            try {
                findPatch(repo, artifact, installed).second?.artifact?.sizeBytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null // only a hint on the card
            }
        }

    /** The kept APK of [artifactId], if a complete one is on disk. */
    fun cachedApk(artifactId: Long): File? =
        dir.listFiles()?.firstOrNull { it.isFile && it.length() > 0 && it.name.startsWith("a${artifactId}__") && it.name.endsWith(".apk") }

    /** Every kept APK, newest first. */
    fun listCached(): List<CachedApk> =
        dir.listFiles().orEmpty().mapNotNull { f ->
            val m = NAME.matchEntire(f.name) ?: return@mapNotNull null
            if (!f.isFile || f.length() <= 0) return@mapNotNull null
            CachedApk(m.groupValues[1].toLong(), m.groupValues[2], f, f.length(), f.lastModified())
        }.sortedByDescending { it.modifiedAt }

    /**
     * Retention: the newest [KEEP_LAST] APKs are kept; the rest only after they are older than [maxAgeMs].
     * Temporary files are only removed once they are [STALE_TMP_MS] old, so a download that is running
     * right now is never touched.
     */
    fun cleanOld(maxAgeMs: Long = MAX_AGE_MS, now: Long = System.currentTimeMillis()) {
        val files = dir.listFiles() ?: return
        val keep = listCached().take(KEEP_LAST).map { it.file }.toSet()
        files.forEach { f ->
            val isApk = NAME.matches(f.name)
            when {
                isApk -> if (f !in keep && now - f.lastModified() > maxAgeMs) f.delete()
                // A paused / interrupted download (.part) may be resumed for a day; other temp files are stale quickly.
                now - f.lastModified() > (if (f.name.endsWith(".part")) maxAgeMs else STALE_TMP_MS) -> f.delete()
            }
        }
    }

    fun delete(file: File) { file.delete() }

    /** Message for a failed download / extract: only a real "no space" is reported as a full storage. */
    fun failureMessage(e: java.io.IOException): Int = when {
        e is NotEnoughSpaceException -> R.string.gh_disk_not_enough
        isNoSpace(e) -> R.string.gh_disk_error
        else -> R.string.gh_download_write_failed
    }

    private fun isNoSpace(e: Throwable?): Boolean {
        var c = e
        while (c != null) {
            val m = c.message.orEmpty()
            if (m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true)) return true
            c = c.cause
        }
        return false
    }

    fun deleteAllApks() {
        listCached().forEach { it.file.delete() }
    }

    private fun safeLabel(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.').take(80).ifEmpty { "app" }

    companion object {
        private const val MAX_PATCH_BYTES = 32L * 1024 * 1024
        const val KEEP_LAST = 3
        private const val SPACE_MARGIN = 32L * 1024 * 1024
        const val MAX_AGE_MS = 24L * 60 * 60 * 1000
        private const val STALE_TMP_MS = 15L * 60 * 1000
        private val NAME = Regex("^a(\\d+)__(.+)\\.apk$")
    }
}
