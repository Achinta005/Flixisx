package com.muxics.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class UpdateInfo(val version: String, val notes: String, val url: String, val size: Long)

/**
 * Desktop and Android publish to the same repository. Only stable Android releases with an APK qualify.
 * Uses its own plain client: the app's Session client carries the user's auth token, which must never go to GitHub.
 */
object Updater {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build()
    private val androidTag = Regex("""(?:android-v?|v)([0-9]+\.[0-9]+\.[0-9]+)""")

    /** "v2.10.1" > "2.9.0": numeric, segment by segment. */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return false
    }

    internal fun selectUpdate(body: String, installed: String): UpdateInfo? {
        var best: UpdateInfo? = null
        for (entry in readArray(body)) {
            val release = entry.jsonObject
            if (release.flag("draft") || release.flag("prerelease")) continue
            val version = androidTag.matchEntire(release.text("tag_name"))?.groupValues?.get(1) ?: continue
            if (!isNewer(version, best?.version ?: installed)) continue
            val apk = release.array("assets")?.firstOrNull {
                it.jsonObject.text("name").endsWith(".apk", ignoreCase = true)
            }?.jsonObject ?: continue
            val url = apk.text("browser_download_url")
            if (url.isBlank()) continue
            best = UpdateInfo(version, release.text("body").trim(), url, apk.long("size"))
        }
        return best
    }

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=100")
            .header("Accept", "application/vnd.github+json").build()
        val body = client.newCall(req).execute().use { r ->
            if (r.code == 404) return@withContext null   // no release published yet (or repo is private)
            if (!r.isSuccessful) throw IOException("GitHub ${r.code}")
            r.body!!.string()
        }
        selectUpdate(body, BuildConfig.VERSION_NAME)
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }
    fun apkFile(ctx: Context, v: UpdateInfo) = File(dir(ctx), "Flixisx-${v.version}.apk")

    /** A previously completed download of exactly this release, if still on disk. */
    fun downloaded(ctx: Context, v: UpdateInfo): File? = apkFile(ctx, v).takeIf { it.exists() && (v.size <= 0 || it.length() == v.size) }

    /** Downloads (resuming a partial `.part` file if one exists) and returns the finished APK. Old versions' files are removed. */
    suspend fun download(ctx: Context, v: UpdateInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        downloaded(ctx, v)?.let { return@withContext it }
        val final = apkFile(ctx, v); val part = File(final.path + ".part")
        dir(ctx).listFiles()?.filter { it != final && it != part }?.forEach { it.delete() }
        val have = if (part.exists()) part.length() else 0L
        val rb = Request.Builder().url(v.url)
        if (have > 0) rb.header("Range", "bytes=$have-")
        client.newCall(rb.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download failed (${r.code})")
            val resumed = r.code == 206
            val offset = if (resumed) have else 0L
            val total = offset + (r.body!!.contentLength().takeIf { it > 0 } ?: 0L)
            java.io.FileOutputStream(part, resumed).use { out ->
                r.body!!.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024); var done = offset; var n: Int; var lastT = 0L
                    while (input.read(buf).also { n = it } >= 0) {
                        out.write(buf, 0, n); done += n
                        val now = System.nanoTime()
                        if (total > 0 && now - lastT > 150_000_000L) { lastT = now; onProgress((done.toFloat() / total).coerceIn(0f, 1f)) }
                    }
                }
            }
        }
        if (v.size > 0 && part.length() != v.size) { part.delete(); throw IOException("Download was incomplete, please retry") }
        part.renameTo(final)
        onProgress(1f)
        final
    }

    /** Opens the system installer. Returns false if the user first has to allow "install unknown apps" (we open that screen). */
    fun install(ctx: Context, apk: File): Boolean {
        val app = ctx.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
        app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
