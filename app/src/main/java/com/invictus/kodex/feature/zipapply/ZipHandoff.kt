package com.invictus.kodex.feature.zipapply

import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** What the Git screen should show about an apply that just happened. */
data class AppliedZip(
    val projectPath: String,
    val zipName: String,
    val paths: List<String>,
    val files: Int,
    val message: String?,
)

/** Carries the apply sheet (its own activity) over to the Git screen in MainActivity. */
object ZipHandoff {
    /** Project whose Git screen to open; consumed by the nav host. */
    val openGit = MutableStateFlow<String?>(null)

    /** Consumed by that project's Git screen. */
    val applied = MutableStateFlow<AppliedZip?>(null)
}
