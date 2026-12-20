package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Remembers the last queue, track index, playback position and player modes
 * so a music session survives the app being closed or its process being killed
 * (swipe from recents, force stop, low-memory kill). On the next start the
 * player restores the queue paused at the saved minute instead of coming back
 * empty, and pressing play continues from there.
 *
 * Saved to disk in its own SharedPreferences file so it never touches the
 * provider settings, and capped so a huge library queue cannot bloat it.
 */
public final class MusicPlaybackState {

    private static final String PREFS = "kaimux_music_playback_state";
    private static final String KEY_QUEUE = "queue";
    private static final String KEY_INDEX = "index";
    private static final String KEY_POSITION = "position_ms";
    private static final String KEY_THEME = "theme";
    private static final String KEY_REPEAT = "repeat";
    private static final String KEY_SHUFFLE = "shuffle";
    private static final String KEY_SPEED = "speed";
    private static final String KEY_SAVED_AT = "saved_at";

    /** A playback session longer than this is trimmed; the current track stays. */
    static final int MAX_TRACKS = 300;

    /** Last saved session. */
    public static final class State {
        public final List<Track> tracks;
        public final int index;
        public final long positionMs;
        public final String theme;
        public final int repeat;
        public final boolean shuffle;
        public final float speed;
        public final long savedAtMs;

        State(List<Track> tracks, int index, long positionMs, String theme,
              int repeat, boolean shuffle, float speed, long savedAtMs) {
            this.tracks = tracks;
            this.index = index;
            this.positionMs = positionMs;
            this.theme = theme == null ? "" : theme;
            this.repeat = repeat;
            this.shuffle = shuffle;
            this.speed = speed <= 0f ? 1.0f : speed;
            this.savedAtMs = savedAtMs;
        }

        public boolean isUsable() {
            return !tracks.isEmpty() && index >= 0 && index < tracks.size();
        }
    }

    private MusicPlaybackState() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Persist the queue around the current track plus position and modes. */
    public static void save(Context context, List<Track> tracks, int index, long positionMs,
                            String theme, int repeat, boolean shuffle, float speed) {
        if (context == null) return;
        try {
            if (tracks == null || tracks.isEmpty() || index < 0 || index >= tracks.size()) {
                clear(context);
                return;
            }
            // Keep a window around the current track so its index stays valid
            // and the next/previous picks survive even for a huge queue.
            int size = tracks.size();
            int start = 0;
            int end = size;
            if (size > MAX_TRACKS) {
                start = Math.max(0, Math.min(index - MAX_TRACKS / 2, size - MAX_TRACKS));
                end = start + MAX_TRACKS;
            }
            JSONArray array = new JSONArray();
            for (int i = start; i < end; i++) {
                Track track = tracks.get(i);
                if (track != null) array.put(track.toJson());
            }
            prefs(context).edit()
                .putString(KEY_QUEUE, array.toString())
                .putInt(KEY_INDEX, index - start)
                .putLong(KEY_POSITION, Math.max(0L, positionMs))
                .putString(KEY_THEME, theme == null ? "" : theme)
                .putInt(KEY_REPEAT, repeat)
                .putBoolean(KEY_SHUFFLE, shuffle)
                .putFloat(KEY_SPEED, speed <= 0f ? 1.0f : speed)
                .putLong(KEY_SAVED_AT, System.currentTimeMillis())
                .apply();
        } catch (Exception ignored) {}
    }

    /** Last saved session, or null when there is nothing usable to restore. */
    public static State load(Context context) {
        if (context == null) return null;
        try {
            SharedPreferences p = prefs(context);
            String raw = p.getString(KEY_QUEUE, "");
            if (raw == null || raw.isEmpty()) return null;
            JSONArray array = new JSONArray(raw);
            List<Track> tracks = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                Track track = Track.fromJson(obj);
                if (track != null) tracks.add(track);
            }
            int index = p.getInt(KEY_INDEX, 0);
            State state = new State(
                tracks, index,
                p.getLong(KEY_POSITION, 0L),
                p.getString(KEY_THEME, ""),
                p.getInt(KEY_REPEAT, MusicPlayerService.REPEAT_OFF),
                p.getBoolean(KEY_SHUFFLE, false),
                p.getFloat(KEY_SPEED, 1.0f),
                p.getLong(KEY_SAVED_AT, 0L));
            return state.isUsable() ? state : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean hasSaved(Context context) {
        return load(context) != null;
    }

    /** Drop the saved session (explicit stop, or an empty queue). */
    public static void clear(Context context) {
        if (context == null) return;
        try {
            prefs(context).edit().clear().apply();
        } catch (Exception ignored) {}
    }
}
