package com.muxics.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Popup shown when a newer GitHub release exists. Closing it keeps the update resumable from Settings. */
@Composable
fun UpdateDialog() {
    val vm = LocalVm.current
    val u = vm.update ?: return
    if (!vm.updateDialog) return
    val busy = vm.updateProgress >= 0f
    AlertDialog(
        onDismissRequest = { vm.dismissUpdate() },
        containerColor = M.container,
        title = { Text("Update available", color = M.onSurface) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Version ${u.version} is ready (you have ${BuildConfig.VERSION_NAME})" + if (u.size > 0) " · ${fmtSize(u.size)}" else "", color = M.onVariant)
                if (u.notes.isNotBlank()) Text(u.notes.take(400), color = M.onVariant, style = Ty.labelMd)
                if (busy) { LinearProgressIndicator(progress = { vm.updateProgress }, modifier = Modifier.fillMaxWidth(), color = M.secondary); Text("Downloading… ${(vm.updateProgress * 100).toInt()}%", color = M.onVariant, style = Ty.labelMd) }
                vm.updateError?.let { Text(it, color = M.error, style = Ty.labelMd) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { if (vm.updateFile != null) vm.installUpdate() else vm.downloadUpdate() }) {
                Text(if (vm.updateFile != null) "Install" else if (vm.updateError != null) "Retry" else "Download & install", color = M.secondary)
            }
        },
        dismissButton = { TextButton(onClick = { vm.dismissUpdate() }) { Text("Later", color = M.onVariant) } },
    )
}

@Composable
fun UpdateSettingsGroup() {
    val vm = LocalVm.current
    val context = LocalContext.current
    val update = vm.update
    val version = "v${BuildConfig.VERSION_NAME}"
    val responseMs = vm.serverResponseMs
    val status = when {
        vm.updateChecking -> "Checking..."
        vm.updateProgress >= 0f -> "Downloading · ${(vm.updateProgress * 100).toInt()}%"
        vm.updateFile != null -> "v${update?.version} · Downloaded"
        update != null -> vm.updateError ?: "v${update.version} available"
        vm.hasCheckedForUpdates -> "$version · Up to date"
        else -> version
    }
    SettingsSection("Updates & About") {
        SettingsCard {
            SettingsEntry(
                SettingsIcon.SystemUpdate, SettingsTone.Primary, "App updates", status,
                subtitleStyle = SettingsType.numeric,
                trailing = {
                    when {
                        vm.updateChecking -> SettingsProgress()
                        vm.updateProgress >= 0f -> CircularProgressIndicator(
                            progress = { vm.updateProgress },
                            modifier = Modifier.size(20.dp), color = SettingsColors.secondary, strokeWidth = 2.dp,
                        )
                        vm.updateFile != null -> SettingsPill("Install", onClick = vm::installUpdate)
                        update != null -> SettingsPill(if (vm.updateError != null) "Retry" else "Download", onClick = {
                            vm.updateDialog = true
                            vm.downloadUpdate()
                        })
                        else -> SettingsPill("Check for updates", onClick = { vm.checkUpdate(manual = true) })
                    }
                },
            )
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Dns, SettingsTone.Secondary, "Server", vm.serverUrl.substringAfter("://").substringBefore('/'),
                subtitleStyle = SettingsType.numeric,
                trailing = {
                    val label = when {
                        vm.offline -> "Offline"
                        responseMs != null -> "$responseMs ms"
                        else -> "Connected"
                    }
                    SettingsStatus(label, connected = !vm.offline)
                },
            )
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Info, SettingsTone.Neutral, "App info", "Flixisx $version (Build ${BuildConfig.VERSION_CODE})",
                subtitleStyle = SettingsType.numeric,
                onClick = {
                    val uri = Uri.fromParts("package", context.packageName, null)
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                },
                trailing = { SettingsSymbol(SettingsIcon.Chevron) },
            )
        }
    }
}
