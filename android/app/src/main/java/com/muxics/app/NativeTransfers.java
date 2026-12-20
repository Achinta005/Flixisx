package com.muxics.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.provider.OpenableColumns;
import android.util.Base64;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONObject;

/** Only picker handles, track IDs, and byte counters cross the WebView bridge. */
final class NativeTransfers {
    private final Context context;
    private final Ficxus api;
    private final Consumer<JSObject> emit;
    private final Map<String, Pick> picks = new ConcurrentHashMap<>();
    private final Map<String, Job> running = new ConcurrentHashMap<>();
    private final OkHttpClient drive = new OkHttpClient.Builder().followRedirects(false)
            .retryOnConnectionFailure(false).writeTimeout(120, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build();

    NativeTransfers(Context context, Consumer<JSObject> emit) {
        this.context = context.getApplicationContext();
        this.api = Ficxus.get(context);
        this.emit = emit;
    }

    private static final class Pick {
        final Uri uri;
        final String owner;
        final String type;
        final String name;
        final long size;
        HttpUrl url;
        JSONObject completion;
        boolean sent;
        Pick(Uri uri, String owner, String type, String name, long size) {
            this.uri = uri; this.owner = owner; this.type = type; this.name = name; this.size = size;
        }
    }

    private static String owner(Context context) throws IOException {
        Ficxus.Session session = Ficxus.get(context).session();
        if (session == null) throw new IOException("Sign in to access downloads.");
        return session.id();
    }

    static File directory(Context context, String owner) {
        String name = Base64.encodeToString(owner.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP | Base64.URL_SAFE);
        return new File(context.getFilesDir(), "downloads/" + name);
    }

    static File local(Context context, String id) throws IOException {
        if (!id.matches("[a-zA-Z0-9_-]{1,160}")) throw new IOException("Invalid media ID.");
        return new File(directory(context, owner(context)), id);
    }

    void setWifiOnly(boolean value) throws IOException {
        context.getSharedPreferences("wifi_only", Context.MODE_PRIVATE).edit().putBoolean(owner(context), value).apply();
    }

    private boolean wifiOnly(String id) {
        return context.getSharedPreferences("wifi_only", Context.MODE_PRIVATE).getBoolean(id, false);
    }

    JSObject files() throws IOException {
        File[] files = directory(context, owner(context)).listFiles();
        JSArray ids = new JSArray();
        if (files != null) for (File file : files) {
            if (file.isFile() && file.length() > 0 && !file.getName().endsWith(".part")) ids.put(file.getName());
        }
        return new JSObject().put("ids", ids).put("wifiOnly", wifiOnly(owner(context)));
    }

    void remove(String id) throws IOException {
        File file = local(context, id);
        if (file.exists() && !file.delete()) throw new IOException("Could not remove download.");
    }

    JSObject picked(Intent data, boolean video) throws Exception {
        JSArray files = new JSArray();
        var resolver = context.getContentResolver();
        var clip = data.getClipData();
        String account = owner(context);
        for (int i = 0; i < (clip == null ? 1 : clip.getItemCount()); i++) {
            Uri uri = clip == null ? data.getData() : clip.getItemAt(i).getUri();
            if (uri == null || !"content".equals(uri.getScheme())) continue;
            String type = resolver.getType(uri);
            if (type == null) type = video ? "video/mp4" : "audio/mpeg";
            try (var cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) continue;
                String key = UUID.randomUUID().toString();
                String name = cursor.getString(0);
                long size = cursor.getLong(1);
                picks.put(key, new Pick(uri, account, type, name, size));
                files.put(new JSObject().put("name", name).put("size", size).put("key", key).put("type", type));
            }
        }
        return new JSObject().put("files", files);
    }

    void cancel(String key) {
        picks.remove(key);
        Job job = running.get(key);
        if (job != null) {
            job.cancelled = true;
            Call call = job.call;
            if (call != null) call.cancel();
        }
    }

    void clear() {
        for (String key : running.keySet()) cancel(key);
        picks.clear();
    }

    static HttpUrl uploadUrl(String value) throws IOException {
        HttpUrl url = HttpUrl.parse(value);
        if (url == null || !url.isHttps() || url.port() != 443 || !url.username().isEmpty() || !url.password().isEmpty()
                || !(url.host().equals("www.googleapis.com") || url.host().equals("content.googleapis.com"))
                || !url.encodedPath().equals("/upload/drive/v3/files")
                || url.queryParameter("upload_id") == null || url.queryParameter("upload_id").isEmpty())
            throw new IOException("Invalid Drive upload session.");
        return url;
    }

    static long acceptedOffset(String received, long size) throws IOException {
        if (received == null) return 0;
        if (received.matches("bytes=0-[0-9]+")) {
            try {
                long next = Long.parseLong(received.substring(8)) + 1;
                if (next > 0 && next < size) return next;
            } catch (NumberFormatException ignored) { /* Reject invalid lengths below. */ }
        }
        throw new IOException("Unexpected Drive upload range.");
    }

    final class Job implements AutoCloseable {
        final String key;
        final String account;
        volatile boolean cancelled;
        volatile Call call;
        long lastProgress;

        Job(String key) throws IOException {
            this.key = key;
            account = owner(context);
            if (running.putIfAbsent(key, this) != null) throw new IOException("Transfer already active.");
        }

        void check() throws IOException {
            if (cancelled || !account.equals(owner(context))) throw new IOException("Transfer cancelled.");
        }

        void progress(long bytes, long total) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (bytes < total && now - lastProgress < 200) return;
            lastProgress = now;
            emit.accept(new JSObject().put("key", key).put("bytes", bytes).put("total", total));
        }

        @Override public void close() { running.remove(key, this); }

        private void checkNetwork() throws IOException {
            check();
            if (!wifiOnly(account)) return;
            var manager = context.getSystemService(ConnectivityManager.class);
            var capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
            if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                throw new IOException("Connect to Wi-Fi and retry.");
        }

        void download(String id, long expected) throws Exception {
            checkNetwork();
            File file = local(context, id);
            if (file.isFile()) return;
            File part = new File(file.getPath() + ".part");
            if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) throw new IOException("No download storage.");
            if (expected > 0 && part.length() >= expected) part.delete();
            long offset = part.length();
            Request.Builder request = new Request.Builder().url(Ficxus.stream(id)).header("Accept-Encoding","identity");
            if (offset > 0) request.header("Range", "bytes=" + offset + "-");
            call = api.playbackHttp.newCall(request.build());
            check();
            try (Response res = call.execute()) {
                if (!res.isSuccessful() || res.body() == null) {
                    if (res.code() == 416) part.delete();
                    throw new IOException("Download failed (HTTP " + res.code() + ").");
                }
                long total = res.body().contentLength();
                if (res.code() == 206) {
                    String range = res.header("Content-Range", "");
                    if (!range.startsWith("bytes " + offset + "-")) throw new IOException("Invalid download range.");
                    total = Long.parseLong(range.substring(range.indexOf('/') + 1));
                } else offset = 0;
                if (total < 0) total = expected;
                if (total <= 0 || (expected > 0 && expected != total)) throw new IOException("File size changed. Refresh your library.");
                try (var input = res.body().byteStream(); var out = new FileOutputStream(part, offset > 0)) {
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = input.read(buffer)) >= 0) {
                        if (android.os.SystemClock.elapsedRealtime() - lastProgress >= 200) checkNetwork();
                        out.write(buffer, 0, n);
                        offset += n;
                        progress(offset, total);
                    }
                }
                check();
                if (part.length() != total || !part.renameTo(file)) throw new IOException("Download incomplete. Retry to resume.");
            } finally {
                if (cancelled) part.delete();
            }
        }

        private JSONObject json(String path, JSONObject body) throws Exception {
            check();
            Ficxus.Result response = api.json("POST", path, body.toString());
            check();
            if (!response.successful()) throw new IOException(Ficxus.message(response));
            return response.body().startsWith("{") ? new JSONObject(response.body()) : new JSONObject();
        }

        void upload(JSONObject destination) throws Exception {
            Pick pick = picks.get(key);
            if (pick == null || !pick.owner.equals(account)) throw new IOException("Choose this file again.");
            if (pick.size <= 0) throw new IOException("The file is empty or its size is unknown.");
            String path = destination.has("connectionId") ? "drive/upload/" : "upload/";
            if (pick.url == null) {
                JSONObject session = json(path + "session", destination.put("name", pick.name)
                        .put("size", pick.size).put("mimeType", pick.type));
                HttpUrl url = uploadUrl(session.getString("url"));
                pick.completion = new JSONObject().put("trackId", session.getString("trackId")).put("fileId", session.getString("fileId"));
                if (destination.has("connectionId")) pick.completion.put("connectionId", destination.getString("connectionId"));
                pick.url = url;
                sendFile(pick, 0);
            } else if (!pick.sent) {
                sendFile(pick, put(pick, new byte[0], 0, 0));
            }
            pick.sent = true;
            json(path + "complete", pick.completion);
            picks.remove(key);
        }

        private void sendFile(Pick pick, long offset) throws IOException {
            if (offset == pick.size) return;
            var source = context.getContentResolver().openInputStream(pick.uri);
            if (source == null) throw new IOException("Choose this file again.");
            try (var input = new DataInputStream(source)) {
                long skip = offset;
                while (skip > 0) {
                    check();
                    long n = input.skip(skip);
                    if (n == 0) { input.readByte(); n = 1; }
                    skip -= n;
                }
                byte[] chunk = new byte[(int) Math.min(4 * 1024 * 1024, pick.size)];
                while (offset < pick.size) {
                    check();
                    int n = (int)Math.min(chunk.length, pick.size - offset);
                    input.readFully(chunk, 0, n);
                    if (offset + n == pick.size && input.read() >= 0) throw new IOException("File changed during upload.");
                    long accepted = put(pick, chunk, offset, n);
                    if (accepted != offset + n) throw new IOException("Upload interrupted. Retry to resume.");
                    offset = accepted;
                    progress(offset, pick.size);
                }
            }
        }

        private long put(Pick pick, byte[] data, long start, int length) throws IOException {
            String range = length == 0 ? "*" : start + "-" + (start + length - 1);
            call = drive.newCall(new Request.Builder().url(pick.url).header("Content-Range","bytes " + range + "/" + pick.size)
                    .put(RequestBody.create(data, MediaType.get(pick.type), 0, length)).build());
            check();
            try (Response response = call.execute()) {
                if (response.code() == 200 || response.code() == 201) return pick.size;
                if (response.code() == 308) return acceptedOffset(response.header("Range"), pick.size);
                if (response.code() == 404 || response.code() == 410) pick.url = null;
                throw new IOException("Drive upload failed (HTTP " + response.code() + ").");
            }
        }
    }
}
