package com.termux.app.home;

import android.content.Context;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Live radio stations from the public Radio Browser directory. */
public class RadioProvider extends MusicProvider {

    private static final String BASE = "https://all.api.radio-browser.info";

    @Override public String id() { return MusicProviders.RADIO; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_radio);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_radio_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        String address = needle.isEmpty()
            ? BASE + "/json/stations/topclick/60"
            : BASE + "/json/stations/search?name=" + MusicProviders.encode(needle)
                + "&limit=60&hidebroken=true&order=clickcount&reverse=true";
        try {
            JSONArray stations = new JSONArray(MusicProviders.readUrl(address));
            List<Track> tracks = new ArrayList<>();
            for (int i = 0; i < stations.length(); i++) {
                JSONObject station = stations.optJSONObject(i);
                if (station == null) continue;
                String stream = station.optString("url_resolved");
                if (stream.isEmpty()) stream = station.optString("url");
                if (stream.isEmpty()) continue;
                Track track = new Track();
                track.id = Math.abs(station.optString("stationuuid").hashCode());
                track.title = station.optString("name");
                track.artist = stationMeta(station);
                track.album = context.getString(R.string.kaimux_music_provider_radio);
                track.uri = stream;
                track.artUrl = station.optString("favicon");
                track.provider = MusicProviders.RADIO;
                tracks.add(track);
            }
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(R.string.kaimux_music_radio_error, message));
        }
    }

    private String stationMeta(JSONObject station) {
        String country = station.optString("country");
        String tags = station.optString("tags");
        if (tags.contains(",")) tags = tags.substring(0, tags.indexOf(','));
        if (!country.isEmpty() && !tags.isEmpty()) return country + " · " + tags;
        if (!country.isEmpty()) return country;
        if (!tags.isEmpty()) return tags;
        return station.optString("codec");
    }
}
