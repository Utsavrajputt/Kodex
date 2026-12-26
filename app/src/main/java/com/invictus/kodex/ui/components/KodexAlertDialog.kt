package com.invictus.kodex.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/** Corners of one tile in the dialog's stack: round outside, tight where tiles meet. */
private fun tileShape(first: Boolean, last: Boolean): RoundedCornerShape {
    val top = if (first) 24.dp else 6.dp
    val bottom = if (last) 24.dp else 6.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * The app's dialog: a tinted header, the body and an action tray as three connected tiles.
 * Same slots as Material's AlertDialog, and the same width on every phone (capped on tablets).
 * The body is not scrolled here; callers with long content scroll it themselves.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun KodexAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val enter by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
        label = "dialogEnter",
    )
    val colors = MaterialTheme.colorScheme
    val maxHeight = (LocalConfiguration.current.screenHeightDp - 48).coerceAtLeast(160).dp
    val hasHeader = title != null || icon != null

    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.graphicsLayer {
            val scale = 0.9f + 0.1f * enter
            scaleX = scale
            scaleY = scale
            alpha = enter.coerceIn(0f, 1f)
        },
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 20.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                Modifier.heightIn(max = maxHeight).padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (hasHeader) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = tileShape(first = true, last = false),
                        color = colors.primaryContainer.copy(alpha = 0.55f),
                        contentColor = colors.onSurface,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (icon != null) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = colors.primaryContainer,
                                    contentColor = colors.primary,
                                ) {
                                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { icon() }
                                }
                            }
                            if (title != null) {
                                Box(Modifier.weight(1f).semantics { heading() }) {
                                    ProvideTextStyle(
                                        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    ) { title() }
                                }
                            }
                        }
                    }
                }
                if (text != null) {
                    Surface(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                        shape = tileShape(first = !hasHeader, last = false),
                        color = colors.surfaceContainerLow,
                    ) {
                        Box(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                            }
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = tileShape(first = !hasHeader && text == null, last = true),
                    color = colors.surfaceContainerLow,
                ) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
