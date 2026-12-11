package com.muxics.app

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
            try { vm.api.driveLink(code); vm.driveLinked() }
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
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.readonly"), Scope("https://www.googleapis.com/auth/drive.file"), Scope("openid"), Scope("email"), Scope("profile")))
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

/** Settings ▸ My Google Drives: one card per linked Drive with storage, status and clear actions. */
@Composable
internal fun DriveAccountsGroup(vm: Vm) {
    val ctx = LocalContext.current
    val connector = rememberDriveConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    var picking by remember { mutableStateOf<Vm.DriveConn?>(null) }
    var removing by remember { mutableStateOf<Vm.DriveConn?>(null) }
    var uploadTo by remember { mutableStateOf<Vm.DriveConn?>(null) }
    uploadTo?.let { VideoUploadDialog(vm, it) { uploadTo = null } }
    picking?.let { c -> DriveFolderPicker(vm, c) { picking = null } }
    removing?.let { c -> Confirm("Disconnect ${c.email}?", "Its videos leave your library. Nothing is deleted from Google Drive.", "Disconnect", { vm.unlinkDrive(c) }) { removing = null } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("MY GOOGLE DRIVES", style = Ty.labelSm, color = M.outline, modifier = Modifier.weight(1f))
            if (vm.driveConns.isNotEmpty()) Text("${vm.driveConns.sumOf { it.videos }} videos", style = Ty.labelSm, color = M.outline, modifier = Modifier.padding(end = 8.dp))
        }
        if (vm.driveConns.isEmpty()) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(M.secondary.copy(alpha = .15f)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.CloudQueue, null, tint = M.secondary, modifier = Modifier.size(28.dp)) }
            Text("Bring your own videos", style = Ty.title, color = M.onSurface)
            Text("Connect Google Drive, pick the folders that hold your videos, or upload new ones. Each folder becomes a category in Movies.", style = Ty.labelMd, color = M.onVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            GradientButton("Connect Google Drive", Icons.Filled.Add, Modifier.fillMaxWidth()) { connector.connect() }
        }
        vm.driveConns.forEach { c ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(M.container).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(M.gradient), contentAlignment = Alignment.Center) {
                        Text(c.email.take(1).uppercase(), style = Ty.title, color = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.email, style = Ty.title, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            when {
                                c.needsReconnect -> Badge("Access revoked", M.error)
                                c.canUpload -> Badge("Uploads on", M.success)
                                else -> Badge("Read-only", M.outline)
                            }
                            Text("${c.videos} videos" + if (c.roots.isNotEmpty()) " · ${c.roots.size} folder${if (c.roots.size == 1) "" else "s"}" else "", style = Ty.labelSm, color = M.outline)
                        }
                    }
                    if (vm.driveBusy || c.syncing) CircularProgressIndicator(Modifier.size(18.dp), color = M.secondary, strokeWidth = 2.dp)
                    else IconBtn(Icons.Outlined.DeleteOutline, "Disconnect", M.outline, 20.dp) { removing = c }
                }
                val used = c.usage
                if (used != null && !c.needsReconnect) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val lim = c.limit
                    if (lim != null && lim > 0) {
                        LinearProgressIndicator(progress = { (used.toFloat() / lim).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = if (used > lim * .9) M.error else M.secondary, trackColor = M.high)
                        Row { Text("${gb(used)} used", style = Ty.labelMd, color = M.onSurface, modifier = Modifier.weight(1f)); Text("${gb((lim - used).coerceAtLeast(0))} free of ${gb(lim)}", style = Ty.labelMd, color = M.onVariant) }
                    } else Text("${gb(used)} used · unlimited storage", style = Ty.labelMd, color = M.onVariant)
                }
                if (c.roots.isNotEmpty()) Text(c.roots.joinToString("  ·  ") { it.name }, style = Ty.labelMd, color = M.onVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                c.lastSync?.let { Text("Last sync: $it", style = Ty.labelSm, color = if (it.startsWith("Last sync failed")) M.error else M.outline, maxLines = 2) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.needsReconnect) GradientButton("Reconnect", Icons.Outlined.Link, Modifier.weight(1f), compact = true) { connector.connect() }
                    else {
                        SoftButton(if (c.roots.isEmpty()) "Choose folders" else "Folders", Icons.Outlined.FolderOpen, Modifier.weight(1f), compact = true) { picking = c }
                        if (c.roots.isNotEmpty()) SoftButton("Sync", Icons.Outlined.Sync, Modifier.weight(1f), compact = true) { if (!vm.driveBusy) vm.syncDrive(c) }
                        if (c.canUpload) GradientButton("Upload", Icons.Outlined.CloudUpload, Modifier.weight(1f), compact = true) { uploadTo = c }
                        else SoftButton("Allow uploads", Icons.Outlined.CloudUpload, Modifier.weight(1.3f), compact = true) { connector.connect() }
                    }
                }
            }
        }
        if (vm.driveConns.isNotEmpty()) SoftButton("Add another Drive", Icons.Filled.Add, Modifier.fillMaxWidth(), compact = true) { connector.connect() }
    }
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
        title = { Text("Choose video folders", style = Ty.headlineSm, color = M.onSurface) },
        text = {
            Column(Modifier.heightIn(max = 380.dp)) {
                Text("Tick the box to use a folder; tap its name to open it.", style = Ty.labelMd, color = M.onVariant)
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

/**
 * Upload videos from the phone straight into a linked Drive. They are put in "Flixisx Videos/<category>" (created when new)
 * and show up in the Movies section like any other video.
 */
@Composable
internal fun VideoUploadDialog(vm: Vm, start: Vm.DriveConn, onClose: () -> Unit) {
    val targets = vm.driveConns.filter { it.canUpload && !it.needsReconnect }.ifEmpty { listOf(start) }
    var connId by remember { mutableStateOf(start.id) }
    var category by rememberSaveable { mutableStateOf("") }
    val root = vm.videoFolders.firstOrNull { it.name == "Flixisx Videos" && it.parentId == null }
    val existing = remember(vm.allFolders) { root?.let { r -> vm.childVideoFolders(r.id).map { it.name } }.orEmpty() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.enqueueVideoUploads(uris, connId, category)
    }
    val queue = vm.uploads.filter { it.video != null }
    AlertDialog(
        onDismissRequest = onClose, containerColor = M.container,
        title = { Text("Upload videos to Drive", style = Ty.headlineSm, color = M.onSurface) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (targets.size > 1) item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Drive", style = Ty.labelMd, color = M.outline)
                        targets.forEach { t -> Chip(t.email, connId == t.id) { connId = t.id } }
                    }
                } else item { Text("To ${targets[0].email}", style = Ty.labelLg, color = M.secondary) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Category folder (created in your Drive if new)", style = Ty.labelMd, color = M.outline)
                        Field(category, { category = it }, "e.g. Action Movies")
                        if (existing.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(existing) { n -> Chip(n, category.trim() == n) { category = n } }
                        }
                    }
                }
                item {
                    GradientButton("Choose videos", Icons.Outlined.CloudUpload, Modifier.fillMaxWidth()) { pick.launch(arrayOf("video/*")) }
                }
                if (queue.isNotEmpty()) items(queue, key = { it.queueId }) { u -> UploadRow(u, vm) }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done", color = M.secondary) } },
        dismissButton = { TextButton({ vm.clearFinished() }) { Text("Clear done", color = M.onVariant) } },
    )
}
