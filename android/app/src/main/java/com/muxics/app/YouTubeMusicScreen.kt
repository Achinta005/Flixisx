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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlaylistAdd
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
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Look of the Explore tab: pure-black surface, neutral greys, white-on-dark chips and flat list rows. */
private object YT {
    val bg = Color(0xFF030303)
    val field = Color(0xFF212121)
    val chip = Color(0xFF272727)
    val card = Color(0xFF212121)
    val text = Color(0xFFFFFFFF)
    val sub = Color(0xFFAAAAAA)
}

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
    /** null = the combined results; set by a section's "See all". */
    var filter by mutableStateOf<YouTubeMusicFilter?>(null)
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
        search.filter = null
        focus.clearFocus()
    }
    // No connection to the server: jump straight to the songs saved on this phone (once).
    LaunchedEffect(vm.offline, vm.ytSaved.size) {
        if (vm.offline && vm.ytSaved.isNotEmpty() && !search.savedAuto) { search.savedAuto = true; search.savedOnly = true }
        if (vm.ytSaved.isEmpty()) search.savedOnly = false
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ytConnector = rememberYtConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    var askDisconnect by remember { mutableStateOf(false) }
    if (askDisconnect) YtDisconnectDialog(vm.ytAccountName, { vm.ytUnlink(); askDisconnect = false }, { askDisconnect = false })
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

    Column(Modifier.fillMaxSize().background(YT.bg).padding(top = headerContentTop()).imePadding()) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = search.text, onValueChange = { search.text = it },
            placeholder = { Text("Search songs, albums, artists") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).onFocusChanged { focused = it.isFocused },
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = YT.field, unfocusedContainerColor = YT.field,
                focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                focusedTextColor = YT.text, unfocusedTextColor = YT.text, cursorColor = YT.text,
                focusedPlaceholderColor = YT.sub, unfocusedPlaceholderColor = YT.sub,
                focusedLeadingIconColor = YT.text, unfocusedLeadingIconColor = YT.text,
                focusedTrailingIconColor = YT.text, unfocusedTrailingIconColor = YT.text,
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
            if (search.submitted.isBlank() && filter == null) item {
                YtChip(if (vm.ytLinkToken.isEmpty()) "Connect YouTube" else "✓ ${vm.ytAccountName.substringBefore('@')}", vm.ytLinkToken.isNotEmpty()) {
                    if (vm.ytLinkToken.isEmpty()) ytConnector.connect() else askDisconnect = true
                }
            }
            if (vm.ytSaved.isNotEmpty()) item { YtChip("Saved · ${vm.ytSaved.size}", search.savedOnly) { search.savedOnly = true; focus.clearFocus() } }
            // Combined results have no category tabs; after "See all" one chip shows where you are and goes back.
            if (filter != null && !search.savedOnly) {
                item { YtChip("‹ All results", false) { search.filter = null } }
                item { YtChip(filter.label, true) {} }
            }
        }
        if (search.savedOnly) YtSavedList(vm.ytSaved.toList())
        else if (showSuggestions) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            items(suggestions) { sug ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { search.text = sug; submit() }.padding(horizontal = 12.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, null, tint = YT.sub, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(sug, style = Ty.bodyLg, color = YT.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { search.text = sug }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.NorthWest, "Use suggestion", tint = YT.sub, modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else if (search.submitted.isNotBlank() && filter == null) key(query) {
            YouTubeMusicSections(
                load = { source.searchAll(query) },
                onCollection = { nav.go(Route.YouTubeCollection(it)) },
                onSeeAll = { section ->
                    if (section.collection != null) nav.go(Route.YouTubeCollection(section.collection))
                    else search.filter = section.filter
                },
                onSaved = if (vm.ytSaved.isNotEmpty()) ({ search.savedOnly = true }) else null,
            )
        } else if (search.submitted.isBlank() && filter == null) {
            // Snapshot once per visit: playing a song reorders the live history, which must not reload or reshuffle this page.
            val history = remember { vm.ytHistory.toList() }
            val recent = remember { vm.recentMix.take(8) }
            key(vm.ytLinkToken) {
                val linkToken = vm.ytLinkToken
                YouTubeMusicSections(
                    leading = if (recent.isEmpty()) emptyList() else listOf(
                        YouTubeMusicSection("Recently played", recent.map { YouTubeMusicResult.Song(it) })),
                    load = {
                        val taste = if (linkToken.isEmpty()) null else try { parseYtTaste(vm.api.ytTaste(linkToken)) } catch (e: CancellationException) { throw e } catch (e: ApiError) {
                            if (e.status == 401) vm.ytUnlink(); null
                        } catch (_: Exception) { null }
                        homeSections(source, history, search.trending, taste)
                    },
                    onCollection = { nav.go(Route.YouTubeCollection(it)) },
                    onSeeAll = { section -> section.filter?.let { search.filter = it } },
                    onSaved = if (vm.ytSaved.isNotEmpty()) ({ search.savedOnly = true }) else null,
                )
            }
        } else key(query, filter) {
            val shown = filter ?: YouTubeMusicFilter.SONGS
            YouTubeMusicResults(
                load = { source.search(query, shown) },
                onCollection = { nav.go(Route.YouTubeCollection(it)) },
                onSaved = if (vm.ytSaved.isNotEmpty()) ({ search.savedOnly = true }) else null,
                bottomPadding = 190,
                showHero = false,
                browseTitle = if (search.submitted.isBlank()) "Trending now" else null,
            )
        }
    }
}

@Composable
internal fun YouTubeMusicCollectionScreen(collection: YouTubeMusicResult.Collection, nav: Nav) {
    val source = LocalVm.current.youtubeMusic
    var tabs by remember { mutableStateOf(emptyList<ChannelTab>()) }
    var tab by remember { mutableStateOf(collection.tab) }
    val isChannel = collection.type == YouTubeMusicFilter.CHANNELS
    if (isChannel) LaunchedEffect(collection.url) {
        tabs = try { source.channelTabs(collection.url) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        if (tab.isBlank()) tab = tabs.firstOrNull()?.id.orEmpty()
    }
    Column(Modifier.fillMaxSize().background(YT.bg)) {
        TopBar(collection.title, onBack = { nav.back() })
        if (isChannel && tabs.size > 1) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs) { t -> YtChip(t.label, tab == t.id) { tab = t.id } }
            }
        }
        if (collection.type == YouTubeMusicFilter.ARTISTS) {
            Text("Songs matching this artist", style = Ty.labelLg, color = YT.sub,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        key(tab) {
            YouTubeMusicResults(load = { source.collection(collection.copy(tab = tab)) }, onCollection = {
                nav.go(Route.YouTubeCollection(it))
            }, bottomPadding = 120, playlistMode = collection.type != YouTubeMusicFilter.ARTISTS)
        }
    }
}

private fun List<YouTubeMusicResult>.songTracks() = filterIsInstance<YouTubeMusicResult.Song>().map { it.track }

/** Songs YouTube suggests after [cur]; used to keep a "radio" queue going. */
private suspend fun radioFor(source: YouTubeMusicAdapter, cur: Track): List<Track> =
    cur.youtubeVideoId?.let { source.related(it).songTracks() }.orEmpty()

/** Play [first] (then [lead], e.g. the rest of a channel's uploads) and keep adding related songs, endlessly. */
private fun Playback.playRadio(source: YouTubeMusicAdapter, first: Track, lead: List<Track> = emptyList()) =
    play(listOf(first) + lead.filter { it.id != first.id }, 0, "Explore", refill = { cur -> radioFor(source, cur) })

/** Explore home: suggestions built from what was played here lately, then what's trending. */
private suspend fun homeSections(source: YouTubeMusicAdapter, history: List<Track>, trendingQuery: String, taste: YtTaste? = null): List<YouTubeMusicSection> =
    kotlinx.coroutines.coroutineScope {
        // Seeds: what you play here, plus (when YouTube is connected) a rotating pick of your latest liked songs.
        val likedSeeds = taste?.liked?.take(12)?.shuffled()?.take(3)?.mapNotNull { it.youtubeVideoId }.orEmpty()
        val seeds = (history.take(3).mapNotNull { it.youtubeVideoId } + likedSeeds).distinct()
        val played = history.mapNotNull { it.youtubeVideoId }.toSet()
        val related = seeds.map { id ->
            async { try { source.related(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        }
        val trending = async { try { source.search(trendingQuery, YouTubeMusicFilter.SONGS).results } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        val lists = related.map { it.await() }
        // Interleave so every recent song contributes, drop what was already played.
        val mixed = ArrayList<YouTubeMusicResult>()
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(mixed::add) }
        val suggested = mixed.filterNot { r -> r is YouTubeMusicResult.Song && r.track.youtubeVideoId in played }
            .distinctBy { it.key }.take(20)
        val seen = suggested.map { it.key }.toSet()
        buildList {
            if (taste != null && taste.liked.isNotEmpty()) add(YouTubeMusicSection("Your liked songs", taste.liked.take(20).map { YouTubeMusicResult.Song(it) }))
            if (suggested.isNotEmpty()) add(YouTubeMusicSection("Suggested for you", suggested))
            if (taste != null && taste.channels.isNotEmpty()) add(YouTubeMusicSection("Your channels", taste.channels.take(20)))
            val hot = trending.await().filter { it.key !in seen && !(it is YouTubeMusicResult.Song && it.track.youtubeVideoId in played) }
            if (hot.isNotEmpty()) add(YouTubeMusicSection("Trending now", hot))
        }
    }

/** The combined search: titled sections (top result, songs, channels, albums, playlists, videos...), each with "See all". */
@Composable
private fun YouTubeMusicSections(
    load: suspend () -> List<YouTubeMusicSection>,
    onCollection: (YouTubeMusicResult.Collection) -> Unit,
    onSeeAll: (YouTubeMusicSection) -> Unit,
    onSaved: (() -> Unit)?,
    /** Shown at once, above [load]'s sections (e.g. the local play history on the home page). */
    leading: List<YouTubeMusicSection> = emptyList(),
) {
    val playback = LocalVm.current.playback
    val source = LocalVm.current.youtubeMusic
    val ui = LocalUi.current
    var sections by remember { mutableStateOf<List<YouTubeMusicSection>?>(null) }
    var error by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        error = false
        try { sections = load() } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
    }
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { YoutubeActionSheet(it) { menuFor = null } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 190.dp),
    ) {
        val list = sections?.let { leading + it }
        if (list == null && leading.isNotEmpty()) leading.forEach { s -> sectionItems(s, playback, source, { if (it.youtubeVideoId != null) menuFor = it else ui.open(Req.TrackMenu(it)) }, onCollection, onSeeAll) }
        if (sections == null && !error) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = YT.text, strokeWidth = 2.dp)
            }
        }
        if (error) item {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn’t load results", style = Ty.bodyMd, color = YT.sub)
                TextButton(onClick = { retry++ }) { Text("Retry", color = YT.text) }
                if (onSaved != null) TextButton(onClick = onSaved) { Text("Play saved songs", color = YT.text) }
            }
        }
        if (sections != null && list.isNullOrEmpty()) item {
            Text("No results found", style = Ty.bodyLg, color = YT.sub, modifier = Modifier.padding(16.dp))
        }
        list?.forEach { section -> sectionItems(section, playback, source, { if (it.youtubeVideoId != null) menuFor = it else ui.open(Req.TrackMenu(it)) }, onCollection, onSeeAll) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.sectionItems(
    section: YouTubeMusicSection,
    playback: Playback,
    source: YouTubeMusicAdapter,
    onMore: (Track) -> Unit,
    onCollection: (YouTubeMusicResult.Collection) -> Unit,
    onSeeAll: (YouTubeMusicSection) -> Unit,
) {
    val songs = section.results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track }
    item(key = "h-" + section.title) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.title, style = Ty.headlineSm, color = YT.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (section.filter != null || section.collection != null) {
                Text("See all", style = Ty.labelLg, color = YT.sub,
                    modifier = Modifier.clip(CircleShape).clickable { onSeeAll(section) }.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
    items(section.results, key = { section.title + "|" + it.key }) { result ->
        when (result) {
            is YouTubeMusicResult.Song -> {
                val track = result.track
                val isCurrent = playback.current?.id == track.id
                YtSongRow(track, isCurrent, isCurrent && playback.isPlaying, { onMore(track) }) {
                    // A channel's uploads play on in order; anything else starts a radio of related songs.
                    if (track.youtubeVideoId == null) { playback.playFrom(songs, track, section.title); return@YtSongRow }
                    val lead = if (section.collection != null) songs.drop(songs.indexOf(track) + 1) else emptyList()
                    playback.playRadio(source, track, lead)
                }
            }
            is YouTubeMusicResult.Collection -> YouTubeCollectionRow(result) { onCollection(result) }
        }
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
    /** true: a playlist/album/channel list: tapping queues the rest of it (and its later pages). false: radio. */
    playlistMode: Boolean = false,
) {
    val playback = LocalVm.current.playback
    val source = LocalVm.current.youtubeMusic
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
    val loadNext: () -> Unit = {
        if (next != null && !loadingMore) {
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
    }
    val listState = rememberLazyListState()
    // Keep fetching as the user nears the end, so long channels (hundreds of episodes) fill in without tapping "Load more".
    val nearEnd by remember { derivedStateOf {
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        last >= listState.layoutInfo.totalItemsCount - 6
    } }
    LaunchedEffect(nearEnd, next, loadingMore, error) { if (nearEnd && !error && page != null) loadNext() }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomPadding.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        if (page == null && !error) item {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = YT.text, strokeWidth = 2.dp)
            }
        }
        if (page != null && results.isEmpty() && next == null && !error) item {
            Text("No results found", style = Ty.bodyLg, color = YT.sub, modifier = Modifier.padding(16.dp))
        }
        if (browseTitle != null && results.isNotEmpty()) item(key = "browse-title") {
            Text(browseTitle, style = Ty.headlineSm, color = YT.text, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        }
        val hero = results.firstOrNull() as? YouTubeMusicResult.Song
        if (hero != null && showHero) item(key = "hero-" + hero.key) {
            Text("Top result", style = Ty.headlineSm, color = YT.text, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            YtHero(hero.track, playback.current?.id == hero.track.id && playback.isPlaying, { menuFor = hero.track }) { playback.playFrom(tracks, hero.track, "Explore") }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Songs", style = Ty.headlineSm, color = YT.text, modifier = Modifier.weight(1f))
            }
        }
        items(if (hero != null && showHero) results.drop(1) else results, key = { it.key }) { result ->
            when (result) {
                is YouTubeMusicResult.Song -> {
                    val track = result.track
                    val isCurrent = playback.current?.id == track.id
                    YtSongRow(track, isCurrent, isCurrent && playback.isPlaying, { menuFor = track }) {
                        if (playlistMode) {
                            // Whole list from this song on; more pages are fetched as the queue runs low.
                            var nextLoad = page?.loadMore
                            val pager: suspend (Track) -> List<Track> = {
                                val out = ArrayList<Track>()
                                var tries = 0
                                while (out.isEmpty() && tries++ < 5) {
                                    val load = nextLoad ?: break
                                    val p = load()
                                    nextLoad = p.loadMore
                                    out += p.results.songTracks()
                                }
                                out
                            }
                            playback.play(tracks, tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0), "Explore", refill = pager)
                        } else {
                            playback.playRadio(source, track)
                        }
                    }
                }
                is YouTubeMusicResult.Collection -> YouTubeCollectionRow(result) { onCollection(result) }
            }
        }
        if (error || next != null) item {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (error) {
                    Text(if (page == null) "Couldn’t load results" else "Couldn’t load more results",
                        style = Ty.bodyMd, color = M.onVariant)
                }
                if (loadingMore) {
                    CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), color = YT.text, strokeWidth = 2.dp)
                } else if (!error) {
                    // More pages exist: they load by themselves as this spinner scrolls into view.
                    CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), color = YT.sub, strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = {
                        if (next == null) retry++ else loadNext()
                    }) { Text("Retry", color = YT.text) }
                    if (error && page == null && onSaved != null) TextButton(onClick = onSaved) { Text("Play saved songs", color = YT.text) }
                }
            }
        }
    }
}

@Composable
private fun YouTubeCollectionRow(collection: YouTubeMusicResult.Collection, onClick: () -> Unit) {
    val round = collection.type == YouTubeMusicFilter.ARTISTS || collection.type == YouTubeMusicFilter.CHANNELS
    val fallback = when (collection.type) {
        YouTubeMusicFilter.ARTISTS, YouTubeMusicFilter.CHANNELS -> Icons.Outlined.Person
        YouTubeMusicFilter.ALBUMS -> Icons.Outlined.Album
        else -> Icons.AutoMirrored.Outlined.PlaylistPlay
    }
    val kind = when (collection.type) {
        YouTubeMusicFilter.ARTISTS -> "Artist"
        YouTubeMusicFilter.CHANNELS -> "Channel"
        YouTubeMusicFilter.ALBUMS -> "Album"
        else -> "Playlist"
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(if (round) CircleShape else RoundedCornerShape(4.dp)).background(YT.chip), contentAlignment = Alignment.Center) {
            Icon(fallback, null, tint = YT.sub)
            if (collection.artwork != null) AsyncImage(collection.artwork, null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(collection.title, style = Ty.bodyLg, color = YT.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = listOf(kind, collection.subtitle.takeIf { it != "Artist" && it != "Channel" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" • ")
            Text(sub, style = Ty.labelMd, color = YT.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun YtChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) YT.text else YT.chip)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Ty.labelLg, color = if (selected) Color.Black else YT.text, maxLines = 1) }
}

@Composable
private fun YtHero(t: Track, playing: Boolean, onMore: () -> Unit, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(YT.card).clickable(onClick = onPlay).padding(16.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Cover(t, 88.dp, 6.dp)
            Spacer(Modifier.weight(1f))
            YtMoreBtn(t, onMore)
        }
        Spacer(Modifier.height(12.dp))
        Text(t.title, style = Ty.headlineMd, color = YT.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOf("Song", t.artist, if (t.duration > 0) fmtTime(t.duration.toLong()) else "").filter { it.isNotBlank() }.joinToString(" • "),
            style = Ty.labelLg, color = YT.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.clip(CircleShape).background(YT.text).clickable(onClick = onPlay).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (playing) "Pause" else "Play", style = Ty.labelLg, color = Color.Black)
        }
    }
}

@Composable
private fun YtSongRow(t: Track, current: Boolean, playing: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(t, 52.dp, 4.dp)
            if (playing) Box(Modifier.size(52.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = .6f)), contentAlignment = Alignment.Center) {
                Equalizer()
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = Ty.bodyLg, color = YT.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (current) androidx.compose.ui.text.font.FontWeight.Bold else null)
            Text(listOf(t.artist, if (t.duration > 0) fmtTime(t.duration.toLong()) else "").filter { it.isNotBlank() }.joinToString(" • "),
                style = Ty.labelMd, color = YT.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        if (p != null) CircularProgressIndicator(progress = { p }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = YT.text)
        else IconButton(onClick = onMore) { Icon(Icons.Filled.MoreVert, "More", tint = YT.text) }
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
            if (vm.showPlayer) SheetAction(Icons.Outlined.Bedtime, "Sleep timer",
                if (vm.playback.sleepActive) (if (vm.playback.sleepAtSongEnd) "Stops after this song" else "Stops in ${fmtTime(((vm.playback.sleepLeftMs ?: 0) + 999) / 1000)}") else "Stop playback after a while") { onClose(); ui.open(Req.SleepTimer) }
            SheetAction(Icons.AutoMirrored.Outlined.PlaylistPlay, "Play next", "Top of queue") { vm.playback.playNext(t); vm.say("Playing next", "success"); onClose() }
            SheetAction(Icons.Outlined.PlaylistAdd, "Add to playlist", "Mix it with your own music") { onClose(); ui.open(Req.AddToPlaylist(listOf(t))) }
            SheetAction(Icons.Outlined.QueueMusic, "Add to queue", "End of queue") { vm.playback.enqueue(t); vm.say("Added to queue", "success"); onClose() }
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 190.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        item { Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Saved on this phone", style = Ty.headlineSm, color = YT.text, modifier = Modifier.weight(1f))
            Text("${saved.size} songs · offline", style = Ty.labelMd, color = YT.sub)
        } }
        items(saved, key = { it.id }) { t ->
            val isCurrent = playback.current?.id == t.id
            YtSongRow(t, isCurrent, isCurrent && playback.isPlaying, { menuFor = t }) { playback.playFrom(saved, t, "Saved songs") }
        }
    }
}
