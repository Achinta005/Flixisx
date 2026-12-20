package com.muxics.app;

import android.app.PendingIntent;
import android.content.Intent;
import androidx.annotation.NonNull;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

@UnstableApi
public class PlaybackService extends MediaSessionService {
    private MediaSession session;

    @Override public void onCreate() {
        super.onCreate();
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        session = new MediaSession.Builder(this, NativePlayer.get(this).player).setSessionActivity(open).build();
    }

    @Override public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo controller) { return session; }

    @Override public void onDestroy() {
        if (session != null) session.release();
        super.onDestroy();
    }
}
