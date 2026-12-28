package com.invictus.kodex.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.invictus.kodex.ui.icons.XIcons

/**
 * The app's dialog, matching the merge branch picker: round icon beside the title, the body, then
 * filled pill buttons on the right. Same slots as Material's AlertDialog. [glyph] is used when no [icon]
 * is given; [danger] tints the icon red. The body is not scrolled here.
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
    glyph: ImageVector = XIcons.Info,
    danger: Boolean = false,
    /** Hug the content's width. Only for plain-text bodies: lazy lists cannot be measured that way. */
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    BasicAlertDialog(onDismissRequest = onDismissRequest, modifier = modifier, properties = properties) {
        // The box takes Material's minimum width, so the card itself may be narrower.
        Box(contentAlignment = Alignment.Center) {
            Surface(
                modifier = if (compact) {
                    Modifier.widthIn(min = 240.dp, max = 340.dp).width(IntrinsicSize.Max)
                } else {
                    Modifier.widthIn(max = 360.dp)
                },
                shape = RoundedCornerShape(28.dp),
                color = colors.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(bottom = 14.dp),
                    ) {
                        val tint = if (danger) colors.onErrorContainer else colors.onPrimaryContainer
                        Box(
                            Modifier.size(40.dp)
                                .background(if (danger) colors.errorContainer else colors.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            CompositionLocalProvider(LocalContentColor provides tint) {
                                if (icon != null) icon()
                                else Icon(glyph, contentDescription = null, modifier = Modifier.size(22.dp))
                            }
                        }
                        if (title != null) {
                            Box(Modifier.weight(1f).semantics { heading() }) {
                                CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                                    ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() }
                                }
                            }
                        }
                    }
                    if (text != null) {
                        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                            }
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (dismissButton != null) {
                            FilledSlot(colors.secondaryContainer, colors.onSecondaryContainer, dismissButton)
                        }
                        FilledSlot(
                            if (danger) colors.error else colors.primary,
                            if (danger) colors.onError else colors.onPrimary,
                            confirmButton,
                        )
                    }
            }
        }
        }
    }
}

/**
 * Turns the caller's TextButton into a filled pill: inside the slot the theme's accent colours are
 * the on-fill colour, so the label stays readable. An empty slot has no size, so draws nothing.
 */
@Composable
private fun FilledSlot(fill: Color, onFill: Color, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.background(fill, RoundedCornerShape(50))) {
        MaterialTheme(
            colorScheme = colors.copy(primary = onFill, error = onFill, onSurface = onFill),
            typography = MaterialTheme.typography,
            shapes = MaterialTheme.shapes,
            content = content,
        )
    }
}
