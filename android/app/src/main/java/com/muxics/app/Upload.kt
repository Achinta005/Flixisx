@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun UploadScreen(nav: Nav) {
    val vm = LocalVm.current; val ui = LocalUi.current
    var folderId by rememberSaveable { mutableStateOf(vm.folders.firstOrNull()?.id) }
    LaunchedEffect(vm.folders) { if (folderId == null || vm.folders.none { it.id == folderId }) folderId = vm.folders.firstOrNull()?.id }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> val fid = folderId; if (uris.isNotEmpty() && fid != null) vm.enqueueUploads(uris, fid) }
    val done = vm.uploads.count { it.status == UpStatus.Done }
    val current = vm.uploads.firstOrNull { it.active }
    Column(Modifier.fillMaxSize()) {
        TopBar("Upload", { nav.back() }) {
            if (done > 0) TextButton(onClick = vm::clearFinished) { Text("Clear done", color = M.secondary, style = Ty.labelLg) }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 190.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (current != null) item(span = { GridItemSpan(maxLineSpan) }) {
                SummaryCard(current, done, vm.uploads.size)
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(2.dp, M.outlineVariant, RoundedCornerShape(22.dp)).background(M.low).clickable(enabled = folderId != null) { pick.launch(arrayOf("audio/*")) }.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudUpload, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
                    Text("Tap to choose audio files", style = Ty.headlineSm, color = M.onSurface)
                    Text("MP3, FLAC, WAV, M4A, OPUS — pick several at once", style = Ty.labelMd, color = M.onVariant)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Destination folder", style = Ty.labelLg, color = M.onVariant)
            }
            if (vm.folders.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SoftButton("Create a folder first", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth()) { ui.open(Req.CreateFolder) }
                }
            } else {
                items(vm.folders, key = { "folder:${it.id}" }) { folder ->
                    FilterChip(
                        selected = folder.id == folderId,
                        onClick = { folderId = folder.id },
                        label = { Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    AssistChip(
                        onClick = { ui.open(Req.CreateFolder) },
                        label = { Text("New folder") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (vm.uploads.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Upload queue · ${vm.uploads.size}", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(top = 4.dp))
            }
            items(vm.uploads, key = { it.queueId }, span = { GridItemSpan(maxLineSpan) }) { upload ->
                UploadRow(upload, vm)
            }
        }
    }
}

private fun fmtUploadSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "%.1f KB".format(bytes / 1_000.0)
    else -> fmtSize(bytes)
}

private fun fmtSpeed(bps: Float): String = if (bps >= 1_000_000f) "%.1f MB/s".format(bps / 1e6f) else "%d KB/s".format((bps / 1e3f).toInt())
private fun fmtEta(sec: Int): String = if (sec < 0) "" else if (sec >= 60) "${sec / 60}m ${sec % 60}s left" else "${sec}s left"

/** Animated gradient progress bar with a light sweep so it feels alive while bytes are moving. */
@Composable
private fun GradientBar(progress: Float, height: Dp = 8.dp) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(300, easing = LinearEasing), label = "bar")
    val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(-0.3f, 1.1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "x")
    Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(M.highest)) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(p).clip(CircleShape).background(M.gradient)
                .drawWithContent { drawContent(); drawRect(Color.White.copy(alpha = .28f), Offset(sweep * size.width, 0f), Size(size.width * .25f, size.height)) }
        )
    }
}

@Composable
private fun SummaryCard(upload: UploadItem, done: Int, total: Int) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(upload.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("$done of $total files done", style = Ty.labelMd, color = M.onVariant)
            }
            if (upload.status == UpStatus.Uploading) {
                Text("${(upload.progress * 100).toInt()}%", style = Ty.headlineSm, color = M.onSurface)
            }
        }
        UploadMeter(upload)
    }
}

@Composable
private fun UploadMeter(upload: UploadItem) {
    val transferring = upload.status == UpStatus.Uploading
    if (transferring) {
        GradientBar(upload.progress, 6.dp)
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = M.secondary, trackColor = M.highest)
    }
    val detail = when (upload.status) {
        UpStatus.Preparing -> "Preparing file…"
        UpStatus.Finalizing -> "Saving to your library…"
        else -> "${fmtUploadSize(upload.sentBytes)} of ${fmtUploadSize(upload.size)}"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(detail, style = Ty.labelMd, color = M.onVariant, modifier = Modifier.weight(1f))
        if (transferring && upload.speed > 0f) {
            Text(fmtEta(upload.etaSec), style = Ty.labelMd, color = M.onVariant)
            Spacer(Modifier.width(8.dp))
            Text(fmtSpeed(upload.speed), style = Ty.labelMd, color = M.secondary)
        }
    }
}

@Composable
private fun UploadRow(u: UploadItem, vm: Vm) {
    val (label, color) = when (u.status) {
        UpStatus.Queued -> "Queued" to M.outline
        UpStatus.Preparing -> "Preparing" to M.secondary
        UpStatus.Uploading -> "${(u.progress * 100).toInt()}%" to M.secondary
        UpStatus.Finalizing -> "Saving" to M.secondary
        UpStatus.Done -> "Done" to M.success
        UpStatus.Failed -> "Failed" to M.error
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.container).padding(14.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = .15f)), contentAlignment = Alignment.Center) {
                val icon = when (u.status) {
                    UpStatus.Done -> Icons.Filled.Check
                    UpStatus.Failed -> Icons.Filled.ErrorOutline
                    UpStatus.Queued -> Icons.Outlined.AudioFile
                    else -> Icons.Outlined.CloudUpload
                }
                Icon(icon, null, tint = color)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(u.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = if (u.status == UpStatus.Failed) u.error ?: "Upload failed" else u.size.takeIf { it > 0 }?.let(::fmtUploadSize)
                if (detail != null) {
                    Text(detail, style = Ty.labelMd, color = if (u.status == UpStatus.Failed) M.error else M.onVariant, maxLines = 2)
                }
            }
            Text(label, style = Ty.labelMd, color = color)
            if (u.status == UpStatus.Failed) IconBtn(Icons.Filled.Refresh, "Retry", M.secondary, 20.dp) { vm.retry(u) }
            if (u.status == UpStatus.Failed || u.status == UpStatus.Queued) IconBtn(Icons.Filled.Close, "Remove", M.outline, 18.dp) { vm.cancelUpload(u) }
        }
        if (u.active) UploadMeter(u)
    }
}
