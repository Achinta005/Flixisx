@file:OptIn(ExperimentalMaterial3Api::class, androidx.media3.common.util.UnstableApi::class)

package com.muxics.app

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private fun Activity?.immersive(on: Boolean) {
    val w = this?.window ?: return
    val c = WindowCompat.getInsetsController(w, w.decorView)
    if (on) { c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(WindowInsetsCompat.Type.systemBars()) }
    else c.show(WindowInsetsCompat.Type.systemBars())
}

/** Shared with MainActivity: lets the activity enter Picture-in-Picture when the user leaves while a video is on screen. */
object PipState {
    var active by mutableStateOf(false)   // the player page is showing
    var inPip by mutableStateOf(false)    // the activity is currently in a PiP window
}

private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private fun speedLabel(s: Float) = (if (s % 1f == 0f) s.toInt().toString() else s.toString()) + "x"

@Composable
fun FlixPlayerScreen(videoId: String, nav: FlixNav) {
    val vm = LocalVm.current; val pb = vm.playback
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val video = vm.visibleVideos.firstOrNull { it.id == videoId }
        ?: vm.shared.tracks.firstOrNull { it.kind == "video" && it.id == videoId }
    if (video == null) { LaunchedEffect(Unit) { nav.back() }; return }

    var sharing by remember { mutableStateOf(false) }
    if (sharing && !video.shared) SharePicker(ShareTarget("video", video.id, video.title)) { sharing = false }
    var fullscreen by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    var resolution by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var editingCategory by remember(videoId) { mutableStateOf(false) }
    var categoryError by remember(videoId) { mutableStateOf<String?>(null) }
    var omitting by remember(videoId) { mutableStateOf(false) }
    var outputSheet by remember { mutableStateOf(false) }
    var tracksSheet by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf(pb.exo.currentTracks) }
    var speed by remember { mutableFloatStateOf(1f) }
    var flash by remember { mutableStateOf<Int?>(null) }   // -1 / +1: double-tap seek feedback
    val pip = PipState.inPip

    fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26) activity?.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build())
    }
    // System bars hidden (and the cutout used) only in fullscreen; in portrait the video sits below the status bar / camera.
    LaunchedEffect(fullscreen) {
        activity.immersive(fullscreen)
        if (Build.VERSION.SDK_INT >= 28) activity?.window?.attributes = activity!!.window.attributes.apply {
            layoutInDisplayCutoutMode = if (fullscreen) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
    }
    // Auto-PiP when the user leaves the app while this page is playing (Android 12+; older versions use onUserLeaveHint).
    LaunchedEffect(pb.isPlaying) {
        if (Build.VERSION.SDK_INT >= 31) activity?.setPictureInPictureParams(android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).setAutoEnterEnabled(pb.isPlaying).build())
    }
    LaunchedEffect(videoId) {
        if (pb.current?.id != videoId) pb.playFrom(if (video.shared) listOf(video) else vm.visibleVideos.filter { it.folderId == video.folderId }.ifEmpty { listOf(video) }, video, "")
        vm.vprogress[videoId]?.takeIf { it in 0.01f..0.95f && video.duration > 0 }?.let { f ->
            if (video.shared) snapshotFlow { pb.current?.id }.first { it == videoId }
            pb.seekTo((f * video.duration * 1000).toLong())
        }
    }
    DisposableEffect(Unit) {
        PipState.active = true
        val l = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(s: androidx.media3.common.VideoSize) { resolution = if (s.height > 0) "${s.height}p" else null }
            override fun onTracksChanged(t: androidx.media3.common.Tracks) { tracks = t }
        }
        pb.exo.addListener(l); pb.exo.videoSize.let { if (it.height > 0) resolution = "${it.height}p" }
        onDispose {
            PipState.active = false
            pb.exo.removeListener(l); activity.immersive(false); pb.exo.setPlaybackSpeed(1f)
            if (Build.VERSION.SDK_INT >= 31) activity?.setPictureInPictureParams(android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (pb.durationMs > 0 && pb.current?.id == videoId) vm.saveProgress(videoId, pb.positionMs.toFloat() / pb.durationMs)
        }
    }
    LaunchedEffect(videoId) { while (true) { delay(5000); if (pb.durationMs > 0 && pb.current?.id == videoId) vm.saveProgress(videoId, pb.positionMs.toFloat() / pb.durationMs) } }
    LaunchedEffect(controls, touch, pb.isPlaying) { if (controls && pb.isPlaying) { delay(3500); controls = false } }
    LaunchedEffect(flash) { if (flash != null) { delay(600); flash = null } }
    fun exitFullscreen() { fullscreen = false; activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    fun seekBy(ms: Long) { pb.seekTo((pb.positionMs + ms).coerceIn(0, pb.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)); touch++ }
    BackHandler(enabled = fullscreen) { exitFullscreen() }

    Column(Modifier.fillMaxSize().background(if (fullscreen || pip) Color.Black else M.surface).then(if (fullscreen || pip) Modifier else Modifier.statusBarsPadding())) {
        // ── Viewport ──
        Box(
            Modifier.then(if (fullscreen || pip) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)).background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controls = !controls; touch++ },
                        onDoubleTap = { o ->
                            val step = vm.skipSeconds * 1000L
                            if (o.x < size.width / 2) { seekBy(-step); flash = -1 } else { seekBy(step); flash = 1 }
                            controls = true
                        },
                    )
                },
        ) {
            AndroidView(
                factory = { c -> PlayerView(c).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; player = pb.exo; setShutterBackgroundColor(android.graphics.Color.BLACK) } },
                update = { it.player = pb.exo }, modifier = Modifier.fillMaxSize(),
            )
            if (pb.buffering) CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp), color = M.secondary)
            flash?.let { d ->
                Box(Modifier.align(if (d < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 36.dp).size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(if (d < 0) Icons.Filled.Replay else Icons.Filled.FastForward, null, tint = Color.White, modifier = Modifier.size(26.dp))
                        Text("${vm.skipSeconds}s", style = Ty.labelSm, color = Color.White)
                    }
                }
            }
            val fade by androidx.compose.animation.core.animateFloatAsState(if (controls && !pip) 1f else 0f, tween(300), label = "ctl")
            if (fade > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade }.background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .65f), Color.Black.copy(alpha = .15f), Color.Black.copy(alpha = .75f))))) {
                // top: minimize (⌄) · title · PiP · more
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().then(if (fullscreen) Modifier.statusBarsPadding() else Modifier).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.KeyboardArrowDown, "Minimize", Color.White, 30.dp) { if (fullscreen) exitFullscreen() else nav.back() }
                    Text(video.title, style = Ty.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                    if (audioOf(tracks).size > 1 || textOf(tracks).isNotEmpty()) IconBtn(Icons.Outlined.Subtitles, "Audio and subtitles", Color.White) { tracksSheet = true; touch++ }
                    val outDev = rememberAudioOutput().active()
                    IconBtn(outDev?.kind?.icon ?: Icons.Outlined.Speaker, "Audio output", if (outDev != null && outDev.kind != AudioOut.Kind.SPEAKER) M.secondary else Color.White) { outputSheet = true; touch++ }
                    IconBtn(Icons.Outlined.PictureInPictureAlt, "Picture in picture", Color.White) { enterPip() }
                    IconBtn(Icons.Filled.MoreVert, "More", Color.White) { menu = true; touch++ }
                }
                // centre transport: prev · -skip · play/pause · +skip · next
                Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.SkipPrevious, "Previous", Color.White, 30.dp) { pb.prev(); touch++ }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clip(CircleShape).clickable { seekBy(-vm.skipSeconds * 1000L) }.padding(6.dp),
                    ) {
                        Icon(Icons.Filled.Replay, "Back ${vm.skipSeconds} seconds", tint = Color.White, modifier = Modifier.size(26.dp))
                        Text("${vm.skipSeconds}s", style = Ty.labelSm, color = M.secondary)
                    }
                    Box(Modifier.size(64.dp).clip(CircleShape).background(M.gradientDiag).clickable { pb.toggle(); touch++ }, contentAlignment = Alignment.Center) {
                        Icon(if (pb.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clip(CircleShape).clickable { seekBy(vm.skipSeconds * 1000L) }.padding(6.dp),
                    ) {
                        Icon(Icons.Filled.FastForward, "Forward ${vm.skipSeconds} seconds", tint = Color.White, modifier = Modifier.size(26.dp))
                        Text("${vm.skipSeconds}s", style = Ty.labelSm, color = M.secondary)
                    }
                    IconBtn(Icons.Filled.SkipNext, "Next", Color.White, 30.dp) { pb.next(); touch++ }
                }
                // bottom: scrubber, then time · speed · quality · fullscreen
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp)) {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    val dur = pb.durationMs.coerceAtLeast(1L)
                    val frac = drag ?: (pb.positionMs.toFloat() / dur)
                    Slider(
                        value = frac.coerceIn(0f, 1f), onValueChange = { drag = it; touch++ }, onValueChangeFinished = { drag?.let { pb.seekTo((it * dur).toLong()) }; drag = null },
                        colors = SliderDefaults.colors(thumbColor = M.secondary, activeTrackColor = M.secondary, inactiveTrackColor = Color.White.copy(alpha = .25f)),
                        modifier = Modifier.height(28.dp),
                    )
                    Row(Modifier.padding(horizontal = 4.dp).padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${fmtClock((frac * dur / 1000).toLong())} / ${fmtClock(dur / 1000)}", style = Ty.labelSm.copy(fontFeatureSettings = "tnum"), color = Color.White, modifier = Modifier.weight(1f))
                        Text(speedLabel(speed), style = Ty.labelMd, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .16f)).clickable { speed = speeds[(speeds.indexOf(speed) + 1) % speeds.size]; pb.exo.setPlaybackSpeed(speed); touch++ }.padding(horizontal = 12.dp, vertical = 6.dp))
                        resolution?.let { Badge(it) }
                        IconBtn(if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, "Fullscreen", Color.White) {
                            fullscreen = !fullscreen
                            activity?.requestedOrientation = if (fullscreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                    }
                }
            }
        }
        if (!fullscreen && !pip) VideoDetails(video, resolution, nav) { sharing = true }
    }
    if (outputSheet && !pip) AudioOutputSheet { outputSheet = false }
    if (tracksSheet && !pip) Sheet({ tracksSheet = false }) {
        val audio = audioOf(tracks); val text = textOf(tracks)
        fun pick(type: Int, g: androidx.media3.common.Tracks.Group?) {
            pb.exo.trackSelectionParameters = pb.exo.trackSelectionParameters.buildUpon().apply {
                if (g == null) setTrackTypeDisabled(type, true)
                else { setTrackTypeDisabled(type, false); setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0)) }
            }.build()
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Audio", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(bottom = 4.dp))
            if (audio.isEmpty()) Text("No audio tracks", style = Ty.bodyMd, color = M.outline)
            audio.forEach { g -> TrackRow(trackLabel(g), trackDetail(g), g.isSelected) { pick(androidx.media3.common.C.TRACK_TYPE_AUDIO, g) } }
            Text("Subtitles", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
            TrackRow("Off", null, text.none { it.isSelected }) { pick(androidx.media3.common.C.TRACK_TYPE_TEXT, null) }
            text.forEach { g -> TrackRow(trackLabel(g), trackDetail(g), g.isSelected) { pick(androidx.media3.common.C.TRACK_TYPE_TEXT, g) } }
            if (text.isEmpty()) Text("This video has no embedded subtitles", style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            Spacer(Modifier.height(8.dp))
        }
    }
    if (menu && !pip) Sheet({ menu = false }) {
        val saved = videoId in vm.watchlist
        Text(video.title, style = Ty.headlineSm, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp))
        SheetAction(Icons.Outlined.Speed, "Playback speed", "${speedLabel(speed)} · tap to change") {
            speed = speeds[(speeds.indexOf(speed) + 1) % speeds.size]; pb.exo.setPlaybackSpeed(speed)
        }
        SheetAction(Icons.Outlined.Subtitles, "Audio & subtitles", "${audioOf(tracks).firstOrNull { it.isSelected }?.let { trackLabel(it) } ?: "Default audio"} · ${textOf(tracks).firstOrNull { it.isSelected }?.let { trackLabel(it) } ?: "Subtitles off"}") { menu = false; tracksSheet = true }
        SheetAction(Icons.Outlined.Speaker, "Play on…", AudioOutput.active()?.name ?: "Audio output") { menu = false; outputSheet = true }
        SheetAction(Icons.Outlined.PictureInPictureAlt, "Picture in picture") { menu = false; enterPip() }
        if (!video.shared) {
            SheetAction(Icons.Outlined.Folder, "Set category") { menu = false; editingCategory = true }
            SheetAction(Icons.Outlined.VisibilityOff, "Omit video") { menu = false; omitting = true }
            SheetAction(if (saved) Icons.Filled.Check else Icons.Filled.Add, if (saved) "Remove from watchlist" else "Add to watchlist") { vm.toggleWatchlist(videoId); menu = false }
            SheetAction(Icons.Outlined.Download, "Download for offline") { vm.dl.download(listOf(videoId), "video") { vm.say("Download started") }; menu = false }
            if (vm.sharingAvailable) SheetAction(Icons.Outlined.Share, "Share") { sharing = true; menu = false }
        }
        SheetAction(Icons.Outlined.Info, "Resolution", resolution ?: "Unknown") { menu = false }
    }
    if (editingCategory && !pip) {
        VideoCategoryPicker(vm, video.folderId.ifBlank { null }, categoryError, { id ->
            categoryError = null
            vm.categorizeVideo(video, id) { result ->
                result.onSuccess { editingCategory = false }.onFailure { categoryError = it.friendly() }
            }
        }) { editingCategory = false }
    }
    if (omitting && !pip) {
        Confirm("Omit this video?", "This video will be hidden from Movies and future syncs. Its file stays in Google Drive.", "Omit video", {
            vm.omitVideo(video) { nav.back() }
        }) { omitting = false }
    }

}

private fun audioOf(t: androidx.media3.common.Tracks) = t.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO && it.length > 0 }
private fun textOf(t: androidx.media3.common.Tracks) = t.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_TEXT && it.length > 0 }

private fun trackLabel(g: androidx.media3.common.Tracks.Group): String {
    val f = g.getTrackFormat(0)
    val lang = f.language?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH).takeIf { n -> n.isNotBlank() } }
    return lang ?: f.label?.take(28) ?: "Track"
}

/** "Dolby Digital+ 5.1 Atmos · 768 kbps" for audio; "English (SDH)" style hint for subtitles. */
private fun trackDetail(g: androidx.media3.common.Tracks.Group): String? {
    val f = g.getTrackFormat(0)
    if (g.type == androidx.media3.common.C.TRACK_TYPE_TEXT) return f.label?.takeIf { it.contains("SDH", true) }?.let { "SDH / closed captions" }
    val codec = when (f.sampleMimeType) {
        "audio/eac3", "audio/eac3-joc" -> "Dolby Digital+"; "audio/ac3" -> "Dolby Digital"; "audio/true-hd" -> "Dolby TrueHD"
        "audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr" -> "DTS"; "audio/mp4a-latm" -> "AAC"; "audio/opus" -> "Opus"; "audio/mpeg" -> "MP3"; else -> null
    }
    val ch = when (f.channelCount) { 6 -> "5.1"; 8 -> "7.1"; 2 -> "Stereo"; 1 -> "Mono"; androidx.media3.common.Format.NO_VALUE -> null; else -> "${f.channelCount}ch" }
    val atmos = if (f.label?.contains("Atmos", true) == true || f.sampleMimeType == "audio/eac3-joc") "Atmos" else null
    val br = f.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
    val head = listOfNotNull(codec, ch, atmos).joinToString(" ")
    return listOfNotNull(head.ifBlank { null }, br).joinToString(" · ").ifBlank { null }
}

@Composable
private fun TrackRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) M.primaryContainer.copy(alpha = .25f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Ty.bodyLg, color = if (selected) M.secondary else M.onSurface)
            if (detail != null) Text(detail, style = Ty.labelSm, color = M.outline)
        }
        if (selected) Icon(Icons.Filled.Check, null, tint = M.secondary, modifier = Modifier.size(20.dp))
    }
}

/** 1:05:09 for long movies, 5:09 otherwise. */
fun fmtClock(sec: Long): String { val s = sec.coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

@Composable
private fun VideoDetails(v: Track, resolution: String?, nav: FlixNav, share: () -> Unit) {
    val vm = LocalVm.current
    var more by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    val folder = v.shareOwner?.name ?: vm.videoFolders.firstOrNull { it.id == v.folderId }?.name ?: "Library"
    val related = if (v.shared) emptyList() else vm.visibleVideos.filter { it.folderId == v.folderId && it.id != v.id }
    val saved = v.id in vm.watchlist
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(v.title, style = Ty.headlineMd, color = M.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (v.createdAt.length >= 4) Text(v.createdAt.take(4), style = Ty.labelMd, color = M.onVariant)
            Text("· ${if (v.duration >= 3600) "${v.duration / 3600}h ${v.duration % 3600 / 60}m" else "${v.duration / 60}m"} ·", style = Ty.labelMd, color = M.onVariant)
            Badge(folder, M.primary)
        }
        if (v.shared) {
            Text("Shared with you · ${v.shareRole} · Online only", style = Ty.bodyMd, color = M.onVariant)
            return@Column
        }
        val synopsis = "${v.album.takeIf { it != "Unknown Album" } ?: "From your ${folder} collection"}. ${v.artist.takeIf { it != "Unknown Artist" }?.let { "Featuring $it." } ?: ""} Streamed from your personal library."
        Text(synopsis, style = Ty.bodyMd, color = M.onVariant, maxLines = if (more) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        Text(if (more) "less" else "more", style = Ty.labelLg, color = M.secondary, modifier = Modifier.clickable { more = !more })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconBtn(if (saved) Icons.Filled.Check else Icons.Filled.Add, "Watchlist", if (saved) M.secondary else M.onSurface) { vm.toggleWatchlist(v.id) }
            IconBtn(if (vm.dl.isDone(v.id)) Icons.Filled.DownloadDone else Icons.Outlined.Download, "Download", M.onSurface) { vm.dl.download(listOf(v.id), "video") { vm.say("Download started") } }
            if (vm.sharingAvailable) IconBtn(Icons.Outlined.Share, "Share", M.onSurface, onClick = share)
        }
        TabRow(tab, containerColor = Color.Transparent, contentColor = M.primary, indicator = { TabRowDefaults.SecondaryIndicator(with(TabRowDefaults) { Modifier.tabIndicatorOffset(it[tab]) }, color = M.primary) }) {
            listOf("More Like This", "Details").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, Modifier.heightIn(min = 44.dp)) { Text(t, style = Ty.labelLg, color = if (tab == i) M.primary else M.outline) } }
        }
        if (tab == 0) {
            if (related.isEmpty()) Text("Nothing else in this folder yet.", style = Ty.bodyMd, color = M.outline)
            else LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(related, key = { it.id }) { r ->
                    Column(Modifier.width(140.dp).clip(RoundedCornerShape(12.dp)).clickable { vm.playback.playFrom(related, r, folder); nav.replaceTop(FlixRoute.Player(r.id)) }) {
                        FlixThumb(r, Modifier.fillMaxWidth().height(80.dp), 12.dp)
                        Text(r.title, style = Ty.labelLg, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.container).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Size" to fmtSize(v.size), "Resolution" to (resolution ?: "—"), "Codec" to v.mimeType, "Source folder" to folder).forEach { (k, x) ->
                Row { Text(k, style = Ty.labelMd, color = M.outline, modifier = Modifier.weight(1f)); Text(x, style = Ty.labelMd, color = M.onSurface) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
