package com.muxics.app

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** "Connect Google Drive": same Google consent flow as YouTube, asking for read-only Drive access. */
internal class DriveConnector(val connect: () -> Unit)

@Composable
internal fun rememberDriveConnector(vm: Vm, onError: (String) -> Unit): DriveConnector {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = { code: String ->
        scope.launch {
            try { val res = vm.api.driveLink(code); vm.driveLinked(res) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e.message ?: "Couldn’t connect Google Drive") }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        try {
            val code = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).serverAuthCode
            if (code != null) link(code) else onError("Google returned no sign-in code")
        } catch (e: Exception) { onError(e.message ?: "Couldn’t connect Google Drive") }
    }
    return remember {
        DriveConnector {
            var a: android.content.Context? = ctx
            while (a != null && a !is Activity) a = (a as? android.content.ContextWrapper)?.baseContext
            val activity = a as? Activity
            if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank() || activity == null) { onError("Google sign-in isn’t set up in this build"); return@DriveConnector }
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive"), Scope("openid"), Scope("email"), Scope("profile")))
                .requestOfflineAccess(BuildConfig.GOOGLE_WEB_CLIENT_ID, true)
                .build()
            Identity.getAuthorizationClient(activity).authorize(req)
                .addOnSuccessListener { r ->
                    val pi = r.pendingIntent
                    if (r.hasResolution() && pi != null) launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    else r.serverAuthCode?.let(link) ?: onError("Google returned no sign-in code")
                }
                .addOnFailureListener { onError(it.message ?: "Couldn’t open Google sign-in") }
        }
    }
}

private fun gb(b: Long): String = when {
    b >= 1L shl 40 -> "%.1f TB".format(b / (1L shl 40).toDouble())
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    else -> "%.0f MB".format(b / (1L shl 20).toDouble())
}

/** Settings ▸ Google Drive: just each Drive's storage and a Sync button. Everything else lives behind "Manage". */
@Composable
internal fun DriveAccountsGroup(vm: Vm) {
    val ctx = LocalContext.current
    val connector = rememberDriveConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    var managing by remember { mutableStateOf<String?>(null) }
    var pickingFor by remember { mutableStateOf<String?>(null) }
    vm.driveConns.firstOrNull { it.id == managing }?.let { DriveManageDialog(vm, it, connector) { managing = null } }
    vm.driveConns.firstOrNull { it.id == pickingFor }?.let { DriveFolderPicker(vm, it) { pickingFor = null } }
    SettingsGroup("Google Drive Storage") {
        if (vm.driveConns.isEmpty()) SettingsRow(Icons.Outlined.CloudQueue, "Connect Google Drive", "Grants read & upload access in one step", tint = M.secondary,
            trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { connector.connect() }
        vm.driveConns.forEach { c ->
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(M.high).border(1.dp, M.outlineVariant.copy(alpha = .5f), RoundedCornerShape(16.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background((if (c.needsReconnect) M.error else M.secondary).copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Cloud, null, tint = if (c.needsReconnect) M.error else M.secondary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.email, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val folderSub = if (c.roots.isEmpty()) "No video folder chosen" else "${c.roots.size} folder(s): " + c.roots.joinToString(", ") { it.name }
                        Text(
                            if (c.needsReconnect) "Reconnect required" else "${c.videos} videos · $folderSub",
                            style = Ty.labelSm,
                            color = if (c.needsReconnect) M.error else M.onVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!c.needsReconnect && c.canUpload) {
                        val green = Color(0xFF22C55E)
                        Text("Uploads enabled", style = Ty.labelSm, color = green, modifier = Modifier.clip(CircleShape).background(green.copy(alpha = .14f)).padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
                if (!c.needsReconnect && !c.canUpload) {
                    val amber = Color(0xFFF59E0B)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(amber.copy(alpha = .14f)).border(1.dp, amber.copy(alpha = .35f), RoundedCornerShape(12.dp)).clickable { connector.connect() }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.CloudUpload, null, tint = amber, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
                        Text("Upload permission needed — tap to grant", style = Ty.labelMd, color = amber, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ChevronRight, null, tint = amber, modifier = Modifier.size(16.dp))
                    }
                }
                val used = c.usage; val lim = c.limit
                if (used != null && !c.needsReconnect) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (lim != null && lim > 0) {
                            LinearProgressIndicator(progress = { (used.toFloat() / lim).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = if (used > lim * .9) M.error else M.secondary, trackColor = M.highest)
                            Text("${gb(used)} used · ${gb((lim - used).coerceAtLeast(0))} free of ${gb(lim)}", style = Ty.labelSm, color = M.onVariant)
                        } else Text("${gb(used)} used · unlimited", style = Ty.labelSm, color = M.onVariant)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (c.needsReconnect) {
                        Row(
                            Modifier.weight(1f).clip(CircleShape).background(M.error.copy(alpha = .14f)).clickable { connector.connect() }.padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Link, null, tint = M.error, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(6.dp))
                            Text("Reconnect", style = Ty.labelMd, color = M.error)
                        }
                    } else {
                        Row(
                            Modifier.weight(1f).clip(CircleShape).background(M.primary.copy(alpha = .14f)).clickable { pickingFor = c.id }.padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.FolderOpen, null, tint = M.primary, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp))
                            Text("Folders (${c.roots.size})", style = Ty.labelMd, color = M.primary, maxLines = 1)
                        }
                        Row(
                            Modifier.weight(1f).clip(CircleShape).background(M.secondary.copy(alpha = .14f)).clickable { if (!vm.driveBusy && !c.syncing) vm.syncDrive(c) }.padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (vm.driveBusy || c.syncing) CircularProgressIndicator(Modifier.size(14.dp), color = M.secondary, strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.Sync, null, tint = M.secondary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (c.syncing) "Syncing" else "Sync", style = Ty.labelMd, color = M.secondary, maxLines = 1)
                        }
                    }
                    Row(
                        Modifier.clip(CircleShape).background(M.highest).clickable { managing = c.id }.padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.MoreHoriz, "Manage", tint = M.onVariant, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        if (vm.driveConns.isNotEmpty()) SettingsRow(Icons.Filled.Add, "Add Google Drive", "Grants read & upload access in one step", tint = M.secondary, trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { connector.connect() }
    }
}

/** Folders, upload permission and disconnect for one Drive. */
@Composable
private fun DriveManageDialog(vm: Vm, c: Vm.DriveConn, connector: DriveConnector, onClose: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    if (picking) DriveFolderPicker(vm, c) { picking = false }
    if (removing) Confirm("Disconnect ${c.email}?", "Its videos leave your library. Nothing is deleted from Google Drive.", "Disconnect", { vm.unlinkDrive(c); onClose() }) { removing = false }
    AlertDialog(
        onDismissRequest = onClose, containerColor = M.container,
        title = { Text(c.email, style = Ty.headlineSm, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (c.roots.isEmpty()) "No video folder chosen yet" else "Video folders: " + c.roots.joinToString(", ") { it.name }, style = Ty.labelMd, color = M.onVariant)
                c.lastSync?.let { Text("Last sync: $it", style = Ty.labelSm, color = if (it.startsWith("Last sync failed")) M.error else M.outline) }
                Spacer(Modifier.height(6.dp))
                if (c.needsReconnect) SoftButton("Reconnect", Icons.Outlined.Link, Modifier.fillMaxWidth(), compact = true) { connector.connect(); onClose() }
                else {
                    SoftButton(if (c.roots.isEmpty()) "Choose video folders" else "Change video folders", Icons.Outlined.FolderOpen, Modifier.fillMaxWidth(), compact = true) { picking = true }
                    if (!c.canUpload) SoftButton("Allow uploads", Icons.Outlined.CloudUpload, Modifier.fillMaxWidth(), compact = true) { connector.connect(); onClose() }
                }
                SoftButton("Disconnect", Icons.Outlined.DeleteOutline, Modifier.fillMaxWidth(), danger = true, compact = true) { removing = true }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close", color = M.secondary) } },
    )
}

/** Browse a Drive and tick the folders that hold videos. Each ticked folder becomes a category. */
@Composable
private fun DriveFolderPicker(vm: Vm, conn: Vm.DriveConn, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val path = remember { mutableStateListOf(Vm.DriveRoot("root", "My Drive")) }
    val chosen = remember { mutableStateListOf<Vm.DriveRoot>().apply { addAll(conn.roots) } }
    var folders by remember { mutableStateOf<List<Vm.DriveRoot>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val here = path.last()
    LaunchedEffect(here.id) {
        folders = null; error = null
        try {
            val a = org.json.JSONArray(vm.api.driveFolders(conn.id, here.id))
            folders = (0 until a.length()).map { a.getJSONObject(it) }.map { Vm.DriveRoot(it.getString("id"), it.optString("name")) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Couldn’t load folders"; folders = emptyList() }
    }
    AlertDialog(
        onDismissRequest = onClose, containerColor = M.container,
        title = { Text("Choose your videos folder", style = Ty.headlineSm, color = M.onSurface) },
        text = {
            Column(Modifier.heightIn(max = 380.dp)) {
                Text("Tick the folder that CONTAINS your video folders. Each folder inside it becomes a category. Tap a name to open it.", style = Ty.labelMd, color = M.onVariant)
                Text(path.joinToString(" › ") { it.name }, style = Ty.labelMd, color = M.outline, maxLines = 2)
                Spacer(Modifier.height(6.dp))
                if (path.size > 1) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { path.removeAt(path.lastIndex) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ArrowBack, null, tint = M.onVariant, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Back", style = Ty.labelLg, color = M.onVariant)
                }
                if (here.id != "root") {
                    val on = chosen.any { it.id == here.id }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(M.high).clickable { if (on) chosen.removeAll { it.id == here.id } else chosen.add(here) }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null); Spacer(Modifier.width(6.dp)); Text("Use “${here.name}” as a video folder", style = Ty.labelLg, color = M.onSurface)
                    }
                    Spacer(Modifier.height(6.dp))
                }
                val list = folders   // read once: the LazyColumn body runs later, when `folders` may already be reset to null by the next folder tap
                when {
                    list == null -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = M.secondary, strokeWidth = 2.dp) }
                    error != null -> Text(error!!, style = Ty.labelMd, color = M.error)
                    list.isEmpty() -> Text("No sub-folders here", style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(8.dp))
                    else -> LazyColumn {
                        items(list, key = { it.id }) { f ->
                            val on = chosen.any { it.id == f.id }
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) M.secondary.copy(alpha = .12f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(on, { if (on) chosen.removeAll { it.id == f.id } else chosen.add(f) })
                                Row(Modifier.weight(1f).clickable { path.add(f) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Folder, null, tint = if (on) M.secondary else M.outline, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                                    Text(f.name, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Icon(Icons.Filled.ChevronRight, null, tint = M.outline); Spacer(Modifier.width(4.dp))
                                }
                            }
                        }
                    }
                }
                if (chosen.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text("Selected: " + chosen.joinToString(", ") { it.name }, style = Ty.labelMd, color = M.secondary, maxLines = 3) }
            }
        },
        confirmButton = { TextButton({ vm.setDriveRoots(conn, chosen.toList()); onClose() }, enabled = chosen.isNotEmpty()) { Text(if (chosen.isEmpty()) "Tick a folder" else "Save & sync (${chosen.size})", color = if (chosen.isEmpty()) M.outline else M.secondary) } },
        dismissButton = { TextButton(onClose) { Text("Cancel", color = M.onVariant) } },
    )
}
