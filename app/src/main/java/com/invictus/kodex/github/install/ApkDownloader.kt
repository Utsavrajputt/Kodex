package com.invictus.kodex.github.install

import com.invictus.kodex.R
import com.invictus.kodex.github.api.GhArtifact
import com.invictus.kodex.github.api.GitHubError
import com.invictus.kodex.github.data.GitHubRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
     * Updates from a patch instead of the full APK: when the build uploaded patches and one of them starts from
     * an APK on the phone (a kept download or one of [installed]), only that small artifact is downloaded and the
     * new APK is rebuilt and checksum-verified. Returns the APK (named like [extract] does) and the patch size,
     * or null when there is no usable patch: the caller then does the normal full download.
     */
    suspend fun tryPatch(repo: GitHubRepository, artifact: GhArtifact, installed: List<File>): Patched? =
        withContext(Dispatchers.IO) {
            val target = File(dir, "a${artifact.id}__${safeLabel(artifact.name)}.apk")
            val part = File(dir, target.name + ".patching")
            var zip: File? = null
            try {
                val wanted = ApkPatch.artifactName(artifact.name)
                val patches = repo.artifacts(1).items.firstOrNull { it.name == wanted && it.runId == artifact.runId && !it.expired }
                    ?: return@withContext null
                val refs = (listCached().map { it.file } + installed).filter { it.isFile && it.canRead() }
                if (refs.isEmpty()) return@withContext null
                val downloaded = downloadZip(repo, patches) {}
                zip = downloaded
                var found: Pair<File, ByteArray>? = null
                ZipFile(downloaded).use { z ->
                    for (ref in refs) {
                        val entry = z.getEntry(ApkPatch.sha256(ref) + ".kdp") ?: continue
                        if (entry.size > MAX_PATCH_BYTES) continue
                        found = ref to z.getInputStream(entry).use { it.readBytes() }
                        break
                    }
                }
                val (ref, patch) = found ?: return@withContext null
                ApkPatch.apply(ref, patch, part)
                target.delete()
                if (!part.renameTo(target)) return@withContext null
                Patched(target, patch.size.toLong())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null // the full download takes over and reports its own errors
            } finally {
                part.delete()
                zip?.delete()
            }
        }

    class Patched(val apk: File, val patchBytes: Long)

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
