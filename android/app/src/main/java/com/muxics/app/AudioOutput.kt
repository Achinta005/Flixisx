@file:OptIn(ExperimentalMaterial3Api::class)

package com.muxics.app

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** One place audio can be sent: the phone speaker, a Bluetooth device, wired headphones, USB audio… */
data class AudioOut(val id: Int, val name: String, val kind: Kind, val info: AudioDeviceInfo) {
    enum class Kind(val icon: ImageVector) {
        SPEAKER(Icons.Outlined.PhoneAndroid), BLUETOOTH(Icons.Outlined.Bluetooth), WIRED(Icons.Outlined.Headphones), USB(Icons.Outlined.Usb), OTHER(Icons.Outlined.Speaker)
    }
}

/** Compose-observable list of output devices + the user's choice, applied to the shared ExoPlayer (music, YouTube and video alike). */
object AudioOutput {
    var devices by mutableStateOf<List<AudioOut>>(emptyList()); private set
    /** Id of the device the user picked; null = automatic (Android's own routing, which prefers a connected Bluetooth/wired device). */
    var preferredId by mutableStateOf<Int?>(null); private set
    private var registered = false

    private fun kindOf(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOut.Kind.SPEAKER
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27 -> AudioOut.Kind.BLUETOOTH   // 26/27: BLE headset/speaker (exclude 30: BLE broadcast)
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG -> AudioOut.Kind.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> AudioOut.Kind.USB
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_DOCK -> AudioOut.Kind.OTHER
        else -> null
    }

    @Suppress("MissingPermission")
    private fun bondedNameMap(ctx: Context): Map<String, String> {
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return emptyMap()
        }
        return runCatching {
            val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bondedDevices?.associate { it.address.uppercase() to (it.name ?: "") }.orEmpty()
        }.getOrDefault(emptyMap())
    }

    fun refresh(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val bonded = bondedNameMap(ctx)
        val model = Build.MODEL.orEmpty().trim()
        val raw = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { d ->
            val k = kindOf(d.type) ?: return@mapNotNull null
            val addr = if (Build.VERSION.SDK_INT >= 28) d.address.orEmpty().uppercase() else ""
            val rawName = d.productName?.toString()?.trim().orEmpty()
            val isPhoneModel = model.isNotBlank() && rawName.equals(model, ignoreCase = true)
            // Some OEM ROMs expose virtual/SCO routes with Build.MODEL (e.g. "V2545") and no Bluetooth address.
            if (k != AudioOut.Kind.SPEAKER && isPhoneModel && addr.isBlank()) return@mapNotNull null
            val resolvedBtName = if (k == AudioOut.Kind.BLUETOOTH) bonded[addr]?.takeIf { it.isNotBlank() } else null
            val name = when {
                k == AudioOut.Kind.SPEAKER -> "Phone speaker"
                resolvedBtName != null -> resolvedBtName
                rawName.isNotBlank() && !isPhoneModel -> rawName
                k == AudioOut.Kind.BLUETOOTH -> "Bluetooth speaker"
                k == AudioOut.Kind.WIRED -> "Wired headphones"
                k == AudioOut.Kind.USB -> "USB audio"
                else -> "External speaker"
            }
            AudioOut(d.id, name, k, d)
        }
        // Prefer A2DP / BLE over SCO when both exist for the same Bluetooth device, and keep one row per (kind, name).
        val sortedByProfile = raw.sortedBy { if (it.info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 1 else 0 }
        val list = sortedByProfile.distinctBy { it.kind to it.name }.sortedBy { it.kind.ordinal }
        devices = list
        if (preferredId != null && list.none { it.id == preferredId }) { preferredId = null; apply(PlayerHolder.get(ctx)) }   // chosen device went away
    }

    /** Start watching connections; call once from the app/activity. Safe to call repeatedly. */
    fun start(ctx: Context) {
        refresh(ctx)
        if (registered) return
        registered = true
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = refresh(app)
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = refresh(app)
        }, null)
    }

    fun select(ctx: Context, out: AudioOut?) {
        preferredId = out?.id
        apply(PlayerHolder.get(ctx))
    }

    /** Also called whenever a fresh player is built so the choice survives a player release. */
    fun apply(p: androidx.media3.exoplayer.ExoPlayer) {
        val d = devices.firstOrNull { it.id == preferredId }?.info
        p.setPreferredAudioDevice(d)
    }

    /** The device sound is most likely coming from right now. */
    fun active(): AudioOut? = devices.firstOrNull { it.id == preferredId }
        ?: devices.firstOrNull { it.kind == AudioOut.Kind.BLUETOOTH } ?: devices.firstOrNull { it.kind == AudioOut.Kind.WIRED || it.kind == AudioOut.Kind.USB }
        ?: devices.firstOrNull { it.kind == AudioOut.Kind.SPEAKER }

    val hasExternal get() = devices.any { it.kind != AudioOut.Kind.SPEAKER }
}

@Composable
fun rememberAudioOutput(): AudioOutput {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { AudioOutput.start(ctx) }
    return AudioOutput
}

/** Compact pill for the music player: icon + current output name. Highlighted when something other than the phone speaker is in use. */
@Composable
fun OutputPill(onClick: () -> Unit) {
    val out = rememberAudioOutput(); val a = out.active()
    val ext = a != null && a.kind != AudioOut.Kind.SPEAKER
    Row(Modifier.clip(RoundedCornerShape(50)).background(if (ext) M.primaryContainer.copy(alpha = .45f) else M.highest).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(a?.kind?.icon ?: Icons.Outlined.Speaker, null, tint = if (ext) M.secondary else M.onVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(a?.name ?: "Output", style = Ty.labelLg, color = if (ext) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
    }
}

/** "Play on…" sheet: automatic, phone speaker and every connected Bluetooth / wired / USB output. */
@Composable
fun AudioOutputSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current; val out = rememberAudioOutput()
    var btOk by remember { mutableStateOf(Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { btOk = it; AudioOutput.refresh(ctx) }
    LaunchedEffect(Unit) { AudioOutput.refresh(ctx); if (!btOk) ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }
    Sheet(onClose) {
        Text("Play on", style = Ty.headlineSm, color = M.onSurface)
        Text("Choose where the sound comes out", style = Ty.labelMd, color = M.secondary, modifier = Modifier.padding(bottom = 10.dp))
        val activeOut = out.active()
        val autoSub = if (activeOut != null) "Playing on ${activeOut.name}" else "Follows your connected devices"
        OutputRow(Icons.Outlined.AutoMode, "Automatic", autoSub, out.preferredId == null) { AudioOutput.select(ctx, null); onClose() }
        out.devices.forEach { d ->
            val kindLabel = when (d.kind) { AudioOut.Kind.SPEAKER -> "This phone"; AudioOut.Kind.BLUETOOTH -> "Bluetooth"; AudioOut.Kind.WIRED -> "Wired"; AudioOut.Kind.USB -> "USB"; else -> "External" }
            val isPlayingHere = activeOut?.id == d.id
            val sub = if (isPlayingHere) "$kindLabel · Playing now" else kindLabel
            OutputRow(d.kind.icon, d.name, sub, out.preferredId == d.id, active = isPlayingHere) { AudioOutput.select(ctx, d); onClose() }
        }
        if (!out.hasExternal) Text("No Bluetooth or wired device connected. Pair one in your phone's Bluetooth settings and it will appear here.", style = Ty.labelMd, color = M.outline, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        if (!btOk) Text("Allow Bluetooth access to see your connected devices by name.", style = Ty.labelMd, color = M.secondary, modifier = Modifier.padding(top = 10.dp, start = 4.dp).clickable { ask.launch(Manifest.permission.BLUETOOTH_CONNECT) })
        SoftButton("Bluetooth settings", Icons.Outlined.Settings, Modifier.fillMaxWidth().padding(top = 12.dp), compact = true) {
            runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}

@Composable
private fun OutputRow(icon: ImageVector, title: String, sub: String, selected: Boolean, active: Boolean = false, onClick: () -> Unit) {
    val highlight = selected || active
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).background(if (highlight) M.primaryContainer.copy(alpha = if (selected) .3f else .16f) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (highlight) M.secondary else M.highest), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (highlight) Color.White else M.onVariant, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ty.bodyLg, color = if (highlight) M.secondary else M.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = Ty.labelSm, color = if (active) M.secondary else M.outline)
        }
        if (selected) Icon(Icons.Filled.Check, null, tint = M.secondary, modifier = Modifier.size(20.dp))
        else if (active) Equalizer(M.secondary)
    }
}
