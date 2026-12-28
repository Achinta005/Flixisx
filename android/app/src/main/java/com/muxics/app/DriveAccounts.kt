@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.muxics.app

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Exchange Google consent for a linked Drive account. */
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

internal fun formatDriveSpace(b: Long): String = when {
    b >= 1L shl 40 -> "%.1f TB".format(b / (1L shl 40).toDouble())
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    else -> "%.0f MB".format(b / (1L shl 20).toDouble())
}

@Composable
internal fun DriveAccountsGroup(vm: Vm) {
    val ctx = LocalContext.current
    val connector = rememberDriveConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    vm.driveConns.firstOrNull { it.id == managing }?.let { DriveManageDialog(vm, it, connector) { managing = null } }

    val count = vm.driveConns.size
    SettingsSection("Google Drive Storage", if (count == 1) "1 account" else "%,d accounts".format(count)) {
        SettingsCard(inset = 16.dp, gap = 12.dp) {
            vm.driveConns.forEach { connection ->
                key(connection.id) {
                    DriveAccountCard(
                        connection,
                        busy = vm.driveBusy || connection.syncing,
                        onReconnect = connector.connect,
                        onSync = { if (!vm.driveBusy && !connection.syncing) vm.syncDrive(connection) },
                        onManage = { managing = connection.id },
                    )
                }
            }
            SettingsEntry(
                SettingsIcon.Add, SettingsTone.Primary, "+ Add Google Drive", "Grants read & upload access in one step",
                modifier = Modifier.padding(top = 8.dp),
                inset = 0.dp,
                titleColor = SettingsTone.Primary.foreground,
                onClick = connector.connect,
                trailing = { SettingsSymbol(SettingsIcon.Chevron) },
            )
        }
    }
}

@Composable
private fun DriveAccountCard(
    connection: Vm.DriveConn,
    busy: Boolean,
    onReconnect: () -> Unit,
    onSync: () -> Unit,
    onManage: () -> Unit,
) {
    val tone = when {
        connection.needsReconnect -> SettingsTone.Error
        connection.canUpload -> SettingsTone.Secondary
        else -> SettingsTone.Warning
    }
    SettingsCard(
        inset = 16.dp,
        gap = 12.dp,
        color = SettingsColors.elevated,
        outline = SettingsColors.outlineVariant,
        radius = 16.dp,
    ) {
        val videoCount = if (connection.videos == 1) "1 video" else "%,d videos".format(connection.videos)
        val subtitle = when {
            connection.needsReconnect -> "Reconnect required"
            connection.syncing -> "$videoCount · Syncing…"
            connection.lastSync != null -> "$videoCount · ${connection.lastSync}"
            else -> videoCount
        }
        SettingsEntry(
            SettingsIcon.Drive, tone, connection.email, subtitle, inset = 0.dp,
            subtitleStyle = SettingsType.tabularBody,
            trailing = {
                if (!connection.needsReconnect && connection.canUpload) SettingsStatus("Uploads enabled", connected = true)
            },
        )
        if (!connection.needsReconnect && !connection.canUpload) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SettingsTone.Warning.background)
                    .clickable(onClick = onReconnect).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsSymbol(SettingsIcon.Warning, SettingsColors.warning)
                Text(
                    "Upload permission needed — tap to grant",
                    Modifier.weight(1f),
                    color = SettingsTone.Warning.foreground,
                    style = SettingsType.button,
                )
                SettingsSymbol(SettingsIcon.Chevron, SettingsTone.Warning.foreground, 14.dp)
            }
        }

        val used = connection.usage
        val limit = connection.limit
        if (used != null && !connection.needsReconnect) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (limit != null && limit > 0L) {
                    val color = if (connection.canUpload) SettingsColors.secondary else SettingsColors.warning
                    Box(Modifier.fillMaxWidth().height(8.dp).background(SettingsColors.high, CircleShape)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth((used.toFloat() / limit).coerceIn(0f, 1f)).background(color, CircleShape))
                    }
                    Text("${formatDriveSpace(used)} used · ${formatDriveSpace((limit - used).coerceAtLeast(0))} free of ${formatDriveSpace(limit)}", color = SettingsColors.muted, style = SettingsType.numeric)
                } else {
                    Text("${formatDriveSpace(used)} used · unlimited", color = SettingsColors.muted, style = SettingsType.numeric)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                if (connection.needsReconnect) {
                    SettingsPill(
                        "Reconnect", background = tone.background, foreground = tone.foreground,
                        outlined = false, onClick = onReconnect,
                        leading = { SettingsSymbol(SettingsIcon.Link, tone.foreground, 14.dp) },
                    )
                } else {
                    SettingsPill(
                        if (connection.syncing) "Syncing" else "Sync",
                        background = SettingsTone.Secondary.background,
                        foreground = SettingsTone.Secondary.foreground,
                        outlined = false, enabled = !busy, onClick = onSync,
                        leading = {
                            if (busy) SettingsProgress(SettingsTone.Secondary.foreground)
                            else SettingsSymbol(SettingsIcon.Sync, SettingsTone.Secondary.foreground, 14.dp)
                        },
                    )
                }
            }
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(SettingsColors.high)
                    .border(1.dp, SettingsColors.outlineVariant, CircleShape)
                    .clickable(role = Role.Button, onClick = onManage)
                    .semantics { contentDescription = "Manage ${connection.email}" },
                contentAlignment = Alignment.Center,
            ) {
                SettingsSymbol(SettingsIcon.More)
            }
        }
    }
}

/** Upload permission and disconnect for one Drive. */
@Composable
private fun DriveManageDialog(vm: Vm, c: Vm.DriveConn, connector: DriveConnector, onClose: () -> Unit) {
    var removing by remember { mutableStateOf(false) }
    if (removing) Confirm("Disconnect ${c.email}?", "Its videos leave your library. Nothing is deleted from Google Drive.", "Disconnect", { vm.unlinkDrive(c); onClose() }) { removing = false }
    AlertDialog(
        onDismissRequest = onClose, containerColor = M.container,
        title = { Text(c.email, style = Ty.headlineSm, color = M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Sync scans this Drive for videos.", style = Ty.labelMd, color = M.onVariant)
                c.lastSync?.let { Text("Last sync: $it", style = Ty.labelSm, color = if (it.startsWith("Last sync failed")) M.error else M.outline) }
                Spacer(Modifier.height(6.dp))
                if (c.needsReconnect) SoftButton("Reconnect", Icons.Outlined.Link, Modifier.fillMaxWidth(), compact = true) { connector.connect(); onClose() }
                else {
                    if (!c.canUpload) SoftButton("Allow uploads", Icons.Outlined.CloudUpload, Modifier.fillMaxWidth(), compact = true) { connector.connect(); onClose() }
                }
                SoftButton("Disconnect", Icons.Outlined.DeleteOutline, Modifier.fillMaxWidth(), danger = true, compact = true) { removing = true }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close", color = M.secondary) } },
    )
}
