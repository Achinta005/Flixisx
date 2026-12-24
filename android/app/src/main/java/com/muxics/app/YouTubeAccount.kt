package com.muxics.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Songs the linked account liked and channels it subscribes to (from the server, official YouTube Data API). */
internal class YtTaste(val liked: List<Track>, val channels: List<YouTubeMusicResult.Collection>)

internal fun parseUnifiedTaste(raw: String): YtTaste {
    val o = JSONObject(raw)
    val likedArr = o.optJSONArray("youtubeLiked") ?: o.optJSONArray("liked")
    val liked = likedArr?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { v ->
            val id = v.getString("id")
            Track(
                id = "youtube:$id", title = v.optString("title"), artist = v.optString("artist"), album = "",
                duration = v.optInt("duration"), folderId = "", mimeType = "", size = 0, hasCover = true,
                youtubeVideoId = id, externalArtworkUrl = v.optString("thumbnail").ifBlank { null },
            )
        }
    }.orEmpty()
    val channelsArr = o.optJSONArray("youtubeChannels") ?: o.optJSONArray("channels")
    val channels = channelsArr?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { c ->
            YouTubeMusicResult.Collection(
                url = "https://www.youtube.com/channel/${c.getString("id")}", title = c.optString("title"), subtitle = "Subscribed",
                artwork = c.optString("thumbnail").ifBlank { null }, type = YouTubeMusicFilter.CHANNELS,
            )
        }
    }.orEmpty()
    return YtTaste(liked, channels)
}

internal fun parseYtTaste(raw: String): YtTaste = parseUnifiedTaste(raw)

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/**
 * Handle for the "Connect YouTube" flow: [connect] opens Google's consent screen, hands the one-time code to the server
 * and stores the returned link token. [onError] gets a user-readable message.
 */
internal class YtConnector(val connect: () -> Unit)

@Composable
internal fun rememberYtConnector(vm: Vm, onError: (String) -> Unit): YtConnector {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = { code: String ->
        scope.launch {
            try {
                val r = JSONObject(vm.api.ytLink(code))
                vm.ytLinked(r.optString("email").ifBlank { r.optString("name", "YouTube") })
            } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e.message ?: "Couldn’t connect YouTube") }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        try {
            val code = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(res.data).serverAuthCode
            if (code != null) link(code) else onError("Google returned no sign-in code")
        } catch (e: Exception) { onError(e.message ?: "Couldn’t connect YouTube") }
    }
    return remember {
        YtConnector {
            val activity = ctx.activity()
            if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank() || activity == null) { onError("YouTube sign-in isn’t set up in this build"); return@YtConnector }
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/youtube.readonly"), Scope("openid"), Scope("email"), Scope("profile")))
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

@Composable
internal fun YtDisconnectDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Disconnect YouTube?") },
        text = { Text("$name will be unlinked. Home and Search go back to suggestions from this phone’s history.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Disconnect") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun AccountGroup(vm: Vm) {
    val ctx = LocalContext.current
    val connector = rememberYtConnector(vm) { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
    var signOut by remember { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    val linked = vm.ytAccount
    if (signOut) AlertDialog(
        onDismissRequest = { signOut = false },
        title = { Text("Sign out?") },
        text = { Text("Playback stops and the library cached on this phone is hidden until you sign in again.") },
        confirmButton = { TextButton(onClick = { signOut = false; vm.logout() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { signOut = false }) { Text("Cancel") } },
    )
    if (disconnect && linked != null) {
        YtDisconnectDialog(linked, { disconnect = false; vm.ytUnlink() }, { disconnect = false })
    }
    SettingsSection("Account & Connected Services") {
        SettingsCard {
            SettingsEntry(
                SettingsIcon.Person, SettingsTone.Primary, vm.userEmail ?: "Signed in", "Private cloud library",
                trailing = { SettingsPill("Sign out", onClick = { signOut = true }) },
            )
            SettingsDivider()
            SettingsEntry(
                SettingsIcon.Play, SettingsTone.YouTube,
                if (linked != null) "Connected as $linked" else "YouTube not connected",
                "Syncs liked songs & subscribed channels",
                trailing = {
                    SettingsPill(if (linked != null) "Disconnect" else "Connect", onClick = {
                        if (linked != null) disconnect = true else connector.connect()
                    })
                },
            )
        }
    }
}
