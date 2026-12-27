@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every sheet / dialog the app can show, requested from anywhere via LocalUi. */
sealed interface Req {
    data class TrackMenu(val t: Track, val inPlaylist: Playlist? = null, val onRemoved: () -> Unit = {}) : Req
    data object SleepTimer : Req
    data class AddToPlaylist(val tracks: List<Track>, val done: () -> Unit = {}) : Req
    data class CreatePlaylist(val thenAdd: List<Track> = emptyList(), val done: () -> Unit = {}) : Req
    data class EditTrack(val t: Track) : Req
    data class SetSound(val t: Track) : Req
    data class MoveTrack(val t: Track) : Req
    data class MoveCopyTracks(val tracks: List<Track>, val done: () -> Unit = {}) : Req
    data class DeleteTracks(val tracks: List<Track>, val done: () -> Unit = {}) : Req
    data class PlaylistMenu(val p: Playlist, val onDeleted: () -> Unit = {}) : Req
    data class RenamePlaylist(val p: Playlist) : Req
    data class DeletePlaylist(val p: Playlist, val done: () -> Unit = {}) : Req
    data class AddSongsPicker(val p: Playlist) : Req
    data object CreateFolder : Req
    data class EditFolder(val f: Folder) : Req
    data class CreateSubfolder(val parent: Folder) : Req
    data class DeleteFolder(val f: Folder, val done: () -> Unit = {}) : Req
}
class Ui(val open: (Req) -> Unit)
val LocalUi = staticCompositionLocalOf { Ui {} }

@Composable
fun SheetHost(req: Req?, close: () -> Unit) {
    val vm = LocalVm.current; val pb = vm.playback
    when (req) {
        null -> {}
        is Req.TrackMenu -> {
            if (req.t.shared) {
                Sheet(close) { Text("Shared with you · Online only", color = M.onSurface) }
                return
            }
            val ui = LocalUi.current; val t = req.t; val fromPlayer = vm.showPlayer
            Sheet(close) {
                Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(t, 56.dp, 12.dp); Spacer(Modifier.width(14.dp))
                    Column { Text(t.title, style = Ty.headlineSm, color = M.onSurface, maxLines = 1); Text("${t.artist} · ${t.album}", style = Ty.labelMd, color = M.onVariant, maxLines = 1)
                        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { Badge(fmtSize(t.size), M.outline) } }
                }
                if (fromPlayer) SheetAction(Icons.Outlined.Bedtime, "Sleep timer", if (pb.sleepActive) (if (pb.sleepAtSongEnd) "Stops after this song" else "Stops in ${fmtTime(((pb.sleepLeftMs ?: 0) + 999) / 1000)}") else "Stop playback after a while") { close(); ui.open(Req.SleepTimer) }
                val isFav = vm.isFavSong(t)
                SheetAction(if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (isFav) "Remove from Favourites" else "Add to Favourites") { vm.toggleFavSong(t); close() }
                SheetAction(Icons.Outlined.PlaylistPlay, "Play next", "Top of queue") { pb.playNext(t); vm.say("Playing next", "success"); close() }
                SheetAction(Icons.Outlined.QueueMusic, "Add to queue", "End of queue") { pb.enqueue(t); vm.say("Added to queue", "success"); close() }
                SheetAction(Icons.Outlined.PlaylistAdd, "Add to playlist") { close(); ui.open(Req.AddToPlaylist(listOf(t))) }
                if (t.kind != "video") {
                    if (vm.dl.isDone(t.id) || vm.dl.isWorking(t.id)) SheetAction(Icons.Outlined.DownloadDone, if (vm.dl.isDone(t.id)) "Remove download" else "Cancel download") { vm.dl.remove(listOf(t.id), ownerOfSong(t.id)); close() }
                    else SheetAction(Icons.Outlined.Download, "Download", "Save the original file on this device") {
                        vm.dl.download(listOf(t.id), ownerOfSong(t.id)) { n -> vm.say(if (n < 0) "Waiting for Wi-Fi — change it in Settings" else "Download started") }; close()
                    }
                }
                if (req.inPlaylist != null) SheetAction(Icons.Outlined.RemoveCircleOutline, "Remove from ${req.inPlaylist.name}") { vm.removeFromPlaylist(req.inPlaylist, t.id, req.onRemoved); close() }
                SheetAction(Icons.Outlined.DriveFileMove, "Move to folder") { close(); ui.open(Req.MoveTrack(t)) }
                SheetAction(Icons.Outlined.Edit, "Edit info", "Title, artist, album") { close(); ui.open(Req.EditTrack(t)) }
                if (RingtoneMaker.supported && t.kind != "video") SheetAction(Icons.Outlined.Notifications, "Set as ringtone", "Ringtone, notification or alarm") { close(); ui.open(Req.SetSound(t)) }
                Spacer(Modifier.height(6.dp))
                SheetAction(Icons.Outlined.DeleteOutline, "Delete track", "Removes the file from your storage", danger = true) { close(); ui.open(Req.DeleteTracks(listOf(t))) }
            }
        }
        is Req.SleepTimer -> Sheet(close) {
            Text("Sleep timer", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 4.dp))
            Text(if (pb.sleepAtSongEnd) "Music stops after this song" else pb.sleepLeftMs?.let { "Music stops in ${fmtTime((it + 999) / 1000)}" } ?: "Choose when music should stop", style = Ty.labelMd, color = if (pb.sleepActive) M.secondary else M.onVariant, modifier = Modifier.padding(bottom = 10.dp))
            for (m in listOf(5, 10, 15, 30, 45, 60)) SheetAction(Icons.Outlined.Bedtime, "$m minutes") { pb.sleepIn(m); vm.say("Sleep timer: $m min", "success"); close() }
            SheetAction(Icons.Outlined.MusicNote, "End of this song") { pb.sleepAtEndOfSong(); vm.say("Stopping after this song", "success"); close() }
            if (pb.sleepActive) SheetAction(Icons.Outlined.Close, "Turn off timer", danger = true) { pb.cancelSleep(); vm.say("Sleep timer off"); close() }
        }
        is Req.AddToPlaylist -> {
            val ui = LocalUi.current
            Sheet(close) {
                Text("Add to playlist", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 8.dp))
                Text(if (req.tracks.size == 1) req.tracks[0].title else "${req.tracks.size} tracks", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.padding(bottom = 10.dp))
                SheetAction(Icons.Filled.Add, "New playlist") { close(); ui.open(Req.CreatePlaylist(req.tracks, req.done)) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(vm.playlists, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp)).clickable { vm.addTracksToPlaylist(p, req.tracks, req.done); close() }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Mosaic(p.coverTrackIds, Modifier.size(44.dp), 10.dp, urls = p.coverUrls); Spacer(Modifier.width(14.dp))
                            Column { Text(p.name, style = Ty.title, color = M.onSurface, maxLines = 1); Text("${p.trackCount} tracks", style = Ty.labelMd, color = M.outline) }
                        }
                    }
                }
                if (vm.playlists.isEmpty()) Text("No playlists yet — create one above.", style = Ty.bodyMd, color = M.outline, modifier = Modifier.padding(vertical = 12.dp))
            }
        }
        is Req.CreatePlaylist -> {
            var name by remember { mutableStateOf("") }; var desc by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
            Sheet(close) {
                Text("Create playlist", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                if (req.thenAdd.isNotEmpty()) Text("${req.thenAdd.size} track(s) will be added", style = Ty.labelMd, color = M.secondary, modifier = Modifier.padding(bottom = 10.dp))
                Field(name, { name = it }, "Playlist name"); Spacer(Modifier.height(10.dp))
                Field(desc, { desc = it }, "Description (optional)", singleLine = false, minLines = 2); Spacer(Modifier.height(16.dp))
                GradientButton(if (busy) "Creating…" else "Create playlist", Icons.Filled.Add, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && !busy) {
                    busy = true; vm.createPlaylist(name.trim(), desc.trim(), req.thenAdd) { ok -> busy = false; if (ok != null) { req.done(); close() } }
                }
            }
        }
        is Req.EditTrack -> {
            var title by remember { mutableStateOf(req.t.title) }; var artist by remember { mutableStateOf(req.t.artist) }; var album by remember { mutableStateOf(req.t.album) }
            Sheet(close) {
                Text("Edit info", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(req.t, 72.dp, 14.dp); Spacer(Modifier.width(14.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text("${fmtTime(req.t.duration.toLong())} · ${fmtSize(req.t.size)}", style = Ty.labelMd, color = M.onVariant) }
                }
                Field(title, { title = it }, "Title"); Spacer(Modifier.height(10.dp))
                Field(artist, { artist = it }, "Artist"); Spacer(Modifier.height(10.dp))
                Field(album, { album = it }, "Album"); Spacer(Modifier.height(16.dp))
                GradientButton("Save changes", Icons.Filled.Check, Modifier.fillMaxWidth(), enabled = title.isNotBlank()) { vm.editTrack(req.t, title.trim(), artist.trim().ifBlank { req.t.artist }, album.trim().ifBlank { req.t.album }) { close() } }
            }
        }
        is Req.SetSound -> RingtoneSheet(req.t, close)
        is Req.MoveTrack -> Sheet(close) {
            Text("Move to folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
            vm.folders.filter { it.id != req.t.folderId }.forEach { f -> SheetAction(Icons.Outlined.Folder, vm.folderPath(f), "${f.trackCount} tracks") { vm.moveTrack(req.t, f); close() } }
            if (vm.folders.size <= 1) Text("No other folders. Create one in Library → Folders.", style = Ty.bodyMd, color = M.outline)
        }
        is Req.MoveCopyTracks -> Sheet(close) {
            var copy by remember { mutableStateOf(false) }
            Text("${tracksLabel(req.tracks.size)} selected", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!copy, { copy = false }, label = { Text("Move") }, leadingIcon = { Icon(Icons.Outlined.DriveFileMove, null, Modifier.size(18.dp)) })
                FilterChip(copy, { copy = true }, label = { Text("Copy") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)) })
            }
            Text(if (copy) "Keeps the songs where they are and adds a copy in the folder you pick." else "Takes the songs out of their current folder.", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.padding(bottom = 6.dp))
            val sources = req.tracks.map { it.folderId }.toSet()
            vm.folders.filter { sources.size != 1 || it.id != sources.first() }.forEach { f ->
                SheetAction(Icons.Outlined.Folder, vm.folderPath(f), "${f.trackCount} tracks") { vm.moveCopyTracks(req.tracks, f, copy, req.done); close() }
            }
            if (vm.folders.size <= 1) Text("No other folders. Create one in Library → Folders.", style = Ty.bodyMd, color = M.outline)
        }
        is Req.DeleteTracks -> Confirm(
            if (req.tracks.size == 1) "Delete \"${req.tracks[0].title}\"?" else "Delete ${req.tracks.size} tracks?",
            "This removes the file from your storage and from all playlists. You'll have a few seconds to undo.", "Delete",
            { req.tracks.forEach(vm::deleteTrack); req.done() }, close,
        )
        is Req.PlaylistMenu -> {
            val ui = LocalUi.current
            Sheet(close) {
                Text(req.p.name, style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
                val isFav = vm.isFavPlaylist(req.p.id)
                SheetAction(if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (isFav) "Remove from Favourites" else "Add to Favourites") { vm.toggleFavPlaylist(req.p); close() }
                SheetAction(Icons.Outlined.Edit, "Rename") { close(); ui.open(Req.RenamePlaylist(req.p)) }
                SheetAction(Icons.Outlined.DeleteOutline, "Delete playlist", "Songs stay in your library", danger = true) { close(); ui.open(Req.DeletePlaylist(req.p, req.onDeleted)) }
            }
        }
        is Req.RenamePlaylist -> {
            var name by remember { mutableStateOf(req.p.name) }
            Sheet(close) {
                Text("Rename playlist", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                Field(name, { name = it }, "Playlist name"); Spacer(Modifier.height(16.dp))
                GradientButton("Save", Icons.Filled.Check, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { vm.renamePlaylist(req.p, name.trim()); close() }
            }
        }
        is Req.DeletePlaylist -> Confirm("Delete \"${req.p.name}\"?", "This can't be undone. The songs themselves stay in your library.", "Delete playlist", { vm.deletePlaylist(req.p, req.done) }, close)
        is Req.AddSongsPicker -> AddSongsPickerSheet(req.p, close)
        Req.CreateFolder -> {
            var name by remember { mutableStateOf("") }
            Sheet(close) {
                Text("New folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                Field(name, { name = it }, "Folder name (e.g. Chill)"); Spacer(Modifier.height(16.dp))
                GradientButton("Create folder", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { vm.createFolder(name.trim()); close() }
            }
        }
        is Req.CreateSubfolder -> {
            var name by remember { mutableStateOf("") }; var desc by remember { mutableStateOf("") }; var font by remember { mutableStateOf("default") }
            Sheet(close) {
                Text("New folder in \"${req.parent.name}\"", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                Field(name, { name = it }, "Folder name"); Spacer(Modifier.height(10.dp))
                Field(desc, { desc = it }, "Description (optional)", singleLine = false, minLines = 2); Spacer(Modifier.height(12.dp))
                FontPicker(name.ifBlank { "Preview" }, font) { font = it }; Spacer(Modifier.height(16.dp))
                GradientButton("Create folder", Icons.Filled.CreateNewFolder, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { vm.createFolder(name.trim(), req.parent.id, desc.trim(), font); close() }
            }
        }
        is Req.EditFolder -> {
            var name by remember { mutableStateOf(req.f.name) }; var desc by remember { mutableStateOf(req.f.description) }; var font by remember { mutableStateOf(req.f.titleFont) }
            var image by remember { mutableStateOf<android.net.Uri?>(null) }; var dropImage by remember { mutableStateOf(false) }
            val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { u -> if (u != null) { image = u; dropImage = false } }
            val shown: Any? = image ?: req.f.imageUrl.takeIf { it.isNotBlank() && !dropImage }
            Sheet(close) {
                Text("Edit folder", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)).background(M.high).clickable { pick.launch("image/*") }, contentAlignment = Alignment.Center) {
                        if (shown != null) coil.compose.AsyncImage(shown, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        else Icon(Icons.Outlined.AddPhotoAlternate, null, tint = M.outline, modifier = Modifier.size(30.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SoftButton(if (shown == null) "Add cover picture" else "Change picture", Icons.Outlined.Image, compact = true) { pick.launch("image/*") }
                        if (shown != null) SoftButton("Remove picture", Icons.Outlined.DeleteOutline, danger = true, compact = true) { image = null; dropImage = true }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Field(name, { name = it }, "Folder name"); Spacer(Modifier.height(10.dp))
                Field(desc, { desc = it }, "Description", singleLine = false, minLines = 2); Spacer(Modifier.height(12.dp))
                FontPicker(name.ifBlank { "Preview" }, font) { font = it }; Spacer(Modifier.height(16.dp))
                GradientButton("Save", Icons.Filled.Check, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { vm.updateFolder(req.f, name.trim(), desc.trim(), font, image, dropImage); close() }
            }
        }
        is Req.DeleteFolder -> Confirm("Delete folder \"${req.f.name}\"?", "All ${req.f.trackCount} tracks inside, and any folders within it, will be permanently deleted from your storage. This can't be undone.", "Delete folder", { vm.deleteFolder(req.f); req.done() }, close)
    }
}

/** Trim + preview + "set as ringtone / notification / alarm". Works from any song (downloads it first if it isn't saved offline). */
@Composable
fun RingtoneSheet(t: Track, close: () -> Unit) {
    val vm = LocalVm.current; val ctx = androidx.compose.ui.platform.LocalContext.current; val scope = rememberCoroutineScope()
    var src by remember { mutableStateOf<java.io.File?>(null) }
    var durMs by remember { mutableLongStateOf(0L) }
    var err by remember { mutableStateOf<String?>(null) }
    var startFrac by remember { mutableFloatStateOf(0f) }
    var lenSec by remember { mutableIntStateOf(30) }
    var kind by remember { mutableStateOf(SoundKind.RINGTONE) }
    var busy by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    val player = remember { arrayOfNulls<android.media.MediaPlayer>(1) }
    val handler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun stopPreview() { handler.removeCallbacksAndMessages(null); runCatching { player[0]?.release() }; player[0] = null; previewing = false }
    DisposableEffect(Unit) { onDispose { stopPreview() } }

    LaunchedEffect(t.id) {
        err = null
        val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                vm.dl.localFile(t.id) ?: java.io.File(ctx.cacheDir, "ringtone_src").apply { mkdirs() }.let { d ->
                    val f = java.io.File(d, "${t.id}.audio")
                    if (!f.exists() || f.length() == 0L) {
                        vm.api.http.newCall(okhttp3.Request.Builder().url(vm.api.streamUrl(t.id)).build()).execute().use { r ->
                            check(r.isSuccessful) { "Couldn't download the song" }
                            f.outputStream().use { o -> r.body!!.byteStream().copyTo(o) }
                        }
                    }
                    f
                }
            }
        }
        f.onSuccess { file -> src = file; durMs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RingtoneMaker.durationMs(file) }; if (durMs <= 0) err = "Couldn't read this song's length" }
            .onFailure { err = it.message ?: "Couldn't load the song" }
    }
    val lenMs = minOf(lenSec * 1000L, durMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
    val startMs = (startFrac * (durMs - lenMs).coerceAtLeast(0L)).toLong()

    fun preview() {
        val f = src ?: return
        if (previewing) { stopPreview(); return }
        vm.playback.exo.pause()
        runCatching {
            val mp = android.media.MediaPlayer().apply { setDataSource(f.path); prepare(); seekTo(startMs.toInt()); start() }
            player[0] = mp; previewing = true
            handler.postDelayed({ stopPreview() }, lenMs)
        }.onFailure { err = "Couldn't preview this clip" }
    }

    Sheet({ stopPreview(); close() }) {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(t, 56.dp, 12.dp); Spacer(Modifier.width(14.dp))
            Column { Text("Set as sound", style = Ty.headlineSm, color = M.onSurface); Text(t.title, style = Ty.labelMd, color = M.onVariant, maxLines = 1) }
        }
        if (!RingtoneMaker.supported) { Text("This needs Android 10 or newer.", style = Ty.bodyMd, color = M.error); return@Sheet }
        when {
            err != null -> Text(err!!, style = Ty.bodyMd, color = M.error, modifier = Modifier.padding(vertical = 12.dp))
            src == null || durMs <= 0 -> Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
                Text(if (vm.dl.localFile(t.id) == null) "Downloading the song…" else "Preparing…", style = Ty.bodyMd, color = M.onVariant)
            }
            else -> {
                Text("Type", style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SoundKind.values().forEach { k -> Chip(k.label, kind == k) { kind = k } } }
                Text("Length", style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(15, 20, 30, 40).forEach { s -> Chip("${s}s", lenSec == s) { lenSec = s; if (previewing) stopPreview() } } }
                Text("Start at ${fmtClock(startMs / 1000)}  →  ends ${fmtClock((startMs + lenMs) / 1000)}   (song is ${fmtClock(durMs / 1000)})", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.padding(top = 14.dp))
                Slider(startFrac, { startFrac = it; if (previewing) stopPreview() }, enabled = durMs > lenMs,
                    colors = SliderDefaults.colors(thumbColor = M.secondary, activeTrackColor = M.secondary, inactiveTrackColor = M.high))
                SheetAction(if (previewing) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (previewing) "Stop preview" else "Preview this clip", "Plays only the selected part") { preview() }
                Spacer(Modifier.height(8.dp))
                GradientButton(if (busy) "Saving…" else "Set as ${kind.label.lowercase()}", Icons.Filled.Check, Modifier.fillMaxWidth(), enabled = !busy) {
                    if (!RingtoneMaker.canWriteSettings(ctx)) {
                        vm.say("Turn on 'Modify system settings' for this app, then come back and tap Set again", "info")
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        return@GradientButton
                    }
                    stopPreview(); busy = true
                    scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val out = java.io.File(ctx.cacheDir, "ringtone_clip.m4a").also { it.delete() }
                                RingtoneMaker.clip(src!!, startMs, lenMs, out)
                                val uri = RingtoneMaker.install(ctx, out, "${t.title.take(40)} · Flix", kind); out.delete()
                                RingtoneMaker.setDefault(ctx, uri, kind)
                            }
                        }
                        busy = false
                        r.onSuccess { vm.say("${kind.label} set", "success"); close() }.onFailure { vm.say(it.message ?: "Couldn't set the ${kind.label.lowercase()}", "error") }
                    }
                }
            }
        }
    }
}


/** Picker for adding both uploaded library tracks and YouTube searched songs (with live suggestions) to a playlist. */
@Composable
private fun AddSongsPickerSheet(p: Playlist, close: () -> Unit) {
    val vm = LocalVm.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val chosen = remember { mutableStateMapOf<String, Track>() }
    var inPl by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tab by remember { mutableIntStateOf(0) } // 0 = Library, 1 = YouTube
    var libQuery by remember { mutableStateOf("") }
    var ytQuery by remember { mutableStateOf("") }
    var submittedYtQuery by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var ytResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var ytSearching by remember { mutableStateOf(false) }
    var ytErr by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    LaunchedEffect(p.id) {
        vm.playlistDetail(p.id).onSuccess { d -> inPl = d.tracks.map { it.id }.toSet() }
    }

    fun runYtSearch(raw: String) {
        val q = raw.trim()
        if (q.isBlank()) return
        ytQuery = q
        submittedYtQuery = q
        suggestions = emptyList()
        focusManager.clearFocus()
        searchJob?.cancel()
        searchJob = scope.launch {
            ytSearching = true
            ytErr = null
            try {
                val page = vm.youtubeMusic.search(q, YouTubeMusicFilter.SONGS)
                ytResults = page.results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ytResults = emptyList()
                ytErr = e.friendly()
            } finally {
                ytSearching = false
            }
        }
    }

    LaunchedEffect(tab, ytQuery) {
        if (tab != 1) return@LaunchedEffect
        val q = ytQuery.trim()
        if (q.isBlank()) {
            suggestions = emptyList()
            submittedYtQuery = ""
            ytResults = emptyList()
            ytErr = null
            return@LaunchedEffect
        }
        if (q == submittedYtQuery) return@LaunchedEffect
        delay(220)
        suggestions = try {
            vm.youtubeMusic.suggestions(q)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    Sheet(close) {
        Text("Add songs to ${p.name}", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 10.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Library", tab == 0) { tab = 0 }
            Chip("YouTube", tab == 1) { tab = 1 }
        }

        val activeQuery = if (tab == 0) libQuery else ytQuery
        Row(
            Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(M.high).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = activeQuery,
                onValueChange = { if (tab == 0) libQuery = it else ytQuery = it },
                singleLine = true,
                textStyle = Ty.bodyMd.copy(color = M.onSurface),
                cursorBrush = SolidColor(M.secondary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (tab == 1) runYtSearch(ytQuery) else focusManager.clearFocus()
                }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (activeQuery.isEmpty()) {
                        Text(
                            if (tab == 0) "Filter uploaded songs…" else "Search YouTube songs…",
                            style = Ty.bodyMd,
                            color = M.outline,
                            maxLines = 1,
                        )
                    }
                    inner()
                },
            )
            if (activeQuery.isNotEmpty()) {
                Icon(
                    Icons.Filled.Close,
                    "Clear",
                    tint = M.outline,
                    modifier = Modifier.size(18.dp).clickable {
                        if (tab == 0) libQuery = "" else ytQuery = ""
                    },
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        if (tab == 0) {
            val needle = libQuery.trim().lowercase()
            val libTracks = remember(vm.visibleTracks, inPl, needle) {
                vm.visibleTracks.filter {
                    it.id !in inPl && (needle.isEmpty() || it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle))
                }
            }
            LazyColumn(Modifier.heightIn(min = 180.dp, max = 360.dp)) {
                if (libTracks.isEmpty()) {
                    item {
                        EmptyState(
                            Icons.Outlined.MusicNote,
                            if (needle.isEmpty()) "No more library songs" else "No matches",
                            if (needle.isEmpty()) "All your uploaded songs are already in this playlist, or switch to YouTube." else "Try another search or switch to YouTube.",
                        )
                    }
                } else {
                    items(libTracks, key = { it.id }) { t ->
                        TrackRow(t, selectMode = true, selected = t.id in chosen, onClick = {
                            if (t.id in chosen) chosen.remove(t.id) else chosen[t.id] = t
                        })
                    }
                }
            }
        } else {
            val showSuggestions = suggestions.isNotEmpty() && ytQuery.trim() != submittedYtQuery
            val quickYt = remember(vm.ytSaved.size, vm.ytHistory.size, inPl) {
                (vm.ytSaved + vm.ytHistory).distinctBy { it.id }.filter { it.id !in inPl }
            }
            LazyColumn(Modifier.heightIn(min = 180.dp, max = 360.dp)) {
                when {
                    showSuggestions -> {
                        items(suggestions, key = { it }) { s ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { runYtSearch(s) }.padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(s, style = Ty.bodyMd, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Icon(
                                    Icons.Filled.NorthWest,
                                    "Use suggestion",
                                    tint = M.outline,
                                    modifier = Modifier.size(18.dp).clickable { ytQuery = s },
                                )
                            }
                        }
                    }
                    ytSearching -> {
                        item {
                            Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = M.secondary)
                            }
                        }
                    }
                    ytErr != null -> {
                        item { EmptyState(Icons.Outlined.CloudOff, "YouTube search failed", ytErr!!, "Retry") { runYtSearch(ytQuery) } }
                    }
                    submittedYtQuery.isNotBlank() -> {
                        val visible = ytResults.filter { it.id !in inPl }
                        if (visible.isEmpty()) {
                            item { EmptyState(Icons.Outlined.SearchOff, "No songs found", "Try another query on YouTube.") }
                        } else {
                            items(visible, key = { it.id }) { t ->
                                TrackRow(t, selectMode = true, selected = t.id in chosen, onClick = {
                                    if (t.id in chosen) chosen.remove(t.id) else chosen[t.id] = t
                                })
                            }
                        }
                    }
                    quickYt.isNotEmpty() -> {
                        item { Text("RECENT & SAVED ON YOUTUBE", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)) }
                        items(quickYt, key = { it.id }) { t ->
                            TrackRow(t, selectMode = true, selected = t.id in chosen, onClick = {
                                if (t.id in chosen) chosen.remove(t.id) else chosen[t.id] = t
                            })
                        }
                    }
                    else -> {
                        item { EmptyState(Icons.Outlined.Search, "Search YouTube", "Type a song or artist name above to see suggestions and add tracks.") }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        GradientButton(
            if (chosen.isEmpty()) "Select songs" else "Add ${chosen.size} song(s)",
            Icons.Filled.Add,
            Modifier.fillMaxWidth(),
            enabled = chosen.isNotEmpty(),
        ) {
            vm.addTracksToPlaylist(p, chosen.values.toList())
            close()
        }
    }
}
