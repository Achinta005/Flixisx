package com.muxics.app

import android.os.StatFs
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun OfflineSettingsCard() {
    val vm = LocalVm.current
    val dl = vm.dl
    val audio = vm.visibleTracks
    val estimate = remember(audio) { fmtSize(audio.sumOf { it.size }) }
    var confirmClear by remember { mutableStateOf(false) }
    SettingsSection("Offline & Downloads") {
        SettingsCard(inset = 16.dp, gap = 16.dp) {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline Mode", color = SettingsColors.text, style = SettingsType.title)
                OfflineOption(SettingsIcon.Cloud, "Off", "Stream on demand over network", dl.mode == OfflineMode.OFF) {
                    dl.updateMode(OfflineMode.OFF)
                }
                OfflineOption(SettingsIcon.Keep, "Selective", "Pin playlists & folders for offline playback", dl.mode == OfflineMode.SELECTIVE) {
                    dl.updateMode(OfflineMode.SELECTIVE)
                }
                OfflineOption(SettingsIcon.Download, "Full Library", "Est. $estimate download for all songs", dl.mode == OfflineMode.FULL) {
                    dl.updateMode(OfflineMode.FULL)
                }
            }
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Wifi, SettingsTone.Primary, "Wi-Fi only", "Pause downloads on cellular data",
                modifier = Modifier.toggleable(dl.wifiOnly, role = Role.Switch, onValueChange = dl::updateWifiOnly),
                inset = 0.dp,
                trailing = { WifiSwitch(dl.wifiOnly) },
            )
            SettingsDivider()
            DeviceStorage(dl)
            if (dl.enabled) DownloadStatus(dl, audio)
            SettingsDivider()
            val count = if (dl.savedCount == 1) "1 downloaded track" else "%,d downloaded tracks".format(dl.savedCount)
            SettingsEntry(
                SettingsIcon.Delete, SettingsTone.Error, "Clear offline cache", "Removes $count from device",
                inset = 0.dp, titleColor = SettingsColors.error, iconColor = SettingsColors.error,
                onClick = { confirmClear = true },
                trailing = { SettingsSymbol(SettingsIcon.Chevron, SettingsColors.error) },
            )
        }
    }
    if (confirmClear) Confirm(
        "Remove all offline media?",
        "Every downloaded song (${fmtSize(dl.usageBytes)}) is deleted from this device and Offline mode is turned off, so nothing re-downloads. Turn it on again any time.",
        "Remove all", {
            dl.updateMode(OfflineMode.OFF)
            dl.clearAll { vm.say("Offline cache cleared", "success") }
        }, { confirmClear = false },
    )
}

@Composable
private fun OfflineOption(icon: SettingsIcon, title: String, subtitle: String, selected: Boolean, onSelect: () -> Unit) {
    val outline by animateColorAsState(
        if (selected) SettingsColors.primary else SettingsColors.outlineVariant, tween(120), label = "Offline selection",
    )
    val shape = RoundedCornerShape(12.dp)
    SettingsEntry(
        icon, if (selected) SettingsTone.Primary else SettingsTone.Neutral, title, subtitle,
        modifier = Modifier.clip(shape).background(SettingsColors.elevated).border(1.dp, outline, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect),
        inset = 13.dp,
        trailing = {
            Box(Modifier.size(20.dp).border(2.dp, outline, CircleShape), contentAlignment = Alignment.Center) {
                if (selected) Box(Modifier.size(10.dp).background(SettingsColors.primary, CircleShape))
            }
        },
    )
}

@Composable
private fun WifiSwitch(checked: Boolean) {
    val offset by animateDpAsState(if (checked) 20.dp else 0.dp, tween(120), label = "Wi-Fi switch")
    val track by animateColorAsState(
        if (checked) SettingsColors.primary else SettingsColors.high, tween(120), label = "Wi-Fi track",
    )
    Box(
        Modifier.size(48.dp, 28.dp).background(track, CircleShape)
            .then(if (checked) Modifier else Modifier.border(1.dp, SettingsColors.outlineVariant, CircleShape))
            .padding(4.dp),
    ) {
        val thumb = if (checked) SettingsColors.background else SettingsColors.muted
        Box(Modifier.offset(x = offset).size(20.dp).background(thumb, CircleShape))
    }
}

@Composable
private fun DownloadStatus(dl: OfflineManager, audio: List<Track>) {
    when {
        dl.waitingForNetwork -> Text(if (dl.wifiOnly) "Waiting for Wi-Fi" else "Waiting for a connection", style = SettingsType.body, color = SettingsColors.muted)
        dl.busy -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LinearProgressIndicator(
                progress = { dl.batchProgress }, modifier = Modifier.fillMaxWidth(),
                color = SettingsColors.secondary, trackColor = SettingsColors.high,
            )
            Text("Downloading ${dl.batchDone}/${dl.batchTotal}…", style = SettingsType.body, color = SettingsColors.secondary)
        }
        dl.preparingLibrary -> Text("Syncing the offline library…", style = SettingsType.body, color = SettingsColors.secondary)
        dl.failed.isNotEmpty() -> SettingsPill("Retry ${dl.failed.size} failed", onClick = dl::retryFailed)
        dl.full -> {
            val saved = audio.count { dl.isDone(it.id) }
            if (saved == audio.size) {
                Text("Everything is available offline", style = SettingsType.body, color = SettingsTone.Success.foreground)
            } else {
                val waiting = when {
                    dl.networkAllowed() -> "waiting to sync…"
                    dl.wifiOnly -> "waiting for Wi-Fi"
                    else -> "will download when connected"
                }
                Text("$saved of ${audio.size} songs · $waiting", style = SettingsType.body, color = SettingsColors.muted)
            }
        }
    }
}

@Composable
private fun DeviceStorage(dl: OfflineManager) {
    val context = LocalContext.current
    val offlineBytes = dl.usageBytes
    val storage = remember(offlineBytes) {
        runCatching { StatFs(context.filesDir.absolutePath).let { it.totalBytes to it.availableBytes } }.getOrNull()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Device storage", Modifier.weight(1f), style = SettingsType.title, color = SettingsColors.text)
            val songs = if (dl.savedCount == 1) "1 song" else "%,d songs".format(dl.savedCount)
            Text("$songs · ${fmtSize(offlineBytes)}", style = SettingsType.numeric, color = SettingsColors.muted)
        }
        if (storage == null) return@Column
        val total = storage.first.coerceAtLeast(1L)
        val used = (total - storage.second).coerceIn(0L, total)
        val mine = offlineBytes.coerceIn(0L, used)
        val other = used - mine
        Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(SettingsColors.high)) {
            if (other > 0) Box(Modifier.weight(other.toFloat() / total).fillMaxHeight().background(SettingsColors.muted))
            if (other > 0 && mine > 0) Spacer(Modifier.width(2.dp))
            if (mine > 0) Box(Modifier.weight(mine.toFloat() / total).fillMaxHeight().background(SettingsColors.primary))
            if (used < total) Spacer(Modifier.weight((total - used).toFloat() / total))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StorageLabel("Other apps (${fmtSize(other)})", SettingsColors.muted, SettingsColors.muted, Modifier.weight(1f))
            StorageLabel("Flixisx cache (${fmtSize(mine)})", SettingsColors.primary, SettingsColors.text, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun StorageLabel(label: String, dot: Color, color: Color, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(label, color = color, style = SettingsType.tabularBody)
    }
}

/** Playlist / folder screens in Selective offline mode: keep this list on the device (or remove it again). */
@Composable
fun KeepOfflineButton(owner: String, tracks: List<Track>, modifier: Modifier = Modifier) {
    val vm = LocalVm.current; val dl = vm.dl
    if (dl.mode != OfflineMode.SELECTIVE) return
    val audio = tracks.filter { it.kind != "video" }
    val pinned = dl.isPinned(owner)
    // New songs added to a kept list are picked up whenever it is opened.
    LaunchedEffect(pinned, audio.map { it.id }) { if (pinned && audio.isNotEmpty()) dl.download(audio.map { it.id }, owner) }
    if (pinned) SoftButton("Kept offline · tap to remove", Icons.Outlined.DownloadDone, modifier, compact = true) {
        dl.remove(audio.map { it.id }, owner) { vm.say("Removed from this device") }
    } else SoftButton("Keep offline (≈ ${fmtSize(audio.sumOf { it.size })})", Icons.Outlined.DownloadForOffline, modifier, compact = true) {
        dl.download(audio.map { it.id }, owner) { n -> vm.say(if (n < 0) "Waiting for Wi-Fi — change it in Settings" else "Download started") }
    }
}
