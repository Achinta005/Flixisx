@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.muxics.app

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.AccountPicker
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Exchange Google consent for a linked Drive account. */
internal class DriveConnector(val connect: () -> Unit)

private const val GOOGLE_ACCOUNT_TYPE = "com.google"

@Composable
internal fun rememberDriveConnector(vm: Vm, onError: (String) -> Unit): DriveConnector {
    val ctx = LocalContext.current
    var context: Context? = ctx
    while (context is ContextWrapper && context !is Activity) context = context.baseContext
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val link = { code: String ->
        scope.launch {
            try { val res = vm.api.driveLink(code); vm.driveLinked(res) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e.message ?: "Couldn’t connect Google Drive") }
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        try {
            val code = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).serverAuthCode
            if (code != null) link(code) else onError("Google returned no sign-in code")
        } catch (e: Exception) { onError(e.message ?: "Couldn’t connect Google Drive") }
    }
    val accounts = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK || activity == null) return@rememberLauncherForActivityResult
        val email = res.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (email.isNullOrBlank()) {
            onError("Google didn’t return an account. Try choosing an account again.")
            return@rememberLauncherForActivityResult
        }
        val req = AuthorizationRequest.builder()
            .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive"), Scope("openid"), Scope("email"), Scope("profile")))
            .requestOfflineAccess(BuildConfig.GOOGLE_WEB_CLIENT_ID, true)
            .build()
        Identity.getAuthorizationClient(activity).authorize(req)
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) consent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                else r.serverAuthCode?.let(link) ?: onError("Google returned no sign-in code")
            }
            .addOnFailureListener { onError(it.message ?: "Couldn’t open Google sign-in") }
    }
    return DriveConnector {
        if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank() || activity == null) {
            onError("Google sign-in isn’t set up in this build")
            return@DriveConnector
        }
        val options = AccountPicker.AccountChooserOptions.Builder()
            .setAllowableAccountsTypes(listOf(GOOGLE_ACCOUNT_TYPE))
            .setAlwaysShowAccountPicker(true)
            .build()
        try {
            accounts.launch(AccountPicker.newChooseAccountIntent(options))
        } catch (_: ActivityNotFoundException) {
            onError("Couldn’t open the Google account picker")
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
    val focusManager = LocalFocusManager.current
    val connector = rememberDriveConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    val connect: () -> Unit = {
        focusManager.clearFocus()
        connector.connect()
    }
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    vm.driveConns.firstOrNull { it.id == managing }?.let { connection ->
        DriveManageSheet(
            connection,
            onReconnect = connect,
            onDisconnect = { vm.unlinkDrive(connection) },
            onClose = { managing = null },
        )
    }

    val count = vm.driveConns.size
    SettingsSection("Google Drive Storage", if (count == 1) "1 linked account" else "%,d linked accounts".format(count)) {
        SettingsCard {
            SettingsEntry(
                SettingsIcon.Add, SettingsTone.Primary, "Add Google Drive", "Choose a Google account to connect",
                titleColor = SettingsTone.Primary.foreground,
                onClick = connect,
                trailing = { SettingsSymbol(SettingsIcon.Chevron) },
            )
        }
        vm.driveConns.forEach { connection ->
            key(connection.id) {
                DriveAccountCard(
                    connection,
                    busy = vm.driveBusy || connection.syncing,
                    onReconnect = connect,
                    onSync = { if (!vm.driveBusy && !connection.syncing) vm.syncDrive(connection) },
                    onManage = {
                        focusManager.clearFocus()
                        managing = connection.id
                    },
                )
            }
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
    SettingsCard(inset = 16.dp, gap = 12.dp) {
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
                if (!connection.needsReconnect && connection.canUpload) {
                    SettingsStatus("Uploads enabled", connected = true)
                }
            }
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(SettingsColors.high)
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

@Composable
private fun DriveManageSheet(
    connection: Vm.DriveConn,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
) {
    var confirming by rememberSaveable(connection.id) { mutableStateOf(false) }
    if (confirming) {
        Confirm(
            title = "Disconnect Google Drive?",
            body = "${connection.email}\n\nVideos from this Drive will leave your Flixisx library. Your files will stay in Google Drive.",
            confirm = "Disconnect",
            onConfirm = { onDisconnect(); onClose() },
            onDismiss = { confirming = false },
        )
    } else {
        Sheet(onClose) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsSheetHeader("Manage Google Drive", onClose)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(connection.email, style = SettingsType.title, color = SettingsColors.text)
                    connection.lastSync?.let {
                        val summary = if (it.startsWith("Last sync failed")) it else "Last sync: $it"
                        Text(summary, style = SettingsType.body, color = SettingsColors.muted)
                    }
                }
                SettingsCard(color = SettingsColors.elevated, outline = SettingsColors.outlineVariant) {
                    if (connection.needsReconnect || !connection.canUpload) {
                        SettingsEntry(
                            SettingsIcon.Link, SettingsTone.Secondary,
                            if (connection.needsReconnect) "Reconnect" else "Allow uploads",
                            "Choose the Google account for this Drive",
                            onClick = { onClose(); onReconnect() },
                            trailing = { SettingsSymbol(SettingsIcon.Chevron) },
                        )
                        SettingsDivider()
                    }
                    SettingsEntry(
                        SettingsIcon.Delete, SettingsTone.Error, "Disconnect", "Remove this Drive from Flixisx",
                        titleColor = SettingsTone.Error.foreground,
                        onClick = { confirming = true },
                        trailing = { SettingsSymbol(SettingsIcon.Chevron) },
                    )
                }
            }
        }
    }
}
