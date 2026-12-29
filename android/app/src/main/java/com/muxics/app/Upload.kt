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
import kotlinx.coroutines.launch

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

/** Browse real Google Drive folders for the upload destination. */
@Composable
private fun UploadDriveFolderSheet(
    vm: Vm,
    connectionId: String,
    initialPath: List<Vm.DriveRoot>,
    onPick: (List<Vm.DriveRoot>) -> Unit,
    onClose: () -> Unit,
) {
    var path by remember { mutableStateOf(initialPath) }
    var locations by remember { mutableStateOf(listOf(initialPath.first())) }
    LaunchedEffect(connectionId) {
        try { locations = vm.driveLocations(connectionId) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The current location remains usable. */ }
    }
    var children by remember { mutableStateOf<List<Vm.DriveRoot>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var creatingFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var createBusy by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(connectionId, path.last().id, retry) {
        children = null
        error = null
        try {
            children = vm.driveFolders(connectionId, path.last().id, path.first().id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }

    if (creatingFolder) {
        AlertDialog(
            onDismissRequest = { if (!createBusy) creatingFolder = false },
            containerColor = M.container,
            title = { Text("New Drive folder", style = Ty.headlineSm, color = M.onSurface) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Inside ${path.last().name}", style = Ty.labelMd, color = M.onVariant)
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it; createError = null },
                        singleLine = true,
                        enabled = !createBusy,
                        placeholder = { Text("Folder name") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    if (createError != null) {
                        Text(createError!!, style = Ty.labelMd, color = M.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !createBusy && newFolderName.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = newFolderName.trim()
                        createBusy = true
                        createError = null
                        scope.launch {
                            try {
                                val created = vm.createDriveFolder(connectionId, path.last().id, trimmed, path.first().id)
                                creatingFolder = false
                                newFolderName = ""
                                if (created != null) {
                                    path = path + created
                                } else {
                                    retry++
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                createError = e.friendly()
                            } finally {
                                createBusy = false
                            }
                        }
                    },
                ) {
                    Text(if (createBusy) "Creating…" else "Create")
                }
            },
            dismissButton = {
                TextButton(enabled = !createBusy, onClick = { creatingFolder = false }) { Text("Cancel") }
            },
        )
    }

    Sheet(onClose) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Drive folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { newFolderName = ""; createError = null; creatingFolder = true },
            ) {
                Icon(Icons.Outlined.CreateNewFolder, null, tint = M.secondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New folder", color = M.secondary)
            }
        }
        if (locations.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(locations, key = { it.id }) { location ->
                    Chip(location.name, path.first().id == location.id) { path = listOf(location) }
                }
            }
        }
        Text(path.joinToString(" / ") { it.name }, style = Ty.labelMd, color = M.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (path.size > 1) {
            SheetAction(Icons.Outlined.ArrowBack, "Up to ${path[path.lastIndex - 1].name}") { path = path.dropLast(1) }
        }
        val folders = children
        when {
            error != null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(error!!, style = Ty.bodyMd, color = M.error)
                    TextButton(onClick = { retry++ }) {
                        Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry loading folders")
                    }
                }
            }
            folders == null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = M.secondary, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Text("Loading folders…", style = Ty.labelMd, color = M.onVariant)
                }
            }
            folders.isEmpty() -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.FolderOpen, null, tint = M.outline, modifier = Modifier.size(32.dp))
                    Text("No subfolders", style = Ty.bodyMd, color = M.onVariant)
                }
            }
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 320.dp)) {
                items(folders, key = { it.id }) { folder ->
                    SheetAction(Icons.Outlined.Folder, folder.name) { path = path + folder }
                }
            }
        }
        GradientButton("Use this folder", Icons.Outlined.FolderOpen, Modifier.fillMaxWidth()) { onPick(path) }
    }
}

@Composable
private fun VideoUploadPane(nav: Nav, vm: Vm) {
    val ready = vm.driveConns.filter { it.canUpload && !it.needsReconnect }
    var connId by rememberSaveable { mutableStateOf<String?>(null) }
    val conn = ready.firstOrNull { it.id == connId } ?: ready.firstOrNull()
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    var showFolders by rememberSaveable(conn?.id) { mutableStateOf(false) }
    var showDrivePicker by rememberSaveable { mutableStateOf(false) }
    var drivePath by remember(conn?.id) { mutableStateOf(listOf(Vm.DriveRoot("root", "My Drive"))) }
    var pending by rememberSaveable { mutableStateOf<VideoTarget?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = pending
        pending = null
        if (target != null && uris.isNotEmpty()) vm.enqueueVideoUploads(uris, target)
    }
    val queue = vm.uploads.filter { it.video != null }
    if (showCategories) VideoCategoryPicker(vm, categoryId, null, { id ->
        categoryId = id
        showCategories = false
    }) { showCategories = false }
    if (showDrivePicker && ready.isNotEmpty()) {
        Sheet({ showDrivePicker = false }) {
            Text("Choose Google Drive", style = Ty.headlineSm, color = M.onSurface)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(ready, key = { it.id }) { drive ->
                    val selected = drive.id == conn?.id
                    val driveFree = if (drive.limit != null && drive.usage != null) (drive.limit - drive.usage).coerceAtLeast(0) else null
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) M.secondary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                connId = drive.id
                                showDrivePicker = false
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            if (selected) Icons.Filled.Check else Icons.Outlined.CloudQueue,
                            null,
                            tint = if (selected) M.secondary else M.onVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(drive.email, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            driveFree?.let {
                                Text("${formatDriveSpace(it)} available", style = Ty.labelMd, color = M.onVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFolders && conn != null) UploadDriveFolderSheet(vm, conn.id, drivePath, {
        drivePath = it
        showFolders = false
    }) { showFolders = false }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp, 8.dp, 18.dp, 190.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (conn == null && (!vm.loaded || vm.loading)) item {
            Box(
                Modifier.fillMaxWidth().height(260.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = M.secondary, modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                    Text("Loading Google Drives…", style = Ty.labelMd, color = M.onVariant)
                }
            }
        } else if (conn == null) item {
            val why = if (vm.driveConns.isEmpty()) "Connect a Google Drive in Settings." else "Allow uploads for your Drive in Settings."
            EmptyState(Icons.Outlined.CloudUpload, "Choose a Drive for uploads", why, "Open Settings") { nav.tab(Route.Settings) }
        } else {
            val limit = conn.limit
            val used = conn.usage
            val sharedDrive = drivePath.first().id != "root"
            val free = if (!sharedDrive && limit != null && used != null) (limit - used).coerceAtLeast(0) else null
            val path = categoryId?.let(vm::videoBreadcrumbs).orEmpty()

            item { StepHeader(1, "Google Drive") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(M.low),
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .then(if (ready.size > 1) Modifier.clickable { showDrivePicker = true } else Modifier)
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.CloudQueue, null, tint = M.secondary, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(conn.email, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (ready.size > 1) {
                                    Text("Tap to switch Google Drive", style = Ty.labelMd, color = M.onVariant)
                                }
                            }
                            if (ready.size > 1) {
                                Icon(Icons.Outlined.UnfoldMore, null, tint = M.onVariant, modifier = Modifier.size(20.dp))
                            }
                        }

                        val ratio = if (!sharedDrive && limit != null && limit > 0 && used != null) {
                            (used.toDouble() / limit).toFloat().coerceIn(0f, 1f)
                        } else null
                        if (ratio != null) {
                            LinearProgressIndicator(
                                progress = { ratio },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                color = if (free == 0L) M.error else M.secondary,
                                trackColor = M.high,
                                drawStopIndicator = {},
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val quotaLabel = if (sharedDrive) "Shared drive storage checked on upload"
                            else free?.let { "${formatDriveSpace(it)} available" } ?: "No storage limit reported"
                            Text(quotaLabel, style = Ty.labelMd, color = if (free == 0L) M.error else M.onVariant)
                            if (ratio != null) {
                                Text("${(ratio * 100).toInt()}% used", style = Ty.labelMd, color = M.outline)
                            }
                        }
                    }

                    HorizontalDivider(color = M.high, modifier = Modifier.padding(horizontal = 16.dp))

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showFolders = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(M.secondary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = M.secondary, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                drivePath.joinToString(" / ") { it.name },
                                style = Ty.title,
                                color = M.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("Physical Drive folder", style = Ty.labelMd, color = M.onVariant)
                        }
                        Icon(Icons.Outlined.UnfoldMore, null, tint = M.onVariant, modifier = Modifier.size(20.dp))
                    }
                }
            }

            item { Spacer(Modifier.height(2.dp)) }
            item { StepHeader(2, "Flixisx category") }
            item {
                DestinationCard(
                    path.takeIf { it.isNotEmpty() }?.joinToString(" / ") { it.name } ?: "Uncategorized",
                    "Choose a category or subcategory",
                ) { showCategories = true }
            }

            item { Spacer(Modifier.height(2.dp)) }
            item { StepHeader(3, "Video files") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(M.low)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "Pick one or more videos from your device to upload straight into this folder and category.",
                        style = Ty.bodyMd,
                        color = M.onVariant,
                    )
                    GradientButton("Choose videos", Icons.Outlined.CloudUpload, Modifier.fillMaxWidth(), enabled = free != 0L) {
                        pending = VideoTarget(conn.id, drivePath.last().id, path.lastOrNull()?.id, sharedDrive)
                        pick.launch(arrayOf("video/*"))
                    }
                }
            }
        }
        if (queue.isNotEmpty()) item { Text("Upload queue · ${queue.size}", style = Ty.headlineSm, color = M.onSurface) }
        items(queue, key = { it.queueId }) { u -> UploadRow(u, vm) }
    }
}
