package com.muxics.app;

import android.app.Activity;
import android.content.Intent;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.media3.common.util.UnstableApi;
import com.getcapacitor.JSArray;
import com.getcapacitor.annotation.ActivityCallback;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import java.util.Arrays;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

@UnstableApi
@CapacitorPlugin(name = "FlixisxNative")
public class FlixisxPlugin extends Plugin {
    private final ExecutorService network = Executors.newFixedThreadPool(4);

    private NativeTransfers transfers;
    private ActivityResultLauncher<IntentSenderRequest> consent;
    private PluginCall pending;
    private String pendingOwner;

    @Override public void load() {
        transfers = new NativeTransfers(getContext(), event -> notifyListeners("transferProgress", event));
        consent = getActivity().registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (pending == null) return;
            if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                rejectConsent("Google sign-in cancelled.");
                return;
            }
            try {
                completeConsent(Identity.getAuthorizationClient(getActivity())
                        .getAuthorizationResultFromIntent(result.getData()).getServerAuthCode());
            } catch (Exception error) { rejectConsent("Could not authorize Google account."); }
        });
        Ficxus.get(getContext()).onExpired = () -> getActivity().runOnUiThread(() -> {
            transfers.clear();
            NativePlayer.get(getContext()).control("stop", 0, getActivity());
            notifyListeners("sessionExpired", new JSObject());
        });
    }

    @PluginMethod public void ping(PluginCall call) {
        call.resolve(new JSObject().put("apiOrigin", Ficxus.ORIGIN));
    }

    @PluginMethod public void account(PluginCall call) {
        call.resolve(accountResult(Ficxus.get(getContext()).session()));
    }

    @PluginMethod public void legacyLibrary(PluginCall call) {
        run(call, () -> LegacyLibrary.read(getContext(), call.getString("owner", "")));
    }

    @PluginMethod public void signIn(PluginCall call) {
        run(call, () -> accountResult(Ficxus.get(getContext()).signIn(call.getString("email", ""), call.getString("password", ""))));
    }

    @PluginMethod public void signOut(PluginCall call) {
        transfers.clear();
        run(call, () -> { Ficxus.get(getContext()).signOut(); return new JSObject(); });
    }

    @PluginMethod public void request(PluginCall call) {
        run(call, () -> {
            Ficxus.Result result = Ficxus.get(getContext()).json(call.getString("method", "GET"), call.getString("path", ""), call.getString("body"));
            return new JSObject().put("status", result.status()).put("body", result.body());
        });
    }

    @PluginMethod public void cover(PluginCall call) {
        run(call, () -> new JSObject().put("url", Ficxus.get(getContext()).cover(call.getString("id", ""), call.getInt("version", 0))));
    }

    @PluginMethod public void pickFiles(PluginCall call) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(call.getBoolean("video", false) ? "video/*" : "audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(call, pick, "onPicked");
    }

    @ActivityCallback private void onPicked(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            call.resolve(new JSObject().put("files", new JSArray()));
            return;
        }
        run(call, () -> transfers.picked(result.getData(), call.getBoolean("video", false)));
    }

    @PluginMethod public void offlineFiles(PluginCall call) { run(call, transfers::files); }

    @PluginMethod public void setWifiOnly(PluginCall call) {
        run(call, () -> { transfers.setWifiOnly(call.getBoolean("enabled", false)); return new JSObject(); });
    }

    @PluginMethod public void removeDownload(PluginCall call) {
        run(call, () -> { transfers.remove(call.getString("id", "")); return new JSObject(); });
    }

    @PluginMethod public void download(PluginCall call) {
        run(call, () -> {
            try (var job = transfers.new Job(call.getString("key", ""))) {
                job.download(call.getString("id", ""), call.getData().optLong("size", 0L));
            }
            return new JSObject();
        });
    }

    @PluginMethod public void upload(PluginCall call) {
        run(call, () -> {
            try (var job = transfers.new Job(call.getString("key", ""))) {
                job.upload(call.getObject("destination"));
            }
            return new JSObject();
        });
    }

    @PluginMethod public void cancelTransfer(PluginCall call) {
        transfers.cancel(call.getString("key", ""));
        call.resolve();
    }

    @PluginMethod public void linkGoogle(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            var account = Ficxus.get(getContext()).session();
            if (account == null || pending != null) { call.reject("Google sign-in unavailable."); return; }
            pending = call;
            pendingOwner = account.id();
            String scope = "youtube".equals(call.getString("provider")) ? "youtube.readonly" : "drive";
            try {
                var request = AuthorizationRequest.builder()
                        .setRequestedScopes(Arrays.asList(new Scope("https://www.googleapis.com/auth/" + scope),
                                new Scope("openid"), new Scope("email"), new Scope("profile")))
                        .requestOfflineAccess(BuildConfig.GOOGLE_WEB_CLIENT_ID, true).build();
                Identity.getAuthorizationClient(getActivity()).authorize(request).addOnSuccessListener(result -> {
                    if (result.hasResolution() && result.getPendingIntent() != null) {
                        consent.launch(new IntentSenderRequest.Builder(result.getPendingIntent()).build());
                    } else completeConsent(result.getServerAuthCode());
                }).addOnFailureListener(error -> rejectConsent("Google could not authorize this build. Check the Android OAuth registration."));
            } catch (Exception error) { rejectConsent("Google sign-in unavailable."); }
        });
    }

    private void rejectConsent(String message) {
        if (pending != null) pending.reject(message);
        pending = null;
    }

    private void completeConsent(String code) {
        if (pending == null) return;
        if (code == null || code.isEmpty()) { rejectConsent("Google returned no authorization code."); return; }
        PluginCall call = pending;
        String owner = pendingOwner;
        pending = null;
        run(call, () -> {
            var api = Ficxus.get(getContext());
            if (api.session() == null || !owner.equals(api.session().id())) throw new IllegalArgumentException("Account changed.");
            String path = "youtube".equals(call.getString("provider")) ? "youtube/link" : "drive/link";
            var result = api.json("POST", path, new JSONObject().put("serverAuthCode", code).toString());
            if (!result.successful()) throw new IllegalArgumentException(Ficxus.message(result));
            return new JSObject();
        });
    }

    @PluginMethod public void searchYoutube(PluginCall call) {
        run(call, () -> YoutubeMusic.search(call.getString("query", ""), call.getBoolean("videos", false)));
    }

    @PluginMethod public void enqueue(PluginCall call) {
        onUi(call, () -> {
            NativePlayer.get(getContext()).enqueue(call.getArray("items"), call.getBoolean("next", false));
            return new JSObject();
        });
    }

    @PluginMethod public void playbackState(PluginCall call) {
        onUi(call, () -> {
            NativePlayer engine = NativePlayer.get(getContext());
            engine.observe(state -> notifyListeners("playbackChanged", state),
                    position -> notifyListeners("positionChanged", position));
            return engine.snapshot();
        });
    }

    @PluginMethod public void loadPlayback(PluginCall call) {
        onUi(call, () -> {
            NativePlayer.get(getContext()).load(call.getArray("items"), call.getInt("index", -1), call.getDouble("position", 0.0), getActivity());
            return new JSObject();
        });
    }

    @PluginMethod public void controlPlayback(PluginCall call) {
        onUi(call, () -> {
            NativePlayer.get(getContext()).control(call.getString("action", ""), call.getDouble("value", 0.0), getActivity());
            return new JSObject();
        });
    }

    @Override protected void handleOnDestroy() {
        Ficxus.get(getContext()).onExpired = null;
        getActivity().runOnUiThread(() -> NativePlayer.get(getContext()).observe(null, null));
        transfers.clear();
        network.shutdown();
    }

    private static JSObject accountResult(Ficxus.Session account) {
        return new JSObject().put("account", account == null ? JSONObject.NULL
                : new JSObject().put("id", account.id()).put("email", account.email()));
    }

    private void run(PluginCall call, Work work) { network.execute(() -> execute(call, work)); }

    private void onUi(PluginCall call, Work work) { getActivity().runOnUiThread(() -> execute(call, work)); }

    private void execute(PluginCall call, Work work) {
        try { call.resolve(work.run()); }
        catch (Exception failure) { call.reject(failure.getMessage() == null ? "Flixisx could not complete the request." : failure.getMessage()); }
    }

    private interface Work { JSObject run() throws Exception; }
}
