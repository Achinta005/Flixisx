package com.muxics.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import com.getcapacitor.JSObject;
import java.io.File;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Import only the v2 cache owned by the current account. No credentials cross this bridge. */
final class LegacyLibrary {
    private LegacyLibrary() {}

    static synchronized JSObject read(Context context, String owner) {
        Ficxus api = Ficxus.get(context);
        Ficxus.Session session = api.session();
        if (session == null || owner.isEmpty() || !owner.equals(session.id())
                || !Ficxus.ORIGIN.equals("https://server.achinta.me")) return new JSObject();
        SharedPreferences auth = context.getSharedPreferences("muxics_auth", Context.MODE_PRIVATE);
        if (!owner.equals(auth.getAll().get("cacheOwner"))) return new JSObject();

        SharedPreferences source = context.getSharedPreferences("muxics", Context.MODE_PRIVATE);
        SharedPreferences wifi = context.getSharedPreferences("wifi_only", Context.MODE_PRIVATE);
        if (!wifi.contains(owner)) {
            wifi.edit().putBoolean(owner, !Boolean.FALSE.equals(source.getAll().get("download_wifi_only"))).apply();
        }

        JSObject library = new JSObject().put("owner", owner);
        Set<String> ids = new HashSet<>();
        for (String name : new String[]{"tracks", "folders", "playlists"}) {
            try {
                JSONArray data = new JSONArray(source.getString("c_" + name, "[]"));
                JSONArray records = new JSONArray();
                for (int i = 0; i < data.length(); i++) {
                    JSONObject row = data.optJSONObject(i);
                    if (row == null || !(row.opt("_id") instanceof String id) || id.isEmpty()) continue;
                    if (name.equals("tracks")) ids.add(id);
                    records.put(row);
                }
                library.put(name, records);
            } catch (JSONException | ClassCastException ignored) { /* Recover other collections independently. */ }
        }
        try {
            library.put("favourites", new JSONObject(source.getString("c_favourites", "{}")));
        } catch (JSONException | ClassCastException ignored) { /* The server will repopulate favourites. */ }
        for (String name : new String[]{"watchlist", "vprogress", "recent_mix", "played"}) {
            Object value = source.getAll().get(name);
            if (value instanceof String data) library.put(name, data);
        }
        library.put("retry", !importDownloads(context, owner, ids));
        return api.session() == session ? library : new JSObject();
    }

    private static boolean importDownloads(Context context, String owner, Set<String> ids) {
        File database = context.getDatabasePath("offline.db");
        File source = new File(context.getFilesDir(), "offline");
        if (ids.isEmpty() || !database.isFile() || !source.isDirectory()) return true;
        File target = NativeTransfers.directory(context, owner);
        if (!target.isDirectory() && !target.mkdirs()) return false;
        boolean complete = true;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(database.getPath(), null, SQLiteDatabase.OPEN_READONLY);
             var rows = db.rawQuery("SELECT song_id, size FROM downloads", null)) {
            while (rows.moveToNext()) {
                String id = rows.getString(0);
                if (!ids.contains(id) || !id.matches("[a-zA-Z0-9_-]{1,160}")) continue;
                File old = new File(source, id + ".dat");
                File next = new File(target, id);
                long bytes = rows.getLong(1);
                if (old.isFile() && bytes > 0 && old.length() == bytes && !next.exists()) {
                    // Both directories are private to this app on the same filesystem.
                    if (!old.renameTo(next)) complete = false;
                }
            }
            return complete;
        } catch (android.database.sqlite.SQLiteException unavailable) {
            return false;
        }
    }
}
