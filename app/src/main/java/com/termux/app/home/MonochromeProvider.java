package com.termux.app.home;

import android.content.Context;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Monochrome: full-length FLAC from monochrome.st. Search is public; playback
 * carries the short-lived session from the Cloudflare check in the stream URL.
 */
public class MonochromeProvider extends MusicProvider {

    private static final String SEARCH = "https://apiv2.monochrome.st/default/search/tracks";
    private static final String STREAM = "https://apiv2.monochrome.st/default/track/";

    @Override public String id() { return MusicProviders.MONOCHROME; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_monochrome);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_monochrome_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    // the streamer API is search-only, so the suggested list merges a few broad searches
    private static final String[] SEEDS = {"love", "you", "night", "music"};

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        String session = MusicProviders.monochromeSession(context);
        if (session.isEmpty()) {
            callback.onResult(null, context.getString(
                R.string.kaimux_music_monochrome_error, "session required"));
            return;
        }
        try {
            List<Track> tracks = new ArrayList<>();
            if (needle.isEmpty()) {
                Set<String> seen = new HashSet<>();
                for (String seed : SEEDS) {
                    for (Track track : fetch(seed, session)) {
                        String key = track.uri.split("\\?")[0];
                        if (seen.add(key)) tracks.add(track);
                    }
                }
            } else {
                tracks.addAll(fetch(needle, session));
            }
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(
                R.string.kaimux_music_monochrome_error, message));
        }
    }

    private List<Track> fetch(String query, String session) throws Exception {
        String address = SEARCH + "?q=" + MusicProviders.encode(query) + "&limit=40";
        JSONObject root = new JSONObject(MusicProviders.readUrl(address));
        JSONArray items = root.optJSONArray("tracks");
        List<Track> tracks = new ArrayList<>();
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                Track track = parse(items.optJSONObject(i), session);
                if (track != null) tracks.add(track);
            }
        }
        return tracks;
    }

    private Track parse(JSONObject item, String session) {
        if (item == null) return null;
        String title = item.optString("title").trim();
        String id = item.optString("trackId").trim();
        if (id.isEmpty()) id = item.optString("id").trim();
        if (title.isEmpty() || id.isEmpty()) return null;
        if ("false".equals(item.optString("playable"))) return null;

        Track track = new Track();
        track.id = Math.abs(id.hashCode());
        track.title = title;
        JSONArray artists = item.optJSONArray("artistNames");
        if (artists != null) {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < artists.length(); i++) {
                String name = artists.optString(i).trim();
                if (name.isEmpty()) continue;
                if (names.length() > 0) names.append(", ");
                names.append(name);
            }
            track.artist = names.toString();
        }
        String album = item.optString("albumTitle").trim();
        if (album.isEmpty()) album = item.optString("releaseTitle").trim();
        track.album = album;
        track.uri = STREAM + id + "?s=" + MusicProviders.encode(session);
        // both APIs report duration in seconds; Track stores milliseconds
        long rawDuration = item.optLong("duration");
        track.durationMs = rawDuration > 0 && rawDuration < 10000 ? rawDuration * 1000L : rawDuration;
        track.artUrl = item.optString("artwork").trim();
        track.provider = MusicProviders.MONOCHROME;
        return track;
    }
}
