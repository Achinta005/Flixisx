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
import androidx.compose.ui.graphics.SolidColor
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
    data object Upload : Route; data object Search : Route; data object Favourites : Route
    data class YouTubeCollection(val collection: YouTubeMusicResult.Collection) : Route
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
    val playlistsGrid = androidx.compose.foundation.lazy.grid.LazyGridState()
    /** YouTube shelves shared by Home / Search / Library / Playlists; loaded once per account. */
    internal var ytFeed by mutableStateOf<List<YouTubeMusicSection>?>(null)
    internal var ytTaste by mutableStateOf<YtTaste?>(null)
    var ytFeedFor: String? = null
    val ytTrending = trendingQueries.random()
    var ytPlaylists by mutableStateOf<List<YouTubeMusicResult.Collection>?>(null)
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
        Mosaic(p.coverTrackIds, Modifier.fillMaxWidth().aspectRatio(1f), urls = p.coverUrls)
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
    var ytMenu by remember { mutableStateOf<Track?>(null) }
    ytMenu?.let { YoutubeActionSheet(it) { ytMenu = null } }
    var src by rememberSaveable { mutableIntStateOf(0) }   // 0 All · 1 Uploaded · 2 From YouTube
    val saved = vm.ytSaved.toList()
    val uploaded = vm.visibleTracks
    val all = uploaded + saved                              // one catalogue: uploads and saved YouTube songs together
    val shown = when (src) { 1 -> uploaded; 2 -> saved; else -> all }
    val list = remember(shown, sort) {
        shown.let { when (sort) { 1 -> it.sortedBy { t -> t.title.lowercase() }; 2 -> it.sortedByDescending { t -> t.duration }; else -> it.sortedByDescending { t -> t.createdAt } } }
    }
    val feed = rememberYtFeed(nav)
    val tabs = listOf("Songs", "Folders", "Artists", "Albums", "YouTube")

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
            LibraryTabs(tabs, tab) { tab = it; selected.clear() }
            if (tab == 0 && !selecting) SourceFilter(
                listOf("All sources" to all.size, "Uploaded" to uploaded.size, "Saved from YouTube" to saved.size), src,
            ) { src = it }
            when (tab) {
                0 -> if (list.isEmpty()) EmptyState(Icons.Outlined.LibraryMusic, "Nothing here", if (all.isEmpty()) "Upload music, or save songs from YouTube search." else "No songs match this filter.", if (all.isEmpty()) "Upload media" else null) { nav.go(Route.Upload) }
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
                            onLong = if (t.youtubeVideoId != null) null else ({ if (t.id !in selected) selected.add(t.id) }), onMore = { if (t.youtubeVideoId != null) ytMenu = t else ui.open(Req.TrackMenu(t)) })
                    }
                }
                1 -> LazyColumn(Modifier.fillMaxSize(), state = nav.foldersList, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    item { SettingsGroup("Create") { SettingsRow(Icons.Filled.CreateNewFolder, "New folder", "Organise your uploads", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { ui.open(Req.CreateFolder) } } }
                    if (vm.topFolders.isNotEmpty()) item {
                        SettingsGroup("Your folders · ${vm.topFolders.size}") {
                            vm.topFolders.forEach { f ->
                                val subCount = vm.childFolders(f.id).size
                                SettingsRow(Icons.Filled.Folder, f.name, tracksLabel(f.trackCount) + if (subCount > 0) " · $subCount folder${if (subCount == 1) "" else "s"}" else "", tint = folderColor(f.color),
                                    trailing = { IconBtn(Icons.Outlined.Edit, "Edit folder", M.outline, 20.dp) { ui.open(Req.EditFolder(f)) }; IconBtn(Icons.Outlined.DeleteOutline, "Delete folder", M.outline, 20.dp) { ui.open(Req.DeleteFolder(f)) }; Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { nav.go(Route.Folder(f.id)) }
                            }
                        }
                    }
                }
                4 -> LibraryYouTubeTab(nav, saved, feed)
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

/** Library sections as one underlined tab bar (no pills): the active section is marked by a bar under its label. */
@Composable
private fun LibraryTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            tabs.forEachIndexed { i, t ->
                val on = i == selected
                Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onSelect(i) }.padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t, style = Ty.labelLg, color = if (on) M.onSurface else M.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(.5f).height(3.dp).clip(RoundedCornerShape(3.dp)).background(if (on) M.secondary else Color.Transparent))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(M.high))
    }
}

/** One compact "Showing: All sources ▾" control instead of a second row of pills. */
@Composable
private fun SourceFilter(options: List<Pair<String, Int>>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Showing", style = Ty.labelMd, color = M.outline)
        Spacer(Modifier.width(8.dp))
        Box {
            Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(start = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${options[selected].first} · ${options[selected].second}", style = Ty.labelLg, color = M.secondary)
                Icon(Icons.Filled.ArrowDropDown, null, tint = M.secondary)
            }
            DropdownMenu(open, { open = false }, containerColor = M.high) {
                options.forEachIndexed { i, (label, n) ->
                    DropdownMenuItem(text = { Text("$label · $n", color = if (i == selected) M.secondary else M.onSurface) }, onClick = { onSelect(i); open = false })
                }
            }
        }
    }
}

// ── Playlists ─────────────────────────────────────────────────────────────
@Composable
fun PlaylistsScreen(nav: Nav) {
    val vm = LocalVm.current; val ui = LocalUi.current
    val totalTracks = vm.playlists.sumOf { it.trackCount }; val totalDur = vm.playlists.sumOf { it.totalDuration }
    LoadYtPlaylists(nav)
    Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
        ScreenTitle("Playlists", "Your collections")
        LazyVerticalGrid(GridCells.Fixed(2), state = nav.playlistsGrid, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.playlists.isNotEmpty()) item(span = { GridItemSpan(2) }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(vertical = 16.dp, horizontal = 8.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        StatCell("${vm.playlists.size}", if (vm.playlists.size == 1) "Playlist" else "Playlists", Modifier.weight(1f)); StatCell("$totalTracks", if (totalTracks == 1) "Song" else "Songs", Modifier.weight(1f)); StatCell(if (totalDur > 0) fmtTotal(totalDur) else "—", "Total", Modifier.weight(1f))
                    }
                }
            }
            item(span = { GridItemSpan(2) }) {
                val favCount = vm.favSongs.size + vm.favPlaylistIds.size + vm.favChannels.size
                SettingsGroup("Create & Favourites") {
                    SettingsRow(Icons.Filled.Add, "New playlist", "Group your favourite songs", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { ui.open(Req.CreatePlaylist()) }
                    SettingsRow(Icons.Filled.Favorite, "Favourites", if (favCount == 0) "Songs, playlists & YouTube channels" else "$favCount saved", tint = Color(0xFFFF4081), trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { nav.go(Route.Favourites) }
                }
            }
            if (vm.playlists.isEmpty()) item(span = { GridItemSpan(2) }) { EmptyState(Icons.Outlined.QueueMusic, "No playlists yet", "Create one above and mix songs from your library and YouTube.") }
            else {
                item(span = { GridItemSpan(2) }) { Text("YOUR PLAYLISTS", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
                items(vm.playlists, key = { it.id }) { p -> PlaylistCard(p, Modifier.fillMaxWidth().background(M.container, RoundedCornerShape(18.dp)).padding(8.dp)) { nav.go(Route.Playlist(p.id)) } }
            }
            // YouTube lives alongside: liked songs and suggested playlists.
            item(span = { GridItemSpan(2) }) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val liked = nav.ytTaste?.liked.orEmpty()
                if (liked.isNotEmpty()) SettingsGroup("From YouTube") {
                    SettingsRow(Icons.Filled.Favorite, "Liked on YouTube", "${liked.size} songs · tap to play", tint = Color(0xFFFF0033), trailing = { Icon(Icons.Filled.PlayArrow, null, tint = M.outline) }) { vm.playback.play(liked, 0, "Liked on YouTube") }
                }
                val found = nav.ytPlaylists.orEmpty()
                if (found.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SUGGESTED FROM YOUTUBE", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
                    LazyRow(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container), contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(found, key = { it.key }) { c -> CollectionCard(c) { nav.go(Route.YouTubeCollection(c)) } }
                    }
                }
            } }
        }
    }
}

// ── Settings ──────────────────────────────────────────────────────────────
/** Small-caps section label + a rounded card holding the rows. */
@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = Ty.labelLg, color = M.onVariant, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(M.container).border(1.dp, M.outlineVariant.copy(alpha = .65f), RoundedCornerShape(20.dp)).padding(vertical = 6.dp), content = content)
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

/** One settings page for the whole app: search/filter + Account, Drive, Library, Offline, Updates & About. */
@Composable
fun SettingsScreen(onUpload: () -> Unit) {
    val vm = LocalVm.current
    val songs = vm.visibleTracks
    val usedBytes = remember(songs) { songs.sumOf { it.size } }
    var clearCache by remember { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0 All, 1 Accounts, 2 Drive, 3 Library, 4 Offline, 5 About
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (clearCache) Confirm("Clear thumbnail cache?", "Artwork will be downloaded again when needed.", "Clear", {
        coil.Coil.imageLoader(ctx).run { memoryCache?.clear(); diskCache?.clear() }; vm.say("Thumbnail cache cleared", "success")
    }) { clearCache = false }

    val needle = q.trim().lowercase()
    fun showSection(idx: Int, vararg keywords: String): Boolean {
        if (filterTab != 0 && filterTab != idx) return false
        if (needle.isEmpty()) return true
        return keywords.any { it.contains(needle) }
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Settings", style = Ty.headlineLg, color = M.onSurface)
                val statusColor = if (vm.offline) M.error else Color(0xFF22C55E)
                Row(
                    Modifier.clip(CircleShape).background(statusColor.copy(alpha = .14f)).border(1.dp, statusColor.copy(alpha = .35f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
                    Text(if (vm.offline) "Offline" else "Connected", style = Ty.labelSm, color = statusColor)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).background(M.container).border(1.dp, M.outlineVariant.copy(alpha = .65f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = q,
                        onValueChange = { q = it },
                        singleLine = true,
                        textStyle = Ty.bodyMd.copy(color = M.onSurface),
                        cursorBrush = SolidColor(M.secondary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner -> if (q.isEmpty()) Text("Search settings, accounts, storage…", style = Ty.bodyMd, color = M.outline, maxLines = 1); inner() },
                    )
                    if (q.isNotEmpty()) Icon(Icons.Filled.Close, "Clear", tint = M.outline, modifier = Modifier.size(18.dp).clickable { q = "" })
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tabs = listOf("All", "Accounts", "Drive", "Library", "Offline", "About")
                    items(tabs.size) { i -> Chip(tabs[i], filterTab == i) { filterTab = i } }
                }
            }
        }
        if (showSection(1, "account", "sign out", "youtube", "connect", "email", "profile")) {
            item { AccountGroup(vm) }
        }
        if (showSection(2, "drive", "google", "storage", "upload", "permission", "folder", "sync", "video")) {
            item { DriveAccountsGroup(vm) }
        }
        if (showSection(3, "library", "media", "songs", "playlists", "videos", "upload", "refresh", "cache", "thumbnail")) {
            item {
                SettingsGroup("Library & Media") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatCell("${songs.size}", "Songs", Modifier.weight(1f))
                        Box(Modifier.width(1.dp).height(26.dp).background(M.outlineVariant.copy(alpha = .6f)))
                        StatCell("${vm.playlists.size}", "Playlists", Modifier.weight(1f))
                        Box(Modifier.width(1.dp).height(26.dp).background(M.outlineVariant.copy(alpha = .6f)))
                        StatCell("${vm.visibleVideos.size}", "Videos", Modifier.weight(1f))
                        Box(Modifier.width(1.dp).height(26.dp).background(M.outlineVariant.copy(alpha = .6f)))
                        StatCell(fmtSize(usedBytes), "Size", Modifier.weight(1f))
                    }
                    HorizontalDivider(color = M.outlineVariant.copy(alpha = .5f), modifier = Modifier.padding(horizontal = 14.dp))
                    SettingsRow(Icons.Outlined.CloudUpload, "Upload media", "Music or videos from your phone", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }, onClick = onUpload)
                    SettingsRow(Icons.Outlined.Sync, "Refresh library", "Fetch the latest songs, videos and playlists", tint = M.secondary,
                        trailing = { if (vm.loading) CircularProgressIndicator(Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp) else Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.refresh() }
                    SettingsRow(Icons.Outlined.Image, "Clear thumbnail cache", "Free space used by artwork", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { clearCache = true }
                }
            }
        }
        if (showSection(4, "offline", "download", "wifi", "wi-fi", "cache", "storage", "selective", "full")) {
            item { OfflineSettingsCard() }
        }
        if (showSection(5, "update", "version", "about", "server", "flix", "check")) {
            item { UpdateSettingsGroup() }
            item {
                SettingsGroup("About") {
                    SettingsRow(
                        if (vm.offline) Icons.Outlined.CloudOff else Icons.Outlined.CloudDone, if (vm.offline) "Can't reach server" else "Server connected",
                        if (vm.offline) "Showing your last synced library" else vm.serverUrl.removePrefix("https://"), tint = if (vm.offline) M.error else Color(0xFF22C55E),
                    )
                    HorizontalDivider(color = M.outlineVariant.copy(alpha = .5f), modifier = Modifier.padding(horizontal = 14.dp))
                    SettingsRow(Icons.Outlined.Info, "Flix ${BuildConfig.VERSION_NAME}", "Your personal cloud media player", tint = M.primary)
                }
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

@Composable
fun FavouritesScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    var tab by rememberSaveable { mutableIntStateOf(0) } // 0 All, 1 Songs, 2 Playlists, 3 Channels
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    val more: (Track) -> Unit = { if (it.youtubeVideoId != null) menuFor = it else ui.open(Req.TrackMenu(it)) }
    val favPlaylists = remember(vm.playlists, vm.favPlaylistIds.size) { vm.playlists.filter { vm.isFavPlaylist(it.id) } }
    val total = vm.favSongs.size + favPlaylists.size + vm.favChannels.size

    Column(Modifier.fillMaxSize()) {
        TopBar("Favourites", { nav.back() })
        if (total > 0) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Chip("All ($total)", tab == 0) { tab = 0 } }
                item { Chip("Songs (${vm.favSongs.size})", tab == 1) { tab = 1 } }
                item { Chip("Playlists (${favPlaylists.size})", tab == 2) { tab = 2 } }
                item { Chip("Channels (${vm.favChannels.size})", tab == 3) { tab = 3 } }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottomPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (total == 0) {
                item { EmptyState(Icons.Outlined.FavoriteBorder, "No favourites yet", "Tap the heart icon on any song, playlist, or YouTube channel to save it here.") }
            } else {
                if ((tab == 0 || tab == 1) && vm.favSongs.isNotEmpty()) {
                    item { Text("FAVOURITE SONGS", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
                    items(vm.favSongs, key = { "fs-" + it.id }) { t ->
                        TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = {
                            if (t.youtubeVideoId != null) pb.playRadio(vm.youtubeMusic, t) else pb.playFrom(vm.favSongs, t, "Favourites")
                        }, onMore = { more(t) })
                    }
                }
                if ((tab == 0 || tab == 2) && favPlaylists.isNotEmpty()) {
                    item { Text("FAVOURITE PLAYLISTS", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) }
                    items(favPlaylists, key = { "fp-" + it.id }) { p ->
                        SettingsRow(Icons.Outlined.QueueMusic, p.name, tracksLabel(p.trackCount), tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) {
                            nav.go(Route.Playlist(p.id))
                        }
                    }
                }
                if ((tab == 0 || tab == 3) && vm.favChannels.isNotEmpty()) {
                    item { Text("FAVOURITE CHANNELS", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) }
                    items(vm.favChannels, key = { "fc-" + it.url }) { c ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(M.container).clickable { nav.go(Route.YouTubeCollection(c)) }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(48.dp).clip(CircleShape).background(M.high), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Person, null, tint = M.outline, modifier = Modifier.size(24.dp))
                                if (c.artwork != null) coil.compose.AsyncImage(c.artwork, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("YouTube Channel", style = Ty.labelMd, color = M.onVariant)
                            }
                            IconBtn(Icons.Filled.Favorite, "Unfavourite channel", tint = Color(0xFFFF4081)) { vm.toggleFavChannel(c) }
                        }
                    }
                }
                if ((tab == 1 && vm.favSongs.isEmpty()) || (tab == 2 && favPlaylists.isEmpty()) || (tab == 3 && vm.favChannels.isEmpty())) {
                    item { EmptyState(Icons.Outlined.FavoriteBorder, "Nothing here yet", "Favourite items of this type will appear here.") }
                }
            }
        }
    }
}
