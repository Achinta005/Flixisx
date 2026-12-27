@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player

@Composable
fun NowPlayingScreen(onClose: () -> Unit) {
    val vm = LocalVm.current; val pb = vm.playback; val ui = LocalUi.current
    val t = pb.current
    if (t == null) { LaunchedEffect(Unit) { onClose() }; return }
    var showQueue by remember { mutableStateOf(false) }
    var showOutput by remember { mutableStateOf(false) }
    var showYtMenu by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: if (pb.durationMs > 0) (pb.positionMs.toFloat() / pb.durationMs).coerceIn(0f, 1f) else 0f
    val shownMs = ((drag ?: frac) * pb.durationMs).toLong()
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF3B1A6B), M.surface, M.surface)))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Filled.KeyboardArrowDown, "Close", size = 30.dp, onClick = onClose)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PLAYING FROM", style = Ty.labelSm, color = M.onVariant)
                    Text(pb.sourceLabel.ifBlank { "Flix" }, style = Ty.labelLg, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (t.shared) Badge("Shared") else if (t.youtubeVideoId == null) IconBtn(Icons.Filled.MoreVert, "More") { ui.open(Req.TrackMenu(t)) }
                else IconBtn(Icons.Filled.MoreVert, "More") { showYtMenu = true }
            }
            Spacer(Modifier.weight(.6f))
            Cover(t, modifier = Modifier.fillMaxWidth().aspectRatio(1f), radius = 28.dp)
            Spacer(Modifier.weight(.6f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = Ty.headlineMd, color = M.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val subtitle = if (t.album.isBlank()) t.artist else "${t.artist} · ${t.album}"
                    Text(subtitle, style = Ty.bodyMd, color = M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!t.shared && t.youtubeVideoId == null) IconBtn(Icons.Outlined.PlaylistAdd, "Add to playlist", M.secondary) { ui.open(Req.AddToPlaylist(listOf(t))) }
            }
            Spacer(Modifier.height(10.dp))
            Slider(
                value = frac, onValueChange = { drag = it }, onValueChangeFinished = { drag?.let { pb.seekTo((it * pb.durationMs).toLong()) }; drag = null },
                colors = SliderDefaults.colors(thumbColor = M.secondary, activeTrackColor = M.secondary, inactiveTrackColor = M.highest),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(fmtTime(shownMs / 1000), style = Ty.labelMd, color = M.onVariant); Spacer(Modifier.weight(1f))
                Text("-" + fmtTime(((pb.durationMs - shownMs) / 1000).coerceAtLeast(0)), style = Ty.labelMd, color = M.onVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Filled.Shuffle, "Shuffle", if (pb.shuffle) M.secondary else M.onVariant, 24.dp, pb::toggleShuffle)
                IconBtn(Icons.Filled.SkipPrevious, "Previous", size = 32.dp, onClick = pb::prev)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(CircleShape).clickable {
                        pb.seekTo((pb.positionMs - vm.skipSeconds * 1000L).coerceAtLeast(0L))
                    }.padding(4.dp),
                ) {
                    Icon(Icons.Filled.Replay, "Back ${vm.skipSeconds} seconds", tint = M.onSurface, modifier = Modifier.size(22.dp))
                    Text("${vm.skipSeconds}s", style = Ty.labelSm, color = M.secondary)
                }
                Box(Modifier.size(68.dp).clip(CircleShape).background(M.gradient).clickable { pb.toggle() }, contentAlignment = Alignment.Center) {
                    if (pb.buffering) CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                    else Icon(if (pb.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = Color.White, modifier = Modifier.size(36.dp))
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(CircleShape).clickable {
                        val max = pb.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
                        pb.seekTo((pb.positionMs + vm.skipSeconds * 1000L).coerceIn(0L, max))
                    }.padding(4.dp),
                ) {
                    Icon(Icons.Filled.FastForward, "Forward ${vm.skipSeconds} seconds", tint = M.onSurface, modifier = Modifier.size(22.dp))
                    Text("${vm.skipSeconds}s", style = Ty.labelSm, color = M.secondary)
                }
                IconBtn(Icons.Filled.SkipNext, "Next", size = 32.dp, onClick = pb::next)
                IconBtn(if (pb.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Repeat", if (pb.repeat == Player.REPEAT_MODE_OFF) M.onVariant else M.secondary, 24.dp, pb::cycleRepeat)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                OutputPill { showOutput = true }
                SoftButton("Queue · ${pb.queue.size}", Icons.Outlined.QueueMusic) { showQueue = true }
            }
        }
    }
    if (showYtMenu) YoutubeActionSheet(t) { showYtMenu = false }
    if (showQueue) QueueSheet { showQueue = false }
    if (showOutput) AudioOutputSheet { showOutput = false }
}

@Composable
private fun QueueSheet(onClose: () -> Unit) {
    val pb = LocalVm.current.playback
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = M.low, dragHandle = { BottomSheetDefaults.DragHandle(color = M.outlineVariant) }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp).heightIn(max = 620.dp)) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Up next", style = Ty.headlineSm, color = M.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = pb::clearUpcoming) { Text("Clear", color = M.secondary, style = Ty.labelLg) }
            }
            ReorderList(pb.queue, { it.id }, 64.dp, Modifier.weight(1f, fill = false), PaddingValues(bottom = 16.dp), onMove = pb::move) { t, i, handle ->
                TrackRow(t, playing = i == pb.index && pb.isPlaying, dragHandle = handle, onClick = { pb.jump(i) }, onMore = { pb.removeAt(i) })
            }
        }
    }
}
