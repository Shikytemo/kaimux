package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Mochy Rewrap-inspired listening statistics: tracks total plays, estimated
 * minutes listened, top artists, and top tracks locally.
 */
public final class MusicStats {

    private static final String PREFS = "kaimux_music_stats";
    private static final String KEY_PLAYS = "total_plays";
    private static final String KEY_MS = "total_ms";
    private static final String KEY_ARTISTS = "artists_json";
    private static final String KEY_TRACKS = "tracks_json";

    public static final class RankItem {
        public final String label;
        public final int count;
        public RankItem(String label, int count) {
            this.label = label;
            this.count = count;
        }
    }

    private MusicStats() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized void recordPlay(Context context, Track track) {
        if (track == null) return;
        SharedPreferences p = prefs(context);
        long plays = p.getLong(KEY_PLAYS, 0L) + 1L;
        long ms = p.getLong(KEY_MS, 0L) + (track.durationMs > 0 ? track.durationMs : 180_000L);
        JSONObject artists = readObj(p.getString(KEY_ARTISTS, "{}"));
        JSONObject tracks = readObj(p.getString(KEY_TRACKS, "{}"));
        try {
            String artist = track.displayArtist().trim();
            if (!artist.isEmpty()) {
                artists.put(artist, artists.optInt(artist, 0) + 1);
            }
            String title = track.displayTitle().trim()
                + (artist.isEmpty() ? "" : " — " + artist);
            if (!title.isEmpty()) {
                tracks.put(title, tracks.optInt(title, 0) + 1);
            }
        } catch (Exception ignored) {
        }
        p.edit()
            .putLong(KEY_PLAYS, plays)
            .putLong(KEY_MS, ms)
            .putString(KEY_ARTISTS, artists.toString())
            .putString(KEY_TRACKS, tracks.toString())
            .apply();
    }

    public static long totalPlays(Context context) {
        return prefs(context).getLong(KEY_PLAYS, 0L);
    }

    public static long totalMinutes(Context context) {
        return prefs(context).getLong(KEY_MS, 0L) / 60_000L;
    }

    public static List<RankItem> topArtists(Context context, int limit) {
        return topFromJson(prefs(context).getString(KEY_ARTISTS, "{}"), limit);
    }

    public static List<RankItem> topTracks(Context context, int limit) {
        return topFromJson(prefs(context).getString(KEY_TRACKS, "{}"), limit);
    }

    private static List<RankItem> topFromJson(String raw, int limit) {
        List<RankItem> list = new ArrayList<>();
        JSONObject obj = readObj(raw);
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            list.add(new RankItem(k, obj.optInt(k, 0)));
        }
        Collections.sort(list, (a, b) -> Integer.compare(b.count, a.count));
        return list.size() > limit ? list.subList(0, limit) : list;
    }

    private static JSONObject readObj(String raw) {
        try {
            return new JSONObject(raw == null ? "{}" : raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
