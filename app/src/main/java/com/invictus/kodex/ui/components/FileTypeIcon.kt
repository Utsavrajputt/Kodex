package com.invictus.kodex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.invictus.kodex.ui.icons.XIcons

/** Folder glyph for directories, coloured extension badge for files. */
@Composable
fun FileTypeIcon(
    name: String,
    isDirectory: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    if (isDirectory) {
        Icon(
            imageVector = XIcons.Folder,
            contentDescription = null,
            modifier = modifier.size(size),
            tint = MaterialTheme.colorScheme.primary,
        )
        return
    }
    val style = remember(name) { FileTypeConfig.styleFor(name) }
    // The label is sized from the badge itself (not a fixed 9sp) so "MD", "CFF" or "JSON" always fit
    // inside the box at any icon size and stay centred, whatever the system font scale is.
    val label = style.label
    val factor = when {
        label.length <= 1 -> 0.58f
        label.length == 2 -> 0.46f
        label.length == 3 -> 0.35f
        label.length == 4 -> 0.28f
        else -> 0.23f
    }
    val fontSize = with(LocalDensity.current) { (size.toPx() * factor).toSp() }
    Box(
        modifier = modifier
            .size(size)
            .background(style.background, RoundedCornerShape(size * 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = style.foreground,
            fontSize = fontSize,
            lineHeight = fontSize,
            letterSpacing = (-0.3).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}
