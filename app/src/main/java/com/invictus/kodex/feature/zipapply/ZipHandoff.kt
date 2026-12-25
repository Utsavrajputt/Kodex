package com.invictus.kodex.feature.zipapply

import kotlinx.coroutines.flow.MutableStateFlow

/** Carries "open Git" from the apply sheet (its own activity) over to MainActivity. */
object ZipHandoff {
    /** Project whose Git screen to open; consumed by the nav host. */
    val openGit = MutableStateFlow<String?>(null)
}
