package com.invictus.kodex.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.invictus.kodex.R

/** App-wide text styles: stock Material 3 for now, tweak here later. */
internal val KodexTypography = Typography()

/** Monospace family for code-ish UI (paths, diffs, commit hashes). The editor has its own font setting. */
val CodeFontFamily: FontFamily = FontFamily.Monospace

/** Home wordmark only: Poppins Bold, subset to printable ASCII. */
val WordmarkFontFamily: FontFamily = FontFamily(Font(R.font.poppins_bold_wordmark, weight = FontWeight.Bold))
