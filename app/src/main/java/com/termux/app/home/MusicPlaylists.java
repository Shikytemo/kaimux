package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Custom playlists persisted locally as JSON: create, rename, delete,
 * add/remove/reorder tracks, and M3U export.
 */
public final class MusicPlaylists {

    private static final String PREFS = "kaimux_music_playlists";
    private static final String KEY_DATA = "playlists_json";

    public static final class Playlist {
        public final String id;
        public final String name;
        public final List<Track> tracks;

        public Playlist(String id, String name, List<Track> tracks) {
            this.id = id;
            this.name = name;
            this.tracks = tracks;
        }
    }

    private MusicPlaylists() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized List<Playlist> all(Context context) {
        List<Playlist> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(context).getString(KEY_DATA, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.optJSONObject(i);
                if (p == null) continue;
                String id = p.optString("id");
                String name = p.optString("name", "Playlist");
                JSONArray tArr = p.optJSONArray("tracks");
                List<Track> tracks = new ArrayList<>();
                if (tArr != null) {
                    for (int j = 0; j < tArr.length(); j++) {
                        Track t = Track.fromJson(tArr.optJSONObject(j));
                        if (t != null) tracks.add(t);
                    }
                }
                if (!id.isEmpty()) out.add(new Playlist(id, name, tracks));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void saveAll(Context context, List<Playlist> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Playlist p : list) {
                JSONObject obj = new JSONObject();
                obj.put("id", p.id);
                obj.put("name", p.name);
                JSONArray tArr = new JSONArray();
                for (Track t : p.tracks) tArr.put(t.toJson());
                obj.put("tracks", tArr);
                arr.put(obj);
            }
            prefs(context).edit().putString(KEY_DATA, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized Playlist create(Context context, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) clean = "Playlist Baru";
        List<Playlist> list = all(context);
        Playlist created = new Playlist("pl-" + UUID.randomUUID(), clean, new ArrayList<>());
        list.add(0, created);
        saveAll(context, list);
        return created;
    }

    public static synchronized void delete(Context context, String playlistId) {
        List<Playlist> list = all(context);
        List<Playlist> next = new ArrayList<>();
        for (Playlist p : list) {
            if (!p.id.equals(playlistId)) next.add(p);
        }
        saveAll(context, next);
    }

    public static synchronized boolean addTrack(Context context, String playlistId, Track track) {
        if (track == null) return false;
        List<Playlist> list = all(context);
        for (Playlist p : list) {
            if (!p.id.equals(playlistId)) continue;
            for (Track existing : p.tracks) {
                if (existing.stableKey().equals(track.stableKey())) return false;
            }
            p.tracks.add(track);
            saveAll(context, list);
            return true;
        }
        return false;
    }

    public static synchronized void removeTrack(Context context, String playlistId, String stableKey) {
        List<Playlist> list = all(context);
        for (Playlist p : list) {
            if (!p.id.equals(playlistId)) continue;
            for (int i = p.tracks.size() - 1; i >= 0; i--) {
                if (p.tracks.get(i).stableKey().equals(stableKey)) p.tracks.remove(i);
            }
            saveAll(context, list);
            return;
        }
    }

    /** Rename a playlist; blank names keep the old name. */
    public static synchronized boolean rename(Context context, String playlistId, String newName) {
        String clean = newName == null ? "" : newName.trim();
        if (clean.isEmpty()) return false;
        List<Playlist> list = all(context);
        for (int i = 0; i < list.size(); i++) {
            Playlist p = list.get(i);
            if (!p.id.equals(playlistId)) continue;
            list.set(i, new Playlist(p.id, clean, p.tracks));
            saveAll(context, list);
            return true;
        }
        return false;
    }

    /** True when the track is already in that playlist (same stable key). */
    public static synchronized boolean contains(Context context, String playlistId, Track track) {
        if (track == null) return false;
        for (Playlist p : all(context)) {
            if (!p.id.equals(playlistId)) continue;
            for (Track existing : p.tracks) {
                if (existing.stableKey().equals(track.stableKey())) return true;
            }
            return false;
        }
        return false;
    }
}
