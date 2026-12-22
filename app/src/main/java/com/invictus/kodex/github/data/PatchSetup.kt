package com.invictus.kodex.github.data

import android.content.res.AssetManager
import java.io.File

/**
 * Turns patch updates on or off for a project by editing its local workflow files: after every step that
 * uploads an APK artifact the chosen variants get (or lose) a step running the `apk-patch` action, which is copied into the
 * project from this app's assets (the same files as Kodex's `.github/actions`). Nothing is committed here.
 */
object PatchSetup {
    private const val ACTION_DIR = ".github/actions/apk-patch"
    private val DASH = Regex("""^(\s*)-\s""")
    private val USES_UPLOAD = Regex("""^\s*(-\s+)?uses:\s*actions/upload-artifact@""")
    private val USES_PATCH = Regex("""^\s*(-\s+)?uses:\s*\S*/apk-patch(@\S+)?\s*$""")
    private val PERMISSIONS = Regex("""^(\s*)permissions:\s*$""")

    private class Step(val start: Int, val end: Int, val indent: Int, val lines: List<String>) {
        fun value(key: String): String? {
            val r = Regex("""^\s*(?:-\s+)?$key:\s*(.+?)\s*$""")
            return lines.firstNotNullOfOrNull { r.find(it)?.groupValues?.get(1) }
        }

        /** A key of the `with:` block. */
        fun input(key: String): String? {
            val at = lines.indexOfFirst { it.trim() == "with:" }
            if (at < 0) return null
            val r = Regex("""^\s*$key:\s*(.+?)\s*$""")
            val depth = indentOf(lines[at])
            return lines.drop(at + 1).takeWhile { it.isBlank() || indentOf(it) > depth }
                .firstNotNullOfOrNull { r.find(it)?.groupValues?.get(1) }
        }
    }

    private fun indentOf(line: String) = line.length - line.trimStart().length

    private fun steps(lines: List<String>): List<Step> = lines.indices.mapNotNull { i ->
        val indent = DASH.find(lines[i])?.groupValues?.get(1)?.length ?: return@mapNotNull null
        var end = i + 1
        while (end < lines.size && (lines[end].isBlank() || indentOf(lines[end]) > indent)) end++
        while (lines[end - 1].isBlank()) end--
        Step(i, end, indent, lines.subList(i, end))
    }

    private fun isPatch(s: Step) = s.lines.any { USES_PATCH.containsMatchIn(it) }

    private fun workflows(project: File): List<File> =
        File(project, ".github/workflows").listFiles { f -> f.isFile && (f.extension == "yml" || f.extension == "yaml") }
            ?.sortedBy { it.name } ?: emptyList()

    private fun read(f: File): List<String> = f.readText().replace("\r\n", "\n").split("\n")

    /** An APK artifact a workflow uploads ([name] as written in the YAML), and whether it gets patches. */
    data class Upload(val name: String, val enabled: Boolean)

    private fun apkUploads(all: List<Step>): List<Step> = all.filter { s ->
        val path = s.input("path")
        s.lines.any { USES_UPLOAD.containsMatchIn(it) } && s.input("name") != null &&
            path != null && path != "|" && path.contains("apk", ignoreCase = true)
    }

    private fun patchedNames(all: List<Step>): Set<String> = all.filter(::isPatch).mapNotNull { it.input("name") }.toSet()

    /** Every APK upload (each variant) of the project's workflows. */
    fun uploads(project: File): List<Upload> {
        val out = LinkedHashMap<String, Boolean>()
        for (f in workflows(project)) {
            val all = steps(runCatching { read(f) }.getOrNull() ?: continue)
            val patched = patchedNames(all)
            for (s in apkUploads(all)) {
                val name = s.input("name")!!
                out[name] = (out[name] ?: false) || name in patched
            }
        }
        return out.map { Upload(it.key, it.value) }
    }

    /** Makes exactly the uploads in [selected] get patches; returns how many workflow files changed. */
    fun apply(project: File, selected: Set<String>, assets: AssetManager): Int {
        var changed = 0
        var added = false
        for (f in workflows(project)) {
            val before = read(f)
            val out = remove(before, keep = selected).toMutableList()
            val all = steps(out)
            val patched = patchedNames(all)
            val add = apkUploads(all).filter { it.input("name") in selected && it.input("name") !in patched }
            // Bottom up, so the earlier positions stay valid.
            for (s in add.asReversed()) {
                val i = " ".repeat(s.indent)
                out.addAll(
                    s.end,
                    listOfNotNull(
                        "",
                        "$i# kodex-patch:start",
                        "$i- name: Update patches",
                        s.value("if")?.let { "$i  if: $it" },
                        "$i  continue-on-error: true",
                        "$i  uses: ./$ACTION_DIR",
                        "$i  with:",
                        "$i    name: ${s.input("name")}",
                        "$i    apk: ${s.input("path")}",
                        "$i# kodex-patch:end",
                    ),
                )
            }
            if (add.isNotEmpty()) {
                allowArtifactRead(out)
                added = true
            }
            if (out != before) {
                f.writeText(out.joinToString("\n"))
                changed++
            }
        }
        if (added) copyAction(project, assets)
        return changed
    }

    /** The action lists earlier builds, so every `permissions:` block needs `actions: read`. */
    private fun allowArtifactRead(lines: MutableList<String>) {
        for (i in lines.indices.reversed()) {
            val depth = PERMISSIONS.find(lines[i])?.groupValues?.get(1)?.length ?: continue
            val block = lines.drop(i + 1).takeWhile { it.isBlank() || indentOf(it) > depth }
            if (block.any { it.trim().startsWith("actions:") }) continue
            val child = block.firstOrNull { it.isNotBlank() }?.let { indentOf(it) } ?: (depth + 2)
            lines.add(i + 1, " ".repeat(child) + "actions: read # kodex-patch")
        }
    }

    private fun copyAction(project: File, assets: AssetManager) {
        val dir = File(project, ACTION_DIR).apply { mkdirs() }
        for (name in listOf("action.yml", "make_patch.py")) {
            assets.open("apk-patch/$name").use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
    }

    /** [lines] without the patch steps of uploads that are not in [keep] (our permission line goes with the last one). */
    private fun remove(lines: List<String>, keep: Set<String>): List<String> {
        val all = steps(lines).filter(::isPatch)
        val gone = all.filter { it.input("name") !in keep }
        if (gone.isEmpty()) return lines
        val drop = HashSet<Int>()
        for (s in gone) {
            drop += s.start until s.end
            var up = s.start - 1
            while (up >= 0 && lines[up].trim().startsWith("#") && lines[up].contains("patch", ignoreCase = true)) drop += up--
            if (s.end < lines.size && lines[s.end].trim() == "# kodex-patch:end") drop += s.end
            // The blank line that came with the step.
            if (up >= 0 && lines[up].isBlank()) drop += up
        }
        if (gone.size == all.size) lines.forEachIndexed { i, l -> if (l.trim().endsWith("# kodex-patch")) drop += i }
        return lines.filterIndexed { i, _ -> i !in drop }
    }
}
