@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One audio file found on the phone (downloads, Xiaomi Music, Google Files…: anything Android has indexed). */
data class DeviceAudio(val uri: Uri, val title: String, val artist: String, val name: String, val size: Long, val addedSec: Long, val durationMs: Long)

private fun audioPermission() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

/** Every real song on the device, newest first (ringtones, alert tones and alarms are left out). */
private suspend fun loadDeviceAudio(ctx: android.content.Context): List<DeviceAudio> = withContext(Dispatchers.IO) {
    val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DURATION)
    val where = "${MediaStore.Audio.Media.IS_RINGTONE}=0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION}=0 AND ${MediaStore.Audio.Media.IS_ALARM}=0 AND ${MediaStore.Audio.Media.DURATION}>=30000"
    val out = ArrayList<DeviceAudio>()
    runCatching {
        ctx.contentResolver.query(coll, cols, where, null, "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(3).orEmpty()
                val artist = c.getString(2).orEmpty().takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                out.add(DeviceAudio(ContentUris.withAppendedId(coll, c.getLong(0)), c.getString(1).orEmpty().ifBlank { name.substringBeforeLast('.') }, artist, name, c.getLong(4), c.getLong(5), c.getLong(6)))
            }
        }
    }
    out
}

private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/**
 * In-app picker for uploads: all songs on the phone, newest download first, searchable, A–Z sort, multi-select.
 * [onBrowse] falls back to the system file picker (for files Android has not indexed).
 */
@Composable
fun DeviceAudioSheet(folderName: String?, onUpload: (List<Uri>) -> Unit, onBrowse: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current; val vm = LocalVm.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, audioPermission()) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var all by remember { mutableStateOf<List<DeviceAudio>?>(null) }
    LaunchedEffect(granted) { if (granted) all = loadDeviceAudio(ctx) }
    var q by remember { mutableStateOf("") }
    var az by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<Uri>() }
    val inLibrary = remember(vm.tracks) { vm.tracks.map { norm(it.title) }.toHashSet() }
    val shown = remember(all, q, az) {
        val n = norm(q)
        val l = (all ?: emptyList()).filter { n.isEmpty() || norm(it.title).contains(n) || norm(it.artist).contains(n) || norm(it.name).contains(n) }
        if (az) l.sortedBy { it.title.lowercase() } else l   // default order is already newest first
    }

    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Songs on this phone", style = Ty.headlineSm, color = M.onSurface)
                Text(if (folderName != null) "Added to \"$folderName\"" else "", style = Ty.labelMd, color = M.secondary)
            }
            if (granted) Chip(if (az) "A–Z" else "Newest", true) { az = !az }
        }
        if (!granted) {
            Text("Allow access to the music on your phone so you can pick the songs you downloaded.", style = Ty.bodyMd, color = M.onVariant, modifier = Modifier.padding(vertical = 8.dp))
            SoftButton("Allow access", Icons.Filled.LibraryMusic, Modifier.fillMaxWidth()) { ask.launch(audioPermission()) }
            SoftButton("Browse files instead", Icons.Outlined.FolderOpen, Modifier.fillMaxWidth().padding(top = 8.dp)) { onClose(); onBrowse() }
            return@Sheet
        }
        OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("Search songs, artists") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Filled.Close, "Clear") } }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Text(if (all == null) "Reading your music…" else "${shown.size} songs", style = Ty.labelMd, color = M.onVariant, modifier = Modifier.weight(1f))
            if (shown.isNotEmpty()) TextButton({ if (selected.size == shown.size) selected.clear() else { selected.clear(); selected.addAll(shown.map { it.uri }) } }) {
                Text(if (selected.size == shown.size) "Clear" else "Select all", color = M.secondary, style = Ty.labelLg)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(shown, key = { it.uri.toString() }) { a ->
                val on = a.uri in selected; val have = norm(a.title) in inLibrary
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) M.primaryContainer.copy(alpha = .3f) else Color.Transparent)
                    .clickable { if (on) selected.remove(a.uri) else selected.add(a.uri) }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(if (on) M.secondary else M.highest), contentAlignment = Alignment.Center) {
                        Icon(if (on) Icons.Filled.Check else Icons.Outlined.MusicNote, null, tint = if (on) Color.White else M.onVariant, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.title, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(a.artist, fmtUploadSizeShort(a.size), if (have) "already in library" else "").filter { it.isNotBlank() }.joinToString(" · "), style = Ty.labelMd, color = if (have) M.outline else M.onVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (all != null && shown.isEmpty()) item { Text(if (q.isBlank()) "No songs found on this phone." else "No song matches “$q”", style = Ty.bodyMd, color = M.outline, modifier = Modifier.padding(12.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftButton("Browse files", Icons.Outlined.FolderOpen, Modifier.weight(1f), compact = true) { onClose(); onBrowse() }
            SoftButton(if (selected.isEmpty()) "Select songs" else "Upload ${selected.size}", Icons.Outlined.CloudUpload, Modifier.weight(1.4f)) {
                if (selected.isNotEmpty()) { onUpload(selected.toList()); onClose() }
            }
        }
    }
}

private fun fmtUploadSizeShort(b: Long) = if (b <= 0) "" else "%.1f MB".format(b / 1e6)
