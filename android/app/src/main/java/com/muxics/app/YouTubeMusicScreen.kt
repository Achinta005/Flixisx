package com.muxics.app

import androidx.compose.foundation.background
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

internal class YouTubeMusicSearch {
    var text by mutableStateOf("")
    var submitted by mutableStateOf("")
    var category by mutableStateOf(musicCategories.keys.first())
    var filter by mutableStateOf(YouTubeMusicFilter.SONGS)
}

@Composable
internal fun YouTubeMusicScreen(nav: Nav) {
    val source = LocalVm.current.youtubeMusic
    val search = nav.youtubeSearch
    val focus = LocalFocusManager.current
    val submit = {
        search.submitted = search.text.trim()
        focus.clearFocus()
    }
    val query = search.submitted.ifBlank { musicCategories.getValue(search.category) }
    val filter = search.filter

    Column(Modifier.fillMaxSize().padding(top = headerContentTop()).imePadding()) {
        ScreenTitle("YouTube Music")
        OutlinedTextField(
            value = search.text, onValueChange = { search.text = it },
            placeholder = { Text("Search YouTube Music") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(16.dp),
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
        if (search.submitted.isBlank()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(musicCategories.keys.toList()) { category ->
                    FilterChip(selected = search.category == category, onClick = {
                        search.category = category
                        focus.clearFocus()
                    }, label = { Text(category) })
                }
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(YouTubeMusicFilter.entries) { option ->
                FilterChip(selected = filter == option, onClick = {
                    search.filter = option
                    submit()
                }, label = { Text(option.label) })
            }
        }
        key(query, filter) {
            YouTubeMusicResults(
                load = { source.search(query, filter) },
                onCollection = { nav.go(Route.YouTubeCollection(it)) },
                bottomPadding = 190,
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

    val results = page?.results.orEmpty()
    val tracks = remember(results) { results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track } }
    val next = page?.loadMore
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomPadding.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (page == null && !error) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = M.secondary, strokeWidth = 2.dp)
            }
        }
        if (page != null && results.isEmpty() && next == null && !error) item {
            Text("No results found", style = Ty.bodyLg, color = M.onVariant, modifier = Modifier.padding(16.dp))
        }
        items(results, key = { it.key }) { result ->
            when (result) {
                is YouTubeMusicResult.Song -> {
                    val track = result.track
                    TrackRow(track, playing = playback.current?.id == track.id && playback.isPlaying, card = true, onClick = {
                        playback.playFrom(tracks, track, "YouTube Music")
                    })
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
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(M.high), contentAlignment = Alignment.Center) {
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
