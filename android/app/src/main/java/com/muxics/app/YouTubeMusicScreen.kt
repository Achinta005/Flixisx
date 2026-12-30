package com.muxics.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.FavoriteBorder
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Look of the Explore tab: pure-black surface, neutral greys, white-on-dark chips and flat list rows. */
private object YT {
    val bg get() = M.surface
    val field get() = M.high
    val chip get() = M.high
    val card get() = M.container
    val text get() = M.onSurface
    val sub get() = M.onVariant
}

internal val trendingQueries = listOf(
    "top songs this week", "trending music this week", "top hits 2026", "most popular songs right now",
    "weekly top 50 songs", "viral songs this week", "new music this week", "top bollywood songs this week",
)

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
    val vm = LocalVm.current
    Column(Modifier.fillMaxSize().background(YT.bg)) {
        TopBar(collection.title, onBack = { nav.back() }) {
            if (isChannel) {
                val fav = vm.isFavChannel(collection.url)
                IconBtn(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (fav) "Unfavourite channel" else "Favourite channel", tint = if (fav) Color(0xFFFF4081) else YT.text) {
                    vm.toggleFavChannel(collection)
                }
            }
        }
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
internal suspend fun radioFor(source: YouTubeMusicAdapter, cur: Track): List<Track> =
    cur.youtubeVideoId?.let { source.related(it).songTracks() }.orEmpty()

/** Play [first] (then [lead], e.g. the rest of a channel's uploads) and keep adding related songs, endlessly. */
internal fun Playback.playRadio(source: YouTubeMusicAdapter, first: Track, lead: List<Track> = emptyList()) =
    play(listOf(first) + lead.filter { it.id != first.id }, 0, "YouTube", refill = { cur -> radioFor(source, cur) })

/** Explore home: smart suggestions built from playstyles (recent YouTube + library plays, favourite/top artists, liked songs) and trending. */
internal suspend fun homeSections(
    source: YouTubeMusicAdapter,
    history: List<Track>,
    trendingQuery: String,
    taste: YtTaste? = null,
    libraryTracks: List<Track> = emptyList(),
    favSongs: List<Track> = emptyList(),
): List<YouTubeMusicSection> =
    kotlinx.coroutines.coroutineScope {
        val ytRecent = history.filter { it.youtubeVideoId != null }
        val libRecent = history.filter { it.youtubeVideoId == null }
        val isKnownArtist: (String) -> Boolean = { a -> a.isNotBlank() && !a.equals("Unknown", true) && !a.equals("Unknown Artist", true) }

        // Top artists from recent plays, favourites, and uploaded library.
        val artistWeights = LinkedHashMap<String, Int>()
        fun bumpArtist(a: String, w: Int) {
            if (!isKnownArtist(a)) return
            val key = a.trim().lowercase()
            artistWeights[key] = (artistWeights[key] ?: 0) + w
        }
        history.take(15).forEach { bumpArtist(it.artist, 4) }
        favSongs.take(15).forEach { bumpArtist(it.artist, 3) }
        taste?.liked?.take(15)?.forEach { bumpArtist(it.artist, 2) }
        libraryTracks.take(40).forEach { bumpArtist(it.artist, 1) }

        val ytSeeds = (
            ytRecent.take(4).mapNotNull { it.youtubeVideoId } +
            favSongs.mapNotNull { it.youtubeVideoId }.shuffled().take(2) +
            taste?.liked?.take(15)?.shuffled()?.take(3)?.mapNotNull { it.youtubeVideoId }.orEmpty()
        ).distinct().take(7)

        // Also seed from recent uploaded songs or top library artists so non-YouTube listening shapes suggestions too.
        val searchSeeds = buildList {
            libRecent.firstOrNull { isKnownArtist(it.artist) }?.let { add("${it.title} ${it.artist}") }
            artistWeights.entries.sortedByDescending { it.value }.map { it.key }.take(2).forEach { add("$it songs") }
        }.distinct().take(2)

        val playedIds = history.mapNotNull { it.youtubeVideoId }.toSet()
        val likedIds = taste?.liked?.mapNotNull { it.youtubeVideoId }?.toSet().orEmpty()
        val skipIds = playedIds + likedIds

        val relatedJobs = ytSeeds.map { id ->
            async { try { source.related(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        }
        val searchJobs = searchSeeds.map { q ->
            async { try { source.search(q, YouTubeMusicFilter.SONGS).results } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        }
        val trendingJob = async { try { source.search(trendingQuery, YouTubeMusicFilter.SONGS).results } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }

        val candidateLists = relatedJobs.map { it.await() } + searchJobs.map { it.await() }

        fun norm(s: String) = s.lowercase().replace(Regex("\\([^)]*\\)|\\[[^]]*]"), "").replace(Regex("[^a-z0-9]"), "")
        data class Scored(val result: YouTubeMusicResult.Song, var score: Double)
        val byKey = LinkedHashMap<String, Scored>()

        candidateLists.forEach { list ->
            list.filterIsInstance<YouTubeMusicResult.Song>().forEachIndexed { idx, r ->
                val vid = r.track.youtubeVideoId ?: return@forEachIndexed
                if (vid in skipIds) return@forEachIndexed
                val dedupKey = norm(r.track.title).ifBlank { vid } + "|" + norm(r.track.artist)
                val artistBoost = if (artistWeights.containsKey(r.track.artist.trim().lowercase())) 4.0 else 0.0
                val rankScore = (20 - idx).coerceAtLeast(1) * 0.25 + artistBoost
                val existing = byKey[dedupKey]
                if (existing == null) byKey[dedupKey] = Scored(r, rankScore)
                else existing.score += 3.0 + rankScore * 0.5
            }
        }

        // Keep at most 2 songs per artist so suggestions stay diverse and fresh.
        val perArtist = HashMap<String, Int>()
        val suggested = byKey.values
            .sortedByDescending { it.score }
            .filter { s ->
                val a = s.result.track.artist.trim().lowercase().ifBlank { s.result.key }
                val n = perArtist[a] ?: 0
                if (n >= 2) false else { perArtist[a] = n + 1; true }
            }
            .take(20)
            .map { it.result }

        val seen = suggested.map { it.key }.toSet()
        buildList {
            if (taste != null && taste.liked.isNotEmpty()) add(YouTubeMusicSection("Your liked songs", taste.liked.take(20).map { YouTubeMusicResult.Song(it) }))
            if (suggested.isNotEmpty()) add(YouTubeMusicSection("Suggested for you", suggested))
            if (taste != null && taste.channels.isNotEmpty()) add(YouTubeMusicSection("Your channels", taste.channels.take(20)))
            val hot = trendingJob.await().filter { it.key !in seen && !(it is YouTubeMusicResult.Song && it.track.youtubeVideoId in playedIds) }
            if (hot.isNotEmpty()) add(YouTubeMusicSection("Trending now", hot))
        }
    }

/** The combined search: titled sections (top result, songs, channels, albums, playlists, videos...), each with "See all". */
@Composable
internal fun YouTubeMusicSections(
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
internal fun YouTubeMusicResults(
    load: suspend () -> YouTubeMusicPage,
    onCollection: (YouTubeMusicResult.Collection) -> Unit,
    bottomPadding: Int,
    showHero: Boolean = false,
    browseTitle: String? = null,
    onSaved: (() -> Unit)? = null,
    /** true: a playlist/album/channel list: tapping queues the rest of it (and its later pages). false: radio. */
    playlistMode: Boolean = false,
    initialPage: YouTubeMusicPage? = null,
) {
    val playback = LocalVm.current.playback
    val source = LocalVm.current.youtubeMusic
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(initialPage) }
    var error by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        if (retry == 0 && page != null) return@LaunchedEffect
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
    val tracks = remember(results, showHero, playlistMode) {
        if (showHero || playlistMode) results.songTracks() else emptyList()
    }
    val next = page?.loadMore
    val loadNext: () -> Unit = {
        if (next != null && !loadingMore) {
            error = false
            loadingMore = true
            scope.launch {
                try {
                    val more = next()
                    page = withContext(Dispatchers.Default) {
                        more.copy(results = (results + more.results).distinctBy { it.key })
                    }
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
    // Request the next page about a screen before the end so fast scrolling has results to show.
    val nearEnd by remember { derivedStateOf {
        val layout = listState.layoutInfo
        val visible = layout.visibleItemsInfo
        val last = visible.lastOrNull()?.index ?: return@derivedStateOf false
        last >= layout.totalItemsCount - visible.size.coerceAtLeast(6)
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
            YtHero(hero.track, playback.current?.id == hero.track.id && playback.isPlaying, { menuFor = hero.track }) { playback.playFrom(tracks, hero.track, "YouTube") }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Songs", style = Ty.headlineSm, color = YT.text, modifier = Modifier.weight(1f))
            }
        }
        items(
            if (hero != null && showHero) results.drop(1) else results,
            key = { it.key },
            contentType = { it is YouTubeMusicResult.Song },
        ) { result ->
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
                            playback.play(tracks, tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0), "YouTube", refill = pager)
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
internal fun YtChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) YT.text else YT.chip)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Ty.labelLg, color = if (selected) M.surface else YT.text, maxLines = 1) }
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
internal fun YtSongRow(t: Track, current: Boolean, playing: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(t, 52.dp, 4.dp, crossfade = false)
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
            val isFav = vm.isFavSong(t)
            SheetAction(if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (isFav) "Remove from Favourites" else "Add to Favourites") { vm.toggleFavSong(t); onClose() }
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
