package com.invictus.kodex.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * App theme wrapper — fully Material 3 Expressive with multi-theme support.
 * Also tints status/nav bars with the active scheme so system chrome
 * matches the selected theme (Aurora included).
 */
@Composable
fun KodexTheme(
    appTheme: AppTheme = ThemeSettings.theme,
    themeMode: ThemeMode = ThemeSettings.mode,
    isAmoled: Boolean = ThemeSettings.amoled,
    /** False for overlays drawn over another app, whose system bars must stay as they are. */
    paintSystemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colorScheme = resolveKodexColorScheme(context, appTheme, darkTheme, isAmoled)

    val view = LocalView.current
    if (paintSystemBars && !view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.surface.toArgb()
            window.navigationBarColor = colorScheme.surfaceContainer.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ExpressiveTypography,
        shapes = ExpressiveShapes,
        content = content,
    )
}
