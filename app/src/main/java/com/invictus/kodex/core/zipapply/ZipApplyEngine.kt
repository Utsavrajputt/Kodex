package com.invictus.kodex.core.zipapply

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Optional `kodex-apply.json` inside the zip: what a plain "overwrite these files" zip cannot say. */
data class ZipManifest(
    val commit: String? = null,
    val delete: List<String> = emptyList(),
    val rename: List<Pair<String, String>> = emptyList(),
)

class ZipContents(val name: String, val files: Map<String, ByteArray>, val manifest: ZipManifest)

enum class ZipChangeKind { CREATE, MODIFY, DELETE, RENAME }

/** One change against the project on disk. [old] is what was there when it was planned, [new] what will be written. */
class ZipChange(
    val kind: ZipChangeKind,
    val path: String,
    val toPath: String?,
    val old: ByteArray?,
    val new: ByteArray?,
) {
    val paths: List<String> get() = listOfNotNull(path, toPath)
}

class ZipPlan(val changes: List<ZipChange>, val unchanged: Int)

data class ZipTarget(val index: Int, val strip: String, val score: Double)

class ZipApplyException(message: String) : IOException(message)

/** Pure zip -> project logic (no Android types): reading, project guessing, planning. */
object ZipApplyEngine {
    const val MANIFEST_NAME = "kodex-apply.json"
    private const val MAX_FILES = 2_000
    private const val MAX_FILE_BYTES = 20 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024

    fun read(input: InputStream, name: String): ZipContents {
        val raw = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.removePrefix("./")
                if (entry.isDirectory || path.startsWith("__MACOSX/") || path.endsWith(".DS_Store")) continue
                checkSafe(path)
                val out = ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    if (out.size() + n > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES) throw ZipApplyException("Zip is too large")
                    out.write(buf, 0, n)
                }
                raw[path] = out.toByteArray()
                if (raw.size > MAX_FILES) throw ZipApplyException("Zip has too many files")
            }
        }
        val manifestPath = raw.keys
            .filter { it.substringAfterLast('/') == MANIFEST_NAME && it.count { c -> c == '/' } <= 1 }
            .minByOrNull { it.length }
        val manifest = manifestPath?.let { parseManifest(String(raw.getValue(it), Charsets.UTF_8)) } ?: ZipManifest()
        if (manifestPath != null) raw.remove(manifestPath)
        if (raw.isEmpty() && manifest.delete.isEmpty() && manifest.rename.isEmpty()) {
            throw ZipApplyException("Zip has nothing to apply")
        }
        return ZipContents(name, raw, manifest)
    }

    private fun parseManifest(text: String): ZipManifest = try {
        val o = JSONObject(text)
        val delete = o.optJSONArray("delete")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
        val rename = o.optJSONArray("rename")?.let { a ->
            List(a.length()) { a.getJSONObject(it).let { r -> r.getString("from") to r.getString("to") } }
        }.orEmpty()
        ZipManifest(o.optString("commit").trim().ifEmpty { null }, delete, rename)
    } catch (e: org.json.JSONException) {
        throw ZipApplyException("$MANIFEST_NAME is not valid: ${e.message}")
    }

    /** Rejects anything that could land outside the project or inside `.git`. */
    fun checkSafe(path: String) {
        val bad = path.isEmpty() || path.startsWith("/") || path.contains('\\') || path.contains('\u0000') ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." || it.equals(".git", ignoreCase = true) }
        if (bad) throw ZipApplyException("Unsafe path in zip: $path")
    }

    fun target(root: File, path: String): File {
        checkSafe(path)
        val canonicalRoot = root.canonicalFile
        val file = File(canonicalRoot, path).canonicalFile
        // Canonical form also resolves symlinks, so a link pointing outside (or into .git) is caught here.
        if (!file.path.startsWith(canonicalRoot.path + File.separator)) throw ZipApplyException("Path leaves the project: $path")
        val rel = file.path.substring(canonicalRoot.path.length + 1)
        if (rel.split(File.separatorChar).any { it.equals(".git", ignoreCase = true) }) {
            throw ZipApplyException("Path points into .git: $path")
        }
        return file
    }

    /** The folder every entry sits in (`Project/`), or "" when there is none. */
    private fun commonRoot(paths: Collection<String>): String {
        val first = paths.firstOrNull()?.substringBefore('/', "").orEmpty()
        return if (first.isNotEmpty() && paths.all { it.startsWith("$first/") }) "$first/" else ""
    }

    private fun allPaths(c: ZipContents): List<String> =
        c.files.keys.toList() + c.manifest.delete + c.manifest.rename.map { it.first }

    /** How well [c] fits [root], and whether the zip's top folder has to be stripped to get there. */
    fun fit(c: ZipContents, root: File): Pair<String, Double> {
        val paths = allPaths(c)
        val common = commonRoot(c.files.keys)
        val options = if (common.isEmpty()) listOf("") else listOf(common, "")
        return options.map { strip ->
            var points = 0
            for (p in paths) {
                val rel = p.removePrefix(strip)
                if (File(root, rel).isFile) points += 3
                else if (rel.contains('/') && File(root, rel.substringBeforeLast('/')).isDirectory) points += 1
            }
            var score = if (paths.isEmpty()) 0.0 else points / (3.0 * paths.size)
            if (strip.isNotEmpty() && strip.dropLast(1).equals(root.name, ignoreCase = true)) score += 2.0
            strip to score
        }.maxByOrNull { it.second }!!
    }

    /** Best project for this zip, from its file name, its top folder and the paths that already exist. */
    fun guess(c: ZipContents, projects: List<File>): ZipTarget? {
        val zipName = norm(c.name.removeSuffix(".zip").removeSuffix(".kodex"))
        return projects.mapIndexed { i, dir ->
            val (strip, score) = fit(c, dir)
            val project = norm(dir.name)
            val named = if (project.length >= 3 && zipName.contains(project)) 1.0 else 0.0
            ZipTarget(i, strip, score + named)
        }.filter { it.score > 0.0 }.maxByOrNull { it.score }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun plan(c: ZipContents, root: File, strip: String): ZipPlan {
        fun rel(p: String) = p.removePrefix(strip)
        val incoming = LinkedHashMap<String, ByteArray>()
        c.files.forEach { (p, bytes) -> incoming[rel(p)] = bytes }
        val changes = ArrayList<ZipChange>()
        val claimed = HashSet<String>()
        var unchanged = 0

        fun read(path: String): ByteArray? {
            val f = target(root, path)
            if (f.isDirectory) throw ZipApplyException("A folder is in the way: $path")
            return if (f.isFile) f.readBytes() else null
        }

        for ((fromRaw, toRaw) in c.manifest.rename) {
            val from = rel(fromRaw)
            val to = rel(toRaw)
            val old = read(from) ?: continue // already renamed
            if (from == to || from in claimed || to in claimed) continue
            val new = incoming.remove(to) ?: old
            read(to) // refuses a folder at the destination
            changes += ZipChange(ZipChangeKind.RENAME, from, to, old, new)
            claimed += from
            claimed += to
        }
        for ((path, bytes) in incoming) {
            if (path in claimed) continue
            val old = read(path)
            when {
                old == null -> changes += ZipChange(ZipChangeKind.CREATE, path, null, null, bytes)
                old.contentEquals(bytes) -> unchanged++
                else -> changes += ZipChange(ZipChangeKind.MODIFY, path, null, old, bytes)
            }
            claimed += path
        }
        for (raw in c.manifest.delete) {
            val path = rel(raw)
            if (path in claimed) continue
            val old = read(path) ?: continue
            changes += ZipChange(ZipChangeKind.DELETE, path, null, old, null)
            claimed += path
        }
        return ZipPlan(changes, unchanged)
    }

    fun sha(bytes: ByteArray?): String =
        if (bytes == null) "" else MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
