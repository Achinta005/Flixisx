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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
private val flixBottomPad = 200.dp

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
        if (t.hasCover) AsyncImage(model = vm.api.coverUrl(t.id, t.thumbV), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun ProgressStrip(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).background(M.high)) { Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(3.dp).background(M.secondary)) }
}

private val Scrim = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .85f)))
private fun runtime(sec: Int) = if (sec >= 3600) "${sec / 3600}h ${sec % 3600 / 60}m" else "${sec / 60}m"

/** Poster card with title, runtime and optional progress; used by grids and rows. */
@Composable
private fun PosterCard(t: Track, modifier: Modifier, onClick: () -> Unit) {
    val vm = LocalVm.current
    val p = vm.vprogress[t.id] ?: 0f
    Box(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        FlixThumb(t, Modifier.matchParentSize(), 16.dp)
        Box(Modifier.matchParentSize().background(Scrim))
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp).padding(bottom = if (p > 0f) 3.dp else 0.dp)) {
            Text(t.title, style = Ty.title.copy(fontSize = 13.sp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(runtime(t.duration), style = Ty.labelSm, color = M.outline)
        }
        if (p > 0f) ProgressStrip(p, Modifier.align(Alignment.BottomStart))
    }
}

private fun TrackFolderName(vm: Vm, t: Track) = vm.videoFolders.firstOrNull { it.id == t.folderId }?.name ?: "Library"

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
fun AppHeader(modifier: Modifier = Modifier, onProfile: () -> Unit) {
    Row(modifier.fillMaxWidth().drawBehind {
        // solid at the very top, fading out below the header so scrolled content dissolves instead of colliding with the glass pill
        val fade = 22.dp.toPx()
        drawRect(Brush.verticalGradient(0f to M.surface, 0.78f to M.surface, 1f to Color.Transparent, startY = 0f, endY = size.height + fade), size = androidx.compose.ui.geometry.Size(size.width, size.height + fade))
    }.statusBarsPadding().height(60.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(M.gradientDiag), contentAlignment = Alignment.Center) {
            Image(androidx.compose.ui.res.painterResource(R.drawable.ic_brand_mark), null, Modifier.fillMaxSize().padding(3.dp))
        }
        Spacer(Modifier.weight(1f)); ModeSwitcher(); Spacer(Modifier.weight(1f))
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onProfile), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Settings, "Settings", tint = M.onVariant, modifier = Modifier.size(24.dp)) }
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
                    FlixRoute.Categories -> FlixCategoriesScreen(nav)
                    FlixRoute.Settings -> SettingsScreen(onUpload)
                    is FlixRoute.Category -> FlixCategoryScreen(page.folderId, nav)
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
    val routes = listOf(FlixRoute.Home, FlixRoute.Discover, FlixRoute.Watchlist, FlixRoute.Categories, FlixRoute.Settings)
    val items = listOf(
        DockItem("Home", Icons.Outlined.Home, Icons.Filled.Home), DockItem("Search", Icons.Outlined.Search, Icons.Filled.Search),
        DockItem("Library", Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary), DockItem("Categories", Icons.Outlined.Category, Icons.Filled.Category),
        DockItem("Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
    )
    // Same dock as the Music side so switching sections doesn't change the bar.
    GlassDock(items, routes.indexOf(nav.top)) { nav.tab(routes[it]) }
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
    val videos = vm.visibleVideos
    // First visit with an empty video library: pull it from Drive automatically.
    LaunchedEffect(vm.loaded) { if (vm.loaded && vm.visibleVideos.isEmpty()) vm.syncVideos(quiet = true) }
    val newest = remember(videos) { videos.sortedByDescending { it.createdAt } }
    val hero = newest.firstOrNull()
    val resume = videos.filter { (vm.vprogress[it.id] ?: 0f) in 0.01f..0.95f }
    val saved = videos.filter { it.id in vm.watchlist }
    fun open(t: Track, list: List<Track>) { vm.playback.playFrom(list, t, TrackFolderName(vm, t)); nav.go(FlixRoute.Player(t.id)) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = headerContentTop(), bottom = flixBottomPad), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (videos.isEmpty()) item { EmptyState(Icons.Outlined.Movie, "No videos yet", "Connect your Google Drive in Settings and choose your video folders.") }
        hero?.let { h ->
            item {
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).clickable { open(h, newest) }) {
                    FlixThumb(h, Modifier.matchParentSize(), 16.dp); Box(Modifier.matchParentSize().background(Scrim))
                    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Badge(TrackFolderName(vm, h), M.primary); Badge("HD", M.secondary) }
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

// ── Category detail ───────────────────────────────────────────────────────
@Composable
fun FlixCategoryScreen(folderId: String, nav: FlixNav) {
    val vm = LocalVm.current
    val folder = vm.videoFolders.firstOrNull { it.id == folderId }
    var sub by rememberSaveable(folderId) { mutableStateOf<String?>(null) }   // null = this category and everything below it
    val subs = vm.childVideoFolders(folderId)
    val tree = remember(folderId, sub, vm.allFolders) { vm.videoFolderTree(sub ?: folderId) }
    val all = vm.visibleVideos.filter { it.folderId in tree }
    var sort by rememberSaveable { mutableStateOf("All") }
    val list = when (sort) {
        "Recent" -> all.sortedByDescending { it.createdAt }; "A–Z" -> all.sortedBy { it.title.lowercase() }
        "Duration" -> all.sortedByDescending { it.duration }; else -> all
    }
    val hours = all.sumOf { it.duration } / 3600.0
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Filled.ArrowBack, "Back") { nav.back() }
            Column(Modifier.weight(1f)) {
                Text(folder?.name ?: "Category", style = Ty.headlineMd, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${all.size} Movies · ${"%.1f".format(hours)} hours", style = Ty.labelMd, color = M.onVariant)
            }
        }
        if (subs.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("All sub-categories", sub == null) { sub = null } }
            items(subs, key = { it.id }) { f -> Chip(f.name, sub == f.id) { sub = f.id } }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All", "Recent", "A–Z", "Duration")) { c ->
                Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(50)).background(if (sort == c) M.gradient else Brush.horizontalGradient(listOf(M.high, M.high))).clickable { sort = c }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                    Text(c, style = Ty.labelLg, color = if (sort == c) Color.White else M.onSurface)
                }
            }
        }
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, flixBottomPad), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.id }) { t ->
                PosterCard(t, Modifier.fillMaxWidth().height(220.dp)) { vm.playback.playFrom(list, t, folder?.name ?: ""); nav.go(FlixRoute.Player(t.id)) }
            }
        }
    }
}

// ── Discover (search) ─────────────────────────────────────────────────────
@Composable
fun FlixDiscoverScreen(nav: FlixNav) {
    val vm = LocalVm.current
    var q by rememberSaveable { mutableStateOf("") }
    val res = vm.visibleVideos.filter { q.isBlank() || it.title.contains(q, true) || it.artist.contains(q, true) }
    Column(Modifier.fillMaxSize().padding(top = headerContentTop()).padding(horizontal = 16.dp)) {
        Text("Discover", style = Ty.headlineLg, color = M.onSurface, modifier = Modifier.padding(top = 16.dp, bottom = 12.dp))
        Field(q, { q = it }, "Search movies")
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(bottom = flixBottomPad), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(res, key = { it.id }) { t -> PosterCard(t, Modifier.fillMaxWidth().height(200.dp)) { vm.playback.playFrom(res, t, "Search"); nav.go(FlixRoute.Player(t.id)) } }
        }
    }
}

// ── Watchlist ─────────────────────────────────────────────────────────────
@Composable
fun FlixWatchlistScreen(nav: FlixNav) {
    val vm = LocalVm.current
    var tab by rememberSaveable { mutableStateOf("All") }
    val all = vm.visibleVideos
    val list = when (tab) { "Watchlist" -> all.filter { it.id in vm.watchlist }; "Downloaded" -> all.filter { vm.dl.isDone(it.id) }; else -> all }
    Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = Ty.headlineLg, color = M.onSurface); Spacer(Modifier.width(10.dp)); Badge("${list.size}")
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All", "Watchlist", "Downloaded")) { c -> Chip(c, tab == c) { tab = c } }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (tab) {
                    "Watchlist" -> EmptyState(Icons.Outlined.Movie, "No movies saved yet", "Tap + on any movie to keep it here.", "Browse movies") { tab = "All" }
                    "Downloaded" -> EmptyState(Icons.Outlined.Download, "Nothing downloaded", "Downloaded movies play without internet.")
                    else -> EmptyState(Icons.Outlined.Movie, "No movies yet", "Connect your Google Drive in Settings and choose your video folders.", "Sync now") { vm.syncVideos() }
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
                        }
                        if (p > 0f) ProgressStrip(p)
                    }
                }
            }
        }
    }
}

// ── Settings: unified page lives in Screens.kt (SettingsScreen)

/** "Google Drive · Videos" group; also embedded in the music-mode SettingsScreen. */
@Composable
fun VideoDriveSettings() {
    val vm = LocalVm.current
    var edit by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(vm.driveVideoFolder) }
    var clear by remember { mutableStateOf(false) }
    SettingsGroup("Videos") {
        SettingsRow(Icons.Outlined.Sync, "Sync Now", "Re-scan Drive for new videos", tint = M.secondary,
            trailing = { if (vm.loading || vm.videoSyncing) CircularProgressIndicator(Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp) else Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.syncVideos() }
        SettingsRow(Icons.Outlined.Image, "Thumbnail Cache", "Free space used by artwork", tint = M.secondary,
            trailing = { Text("Clear", style = Ty.labelLg, color = M.secondary) }) { clear = true }
    }
    if (edit) AlertDialog(
        onDismissRequest = { edit = false }, containerColor = M.container,
        title = { Text("Videos folder", style = Ty.headlineSm, color = M.onSurface) }, text = { Field(name, { name = it }, "Folder name") },
        confirmButton = { TextButton({ vm.setVideoFolder(name.trim().ifBlank { "Movie Archives" }); edit = false }) { Text("Save", color = M.secondary) } },
        dismissButton = { TextButton({ edit = false }) { Text("Cancel", color = M.onVariant) } },
    )
    if (clear) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Confirm("Clear thumbnail cache?", "Artwork will be downloaded again when needed.", "Clear", {
            coil.Coil.imageLoader(ctx).run { memoryCache?.clear(); diskCache?.clear() }; vm.say("Thumbnail cache cleared", "success")
        }) { clear = false }
    }
}

// ── Categories tab (sits where Music has Playlists, so the two bottom bars match) ──
@Composable
fun FlixCategoriesScreen(nav: FlixNav) {
    val vm = LocalVm.current
    var uploadDrive by remember { mutableStateOf<Vm.DriveConn?>(null) }
    uploadDrive?.let { VideoUploadDialog(vm, it) { uploadDrive = null } }
    val videos = vm.visibleVideos
    Column(Modifier.fillMaxSize().padding(top = headerContentTop())) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categories", style = Ty.headlineLg, color = M.onSurface); Spacer(Modifier.width(10.dp)); Badge("${vm.topVideoFolders.size}")
            Spacer(Modifier.weight(1f))
            IconBtn(Icons.Outlined.CloudUpload, "Upload videos to Drive") {
                val c = vm.driveConns.firstOrNull { it.canUpload && !it.needsReconnect } ?: vm.driveConns.firstOrNull { !it.needsReconnect }
                if (c == null) vm.say("Connect a Google Drive in Settings first", "info") else if (!c.canUpload) vm.say("Open Settings ▸ My Google Drives ▸ Allow uploads", "info") else uploadDrive = c
            }
        }
        if (vm.topVideoFolders.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(Icons.Outlined.Movie, "No categories yet", "Connect your Google Drive in Settings and choose your video folders.", "Sync now") { vm.syncVideos() }
        } else LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, flixBottomPad), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(vm.topVideoFolders, key = { it.id }) { f ->
                val tree = vm.videoFolderTree(f.id)
                val inFolder = videos.filter { it.folderId in tree }
                val cover = inFolder.firstOrNull { it.hasCover } ?: inFolder.firstOrNull()
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(16.dp)).clickable { nav.go(FlixRoute.Category(f.id)) }) {
                    if (cover != null) FlixThumb(cover, Modifier.matchParentSize(), 16.dp) else Box(Modifier.matchParentSize().background(M.high))
                    Box(Modifier.matchParentSize().background(Scrim))
                    Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                        Text(f.name, style = Ty.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${inFolder.size} movies", style = Ty.labelSm, color = Color.White.copy(alpha = .8f))
                    }
                }
            }
        }
    }
}
