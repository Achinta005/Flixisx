package com.muxics.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class SessionStore {
    private static final String ALIAS = "flixisx-session";
    private static final String RECORD_KEY = "ficxus-session-v1";
    private static final String MIGRATED = "session-v2-imported";
    private final SharedPreferences preferences;
    private final SharedPreferences legacy;

    SessionStore(Context context) {
        preferences = context.getSharedPreferences("flixisx", Context.MODE_PRIVATE);
        legacy = context.getSharedPreferences("muxics_auth", Context.MODE_PRIVATE);
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.getKey(ALIAS, null) instanceof SecretKey secret) return secret;
        if (!create) throw new IllegalStateException("The session key is unavailable.");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    JSONObject read() {
        String encoded = preferences.getString(RECORD_KEY, null);
        if (encoded == null) return importSession();
        try {
            String[] parts = encoded.split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException("Invalid stored session.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            byte[] plain = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP));
            return new JSONObject(new String(plain, StandardCharsets.UTF_8));
        } catch (Exception invalid) {
            clear();
            return null;
        }
    }

    private JSONObject importSession() {
        if (preferences.getBoolean(MIGRATED, false) || !Ficxus.ORIGIN.equals("https://server.achinta.me")) return null;
        try {
            String id = legacy.getString("userId", "");
            String access = legacy.getString("access", "");
            String refresh = legacy.getString("refresh", "");
            if (id.trim().isEmpty() || !id.equals(legacy.getString("cacheOwner", null))
                    || access.trim().isEmpty() || refresh.trim().isEmpty()) return null;
            JSONObject session = new Ficxus.Session(id, legacy.getString("email", ""), access, refresh).serialize();
            save(session);
            return session;
        } catch (Exception unavailable) {
            // Leave the source intact if the keystore is unavailable or preferences are malformed.
            return null;
        }
    }

    void save(JSONObject session) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        String iv = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP);
        String data = Base64.encodeToString(cipher.doFinal(session.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!preferences.edit().putString(RECORD_KEY, iv + "." + data).putBoolean(MIGRATED, true).commit()) {
            throw new IllegalStateException("Could not save the Flixisx session.");
        }
        if (legacy.contains("access") || legacy.contains("refresh")) {
            legacy.edit().remove("userId").remove("email").remove("access").remove("refresh").apply();
        }
    }

    void clear() { preferences.edit().remove(RECORD_KEY).putBoolean(MIGRATED, true).apply(); }
}
