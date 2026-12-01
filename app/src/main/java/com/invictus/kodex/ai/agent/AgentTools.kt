package com.invictus.kodex.ai.agent

import com.invictus.kodex.ai.Redactor
import com.invictus.kodex.ai.edit.EditApplier
import com.invictus.kodex.ai.edit.TextEdit
import com.invictus.kodex.ai.provider.ToolCall
import com.invictus.kodex.ai.provider.ToolSpec
import java.io.File
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent's tools. Reads (list/read/search) run immediately; writes (edit/create/delete) only STAGE
 * changes into [pending] -- the user reviews and applies them. Every path is sandboxed by [ProjectFiles].
 */
class AgentTools(
    private val files: ProjectFiles,
    private val pending: PendingChanges,
    /** Image tools (generate_image / render_svg); null disables them. */
    private val images: ImageToolbox? = null,
    /** Auto-apply mode: writes a staged change straight to disk; true when written, false to leave it staged for review. */
    private val autoCommit: (suspend (FileChange) -> Boolean)? = null,
    /** Per-project memory (kept in app storage); null disables the save_memory tool. */
    private val memory: ProjectMemory.Store? = null,
    /** Git read tools plus local commit / tag; null when the project is not a git repository. */
    private val git: AgentGit? = null,
) {

    data class Outcome(val text: String, val isError: Boolean = false)

    val specs: List<ToolSpec> get() = baseSpecs + fsSpecs() + memorySpecs() + gitSpecs() + imageSpecs()

    private val baseSpecs: List<ToolSpec> = listOf(
        ToolSpec(
            "list_files",
            "List files and folders in the project (names and sizes). Use it to explore the structure.",
            schema(
                "path" to str("Folder relative to the project root; empty for the root."),
                "depth" to int("How many levels to show (1-6, default 2)."),
            ),
        ),
        ToolSpec(
            "read_file",
            "Read a text file with line numbers. Long files are cut at $MAX_LINES lines; use start_line/end_line to page. " +
                "The 'N| ' line-number prefix is NOT part of the file.",
            schema(
                "path" to str("File path relative to the project root."),
                "start_line" to int("First line to read (1-based, default 1)."),
                "end_line" to int("Last line to read."),
                required = listOf("path"),
            ),
        ),
        ToolSpec(
            "search",
            "Search file contents across the whole project. Returns 'path:line: text' matches.",
            schema(
                "query" to str("Text to find (or a regex when regex is true)."),
                "regex" to bool("Treat query as a regular expression."),
                "case_sensitive" to bool("Match case (default false)."),
                "path_glob" to str("Only search paths matching this glob, e.g. '*.kt' or 'app/src/**'."),
                "max_results" to int("Maximum matches to return (default 40, max 100)."),
                required = listOf("query"),
            ),
        ),
        ToolSpec(
            "edit_file",
            "Stage edits to an existing file as exact search/replace blocks, applied in order. Each 'search' must match the " +
                "file text exactly ONCE (include enough surrounding lines to be unique) and must not contain line-number prefixes. " +
                "Depending on the user's setting the edit is written right away or staged for their review; the tool result says which.",
            JSONObject().put("type", "object")
                .put(
                    "properties",
                    JSONObject()
                        .put("path", str("File path relative to the project root."))
                        .put(
                            "edits",
                            JSONObject().put("type", "array").put("description", "Ordered search/replace blocks.").put(
                                "items",
                                JSONObject().put("type", "object").put(
                                    "properties",
                                    JSONObject()
                                        .put("search", str("Exact existing text to replace."))
                                        .put("replace", str("Replacement text (may be empty to delete).")),
                                ).put("required", JSONArray(listOf("search", "replace"))),
                            ),
                        )
                        .put("explanation", str("One short sentence describing the change.")),
                )
                .put("required", JSONArray(listOf("path", "edits"))),
        ),
        ToolSpec(
            "create_file",
            "Create a new file with the given full content. Fails if the file already exists (use edit_file). Written right away or staged for review, depending on the user's setting; the tool result says which.",
            schema(
                "path" to str("New file path relative to the project root."),
                "content" to str("Full file content."),
                required = listOf("path", "content"),
            ),
        ),
        ToolSpec(
            "delete_file",
            "Delete a text file. Done right away or staged for review, depending on the user's setting; the tool result says which.",
            schema("path" to str("File path relative to the project root."), required = listOf("path")),
        ),
    )

    /** Rename/move, copy, folders and archives: work on any file type, binary included. */
    private fun fsSpecs(): List<ToolSpec> = listOf(
        ToolSpec(
            "move_file",
            "Rename or move a file or folder (binary files such as .zip included). The destination must not exist; missing parent folders are created. " +
                "To rename, keep the folder and change only the name. Done right away or staged for review, depending on the user's setting; the tool result says which.",
            schema(
                "from" to str("Existing path relative to the project root."),
                "to" to str("New path relative to the project root."),
                required = listOf("from", "to"),
            ),
        ),
        ToolSpec(
            "copy_file",
            "Copy a file or folder (recursively) to a new path that must not exist yet.",
            schema(
                "from" to str("Existing path relative to the project root."),
                "to" to str("New path relative to the project root."),
                required = listOf("from", "to"),
            ),
        ),
        ToolSpec(
            "create_folder",
            "Create a folder (and any missing parents). Fails if it already exists.",
            schema("path" to str("Folder path relative to the project root."), required = listOf("path")),
        ),
        ToolSpec(
            "delete_folder",
            "Delete a folder and everything in it. It is moved to a trash folder, so the user can undo it. Use delete_file for single files.",
            schema("path" to str("Folder path relative to the project root."), required = listOf("path")),
        ),
        ToolSpec(
            "extract_archive",
            "Extract a .zip, .jar, .aar, .apk, .7z or .rar file into a new folder (it never overwrites). Default destination: a folder named after the archive, next to it.",
            schema(
                "path" to str("Archive path relative to the project root."),
                "to" to str("Optional destination folder (must not exist yet)."),
                required = listOf("path"),
            ),
        ),
    )

    private fun memorySpecs(): List<ToolSpec> {
        if (memory == null) return emptyList()
        return listOf(
            ToolSpec(
                "save_memory",
                "Save or remove short notes in persistent memory, which is shown to you at the start of every future chat. " +
                    "Two scopes: 'project' (default) for this project only: conventions, architecture decisions, how to build/test, recurring pitfalls; " +
                    "'global' for facts about the user that are not tied to any project and apply everywhere: their name, language, how they like answers, coding style, tools they use. " +
                    "Durable facts only; not one-off task details or anything you can re-read from the code. Never save secrets. Written immediately; no review needed.",
                JSONObject().put("type", "object")
                    .put(
                        "properties",
                        JSONObject()
                            .put("scope", JSONObject().put("type", "string").put("enum", JSONArray().put("project").put("global")).put("description", "'project' (default) or 'global' (about the user, applies to every project)."))
                            .put("add", strArray("Notes to add. One short, self-contained sentence each."))
                            .put("remove", strArray("Text fragments (3+ chars) of existing notes to delete because they are outdated or wrong.")),
                    )
                    .put("required", JSONArray()),
            ),
        )
    }

    private fun gitSpecs(): List<ToolSpec> {
        if (git == null) return emptyList()
        return listOf(
            ToolSpec("git_status", "Current branch and which files are changed, staged or untracked.", schema()),
            ToolSpec(
                "git_log",
                "Recent commits, newest first (short id, date, author, message). Use it to summarize what changed, e.g. for a changelog or release notes. " +
                    "Pass since='last_tag' (or a tag name) to list only the commits made after that tag.",
                schema(
                    "max" to int("How many commits (1-200, default 30)."),
                    "path" to str("Only commits touching this file or folder."),
                    "since" to str("A tag name, or 'last_tag' for the most recent tag: only commits after it."),
                ),
            ),
            ToolSpec(
                "git_show",
                "One commit: full message, changed files and line counts. Pass 'path' to also get that file's diff in the commit.",
                schema("commit" to str("Commit id or short id."), "path" to str("Optional file whose diff to include."), required = listOf("commit")),
            ),
            ToolSpec("git_diff", "Uncommitted changes as a diff: unstaged by default, or the staged ones with staged=true.", schema("staged" to str("'true' for staged changes."))),
            ToolSpec("git_tags", "List tags, newest first.", schema()),
            ToolSpec(
                "git_commit",
                "Create a LOCAL commit. Only when the user asks you to commit. Pass the files to include in 'paths', or all_changes='true' for everything changed. " +
                    "Write a clear message (short subject line, optional body). Never pushes.",
                schema(
                    "message" to str("Commit message."),
                    "paths" to strArray("Files to stage and commit, relative to the project root."),
                    "all_changes" to str("'true' to stage and commit every changed file."),
                    required = listOf("message"),
                ),
            ),
            ToolSpec("git_reflog", "HEAD's reflog: every place HEAD has been (commits, switches, resets, merges), newest first. Use it to explain what happened or find a lost commit. Read-only.", schema("max" to int("How many entries (1-100, default 30)."))),
            ToolSpec(
                "git_stage",
                "Stage files for the next commit. Only when the user asks. The user is asked to confirm.",
                schema("paths" to strArray("Files to stage, relative to the project root."), "all_changes" to str("'true' to stage every changed file.")),
            ),
            ToolSpec(
                "git_unstage",
                "Unstage files (keeps the changes in the working files). Only when the user asks. The user is asked to confirm.",
                schema("paths" to strArray("Files to unstage."), "all_changes" to str("'true' to unstage everything.")),
            ),
            ToolSpec(
                "git_discard",
                "PERMANENTLY discard uncommitted changes in files (untracked files are deleted). Only when the user clearly asks. The user is asked to confirm. Cannot be undone, so read git_status first and name the exact files.",
                schema("paths" to strArray("Files whose changes to discard."), "all_changes" to str("'true' to discard every uncommitted change.")),
            ),
            ToolSpec(
                "git_tag",
                "Create a LOCAL annotated tag on the current commit (for example v3.0.0). Only when the user asks. Never pushes.",
                schema("name" to str("Tag name."), "message" to str("Optional tag message."), required = listOf("name")),
            ),
        )
    }

    private fun imageSpecs(): List<ToolSpec> {
        val box = images ?: return emptyList()
        val out = ArrayList<ToolSpec>()
        if (box.canRaster) {
            out += ToolSpec(
                "generate_image",
                "Create a normal, rich image with the image model, like ChatGPT / Nano Banana: photos, illustrations, 3D or glossy renders, logos, app icons. " +
                    "This is the DEFAULT for any picture request; also edits / restyles a picture the user attached. " +
                    "The result is shown to the user in the chat with Save and \"Use as app icon\" buttons; nothing is written to the project until they press it.",
                schema(
                    "prompt" to str("Detailed description: subject, style, colours, mood, composition. For edits, say exactly what to change and what to keep."),
                    "purpose" to str("'app_icon' for a launcher icon (adds icon design rules), or 'image' (default)."),
                    "title" to str("Short title for the result card, e.g. 'Kodex app icon'."),
                    "use_reference" to str("'attached' = edit the photo the user attached; 'last_generated' = refine the previous generated image; 'none' (default) = create from scratch."),
                    required = listOf("prompt"),
                ),
            )
        }
        out += ToolSpec(
            "render_svg",
            "Draw vector art as SVG. Use ONLY when the user explicitly asks for SVG or vector artwork" +
                (if (box.canRaster) "; for every other picture use generate_image. " else " or no image model is available. ") +
                "The result is shown as a PNG preview and the SVG source can be saved. The SVG must be complete, self-contained " +
                "(no external images or fonts) and have a viewBox, ideally viewBox=\"0 0 512 512\". If it fails to parse you get the error back: fix it and call again.",
            schema(
                "svg" to str("The full <svg>…</svg> markup."),
                "purpose" to str("'app_icon' for a launcher icon (full-bleed square artwork, key shapes inside the central 60%), or 'image' (default)."),
                "title" to str("Short title for the result card."),
                required = listOf("svg"),
            ),
        )
        out += ToolSpec(
            "trace_image",
            "Convert a raster picture (the photo the user attached, or the last generated image) into an SVG with the on-device VTracer. " +
                "Use it when the user asks to vectorize, trace or convert an image to SVG; it is exact to the source, unlike drawing an SVG by hand. " +
                "quality 1-5 (5 = pixel-exact but a very large SVG, 4 = high detail, 3 = balanced, 1-2 = simplified); colors = palette cap (0 = all colors).",
            schema(
                "source" to str("'attached' = the user's attached image; 'last_generated' = your previous image. Default: attached, else last_generated."),
                "quality" to int("1 to 5, default 4."),
                "colors" to int("Maximum number of colors, e.g. 8 or 16; 0 (default) keeps all colors."),
                "title" to str("Short title for the result card."),
            ),
        )
        return out
    }

    /** Short human label shown as a live step in the chat. */
    fun label(call: ToolCall): String {
        val a = call.args
        val path = a.optString("path")
        return when (call.name) {
            "list_files" -> "Listing ${path.ifBlank { "project" }}"
            "read_file" -> "Reading $path" + (if (a.has("start_line")) " (from line ${a.optInt("start_line")})" else "")
            "search" -> "Searching “${a.optString("query")}”"
            "edit_file" -> "Editing $path"
            "create_file" -> "Creating $path"
            "delete_file" -> "Deleting $path"
            "move_file" -> "Moving ${a.optString("from")} → ${a.optString("to")}"
            "copy_file" -> "Copying ${a.optString("from")} → ${a.optString("to")}"
            "create_folder" -> "Creating folder $path"
            "delete_folder" -> "Deleting folder $path"
            "extract_archive" -> "Extracting $path"
            "save_memory" -> if ((a.optJSONArray("add")?.length() ?: 0) > 0) "Saving to memory" else "Updating memory"
            "git_status" -> "Checking git status"
            "git_log" -> "Reading git history"
            "git_show" -> "Reading commit ${a.optString("commit").take(7)}"
            "git_diff" -> "Reading git diff"
            "git_tags" -> "Reading git tags"
            "git_commit" -> "Committing changes"
            "git_tag" -> "Tagging ${a.optString("name")}"
            "git_reflog" -> "Reading git reflog"
            "git_stage" -> "Staging files"
            "git_unstage" -> "Unstaging files"
            "git_discard" -> "Discarding changes"
            "generate_image" -> "Generating image" + a.optString("title").takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            "render_svg" -> "Drawing SVG" + a.optString("title").takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            "trace_image" -> "Tracing image" + a.optString("title").takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
            else -> call.name
        }
    }

    suspend fun execute(call: ToolCall): Outcome = try {
        val out = run(call)
        if (out.text.length > MAX_RESULT_CHARS) out.copy(text = out.text.take(MAX_RESULT_CHARS) + "\n… output truncated …") else out
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        err("Tool failed: ${e.message}")
    }

    private fun pathList(a: JSONObject): List<String> = a.optJSONArray("paths")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()

    private suspend fun run(call: ToolCall): Outcome = when (call.name) {
        "list_files" -> listFiles(call.args)
        "read_file" -> readFile(call.args)
        "search" -> search(call.args)
        "edit_file" -> editFile(call.args)
        "create_file" -> createFile(call.args)
        "delete_file" -> deleteFile(call.args)
        "move_file" -> stageFsOp(ChangeKind.MOVE, call.args.optString("from"), call.args.optString("to"))
        "copy_file" -> stageFsOp(ChangeKind.COPY, call.args.optString("from"), call.args.optString("to"))
        "create_folder" -> stageFsOp(ChangeKind.MKDIR, call.args.optString("path"), null)
        "delete_folder" -> stageFsOp(ChangeKind.TRASH, call.args.optString("path"), null)
        "extract_archive" -> stageFsOp(ChangeKind.EXTRACT, call.args.optString("path"), call.args.optString("to").takeIf { it.isNotBlank() })
        "save_memory" -> saveMemory(call.args)
        "git_status" -> git?.status() ?: err("This project is not a git repository")
        "git_log" -> git?.log(call.args.optInt("max", 30), call.args.optString("path"), call.args.optString("since")) ?: err("This project is not a git repository")
        "git_show" -> git?.show(call.args.optString("commit"), call.args.optString("path")) ?: err("This project is not a git repository")
        "git_diff" -> git?.diff(call.args.optString("staged").equals("true", true)) ?: err("This project is not a git repository")
        "git_tags" -> git?.tags() ?: err("This project is not a git repository")
        "git_commit" -> git?.commit(
            call.args.optString("message"),
            call.args.optJSONArray("paths")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            call.args.optString("all_changes").equals("true", true),
        ) ?: err("This project is not a git repository")
        "git_reflog" -> git?.reflog(call.args.optInt("max", 30)) ?: err("This project is not a git repository")
        "git_stage" -> git?.stage(pathList(call.args), call.args.optString("all_changes").equals("true", true)) ?: err("This project is not a git repository")
        "git_unstage" -> git?.unstage(pathList(call.args), call.args.optString("all_changes").equals("true", true)) ?: err("This project is not a git repository")
        "git_discard" -> git?.discard(pathList(call.args), call.args.optString("all_changes").equals("true", true)) ?: err("This project is not a git repository")
        "git_tag" -> git?.tag(call.args.optString("name"), call.args.optString("message")) ?: err("This project is not a git repository")
        "generate_image" -> images?.generate(call.args) ?: err("Image tools are not available")
        "render_svg" -> images?.renderSvg(call.args) ?: err("Image tools are not available")
        "trace_image" -> images?.traceImage(call.args) ?: err("Image tools are not available")
        else -> err("Unknown tool: ${call.name}")
    }

    // ---- reads ----

    private fun listFiles(a: JSONObject): Outcome {
        files.only?.let { return Outcome(files.relOf(it)) }
        val dir = files.resolve(a.optString("path")) ?: return err("Path is outside the project")
        if (!dir.isDirectory) return err("Not a directory: ${a.optString("path")}")
        val base = files.relOf(dir).let { if (it == ".") "" else it }
        if (files.isBlocked(base)) return err("Blocked by the user's never-send list: $base")
        val depth = a.optInt("depth", 2).coerceIn(1, 6)
        val lines = ArrayList<String>()
        walk(dir, 0, depth, lines)
        if (lines.isEmpty()) return Outcome("(empty)")
        val truncated = lines.size >= MAX_LIST
        return Outcome(lines.joinToString("\n") + if (truncated) "\n… listing truncated; pass a deeper 'path'." else "")
    }

    private fun walk(dir: File, level: Int, maxDepth: Int, out: MutableList<String>) {
        val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) ?: return
        for (c in children) {
            if (out.size >= MAX_LIST) return
            val rel = files.relOf(c)
            if (files.isBlocked(rel)) continue
            val pad = "  ".repeat(level)
            if (c.isDirectory) {
                if (c.name in ProjectFiles.SKIP_DIRS) continue
                out += "$pad${c.name}/"
                if (level + 1 < maxDepth) walk(c, level + 1, maxDepth, out)
            } else {
                out += "$pad${c.name} (${size(c.length())})"
            }
        }
    }

    private fun size(bytes: Long) = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "${bytes / (1024 * 1024)} MB"
    }

    private suspend fun textOf(rel: String): Effective = when (val eff = pending.effective(rel)) {
        Effective.None -> when (val r = files.read(rel)) {
            is ProjectFiles.Read.Ok -> Effective.Text(r.text)
            is ProjectFiles.Read.Fail -> throw ToolError(r.message)
        }
        else -> eff
    }

    private suspend fun readFile(a: JSONObject): Outcome {
        val path = a.optString("path").takeIf { it.isNotBlank() } ?: return err("Missing 'path'")
        val file = files.resolve(path) ?: return err("Path is outside the project: $path")
        val rel = files.relOf(file)
        val text = when (val eff = try { textOf(rel) } catch (e: ToolError) { return err(e.message.orEmpty()) }) {
            is Effective.Text -> eff.text
            else -> return err("$rel was deleted by a staged change")
        }
        val lines = text.split('\n').let { if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it }
        val total = lines.size
        val start = a.optInt("start_line", 1).coerceAtLeast(1)
        if (total == 0) return Outcome("$rel is empty")
        if (start > total) return err("start_line $start is past the end ($total lines)")
        val end = minOf(a.optInt("end_line", start + MAX_LINES - 1).coerceAtLeast(start), total, start + MAX_LINES - 1)
        val body = (start..end).joinToString("\n") { n -> "$n| ${lines[n - 1].trimEnd('\r')}" }
        val more = if (end < total) "\n… ${total - end} more lines; call again with start_line=${end + 1}." else ""
        return Outcome("$rel (lines $start-$end of $total)\n${Redactor.scrub(body)}$more")
    }

    private suspend fun search(a: JSONObject): Outcome {
        val query = a.optString("query").takeIf { it.isNotEmpty() } ?: return err("Missing 'query'")
        val opts = if (a.optBoolean("case_sensitive", false)) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val regex = try {
            if (a.optBoolean("regex", false)) Regex(query, opts) else Regex(Regex.escape(query), opts)
        } catch (e: Exception) {
            return err("Invalid regex: ${e.message}")
        }
        val glob = a.optString("path_glob")
        val max = a.optInt("max_results", 40).coerceIn(1, 100)
        val deadline = System.nanoTime() + SEARCH_BUDGET_NS
        val hits = ArrayList<String>()
        var filesWithHits = 0
        var scanned = 0
        var timedOut = false
        for (rel in files.index()) {
            if (hits.size >= max) break
            if (System.nanoTime() > deadline) { timedOut = true; break }
            if (glob.isNotBlank() && !Redactor.isExcluded(rel, glob)) continue
            val text = when (val eff = pending.effective(rel)) {
                is Effective.Text -> eff.text
                Effective.Deleted -> continue
                Effective.None -> (files.read(rel) as? ProjectFiles.Read.Ok)?.text ?: continue
            }
            scanned++
            var perFile = 0
            for ((i, line) in text.split('\n').withIndex()) {
                if (regex.containsMatchIn(line)) {
                    if (perFile == 0) filesWithHits++
                    hits += "$rel:${i + 1}: ${Redactor.scrub(line.trim().take(200))}"
                    if (++perFile >= MAX_PER_FILE || hits.size >= max) break
                }
            }
        }
        val summary = "${hits.size} match(es) in $filesWithHits file(s), $scanned file(s) scanned" +
            (if (timedOut) " (stopped early: time limit)" else "") + (if (hits.size >= max) " (limit reached)" else "")
        return Outcome(if (hits.isEmpty()) "No matches. ($summary)" else hits.joinToString("\n") + "\n— $summary")
    }

    // ---- memory ----

    private suspend fun saveMemory(a: JSONObject): Outcome {
        val store = memory ?: return err("Memory is turned off")
        fun list(key: String): List<String> = a.optJSONArray(key)?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
        val add = list("add")
        val remove = list("remove")
        if (add.isEmpty() && remove.isEmpty()) return err("Pass 'add' and/or 'remove'")
        return store.update(add, remove, global = a.optString("scope").equals("global", ignoreCase = true))
    }

    // ---- staged writes ----

    private suspend fun editFile(a: JSONObject): Outcome {
        val path = a.optString("path").takeIf { it.isNotBlank() } ?: return err("Missing 'path'")
        val edits = a.optJSONArray("edits")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { TextEdit(it.optString("search"), it.optString("replace")) }
            }
        }.orEmpty()
        if (edits.isEmpty()) return err("'edits' must contain at least one {search, replace} block")
        val file = files.resolve(path) ?: return err("Path is outside the project: $path")
        val rel = files.relOf(file)
        if (files.isBlocked(rel)) return err("Blocked by the user's never-send list: $rel")
        val current = when (val eff = try { textOf(rel) } catch (e: ToolError) { return err(e.message.orEmpty()) }) {
            is Effective.Text -> eff.text
            else -> return err("$rel was deleted by a staged change")
        }
        val crlf = current.contains("\r\n")
        var work = if (crlf) current.replace("\r\n", "\n") else current
        for ((i, edit) in edits.withIndex()) {
            val e = TextEdit(normalize(edit.search, work), edit.replace)
            when (val r = EditApplier.apply(work, e)) {
                is EditApplier.Outcome.Applied -> work = r.newText
                is EditApplier.Outcome.Conflict ->
                    return err("Edit ${i + 1} failed: ${r.reason}. Nothing was staged; re-read the file and retry with exact text.")
            }
        }
        val result = if (crlf) work.replace("\n", "\r\n") else work
        if (result == current) return err("The edits produce no change")
        pending.stageEdit(rel, current, result, a.optString("explanation"))
        if (commit(rel)) return Outcome("Edited $rel (${edits.size} edit(s) written to the file).")
        return Outcome("Staged ${edits.size} edit(s) to $rel. Not applied yet; the user will review it.")
    }

    /** Models sometimes paste read_file's 'N| ' prefixes into a search block; strip them when that makes it match. */
    private fun normalize(search: String, text: String): String {
        if (text.contains(search)) return search
        val prefix = Regex("""(?m)^\s*\d+\|\s?""")
        val stripped = search.replace(prefix, "")
        return if (stripped != search && text.contains(stripped)) stripped else search
    }

    private suspend fun createFile(a: JSONObject): Outcome {
        val path = a.optString("path").takeIf { it.isNotBlank() } ?: return err("Missing 'path'")
        val content = a.optString("content")
        if (content.length > MAX_CREATE_CHARS) return err("Content too large")
        val file = files.resolve(path) ?: return err("Path is outside the project: $path")
        val rel = files.relOf(file)
        if (rel.isEmpty() || rel == ".") return err("Invalid path")
        if (files.isBlocked(rel)) return err("Blocked by the user's never-send list: $rel")
        val exists = when (pending.effective(rel)) {
            is Effective.Text -> true
            Effective.Deleted -> false
            Effective.None -> file.exists()
        }
        if (exists) return err("$rel already exists; use edit_file")
        if (file.isDirectory) return err("$rel is a directory")
        pending.stageCreate(rel, content, "")
        if (commit(rel)) return Outcome("Created $rel.")
        return Outcome("Staged new file $rel. Not created yet; the user will review it.")
    }

    private suspend fun deleteFile(a: JSONObject): Outcome {
        val path = a.optString("path").takeIf { it.isNotBlank() } ?: return err("Missing 'path'")
        val file = files.resolve(path) ?: return err("Path is outside the project: $path")
        val rel = files.relOf(file)
        if (files.isBlocked(rel)) return err("Blocked by the user's never-send list: $rel")
        val disk = when (val r = files.read(rel)) {
            is ProjectFiles.Read.Ok -> r.text
            is ProjectFiles.Read.Fail -> if (pending.effective(rel) is Effective.Text) "" else return err(r.message)
        }
        pending.stageDelete(rel, disk, "")
        if (commit(rel)) return Outcome("Deleted $rel.")
        return Outcome("Staged deletion of $rel. Not deleted yet; the user will review it.")
    }

    /**
     * Stages a filesystem operation (move/copy/folder/extract) after sandbox and safety checks, then
     * applies it at once in auto-apply mode. [from] is the (first) path, [to] the destination if any.
     */
    private suspend fun stageFsOp(kind: ChangeKind, from: String, to: String?): Outcome {
        if (from.isBlank()) return err("Missing path")
        val src = files.resolve(from) ?: return err("Path is outside the project: $from")
        val srcRel = files.relOf(src)
        if (files.isBlocked(srcRel)) return err("Blocked by the user's never-send list: $srcRel")
        val needsTo = kind == ChangeKind.MOVE || kind == ChangeKind.COPY
        val dstRel = when {
            needsTo -> {
                if (to.isNullOrBlank()) return err("Missing destination")
                val dst = files.resolve(to) ?: return err("Path is outside the project: $to")
                files.relOf(dst)
            }
            kind == ChangeKind.EXTRACT -> files.relOf(files.resolve(to?.takeIf { it.isNotBlank() } ?: freeFolderFor(srcRel)) ?: return err("Path is outside the project: $to"))
            else -> null
        }
        if (dstRel != null && files.isBlocked(dstRel)) return err("Blocked by the user's never-send list: $dstRel")
        val change = FileChange(srcRel, kind, null, null, "", dstRel)
        FsOps.check(files.root, change)?.let { return err(it) }
        pending.stageOp(change)
        val what = describe(change)
        if (commitOp(change)) return Outcome("Done: $what.")
        return Outcome("Staged: $what. Not done yet; the user will review it. Until then keep using the current paths.")
    }

    /** "archive.zip" -> "archive" next to it, or "archive (1)" … when taken. */
    private fun freeFolderFor(archiveRel: String): String {
        val dir = archiveRel.substringBeforeLast('/', "")
        val base = archiveRel.substringAfterLast('/').substringBeforeLast('.')
        fun at(name: String) = if (dir.isEmpty()) name else "$dir/$name"
        var n = 0
        while (true) {
            val name = if (n == 0) base else "$base ($n)"
            if (files.resolve(at(name))?.exists() != true) return at(name)
            n++
        }
    }

    private fun describe(c: FileChange): String = when (c.kind) {
        ChangeKind.MOVE -> "move ${c.path} → ${c.toPath}"
        ChangeKind.COPY -> "copy ${c.path} → ${c.toPath}"
        ChangeKind.MKDIR -> "create folder ${c.path}"
        ChangeKind.TRASH -> "delete folder ${c.path}"
        ChangeKind.EXTRACT -> "extract ${c.path} → ${c.toPath}"
        else -> c.path
    }

    private suspend fun commitOp(change: FileChange): Boolean {
        val write = autoCommit ?: return false
        if (!write(change)) return false
        pending.removeChange(change)
        return true
    }

    /** In auto-apply mode, writes the change just staged for [rel] to disk and unstages it; false = it stays staged. */
    private suspend fun commit(rel: String): Boolean {
        val write = autoCommit ?: return false
        val change = pending.snapshot().firstOrNull { it.path == rel && !it.kind.isFsOp } ?: return false
        if (!write(change)) return false
        pending.remove(rel)
        return true
    }

    private class ToolError(message: String) : Exception(message)

    private fun err(message: String) = Outcome(message, isError = true)

    private companion object {
        const val MAX_LINES = 400
        const val MAX_LIST = 300
        const val MAX_PER_FILE = 8
        const val MAX_RESULT_CHARS = 30_000
        const val MAX_CREATE_CHARS = 500_000
        const val SEARCH_BUDGET_NS = 8_000_000_000L

        fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject =
            JSONObject().put("type", "object")
                .put("properties", JSONObject().also { o -> props.forEach { (k, v) -> o.put(k, v) } })
                .put("required", JSONArray(required))

        fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
        fun int(desc: String) = JSONObject().put("type", "integer").put("description", desc)
        fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
        fun strArray(desc: String) = JSONObject().put("type", "array").put("description", desc).put("items", JSONObject().put("type", "string"))
    }
}
