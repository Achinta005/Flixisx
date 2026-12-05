package com.muxics.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val musicCategories = linkedMapOf(
    "Discover" to "popular songs",
    "Pop" to "pop music",
    "Bollywood" to "Bollywood songs",
    "Hip-Hop" to "hip hop music",
    "Rock" to "rock music",
    "Indie" to "indie music",
    "Dance" to "dance music",
    "K-Pop" to "kpop music",
    "Jazz" to "jazz music",
    "Classical" to "classical music",
    "Lo-fi" to "lofi music",
    "Devotional" to "devotional songs",
)

private val trendingQueries = listOf(
    "top songs this week", "trending music this week", "top hits 2026", "most popular songs right now",
    "weekly top 50 songs", "viral songs this week", "new music this week", "top bollywood songs this week",
)

internal class YouTubeMusicSearch {
    /** Picked once per session so the unsearched page shows a varied "trending" mix without reshuffling on every visit to the tab. */
    val trending = trendingQueries.random()
    var text by mutableStateOf("")
    var submitted by mutableStateOf("")
    var category by mutableStateOf(musicCategories.keys.first())
    var filter by mutableStateOf(YouTubeMusicFilter.SONGS)
    var savedOnly by mutableStateOf(false)
    var savedAuto = false
}

@Composable
internal fun YouTubeMusicScreen(nav: Nav) {
    val vm = LocalVm.current
    val source = vm.youtubeMusic
    val search = nav.youtubeSearch
    val focus = LocalFocusManager.current
    val submit = {
        search.submitted = search.text.trim()
        focus.clearFocus()
    }
    // No connection to the server: jump straight to the songs saved on this phone (once).
    LaunchedEffect(vm.offline, vm.ytSaved.size) {
        if (vm.offline && vm.ytSaved.isNotEmpty() && !search.savedAuto) { search.savedAuto = true; search.savedOnly = true }
        if (vm.ytSaved.isEmpty()) search.savedOnly = false
    }
    var focused by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(search.text) {
        val q = search.text.trim()
        if (q.isEmpty()) { suggestions = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(250)
        suggestions = try { source.suggestions(q) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    val showSuggestions = focused && search.text.isNotBlank() && suggestions.isNotEmpty()
    val query = search.submitted.ifBlank { search.trending }
    val filter = search.filter

    Column(Modifier.fillMaxSize().padding(top = headerContentTop()).imePadding()) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = search.text, onValueChange = { search.text = it },
            placeholder = { Text("Search YouTube Music") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).onFocusChanged { focused = it.isFocused },
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = M.container, unfocusedContainerColor = M.low,
                focusedBorderColor = M.primary.copy(alpha = .5f), unfocusedBorderColor = M.outline.copy(alpha = .15f),
                focusedTextColor = M.onSurface, unfocusedTextColor = M.onSurface, cursorColor = M.secondary,
                focusedPlaceholderColor = M.outline, unfocusedPlaceholderColor = M.outline,
                focusedLeadingIconColor = M.onVariant, unfocusedLeadingIconColor = M.onVariant,
                focusedTrailingIconColor = M.onVariant, unfocusedTrailingIconColor = M.onVariant,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            leadingIcon = { IconButton(onClick = submit) { Icon(Icons.Outlined.Search, "Search") } },
            trailingIcon = {
                if (search.text.isNotEmpty() || search.submitted.isNotEmpty()) {
                    IconButton(onClick = { search.text = ""; search.submitted = ""; focus.clearFocus() }) {
                        Icon(Icons.Filled.Close, "Clear search")
                    }
                }
            },
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.ytSaved.isNotEmpty()) item { YtChip("Saved · ${vm.ytSaved.size}", search.savedOnly) { search.savedOnly = true; focus.clearFocus() } }
            items(listOf(YouTubeMusicFilter.SONGS, YouTubeMusicFilter.ALBUMS, YouTubeMusicFilter.ARTISTS, YouTubeMusicFilter.PLAYLISTS)) { option ->
                YtChip(option.label, filter == option && !search.savedOnly) {
                    search.savedOnly = false
                    search.filter = option
                    submit()
                }
            }
        }
        if (search.savedOnly) YtSavedList(vm.ytSaved.toList())
        else if (showSuggestions) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            items(suggestions) { sug ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { search.text = sug; submit() }.padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, null, tint = M.outline, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(sug, style = Ty.bodyLg, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { search.text = sug }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.NorthWest, "Use suggestion", tint = M.outline, modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else key(query, filter) {
            YouTubeMusicResults(
                load = { source.search(query, filter) },
                onCollection = { nav.go(Route.YouTubeCollection(it)) },
                onSaved = if (vm.ytSaved.isNotEmpty()) ({ search.savedOnly = true }) else null,
                bottomPadding = 190,
                showHero = filter == YouTubeMusicFilter.SONGS && search.submitted.isNotBlank(),
                browseTitle = if (search.submitted.isBlank()) "Trending now" else null,
            )
        }
    }
}

@Composable
internal fun YouTubeMusicCollectionScreen(collection: YouTubeMusicResult.Collection, nav: Nav) {
    val source = LocalVm.current.youtubeMusic
    Column(Modifier.fillMaxSize()) {
        TopBar(collection.title, onBack = { nav.back() })
        if (collection.type == YouTubeMusicFilter.ARTISTS) {
            Text("Songs matching this artist", style = Ty.labelLg, color = M.onVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        YouTubeMusicResults(load = { source.collection(collection) }, onCollection = {
            nav.go(Route.YouTubeCollection(it))
        }, bottomPadding = 120)
    }
}

@Composable
private fun YouTubeMusicResults(
    load: suspend () -> YouTubeMusicPage,
    onCollection: (YouTubeMusicResult.Collection) -> Unit,
    bottomPadding: Int,
    showHero: Boolean = false,
    browseTitle: String? = null,
    onSaved: (() -> Unit)? = null,
) {
    val playback = LocalVm.current.playback
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<YouTubeMusicPage?>(null) }
    var error by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        error = false
        try {
            page = load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }

    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    val results = page?.results.orEmpty()
    val tracks = remember(results) { results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track } }
    val next = page?.loadMore
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomPadding.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (page == null && !error) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = M.secondary, strokeWidth = 2.dp)
            }
        }
        if (page != null && results.isEmpty() && next == null && !error) item {
            Text("No results found", style = Ty.bodyLg, color = M.onVariant, modifier = Modifier.padding(16.dp))
        }
        if (browseTitle != null && results.isNotEmpty()) item(key = "browse-title") {
            Text(browseTitle, style = Ty.title, color = M.onSurface, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        }
        val hero = results.firstOrNull() as? YouTubeMusicResult.Song
        if (hero != null && showHero) item(key = "hero-" + hero.key) {
            Text("Top result", style = Ty.title, color = M.onSurface, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            YtHero(hero.track, playback.current?.id == hero.track.id && playback.isPlaying, { menuFor = hero.track }) { playback.playFrom(tracks, hero.track, "YouTube Music") }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Songs", style = Ty.title, color = M.onSurface, modifier = Modifier.weight(1f))
                Text("${results.size - 1} results", style = Ty.labelMd, color = M.primary)
            }
        }
        items(if (hero != null && showHero) results.drop(1) else results, key = { it.key }) { result ->
            when (result) {
                is YouTubeMusicResult.Song -> {
                    val track = result.track
                    val isCurrent = playback.current?.id == track.id
                    YtSongRow(track, isCurrent, isCurrent && playback.isPlaying, { menuFor = track }) {
                        playback.playFrom(tracks, track, "YouTube Music")
                    }
                }
                is YouTubeMusicResult.Collection -> YouTubeCollectionRow(result) { onCollection(result) }
            }
        }
        if (error || next != null) item {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (error) {
                    Text(if (page == null) "Couldn’t load YouTube Music" else "Couldn’t load more results",
                        style = Ty.bodyMd, color = M.onVariant)
                }
                if (loadingMore) {
                    CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), color = M.secondary, strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = {
                        if (next == null) {
                            retry++
                        } else {
                            error = false
                            loadingMore = true
                            scope.launch {
                                try {
                                    val more = next()
                                    page = more.copy(results = (results + more.results).distinctBy { it.key })
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = true
                                } finally {
                                    loadingMore = false
                                }
                            }
                        }
                    }) { Text(if (error) "Retry" else "Load more", color = M.secondary) }
                    if (error && page == null && onSaved != null) TextButton(onClick = onSaved) { Text("Play saved songs", color = M.primary) }
                }
            }
        }
    }
}

@Composable
private fun YouTubeCollectionRow(collection: YouTubeMusicResult.Collection, onClick: () -> Unit) {
    val fallback = when (collection.type) {
        YouTubeMusicFilter.ARTISTS -> Icons.Outlined.Person
        YouTubeMusicFilter.ALBUMS -> Icons.Outlined.Album
        else -> Icons.AutoMirrored.Outlined.PlaylistPlay
    }
    Row(
        Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp)).background(M.container)
            .clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(if (collection.type == YouTubeMusicFilter.ARTISTS) CircleShape else RoundedCornerShape(10.dp)).background(M.high), contentAlignment = Alignment.Center) {
            Icon(fallback, null, tint = M.onVariant)
            if (collection.artwork != null) AsyncImage(collection.artwork, null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(collection.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (collection.subtitle.isNotBlank()) {
                Text(collection.subtitle, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Filled.ChevronRight, null, tint = M.outline)
    }
}

@Composable
private fun YtChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = CircleShape
    Box(
        Modifier.height(36.dp).clip(shape)
            .background(if (selected) M.primaryContainer else M.low)
            .then(if (selected) Modifier else Modifier.border(1.dp, M.outline.copy(alpha = .3f), shape))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Ty.labelMd, color = if (selected) Color.White else M.onVariant, maxLines = 1) }
}

@Composable
private fun YtHero(t: Track, playing: Boolean, onMore: () -> Unit, onPlay: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1.9f).clip(shape).background(M.low).clickable(onClick = onPlay)) {
        if (t.externalArtworkUrl != null) AsyncImage(t.externalArtworkUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, M.lowest.copy(alpha = .65f), M.lowest))))
        YtMoreBtn(t, onMore, Modifier.align(Alignment.TopEnd).padding(6.dp))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Box(Modifier.clip(CircleShape).background(M.high.copy(alpha = .8f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("Top match", style = Ty.labelSm, color = M.primary)
                }
                Spacer(Modifier.height(4.dp))
                Text(t.title, style = Ty.headlineMd, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artist, style = Ty.labelLg, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(56.dp).clip(CircleShape).background(M.secondary), contentAlignment = Alignment.Center) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play", tint = M.lowest, modifier = Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun YtSongRow(t: Track, current: Boolean, playing: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (current) M.low else Color.Transparent)
            .clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(t, 56.dp, 12.dp)
            if (playing) Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(M.lowest.copy(alpha = .7f)), contentAlignment = Alignment.Center) {
                Equalizer()
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.title, style = Ty.title, color = if (current) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Box(Modifier.clip(CircleShape).background(M.highest).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text("YT", style = Ty.labelSm, color = M.onVariant)
                }
            }
            Text(listOf(t.artist, if (t.duration > 0) fmtTime(t.duration.toLong()) else "").filter { it.isNotBlank() }.joinToString(" • "),
                style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        YtMoreBtn(t, onMore)
    }
}

/** ⋮ button; shows download progress instead while this song is being fetched. */
@Composable
private fun YtMoreBtn(t: Track, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val vm = LocalVm.current
    val p = t.youtubeVideoId?.let { vm.ytBusy[it] }
    Box(modifier.size(40.dp), contentAlignment = Alignment.Center) {
        if (p != null) CircularProgressIndicator(progress = { p }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = M.secondary)
        else IconButton(onClick = onMore) { Icon(Icons.Filled.MoreVert, "More", tint = M.onVariant) }
    }
}

/** Save-to-phone / upload-to-server actions for a YouTube track (used by the results list and the full-screen player). */
@Composable
internal fun YoutubeActionSheet(t: Track, onClose: () -> Unit) {
    val vm = LocalVm.current
    val ui = LocalUi.current
    var picking by remember { mutableStateOf(false) }
    if (!picking) {
        Sheet(onClose) {
            Text(t.title, style = Ty.headlineSm, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.artist, style = Ty.labelMd, color = M.onVariant, modifier = Modifier.padding(bottom = 10.dp))
            if (vm.isYtSaved(t.youtubeVideoId)) SheetAction(Icons.Outlined.Delete, "Remove from saved songs", "Deletes the offline copy kept inside the app", danger = true) { onClose(); vm.removeYtSaved(t) }
            else SheetAction(Icons.Outlined.Download, "Save to this phone", "Plays offline · m4a copy in Music/Flixisx") { onClose(); vm.saveYoutubeToPhone(t) }
            SheetAction(Icons.Outlined.CloudUpload, "Upload to a server folder", "Downloads it, then adds it to your library") { picking = true }
        }
    } else {
        FolderPickerSheet(vm.folders, null, { f -> onClose(); vm.uploadYoutubeToFolder(t, f.id) }, { onClose(); ui.open(Req.CreateFolder) }, onClose)
    }
}

@Composable
private fun YtSavedList(saved: List<Track>) {
    val playback = LocalVm.current.playback
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 190.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Saved on this phone", style = Ty.title, color = M.onSurface, modifier = Modifier.weight(1f))
            Text("${saved.size} songs · works offline", style = Ty.labelMd, color = M.primary)
        } }
        items(saved, key = { it.id }) { t ->
            val isCurrent = playback.current?.id == t.id
            YtSongRow(t, isCurrent, isCurrent && playback.isPlaying, { menuFor = t }) { playback.playFrom(saved, t, "Saved songs") }
        }
    }
}
