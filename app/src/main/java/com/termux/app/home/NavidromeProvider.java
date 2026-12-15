package com.termux.app.home;

import android.content.Context;
import android.net.Uri;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Navidrome and other Subsonic-compatible servers. */
public class NavidromeProvider extends MusicProvider {

    private static final String API_VERSION = "1.16.1";
    private static final String CLIENT = "Kaimux";

    @Override public String id() { return MusicProviders.NAVIDROME; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_navidrome);
    }

    @Override public String summary(Context context) {
        String url = MusicProviders.navidromeUrl(context);
        if (url.isEmpty() || MusicProviders.navidromeUser(context).isEmpty())
            return context.getString(R.string.kaimux_music_provider_unconfigured);
        return Uri.parse(url).getHost() == null ? url : Uri.parse(url).getHost();
    }

    @Override public boolean isConfigured(Context context) {
        return !MusicProviders.navidromeUrl(context).isEmpty()
            && !MusicProviders.navidromeUser(context).isEmpty();
    }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        if (!isConfigured(context)) {
            callback.onResult(null, context.getString(R.string.kaimux_music_navidrome_missing));
            return;
        }
        String endpoint = MusicProviders.value(query).trim().isEmpty() ? "getRandomSongs.view" : "search3.view";
        String address = MusicProviders.navidromeUrl(context) + "/rest/" + endpoint
            + "?" + auth(context)
            + (endpoint.equals("search3.view")
                ? "&query=" + MusicProviders.encode(query) + "&songCount=60&artistCount=0&albumCount=0"
                : "&size=60");
        try {
            JSONObject root = new JSONObject(MusicProviders.readUrl(address));
            JSONObject response = root.optJSONObject("subsonic-response");
            if (response == null) throw new Exception("Invalid server response");
            if (!"ok".equals(response.optString("status"))) {
                JSONObject error = response.optJSONObject("error");
                throw new Exception(error == null ? "Server error" : error.optString("message", "Server error"));
            }
            JSONObject payload = response.optJSONObject(
                endpoint.equals("search3.view") ? "searchResult3" : "randomSongs");
            JSONArray songs = payload == null ? null : payload.optJSONArray("song");
            List<Track> tracks = new ArrayList<>();
            if (songs != null) {
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject song = songs.optJSONObject(i);
                    if (song == null) continue;
                    Track track = new Track();
                    track.id = song.optLong("id");
                    track.title = song.optString("title");
                    track.artist = song.optString("artist");
                    track.album = song.optString("album");
                    track.durationMs = song.optLong("duration") * 1000L;
                    track.provider = MusicProviders.NAVIDROME;
                    track.uri = MusicProviders.navidromeUrl(context) + "/rest/stream.view?id="
                        + MusicProviders.encode(song.optString("id")) + "&" + auth(context);
                    String cover = song.optString("coverArt");
                    if (!cover.isEmpty()) {
                        track.artUrl = MusicProviders.navidromeUrl(context) + "/rest/getCoverArt.view?id="
                            + MusicProviders.encode(cover) + "&size=400&" + auth(context);
                    }
                    tracks.add(track);
                }
            }
            callback.onResult(tracks, null);
        } catch (Exception e) {
            callback.onResult(null, readableError(context, e));
        }
    }

    private String readableError(Context context, Exception error) {
        String message = error == null || error.getMessage() == null ? "" : error.getMessage();
        if (message.startsWith("HTTP ")) {
            return context.getString(R.string.kaimux_music_navidrome_unreachable, message);
        }
        return context.getString(R.string.kaimux_music_navidrome_error, message);
    }

    private String auth(Context context) {
        byte[] random = new byte[4];
        new java.util.Random().nextBytes(random);
        StringBuilder salt = new StringBuilder();
        for (byte b : random) salt.append(String.format(java.util.Locale.US, "%02x", b));
        String token = MusicProviders.md5(
            MusicProviders.navidromePassword(context) + salt);
        return "u=" + MusicProviders.encode(MusicProviders.navidromeUser(context))
            + "&t=" + token + "&s=" + salt
            + "&v=" + API_VERSION + "&c=" + CLIENT + "&f=json";
    }
}
