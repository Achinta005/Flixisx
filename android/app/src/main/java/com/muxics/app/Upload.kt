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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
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
    var showPicker by remember { mutableStateOf(false) }
    val done = vm.uploads.count { it.status == UpStatus.Done }
    val current = vm.uploads.firstOrNull { it.active }
    Column(Modifier.fillMaxSize()) {
        TopBar("Upload", { nav.back() }) {
            if (done > 0) TextButton(onClick = vm::clearFinished) { Text("Clear done", color = M.secondary, style = Ty.labelLg) }
        }
        val folderName = vm.folders.firstOrNull { it.id == folderId }?.name
        if (showPicker) FolderPickerSheet(vm.folders, folderId, { folderId = it.id; showPicker = false }, { showPicker = false; ui.open(Req.CreateFolder) }) { showPicker = false }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 190.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (vm.uploads.isNotEmpty()) item(key = "summary") { QueueSummary(vm.uploads, current) }
            item(key = "step1") { StepHeader(1, "Choose a destination folder") }
            item(key = "folders") {
                if (vm.folders.isEmpty()) {
                    SoftButton("Create a folder first", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth()) { ui.open(Req.CreateFolder) }
                } else {
                    val selectedFolder = vm.folders.firstOrNull { it.id == folderId }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).clickable { showPicker = true }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(M.secondaryContainer.copy(alpha = .3f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Folder, null, tint = M.secondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(selectedFolder?.name ?: "Select a folder", style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (selectedFolder != null) "${tracksLabel(selectedFolder.trackCount)} · tap to change (${vm.folders.size} folders)" else "Tap to choose", style = Ty.labelMd, color = M.onVariant)
                        }
                        Icon(Icons.Filled.UnfoldMore, null, tint = M.outline)
                    }
                }
            }
            item(key = "step2") { StepHeader(2, "Choose your music") }
            item(key = "drop") {
                val enabled = folderId != null
                val dash = M.outline
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .35f), M.low)))
                        .drawBehind {
                            drawRoundRect(dash.copy(alpha = if (enabled) .8f else .35f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(24.dp.toPx()),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(18f, 14f))))
                        }
                        .clickable(enabled = enabled) { pick.launch(arrayOf("audio/*")) }.padding(vertical = 30.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(68.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudUpload, null, tint = Color.White, modifier = Modifier.size(32.dp)) }
                    Text("Tap to choose audio files", style = Ty.headlineSm, color = M.onSurface)
                    Text(if (folderName != null) "They will be added to \"$folderName\"" else "Create a folder to start uploading", style = Ty.labelMd, color = M.secondary)
                    Text("MP3 · FLAC · WAV · M4A · OPUS — pick several at once", style = Ty.labelSm, color = M.onVariant)
                }
            }
            if (vm.uploads.isNotEmpty()) item(key = "queueHeader") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Upload queue", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
                    Text("${vm.uploads.size} file${if (vm.uploads.size == 1) "" else "s"}", style = Ty.labelMd, color = M.onVariant)
                }
            }
            items(vm.uploads, key = { it.queueId }) { upload -> UploadRow(upload, vm) }
        }
    }
}

/** Searchable, vertically scrolling folder list: stays tidy with any number of folders. */
@Composable
private fun FolderPickerSheet(folders: List<Folder>, selectedId: String?, onPick: (Folder) -> Unit, onNew: () -> Unit, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val shown = remember(folders, q) { folders.filter { it.name.contains(q.trim(), ignoreCase = true) } }
    Sheet(onClose) {
        Text("Destination folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
        if (folders.size > 6) OutlinedTextField(
            q, { q = it }, singleLine = true, placeholder = { Text("Search folders") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(shown, key = { it.id }) { f ->
                val sel = f.id == selectedId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (sel) M.primaryContainer.copy(alpha = .3f) else Color.Transparent)
                        .clickable { onPick(f) }.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (sel) Icons.Filled.FolderOpen else Icons.Outlined.Folder, null, tint = if (sel) M.secondary else M.onVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tracksLabel(f.trackCount), style = Ty.labelMd, color = M.onVariant)
                    }
                    if (sel) Icon(Icons.Filled.Check, null, tint = M.secondary)
                }
            }
            if (shown.isEmpty()) item { Text("No folder matches “$q”", style = Ty.bodyMd, color = M.outline, modifier = Modifier.padding(12.dp)) }
        }
        SoftButton("New folder", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth().padding(top = 10.dp), onClick = onNew)
    }
}

@Composable
private fun StepHeader(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(M.secondaryContainer), contentAlignment = Alignment.Center) { Text("$n", style = Ty.labelLg, color = Color(0xFF00363E)) }
        Text(text, style = Ty.title, color = M.onSurface)
    }
}

/** Overall progress for the whole queue, with the file that is moving right now. */
@Composable
private fun QueueSummary(uploads: List<UploadItem>, current: UploadItem?) {
    val total = uploads.size
    val done = uploads.count { it.status == UpStatus.Done }
    val failed = uploads.count { it.status == UpStatus.Failed }
    val overall = ((done + uploads.filter { it.status != UpStatus.Done }.sumOf { it.progress.toDouble() }) / total).toFloat().coerceIn(0f, 1f)
    val finished = current == null && done + failed == total
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .55f), M.container))).padding(18.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (finished && failed == 0) Icons.Filled.CheckCircle else if (failed > 0 && finished) Icons.Filled.ErrorOutline else Icons.Outlined.CloudUpload, null,
                tint = if (finished && failed == 0) M.success else if (finished) M.error else M.secondary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(when { finished && failed == 0 -> "All uploads complete"; finished -> "$failed failed · $done uploaded"; else -> "Uploading ${(done + 1).coerceAtMost(total)} of $total" }, style = Ty.title, color = M.onSurface)
                if (current != null) Text(current.name, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${(overall * 100).toInt()}%", style = Ty.headlineSm, color = M.onSurface)
        }
        GradientBar(overall, 8.dp)
        if (current != null) UploadMeter(current)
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
