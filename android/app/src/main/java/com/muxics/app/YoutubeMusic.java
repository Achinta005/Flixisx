package com.muxics.app;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

/** Public catalogue and lazy audio resolution, separate from authenticated Ficxus requests. */
final class YoutubeMusic {
    static final OkHttpClient http = new OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).build();
    static {
        NewPipe.init(new Downloader() {
            @Override public Response execute(Request request) throws IOException, ReCaptchaException {
                var payload = request.dataToSend();
                var target = new okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(),
                        payload == null ? null : RequestBody.create(payload, null));
                request.headers().forEach((key, values) -> values.forEach(value -> target.addHeader(key, value)));
                try (var response = http.newCall(target.build()).execute()) {
                    if (response.code() == 429) throw new ReCaptchaException("YouTube is rate limiting requests.", request.url());
                    return new Response(response.code(), response.message(), response.headers().toMultimap(),
                            response.body() == null ? "" : response.body().string(), response.request().url().toString());
                }
            }
        });
    }

    static JSObject search(String query, boolean videos) throws Exception {
        String filter = videos ? YoutubeSearchQueryHandlerFactory.VIDEOS : YoutubeSearchQueryHandlerFactory.MUSIC_SONGS;
        var extractor = ServiceList.YouTube.getSearchExtractor(query, Collections.singletonList(filter), "");
        extractor.fetchPage();
        var tracks = new JSArray();
        var seen = new HashSet<String>();
        for (var item : extractor.getInitialPage().getItems()) {
            if (!(item instanceof StreamInfoItem song) || song.getDuration() <= 0) continue;
            var url = HttpUrl.parse(song.getUrl());
            String id = url == null ? null : url.queryParameter("v");
            if (id == null || !id.matches("[A-Za-z0-9_-]{11}") || !seen.add(id)) continue;
            var images = song.getThumbnails();
            String art = images.isEmpty() ? "" : images.get(images.size() - 1).getUrl();
            tracks.put(new JSObject().put("_id", "youtube:" + id).put("youtubeVideoId", id)
                    .put("title", song.getName()).put("artist", song.getUploaderName()).put("album", "YouTube Music")
                    .put("duration", song.getDuration()).put("externalArtworkUrl", art));
        }
        return new JSObject().put("tracks", tracks);
    }

    static String audio(String id) throws IOException {
        if (!id.matches("[A-Za-z0-9_-]{11}")) throw new IOException("Invalid video ID.");
        try {
            var extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=" + id);
            extractor.fetchPage();
            AudioStream best = null;
            for (AudioStream stream : extractor.getAudioStreams()) {
                if (!stream.isUrl() || stream.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
                var url = HttpUrl.parse(stream.getContent());
                if (url == null || !url.isHttps() || !url.host().endsWith(".googlevideo.com")) continue;
                if (best == null || score(stream) > score(best)) best = stream;
            }
            if (best != null) return best.getContent();
        } catch (Exception e) { throw new IOException("YouTube audio unavailable.", e); }
        throw new IOException("No playable audio.");
    }

    private static int score(AudioStream stream) {
        return (stream.getAudioTrackType() == AudioTrackType.ORIGINAL ? 20000 : stream.getAudioTrackType() == null ? 10000 : 0)
                + stream.getAverageBitrate();
    }
}
