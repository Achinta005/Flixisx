@file:OptIn(ExperimentalFoundationApi::class)

package com.muxics.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import java.time.LocalTime

// The music side of the app is ONE catalogue: songs you uploaded and songs from YouTube share the same
// cards, rows, rails, search, library and playlists. A small red mark is the only thing that tells them apart.

private val ytRed = Color(0xFFFF0033)

/** Tiny red "play" tile that marks a YouTube song or collection wherever it appears. */
@Composable
fun YtMark(modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Box(modifier.size(size).clip(RoundedCornerShape(size / 4)).background(ytRed), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.PlayArrow, "YouTube", tint = Color.White, modifier = Modifier.size(size * .8f))
    }
}

internal fun ytKind(type: YouTubeMusicFilter) = when (type) {
    YouTubeMusicFilter.ARTISTS -> "Artist"; YouTubeMusicFilter.CHANNELS -> "Channel"; YouTubeMusicFilter.ALBUMS -> "Album"; else -> "Playlist"
}

/** Loads (once per session / account) the YouTube shelves that feed Home, Search and Library. Null until the first load lands. */
@Composable
internal fun rememberYtFeed(nav: Nav): List<YouTubeMusicSection>? {
    val vm = LocalVm.current
    LaunchedEffect(vm.ytAccount, vm.ytFeedEpoch) {
        if (nav.ytFeed != null && nav.ytFeedFor == vm.ytAccount && vm.ytFeedEpoch == 0) return@LaunchedEffect
        val taste = try {
            parseUnifiedTaste(vm.api.unifiedTaste(refresh = vm.ytFeedEpoch > 0))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (vm.ytAccount == null) null else try {
                parseYtTaste(vm.api.ytTaste(refresh = vm.ytFeedEpoch > 0))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        try {
            val feed = homeSections(vm.youtubeMusic, vm.recentMix, nav.ytTrending, taste, vm.visibleTracks, vm.favSongs.toList())
            if (feed.isNotEmpty()) { nav.ytFeed = feed; nav.ytTaste = taste; nav.ytFeedFor = vm.ytAccount }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }
    return nav.ytFeed
}

/** Square song card used in every horizontal shelf. Long-press (or the menu) opens the song's actions. */
@Composable
fun MediaCard(t: Track, now: Boolean, playing: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    Column(Modifier.width(144.dp).clip(RoundedCornerShape(12.dp)).combinedClickable(onClick = onClick, onLongClick = onMore), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            Cover(t, modifier = Modifier.fillMaxWidth().aspectRatio(1f), radius = 10.dp)
            if (t.youtubeVideoId != null) YtMark(Modifier.align(Alignment.TopStart).padding(6.dp))
            if (now && playing) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(M.surface.copy(alpha = .75f)).padding(6.dp)) { Equalizer() }
        }
        Column {
            Text(t.title, style = Ty.title, color = if (now) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.artist, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Card for a YouTube artist / channel / album / playlist; same footprint as [MediaCard]. */
@Composable
fun CollectionCard(c: YouTubeMusicResult.Collection, onClick: () -> Unit) {
    val round = c.type == YouTubeMusicFilter.ARTISTS || c.type == YouTubeMusicFilter.CHANNELS
    val fallback = when (c.type) {
        YouTubeMusicFilter.ARTISTS, YouTubeMusicFilter.CHANNELS -> Icons.Outlined.Person
        YouTubeMusicFilter.ALBUMS -> Icons.Outlined.Album
        else -> Icons.AutoMirrored.Outlined.PlaylistPlay
    }
    Column(Modifier.width(144.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(if (round) CircleShape else RoundedCornerShape(10.dp)).background(M.high), contentAlignment = Alignment.Center) {
                Icon(fallback, null, tint = M.outline, modifier = Modifier.size(40.dp))
                if (c.artwork != null) AsyncImage(c.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            YtMark(Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Column {
            Text(c.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ytKind(c.type), style = Ty.labelMd, color = M.onVariant, maxLines = 1)
        }
    }
}

/** A titled shelf: header + a rounded card holding a horizontal row. */
internal fun LazyListScope.rail(key: String, title: String, action: String? = null, onAction: () -> Unit = {}, row: LazyListScope.() -> Unit) {
    item(key = "h-$key") { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader(title, action, onAction) } }
    item(key = "r-$key") {
        LazyRow(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(M.container), contentPadding = PaddingValues(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), content = row)
    }
}

/** Shelf of mixed songs; YouTube-only shelves continue as a radio, anything with your own songs plays in order. */
internal fun LazyListScope.songRail(key: String, title: String, list: List<Track>, vm: Vm, more: (Track) -> Unit, action: String? = null, onAction: () -> Unit = {}) {
    if (list.isEmpty()) return
    val pb = vm.playback
    rail(key, title, action, onAction) {
        items(list, key = { key + it.id }) { t ->
            MediaCard(t, pb.current?.id == t.id, pb.isPlaying, { more(t) }) {
                if (t.youtubeVideoId != null && list.all { it.youtubeVideoId != null }) pb.playRadio(vm.youtubeMusic, t) else pb.playFrom(list, t, title)
            }
        }
    }
}

/** The YouTube-powered shelves (suggestions, liked songs, channels, trending) as horizontal rails. */
internal fun LazyListScope.feedRails(sections: List<YouTubeMusicSection>, vm: Vm, nav: Nav, more: (Track) -> Unit) {
    val pb = vm.playback
    sections.filter { it.results.isNotEmpty() }.forEach { s ->
        rail("yt-" + s.title, s.title, if (s.collection != null) "See all" else null, { s.collection?.let { nav.go(Route.YouTubeCollection(it)) } }) {
            items(s.results, key = { s.title + "|" + it.key }) { r ->
                when (r) {
                    is YouTubeMusicResult.Song -> MediaCard(r.track, pb.current?.id == r.track.id, pb.isPlaying, { more(r.track) }) { pb.playRadio(vm.youtubeMusic, r.track) }
                    is YouTubeMusicResult.Collection -> CollectionCard(r) { nav.go(Route.YouTubeCollection(r)) }
                }
            }
        }
    }
}

// ── Home ──────────────────────────────────────────────────────────────────
@Composable
fun HomeScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val tracks = vm.visibleTracks
    val feed = rememberYtFeed(nav)
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    val more: (Track) -> Unit = { if (it.youtubeVideoId != null) menuFor = it else ui.open(Req.TrackMenu(it)) }
    // Only the 10 newest uploads, newest first (not the whole library).
    val recentTracks = remember(tracks) { tracks.sortedByDescending { it.createdAt }.take(10) }
    val playedTracks = vm.recentMix.take(10)
    val personal = feed.orEmpty().filter { it.title == "Your liked songs" || it.title == "Suggested for you" }
    val discover = feed.orEmpty().filter { it !in personal }
    val h = LocalTime.now().hour
    val greeting = when { h < 5 -> "Late night"; h < 12 -> "Good morning"; h < 17 -> "Good afternoon"; else -> "Good evening" }
    val mix = remember(tracks, feed) {
        (tracks.shuffled().take(25) + feed.orEmpty().flatMap { it.results }.filterIsInstance<YouTubeMusicResult.Song>().map { it.track }.shuffled().take(15)).shuffled()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = headerContentTop(), bottom = 190.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .65f), M.container))).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column {
                    Text(greeting, style = Ty.headlineLg, color = M.onSurface)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${tracks.size} of yours", style = Ty.labelMd, color = M.onVariant)
                        Text("  +  ", style = Ty.labelMd, color = M.outline)
                        YtMark(size = 14.dp); Spacer(Modifier.width(5.dp))
                        Text(if (vm.ytAccount != null) "YouTube connected" else "YouTube", style = Ty.labelMd, color = M.onVariant)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GradientButton("Play mix", Icons.Filled.PlayArrow, Modifier.weight(1f), enabled = mix.isNotEmpty(), compact = true) { pb.play(mix, 0, "Mix") }
                    SoftButton("Upload", Icons.Outlined.CloudUpload, Modifier.weight(1f), compact = true) { nav.go(Route.Upload) }
                }
            }
        }
        if (vm.loaded && tracks.isEmpty() && playedTracks.isEmpty()) item { EmptyState(Icons.Outlined.LibraryMusic, "No songs yet", "Upload music, or search to play anything from YouTube.", "Upload media") { nav.go(Route.Upload) } }
        songRail("played", "Recently played", playedTracks, vm, more)
        if (vm.favSongs.isNotEmpty() || vm.favPlaylistIds.isNotEmpty() || vm.favChannels.isNotEmpty()) {
            rail("favourites", "Favourites", "See all", { nav.go(Route.Favourites) }) {
                items(vm.favSongs.take(10), key = { "fs-" + it.id }) { t ->
                    MediaCard(t, pb.current?.id == t.id, pb.isPlaying, { more(t) }) {
                        if (t.youtubeVideoId != null) pb.playRadio(vm.youtubeMusic, t) else pb.playFrom(vm.favSongs, t, "Favourites")
                    }
                }
                items(vm.playlists.filter { vm.isFavPlaylist(it.id) }.take(6), key = { "fp-" + it.id }) { p ->
                    PlaylistCard(p, Modifier.width(144.dp)) { nav.go(Route.Playlist(p.id)) }
                }
                items(vm.favChannels.take(6), key = { "fc-" + it.url }) { c ->
                    CollectionCard(c) { nav.go(Route.YouTubeCollection(c)) }
                }
            }
        }
        feedRails(personal, vm, nav, more)
        songRail("added", "Recently added", recentTracks, vm, more, "See all") { nav.tab(Route.Library) }
        if (vm.playlists.isNotEmpty()) rail("playlists", "Your playlists", "See all", { nav.tab(Route.Playlists) }) {
            items(vm.playlists, key = { it.id }) { p -> PlaylistCard(p, Modifier.width(144.dp)) { nav.go(Route.Playlist(p.id)) } }
        }
        feedRails(discover, vm, nav, more)
        if (feed == null && !vm.offline) item(key = "feed-loading") {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = M.secondary, strokeWidth = 2.dp) }
        }
        if (vm.topFolders.isNotEmpty()) {
            item { Column(Modifier.padding(horizontal = 24.dp)) { SectionHeader("Folders", "See all") { nav.tab(Route.Library) } } }
            items(vm.topFolders.chunked(2), key = { row -> "f" + row.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { f -> FolderTile(f, Modifier.weight(1f)) { nav.go(Route.Folder(f.id)) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

// ── Search ────────────────────────────────────────────────────────────────
/** One search box over everything: your uploads and YouTube, with All / Library / YouTube scopes. */
@Composable
fun SearchScreen(nav: Nav) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val focusManager = LocalFocusManager.current
    var q by rememberSaveable { mutableStateOf("") }
    var scope by rememberSaveable { mutableIntStateOf(0) }          // 0 All · 1 Library · 2 YouTube
    var ytQ by remember { mutableStateOf("") }                      // debounced query sent to YouTube
    var filter by remember { mutableStateOf<YouTubeMusicFilter?>(null) }
    val focus = remember { FocusRequester() }
    val isTab = nav.stack.size <= 1
    LaunchedEffect(Unit) { if (!isTab) focus.requestFocus() }
    val feed = rememberYtFeed(nav)
    val needle = q.trim().lowercase()
    LaunchedEffect(q) {
        if (q.isBlank()) { ytQ = ""; return@LaunchedEffect }
        kotlinx.coroutines.delay(450); ytQ = q.trim(); filter = null
    }
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    val more: (Track) -> Unit = { if (it.youtubeVideoId != null) menuFor = it else ui.open(Req.TrackMenu(it)) }

    val base = remember(vm.visibleTracks, vm.ytSaved.size) { vm.visibleTracks + vm.ytSaved.toList() }
    val hits = if (needle.isEmpty()) emptyList() else base.filter { it.matchesMediaQuery(needle) }
    val artists = hits.groupBy { it.artist }.toList(); val albums = hits.groupBy { it.album }.toList()
    val web = scope != 1 && ytQ.isNotBlank() && !vm.offline

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(top = headerContentTop()).padding(horizontal = 4.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!isTab) IconBtn(Icons.Filled.ArrowBack, "Back") { nav.back() } else Spacer(Modifier.width(16.dp))
            Row(Modifier.weight(1f).height(48.dp).padding(end = 16.dp).clip(RoundedCornerShape(16.dp)).background(M.container).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
                BasicTextField(q, { q = it }, singleLine = true, textStyle = Ty.bodyLg.copy(color = M.onSurface), cursorBrush = SolidColor(M.secondary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { ytQ = q.trim(); filter = null; if (q.isNotBlank()) vm.remember(q); focusManager.clearFocus() }),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { inner -> if (q.isEmpty()) Text("Songs, artists, albums — yours and YouTube", style = Ty.bodyLg, color = M.outline, maxLines = 1); inner() })
                if (q.isNotEmpty()) Icon(Icons.Filled.Close, "Clear", tint = M.outline, modifier = Modifier.size(20.dp).clickable { q = "" })
            }
        }
        if (needle.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("All", scope == 0) { scope = 0; filter = null } }
            item { Chip("Library · ${hits.size}", scope == 1) { scope = 1 } }
            item { Chip("YouTube", scope == 2) { scope = 2; filter = null } }
            if (filter != null && scope != 1) {
                item { Chip("‹ All results", false) { filter = null } }
                item { Chip(filter!!.label, true) {} }
            }
        }
        when {
            needle.isEmpty() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (vm.recent.isNotEmpty()) item(key = "recent") {
                    SettingsGroup("Recent searches") {
                        vm.recent.forEach { r -> SettingsRow(Icons.Outlined.History, r, tint = M.secondary, trailing = { Icon(Icons.Filled.NorthWest, null, tint = M.outline, modifier = Modifier.size(18.dp)) }) { q = r; ytQ = r } }
                        SettingsRow(Icons.Outlined.DeleteOutline, "Clear history", tint = M.error) { vm.clearRecent() }
                    }
                }
                val trending = feed?.firstOrNull { it.title == "Trending now" }?.results?.filterIsInstance<YouTubeMusicResult.Song>()?.map { it.track }.orEmpty().take(8)
                if (trending.isNotEmpty()) item(key = "trending") {
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("TRENDING ON YOUTUBE", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp))
                        trending.forEach { t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { pb.playRadio(vm.youtubeMusic, t) }, onMore = { more(t) }) }
                    }
                }
                item(key = "browse") {
                    Column(Modifier.padding(top = 16.dp)) {
                        SettingsGroup("Browse your artists") {
                            base.groupBy { it.artist }.toList().sortedBy { it.first.lowercase() }.take(12).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), true) { nav.go(Route.Group("artist", n)) } }
                        }
                    }
                }
            }
            // Library-only, or still waiting for YouTube / offline: just your own matches.
            scope == 1 || !web -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hits.isEmpty()) item { EmptyState(Icons.Outlined.SearchOff, "Nothing in your library for \"$q\"", if (scope == 1) "Try the YouTube tab to search beyond your own music." else "Searching YouTube…", null) }
                else {
                    item { Text("SONGS · ${hits.size}", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)) }
                    items(hits.take(40), key = { it.id }) { t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { vm.remember(q); pb.playFrom(hits, t, "Search") }, onMore = { more(t) }) }
                    val plainArtists = artists.filter { (_, ts) -> ts.any { it.youtubeVideoId == null } }
                    if (plainArtists.isNotEmpty()) item(key = "artists") {
                        Column(Modifier.padding(top = 16.dp)) { SettingsGroup("Artists") { plainArtists.take(6).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), true) { vm.remember(q); nav.go(Route.Group("artist", n)) } } } }
                    }
                    if (albums.isNotEmpty()) item(key = "albums") {
                        Column(Modifier.padding(top = 16.dp)) { SettingsGroup("Albums") { albums.take(6).forEach { (n, ts) -> CoverRow(ts.first(), n, tracksLabel(ts.size), false) { vm.remember(q); nav.go(Route.Group("album", n)) } } } }
                    }
                }
            }
            filter != null -> key(ytQ, filter) {
                YouTubeMusicResults(load = { vm.youtubeMusic.search(ytQ, filter!!) }, onCollection = { nav.go(Route.YouTubeCollection(it)) }, bottomPadding = 190)
            }
            else -> key(ytQ, scope) {
                val mine = if (scope == 0 && hits.isNotEmpty()) listOf(YouTubeMusicSection("In your library", hits.take(5).map { YouTubeMusicResult.Song(it) })) else emptyList()
                YouTubeMusicSections(
                    load = { vm.youtubeMusic.searchAll(ytQ) },
                    onCollection = { nav.go(Route.YouTubeCollection(it)) },
                    onSeeAll = { s -> if (s.collection != null) nav.go(Route.YouTubeCollection(s.collection)) else filter = s.filter },
                    onSaved = null, leading = mine,
                )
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

/** Filter chip that can carry the YouTube mark. */
@Composable
fun SourceChip(label: String, youtube: Boolean, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(if (selected) M.onSurface else M.high).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (youtube) { YtMark(size = 14.dp); Spacer(Modifier.width(6.dp)) }
        Text(label, style = Ty.labelLg, color = if (selected) M.surface else M.onSurface, maxLines = 1)
    }
}

/** Library ▸ YouTube: the linked account's liked songs and subscriptions, next to what you saved to the phone. */
@Composable
internal fun LibraryYouTubeTab(nav: Nav, saved: List<Track>, feed: List<YouTubeMusicSection>?) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val liked = nav.ytTaste?.liked.orEmpty()
    val channels = nav.ytTaste?.channels.orEmpty()
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 190.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (vm.ytAccount == null) item {
            SettingsGroup("YouTube") {
                SettingsRow(Icons.Filled.PlayArrow, "Connect YouTube", "Bring your liked songs and subscriptions into your library", tint = ytRed, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { nav.tab(Route.Settings) }
            }
        }
        if (vm.ytAccount != null && liked.isEmpty() && feed == null) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = M.secondary, strokeWidth = 2.dp) } }
        if (liked.isNotEmpty()) {
            item { Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("LIKED SONGS · ${liked.size}", style = Ty.labelSm, color = M.outline, modifier = Modifier.weight(1f))
                Text("Play all", style = Ty.labelMd, color = M.secondary, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { pb.play(liked, 0, "Liked on YouTube") }.padding(8.dp))
            } }
            items(liked, key = { "l" + it.id }) { t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { pb.playFrom(liked, t, "Liked on YouTube") }, onMore = { menuFor = t }) }
        }
        if (channels.isNotEmpty()) {
            item { Text("SUBSCRIPTIONS · ${channels.size}", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 16.dp)) }
            item { Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(vertical = 6.dp)) {
                channels.take(30).forEach { c -> ChannelRow(c) { nav.go(Route.YouTubeCollection(c)) } }
            } }
        }
        if (saved.isNotEmpty()) {
            item { Text("SAVED ON THIS PHONE · ${saved.size}", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(start = 8.dp, top = 16.dp)) }
            items(saved, key = { "s" + it.id }) { t -> TrackRow(t, playing = pb.current?.id == t.id && pb.isPlaying, card = true, onClick = { pb.playFrom(saved, t, "Saved songs") }, onMore = { menuFor = t }) }
        }
        if (vm.ytAccount != null && liked.isEmpty() && saved.isEmpty() && feed != null) item { EmptyState(Icons.Outlined.LibraryMusic, "Nothing from YouTube yet", "Like songs on YouTube, or save any song from search to keep it here.") }
        if (vm.ytAccount == null && saved.isEmpty()) item { Text("Search for a song and tap ⋮ ▸ Save to this phone to keep it here, offline.", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.padding(12.dp)) }
    }
}

@Composable
private fun ChannelRow(c: YouTubeMusicResult.Collection, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(M.high), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Person, null, tint = M.outline)
            if (c.artwork != null) AsyncImage(c.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(c.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("Channel", style = Ty.labelMd, color = M.onVariant) }
        Icon(Icons.Filled.ChevronRight, null, tint = M.outline)
    }
}

@Composable
internal fun LoadYtPlaylists(nav: Nav) {
    val vm = LocalVm.current
    rememberYtFeed(nav)
    LaunchedEffect(Unit) {
        if (nav.ytPlaylists != null) return@LaunchedEffect
        try {
            nav.ytPlaylists = vm.youtubeMusic.search("${nav.ytTrending} playlist", YouTubeMusicFilter.PLAYLISTS).results.filterIsInstance<YouTubeMusicResult.Collection>().take(10)
        } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }
}
