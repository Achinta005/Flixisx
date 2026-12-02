@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.alpha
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
    val done = vm.uploads.count { it.status == UpStatus.Done }; val total = vm.uploads.size
    val active = vm.uploads.any { it.status == UpStatus.Uploading || it.status == UpStatus.Queued }
    Column(Modifier.fillMaxSize()) {
        TopBar("Upload", { nav.back() }) { if (done > 0) TextButton(onClick = vm::clearFinished) { Text("Clear done", color = M.secondary, style = Ty.labelLg) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (total > 0 && active) item { SummaryCard(vm, done, total) }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(2.dp, M.outlineVariant, RoundedCornerShape(22.dp)).background(M.low).clickable(enabled = folderId != null) { pick.launch(arrayOf("audio/*")) }.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudUpload, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
                    Text("Tap to choose audio files", style = Ty.headlineSm, color = M.onSurface)
                    Text("MP3, FLAC, WAV, M4A, OPUS — pick several at once", style = Ty.labelMd, color = M.onVariant)
                }
            }
            item {
                Text("Destination folder", style = Ty.labelLg, color = M.onVariant)
                Spacer(Modifier.height(8.dp))
                if (vm.folders.isEmpty()) SoftButton("Create a folder first", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth()) { ui.open(Req.CreateFolder) }
                else androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.folders, key = { it.id }) { f -> Chip(f.name, f.id == folderId) { folderId = f.id } }
                    item { Chip("+ New", false) { ui.open(Req.CreateFolder) } }
                }
            }
            if (folderId != null) item {
                OutlinedButton(
                    onClick = { folderId?.let(vm::importDriveMusic) },
                    enabled = !vm.driveMusicImporting,
                ) {
                    Text(if (vm.driveMusicImporting) "Importing from Drive…" else "Import from Drive")
                }
            }
            if (vm.uploads.isNotEmpty()) item { Text("Upload queue · ${vm.uploads.size}", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(top = 4.dp)) }
            items(vm.uploads, key = { it.uri.toString() + it.name }) { u -> UploadRow(u, vm) }
        }
    }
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
private fun SummaryCard(vm: Vm, done: Int, total: Int) {
    val show = remember { MutableTransitionState(false).apply { targetState = true } }
    val cur = vm.uploads.firstOrNull { it.status == UpStatus.Uploading }
    val totalBytes = vm.uploads.sumOf { it.size }.coerceAtLeast(1L)
    val doneBytes = vm.uploads.sumOf { if (it.status == UpStatus.Done) it.size else if (it.status == UpStatus.Uploading) it.sentBytes else 0L }
    val frac = doneBytes.toFloat() / totalBytes
    val remaining = vm.uploads.filter { it.status == UpStatus.Queued || it.status == UpStatus.Uploading }.sumOf { it.size - it.sentBytes }
    val eta = if ((cur?.speed ?: 0f) > 1f) (remaining / cur!!.speed).toInt() else -1
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(.45f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    AnimatedVisibility(show, enter = fadeIn() + expandVertically()) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CloudUpload, null, tint = M.secondary, modifier = Modifier.size(22.dp).alpha(pulse))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Uploading · $done of $total files done", style = Ty.title, color = M.onSurface)
                    Text(listOfNotNull(if ((cur?.speed ?: 0f) > 0f) fmtSpeed(cur!!.speed) else null, fmtEta(eta).ifEmpty { null }).joinToString(" · ").ifEmpty { "Starting…" }, style = Ty.labelMd, color = M.secondary)
                }
                val pct by animateFloatAsState(frac, tween(300, easing = LinearEasing), label = "pct")
                Text("${(pct * 100).toInt()}%", style = Ty.headlineSm, color = M.onSurface)
            }
            GradientBar(frac, 10.dp)
            Text("${fmtSize(doneBytes)} of ${fmtSize(totalBytes)}", style = Ty.labelMd, color = M.onVariant)
        }
    }
}

@Composable
private fun UploadRow(u: UploadItem, vm: Vm) {
    val processing = u.status == UpStatus.Uploading && u.progress >= 1f
    val p by animateFloatAsState(u.progress, tween(300, easing = LinearEasing), label = "p")
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(.5f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    val (label, color) = when (u.status) {
        UpStatus.Queued -> "Queued" to M.outline
        UpStatus.Uploading -> (if (processing) "Processing…" else "${(p * 100).toInt()}%") to M.secondary
        UpStatus.Done -> "Done" to M.success
        UpStatus.Failed -> "Failed" to M.error
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.container).padding(14.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = .15f)), contentAlignment = Alignment.Center) {
                Icon(when (u.status) { UpStatus.Done -> Icons.Filled.Check; UpStatus.Failed -> Icons.Filled.ErrorOutline; UpStatus.Uploading -> Icons.Outlined.CloudUpload; else -> Icons.Outlined.VideoFile }, null, tint = color, modifier = if (u.status == UpStatus.Uploading) Modifier.alpha(pulse) else Modifier)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(u.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (u.status == UpStatus.Failed) (u.error ?: "Upload failed") else fmtSize(u.size), style = Ty.labelMd, color = if (u.status == UpStatus.Failed) M.error else M.onVariant, maxLines = 2)
            }
            Text(label, style = Ty.labelMd, color = color)
            if (u.status == UpStatus.Failed) IconBtn(Icons.Filled.Refresh, "Retry", M.secondary, 20.dp) { vm.retry(u) }
            if (u.status == UpStatus.Failed || u.status == UpStatus.Queued) IconBtn(Icons.Filled.Close, "Remove", M.outline, 18.dp) { vm.cancelUpload(u) }
        }
        if (u.status == UpStatus.Uploading) {
            if (processing) LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = M.secondary, trackColor = M.highest)
            else GradientBar(u.progress, 6.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (processing) "Sent — finishing on the server…" else "${fmtSize(u.sentBytes)} of ${fmtSize(u.size)}", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.weight(1f))
                if (!processing && u.speed > 0f) {
                    Text(fmtEta(u.etaSec), style = Ty.labelMd, color = M.onVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(fmtSpeed(u.speed), style = Ty.labelMd, color = M.secondary, modifier = Modifier.clip(RoundedCornerShape(50)).background(M.secondary.copy(alpha = .15f)).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
}
