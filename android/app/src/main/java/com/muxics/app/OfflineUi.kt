package com.muxics.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

@Composable
private fun SwitchRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    SettingsRow(icon, title, sub, trailing = { Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = M.secondaryContainer, checkedThumbColor = M.surface)) }) { onChange(!checked) }

/** Settings → Offline: one toggle. On = the whole library and its metadata are kept on the device automatically. */
@Composable
fun OfflineSettingsCard() {
    val vm = LocalVm.current; val dl = vm.dl
    var confirmClear by remember { mutableStateOf(false) }
    val audio = remember(vm.visibleTracks) { vm.visibleTracks.filter { it.kind != "video" } }
    val total = audio.size
    val saved = audio.count { dl.isDone(it.id) }
    val sizes = remember(audio) { OfflineQuality.entries.associateWith { it.estimate(audio) } }
    SettingsGroup("Offline") {
        SwitchRow(Icons.Outlined.DownloadForOffline, "Offline mode", "Keep all your music, playlists and folders on this device (movies are not included)", dl.enabled, dl::updateEnabled)
        if (dl.enabled) {
            SwitchRow(Icons.Outlined.Wifi, "Wi-Fi only", "Don't use mobile data for downloads", dl.wifiOnly, dl::updateWifiOnly)
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Storage quality · library size for ${tracksLabel(audio.size)}", style = Ty.labelMd, color = M.onVariant)
                OfflineQuality.entries.forEach { q ->
                    Row(Modifier.fillMaxWidth().clickable { dl.updateQuality(q) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(dl.quality == q, { dl.updateQuality(q) })
                        Column(Modifier.weight(1f)) { Text(q.label, style = Ty.title, color = M.onSurface); Text(q.sub, style = Ty.labelMd, color = M.onVariant) }
                        Text("≈ " + fmtSize(sizes[q] ?: 0L), style = Ty.title, color = if (dl.quality == q) M.secondary else M.onSurface)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("On this device", style = Ty.title, color = M.onSurface, modifier = Modifier.weight(1f))
                    Text(fmtSize(dl.usageBytes), style = Ty.title, color = M.onSurface)
                }
                val frac = if (total > 0) (saved.toFloat() / total).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { if (dl.busy) dl.batchProgress else frac }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = M.secondary, trackColor = M.highest)
                when {
                    dl.waitingForNetwork -> Text(if (dl.wifiOnly) "Waiting for Wi-Fi" else "Waiting for a connection", style = Ty.labelMd, color = M.onVariant)
                    dl.finishingLocally -> Text("Saving on this device…", style = Ty.labelMd, color = M.secondary)
                    dl.busy -> Text("Downloading ${dl.batchDone}/${dl.batchTotal}…", style = Ty.labelMd, color = M.secondary)
                    dl.preparingLibrary -> Text("Syncing the offline library…", style = Ty.labelMd, color = M.secondary)
                    dl.failed.isNotEmpty() -> SoftButton("Retry ${dl.failed.size} failed", Icons.Outlined.Refresh) { dl.retryFailed() }
                    saved < total -> Text("${saved} of $total songs · " + (if (dl.networkAllowed()) "waiting to sync…" else if (dl.wifiOnly) "waiting for Wi-Fi" else "will download when connected"), style = Ty.labelMd, color = M.onVariant)
                    else -> Text("Everything is available offline", style = Ty.labelMd, color = M.success)
                }
            }
        }
        SettingsRow(Icons.Outlined.DeleteOutline, "Clear offline cache", "Remove all downloaded music and movies from this device", tint = M.error) { confirmClear = true }
    }
    if (confirmClear) Confirm("Remove all offline media?",
        "Every downloaded song (${fmtSize(dl.usageBytes)}) is deleted from this device and Offline mode is turned off, so nothing re-downloads. Turn it on again any time.",
        "Remove all", {
            confirmClear = false
            dl.updateEnabled(false)
            dl.clearAll { vm.say("Offline cache cleared", "success") }
        }, { confirmClear = false })
}
