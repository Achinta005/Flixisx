package com.muxics.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: Vm by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // App is always dark: force light status/nav bar icons regardless of the phone's light/dark mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { MuxicsTheme { CompositionLocalProvider(LocalVm provides vm) { Root() } } }
    }

    /** Pre-Android 12: enter Picture-in-Picture when the user presses Home while a video page is playing. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && PipState.active && vm.playback.isPlaying)
            enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build())
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipState.inPip = isInPictureInPictureMode
    }

    /** Coming back to the app (e.g. after adding music from desktop): pull fresh data silently. */
    override fun onResume() {
        super.onResume()
        vm.refresh(silent = true)
        if (vm.authed) vm.checkUpdate()
    }
}

private data class TabDef(val route: Route, val label: String, val icon: ImageVector)
private val tabs = listOf(
    TabDef(Route.Home, "Home", Icons.Outlined.Home), TabDef(Route.Search, "Search", Icons.Outlined.Search),
    TabDef(Route.Library, "Library", Icons.Outlined.VideoLibrary), TabDef(Route.Playlists, "Playlists", Icons.Outlined.PlaylistPlay),
    TabDef(Route.Settings, "Settings", Icons.Outlined.Settings),
)
private val activeIcons = mapOf<Route, ImageVector>(
    Route.Home to Icons.Filled.Home, Route.Search to Icons.Filled.Search, Route.Library to Icons.Filled.VideoLibrary,
    Route.Playlists to Icons.Filled.PlaylistPlay, Route.Settings to Icons.Filled.Settings,
)
private val tabRoutes = tabs.map { it.route }

@Composable
private fun Root() {
    val vm = LocalVm.current
    if (!vm.authed) { LoginScreen(vm); return }
    val nav = remember { Nav() }
    val flixNav = remember { FlixNav() }   // kept here so Movies keeps its place while Music is showing
    var req by remember { mutableStateOf<Req?>(null) }
    val ui = remember { Ui { req = it } }
    // Android 13+ needs a runtime permission for playback and offline download notifications.
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) }

    // Every time a page opens (tab, playlist, folder, search…) fetch fresh data in the background.
    val route = nav.top
    var firstRoute by remember { mutableStateOf(true) }
    LaunchedEffect(route) { if (firstRoute) firstRoute = false else vm.refreshIfStale() }

    // Keep the screen awake while music or video is actively playing; clear on pause/stop.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isPlaying = vm.playback.isPlaying
    DisposableEffect(isPlaying) {
        val window = (ctx as? android.app.Activity)?.window
        if (isPlaying) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    BackHandler(enabled = vm.showPlayer) { vm.showPlayer = false }
    BackHandler(enabled = vm.appMode == AppMode.MUSIC && !vm.showPlayer && nav.canGoBack()) { nav.back() }

    CompositionLocalProvider(LocalUi provides ui) {
      Box(Modifier.fillMaxSize().background(M.surface)) {
        // The page crossfades between Music and Movies while the header (and its switcher pill) stays put and slides.
        Crossfade(targetState = vm.appMode, animationSpec = tween(280), label = "mode") { mode ->
          if (mode == AppMode.VIDEO) {
            Box(Modifier.fillMaxSize()) { FlixRoot(flixNav, onUpload = { vm.uploadKind = 1; vm.appMode = AppMode.MUSIC; nav.go(Route.Upload) }); SheetHost(req) { req = null } }
          } else
        Box(Modifier.fillMaxSize().background(M.surface)) {
            val r = nav.top
            AnimatedContent(
                targetState = r, label = "page",
                transitionSpec = {
                    val toTab = targetState in tabRoutes
                    when {
                        toTab && initialState in tabRoutes -> fadeIn(tween(140)) togetherWith fadeOut(tween(90))
                        nav.forward -> (slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(200))) togetherWith fadeOut(tween(120))
                        else -> fadeIn(tween(160)) togetherWith (slideOutHorizontally(tween(200)) { it / 5 } + fadeOut(tween(140)))
                    }
                },
            ) { page ->
                Box(Modifier.fillMaxSize().background(M.surface)) {
                    when (page) {
                        Route.Home -> HomeScreen(nav); Route.Library -> LibraryScreen(nav); Route.Playlists -> PlaylistsScreen(nav); Route.Settings -> SettingsScreen(onUpload = { nav.go(Route.Upload) })
                        Route.Upload -> UploadScreen(nav); Route.Search -> SearchScreen(nav); Route.Favourites -> FavouritesScreen(nav)
                        is Route.HomeMusicResults -> HomeMusicResultsScreen(page, nav)
                        is Route.YouTubeCollection -> YouTubeMusicCollectionScreen(page.collection, nav)
                        is Route.Playlist -> PlaylistDetailScreen(page.id, nav); is Route.Folder -> FolderDetailScreen(page.id, nav); is Route.Group -> GroupDetailScreen(page.kind, page.key, nav)
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter)) {
                ToastHost(Modifier.padding(bottom = 8.dp))
                if (vm.playback.current != null) MiniPlayer(onOpen = {
                    // A movie started from Movies opens in the video player, not the audio Now Playing screen.
                    val c = vm.playback.current
                    if (c?.kind == "video") { vm.appMode = AppMode.VIDEO; flixNav.go(FlixRoute.Player(c.id)) } else vm.showPlayer = true
                }, modifier = Modifier.padding(bottom = 8.dp))
                if (r in tabRoutes || r == Route.Upload) BottomBar(nav)
            }
            AnimatedVisibility(vm.showPlayer, enter = slideInVertically { it }, exit = slideOutVertically { it }) { NowPlayingScreen { vm.showPlayer = false } }
            // toasts / sheets must sit above the full-screen player too
            if (vm.showPlayer) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp)) { ToastHost() }
            SheetHost(req) { req = null }
        }
        }
        UpdateDialog()
        // Fixed switcher on every tab (Settings is shared by both sides, so it has no switcher).
        val movieTab = flixNav.top.rootTab
        val showHeader = if (vm.appMode == AppMode.MUSIC) {
            nav.top in tabRoutes && nav.top != Route.Settings && !vm.showPlayer
        } else {
            movieTab in flixTabs && movieTab != FlixRoute.Settings
        }
        androidx.compose.animation.AnimatedVisibility(showHeader, Modifier.align(Alignment.TopStart), enter = fadeIn(tween(180)), exit = fadeOut(tween(120))) {
            val isMusicHome = vm.appMode == AppMode.MUSIC && nav.top == Route.Home
            AppHeader(
                actionIcon = if (isMusicHome) Icons.Outlined.CloudUpload else Icons.Outlined.Settings,
                actionLabel = if (isMusicHome) "Upload" else "Settings",
            ) {
                when {
                    isMusicHome -> nav.go(Route.Upload)
                    vm.appMode == AppMode.MUSIC -> nav.tab(Route.Settings)
                    else -> flixNav.tab(FlixRoute.Settings)
                }
            }
        }
      }
    }
}

@Composable
private fun BottomBar(nav: Nav) {
    val items = tabs.map { DockItem(it.label, it.icon, activeIcons[it.route] ?: it.icon) }
    GlassDock(items, tabs.indexOfFirst { it.route == nav.top }) { nav.tab(tabs[it].route) }
}
