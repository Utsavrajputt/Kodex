package com.invictus.kodex.core.zipapply

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ZipUndoInfo(val root: String, val zipName: String, val head: String, val paths: List<String>)

/**
 * Writes a set of [ZipChange]s with a backup of every touched file, and takes back the last apply.
 * Only one level of undo is kept, in [dir] (app-private storage).
 */
class ZipUndoStore(private val dir: File) {
    private val last = File(dir, "last")
    private val next = File(dir, "next")

    /** All or nothing: a failed write puts every file back and keeps the previous undo. */
    fun apply(root: File, zipName: String, head: String, changes: List<ZipChange>) {
        // Checked right before writing: a file edited since the review must not be overwritten silently.
        for (c in changes) {
            val file = ZipApplyEngine.target(root, c.path)
            val now = if (file.isFile) file.readBytes() else null
            if (ZipApplyEngine.sha(now) != ZipApplyEngine.sha(c.old)) {
                throw ZipApplyException("${c.path} changed after the review. Review again.")
            }
        }
        next.deleteRecursively()
        next.mkdirs()

        val written = LinkedHashMap<String, ByteArray?>()
        for (c in changes) {
            when (c.kind) {
                ZipChangeKind.CREATE, ZipChangeKind.MODIFY -> written[c.path] = c.new
                ZipChangeKind.DELETE -> written[c.path] = null
                ZipChangeKind.RENAME -> {
                    written[c.path] = null
                    written[c.toPath!!] = c.new
                }
            }
        }

        val entries = JSONArray()
        written.entries.forEachIndexed { i, (path, bytes) ->
            val file = ZipApplyEngine.target(root, path)
            val existed = file.isFile
            if (existed) file.copyTo(File(next, "$i.bak"), overwrite = true)
            entries.put(
                JSONObject().put("path", path).put("existed", existed).put("backup", "$i.bak")
                    .put("after", ZipApplyEngine.sha(bytes)),
            )
        }
        File(next, META).writeText(
            JSONObject().put("root", root.path).put("zip", zipName).put("head", head).put("entries", entries).toString(),
        )

        try {
            // Deletions first, so a rename that only changes letter case does not delete the new file.
            written.filterValues { it == null }.keys.forEach { path ->
                val file = ZipApplyEngine.target(root, path)
                if (file.exists() && !file.delete()) throw ZipApplyException("Could not delete $path")
            }
            written.forEach { (path, bytes) ->
                if (bytes == null) return@forEach
                val file = ZipApplyEngine.target(root, path)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
        } catch (e: Exception) {
            restore(next, onlyUnchanged = false)
            next.deleteRecursively()
            throw e
        }
        last.deleteRecursively()
        if (!next.renameTo(last)) throw ZipApplyException("Applied, but the undo copy could not be saved")
    }

    fun info(): ZipUndoInfo? = runCatching {
        val o = JSONObject(File(last, META).readText())
        val a = o.getJSONArray("entries")
        ZipUndoInfo(
            o.getString("root"), o.getString("zip"), o.getString("head"),
            List(a.length()) { a.getJSONObject(it).getString("path") },
        )
    }.getOrNull()

    /** Returns the files left alone because they were edited after the apply. */
    fun undo(): List<String> {
        val skipped = restore(last, onlyUnchanged = true)
        clear()
        return skipped
    }

    fun clear() {
        last.deleteRecursively()
    }

    private fun restore(from: File, onlyUnchanged: Boolean): List<String> {
        val o = JSONObject(File(from, META).readText())
        val root = File(o.getString("root"))
        val a = o.getJSONArray("entries")
        val skipped = ArrayList<String>()
        val entries = List(a.length()) { a.getJSONObject(it) }
        // Remove what the apply added before putting old files back (case-only renames again).
        for (e in entries.sortedBy { it.getBoolean("existed") }) {
            val path = e.getString("path")
            val file = ZipApplyEngine.target(root, path)
            if (onlyUnchanged) {
                val now = if (file.isFile) file.readBytes() else null
                if (ZipApplyEngine.sha(now) != e.getString("after")) {
                    skipped += path
                    continue
                }
            }
            if (e.getBoolean("existed")) {
                file.parentFile?.mkdirs()
                File(from, e.getString("backup")).copyTo(file, overwrite = true)
            } else if (file.isFile) {
                file.delete()
                var parent = file.parentFile
                while (parent != null && parent != root.canonicalFile && parent.list()?.isEmpty() == true) {
                    parent.delete()
                    parent = parent.parentFile
                }
            }
        }
        return skipped
    }

    private companion object {
        const val META = "meta.json"
    }
}
