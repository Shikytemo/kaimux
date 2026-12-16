package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Recently played tracks, newest first, persisted across sessions. */
public final class MusicHistory {

    private static final String KEY = "play_history";
    private static final int LIMIT = 60;

    private MusicHistory() {}

    public static void record(Context context, Track track) {
        if (track == null || track.title == null || track.title.isEmpty()) return;
        JSONArray array = read(context);
        JSONArray next = new JSONArray();
        String key = MusicFavorites.key(track);
        next.put(recordOf(track));
        for (int i = 0; i < array.length() && next.length() < LIMIT; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || key.equals(item.optString("key"))) continue;
            next.put(item);
        }
        MusicProviders.prefs(context).edit().putString(KEY, next.toString()).apply();
    }

    public static List<Track> all(Context context) {
        List<Track> out = new ArrayList<>();
        JSONArray array = read(context);
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) out.add(MusicFavorites.fromRecord(item));
        }
        return out;
    }

    public static void clear(Context context) {
        MusicProviders.prefs(context).edit().remove(KEY).apply();
    }

    private static JSONObject recordOf(Track track) {
        JSONObject item = new JSONObject();
        try {
            item.put("key", MusicFavorites.key(track));
            item.put("id", track.id);
            item.put("title", track.title);
            item.put("artist", track.artist);
            item.put("album", track.album);
            item.put("uri", track.uri == null ? "" : track.uri.split("\\?")[0]);
            item.put("durationMs", track.durationMs);
            item.put("artUrl", track.artUrl);
            item.put("provider", track.provider);
        } catch (Exception ignored) {
        }
        return item;
    }

    private static JSONArray read(Context context) {
        try {
            return new JSONArray(MusicProviders.prefs(context).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}
