package com.invictus.kodex.feature.zipapply

import android.content.Context
import com.invictus.kodex.KodexApp
import com.invictus.kodex.R
import com.invictus.kodex.core.git.GitResult
import com.invictus.kodex.core.git.GitSession
import com.invictus.kodex.core.git.GitSessionRegistry
import com.invictus.kodex.core.zipapply.ZipUndoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Shared by the apply sheet and the Git screen's "Undo" snackbar. */
object ZipUndo {
    fun store(context: Context) = ZipUndoStore(File(context.filesDir, "zip-apply-undo"))

    suspend fun <T> withSession(context: Context, dir: File, block: suspend (GitSession) -> T): T {
        val identity = (context.applicationContext as KodexApp).container.gitGlobalIdentityFile
        val session = GitSessionRegistry.acquire(dir, identity)
        try {
            return block(session)
        } finally {
            GitSessionRegistry.release(dir)
        }
    }

    suspend fun head(context: Context, dir: File): String =
        withSession(context, dir) { (it.headSnapshot() as? GitResult.Ok)?.value?.headId.orEmpty() }

    /** Takes back the last apply and returns the message to show; throws when it cannot. */
    suspend fun undoLast(context: Context): String {
        val store = store(context)
        val info = withContext(Dispatchers.IO) { store.info() } ?: error(context.getString(R.string.zip_undo_gone))
        // Once committed, "undo" would only create surprise changes on top of the commit.
        if (info.head.isNotEmpty() && head(context, File(info.root)) != info.head) {
            withContext(Dispatchers.IO) { store.clear() }
            error(context.getString(R.string.zip_undo_committed))
        }
        val skipped = withContext(Dispatchers.IO) { store.undo() }
        // The apply may have been staged; an undone file must not stay in the index.
        if (File(info.root, ".git").isDirectory) {
            withSession(context, File(info.root)) { session ->
                (info.paths - skipped.toSet()).forEach { session.unstage(it) }
            }
        }
        return if (skipped.isEmpty()) context.getString(R.string.zip_undone)
        else context.getString(R.string.zip_undone_skipped, skipped.joinToString())
    }
}
