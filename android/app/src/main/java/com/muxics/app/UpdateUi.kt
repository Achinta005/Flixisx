package com.muxics.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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

/** Settings → "App update": check, resume the download, or install an already-downloaded APK. */
@Composable
fun UpdateSettingsGroup() {
    val vm = LocalVm.current
    val u = vm.update
    SettingsGroup("App update") {
        when {
            u == null -> SettingsRow(Icons.Outlined.SystemUpdate, "Check for updates", "Version ${BuildConfig.VERSION_NAME}", tint = M.secondary,
                trailing = { if (vm.updateChecking) CircularProgressIndicator(Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp) else Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.checkUpdate(manual = true) }
            vm.updateProgress >= 0f -> SettingsRow(Icons.Outlined.SystemUpdate, "Downloading ${u.version}", "${(vm.updateProgress * 100).toInt()}%", tint = M.secondary,
                trailing = { CircularProgressIndicator(progress = { vm.updateProgress }, modifier = Modifier.size(20.dp), color = M.secondary, strokeWidth = 2.dp) })
            vm.updateFile != null -> SettingsRow(Icons.Outlined.SystemUpdate, "Install ${u.version}", "Downloaded · tap to install", tint = M.success,
                trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.installUpdate() }
            else -> SettingsRow(Icons.Outlined.SystemUpdate, "Update to ${u.version}", vm.updateError ?: "Tap to download and install", tint = M.secondary,
                trailing = { Icon(Icons.Filled.ChevronRight, null, tint = M.outline) }) { vm.updateDialog = true; vm.downloadUpdate() }
        }
    }
}
