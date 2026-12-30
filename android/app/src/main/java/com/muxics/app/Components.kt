@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.muxics.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.foundation.lazy.items

val LocalVm = staticCompositionLocalOf<Vm> { error("no Vm") }

private val coverPalette = listOf(
    listOf(Color(0xFF6D28D9), Color(0xFFDB2777)), listOf(Color(0xFF0E7490), Color(0xFF6D28D9)),
    listOf(Color(0xFFBE185D), Color(0xFFF59E0B)), listOf(Color(0xFF1D4ED8), Color(0xFF22D3EE)),
    listOf(Color(0xFF047857), Color(0xFF0EA5E9)), listOf(Color(0xFF7C3AED), Color(0xFF22D3EE)),
)

/** Album art with a deterministic gradient fallback (also shown while loading / when there's no embedded art). */
@Composable
fun Cover(t: Track?, size: Dp? = null, radius: Dp = 12.dp, modifier: Modifier = Modifier, crossfade: Boolean = true) {
    val api = LocalVm.current.api
    val context = LocalContext.current
    val model = remember(api, t, context, crossfade) {
        val artwork = t?.let(api::artworkUrl)
        when {
            crossfade || artwork == null -> artwork
            artwork is ImageRequest -> artwork.newBuilder().crossfade(false).build()
            else -> ImageRequest.Builder(context).data(artwork).crossfade(false).build()
        }
    }
    val pal = coverPalette[(t?.id?.hashCode() ?: 0).mod(coverPalette.size)]
    val base = (if (size != null) modifier.size(size) else modifier).clip(RoundedCornerShape(radius))
    Box(base.background(Brush.linearGradient(pal)), contentAlignment = Alignment.Center) {
        Icon(if (t?.kind == "video") Icons.Filled.Movie else Icons.Filled.MusicNote, null, tint = Color.White.copy(alpha = .75f), modifier = Modifier.fillMaxSize(.42f))
        if (model != null) {
            AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** 2×2 mosaic used for playlist covers. */
@Composable
fun Mosaic(ids: List<String>, modifier: Modifier = Modifier, radius: Dp = 16.dp, urls: List<String> = emptyList()) {
    val vm = LocalVm.current
    val tr = ids.mapNotNull { vm.trackById(it) }
    // Library covers first, then the artwork of YouTube songs (their thumbnails come from the server).
    val remote = urls.take((4 - tr.size).coerceAtLeast(0))
    val total = tr.size + remote.size
    // Fewer than four covers: a 2×2 grid would be mostly empty tiles, so show the first cover full-size.
    if (total in 1..3) {
        if (tr.isNotEmpty()) Cover(tr[0], radius = radius, modifier = modifier)
        else coil.compose.AsyncImage(model = remote[0], contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = modifier.clip(RoundedCornerShape(radius)).background(M.high))
        return
    }
    Column(modifier.clip(RoundedCornerShape(radius)).background(M.high)) {
        for (r in 0..1) Row(Modifier.weight(1f)) { for (c in 0..1) {
            val i = r * 2 + c
            val t = tr.getOrNull(i)
            val u = remote.getOrNull(i - tr.size)
            if (t != null) Cover(t, radius = 0.dp, modifier = Modifier.weight(1f).fillMaxHeight())
            else if (u != null) coil.compose.AsyncImage(model = u, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight().background(M.container))
            else Box(Modifier.weight(1f).fillMaxHeight().background(M.container), contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, tint = M.outlineVariant, modifier = Modifier.size(18.dp)) }
        } }
    }
}

@Composable
fun Equalizer(color: Color = M.secondary, modifier: Modifier = Modifier) {
    val tr = rememberInfiniteTransition(label = "eq")
    val hs = listOf(450, 650, 550).mapIndexed { i, d -> tr.animateFloat(.25f, 1f, infiniteRepeatable(tween(d, easing = LinearEasing), RepeatMode.Reverse, StartOffset(i * 120)), label = "b$i") }
    Row(modifier.height(16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        hs.forEach { h -> Box(Modifier.width(3.dp).fillMaxHeight(h.value).clip(RoundedCornerShape(2.dp)).background(color)) }
    }
}

@Composable
fun GradientButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, enabled: Boolean = true, compact: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = if (compact) 40.dp else 48.dp).clip(RoundedCornerShape(50)).background(if (enabled) M.gradient else Brush.horizontalGradient(listOf(M.high, M.high)))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = if (compact) 14.dp else 22.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Ty.labelLg, color = if (enabled) Color.White else M.outline)
    }
}

@Composable
fun SoftButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, danger: Boolean = false, compact: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = if (compact) 40.dp else 48.dp).clip(RoundedCornerShape(50)).background(if (danger) M.errorContainer.copy(alpha = .55f) else M.high).clickable(onClick = onClick).padding(horizontal = if (compact) 14.dp else 20.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = if (danger) M.onErrorContainer else M.onSurface, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Ty.labelLg, color = if (danger) M.onErrorContainer else M.onSurface)
    }
}

@Composable
fun IconBtn(icon: ImageVector, desc: String, tint: Color = M.onSurface, size: Dp = 24.dp, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Icon(icon, desc, tint = tint, modifier = Modifier.size(size)) }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) M.onSurface else M.high).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) { Text(text, style = Ty.labelLg, color = if (selected) M.surface else M.onSurface) }
}

@Composable
fun Badge(text: String, color: Color = M.secondary) {
    Text(text, style = Ty.labelSm, color = color, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = .14f)).padding(horizontal = 6.dp, vertical = 1.dp))
}

@Composable
fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
        if (action != null) Text(action, style = Ty.labelMd, color = M.secondary, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(8.dp))
    }
}

@Composable
fun ScreenTitle(title: String, sub: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Ty.headlineLg, color = M.onSurface)
            if (sub != null) Text(sub, style = Ty.labelMd, color = M.onVariant)
        }
        trailing()
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.Filled.ArrowBack, "Back", onClick = onBack)
        Text(title, style = Ty.headlineSm, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun TrackRow(
    t: Track, playing: Boolean = false, selectMode: Boolean = false, selected: Boolean = false,
    dragHandle: (@Composable () -> Unit)? = null, card: Boolean = false, onClick: () -> Unit, onLong: (() -> Unit)? = null, onMore: (() -> Unit)? = null,
) {
    val vm = LocalVm.current
    val cloud = t.youtubeVideoId == null
    val saved = cloud && vm.dl.isDone(t.id)
    // Server unreachable and no local copy: the song can't be played right now.
    val unavailable = cloud && vm.offline && !saved
    Row(
        Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) M.primaryContainer.copy(alpha = .28f) else if (card) M.container else Color.Transparent)
            .alpha(if (unavailable && !selectMode) .4f else 1f)
            .combinedClickable(onClick = { if (unavailable && !selectMode) vm.say("Not downloaded — connect to play this song", "error") else onClick() }, onLongClick = onLong).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dragHandle != null) dragHandle()
        if (selectMode) {
            Box(Modifier.padding(end = 10.dp).size(22.dp).clip(CircleShape).background(if (selected) M.secondaryContainer else Color.Transparent).border(2.dp, if (selected) M.secondaryContainer else M.outline, CircleShape), contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Filled.Check, null, tint = Color(0xFF00363E), modifier = Modifier.size(14.dp))
            }
        }
        Cover(t, 48.dp, 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = Ty.title, color = if (playing) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.youtubeVideoId != null) { YtMark(size = 13.dp); Spacer(Modifier.width(5.dp)) }
                Text(t.artist, style = Ty.labelMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (saved) Icon(Icons.Filled.DownloadDone, "Downloaded", tint = M.success, modifier = Modifier.padding(start = 6.dp).size(16.dp))
    else if (cloud && vm.dl.isWorking(t.id)) CircularProgressIndicator(progress = { vm.dl.progress[t.id] ?: 0f }, modifier = Modifier.padding(start = 6.dp).size(16.dp), strokeWidth = 2.dp, color = M.secondary)
    else if (cloud && !t.shared && !selectMode && t.kind != "video" && !vm.offline) IconBtn(Icons.Outlined.Download, "Download", M.onVariant, 20.dp) {
            vm.dl.download(listOf(t.id), ownerOfSong(t.id)) { n -> if (n < 0) vm.say("Waiting for Wi-Fi — change it in Settings", "error") }
        }
        if (playing) { Equalizer(modifier = Modifier.padding(horizontal = 8.dp)) }
        if (cloud || t.duration > 0) Text(fmtTime(t.duration.toLong()), style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(start = 6.dp))
        if (onMore != null && !selectMode) IconBtn(Icons.Filled.MoreVert, "More", M.onVariant, 20.dp, onMore) else Spacer(Modifier.width(8.dp))
    }
}

/** Glass-morphic now-playing strip: blurred album art as the "frosted" backdrop, white tint, light edge highlight, soft shadow. */
@Composable
fun MiniPlayer(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val vm = LocalVm.current; val pb = vm.playback
    val t = pb.current ?: return
    val shape = RoundedCornerShape(20.dp)
    val pal = coverPalette[t.id.hashCode().mod(coverPalette.size)]
    val frac = if (pb.durationMs > 0) (pb.positionMs.toFloat() / pb.durationMs).coerceIn(0f, 1f) else 0f
    // Swipe the strip left or right to stop playback and dismiss it.
    val dragX = remember(t.id) { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    val widthPx = with(androidx.compose.ui.platform.LocalDensity.current) { 360.dp.toPx() }
    Box(
        modifier.padding(horizontal = 10.dp).fillMaxWidth()
            .graphicsLayer { translationX = dragX.value; alpha = (1f - kotlin.math.abs(dragX.value) / (widthPx * 1.2f)).coerceIn(0f, 1f) }
            .pointerInput(t.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        swipeScope.launch {
                            if (kotlin.math.abs(dragX.value) > size.width * 0.3f) {
                                dragX.animateTo(if (dragX.value > 0) widthPx else -widthPx, tween(160))
                                pb.stop()
                            } else dragX.animateTo(0f, spring())
                        }
                    },
                    onDragCancel = { swipeScope.launch { dragX.animateTo(0f, spring()) } },
                ) { change, delta -> change.consume(); swipeScope.launch { dragX.snapTo(dragX.value + delta) } }
            }
            .shadow(18.dp, shape, ambientColor = pal[0], spotColor = pal[0])
            .clip(shape).clickable(onClick = onOpen)
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .55f), Color.White.copy(alpha = .08f), Color.White.copy(alpha = .22f))), shape),
    ) {
        // Backdrop: gradient fallback + heavily blurred cover (blur needs Android 12+, older versions just show the sharp-ish tint).
        Box(Modifier.matchParentSize().background(Brush.linearGradient(pal.map { it.copy(alpha = .75f) })))
        vm.api.artworkUrl(t)?.let { url ->
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().blur(36.dp).alpha(.9f))
        }
        // Frosted layer: dark wash for legibility + white sheen across the top.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .20f), Color.Black.copy(alpha = .38f)))))
        Column {
            Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (t.kind == "video") {
                    // Movie: keep the picture playing in the strip (same live surface as the Movies side) instead of a still thumbnail.
                    Box(Modifier.shadow(8.dp, RoundedCornerShape(12.dp)).size(92.dp, 52.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { c -> (android.view.LayoutInflater.from(c).inflate(R.layout.flix_texture_player, null) as androidx.media3.ui.PlayerView).apply { player = pb.exo } },
                            update = { it.player = pb.exo }, modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else Box(Modifier.shadow(8.dp, RoundedCornerShape(12.dp))) { Cover(t, 52.dp, 12.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = Ty.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, style = Ty.labelMd, color = Color.White.copy(alpha = .78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = .92f)).clickable { pb.toggle() }, contentAlignment = Alignment.Center) {
                    if (pb.buffering) CircularProgressIndicator(Modifier.size(22.dp), color = Color(0xFF13131A), strokeWidth = 2.dp)
                    else Icon(if (pb.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = Color(0xFF13131A), modifier = Modifier.size(28.dp))
                }
                IconBtn(Icons.Filled.SkipNext, "Next", Color.White, onClick = pb::next)
            }
            Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 9.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = .25f))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color.White))
            }
        }
    }
}

@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    val ts = LocalVm.current.toast
    val msg = ts.message ?: return
    val (icon, tint) = when (ts.kind) { "success" -> Icons.Filled.CheckCircle to M.success; "error" -> Icons.Filled.ErrorOutline to M.error; else -> Icons.Filled.Info to M.secondary }
    Row(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.highest).border(1.dp, M.outlineVariant, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 6.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
        Text(msg, style = Ty.bodyMd, color = M.onSurface, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        ts.action?.let { (label, fn) -> TextButton(onClick = { fn(); ts.dismiss() }) { Text(label, style = Ty.labelLg, color = M.secondary) } }
        if (ts.action == null) IconBtn(Icons.Filled.Close, "Dismiss", M.outline, 18.dp) { ts.dismiss() }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, cta: String? = null, onCta: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(M.primaryContainer.copy(alpha = .35f), M.tertiaryContainer.copy(alpha = .25f)))), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = M.primary, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = Ty.headlineSm, color = M.onSurface)
        Text(body, style = Ty.bodyMd, color = M.onVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (cta != null) { Spacer(Modifier.height(6.dp)); GradientButton(cta, onClick = onCta) }
    }
}

/** Dark bottom sheet with a title row. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = M.low, scrimColor = Color.Black.copy(alpha = .6f), dragHandle = { BottomSheetDefaults.DragHandle(color = M.outlineVariant) }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp), content = content)
    }
}

@Composable
fun SheetAction(icon: ImageVector, label: String, sub: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp)).background(if (danger) M.errorContainer.copy(alpha = .35f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) M.error else M.onVariant, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = Ty.bodyLg, color = if (danger) M.error else M.onSurface)
            if (sub != null) Text(sub, style = Ty.labelSm, color = if (danger) M.onErrorContainer else M.outline)
        }
    }
}

@Composable
fun Confirm(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = M.container, shape = RoundedCornerShape(24.dp),
        icon = { Box(Modifier.size(52.dp).clip(CircleShape).background(M.errorContainer.copy(alpha = .5f)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.DeleteOutline, null, tint = M.error) } },
        title = { Text(title, style = Ty.headlineSm, color = M.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        text = { Text(body, style = Ty.bodyMd, color = M.onVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(50)).background(M.danger).clickable { onConfirm(); onDismiss() }, contentAlignment = Alignment.Center) { Text(confirm, style = Ty.labelLg, color = Color.White) } },
        dismissButton = { Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(50)).background(M.high).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) { Text("Cancel", style = Ty.labelLg, color = M.onSurface) } },
    )
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, singleLine: Boolean = true, minLines: Int = 1) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = singleLine, minLines = minLines, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = M.secondary, unfocusedBorderColor = M.outlineVariant, focusedLabelColor = M.secondary, unfocusedLabelColor = M.outline, cursorColor = M.secondary, focusedTextColor = M.onSurface, unfocusedTextColor = M.onSurface, focusedContainerColor = M.container, unfocusedContainerColor = M.container),
    )
}

/** Glassmorphic floating surface: translucent obsidian, hairline border (blur is applied by callers on API 31+ backdrops). */
fun Modifier.glassSurface(radius: Dp = 16.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
        .background(Color(0xF015151F)).border(1.dp, M.onSurface.copy(alpha = 0.08f), shape)
}

data class DockItem(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val activeIcon: androidx.compose.ui.graphics.vector.ImageVector)

/**
 * Floating, translucent "glass" dock shared by Music and Movies: detached from the screen edges, rounded, see-through so the page
 * shows behind it, with a soft top sheen + hairline border. The selected tab gets a frosted pill.
 */
@Composable
fun GlassDock(items: List<DockItem>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val shape = RoundedCornerShape(34.dp)
    // A fade behind the dock: page content dissolves into the background before it reaches the dock, so it never collides with the labels.
    Box(modifier.fillMaxWidth().drawBehind {
        // drawn upward past the bounds, so the fade costs no layout height (no gap above the dock)
        val fade = 28.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, M.surface.copy(alpha = .85f), M.surface), startY = -fade, endY = size.height), topLeft = androidx.compose.ui.geometry.Offset(0f, -fade), size = androidx.compose.ui.geometry.Size(size.width, size.height + fade))
    }) {
      Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().height(68.dp)
                .shadow(20.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xF0262633), Color(0xF5171721))))
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .35f), Color.White.copy(alpha = .06f))), shape)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val tint by androidx.compose.animation.animateColorAsState(if (sel) M.secondary else M.outline, tween(180), label = "dockTint")
                val w by androidx.compose.animation.core.animateFloatAsState(if (sel) 2.3f else 1f, tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(.22f, 1f, .36f, 1f)), label = "dockW")
                val pillShape = RoundedCornerShape(50)
                Box(Modifier.weight(w).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier.height(48.dp).fillMaxWidth(if (sel) .94f else 1f).clip(pillShape)
                            .then(if (sel) Modifier.background(Brush.linearGradient(listOf(M.primary.copy(alpha = .20f), M.secondary.copy(alpha = .20f))), pillShape)
                                .border(1.dp, M.primary.copy(alpha = .35f), pillShape) else Modifier)
                            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                                if (!sel) { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); onSelect(i) }
                            },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (sel) it.activeIcon else it.icon, it.label, tint = tint, modifier = Modifier.size(22.dp))
                        androidx.compose.animation.AnimatedVisibility(sel) {
                            Text(it.label, style = Ty.labelSm, color = tint, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 5.dp))
                        }
                    }
                }
            }
        }
      }
    }
}

// ── Folder title fonts ────────────────────────────────────────────────────
val FolderFonts = listOf("default" to "Classic", "serif" to "Serif", "script" to "Script", "display" to "Display", "mono" to "Mono")

/** Title text style for a folder's chosen font key (unknown keys fall back to the base style). */
fun folderTitleStyle(base: androidx.compose.ui.text.TextStyle, key: String): androidx.compose.ui.text.TextStyle = when (key) {
    "serif" -> base.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    "script" -> base.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Cursive, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = base.fontSize * 1.15f)
    "display" -> base.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = androidx.compose.ui.text.font.FontWeight.Black, letterSpacing = androidx.compose.ui.unit.TextUnit(1f, androidx.compose.ui.unit.TextUnitType.Sp))
    "mono" -> base.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    else -> base
}

@Composable
fun FontPicker(sample: String, selected: String, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Title style", style = Ty.labelMd, color = M.onVariant)
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FolderFonts.size) { i ->
                val (key, label) = FolderFonts[i]
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (selected == key) M.onSurface else M.high).clickable { onPick(key) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(label, style = folderTitleStyle(Ty.labelLg, key), color = if (selected == key) M.surface else M.onSurface)
                }
            }
        }
        Text(sample, style = folderTitleStyle(Ty.headlineMd, selected), color = M.onSurface, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
