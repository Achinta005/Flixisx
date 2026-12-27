@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Vertical list whose rows can be dragged by a handle. Rows have a fixed height so neighbours can shift smoothly. */
@Composable
fun <T> ReorderList(
    items: List<T>, key: (T) -> Any, rowHeight: Dp, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(0.dp),
    header: (@Composable () -> Unit)? = null, onMove: (from: Int, to: Int) -> Unit, row: @Composable (item: T, index: Int, handle: @Composable () -> Unit) -> Unit,
) {
    var dragIdx by remember { mutableIntStateOf(-1) }; var dy by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { rowHeight.toPx() }
    val target = if (dragIdx >= 0) (dragIdx + (dy / rowPx).roundToInt()).coerceIn(0, (items.size - 1).coerceAtLeast(0)) else -1
    LazyColumn(modifier, contentPadding = contentPadding) {
        if (header != null) item { header() }
        itemsIndexed(items, key = { _, it -> key(it) }) { i, item ->
            val shift = when { dragIdx < 0 || i == dragIdx -> 0f; dragIdx < target && i in (dragIdx + 1)..target -> -rowPx; dragIdx > target && i in target until dragIdx -> rowPx; else -> 0f }
            Box(Modifier.height(rowHeight).zIndex(if (i == dragIdx) 1f else 0f).graphicsLayer { translationY = if (i == dragIdx) dy else shift; if (i == dragIdx) { scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 24f } }) {
                row(item, i) {
                    Icon(Icons.Filled.DragIndicator, "Reorder", tint = M.outline, modifier = Modifier.size(32.dp).padding(end = 8.dp).pointerInput(i, items.size) {
                        detectDragGestures(
                            onDragStart = { dragIdx = i; dy = 0f },
                            onDrag = { c, d -> c.consume(); dy += d.y },
                            onDragEnd = { val to = target; val from = dragIdx; dragIdx = -1; dy = 0f; if (to >= 0 && to != from) onMove(from, to) },
                            onDragCancel = { dragIdx = -1; dy = 0f },
                        )
                    })
                }
            }
        }
    }
}

@Composable
private fun HeroHeader(cover: @Composable () -> Unit, kind: String, title: String, sub: String, desc: String? = null, titleStyle: androidx.compose.ui.text.TextStyle = Ty.headlineMd, actions: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        cover()
        Spacer(Modifier.height(8.dp))
        Text(kind, style = Ty.labelSm, color = M.onSurface, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .14f)).padding(horizontal = 10.dp, vertical = 3.dp))
        Text(title, style = titleStyle, color = M.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(sub, style = Ty.labelMd, color = M.onVariant)
        if (!desc.isNullOrBlank()) Text(desc, style = Ty.bodyMd, color = M.onVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        actions()
    }
}

@Composable
private fun CollectionOverview(
    title: String,
    summary: String,
    description: String,
    cover: @Composable (Modifier) -> Unit,
    titleStyle: TextStyle = Ty.headlineSm,
    parent: String? = null,
    actions: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember(title, description) { mutableStateOf(false) }
    var truncated by remember(title, description) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = truncated || expanded) { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cover(Modifier.size(72.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (parent != null) {
                    Text(parent, style = Ty.labelSm, color = M.onVariant, maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) truncated = true })
                }
                Text(title, style = titleStyle, color = M.onSurface, maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) truncated = true })
                Text(summary, style = Ty.labelMd, color = M.onVariant)
                if (description.isNotBlank()) {
                    Text(description, style = Ty.labelMd, color = M.onVariant, maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) truncated = true })
                }
            }
            if (truncated) {
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    if (expanded) "Collapse details" else "Expand details",
                    tint = M.onVariant, modifier = Modifier.size(18.dp),
                )
            }
        }
        actions()
    }
}

@Composable
private fun PlayShuffle(tracks: List<Track>, label: String, compact: Boolean = false, trailing: @Composable RowScope.() -> Unit = {}) {
    val pb = LocalVm.current.playback
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GradientButton("Play", Icons.Filled.PlayArrow, Modifier.weight(1f), enabled = tracks.isNotEmpty(), compact = compact) { pb.play(tracks, label = label) }
        SoftButton("Shuffle", Icons.Filled.Shuffle, Modifier.weight(1f), compact = compact) { if (tracks.isNotEmpty()) pb.play(tracks, label = label, shuffled = true) }
        trailing()
    }
}

// ── Playlist detail ───────────────────────────────────────────────────────
@Composable
fun PlaylistDetailScreen(id: String, nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val summary = vm.playlists.firstOrNull { it.id == id }
    var tracks by remember { mutableStateOf<List<Track>?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // reload whenever the library/playlists refresh (add/remove/delete elsewhere)
    LaunchedEffect(id, vm.playlists, vm.tracks) { vm.playlistDetail(id).onSuccess { d -> tracks = d.tracks.filter { t -> t.youtubeVideoId != null || vm.visibleTracks.any { it.id == t.id } }; err = null }.onFailure { err = it.friendly() } }
    if (summary == null && vm.loaded) { LaunchedEffect(Unit) { nav.back() }; return }
    val p = summary ?: return
    Column(Modifier.fillMaxSize()) {
        TopBar("Playlist", { nav.back() }) {
            val fav = vm.isFavPlaylist(p.id)
            IconBtn(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (fav) "Unfavourite" else "Favourite", tint = if (fav) Color(0xFFFF4081) else M.onSurface) { vm.toggleFavPlaylist(p) }
            IconBtn(Icons.Filled.MoreVert, "More") { ui.open(Req.PlaylistMenu(p) { nav.back() }) }
        }
        val list = tracks
        when {
            list == null && err != null -> EmptyState(Icons.Outlined.CloudOff, "Couldn't load playlist", err!!)
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = M.secondary) }
            else -> ReorderList(
                list, { it.id }, 64.dp, Modifier.fillMaxSize(), PaddingValues(16.dp, 0.dp, 16.dp, 190.dp),
                header = {
                    val duration = if (p.totalDuration > 0) " · ${fmtTotal(p.totalDuration)}" else ""
                    CollectionOverview(
                        p.name, tracksLabel(list.size) + duration, p.description,
                        cover = { Mosaic(p.coverTrackIds, it, 14.dp, urls = p.coverUrls) },
                    ) {
                        PlayShuffle(list, p.name, compact = true) {
                            IconBtn(Icons.Filled.PlaylistAdd, "Add songs", M.onSurface) { ui.open(Req.AddSongsPicker(p)) }
                        }
                        KeepOfflineButton(ownerOfPlaylist(p.id), list, Modifier.fillMaxWidth())
                    }
                    if (list.isEmpty()) EmptyState(Icons.Outlined.QueueMusic, "This playlist is empty", "Add songs from your library or YouTube.", "Add songs") { ui.open(Req.AddSongsPicker(p)) }
                },
                onMove = { from, to -> val m = list.toMutableList(); m.add(to, m.removeAt(from)); tracks = m; scope.launch { vm.reorder(p, m.map { it.id }) } },
            ) { t, _, handle ->
                TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, dragHandle = handle, onClick = { pb.play(list, list.indexOfFirst { it.id == t.id }.coerceAtLeast(0), p.name, refill = playlistRefill(vm, p.id, list)) }, onMore = { ui.open(Req.TrackMenu(t, inPlaylist = p) { }) })
            }
        }
    }
}


// ── Folder detail ─────────────────────────────────────────────────────────
@Composable
fun FolderDetailScreen(id: String, nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val f = vm.folders.firstOrNull { it.id == id }
    if (f == null && vm.loaded) { LaunchedEffect(Unit) { nav.back() }; return }
    if (f == null) return
    var sharing by remember { mutableStateOf(false) }
    if (sharing) SharePicker(ShareTarget("folder", f.id, f.name)) { sharing = false }
    val tracks = vm.visibleTracks.filter { it.folderId == id }
    val selected = remember { mutableStateListOf<String>() }
    val selecting = selected.isNotEmpty()
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        TopBar(if (selecting) "${selected.size} selected" else "Folder", { if (selecting) selected.clear() else nav.back() }) { if (selecting) TextButton(onClick = { selected.clear(); selected.addAll(tracks.map { it.id }) }) { Text("Select all", color = M.secondary, style = Ty.labelLg) } else {
            if (vm.sharingAvailable) IconBtn(Icons.Outlined.Share, "Share folder", M.secondary) { sharing = true }
            IconBtn(Icons.Outlined.Edit, "Edit folder", M.outline) { ui.open(Req.EditFolder(f)) }; IconBtn(Icons.Outlined.DeleteOutline, "Delete folder", M.outline) { ui.open(Req.DeleteFolder(f) { nav.back() }) } } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                val subs = vm.childFolders(f.id)
                val counts = tracksLabel(tracks.size) + when (subs.size) {
                    0 -> ""
                    1 -> " · 1 folder"
                    else -> " · ${subs.size} folders"
                }
                CollectionOverview(
                    f.name, counts, f.description,
                    titleStyle = folderTitleStyle(Ty.headlineSm, f.titleFont),
                    parent = f.parentId?.let { vm.folderPath(f).substringBeforeLast(" / ", "") }?.takeIf { it.isNotBlank() },
                    cover = { modifier ->
                        val color = runCatching { Color(android.graphics.Color.parseColor(f.color)) }.getOrDefault(M.primaryContainer)
                        Box(
                            modifier.clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(color, M.tertiaryContainer))),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (f.imageUrl.isNotBlank()) {
                                coil.compose.AsyncImage(f.imageUrl, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            } else {
                                Icon(Icons.Filled.Folder, null, tint = Color.White, modifier = Modifier.size(32.dp))
                            }
                        }
                    },
                ) {
                    PlayShuffle(tracks, f.name, compact = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftButton("New folder", Icons.Filled.CreateNewFolder, Modifier.weight(1f), compact = true) { ui.open(Req.CreateSubfolder(f)) }
                        SoftButton("Upload", Icons.Outlined.CloudUpload, Modifier.weight(1f), compact = true) { nav.go(Route.Upload) }
                    }
                    KeepOfflineButton(ownerOfFolder(f.id), tracks, Modifier.fillMaxWidth())
                }
            }
            val subFolders = vm.childFolders(id)
            if (subFolders.isNotEmpty()) item(key = "subfolders") {
                SettingsGroup("Folders · ${subFolders.size}") {
                    subFolders.forEach { c -> SettingsRow(Icons.Filled.Folder, c.name, c.description.ifBlank { tracksLabel(c.trackCount) }, tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { nav.go(Route.Folder(c.id)) } }
                }
            }
            if (tracks.isEmpty() && subFolders.isEmpty()) item { EmptyState(Icons.Outlined.LibraryMusic, "Empty folder", "Upload tracks into ${f.name}.", "Upload music") { nav.go(Route.Upload) } }
            itemsIndexed(tracks, key = { _, t -> t.id }) { _, t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, selectMode = selecting, selected = t.id in selected, card = true, onClick = { if (selecting) { if (t.id in selected) selected.remove(t.id) else selected.add(t.id) } else pb.playFrom(tracks, t, f.name) }, onLong = { if (t.id !in selected) selected.add(t.id) }, onMore = { ui.open(Req.TrackMenu(t)) }) }
        }
    }
    if (selecting) SelectionBar(tracks.filter { it.id in selected }, Modifier.align(Alignment.BottomCenter)) { selected.clear() }
    }
}

// ── Artist / album detail ─────────────────────────────────────────────────
@Composable
fun GroupDetailScreen(kind: String, key: String, nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    var ytMenu by remember { mutableStateOf<Track?>(null) }
    ytMenu?.let { YoutubeActionSheet(it) { ytMenu = null } }
    val tracks = (vm.visibleTracks + vm.ytSaved.toList()).filter { (if (kind == "artist") it.artist else it.album) == key }
    Column(Modifier.fillMaxSize()) {
        TopBar(if (kind == "artist") "Artist" else "Album", { nav.back() })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { HeroHeader({ Cover(tracks.firstOrNull(), 160.dp, if (kind == "artist") 80.dp else 20.dp) }, kind.uppercase(), key, "${tracks.size} tracks · ${fmtTotal(tracks.sumOf { it.duration })}") { PlayShuffle(tracks, key) } }
            itemsIndexed(tracks, key = { _, t -> t.id }) { _, t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { pb.playFrom(tracks, t, key) }, onMore = { if (t.youtubeVideoId != null) ytMenu = t else ui.open(Req.TrackMenu(t)) }) }
        }
    }
}

/**
 * When every song of a playlist has played, keep going: more library songs like it (server picks by artist/folder/album)
 * mixed with YouTube's related songs. YouTube is seeded from the song playing, or the playlist's last YouTube song.
 */
internal fun playlistRefill(vm: Vm, playlistId: String, list: List<Track>): suspend (Track) -> List<Track> = { cur ->
    kotlinx.coroutines.coroutineScope {
        val lib = this.async { try { parseTracks(vm.api.playlistNext(playlistId, 8)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        val seed = cur.youtubeVideoId ?: list.lastOrNull { it.youtubeVideoId != null }?.youtubeVideoId ?: vm.ytHistory.firstOrNull()?.youtubeVideoId
        val yt = this.async {
            if (seed == null) emptyList() else try {
                vm.youtubeMusic.related(seed).filterIsInstance<YouTubeMusicResult.Song>().map { it.track }.take(8)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        }
        val a = lib.await(); val b = yt.await()
        buildList { for (i in 0 until maxOf(a.size, b.size)) { a.getOrNull(i)?.let(::add); b.getOrNull(i)?.let(::add) } }
    }
}
