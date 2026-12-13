package com.muxics.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

internal fun parseYtTaste(raw: String): YtTaste {
    val o = JSONObject(raw)
    val liked = o.optJSONArray("liked")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { v ->
            val id = v.getString("id")
            Track(
                id = "youtube:$id", title = v.optString("title"), artist = v.optString("artist"), album = "",
                duration = v.optInt("duration"), folderId = "", mimeType = "", size = 0, hasCover = true,
                youtubeVideoId = id, externalArtworkUrl = v.optString("thumbnail").ifBlank { null },
            )
        }
    }.orEmpty()
    val channels = o.optJSONArray("channels")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { c ->
            YouTubeMusicResult.Collection(
                url = "https://www.youtube.com/channel/${c.getString("id")}", title = c.optString("title"), subtitle = "Subscribed",
                artwork = c.optString("thumbnail").ifBlank { null }, type = YouTubeMusicFilter.CHANNELS,
            )
        }
    }.orEmpty()
    return YtTaste(liked, channels)
}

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

/** Settings ▸ Account: your login and the linked YouTube account as two compact rows, like every other settings group. */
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
    if (disconnect && linked != null) YtDisconnectDialog(linked, { disconnect = false; vm.ytUnlink() }, { disconnect = false })
    SettingsGroup("Account & Connected Services") {
        SettingsRow(
            Icons.Outlined.Person,
            vm.userEmail ?: "Signed in",
            "Private cloud library",
            tint = M.primary,
            trailing = {
                Text(
                    "Sign out",
                    style = Ty.labelLg,
                    color = M.error,
                    modifier = Modifier.clip(CircleShape).background(M.error.copy(alpha = .12f)).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            },
        ) { signOut = true }
        androidx.compose.material3.HorizontalDivider(color = M.outlineVariant.copy(alpha = .5f), modifier = Modifier.padding(horizontal = 14.dp))
        SettingsRow(
            Icons.Filled.PlayArrow,
            "YouTube",
            if (linked != null) "Connected as $linked" else "Syncs liked songs & subscribed channels",
            tint = Color(0xFFFF0033),
            trailing = {
                val col = if (linked != null) M.error else M.secondary
                Text(
                    if (linked != null) "Disconnect" else "Connect",
                    style = Ty.labelLg,
                    color = col,
                    modifier = Modifier.clip(CircleShape).background(col.copy(alpha = .12f)).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            },
        ) {
            if (linked != null) disconnect = true else connector.connect()
        }
    }
}
