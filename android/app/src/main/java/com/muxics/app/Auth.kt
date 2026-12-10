package com.muxics.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.ImageLoaderFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Login state + the single OkHttp client used for API calls, ExoPlayer streaming and Coil covers.
 * Adds the Bearer token, and on a 401 transparently refreshes it once (or signs the user out).
 */
object Session {
    private var sp: SharedPreferences? = null
    private var client: OkHttpClient? = null
    @Volatile var onExpired: (() -> Unit)? = null
    private val json = "application/json".toMediaType()

    private fun prefs(ctx: Context) = sp ?: ctx.applicationContext.getSharedPreferences("muxics_auth", Context.MODE_PRIVATE).also { sp = it }

    var access: String? = null; private set
    var refresh: String? = null; private set
    var userId: String? = null; private set
    var email: String? = null; private set
    /** Last account whose data is cached on this device (survives logout so a different user triggers a wipe). */
    var cacheOwner: String? = null; private set

    fun client(ctx: Context): OkHttpClient = client ?: synchronized(this) { client ?: build(ctx.applicationContext).also { client = it } }

    private fun build(ctx: Context): OkHttpClient {
        val p = prefs(ctx)
        access = p.getString("access", null); refresh = p.getString("refresh", null)
        userId = p.getString("userId", null); email = p.getString("email", null); cacheOwner = p.getString("cacheOwner", null)
        val bare = OkHttpClient()
        return OkHttpClient.Builder()
            .callTimeout(0, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                val t = access
                chain.proceed(if (t != null && isOurServer(req) && !isAuthPath(req)) req.newBuilder().header("Authorization", "Bearer $t").build() else req)
            }
            .authenticator(object : Authenticator {
                override fun authenticate(route: Route?, response: Response): Request? {
                    if (!isOurServer(response.request) || isAuthPath(response.request) || response.request.header("X-Retried") != null) return null
                    val sent = response.request.header("Authorization")?.removePrefix("Bearer ")
                    synchronized(this@Session) {
                        // Another call already refreshed while we waited → just retry with the new token.
                        val cur = access
                        if (cur != null && cur != sent) return response.request.newBuilder().header("Authorization", "Bearer $cur").header("X-Retried", "1").build()
                        val rt = refresh ?: run { expire(ctx); return null }
                        val ok = runCatching {
                            val body = JSONObject().put("refresh_token", rt).toString().toRequestBody(json)
                            bare.newCall(Request.Builder().url("${Config.BASE_URL}/api/flixisx/auth/refresh").post(body).build()).execute().use { r ->
                                if (r.code == 401 || r.code == 403) return@runCatching false.also { expire(ctx) }
                                if (!r.isSuccessful) return@runCatching null
                                val s = JSONObject(r.body!!.string()).getJSONObject("data").getJSONObject("session")
                                save(ctx, s.getString("access_token"), s.optString("refresh_token").ifBlank { rt }, userId ?: "", email ?: "")
                                true
                            }
                        }.getOrNull()
                        return if (ok == true) response.request.newBuilder().header("Authorization", "Bearer $access").header("X-Retried", "1").build() else null
                    }
                }
            })
            .build()
    }

    /** The login token goes to the Flixisx server only: never to YouTube, Google Drive or the media workers. */
    private val serverHost: String? by lazy { Config.BASE_URL.toHttpUrlOrNull()?.host }
    private fun isOurServer(r: Request) = r.url.host == serverHost

    private fun isAuthPath(r: Request) = r.url.encodedPath.contains("/muxics/auth/")

    fun save(ctx: Context, a: String, r: String, uid: String, mail: String) {
        access = a; refresh = r; userId = uid; email = mail
        if (uid.isNotEmpty()) cacheOwner = uid
        prefs(ctx).edit().putString("access", a).putString("refresh", r).putString("userId", uid).putString("email", mail)
            .apply { if (uid.isNotEmpty()) putString("cacheOwner", uid) }.apply()
    }

    fun clear(ctx: Context) {
        access = null; refresh = null; userId = null; email = null
        prefs(ctx).edit().remove("access").remove("refresh").remove("userId").remove("email").apply()
    }

    private fun expire(ctx: Context) { clear(ctx); onExpired?.invoke() }
}

/** Coil covers go through the same authenticated client. */
class MuxicsApp : Application(), ImageLoaderFactory {
    val prefs by lazy { Prefs(this) }
    val api by lazy { Api(prefs) }
    val offline by lazy { OfflineManager(this, api, prefs) }
    internal val youtubeMusic: YouTubeMusicAdapter by lazy { NewPipeYouTubeMusicAdapter(Session.client(this)) }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).okHttpClient(Session.client(this)).crossfade(true)
        // Posters/covers never change for a given URL (the server versions them): keep up to 256 MB on disk and ignore HTTP cache headers.
        .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { coil.disk.DiskCache.Builder().directory(java.io.File(cacheDir, "image_cache")).maxSizeBytes(256L * 1024 * 1024).build() }
        .respectCacheHeaders(false).build()
}

@Composable
fun LoginScreen(vm: Vm) {
    var register by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current

    fun submit() {
        if (busy) return
        if (register && name.isBlank()) { error = "Tell us your name"; return }
        if (!email.trim().contains("@") || !email.trim().contains(".")) { error = "Enter a valid email address"; return }
        if (pass.length < 6) { error = "Password must be at least 6 characters"; return }
        focus.clearFocus(); busy = true; error = null; info = null
        scope.launch2 {
            val r = vm.authenticate(register, name.trim(), email.trim(), pass)
            busy = false; error = r.error; info = r.info
            if (r.info != null) register = false
        }
    }
    val fieldColors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedBorderColor = M.secondary, unfocusedBorderColor = Color.Transparent, focusedLabelColor = M.secondary, unfocusedLabelColor = M.outline,
        cursorColor = M.secondary, focusedTextColor = M.onSurface, unfocusedTextColor = M.onSurface,
        focusedContainerColor = M.container, unfocusedContainerColor = M.container,
        focusedLeadingIconColor = M.secondary, unfocusedLeadingIconColor = M.outline, focusedTrailingIconColor = M.onVariant, unfocusedTrailingIconColor = M.outline,
    )

    Box(Modifier.fillMaxSize().background(M.surface)) {
        // Soft violet → magenta glow behind the header.
        Box(Modifier.fillMaxWidth().height(360.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0x556D28D9), Color(0x22DB2777), Color.Transparent))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(64.dp))
            Box(Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(M.gradientDiag), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.ic_brand_mark), null, Modifier.fillMaxSize().padding(10.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("Flixisx", style = Ty.headlineLg, color = M.onSurface)
            Spacer(Modifier.height(6.dp))
            Text("Your music and movies, in one place", style = Ty.bodyMd, color = M.onVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(32.dp))

            // Sign in / Create account switch
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(M.container).padding(4.dp)) {
                listOf(false to "Sign in", true to "Create account").forEach { (isReg, label) ->
                    val on = register == isReg
                    Box(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(50)).then(if (on) Modifier.background(M.gradient) else Modifier)
                            .clickable { register = isReg; error = null; info = null },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, style = Ty.labelLg, color = if (on) Color.White else M.onVariant) }
                }
            }
            Spacer(Modifier.height(22.dp))

            if (register) {
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    leadingIcon = { androidx.compose.material3.Icon(Icons.Outlined.Person, null) },
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, imeAction = androidx.compose.ui.text.input.ImeAction.Next),
                    colors = fieldColors,
                )
                Spacer(Modifier.height(12.dp))
            }
            androidx.compose.material3.OutlinedTextField(
                value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                leadingIcon = { androidx.compose.material3.Icon(Icons.Outlined.Email, null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = androidx.compose.ui.text.input.ImeAction.Next),
                colors = fieldColors,
            )
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.OutlinedTextField(
                value = pass, onValueChange = { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                leadingIcon = { androidx.compose.material3.Icon(Icons.Outlined.Lock, null) },
                trailingIcon = {
                    androidx.compose.material3.IconButton(onClick = { show = !show }) {
                        androidx.compose.material3.Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (show) "Hide password" else "Show password")
                    }
                },
                visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }),
                supportingText = if (register) ({ Text("At least 6 characters", color = M.outline) }) else null,
                colors = fieldColors,
            )
            error?.let { Spacer(Modifier.height(14.dp)); Text(it, style = Ty.bodyMd, color = M.error, textAlign = TextAlign.Center) }
            info?.let { Spacer(Modifier.height(14.dp)); Text(it, style = Ty.bodyMd, color = M.success, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(50)).background(M.gradient).clickable(enabled = !busy) { submit() },
                contentAlignment = Alignment.Center,
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                else Text(if (register) "Create account" else "Sign in", style = Ty.labelLg, color = Color.White)
            }
            Spacer(Modifier.height(18.dp))
            Text(
                if (register) "Already have an account? Sign in" else "New here? Create an account", style = Ty.labelLg, color = M.secondary,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { register = !register; error = null; info = null }.padding(12.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun CoroutineScope.launch2(block: suspend () -> Unit) = launch { block() }
