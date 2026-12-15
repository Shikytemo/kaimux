package com.termux.app.home;

import android.content.Context;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Audius' public catalog. No account, free streaming from the Audius network. */
public class AudiusProvider extends MusicProvider {

    private static final String BASE = "https://api.audius.co/v1";
    private static final String APP = "app_name=Kaimux";

    @Override public String id() { return MusicProviders.AUDIUS; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_audius);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_audius_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        String address = needle.isEmpty()
            ? BASE + "/tracks/trending?limit=40&" + APP
            : BASE + "/tracks/search?query=" + MusicProviders.encode(needle) + "&limit=40&" + APP;
        try {
            JSONObject root = new JSONObject(MusicProviders.readUrl(address));
            JSONArray items = root.optJSONArray("data");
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
            callback.onResult(null, context.getString(R.string.kaimux_music_audius_error, message));
        }
    }

    private Track parse(JSONObject item) {
        if (item == null) return null;
        String id = item.optString("id");
        String title = item.optString("title").trim();
        if (id.isEmpty() || title.isEmpty()) return null;
        if (!item.optBoolean("is_streamable", true)) return null;

        Track track = new Track();
        track.id = Math.abs(id.hashCode());
        track.title = title;
        JSONObject user = item.optJSONObject("user");
        if (user != null) track.artist = user.optString("name").trim();
        track.album = item.optString("genre").trim();
        track.durationMs = item.optLong("duration") * 1000L;
        track.uri = BASE + "/tracks/" + id + "/stream?" + APP;
        JSONObject art = item.optJSONObject("artwork");
        if (art != null) {
            track.artUrl = art.optString("480x480");
            if (track.artUrl.isEmpty()) track.artUrl = art.optString("150x150");
        }
        track.provider = MusicProviders.AUDIUS;
        return track;
    }
}
