package com.muxics.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private fun String.roleName() = if (this == "editor") "Editor" else "Viewer"

@Composable
private fun RolePicker(role: String, enabled: Boolean, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled, onClick = { open = true }) {
            Text(role.roleName(), color = M.secondary)
            Icon(Icons.Filled.ArrowDropDown, null, tint = M.secondary)
        }
        DropdownMenu(open, { open = false }, containerColor = M.high) {
            listOf("viewer", "editor").forEach { option ->
                DropdownMenuItem(text = { Text(option.roleName(), color = M.onSurface) }, onClick = {
                    open = false
                    if (role != option) change(option)
                })
            }
        }
    }
}

@Composable
private fun RowScope.Person(user: ShareUser) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(M.highest), contentAlignment = Alignment.Center) {
        Text(user.name.split(' ').take(2).joinToString("") { it.take(1) }.uppercase(), style = Ty.labelLg, color = M.secondary)
    }
    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
        Text(user.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("@${user.handle}", style = Ty.labelSm, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SharePicker(initial: ShareTarget, close: () -> Unit) {
    var target by remember(initial) { mutableStateOf(initial) }
    key(target) { ShareForm(target, { target = it }, close) }
}

@Composable
private fun ShareForm(target: ShareTarget, openSource: (ShareTarget) -> Unit, close: () -> Unit) {
    val vm = LocalVm.current
    val api = vm.api.library
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateMapOf<String, String>() }
    var people by remember { mutableStateOf(emptyList<ShareUser>()) }
    var grants by remember { mutableStateOf<List<Grant>?>(null) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Grant?>(null) }

    LaunchedEffect(query, cursor, retry) {
        val term = query
        val page = cursor
        if (page == null) people = emptyList()
        loading = true
        searchError = null
        try {
            if (term.isNotEmpty() && page == null) delay(250)
            val results = api.directory(term, page)
            ensureActive()
            people = (people + results.users).distinctBy { it.id }
            more = results.nextCursor
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { searchError = e.friendly() }
        finally { if (isActive) loading = false }
    }
    LaunchedEffect(retry) {
        if (grants == null) {
            error = null
            try { grants = api.grants(target) }
            catch (e: Exception) { error = e.friendly() }
        }
    }
    fun save(clear: Boolean = false, action: suspend () -> List<Grant>) {
        if (saving) return
        saving = true
        error = null
        scope.launch {
            try {
                grants = action()
                if (clear) selected.clear()
                vm.say("Sharing updated", "success")
            } catch (e: Exception) { error = e.friendly() }
            finally { saving = false }
        }
    }

    Sheet(close) {
        Text("Share ${target.name}", style = Ty.headlineSm, color = M.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        Field(query, { query = it.take(100); more = null; cursor = null }, "Search by name or handle", Modifier.fillMaxWidth())
        val access = grants.orEmpty()
        val direct = access.filter { it.sourceId == target.id }.map { it.user.id }.toSet()
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 410.dp).weight(1f, fill = false)) {
            if (access.isNotEmpty() && query.isBlank()) {
                item { SectionHeader("People with access") }
                items(access) { g ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
                        Person(g.user)
                        if (g.sourceId == target.id) {
                            RolePicker(g.role, !saving) { role -> save { api.share(target, mapOf(g.user.id to role)) } }
                            IconBtn(Icons.Outlined.Close, "Remove access", M.error) { if (!saving) removing = g }
                        } else {
                            TextButton(enabled = !saving, onClick = { openSource(ShareTarget("folder", g.sourceId, g.sourceName)) }) {
                                Text("${g.role.roleName()} via ${g.sourceName}", Modifier.widthIn(max = 125.dp),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = M.secondary)
                            }
                        }
                    }
                }
            }
            item { SectionHeader("People") }
            items(people, key = { it.id }) { u ->
                val role = selected[u.id]
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(enabled = !saving && u.id !in direct) {
                    if (role == null) selected[u.id] = "viewer" else selected.remove(u.id)
                }, verticalAlignment = Alignment.CenterVertically) {
                    Person(u)
                    if (u.id in direct) Badge("Has access")
                    else {
                        if (role != null) RolePicker(role, !saving) { selected[u.id] = it }
                        Checkbox(role != null, onCheckedChange = null, modifier = Modifier.padding(10.dp))
                    }
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = M.secondary) }
            else if (searchError == null) {
                if (people.isEmpty()) item { Text("No users found", color = M.onVariant) }
                more?.let { next -> item { LaunchedEffect(next) { cursor = next } } }
            }
        }
        (error ?: searchError)?.let {
            Text(it, color = M.error)
            if (grants == null || searchError != null) TextButton(onClick = { retry++ }) { Text("Retry", color = M.secondary) }
        }
        GradientButton(if (saving) "Saving…" else "Share · ${selected.size} selected", Icons.Outlined.Share,
            Modifier.fillMaxWidth(), enabled = !saving && selected.isNotEmpty() && grants != null) {
            val roles = selected.toMap()
            save(clear = true) { api.share(target, roles) }
        }
    }
    removing?.let { g ->
        val remaining = grants.orEmpty().remainingRole(g.user.id, target.id)
        Confirm("Remove ${g.user.name}?", remaining?.let { "They will still have ${it.roleName()} access through a parent folder." }
            ?: "They will lose access to ${target.name} through this share.", "Remove", {
            removing = null
            save { api.revoke(target, g.user.id) }
        }, { removing = null })
    }
}

@Composable
fun SharedEntry(movies: FlixNav? = null) {
    val vm = LocalVm.current
    if (!vm.sharingAvailable && vm.sharingError == null) return
    var open by remember { mutableStateOf(false) }
    SheetAction(Icons.Outlined.People, "Shared with me", if (movies == null) "Music folders" else "Videos") { open = true }
    if (open) SharedBrowser(movies) { open = false }
}

@Composable
fun SharedBrowser(movies: FlixNav?, initialFolderId: String? = null, close: () -> Unit) {
    val vm = LocalVm.current
    val library = vm.shared
    var folderId by remember(initialFolderId) { mutableStateOf(initialFolderId) }
    val folder = library.folders.find { it.id == folderId }
    val children = library.folders.filter { movies == null && it.parentId == folder?.id }
    val media = library.tracks.filter { if (movies != null) it.kind == "video" else folder != null && it.folderId == folder.id }
    var editing by remember { mutableStateOf<Track?>(null) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var uploadFolder by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val destination = uploadFolder
        if (uris.isNotEmpty() && destination != null) vm.enqueueUploads(uris, destination)
        uploadFolder = null
    }
    LaunchedEffect(folderId) {
        vm.refreshSharing()
        while (isActive) {
            delay(20_000)
            if (!vm.sharingBusy) vm.refreshSharing()
        }
    }
    LaunchedEffect(library) {
        if (folder?.role != "editor") creating = false
        if (editing != null && library.tracks.none { it.id == editing?.id && it.shareRole == "editor" }) editing = null
    }
    Sheet(close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (folder != null) IconBtn(Icons.AutoMirrored.Filled.ArrowBack, "Up") { folderId = folder.parentId }
            Text(folder?.name ?: "Shared with me", Modifier.weight(1f), style = Ty.headlineSm, color = M.onSurface)
            IconBtn(Icons.Filled.Refresh, "Refresh") { vm.refreshSharing() }
        }
        if (vm.sharingBusy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = M.secondary)
        vm.sharingError?.let { SheetAction(Icons.Filled.Refresh, "Retry", it) { vm.refreshSharing() } }
        if (folder?.role == "editor") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton("New folder", Icons.Filled.CreateNewFolder, compact = true) { creating = true }
                SoftButton("Upload", Icons.Filled.CloudUpload, compact = true) { uploadFolder = folder.id; picker.launch(arrayOf("audio/*")) }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            items(vm.uploads.filter { folder != null && it.folderId == folder.id }) { upload ->
                Text("${upload.name} · ${upload.error ?: upload.status}", color = M.onVariant, style = Ty.labelMd)
                if (upload.status == UpStatus.Failed) TextButton(onClick = { vm.retry(upload) }) { Text("Retry") }
            }
            items(children) { child ->
                SheetAction(Icons.Filled.Folder, child.name, "${child.owner.name} · ${child.role.roleName()}") { folderId = child.id }
            }
            items(media) { track ->
                Row(Modifier.fillMaxWidth().heightIn(min = 66.dp).clickable(enabled = !vm.sharingBusy) {
                    vm.refreshSharing { fresh ->
                        if (!scope.isActive) return@refreshSharing
                        val next = fresh.tracks.firstOrNull { it.id == track.id }
                        if (next == null) vm.say("Access is no longer available", "error")
                        else {
                            close()
                            if (movies != null) movies.go(FlixRoute.Player(next.id))
                            else {
                                val queue = fresh.tracks.filter { it.kind == next.kind && it.folderId == next.folderId }
                                vm.playback.playFrom(queue, next, "Shared with me")
                            }
                        }
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                    Cover(track, 44.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(track.title, color = M.onSurface, style = Ty.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${track.shareOwner?.name} · ${track.shareRole.orEmpty().roleName()}", color = M.onVariant, style = Ty.labelMd)
                    }
                    if (track.shareRole == "editor") IconBtn(Icons.Filled.Edit, "Edit") { editing = track }
                    Icon(Icons.Filled.PlayArrow, "Play", tint = M.secondary)
                }
            }
            if (media.isEmpty() && children.isEmpty() && !vm.sharingBusy && vm.sharingError == null)
                item { Text(if (folder == null) "Nothing shared with you yet" else "This folder is empty",
                    Modifier.padding(vertical = 28.dp), color = M.onVariant) }
        }
    }
    if (creating || editing != null) SharedEdit(editing, folder) { editing = null; creating = false }
}

@Composable
private fun SharedEdit(track: Track?, folder: SharedFolder?, close: () -> Unit) {
    val vm = LocalVm.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(track?.title.orEmpty()) }
    var artist by remember { mutableStateOf(track?.artist.orEmpty()) }
    var album by remember { mutableStateOf(track?.album.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit(action: suspend (LibraryApi) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action(vm.api.library); vm.refreshSharing(); close() }
            catch (e: Exception) { error = e.friendly(); vm.refreshSharing() }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = close, containerColor = M.low,
        title = { Text(if (track == null) "New folder" else "Edit details", color = M.onSurface) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(title, { title = it }, if (track == null) "Name" else "Title")
                if (track?.kind == "audio") {
                    Field(artist, { artist = it }, "Artist")
                    Field(album, { album = it }, "Album")
                    val destinations = vm.shared.destinations(track)
                    if (destinations.isNotEmpty()) SectionHeader("Move song to")
                    destinations.forEach { dest ->
                        SheetAction(Icons.Filled.Folder, dest.name) { submit { it.moveShared(track.id, dest.id) } }
                    }
                }
                error?.let { Text(it, color = M.error) }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel", color = M.onVariant) } },
        confirmButton = { TextButton(enabled = !busy && title.isNotBlank(), onClick = {
            submit { api ->
                if (track == null) api.newSharedFolder(requireNotNull(folder).id, title.trim())
                else api.editShared(track, title, artist, album)
            }
        }) { Text("Save", color = M.secondary) } })
}
