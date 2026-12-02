@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.muxics.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.focusRequester
import java.time.LocalTime

sealed interface Route {
    data object Home : Route; data object Library : Route; data object Playlists : Route; data object Settings : Route
    data object Upload : Route; data object Search : Route
    data class Playlist(val id: String) : Route; data class Folder(val id: String) : Route
    /** kind = "artist" | "album" */
    data class Group(val kind: String, val key: String) : Route
}

class Nav {
    val stack = mutableStateListOf<Route>(Route.Home)
    val top: Route get() = stack.last()
    /** Direction of the last navigation, used to pick the page transition. */
    var forward = true; private set
    fun go(r: Route) { if (top != r) { forward = true; stack.add(r) } }
    /** Library screen state lives here so it survives opening a folder/playlist and coming back. */
    var libTab by mutableIntStateOf(0)
    var libSort by mutableIntStateOf(0)
    val songsList = androidx.compose.foundation.lazy.LazyListState()
    val foldersList = androidx.compose.foundation.lazy.LazyListState()
    val groupsList = androidx.compose.foundation.lazy.LazyListState()
    /** Back from a main tab returns to Home first; false = nothing left to go back to (exit the app). */
    fun canGoBack() = stack.size > 1 || top != Route.Home
    fun tab(r: Route) { forward = true; stack.clear(); stack.add(r) }
    fun back(): Boolean {
        if (stack.size > 1) { forward = false; stack.removeAt(stack.lastIndex); return true }
        if (top != Route.Home) { forward = false; stack.clear(); stack.add(Route.Home); return true }
        return false
    }
}

private val bottomPad = 190.dp

/** Play `list` starting at `t`, and label the queue source. */
fun Playback.playFrom(list: List<Track>, t: Track, label: String) = play(list, list.indexOfFirst { it.id == t.id }.coerceAtLeast(0), label)

// ── Home ──────────────────────────────────────────────────────────────────
@Composable
fun HomeScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback
    val tracks = vm.visibleTracks
    // Only the 10 newest uploads, newest first (not the whole library).
    val recentTracks = remember(tracks) { tracks.sortedByDescending { it.createdAt }.take(10) }
    val playedTracks = remember(vm.played, tracks) { vm.played.mapNotNull { id -> tracks.firstOrNull { it.id == id } }.take(10) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 64.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = bottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (vm.loaded && tracks.isEmpty()) item { EmptyState(Icons.Outlined.LibraryMusic, "No media yet", "Upload your first songs to start building your library.", "Upload media") { nav.go(Route.Upload) } }
        if (playedTracks.isNotEmpty()) {
            item { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader("Recently played") } }
            item {
                LazyRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container), contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(playedTracks, key = { "p" + it.id }) { t ->
                        val now = pb.current?.id == t.id
                        Column(Modifier.width(144.dp).clip(RoundedCornerShape(12.dp)).clickable { pb.playFrom(playedTracks, t, "Recently played") }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box { Cover(t, modifier = Modifier.fillMaxWidth().aspectRatio(1f), radius = 10.dp)
                                if (now && pb.isPlaying) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(M.surface.copy(alpha = .75f)).padding(6.dp)) { Equalizer() } }
                            Column { Text(t.title, style = Ty.title, color = if (now) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.artist, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
        if (tracks.isNotEmpty()) {
            item { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader("Recently added", "See all") { nav.tab(Route.Library) } } }
            item {
                LazyRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container), contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(recentTracks, key = { it.id }) { t ->
                        val now = pb.current?.id == t.id
                        Column(Modifier.width(144.dp).clip(RoundedCornerShape(12.dp)).clickable { pb.playFrom(recentTracks, t, "Recently added") }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box { Cover(t, modifier = Modifier.fillMaxWidth().aspectRatio(1f), radius = 10.dp)
                                if (now && pb.isPlaying) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(M.surface.copy(alpha = .75f)).padding(6.dp)) { Equalizer() } }
                            Column { Text(t.title, style = Ty.title, color = if (now) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(t.artist, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
        if (vm.playlists.isNotEmpty()) {
            item { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader("Your playlists", "See all") { nav.tab(Route.Playlists) } } }
            item {
                LazyRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container), contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(vm.playlists, key = { it.id }) { p -> PlaylistCard(p, Modifier.width(144.dp)) { nav.go(Route.Playlist(p.id)) } }
                }
            }
        }
        if (vm.folders.isNotEmpty()) {
            item { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader("Folders", "See all") { nav.tab(Route.Library) } } }
            items(vm.folders.chunked(2), key = { row -> "f" + row.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { f -> FolderTile(f, Modifier.weight(1f)) { nav.go(Route.Folder(f.id)) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** Compact 56dp tile: square art on the left, name on the right. */
@Composable
private fun QuickTile(name: String, modifier: Modifier, cover: @Composable () -> Unit, onClick: () -> Unit) {
    Row(modifier.height(56.dp).clip(RoundedCornerShape(8.dp)).background(M.high).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp)) { cover() }
        Text(name, style = Ty.labelLg, color = M.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
    }
}

@Composable
fun PlaylistCard(p: Playlist, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Mosaic(p.coverTrackIds, Modifier.fillMaxWidth().aspectRatio(1f))
        Column(Modifier.padding(horizontal = 2.dp)) {
            Text(p.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${tracksLabel(p.trackCount)}${if (p.totalDuration > 0) " · ${fmtTotal(p.totalDuration)}" else ""}", style = Ty.labelMd, color = M.outline)
        }
    }
}

private fun folderColor(hex: String): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(M.primaryContainer)

@Composable
fun FolderTile(f: Folder, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = folderColor(f.color)
    Column(modifier.height(92.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(c.copy(alpha = .85f), c.copy(alpha = .35f)))).clickable(onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Icon(Icons.Filled.Headphones, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Column { Text(f.name, style = Ty.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(tracksLabel(f.trackCount), style = Ty.labelSm, color = Color.White.copy(alpha = .8f)) }
    }
}

// ── Library ───────────────────────────────────────────────────────────────
@Composable
fun LibraryScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    var tab by nav::libTab
    var sort by nav::libSort
    var sortMenu by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val selecting = selected.isNotEmpty()
    val all = vm.visibleTracks
    val list = remember(all, sort) {
        all.let { when (sort) { 1 -> it.sortedBy { t -> t.title.lowercase() }; 2 -> it.sortedByDescending { t -> t.duration }; else -> it.sortedByDescending { t -> t.createdAt } } }
    }
    val tabs = listOf("Songs", "Folders", "Artists", "Albums")

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
            if (selecting) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.Close, "Cancel") { selected.clear() }
                    Text("${selected.size} selected", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
                    TextButton(onClick = { selected.clear(); selected.addAll(list.map { it.id }) }) { Text("Select all", color = M.secondary, style = Ty.labelLg) }
                }
            } else ScreenTitle("Your Library", "Everything you've uploaded") {
                IconBtn(Icons.Outlined.Search, "Search") { nav.tab(Route.Search) }
                IconBtn(Icons.Outlined.CloudUpload, "Upload") { nav.go(Route.Upload) }
                Box { IconBtn(Icons.Outlined.SwapVert, "Sort") { sortMenu = true }
                    DropdownMenu(sortMenu, { sortMenu = false }, containerColor = M.high) {
                        listOf("Recently added", "A–Z", "Duration").forEachIndexed { i, s -> DropdownMenuItem(text = { Text(s, color = if (i == sort) M.secondary else M.onSurface) }, onClick = { sort = i; sortMenu = false }) } } }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs.size) { i -> Chip(tabs[i], tab == i) { tab = i; selected.clear() } }
            }
            when (tab) {
                0 -> if (list.isEmpty()) EmptyState(Icons.Outlined.LibraryMusic, "Nothing here", if (all.isEmpty()) "Upload some media to get started." else "No songs match this filter.", if (all.isEmpty()) "Upload media" else null) { nav.go(Route.Upload) }
                else LazyColumn(Modifier.fillMaxSize(), state = nav.songsList, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!selecting) item(key = "hero") {
                        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth()) {
                                StatCell("${list.size}", if (list.size == 1) "Song" else "Songs", Modifier.weight(1f)); StatCell("${all.map { it.artist }.distinct().size}", "Artists", Modifier.weight(1f))
                                StatCell("${all.map { it.album }.distinct().size}", "Albums", Modifier.weight(1f)); StatCell(fmtTotal(all.sumOf { it.duration }), "Total", Modifier.weight(1f))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                GradientButton("Play", Icons.Filled.PlayArrow, Modifier.weight(1f), compact = true) { pb.play(list, 0, "Library") }
                                SoftButton("Shuffle", Icons.Filled.Shuffle, Modifier.weight(1f), compact = true) { pb.play(list.shuffled(), 0, "Library") }
                            }
                        }
                    }
                    items(list, key = { it.id }) { t ->
                        TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, selectMode = selecting, selected = t.id in selected, card = true,
                            onClick = { if (selecting) { if (t.id in selected) selected.remove(t.id) else selected.add(t.id) } else pb.playFrom(list, t, "Library") },
                            onLong = { if (t.id !in selected) selected.add(t.id) }, onMore = { ui.open(Req.TrackMenu(t)) })
                    }
                }
                1 -> LazyColumn(Modifier.fillMaxSize(), state = nav.foldersList, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    item { SettingsGroup("Create") { SettingsRow(Icons.Filled.CreateNewFolder, "New folder", "Organise your uploads", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { ui.open(Req.CreateFolder) } } }
                    if (vm.folders.isNotEmpty()) item {
                        SettingsGroup("Your folders · ${vm.folders.size}") {
                            vm.folders.forEach { f ->
                                SettingsRow(Icons.Filled.Folder, f.name, tracksLabel(f.trackCount), tint = folderColor(f.color),
                                    trailing = { IconBtn(Icons.Outlined.Edit, "Rename folder", M.outline, 20.dp) { ui.open(Req.RenameFolder(f)) }; IconBtn(Icons.Outlined.DeleteOutline, "Delete folder", M.outline, 20.dp) { ui.open(Req.DeleteFolder(f)) }; Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { nav.go(Route.Folder(f.id)) }
                            }
                        }
                    }
                }
                else -> {
                    val key: (Track) -> String = if (tab == 2) { t -> t.artist } else { t -> t.album }
                    val groups = remember(all, tab) { all.groupBy(key).toList().sortedBy { it.first.lowercase() } }
                    LazyColumn(Modifier.fillMaxSize(), state = nav.groupsList, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(groups, key = { it.first }) { (name, ts) ->
                            Row(Modifier.fillMaxWidth().height(68.dp).clip(RoundedCornerShape(16.dp)).background(M.container).clickable { nav.go(Route.Group(if (tab == 2) "artist" else "album", name)) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(ts.first(), 52.dp, if (tab == 2) 26.dp else 10.dp); Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) { Text(name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(tracksLabel(ts.size), style = Ty.labelMd, color = M.outline) }
                                Icon(Icons.Filled.ChevronRight, null, tint = M.outline)
                            }
                        }
                    }
                }
            }
        }
        if (selecting) SelectionBar(all.filter { it.id in selected }, Modifier.align(Alignment.BottomCenter)) { selected.clear() }
    }
}

// ── Playlists ─────────────────────────────────────────────────────────────
@Composable
fun PlaylistsScreen(nav: Nav) {
    val vm = LocalVm.current; val ui = LocalUi.current
    val totalTracks = vm.playlists.sumOf { it.trackCount }; val totalDur = vm.playlists.sumOf { it.totalDuration }
    Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
        ScreenTitle("Playlists", "Your collections")
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.playlists.isNotEmpty()) item(span = { GridItemSpan(2) }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(vertical = 16.dp, horizontal = 8.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        StatCell("${vm.playlists.size}", if (vm.playlists.size == 1) "Playlist" else "Playlists", Modifier.weight(1f)); StatCell("$totalTracks", if (totalTracks == 1) "Song" else "Songs", Modifier.weight(1f)); StatCell(if (totalDur > 0) fmtTotal(totalDur) else "—", "Total", Modifier.weight(1f))
                    }
                }
            }
            item(span = { GridItemSpan(2) }) {
                SettingsGroup("Create") { SettingsRow(Icons.Filled.Add, "New playlist", "Group your favourite songs", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { ui.open(Req.CreatePlaylist()) } }
            }
            if (vm.playlists.isEmpty()) item(span = { GridItemSpan(2) }) { EmptyState(Icons.Outlined.QueueMusic, "No playlists yet", "Create one above and add songs from your library.") }
            else {
                item(span = { GridItemSpan(2) }) { Text("YOUR PLAYLISTS", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
                items(vm.playlists, key = { it.id }) { p -> PlaylistCard(p, Modifier.fillMaxWidth().background(M.container, RoundedCornerShape(18.dp)).padding(8.dp)) { nav.go(Route.Playlist(p.id)) } }
            }
        }
    }
}

// ── Search ────────────────────────────────────────────────────────────────
@Composable
fun SearchScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    var q by rememberSaveable { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val isTab = nav.stack.size <= 1
    LaunchedEffect(Unit) { if (!isTab) focus.requestFocus() }
    val base = vm.visibleTracks
    val needle = q.trim().lowercase()
    val hits = if (needle.isEmpty()) emptyList() else base.filter { it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle) }
    val artists = hits.groupBy { it.artist }.toList(); val albums = hits.groupBy { it.album }.toList()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(top = headerContentTop()).padding(horizontal = 4.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!isTab) IconBtn(Icons.Filled.ArrowBack, "Back") { nav.back() } else Spacer(Modifier.width(16.dp))
            Row(Modifier.weight(1f).height(48.dp).padding(end = 16.dp).clip(RoundedCornerShape(16.dp)).background(M.container).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                androidx.compose.foundation.text.BasicTextField(q, { q = it }, singleLine = true, textStyle = Ty.bodyLg.copy(color = M.onSurface), cursorBrush = androidx.compose.ui.graphics.SolidColor(M.secondary), modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { inner -> if (q.isEmpty()) Text("Songs, artists, albums", style = Ty.bodyLg, color = M.outline); inner() })
                if (q.isNotEmpty()) Icon(Icons.Filled.Close, "Clear", tint = M.outline, modifier = Modifier.size(20.dp).clickable { q = "" })
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (needle.isEmpty()) {
                if (vm.recent.isNotEmpty()) item(key = "recent") {
                    SettingsGroup("Recent searches") {
                        vm.recent.forEach { r -> SettingsRow(Icons.Outlined.History, r, tint = M.secondary, trailing = { Icon(Icons.Filled.NorthWest, null, tint = M.outline, modifier = Modifier.size(18.dp)) }) { q = r } }
                        SettingsRow(Icons.Outlined.DeleteOutline, "Clear history", tint = M.error) { vm.clearRecent() }
                    }
                }
                item(key = "browse") {
                    Column(Modifier.padding(top = 16.dp)) {
                        SettingsGroup("Browse artists") {
                            base.groupBy { it.artist }.toList().sortedBy { it.first.lowercase() }.take(12).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), true) { nav.go(Route.Group("artist", n)) } }
                        }
                    }
                }
            } else if (hits.isEmpty()) item { EmptyState(Icons.Outlined.SearchOff, "No matches for \"$q\"", "Check the spelling, try an artist or album name, or upload new media.", "Upload media") { nav.go(Route.Upload) } }
            else {
                item { Text("SONGS · ${hits.size}", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)) }
                items(hits.take(30), key = { it.id }) { t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { vm.remember(q); pb.playFrom(hits, t, "Search") }, onMore = { ui.open(Req.TrackMenu(t)) }) }
                if (artists.isNotEmpty()) item(key = "artists") {
                    Column(Modifier.padding(top = 16.dp)) { SettingsGroup("Artists") { artists.take(6).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), true) { vm.remember(q); nav.go(Route.Group("artist", n)) } } } }
                }
                if (albums.isNotEmpty()) item(key = "albums") {
                    Column(Modifier.padding(top = 16.dp)) { SettingsGroup("Albums") { albums.take(6).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), false) { vm.remember(q); nav.go(Route.Group("album", n)) } } } }
                }
            }
        }
    }
}

/** Settings-style row with album art instead of an icon tile. */
@Composable
fun CoverRow(t: Track?, title: String, sub: String, round: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(t, 44.dp, if (round) 22.dp else 10.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(sub, style = Ty.labelMd, color = M.onVariant) }
        Icon(Icons.Filled.ChevronRight, null, tint = M.outline)
    }
}

// ── Settings ──────────────────────────────────────────────────────────────
/** Small-caps section label + a rounded card holding the rows. */
@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title.uppercase(), style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(vertical = 6.dp), content = content)
    }
}

@Composable
fun SettingsRow(icon: ImageVector, title: String, sub: String? = null, tint: Color = M.primary, trailing: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = .14f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ty.title, color = M.onSurface)
            if (sub != null) Text(sub, style = Ty.labelMd, color = M.onVariant)
        }
        trailing?.invoke()
    }
}

@Composable
fun StatCell(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = Ty.title, color = M.onSurface, maxLines = 1, softWrap = false)
        Text(label, style = Ty.labelSm, color = M.onVariant, maxLines = 1, softWrap = false)
    }
}

/** One settings page for the whole app: profile, then Music settings, then Movies settings. */
@Composable
fun SettingsScreen(onUpload: () -> Unit) {
    val vm = LocalVm.current
    val songs = vm.visibleTracks
    val usedBytes = remember(songs) { songs.sumOf { it.size } }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.setAvatar(uri) }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item { Text("Settings", style = Ty.headlineLg, color = M.onSurface, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
        // Profile
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.clickable { pick.launch("image/*") }) {
                    ProfileAvatar(96.dp)
                    Box(Modifier.align(Alignment.BottomEnd).size(32.dp).clip(CircleShape).background(M.secondaryContainer).border(3.dp, M.container, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PhotoCamera, "Change photo", tint = Color(0xFF00363E), modifier = Modifier.size(16.dp))
                    }
                }
                Text(vm.userEmail ?: "Signed in", style = Ty.title, color = M.onSurface)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SoftButton("Change photo", Icons.Outlined.PhotoCamera) { pick.launch("image/*") }
                    if (vm.avatarV > 0) SoftButton("Remove", Icons.Outlined.DeleteOutline, danger = true) { vm.removeAvatar() }
                }
            }
        }
        // One server for both halves of the app: its status comes first.
        item {
            SettingsGroup("Server") {
                SettingsRow(
                    if (vm.offline) Icons.Outlined.CloudOff else Icons.Outlined.CloudDone, if (vm.offline) "Can't reach server" else "Connected",
                    if (vm.offline) "Showing your last synced library" else vm.serverUrl.removePrefix("https://"), tint = if (vm.offline) M.error else M.success,
                )
            }
        }
        item {
            SettingsGroup("Account") {
                SettingsRow(Icons.Outlined.Info, "Private library", "Your Music and Movies are visible only to this account", tint = M.primary)
                SettingsRow(Icons.Outlined.CloudOff, "Sign out", "Sign in again to see your library", tint = M.error,
                    trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.logout() }
            }
        }
        // ── Music ──
        item { SectionLabel("Music", Icons.Filled.MusicNote) }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(vertical = 20.dp, horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Your music library", style = Ty.labelMd, color = M.onVariant)
                    Text(fmtSize(usedBytes), style = Ty.headlineLg.copy(fontSize = 34.sp, lineHeight = 40.sp), color = M.onSurface)
                }
                Row(Modifier.fillMaxWidth()) {
                    StatCell("${songs.size}", if (songs.size == 1) "Song" else "Songs", Modifier.weight(1f)); StatCell("${vm.playlists.size}", if (vm.playlists.size == 1) "Playlist" else "Playlists", Modifier.weight(1f)); StatCell("${vm.folders.size}", "Folders", Modifier.weight(1f))
                }
            }
        }
        item { OfflineSettingsCard() }
        item {
            SettingsGroup("Library") {
                SettingsRow(Icons.Outlined.Sync, "Sync now", "Fetch the latest songs and playlists", tint = M.secondary,
                    trailing = { if (vm.loading) CircularProgressIndicator(Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp) else Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.refresh() }
                SettingsRow(Icons.Outlined.CloudUpload, "Upload media", "Add music from your phone", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }, onClick = onUpload)
            }
        }
        // ── Movies ──
        item { SectionLabel("Movies", Icons.Filled.Movie) }
        item { VideoDriveSettings() }
        item { UpdateSettingsGroup() }
        item {
            SettingsGroup("About") {
                SettingsRow(Icons.Outlined.Info, "Flix", "Version ${BuildConfig.VERSION_NAME}", tint = M.primary)
                SettingsRow(Icons.Outlined.GraphicEq, "Your personal cloud media player", "Stream music and movies from your own server, anywhere", tint = M.primary)
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String, icon: ImageVector) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(M.gradientDiag), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(10.dp)); Text(title, style = Ty.headlineMd, color = M.onSurface)
        Spacer(Modifier.width(12.dp)); Box(Modifier.weight(1f).height(1.dp).background(M.outlineVariant.copy(alpha = .5f)))
    }
}

/** Bottom action bar while songs are multi-selected: playlist, move/copy to another folder, delete. */
@Composable
fun SelectionBar(picked: List<Track>, modifier: Modifier = Modifier, clear: () -> Unit) {
    val ui = LocalUi.current
    Row(
        modifier.padding(bottom = 96.dp).padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(M.highest).border(1.dp, M.outlineVariant, RoundedCornerShape(24.dp)).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        GradientButton("Playlist", Icons.Outlined.PlaylistAdd, Modifier.weight(1f), compact = true) { ui.open(Req.AddToPlaylist(picked) { clear() }) }
        SoftButton("Move / Copy", Icons.Outlined.DriveFileMove, Modifier.weight(1.2f), compact = true) { ui.open(Req.MoveCopyTracks(picked) { clear() }) }
        SoftButton("${picked.size}", Icons.Outlined.DeleteOutline, danger = true, compact = true) { ui.open(Req.DeleteTracks(picked) { clear() }) }
    }
}
