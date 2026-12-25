package com.invictus.kodex.core.zipapply

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** A file or folder inside a zip. [path] has no trailing slash. */
data class ZipNode(val path: String, val isDir: Boolean, val size: Long) {
    val name: String get() = path.substringAfterLast('/')
    val parent: String get() = path.substringBeforeLast('/', "")
}

/** [text] or [image] is set; both null means the file cannot be previewed. */
class ZipPreview(val name: String, val text: String?, val image: ByteArray?)

/** Read-only browsing and extraction of any zip. Unsafe paths are left out. */
class ZipExplore(file: File) : Closeable {
    private val zip = ZipFile(file)
    private val entries = LinkedHashMap<String, ZipEntry>()

    /** Folders first, then by name; folders the zip only implies are filled in. */
    val nodes: List<ZipNode>

    init {
        val all = HashMap<String, ZipNode>()
        for (e in zip.entries()) {
            val path = e.name.removePrefix("./").trimEnd('/')
            if (path.split('/').any { it.isEmpty() || it == "." || it == ".." } || path.startsWith("__MACOSX")) continue
            var dir = path.substringBeforeLast('/', "")
            while (dir.isNotEmpty() && dir !in all) {
                all[dir] = ZipNode(dir, true, 0)
                dir = dir.substringBeforeLast('/', "")
            }
            all[path] = ZipNode(path, e.isDirectory, e.size.coerceAtLeast(0))
            if (!e.isDirectory) entries[path] = e
            if (all.size > MAX_ENTRIES) throw ZipApplyException("Zip has too many files")
        }
        nodes = all.values.sortedWith(compareBy<ZipNode>({ !it.isDir }, { it.name.lowercase() }))
    }

    fun preview(node: ZipNode): ZipPreview {
        val entry = entries[node.path] ?: return ZipPreview(node.name, null, null)
        val image = node.name.substringAfterLast('.').lowercase() in IMAGES
        val limit = if (image) MAX_IMAGE else MAX_TEXT
        val out = ByteArrayOutputStream()
        zip.getInputStream(entry).use { input ->
            val buf = ByteArray(16 * 1024)
            while (out.size() <= limit) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        val bytes = out.toByteArray()
        return when {
            image -> ZipPreview(node.name, null, bytes.takeIf { it.size <= limit })
            bytes.take(8_000).contains(0.toByte()) -> ZipPreview(node.name, null, null)
            else -> ZipPreview(node.name, String(bytes, 0, minOf(bytes.size, limit), Charsets.UTF_8), null)
        }
    }

    /** Extracts [selected] files and folders (all when empty) into a fresh folder under [parent]. */
    fun extract(selected: Set<String>, parent: File, name: String): Pair<File, Int> {
        var dir = File(parent, name)
        var n = 2
        while (dir.exists()) dir = File(parent, "$name (${n++})")
        if (!dir.mkdirs()) throw ZipApplyException("Could not create ${dir.path}")
        val root = dir.canonicalPath + File.separator
        var count = 0
        var total = 0L
        for ((path, entry) in entries) {
            if (selected.isNotEmpty() && selected.none { path == it || path.startsWith("$it/") }) continue
            val out = File(dir, path)
            if (!out.canonicalPath.startsWith(root)) continue
            out.parentFile?.mkdirs()
            zip.getInputStream(entry).use { input ->
                out.outputStream().use { stream ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > MAX_EXTRACT) throw ZipApplyException("Zip is too large")
                        stream.write(buf, 0, read)
                    }
                }
            }
            count++
        }
        return dir to count
    }

    override fun close() = zip.close()

    private companion object {
        const val MAX_ENTRIES = 20_000
        const val MAX_TEXT = 100 * 1024
        const val MAX_IMAGE = 10 * 1024 * 1024
        const val MAX_EXTRACT = 2L * 1024 * 1024 * 1024
        val IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    }
}
