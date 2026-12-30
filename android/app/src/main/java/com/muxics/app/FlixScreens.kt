@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.muxics.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

// ── Navigation ────────────────────────────────────────────────────────────
sealed interface FlixRoute {
    data object Home : FlixRoute
    data object Discover : FlixRoute
    data object Watchlist : FlixRoute
    data object Categories : FlixRoute
    data object Settings : FlixRoute
    data class Category(val folderId: String) : FlixRoute
    data class Player(val videoId: String) : FlixRoute
}

class FlixNav {
    val stack = mutableStateListOf<FlixRoute>(FlixRoute.Home)
    val top: FlixRoute get() = stack.last()
    var forward = true; private set
    fun go(r: FlixRoute) { if (top != r) { forward = true; stack.add(r) } }
    /** Swap the current page for another (e.g. next video from "More like this") so Back/minimize skips the one it replaced. */
    fun replaceTop(r: FlixRoute) { if (top != r) { forward = true; stack[stack.lastIndex] = r } }
    fun tab(r: FlixRoute) { forward = true; stack.clear(); stack.add(r) }
    fun back(): Boolean { if (stack.size > 1) { forward = false; stack.removeAt(stack.lastIndex); return true }; return false }
}

val flixTabs = listOf(FlixRoute.Home, FlixRoute.Discover, FlixRoute.Watchlist, FlixRoute.Categories, FlixRoute.Settings)
internal val FlixRoute.rootTab: FlixRoute
    get() = if (this is FlixRoute.Category) FlixRoute.Categories else this
internal val flixBottomPad = 200.dp

// ── Shared bits ───────────────────────────────────────────────────────────
private val thumbPalette = listOf(
    listOf(Color(0xFF3B0A8F), Color(0xFFDB2777)), listOf(Color(0xFF0E7490), Color(0xFF3B0A8F)),
    listOf(Color(0xFF9D174D), Color(0xFFB45309)), listOf(Color(0xFF1E3A8A), Color(0xFF0891B2)),
)

/** Video thumbnail: server cover art if the file has one, otherwise a deterministic cinematic gradient. */
@Composable
fun FlixThumb(t: Track, modifier: Modifier = Modifier, radius: Dp = 16.dp) {
    val vm = LocalVm.current
    val pal = thumbPalette[t.id.hashCode().mod(thumbPalette.size)]
    Box(modifier.clip(RoundedCornerShape(radius)).background(Brush.linearGradient(pal)), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Movie, null, tint = Color.White.copy(alpha = .35f), modifier = Modifier.size(32.dp))
        if (t.hasCover) AsyncImage(model = vm.api.artworkUrl(t), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun ProgressStrip(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).background(M.high)) { Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(3.dp).background(M.secondary)) }
}

private val Scrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))
internal fun runtime(sec: Int) = if (sec >= 3600) "${sec / 3600}h ${sec % 3600 / 60}m" else "${sec / 60}m"

/** Poster card with title, runtime and optional progress; used by grids and rows. */
@Composable
private fun PosterCard(t: Track, modifier: Modifier, onClick: () -> Unit) {
    val vm = LocalVm.current
    val p = vm.vprogress[t.id] ?: 0f
    Box(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        FlixThumb(t, Modifier.matchParentSize(), 16.dp)
        Box(Modifier.matchParentSize().background(Scrim))
        if (t.shared) Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(4.dp),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.People, "Shared", tint = Color.White, modifier = Modifier.size(14.dp)) }
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp).padding(bottom = if (p > 0f) 3.dp else 0.dp)) {
            Text(t.title, style = Ty.title.copy(fontSize = 13.sp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(runtime(t.duration), style = Ty.labelSm, color = M.outline)
        }
        if (!t.shared) VideoOptions(t, Modifier.align(Alignment.TopEnd))
        if (p > 0f) ProgressStrip(p, Modifier.align(Alignment.BottomStart))
    }
}

private fun TrackFolderName(vm: Vm, t: Track) = vm.videoFolders.firstOrNull { it.id == t.folderId }?.name ?: "Uncategorized"

@Composable
fun ModeSwitcher(modifier: Modifier = Modifier) {
    val vm = LocalVm.current
    val video = vm.appMode == AppMode.VIDEO
    // Springy slide with a hint of overshoot; icon/label colours fade with it instead of snapping.
    val offset by animateDpAsState(if (video) 92.dp else 0.dp, androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 420f), label = "pill")
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pillShape = RoundedCornerShape(50)
    // Glass switcher: translucent, light top sheen, hairline border, soft shadow; the active tab stays the brand gradient.
    Box(modifier.shadow(14.dp, pillShape, ambientColor = Color.Black, spotColor = Color.Black).clip(pillShape)
        .background(Brush.verticalGradient(listOf(Color(0xCC2E2E3C), Color(0xCC191923))))
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .35f), Color.White.copy(alpha = .06f))), pillShape).padding(3.dp)) {
        Box(Modifier.offset(x = offset).size(92.dp, 38.dp).clip(RoundedCornerShape(50)).background(M.gradient))
        Row {
            listOf(AppMode.MUSIC to ("Music" to Icons.Filled.MusicNote), AppMode.VIDEO to ("Movies" to Icons.Filled.Movie)).forEach { (m, li) ->
                val on = vm.appMode == m
                val c by androidx.compose.animation.animateColorAsState(if (on) Color.White else M.outline, tween(220), label = "tab")
                Row(Modifier.size(92.dp, 38.dp).clip(RoundedCornerShape(50)).clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                    if (vm.appMode != m) { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); vm.appMode = m }
                }, Arrangement.Center, Alignment.CenterVertically) {
                    Icon(li.second, null, tint = c, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(li.first, style = Ty.labelLg, color = c)
                }
            }
        }
    }
}

/** One header for both halves of the app (same height, same position) so switching Music ⇄ Movies reads as a transition. */
@Composable
fun AppHeader(actionIcon: ImageVector, actionLabel: String, modifier: Modifier = Modifier, onAction: () -> Unit) {
    Row(modifier.fillMaxWidth().drawBehind {
        // solid at the very top, fading out below the header so scrolled content dissolves instead of colliding with the glass pill
        val fade = 22.dp.toPx()
        drawRect(Brush.verticalGradient(0f to M.surface, 0.78f to M.surface, 1f to Color.Transparent, startY = 0f, endY = size.height + fade), size = androidx.compose.ui.geometry.Size(size.width, size.height + fade))
    }.statusBarsPadding().height(60.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(M.gradientDiag), contentAlignment = Alignment.Center) {
            Image(androidx.compose.ui.res.painterResource(R.drawable.ic_brand_mark), null, Modifier.fillMaxSize().padding(3.dp))
        }
        Spacer(Modifier.weight(1f)); ModeSwitcher(); Spacer(Modifier.weight(1f))
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onAction), contentAlignment = Alignment.Center) {
            Icon(actionIcon, actionLabel, tint = M.onVariant, modifier = Modifier.size(24.dp))
        }
    }
}

/** Where page content starts under [AppHeader]. */
@Composable
fun headerContentTop() = 64.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

// ── Root for video mode ───────────────────────────────────────────────────
@Composable
fun FlixRoot(nav: FlixNav, onUpload: () -> Unit) {
    val vm = LocalVm.current
    BackHandler(enabled = nav.stack.size > 1) { nav.back() }
    val r = nav.top
    Box(Modifier.fillMaxSize().background(M.surface)) {
        AnimatedContent(
            targetState = r, label = "flix",
            contentKey = { it.rootTab },
            transitionSpec = {
                if (targetState in flixTabs && initialState in flixTabs) fadeIn(tween(140)) togetherWith fadeOut(tween(90))
                else if (nav.forward) (slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(200))) togetherWith fadeOut(tween(120))
                else fadeIn(tween(160)) togetherWith (slideOutHorizontally(tween(200)) { it / 5 } + fadeOut(tween(140)))
            },
        ) { page ->
            Box(Modifier.fillMaxSize().background(M.surface)) {
                when (page) {
                    FlixRoute.Home -> FlixisxHomeScreen(nav)
                    FlixRoute.Discover -> FlixDiscoverScreen(nav)
                    FlixRoute.Watchlist -> FlixWatchlistScreen(nav)
                    FlixRoute.Categories, is FlixRoute.Category -> CategoryBrowser(nav, (page as? FlixRoute.Category)?.folderId, onUpload)
                    FlixRoute.Settings -> SettingsScreen(onUpload)
                    is FlixRoute.Player -> FlixPlayerScreen(page.videoId, nav)
                }
            }
        }
        if (r !is FlixRoute.Player) Column(Modifier.align(Alignment.BottomCenter)) {
            ToastHost(Modifier.padding(bottom = 8.dp))
            if (vm.playback.current != null) Box(Modifier.padding(bottom = 8.dp)) { FlixMiniPlayer(nav) }
            FlixBottomNav(nav)
        }
    }
}

@Composable
private fun FlixBottomNav(nav: FlixNav) {
    val items = listOf(
        DockItem("Home", Icons.Outlined.Home, Icons.Filled.Home), DockItem("Search", Icons.Outlined.Search, Icons.Filled.Search),
        DockItem("Library", Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary), DockItem("Categories", Icons.Outlined.Category, Icons.Filled.Category),
        DockItem("Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
    )
    // Same dock as the Music side so switching sections doesn't change the bar.
    GlassDock(items, flixTabs.indexOf(nav.top.rootTab)) { nav.tab(flixTabs[it]) }
}

/** Same glass mini-player as the Music side (it shows live video when a movie is playing); only the tap target differs. */
@Composable
private fun FlixMiniPlayer(nav: FlixNav) {
    val vm = LocalVm.current
    MiniPlayer(onOpen = {
        val t = vm.playback.current ?: return@MiniPlayer
        // A song started from Music opens the audio Now Playing screen, not the video player.
        if (t.kind == "video") nav.go(FlixRoute.Player(t.id)) else { vm.appMode = AppMode.MUSIC; vm.showPlayer = true }
    })
}

// ── Home ──────────────────────────────────────────────────────────────────
@Composable
fun FlixisxHomeScreen(nav: FlixNav) {
    val vm = LocalVm.current
    val sharedVideos = vm.shared.tracks.filter { it.kind == "video" }
    val videos = remember(vm.visibleVideos, sharedVideos) { (vm.visibleVideos + sharedVideos).distinctBy { it.id } }
    // First visit with an empty video library: pull it from Drive automatically.
    LaunchedEffect(vm.loaded) { if (vm.loaded && vm.visibleVideos.isEmpty()) vm.syncVideos(quiet = true) }
    val newest = remember(videos) { videos.sortedByDescending { it.createdAt } }
    val hero = newest.firstOrNull()
    val resume = videos.filter { (vm.vprogress[it.id] ?: 0f) in 0.01f..0.95f }
    val saved = videos.filter { it.id in vm.watchlist }
    fun open(t: Track, list: List<Track>) { vm.playback.playFrom(list, t, TrackFolderName(vm, t)); nav.go(FlixRoute.Player(t.id)) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = headerContentTop(), bottom = flixBottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (videos.isEmpty()) item {
            when {
                vm.driveConns.any { it.syncing } || vm.videoSyncing -> Column(
                    Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Finding videos in Google Drive", style = Ty.headlineSm, color = M.onSurface)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = M.secondary)
                }
                vm.driveConns.isEmpty() -> EmptyState(Icons.Outlined.Movie, "No videos yet", "Connect Google Drive to import your videos.", "Connect Drive") { nav.tab(FlixRoute.Settings) }
                else -> EmptyState(Icons.Outlined.Movie, "No videos yet", "New videos appear here after Drive sync.", "Sync now") { vm.syncVideos() }
            }
        }
        hero?.let { h ->
            item {
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).clickable { open(h, newest) }) {
                    FlixThumb(h, Modifier.matchParentSize(), 16.dp); Box(Modifier.matchParentSize().background(Scrim))
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Badge(TrackFolderName(vm, h), M.primary) }
                    if (!h.shared) VideoOptions(h, Modifier.align(Alignment.TopEnd))
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(h.title, style = Ty.headlineMd, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        GradientButton("Play", Icons.Filled.PlayArrow) { open(h, newest) }
                    }
                }
            }
        }
        if (vm.topVideoFolders.isNotEmpty()) item {
            FlixRow("Categories") {
                items(vm.topVideoFolders, key = { it.id }) { f ->
                    val tree = vm.videoFolderTree(f.id)
                    val cover = videos.firstOrNull { it.folderId in tree }
                    Box(Modifier.size(120.dp, 80.dp).clip(RoundedCornerShape(16.dp)).clickable { nav.go(FlixRoute.Category(f.id)) }) {
                        if (cover != null) FlixThumb(cover, Modifier.matchParentSize(), 16.dp) else Box(Modifier.matchParentSize().background(M.high))
                        Box(Modifier.matchParentSize().background(Scrim))
                        Text(f.name, style = Ty.labelLg, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp))
                    }
                }
            }
        }
        if (resume.isNotEmpty()) item {
            FlixRow("Continue Watching") {
                items(resume, key = { it.id }) { t ->
                    Box(Modifier.size(160.dp, 90.dp).clip(RoundedCornerShape(12.dp)).clickable { open(t, resume) }) {
                        FlixThumb(t, Modifier.matchParentSize(), 12.dp); Box(Modifier.matchParentSize().background(Scrim))
                        Text(runtime(t.duration), style = Ty.labelSm, color = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
                        ProgressStrip(vm.vprogress[t.id] ?: 0f, Modifier.align(Alignment.BottomStart))
                        if (!t.shared) VideoOptions(t, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
        if (newest.isNotEmpty()) item { PosterRow("New Arrivals", newest.take(15)) { open(it, newest) } }
        if (saved.isNotEmpty()) item { PosterRow("Watchlist", saved) { open(it, saved) } }
    }
}

@Composable
private fun FlixRow(title: String, content: LazyListScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(horizontal = 20.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun PosterRow(title: String, list: List<Track>, onOpen: (Track) -> Unit) = FlixRow(title) {
    items(list, key = { it.id }) { t -> PosterCard(t, Modifier.size(120.dp, 170.dp)) { onOpen(t) } }
}

// ── Discover (search) ─────────────────────────────────────────────────────
@Composable
fun FlixDiscoverScreen(nav: FlixNav) {
    val vm = LocalVm.current
    var q by rememberSaveable { mutableStateOf("") }
    val gridState = rememberLazyGridState()
    val query = q.trim()
    val results = vm.visibleVideos.filter { query.isEmpty() || it.title.contains(query, true) || it.artist.contains(query, true) }
    Column(
        Modifier.fillMaxSize().imePadding().padding(top = headerContentTop() + 8.dp).padding(horizontal = 16.dp),
    ) {
        MovieSearchBar(q) {
            q = it
            gridState.requestScrollToItem(0)
        }
        LazyVerticalGrid(
            GridCells.Fixed(2), Modifier.weight(1f), state = gridState,
            contentPadding = PaddingValues(top = 8.dp, bottom = flixBottomPad),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(results, key = { it.id }) { video ->
                PosterCard(video, Modifier.fillMaxWidth().height(200.dp)) {
                    vm.playback.playFrom(results, video, "Search")
                    nav.go(FlixRoute.Player(video.id))
                }
            }
        }
    }
}

@Composable
private fun MovieSearchBar(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(if (focused) M.secondary.copy(alpha = .72f) else M.outlineVariant, label = "Movie search border")
    val textStyle = Ty.bodyMd.copy(color = M.onSurface)

    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Search movies" },
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(M.secondary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        decorationBox = { input ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape)
                    .background(M.container).border(1.dp, border, CircleShape)
                    .padding(start = 14.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = if (focused) M.secondary else M.onVariant, modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    if (query.isEmpty()) Text("Search movies", style = textStyle, color = M.outline, maxLines = 1)
                    input()
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, "Clear search", tint = M.onVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}

// ── Watchlist ─────────────────────────────────────────────────────────────
@Composable
fun FlixWatchlistScreen(nav: FlixNav) {
    val vm = LocalVm.current
    var tab by rememberSaveable { mutableStateOf("All") }
    val all = vm.visibleVideos
    val list = when (tab) {
        "Watchlist" -> all.filter { it.id in vm.watchlist }
        "Downloaded" -> all.filter { vm.dl.isDone(it.id) }
        "Uncategorized" -> all.filter { it.folderId.isBlank() }
        else -> all
    }
    Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = Ty.headlineLg, color = M.onSurface); Spacer(Modifier.width(10.dp)); Badge("${list.size}")
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All", "Uncategorized", "Watchlist", "Downloaded")) { c -> Chip(c, tab == c) { tab = c } }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (tab) {
                    "Watchlist" -> EmptyState(Icons.Outlined.Movie, "No movies saved yet", "Tap + on any movie to keep it here.", "Browse movies") { tab = "All" }
                    "Downloaded" -> EmptyState(Icons.Outlined.Download, "Nothing downloaded", "Downloaded movies play without internet.")
                    "Uncategorized" -> EmptyState(Icons.Outlined.Folder, "No uncategorized videos", "Videos without a category appear here.")
                    else -> EmptyState(Icons.Outlined.Movie, "No videos yet", "Connected Drives are scanned automatically.", "Sync now") { vm.syncVideos() }
                }
            }
        } else LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, flixBottomPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { t ->
                val st = rememberSwipeToDismissBoxState(confirmValueChange = { if (tab == "Watchlist" && it != SwipeToDismissBoxValue.Settled) { vm.toggleWatchlist(t.id); true } else false })
                SwipeToDismissBox(st, modifier = Modifier.animateItem(), enableDismissFromStartToEnd = tab == "Watchlist", enableDismissFromEndToStart = tab == "Watchlist", backgroundContent = {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(M.errorContainer.copy(alpha = .6f)).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterEnd) { Icon(Icons.Outlined.Delete, "Remove", tint = M.onErrorContainer) }
                }) {
                    val p = vm.vprogress[t.id] ?: 0f
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(M.surface).clickable { vm.playback.playFrom(list, t, "Library"); nav.go(FlixRoute.Player(t.id)) }) {
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            FlixThumb(t, Modifier.size(80.dp, 56.dp), 8.dp); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Badge(TrackFolderName(vm, t), M.primary); Text(runtime(t.duration), style = Ty.labelMd, color = M.outline)
                                }
                            }
                            VideoOptions(t, overlay = false)
                        }
                        if (p > 0f) ProgressStrip(p)
                    }
                }
            }
        }
    }
}

@Composable
internal fun NewVideoCategoryDialog(vm: Vm, parentId: String?, onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    var name by rememberSaveable(parentId) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val parentPath = parentId?.let(vm::videoBreadcrumbs).orEmpty().joinToString(" / ") { it.name }
    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        containerColor = M.container,
        icon = { Icon(Icons.Outlined.CreateNewFolder, null, tint = M.secondary) },
        title = { Text(if (parentId == null) "New category" else "New subcategory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (parentPath.isNotEmpty()) Text(parentPath, style = Ty.labelMd, color = M.secondary)
                Field(name, { name = it.take(120); error = null }, "Category name")
                if (creating) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, style = Ty.bodyMd, color = M.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !creating && name.isNotBlank(), onClick = {
                creating = true
                vm.createVideoCategory(name.trim(), parentId) { result ->
                    creating = false
                    result.onSuccess(onCreated).onFailure { error = it.friendly() }
                }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onDismiss, enabled = !creating) { Text("Cancel") } },
    )
}

@Composable
internal fun VideoCategoryPicker(vm: Vm, selected: String?, error: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var parent by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val path = parent?.let(vm::videoBreadcrumbs).orEmpty()
    val choices = parent?.let(vm::childVideoFolders) ?: vm.topVideoFolders.sortedBy { it.name.lowercase() }
    if (creating) {
        NewVideoCategoryDialog(vm, parent, { creating = false }) { id -> creating = false; parent = id }
    } else Sheet(onDismiss) {
        Text("Choose a category", style = Ty.headlineSm, color = M.onSurface)
        Text(path.joinToString(" / ") { it.name }.ifEmpty { "Categories" }, style = Ty.labelMd, color = M.secondary)
        error?.let { Text(it, style = Ty.bodyMd, color = M.error) }
        if (path.isNotEmpty()) {
            SheetAction(Icons.Outlined.ArrowBack, "Up one level") { parent = path.dropLast(1).lastOrNull()?.id }
            GradientButton("Use ${path.last().name}", Icons.Outlined.Check, Modifier.fillMaxWidth()) { onPick(parent) }
        } else {
            SheetAction(if (selected == null) Icons.Outlined.Check else Icons.Outlined.Folder, "Uncategorized") { onPick(null) }
        }
        if (choices.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 288.dp)) {
            items(choices, key = { it.id }) { folder ->
                SheetAction(if (selected == folder.id) Icons.Outlined.Check else Icons.Outlined.Folder, folder.name) { parent = folder.id }
            }
        }
        SheetAction(Icons.Outlined.CreateNewFolder, if (parent == null) "New category" else "New subcategory") { creating = true }
    }
}

private enum class VideoOptionsPanel { Actions, Category, Rename, Omit, Delete }

@Composable
internal fun VideoOptions(video: Track, modifier: Modifier = Modifier, overlay: Boolean = true) {
    val vm = LocalVm.current
    val focusManager = LocalFocusManager.current
    var panel by rememberSaveable(video.id) { mutableStateOf<VideoOptionsPanel?>(null) }
    var error by remember(video.id) { mutableStateOf<String?>(null) }
    val close = { panel = null }

    IconButton(onClick = {
        focusManager.clearFocus()
        panel = VideoOptionsPanel.Actions
    }, modifier = modifier) {
        Box(
            Modifier.size(30.dp).clip(CircleShape)
                .then(if (overlay) Modifier.background(Color.Black.copy(alpha = .65f)) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.MoreVert, "Options for ${video.title}", tint = if (overlay) Color.White else M.onVariant)
        }
    }

    when (panel) {
        VideoOptionsPanel.Actions -> VideoActionsSheet(
            video = video,
            categoryName = TrackFolderName(vm, video),
            onCategory = {
                error = null
                panel = VideoOptionsPanel.Category
            },
            onRename = {
                error = null
                panel = VideoOptionsPanel.Rename
            },
            onOmit = { panel = VideoOptionsPanel.Omit },
            onDelete = { panel = VideoOptionsPanel.Delete },
            onDismiss = close,
        )
        VideoOptionsPanel.Category -> VideoCategoryPicker(vm, video.folderId.ifBlank { null }, error, { id ->
            vm.categorizeVideo(video, id) { result ->
                result.onSuccess { close() }.onFailure { error = it.friendly() }
            }
        }, onDismiss = close)
        VideoOptionsPanel.Rename -> {
            var newTitle by remember(video.id) { mutableStateOf(video.title) }
            var busy by remember(video.id) { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { if (!busy) close() },
                containerColor = M.container,
                title = { Text("Rename video", style = Ty.headlineSm, color = M.onSurface) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newTitle,
                            onValueChange = { newTitle = it; error = null },
                            singleLine = true,
                            enabled = !busy,
                            placeholder = { Text("Video title") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        )
                        error?.let { Text(it, style = Ty.labelMd, color = M.error) }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !busy && newTitle.trim().isNotEmpty() && newTitle.trim() != video.title,
                        onClick = {
                            busy = true
                            error = null
                            vm.renameTrack(video, newTitle) { result ->
                                busy = false
                                result.onSuccess { close() }.onFailure { error = it.friendly() }
                            }
                        },
                    ) { Text(if (busy) "Saving…" else "Save") }
                },
                dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Cancel") } },
            )
        }
        VideoOptionsPanel.Omit -> Confirm(
            title = "Omit this video?",
            body = "“${video.title}” will be hidden from Movies and future syncs. Its file stays in Google Drive.",
            confirm = "Omit video",
            onConfirm = { vm.omitVideo(video) },
            onDismiss = close,
        )
        VideoOptionsPanel.Delete -> Confirm(
            title = "Delete this video?",
            body = "“${video.title}” will be removed from Flixisx. You can undo right after.",
            confirm = "Delete video",
            onConfirm = { vm.deleteTrack(video) },
            onDismiss = close,
        )
        null -> Unit
    }
}

@Composable
private fun VideoActionsSheet(
    video: Track,
    categoryName: String,
    onCategory: () -> Unit,
    onRename: () -> Unit,
    onOmit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Sheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Video options", Modifier.weight(1f).semantics { heading() }, style = Ty.headlineSm, color = M.onSurface)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, "Close", tint = M.onVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlixThumb(video, Modifier.size(80.dp, 52.dp), radius = 10.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(video.title, style = Ty.title, color = M.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(categoryName, style = Ty.labelMd, color = M.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = M.container,
                border = BorderStroke(1.dp, M.outlineVariant.copy(alpha = .65f)),
            ) {
                Column {
                    VideoActionRow(Icons.Outlined.Folder, "Set category", accent = M.primary, onClick = onCategory)
                    HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = M.outlineVariant.copy(alpha = .65f))
                    VideoActionRow(Icons.Outlined.Edit, "Rename video", accent = M.secondary, onClick = onRename)
                    HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = M.outlineVariant.copy(alpha = .65f))
                    VideoActionRow(
                        Icons.Outlined.VisibilityOff, "Omit video", "Hide from Movies and future syncs",
                        accent = M.onVariant, onClick = onOmit,
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = M.outlineVariant.copy(alpha = .65f))
                    VideoActionRow(
                        Icons.Outlined.DeleteOutline, "Delete video", "Remove from Flixisx",
                        accent = M.error, titleColor = M.error, onClick = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoActionRow(
    icon: ImageVector,
    title: String,
    detail: String? = null,
    accent: Color,
    titleColor: Color = M.onSurface,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(accent.copy(alpha = .14f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Ty.title, color = titleColor)
            detail?.let { Text(it, style = Ty.labelMd, color = M.onVariant) }
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = M.outline, modifier = Modifier.size(18.dp))
    }
}
