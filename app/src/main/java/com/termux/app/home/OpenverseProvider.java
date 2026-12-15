package com.termux.app.home;

import android.content.Context;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Openverse audio: Creative Commons tracks that stream in full, no account. */
public class OpenverseProvider extends MusicProvider {

    private static final String API = "https://api.openverse.org/v1/audio/";

    @Override public String id() { return MusicProviders.OPENVERSE; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_openverse);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_openverse_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        String address = needle.isEmpty()
            ? API + "?featured=true&page_size=20"
            : API + "?q=" + MusicProviders.encode(needle) + "&page_size=20&mature=false";
        try {
            JSONObject root = new JSONObject(MusicProviders.readUrl(address));
            JSONArray items = root.optJSONArray("results");
            List<Track> tracks = new ArrayList<>();
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    Track track = parse(items.optJSONObject(i));
                    if (track != null) tracks.add(track);
                }
            }
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(R.string.kaimux_music_openverse_error, message));
        }
    }

    private Track parse(JSONObject item) {
        if (item == null) return null;
        String title = item.optString("title").trim();
        String url = item.optString("url").trim();
        if (title.isEmpty() || url.isEmpty()) return null;

        Track track = new Track();
        track.id = Math.abs(item.optString("id").hashCode());
        track.title = title;
        track.artist = item.optString("creator").trim();
        String source = item.optString("provider").trim();
        track.album = source.isEmpty() ? "Openverse" : source;
        track.uri = url;
        // both APIs report duration in seconds; Track stores milliseconds
        long rawDuration = item.optLong("duration");
        track.durationMs = rawDuration > 0 && rawDuration < 10000 ? rawDuration * 1000L : rawDuration;
        track.artUrl = item.optString("thumbnail");
        track.provider = MusicProviders.OPENVERSE;
        return track;
    }
}
