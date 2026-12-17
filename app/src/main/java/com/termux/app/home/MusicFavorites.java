package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Loved tracks, stored as small JSON records so they survive provider
 * sessions (the stream uri is kept without its short-lived token).
 */
public final class MusicFavorites {

    private static final String KEY = "loved_tracks";

    private MusicFavorites() {}

    private static SharedPreferences prefs(Context context) {
        return MusicProviders.prefs(context);
    }

    public static String key(Track track) {
        String uri = track.uri == null ? "" : track.uri.split("\\?")[0];
        return track.provider + "|" + uri;
    }

    public static boolean isLoved(Context context, Track track) {
        JSONArray array = read(context);
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null && key(track).equals(item.optString("key"))) return true;
        }
        return false;
    }

    public static void toggle(Context context, Track track) {
        JSONArray array = read(context);
        JSONArray next = new JSONArray();
        String key = key(track);
        boolean removed = false;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            if (!removed && key.equals(item.optString("key"))) {
                removed = true;
                continue;
            }
            next.put(item);
        }
        if (!removed) next.put(record(track));
        prefs(context).edit().putString(KEY, next.toString()).apply();
    }

    /** Entries pruned by the last all() call (record no longer playable). */
    public static int lastPrunedCount = 0;

    /** A saved record is stale when it can never play again: no title/uri. */
    public static boolean isPlayableRecord(JSONObject item) {
        return item != null
            && !item.optString("title").trim().isEmpty()
            && !item.optString("uri").trim().isEmpty();
    }

    public static List<Track> all(Context context) {
        List<Track> out = new ArrayList<>();
        JSONArray array = read(context);
        JSONArray kept = new JSONArray();
        int pruned = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (!isPlayableRecord(item)) {
                pruned++;
                continue;
            }
            kept.put(item);
            out.add(fromRecord(item));
        }
        if (pruned > 0) {
            lastPrunedCount = pruned;
            prefs(context).edit().putString(KEY, kept.toString()).apply();
        } else if (!out.isEmpty()) {
            lastPrunedCount = 0;
        }
        return out;
    }

    private static JSONArray read(Context context) {
        try {
            return new JSONArray(prefs(context).getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static JSONObject record(Track track) {
        JSONObject item = new JSONObject();
        try {
            item.put("key", key(track));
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

    /** Shared record format for loved tracks, history and downloads. */
    public static Track fromRecord(JSONObject item) {
        Track track = new Track();
        track.id = item.optLong("id");
        track.title = item.optString("title");
        track.artist = item.optString("artist");
        track.album = item.optString("album");
        track.uri = item.optString("uri");
        track.durationMs = item.optLong("durationMs");
        track.artUrl = item.optString("artUrl");
        track.provider = item.optString("provider");
        return track;
    }
}
