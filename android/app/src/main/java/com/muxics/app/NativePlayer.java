package com.muxics.app;

import android.content.Context;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

@UnstableApi
final class NativePlayer {
    private static NativePlayer instance;

    static NativePlayer get(Context context) {
        if (instance == null) instance = new NativePlayer(context.getApplicationContext());
        return instance;
    }

    final ExoPlayer player;
    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Consumer<JSObject> observer;
    private String error;
    private Consumer<JSObject> positionObserver;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (positionObserver != null && player.isPlaying()) {
                positionObserver.accept(new JSObject().put("index",player.getCurrentMediaItemIndex())
                        .put("position", Math.max(0, player.getCurrentPosition()) / 1000.0));
                ui.postDelayed(this, 650);
            }
        }
    };

    private NativePlayer(Context context) {
        this.context = context;
        var mediaHttp = new OkHttpDataSource.Factory(request ->
                request.url().host().endsWith(".googlevideo.com")
                        ? YoutubeMusic.http.newCall(request)
                        : Ficxus.get(context).playbackHttp.newCall(request));
        var sources = new ResolvingDataSource.Factory(new DefaultDataSource.Factory(context, mediaHttp), spec -> {
            if ("youtube".equals(spec.uri.getScheme())) {
                return spec.withUri(Uri.parse(YoutubeMusic.audio(spec.uri.getLastPathSegment())));
            }
            if ("library".equals(spec.uri.getScheme())) {
                String id = spec.uri.getLastPathSegment();
                var file = NativeTransfers.local(context, id);
                return spec.withUri(file.isFile() ? Uri.fromFile(file) : Uri.parse(Ficxus.stream(id).toString()));
            }
            return spec;
        });
        var renderers = new DefaultRenderersFactory(context).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        player = new ExoPlayer.Builder(context, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(sources))
                .setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException failure) {
                error = "Couldn’t play this stream.";
                Throwable cause = failure.getCause();
                if (cause instanceof HttpDataSource.InvalidResponseCodeException response) {
                    error = "Couldn’t play this stream (HTTP " + response.responseCode + ").";
                }
                if (BuildConfig.DEBUG) Log.w("FlixisxPlayback", failure.getErrorCodeName() + " · " + error);
                emit();
            }

            @Override public void onEvents(Player player, Player.Events events) {
                updateObserver();
            }
        });
    }

    void observe(Consumer<JSObject> callback, Consumer<JSObject> position) {
        positionObserver = position;
        observer = callback;
        updateObserver();
    }

    private void updateObserver() {
        ui.removeCallbacks(tick);
        emit();
        if (positionObserver != null && player.isPlaying()) ui.postDelayed(tick, 650);
    }

    private void emit() { if (observer != null) observer.accept(snapshot()); }

    private JSONObject info(MediaItem media) {
        if (media.localConfiguration != null && media.localConfiguration.tag instanceof JSONObject item) return item;
        return new JSObject();
    }

    boolean hasVideo() {
        MediaItem item = player.getCurrentMediaItem();
        return item != null && info(item).optString("kind").equals("video");
    }

    JSObject snapshot() {
        JSArray items = new JSArray();
        for (int index = 0; index < player.getMediaItemCount(); index++) items.put(info(player.getMediaItemAt(index)));
        MediaItem item = player.getCurrentMediaItem();
        long durationMs = player.getDuration();
        double duration = durationMs != C.TIME_UNSET ? durationMs / 1000.0 : item == null ? 0 : info(item).optDouble("duration", 0);
        return new JSObject().put("items", items).put("index", item == null ? -1 : player.getCurrentMediaItemIndex())
                .put("playing", player.isPlaying()).put("buffering", player.getPlaybackState() == Player.STATE_BUFFERING)
                .put("position", Math.max(0, player.getCurrentPosition()) / 1000.0).put("duration", duration)
                .put("repeat", player.getRepeatMode() != Player.REPEAT_MODE_OFF).put("shuffle", player.getShuffleModeEnabled())
                .put("ended", player.getPlaybackState() == Player.STATE_ENDED).put("error", error);
    }

    void load(JSONArray items, int index, double position, Context activity) throws Exception {
        if (Ficxus.get(context).session() == null) throw new IllegalStateException("Sign in to play media.");
        if (index < 0 || index >= items.length() || items.length() > 2000) throw new IllegalArgumentException("Choose a playable item.");
        List<MediaItem> queue = buildItems(items);
        error = null;
        player.setShuffleModeEnabled(false);
        player.setMediaItems(queue, index, millis(position));
        context.startService(new Intent(context, PlaybackService.class));
        player.prepare();
        player.play();
        if (hasVideo()) showVideo(activity);
    }

    void enqueue(JSONArray items, boolean next) throws Exception {
        if (items.length() + player.getMediaItemCount() > 2000) throw new IllegalArgumentException("Queue is full.");
        player.setShuffleModeEnabled(false);
        player.addMediaItems(next ? player.getCurrentMediaItemIndex() + 1 : player.getMediaItemCount(), buildItems(items));
    }

    private List<MediaItem> buildItems(JSONArray items) throws Exception {
        List<MediaItem> queue = new ArrayList<>();
        for (int number = 0; number < items.length(); number++) {
            JSONObject input = items.getJSONObject(number);
            String id = input.getString("id");
            String video = input.optString("youtubeVideoId");
            boolean youtube = video.matches("[A-Za-z0-9_-]{11}") && id.equals("youtube:" + video);
            if (!youtube && !id.matches("[A-Za-z0-9_-]{1,160}")) throw new IllegalArgumentException("Invalid media ID.");
            JSONObject meta = new JSONObject().put("id", id).put("title", input.optString("title"))
                    .put("artist", input.optString("artist")).put("duration", input.optDouble("duration", 0))
                    .put("kind", input.optString("kind").equals("video") ? "video" : "audio");
            if (youtube) meta.put("youtubeVideoId", video).put("externalArtworkUrl",input.optString("externalArtworkUrl"));
            String format = input.optString("mimeType").replace("video/", "").toUpperCase(java.util.Locale.ROOT);
            int height = input.optInt("height");
            if (height > 0) format += "  ·  " + height + "p";
            queue.add(new MediaItem.Builder().setMediaId(id).setTag(meta).setUri(youtube ? "youtube://audio/" + video : "library://stream/" + id)
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(meta.optString("title"))
                            .setArtist(meta.optString("artist")).setSubtitle(format).build()).build());
        }
        return queue;
    }

    private void output(Context activity) {
        var manager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        List<AudioDeviceInfo> routes = new ArrayList<>();
        List<String> names = new ArrayList<>();
        names.add("Automatic");
        for (var device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            String label = switch (device.getType()) {
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker";
                case AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones";
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26, 27 -> "Bluetooth · " + device.getProductName();
                case AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_HDMI -> device.getProductName().toString();
                default -> null;
            };
            if (label != null && !names.contains(label)) { names.add(label); routes.add(device); }
        }
        new AlertDialog.Builder(activity).setTitle("Audio output")
                .setItems(names.toArray(new String[0]), (dialog, i) -> player.setPreferredAudioDevice(i == 0 ? null : routes.get(i - 1)))
                .show();
    }

    void control(String action, double value, Context activity) {
        switch (action) {
            case "toggle" -> {
                if (player.isPlaying()) player.pause();
                else if (player.getMediaItemCount() > 0) {
                    if (player.getPlayerError() != null) { error = null; player.prepare(); }
                    if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
                    player.play();
                }
            }
            case "seek" -> player.seekTo(millis(value));
            case "previous" -> { if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem(); }
            case "next" -> { if (player.hasNextMediaItem()) player.seekToNextMediaItem(); }
            case "jump" -> { if (value >= 0 && value < player.getMediaItemCount()) player.seekToDefaultPosition((int) value); }
            case "shuffle" -> player.setShuffleModeEnabled(!player.getShuffleModeEnabled());
            case "repeat" -> player.setRepeatMode(player.getRepeatMode() == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            case "output" -> output(activity);
            case "up", "down", "remove" -> {
                int from = (int)value;
                if (from < 0 || from >= player.getMediaItemCount()) break;
                player.setShuffleModeEnabled(false);
                if ("remove".equals(action)) {
                    if (from != player.getCurrentMediaItemIndex()) player.removeMediaItem(from);
                } else {
                    int to = from + ("up".equals(action) ? -1 : 1);
                    if (to >= 0 && to < player.getMediaItemCount()) player.moveMediaItem(from, to);
                }
            }
            case "showVideo" -> { if (hasVideo()) showVideo(activity); }
            case "stop" -> {
                error = null;
                player.stop();
                player.clearMediaItems();
                context.stopService(new Intent(context, PlaybackService.class));
            }
            default -> throw new IllegalArgumentException("Unknown playback action.");
        }
        emit();
    }

    private static long millis(double seconds) { return Double.isFinite(seconds) ? Math.max(0, Math.round(seconds * 1000)) : 0; }

    private void showVideo(Context activity) {
        activity.startActivity(new Intent(activity, VideoActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }
}
