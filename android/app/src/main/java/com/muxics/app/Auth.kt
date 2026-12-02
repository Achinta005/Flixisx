package com.muxics.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
                chain.proceed(if (t != null && !isAuthPath(req)) req.newBuilder().header("Authorization", "Bearer $t").build() else req)
            }
            .authenticator(object : Authenticator {
                override fun authenticate(route: Route?, response: Response): Request? {
                    if (isAuthPath(response.request) || response.request.header("X-Retried") != null) return null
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
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (busy) return
        if (!email.contains("@")) { error = "Enter a valid email"; return }
        if (pass.length < 6) { error = "Password must be at least 6 characters"; return }
        busy = true; error = null; info = null
        scope.launch2 {
            val r = vm.authenticate(register, name.trim(), email.trim(), pass)
            busy = false; error = r.error; info = r.info
            if (r.info != null) register = false
        }
    }

    Column(
        Modifier.fillMaxSize().background(M.surface).statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Flixisx", style = Ty.headlineLg, color = M.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(if (register) "Create your account" else "Sign in to your library", style = Ty.bodyMd, color = M.onVariant)
        Spacer(Modifier.height(28.dp))
        if (register) { Field(name, { name = it }, "Name"); Spacer(Modifier.height(12.dp)) }
        androidx.compose.material3.OutlinedTextField(
            value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedBorderColor = M.secondary, unfocusedBorderColor = M.outlineVariant, focusedLabelColor = M.secondary, unfocusedLabelColor = M.outline, cursorColor = M.secondary, focusedTextColor = M.onSurface, unfocusedTextColor = M.onSurface, focusedContainerColor = M.container, unfocusedContainerColor = M.container),
        )
        Spacer(Modifier.height(12.dp))
        androidx.compose.material3.OutlinedTextField(
            value = pass, onValueChange = { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedBorderColor = M.secondary, unfocusedBorderColor = M.outlineVariant, focusedLabelColor = M.secondary, unfocusedLabelColor = M.outline, cursorColor = M.secondary, focusedTextColor = M.onSurface, unfocusedTextColor = M.onSurface, focusedContainerColor = M.container, unfocusedContainerColor = M.container),
        )
        error?.let { Spacer(Modifier.height(12.dp)); Text(it, style = Ty.bodyMd, color = M.error, textAlign = TextAlign.Center) }
        info?.let { Spacer(Modifier.height(12.dp)); Text(it, style = Ty.bodyMd, color = M.success, textAlign = TextAlign.Center) }
        Spacer(Modifier.height(22.dp))
        Box(
            Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50)).background(M.gradient).clickable(enabled = !busy) { submit() },
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(if (register) "Create account" else "Sign in", style = Ty.labelLg, color = Color.White)
        }
        Spacer(Modifier.height(18.dp))
        Text(
            if (register) "Already have an account? Sign in" else "New here? Create an account", style = Ty.labelLg, color = M.secondary,
            modifier = Modifier.clickable { register = !register; error = null; info = null }.padding(8.dp),
        )
    }
}

private fun CoroutineScope.launch2(block: suspend () -> Unit) = launch { block() }
