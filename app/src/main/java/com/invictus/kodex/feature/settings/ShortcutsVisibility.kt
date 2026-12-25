package com.invictus.kodex.feature.settings

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.invictus.kodex.feature.editor.EditorViewModel

/** Keyboard shortcuts are listed on tablets, with a hardware keyboard connected, or when forced on. */
@Composable
fun showKeyboardShortcuts(viewModel: EditorViewModel): Boolean {
    val always by viewModel.alwaysShowShortcuts.collectAsStateWithLifecycle()
    val config = LocalConfiguration.current
    val keyboard = config.keyboard == Configuration.KEYBOARD_QWERTY &&
        config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
    return always || keyboard || config.smallestScreenWidthDp >= 600
}
