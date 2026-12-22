package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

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

    /** Coalesce rapid seek/queue events before touching disk. */
    private static final long SAVE_DEBOUNCE_MS = 1200L;

    private static final Object SAVE_LOCK = new Object();
    private static final ScheduledExecutorService SAVE_EXECUTOR =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "kaimux-music-state");
            thread.setDaemon(true);
            return thread;
        });
    private static ScheduledFuture<?> sPendingSave;
    private static long sSaveGeneration = 0L;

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
            this.tracks = Collections.unmodifiableList(new ArrayList<>(
                tracks == null ? new ArrayList<>() : tracks));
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

    /**
     * Immutable snapshot captured on the caller thread; JSON serialization and
     * the disk write happen on the background state executor.
     */
    private static final class Snapshot {
        final Context appContext;
        final List<Track> tracks;
        final int index;
        final long positionMs;
        final String theme;
        final int repeat;
        final boolean shuffle;
        final float speed;
        final long savedAtMs;

        Snapshot(Context appContext, List<Track> tracks, int index, long positionMs,
                 String theme, int repeat, boolean shuffle, float speed) {
            this.appContext = appContext;
            this.tracks = tracks;
            this.index = index;
            this.positionMs = positionMs;
            this.theme = theme;
            this.repeat = repeat;
            this.shuffle = shuffle;
            this.speed = speed;
            this.savedAtMs = System.currentTimeMillis();
        }
    }

    private MusicPlaybackState() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Track copyTrack(Track source) {
        if (source == null) return null;
        Track copy = new Track();
        copy.id = source.id;
        copy.title = source.title;
        copy.artist = source.artist;
        copy.album = source.album;
        copy.uri = source.uri;
        copy.path = source.path;
        copy.albumId = source.albumId;
        copy.durationMs = source.durationMs;
        copy.provider = source.provider;
        copy.artUrl = source.artUrl;
        copy.reason = source.reason;
        return copy;
    }

    /** Deep-copy only the saved window so the worker never reads live tracks. */
    private static Snapshot capture(Context appContext, List<Track> tracks, int index,
                                    long positionMs, String theme, int repeat,
                                    boolean shuffle, float speed) {
        if (appContext == null || tracks == null || tracks.isEmpty()
                || index < 0 || index >= tracks.size()) {
            return null;
        }
        int size = tracks.size();
        int start = 0;
        int end = size;
        if (size > MAX_TRACKS) {
            start = Math.max(0, Math.min(index - MAX_TRACKS / 2, size - MAX_TRACKS));
            end = start + MAX_TRACKS;
        }
        List<Track> copy = new ArrayList<>(end - start);
        for (int i = start; i < end; i++) {
            Track track = tracks.get(i);
            copy.add(track == null ? null : copyTrack(track));
        }
        return new Snapshot(appContext, copy, index - start, positionMs, theme,
            repeat, shuffle, speed);
    }

    /** Build JSON and write atomically (SharedPreferences commit) off the main thread. */
    private static void writeSnapshotLocked(Snapshot snapshot) {
        if (snapshot == null || snapshot.appContext == null) return;
        try {
            JSONArray array = new JSONArray();
            for (Track track : snapshot.tracks) {
                if (track != null) array.put(track.toJson());
            }
            prefs(snapshot.appContext).edit()
                .putString(KEY_QUEUE, array.toString())
                .putInt(KEY_INDEX, snapshot.index)
                .putLong(KEY_POSITION, Math.max(0L, snapshot.positionMs))
                .putString(KEY_THEME, snapshot.theme == null ? "" : snapshot.theme)
                .putInt(KEY_REPEAT, snapshot.repeat)
                .putBoolean(KEY_SHUFFLE, snapshot.shuffle)
                .putFloat(KEY_SPEED, snapshot.speed <= 0f ? 1.0f : snapshot.speed)
                .putLong(KEY_SAVED_AT, snapshot.savedAtMs)
                .commit();
        } catch (Exception ignored) {}
    }

    private static void clearPrefsLocked(Context appContext) {
        try {
            prefs(appContext).edit().clear().commit();
        } catch (Exception ignored) {}
    }

    /**
     * Persist immediately on the calling thread. Kept for callers that need
     * durability at lifecycle boundaries (and for tests); playback uses
     * {@link #saveAsync} so the UI thread never serializes a large queue.
     */
    public static void save(Context context, List<Track> tracks, int index, long positionMs,
                            String theme, int repeat, boolean shuffle, float speed) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        Snapshot snapshot = capture(appContext, tracks, index, positionMs, theme,
            repeat, shuffle, speed);
        synchronized (SAVE_LOCK) {
            sSaveGeneration++;
            if (sPendingSave != null) {
                sPendingSave.cancel(false);
                sPendingSave = null;
            }
            if (snapshot == null) clearPrefsLocked(appContext);
            else writeSnapshotLocked(snapshot);
        }
    }

    /**
     * Debounced background save. The caller only copies the small saved window;
     * JSON building and the atomic disk write are coalesced and done on a
     * dedicated daemon thread.
     */
    public static void saveAsync(Context context, List<Track> tracks, int index,
                                 long positionMs, String theme, int repeat,
                                 boolean shuffle, float speed) {
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        final Snapshot snapshot = capture(appContext, tracks, index, positionMs, theme,
            repeat, shuffle, speed);
        synchronized (SAVE_LOCK) {
            final long generation = ++sSaveGeneration;
            if (sPendingSave != null) sPendingSave.cancel(false);
            sPendingSave = SAVE_EXECUTOR.schedule(() -> {
                synchronized (SAVE_LOCK) {
                    if (generation != sSaveGeneration) return;
                    if (snapshot == null) clearPrefsLocked(appContext);
                    else writeSnapshotLocked(snapshot);
                    if (generation == sSaveGeneration) sPendingSave = null;
                }
            }, SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        }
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
        Context appContext = context.getApplicationContext();
        synchronized (SAVE_LOCK) {
            sSaveGeneration++;
            if (sPendingSave != null) {
                sPendingSave.cancel(false);
                sPendingSave = null;
            }
            clearPrefsLocked(appContext);
        }
    }
}
