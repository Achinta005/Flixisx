package com.muxics.app;

import android.app.PictureInPictureParams;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.content.pm.ActivityInfo;
import android.text.TextUtils;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.ui.PlayerControlView;
import androidx.media3.ui.DefaultTimeBar;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.PlayerView;

@UnstableApi
public class VideoActivity extends AppCompatActivity {
    private PlayerView surface;
    private NativePlayer playback;
    private LinearLayout actions, details;
    private TextView progress;
    private FrameLayout root;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            var player = playback.player;
            long position = player.getCurrentPosition() / 1000;
            long total = player.getDuration() / 1000;
            progress.setText(total > 0 ? time(position) + "  /  " + time(total) + "    ·    " +
                    Math.max(0, (total - position) / 60) + " min left" : time(position));
            root.postDelayed(this, 1000);
        }
    };
    private String time(long seconds) {
        return String.format(java.util.Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
    private TextView label(CharSequence text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(size); view.setTextColor(color);
        view.setPadding(0, dp(5), 0, dp(5));
        return view;
    }
    private void action(String name, int icon, View.OnClickListener listener) {
        ImageButton button = new ImageButton(this);
        button.setContentDescription(name);
        button.setImageResource(icon);
        button.setColorFilter(Color.WHITE);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setOnClickListener(listener);
        actions.addView(button, dp(52), dp(52));
    }
    private final Player.Listener listener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) {
            if (!playback.hasVideo()) finish();
            else if (supportsPip() && Build.VERSION.SDK_INT >= 31) setPictureInPictureParams(pipParams());
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        playback = NativePlayer.get(this);
        if (!playback.hasVideo()) { finish(); return; }
        root = new FrameLayout(this);
        root.setBackgroundColor(0xff130f1e);
        surface = new PlayerView(this);
        surface.setPlayer(playback.player);
        surface.setShowSubtitleButton(true);
        surface.setShowNextButton(false);
        surface.setShowPreviousButton(false);
        surface.setControllerVisibilityListener((PlayerControlView.VisibilityListener) visibility -> {
            if (actions != null && !isInPictureInPictureMode() && landscape()) actions.setVisibility(visibility);
        });
        surface.setFullscreenButtonClickListener(full -> setRequestedOrientation(landscape()
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE));
        View bar = surface.findViewById(androidx.media3.ui.R.id.exo_progress);
        if (bar instanceof DefaultTimeBar timer) { timer.setPlayedColor(0xff2fd9f4); timer.setScrubberColor(0xff2fd9f4); }
        root.addView(surface);
        actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        action("Back", R.drawable.video_back, button -> finish());
        TextView heading = label("Now watching", 16, Color.WHITE);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        actions.addView(heading, new LinearLayout.LayoutParams(0,-2,1));
        if (supportsPip()) action("Picture-in-picture", R.drawable.video_pip, button -> enterPictureInPictureMode(pipParams()));
        root.addView(actions, new FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP));
        details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(dp(21), dp(18), dp(21), 0);
        TextView title = label(playback.player.getMediaMetadata().title, 23, Color.WHITE);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        details.addView(title);
        progress = label("", 14, 0xff2fd9f4);
        details.addView(progress);
        TextView metadata = label(playback.player.getMediaMetadata().subtitle, 14, 0xffb6aec7);
        details.addView(metadata);
        root.addView(details);
        layoutVideo();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            root.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(root);
        playback.player.addListener(listener);
        if (supportsPip() && Build.VERSION.SDK_INT >= 31) setPictureInPictureParams(pipParams());
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void layoutVideo() {
        boolean pip = isInPictureInPictureMode();
        boolean full = landscape() || pip;
        var window = new WindowInsetsControllerCompat(getWindow(), root);
        window.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (full) window.hide(WindowInsetsCompat.Type.systemBars());
        else window.show(WindowInsetsCompat.Type.systemBars());
        actions.setVisibility(pip || (full && !surface.isControllerFullyVisible()) ? View.GONE : View.VISIBLE);
        actions.setBackgroundColor(full ? 0x66000000 : Color.TRANSPARENT);
        details.setVisibility(full ? View.GONE : View.VISIBLE);
        surface.setUseController(!pip);
        surface.setFullscreenButtonState(landscape());
        var video = new FrameLayout.LayoutParams(-1, full ? -1 : dp(Math.min(320, getResources().getConfiguration().screenWidthDp * 10 / 16)));
        video.topMargin = full ? 0 : dp(56);
        surface.setLayoutParams(video);
        var info = new FrameLayout.LayoutParams(-1,-2);
        info.topMargin = video.topMargin + video.height;
        details.setLayoutParams(info);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (surface != null) layoutVideo();
    }

    @Override protected void onStart() {
        super.onStart();
        if (root != null) root.post(update);
    }

    private boolean supportsPip() { return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE); }

    private PictureInPictureParams pipParams() {
        var params = new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(playback.player.isPlaying());
        return params.build();
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < 31 && supportsPip() && playback.player.isPlaying()) enterPictureInPictureMode(pipParams());
    }

    @Override public void onPictureInPictureModeChanged(boolean inPip, Configuration configuration) {
        super.onPictureInPictureModeChanged(inPip, configuration);
        if (surface != null) layoutVideo();
    }

    @Override protected void onStop() {
        super.onStop();
        if (root != null) root.removeCallbacks(update);
        if (playback != null && playback.hasVideo() && !isInPictureInPictureMode() && !isChangingConfigurations()) playback.player.pause();
    }

    @Override protected void onDestroy() {
        if (playback != null) playback.player.removeListener(listener);
        if (surface != null) surface.setPlayer(null);
        super.onDestroy();
    }
}
