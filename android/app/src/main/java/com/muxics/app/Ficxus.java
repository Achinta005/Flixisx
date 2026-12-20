package com.muxics.app;

import android.content.Context;
import android.util.Base64;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import okhttp3.Authenticator;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONObject;

final class Ficxus {
    static final String ORIGIN = "https://server.achinta.me";
    private static final HttpUrl BASE = HttpUrl.get(ORIGIN + "/api/flixisx/");
    private static final MediaType JSON = MediaType.get("application/json");
    private static final Set<String> JSON_RESOURCES = values("tracks", "folders", "playlists", "favourites", "drive", "youtube", "sync", "video", "upload");
    private static final Set<String> VERBS = values("GET", "POST", "PATCH", "PUT", "DELETE");
    private static final Set<String> COVER_TYPES = values("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif");
    private static final int COVER_LIMIT = 2 * 1024 * 1024;
    private static Ficxus instance;

    record Session(String id, String email, String access, String refresh) {
        JSONObject serialize() throws Exception {
            return new JSONObject().put("id", id).put("email", email).put("access", access).put("refresh", refresh);
        }
    }
    record Result(int status, String body) {
        boolean successful() { return status >= 200 && status < 300; }
    }
    private record RequestOwner(long generation) {}

    static synchronized Ficxus get(Context context) {
        if (instance == null) instance = new Ficxus(context.getApplicationContext());
        return instance;
    }

    private final Object stateLock = new Object();
    private final Object refreshLock = new Object();
    private final SessionStore store;
    private final OkHttpClient publicClient = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).authenticator(Authenticator.NONE).build();
    final OkHttpClient authenticated;
    final OkHttpClient playbackHttp;
    private volatile Session session;
    private volatile long generation;
    volatile Runnable onExpired;

    private Ficxus(Context context) {
        store = new SessionStore(context);
        JSONObject saved = store.read();
        if (saved != null && !saved.optString("id").trim().isEmpty() && !saved.optString("access").trim().isEmpty() && !saved.optString("refresh").trim().isEmpty()) {
            session = new Session(saved.optString("id"), saved.optString("email"), saved.optString("access"), saved.optString("refresh"));
        }
        authenticated = publicClient.newBuilder()
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    if (!sameApi(request.url())) throw new IOException("Invalid media request origin.");
                    synchronized (stateLock) {
                        Session current = session;
                        if (current == null) throw new IOException("Sign in to continue.");
                        request = request.newBuilder().tag(RequestOwner.class, new RequestOwner(generation))
                                .header("Authorization", "Bearer " + current.access()).build();
                    }
                    return chain.proceed(request);
                })
                .authenticator((route, response) -> retry(response))
                .build();
        playbackHttp = authenticated.newBuilder()
                .followRedirects(true)
                .addNetworkInterceptor(chain -> {
                    Request request = chain.request();
                    if (!sameApi(request.url())) request = request.newBuilder().removeHeader("Authorization").build();
                    return chain.proceed(request);
                })
                .build();
    }

    Session session() { return session; }

    Session signIn(String email, String password) throws Exception {
        Result result = send(publicClient, "POST", requirePath("auth/login"),
                new JSONObject().put("email", email).put("password", password).toString(), null);
        if (!result.successful()) throw new IOException(message(result));
        JSONObject data = new JSONObject(result.body()).getJSONObject("data");
        JSONObject tokens = data.getJSONObject("session");
        Session next = new Session(data.getJSONObject("user").getString("id"), email,
                tokens.getString("access_token"), tokens.getString("refresh_token"));
        if (next.id().trim().isEmpty() || next.access().trim().isEmpty() || next.refresh().trim().isEmpty()) throw new IOException("Sign-in did not return a session.");
        synchronized (stateLock) {
            store.save(next.serialize());
            generation++;
            session = next;
        }
        return next;
    }

    void signOut() throws IOException {
        Session old;
        synchronized (stateLock) {
            old = session;
            clear();
        }
        authenticated.dispatcher().cancelAll();
        if (old != null) send(publicClient, "POST", requirePath("auth/logout"), null, old.access());
    }

    private void clear() {
        generation++;
        session = null;
        store.clear();
    }

    private Request retry(Response response) throws IOException {
        Request previous = response.request();
        RequestOwner owner = previous.tag(RequestOwner.class);
        if (owner == null || owner.generation() != generation || response.priorResponse() != null || !sameApi(previous.url())) return null;
        synchronized (refreshLock) {
            Session current = session;
            if (current == null || owner.generation() != generation) return null;
            if (!("Bearer " + current.access()).equals(previous.header("Authorization"))) {
                return previous.newBuilder().header("Authorization", "Bearer " + current.access()).build();
            }
            try {
                Result renewed = send(publicClient, "POST", requirePath("auth/refresh"),
                        new JSONObject().put("refresh_token", current.refresh()).toString(), null);
                synchronized (stateLock) {
                    if (owner.generation() != generation) return null;
                    if (renewed.status() == 401 || renewed.status() == 403) {
                        clear();
                        Runnable expired = onExpired;
                        if (expired != null) expired.run();
                        return null;
                    }
                    if (!renewed.successful()) return null;
                    JSONObject tokens = new JSONObject(renewed.body()).getJSONObject("data").getJSONObject("session");
                    String access = tokens.getString("access_token");
                    if (access.trim().isEmpty()) return null;
                    String refresh = tokens.optString("refresh_token");
                    Session next = new Session(current.id(), current.email(), access, refresh.trim().isEmpty() ? current.refresh() : refresh);
                    store.save(next.serialize());
                    session = next;
                    return previous.newBuilder().header("Authorization", "Bearer " + access).build();
                }
            } catch (Exception unavailable) {
                throw new IOException("Could not renew the Flixisx session.", unavailable);
            }
        }
    }

    Result json(String method, String path, String body) throws IOException {
        if (!VERBS.contains(method)) throw new IOException("Unsupported Ficxus method.");
        HttpUrl url = requirePath(path);
        if (method.equals("POST") && path.equals("auth/register")) return send(publicClient, method, url, body, null);
        String resource = url.pathSegments().get(2);
        if (!JSON_RESOURCES.contains(resource)) throw new IOException("Unsupported Ficxus resource.");
        long started = generation;
        Result result = send(authenticated, method, url, body, null);
        if (started != generation) throw new IOException("The Flixisx account changed.");
        return result;
    }

    String cover(String id, int version) throws IOException {
        long started = generation;
        HttpUrl.Builder cover = BASE.newBuilder().addPathSegment("tracks").addPathSegment(id).addPathSegment("cover");
        if (version > 0) cover.addQueryParameter("v", Integer.toString(version));
        try (Response response = authenticated.newCall(new Request.Builder().url(cover.build()).build()).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > COVER_LIMIT) throw new IOException("Artwork unavailable.");
            MediaType contentType = body.contentType();
            String mime = contentType == null ? "" : contentType.type() + "/" + contentType.subtype();
            if (!COVER_TYPES.contains(mime)) throw new IOException("Unsupported artwork format.");
            var source = body.source();
            source.request(COVER_LIMIT + 1L);
            if (source.getBuffer().size() > COVER_LIMIT || started != generation) throw new IOException("Artwork unavailable.");
            return "data:" + mime + ";base64," + Base64.encodeToString(source.readByteArray(), Base64.NO_WRAP);
        }
    }

    static HttpUrl stream(String mediaId) {
        return BASE.newBuilder().addPathSegment("stream").addPathSegment(mediaId).build();
    }

    private static Result send(OkHttpClient client, String method, HttpUrl url, String body, String bearer) throws IOException {
        RequestBody payload = body == null && (method.equals("GET") || method.equals("DELETE")) ? null : RequestBody.create(body == null ? "{}" : body, JSON);
        Request.Builder request = new Request.Builder().url(url).header("Accept", "application/json").method(method, payload);
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        try (Response response = client.newCall(request.build()).execute()) {
            ResponseBody responseBody = response.body();
            return new Result(response.code(), responseBody == null ? "" : responseBody.string());
        }
    }

    private static HttpUrl requirePath(String path) throws IOException {
        HttpUrl url = BASE.resolve(path);
        if (url == null || !sameApi(url) || url.fragment() != null || url.pathSegments().size() < 3) throw new IOException("Invalid Ficxus request.");
        return url;
    }

    private static boolean sameApi(HttpUrl url) {
        return url.scheme().equals(BASE.scheme()) && url.host().equals(BASE.host()) && url.port() == BASE.port()
                && url.username().isEmpty() && url.password().isEmpty() && url.encodedPath().startsWith(BASE.encodedPath());
    }

    static String message(Result result) {
        try {
            String message = new JSONObject(result.body()).optString("message");
            if (!message.trim().isEmpty()) return message;
        } catch (Exception ignored) { /* Fall back to the HTTP status. */ }
        return "Ficxus returned HTTP " + result.status() + ".";
    }

    private static Set<String> values(String... values) { return new HashSet<>(Arrays.asList(values)); }
}
