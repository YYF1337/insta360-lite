package com.insta360lite.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.insta360lite.app.core.i18n.tr
import com.insta360lite.app.core.media.DownloadProgress
import com.insta360lite.app.core.media.DownloadStage
import com.insta360lite.app.core.media.MediaLibrary
import com.insta360lite.app.core.media.MediaLibraryState
import com.insta360lite.app.ui.components.*

@Composable
internal fun DownloadProgress.statusText() = when (stage) {
    DownloadStage.CANCELLING -> tr("Cancelling…")
    DownloadStage.SAVING -> tr("Saving to gallery…")
    DownloadStage.RECEIVING -> label
}

@Composable
internal fun DownloadBar(progress: DownloadProgress, color: Color, track: Color, modifier: Modifier) {
    if (progress.total > 0 && progress.stage == DownloadStage.RECEIVING) {
        LinearProgressIndicator(progress = { progress.fraction }, modifier = modifier, color = color, trackColor = track)
    } else {
        LinearProgressIndicator(modifier = modifier, color = color, trackColor = track)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadQueueSheet(
    lib: MediaLibraryState,
    onDismiss: () -> Unit,
    cancelActive: (String) -> Unit = MediaLibrary::cancelDownload,
    cancelQueued: (String?) -> Unit = MediaLibrary::cancelPending,
) {
    val first = lib.downloads.keys.firstOrNull()
    val queued = remember(lib.queued) { lib.queued.toList() }
    // Look up file names only when the visible queue changes, never on every progress packet.
    val names = remember(lib.cameraItems, first, lib.queued) {
        lib.cameraItems.asSequence().filter { it.key == first || it.key in lib.queued }.associate { it.key to it.fileName }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = KPanel, contentColor = KText,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Downloads (${lib.pendingCount})"), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, tr("Close")) }
        }
        LazyColumn(
            Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            if (first != null) item(key = first) {
                val p = lib.downloads.getValue(first)
                Column(Modifier.fillMaxWidth().background(KPanelHigh, RoundedCornerShape(14.dp)).padding(14.dp)) {
                    Text(names[first].orEmpty(), color = KText, fontSize = 14.sp, lineHeight = 20.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    DownloadBar(p, KAction, KDim.copy(alpha = .20f), Modifier.fillMaxWidth())
                    Text(p.statusText(), color = KAction, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 10.dp))
                    if (p.remainingText.isNotEmpty()) {
                        Text(tr("Time left") + "  " + p.remainingText, color = KDim, fontSize = 12.sp)
                    }
                    if (p.stage == DownloadStage.RECEIVING) {
                        TextButton(onClick = { cancelActive(first) }, modifier = Modifier.align(Alignment.End)) {
                            Text(tr("Cancel download"), color = KRed)
                        }
                    }
                }
            }
            if (queued.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Queued") + "  " + queued.size, Modifier.weight(1f), color = KDim, fontSize = 14.sp)
                    TextButton(onClick = { cancelQueued(null) }) { Text(tr("Cancel all queued"), color = KAction) }
                }
            }
            items(queued, key = { it }) { key ->
                val name = names[key].orEmpty()
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), color = KText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { cancelQueued(key) }) {
                        Icon(Icons.Default.Close, tr("Remove from queue") + " " + name, tint = KDim)
                    }
                }
            }
        }
    }
}
