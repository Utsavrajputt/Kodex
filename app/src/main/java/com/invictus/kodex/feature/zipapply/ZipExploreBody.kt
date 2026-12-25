package com.invictus.kodex.feature.zipapply

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.invictus.kodex.R
import com.invictus.kodex.core.zipapply.ZipPreview
import com.invictus.kodex.ui.icons.XIcons

/** File browser for any zip: folders, preview, extract. */
@Composable
fun ColumnScope.ZipExploreBody(state: ZipUiState, vm: ZipApplyViewModel) {
    val colors = MaterialTheme.colorScheme
    val preview = state.preview
    if (preview != null || state.folder.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                if (preview != null) vm.closePreview() else vm.openFolder(state.folder.substringBeforeLast('/', ""))
            }) { Text(stringResource(R.string.zip_up)) }
            Text(
                preview?.name ?: state.folder,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
    }
    if (preview != null) {
        Preview(preview, Modifier.weight(1f, fill = false).padding(horizontal = 20.dp))
    } else {
        val shown = remember(state.entries, state.folder) { state.entries.filter { it.parent == state.folder } }
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 20.dp)) {
            items(shown, key = { it.path }) { node ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { if (node.isDir) vm.openFolder(node.path) else vm.preview(node) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (node.isDir) XIcons.Folder else XIcons.Archive,
                        contentDescription = null,
                        tint = if (node.isDir) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(node.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!node.isDir) {
                        Text(
                            "${(node.size + 1023) / 1024} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Checkbox(checked = node.path in state.selected, onCheckedChange = { vm.select(node.path, it) })
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        state.exploreNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            if (state.selected.isEmpty()) stringResource(R.string.zip_extract_all)
            else stringResource(R.string.zip_extract_count, state.selected.size),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.project != null) {
                FilledTonalButton(onClick = { vm.extract(true) }, enabled = !state.busy, modifier = Modifier.height(52.dp)) {
                    Text(stringResource(R.string.zip_extract_project))
                }
            }
            Button(onClick = { vm.extract(false) }, enabled = !state.busy, modifier = Modifier.weight(1f).height(52.dp)) {
                Text(stringResource(R.string.zip_extract_downloads))
            }
        }
    }
}

@Composable
private fun Preview(preview: ZipPreview, modifier: Modifier) {
    val bitmap = remember(preview) {
        preview.image?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }
    }
    Column(modifier.verticalScroll(rememberScrollState())) {
        when {
            bitmap != null -> Image(bitmap, contentDescription = preview.name, modifier = Modifier.fillMaxWidth())
            preview.text != null -> SelectionContainer {
                Text(
                    preview.text,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
            else -> Text(stringResource(R.string.zip_no_preview))
        }
    }
}
