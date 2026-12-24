@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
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
import kotlinx.coroutines.CancellationException

@Composable
fun UploadScreen(nav: Nav) {
    val vm = LocalVm.current; val ui = LocalUi.current
    var kind by rememberSaveable { mutableIntStateOf(vm.uploadKind) }   // 0 music · 1 video
    LaunchedEffect(Unit) { vm.uploadKind = 0 }
    var folderId by rememberSaveable { mutableStateOf(vm.folders.firstOrNull()?.id) }
    LaunchedEffect(vm.folders) { if (folderId == null || vm.folders.none { it.id == folderId }) folderId = vm.folders.firstOrNull()?.id }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> val fid = folderId; if (uris.isNotEmpty() && fid != null) vm.enqueueUploads(uris, fid) }
    var showPicker by remember { mutableStateOf(false) }
    var showDevice by remember { mutableStateOf(false) }
    val done = vm.uploads.count { it.status == UpStatus.Done }
    Column(Modifier.fillMaxSize()) {
        TopBar("Upload", { nav.back() }) {
            if (done > 0) TextButton(onClick = vm::clearFinished) { Text("Clear done", color = M.secondary, style = Ty.labelLg) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(50)).background(M.high).padding(4.dp)) {
            listOf("Music" to Icons.Filled.MusicNote, "Video" to Icons.Filled.Movie).forEachIndexed { i, (label, icon) ->
                val on = kind == i
                Row(Modifier.weight(1f).clip(RoundedCornerShape(50)).then(if (on) Modifier.background(M.gradient) else Modifier).clickable { kind = i }.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = if (on) Color.White else M.onVariant, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(label, style = Ty.labelLg, color = if (on) Color.White else M.onVariant)
                }
            }
        }
        val folderName = vm.folders.firstOrNull { it.id == folderId }?.name
        if (showDevice) DeviceAudioSheet(folderName, { uris -> folderId?.let { vm.enqueueUploads(uris, it) } }, { pick.launch(arrayOf("audio/*")) }) { showDevice = false }
        if (showPicker) FolderPickerSheet(vm.folders, folderId, { folderId = it.id; showPicker = false }, { showPicker = false; ui.open(Req.CreateFolder) }) { showPicker = false }
        if (kind == 1) VideoUploadPane(nav, vm) else LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 190.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "step1") { StepHeader(1, "Choose a destination folder") }
            item(key = "folders") {
                if (vm.folders.isEmpty()) {
                    SoftButton("Create a folder first", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth()) { ui.open(Req.CreateFolder) }
                } else {
                    val selectedFolder = vm.folders.firstOrNull { it.id == folderId }
                    DestinationCard(
                        selectedFolder?.name ?: "Select a folder",
                        if (selectedFolder != null) "${tracksLabel(selectedFolder.trackCount)} · tap to change (${vm.folders.size} folders)" else "Tap to choose",
                    ) { showPicker = true }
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
                        .clickable(enabled = enabled) { showDevice = true }.padding(vertical = 30.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(68.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudUpload, null, tint = Color.White, modifier = Modifier.size(32.dp)) }
                    Text("Choose songs from your phone", style = Ty.headlineSm, color = M.onSurface)
                    Text(if (folderName != null) "They will be added to \"$folderName\"" else "Create a folder to start uploading", style = Ty.labelMd, color = M.secondary)
                    Text("Newest downloads first · search · pick several at once", style = Ty.labelSm, color = M.onVariant)
                }
            }
            if (vm.uploads.any { it.video == null }) item(key = "queueHeader") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Upload queue", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
                    Text("${vm.uploads.size} file${if (vm.uploads.size == 1) "" else "s"}", style = Ty.labelMd, color = M.onVariant)
                }
            }
            items(vm.uploads.filter { it.video == null }, key = { it.queueId }) { upload -> UploadRow(upload, vm) }
        }
    }
}

@Composable
private fun DestinationCard(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(M.secondaryContainer.copy(alpha = .3f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Folder, null, tint = M.secondary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Ty.labelMd, color = M.onVariant)
        }
        Icon(Icons.Filled.UnfoldMore, null, tint = M.outline)
    }
}

private data class Destination(val id: String, val name: String, val detail: String)

@Composable
internal fun FolderPickerSheet(folders: List<Folder>, selectedId: String?, onPick: (Folder) -> Unit, onNew: () -> Unit, onClose: () -> Unit) {
    val choices = remember(folders) { folders.map { Destination(it.id, it.name, tracksLabel(it.trackCount)) } }
    DestinationSheet(
        choices, selectedId,
        onPick = { id -> onPick(folders.first { it.id == id }) },
        onNew = onNew,
        onClose = onClose,
    )
}

@Composable
private fun DestinationSheet(
    folders: List<Destination>,
    selectedId: String?,
    onPick: (String) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    status: @Composable () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(folders, query) { folders.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    Sheet(onClose) {
        Text("Destination folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
        status()
        if (folders.size > 6 || query.isNotEmpty()) OutlinedTextField(
            query, { query = it }, singleLine = true, placeholder = { Text("Search folders") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(shown, key = { it.id }) { folder ->
                val selected = folder.id == selectedId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (selected) M.primaryContainer.copy(alpha = .3f) else Color.Transparent)
                        .clickable { onPick(folder.id) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (selected) Icons.Filled.FolderOpen else Icons.Outlined.Folder, null, tint = if (selected) M.secondary else M.onVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(folder.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(folder.detail, style = Ty.labelMd, color = M.onVariant)
                    }
                    if (selected) Icon(Icons.Filled.Check, null, tint = M.secondary)
                }
            }
            if (shown.isEmpty()) item { Text("No folder matches “$query”", style = Ty.bodyMd, color = M.outline, modifier = Modifier.padding(12.dp)) }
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

/** The one progress bar for a file in the queue, with size, time left and speed. */
@Composable
private fun UploadMeter(upload: UploadItem) {
    val transferring = upload.status == UpStatus.Uploading
    if (transferring) GradientBar(upload.progress, 6.dp)
    else LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = M.secondary, trackColor = M.highest)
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
internal fun UploadRow(u: UploadItem, vm: Vm) {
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

/** Drive uploads address the configured root by ID and one immediate child by name. */
@Composable
private fun VideoDestinationSheet(
    vm: Vm,
    connectionId: String,
    root: Vm.DriveRoot,
    selected: String,
    onPick: (String) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
) {
    var children by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(connectionId, root.id, retry) {
        failed = false
        try {
            children = vm.driveFolders(connectionId, root.id)
                .filter { it.id != root.id }
                .map { it.name.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val choices = remember(root.name, children) {
        listOf(Destination("", root.name, "Save directly in this folder")) +
            children.orEmpty().map { name ->
                val path = "${root.name} / $name"
                if (name == root.name) Destination(name, path, "Subfolder")
                else Destination(name, name, path)
            }
    }
    DestinationSheet(choices, selected, onPick, onNew, onClose) {
        if (failed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Couldn’t load subfolders", Modifier.weight(1f), style = Ty.labelMd, color = M.error)
                TextButton(onClick = { retry++ }) { Text("Retry") }
            }
        } else if (children == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp), color = M.secondary)
        }
    }
}

@Composable
private fun VideoUploadPane(nav: Nav, vm: Vm) {
    val ready = vm.driveConns.filter { it.canUpload && !it.needsReconnect && it.roots.isNotEmpty() }
    var connId by rememberSaveable { mutableStateOf<String?>(null) }
    val conn = ready.firstOrNull { it.id == connId } ?: ready.firstOrNull()
    var rootId by rememberSaveable { mutableStateOf<String?>(null) }
    val root = conn?.roots?.firstOrNull { it.id == rootId } ?: conn?.roots?.firstOrNull()
    var pending by rememberSaveable { mutableStateOf<VideoTarget?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = pending
        pending = null
        if (uris.isNotEmpty() && target != null) {
            vm.enqueueVideoUploads(uris, target.connectionId, target.rootId, target.category)
        }
    }
    val queue = vm.uploads.filter { it.video != null }
    var category by rememberSaveable(conn?.id, root?.id) { mutableStateOf("") }
    var showPicker by rememberSaveable(conn?.id, root?.id) { mutableStateOf(false) }
    var newFolder by rememberSaveable(conn?.id, root?.id) { mutableStateOf(false) }
    if (conn != null && root != null) {
        if (showPicker) {
            VideoDestinationSheet(
                vm, conn.id, root, category,
                onPick = { category = it; showPicker = false },
                onNew = { showPicker = false; newFolder = true },
                onClose = { showPicker = false },
            )
        }
        if (newFolder) {
            var name by rememberSaveable { mutableStateOf("") }
            var creating by remember { mutableStateOf(false) }
            var createError by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { if (!creating) newFolder = false }, containerColor = M.container,
                title = { Text("New folder", style = Ty.headlineSm, color = M.onSurface) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Create a folder inside “${root.name}” in your Drive.", style = Ty.labelMd, color = M.onVariant)
                        if (creating) {
                            Text("Creating “${name.trim()}”…", style = Ty.bodyMd, color = M.onSurface)
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = M.secondary)
                        } else {
                            Field(name, { name = it; createError = null }, "Folder name")
                            createError?.let { Text(it, style = Ty.labelMd, color = M.error) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        creating = true
                        vm.createDriveCategory(conn, root.id, name.trim()) { result ->
                            creating = false
                            result.onSuccess {
                                category = it
                                newFolder = false
                            }.onFailure { createError = it.friendly() }
                        }
                    }, enabled = !creating && name.isNotBlank()) { Text("Create") }
                },
                dismissButton = { TextButton({ newFolder = false }, enabled = !creating) { Text("Cancel") } },
            )
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (conn == null || root == null) item {
            val why = when {
                vm.driveConns.isEmpty() -> "Connect your Google Drive in Settings first."
                vm.driveConns.none { it.canUpload } -> "Allow uploads on your Drive in Settings (Google Drive ▸ Manage)."
                else -> "Choose the folder that holds your videos in Settings (Google Drive ▸ Manage)."
            }
            EmptyState(Icons.Outlined.CloudUpload, "Videos upload to your Drive", why, "Open Settings") { nav.tab(Route.Settings) }
        } else {
            item { StepHeader(1, "Choose a destination folder") }
            if (ready.size > 1) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ready, key = { it.id }) { drive ->
                        Chip(drive.email, drive.id == conn.id) {
                            if (drive.id != conn.id) {
                                connId = drive.id
                                rootId = null
                            }
                        }
                    }
                }
            }
            if (conn.roots.size > 1) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(conn.roots, key = { it.id }) { folder ->
                        Chip(folder.name, folder.id == root.id) { rootId = folder.id }
                    }
                }
            }
            item {
                val path = if (category.isBlank()) root.name else "${root.name} / $category"
                DestinationCard(path, "${conn.email} · tap to change") { showPicker = true }
            }
            item { StepHeader(2, "Choose your videos") }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .35f), M.low)))
                        .clickable {
                            pending = VideoTarget(conn.id, root.id, category)
                            pick.launch(arrayOf("video/*"))
                        }.padding(vertical = 28.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudUpload, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
                    Text("Choose videos from your phone", style = Ty.headlineSm, color = M.onSurface)
                    Text("Sent straight to your Google Drive · pick several at once", style = Ty.labelMd, color = M.onVariant)
                }
            }
        }
        if (queue.isNotEmpty()) item { Text("Upload queue · ${queue.size}", style = Ty.headlineSm, color = M.onSurface) }
        items(queue, key = { it.queueId }) { u -> UploadRow(u, vm) }
    }
}
