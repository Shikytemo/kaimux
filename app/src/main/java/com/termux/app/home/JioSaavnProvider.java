package com.termux.app.home;

import android.content.Context;
import android.text.Html;
import androidx.core.text.HtmlCompat;
import android.util.Base64;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/** JioSaavn's public catalog. No account, AAC streams up to 320 kbps. */
public class JioSaavnProvider extends MusicProvider {

    private static final String API = "https://www.jiosaavn.com/api.php";
    private static final String DES_KEY = "38346591";

    @Override public String id() { return MusicProviders.JIOSAAVN; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_jiosaavn);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_jiosaavn_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        String needle = MusicProviders.value(query).trim();
        String address;
        if (needle.isEmpty()) {
            address = API + "?__call=content.getTrending&_format=json&_marker=0"
                + "&api_version=4&ctx=android&p=1&n=40&entity_type=song";
        } else {
            address = API + "?__call=search.getResults&_format=json&_marker=0"
                + "&api_version=4&ctx=android&p=1&n=30&q=" + MusicProviders.encode(needle);
        }
        try {
            String body = MusicProviders.readUrl(address);
            List<Track> tracks = new ArrayList<>();
            if (needle.isEmpty()) {
                JSONArray items = new JSONArray(body);
                java.util.Set<Long> seen = new java.util.HashSet<>();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject song = items.optJSONObject(i);
                    if (song == null || !"song".equals(song.optString("type"))) continue;
                    Track track = parse(song);
                    if (track != null && seen.add(track.id)) tracks.add(track);
                }
                // getTrending is mostly albums/playlists: expand the first few
                // playlists into their songs so browse looks like a real chart
                int expanded = 0;
                for (int i = 0; i < items.length() && expanded < 3 && tracks.size() < 60; i++) {
                    JSONObject entity = items.optJSONObject(i);
                    if (entity == null || !"playlist".equals(entity.optString("type"))) continue;
                    String listId = entity.optString("id");
                    if (listId.isEmpty()) continue;
                    expanded++;
                    try {
                        String detail = MusicProviders.readUrl(API
                            + "?__call=playlist.getDetails&_format=json&_marker=0"
                            + "&api_version=4&ctx=android&listid="
                            + MusicProviders.encode(listId));
                        JSONArray songs = new JSONObject(detail).optJSONArray("list");
                        if (songs == null) continue;
                        for (int j = 0; j < songs.length() && tracks.size() < 60; j++) {
                            Track track = parse(songs.optJSONObject(j));
                            if (track != null && seen.add(track.id)) tracks.add(track);
                        }
                    } catch (Exception ignored) {}
                }
            } else {
                JSONArray items = new JSONObject(body).optJSONArray("results");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        Track track = parse(items.optJSONObject(i));
                        if (track != null) tracks.add(track);
                    }
                }
            }
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(R.string.kaimux_music_jiosaavn_error, message));
        }
    }

    private Track parse(JSONObject song) {
        if (song == null) return null;
        JSONObject more = song.optJSONObject("more_info");
        if (more == null) more = new JSONObject();
        String encrypted = more.optString("encrypted_media_url");
        if (encrypted.isEmpty()) return null;
        String uri;
        try {
            uri = decrypt(encrypted);
        } catch (Exception e) {
            return null;
        }
        if (uri.isEmpty()) return null;
        if (more.optBoolean("320kbps")) uri = uri.replace("_96.mp4", "_320.mp4");

        Track track = new Track();
        track.id = song.optString("id").hashCode() & 0xFFFFFFFFL;
        track.title = text(song.optString("title"));
        if (track.title.isEmpty()) return null;
        track.artist = artists(more);
        if (track.artist.isEmpty()) track.artist = text(song.optString("subtitle"));
        track.album = text(more.optString("album"));
        track.durationMs = more.optLong("duration") * 1000L;
        track.uri = uri;
        track.artUrl = artwork(song.optString("image"));
        track.provider = MusicProviders.JIOSAAVN;
        return track;
    }

    private String artists(JSONObject more) {
        JSONObject map = more.optJSONObject("artistMap");
        if (map != null) {
            JSONArray primary = map.optJSONArray("primary_artists");
            if (primary != null) {
                List<String> names = new ArrayList<>();
                for (int i = 0; i < primary.length(); i++) {
                    JSONObject artist = primary.optJSONObject(i);
                    String name = artist == null ? "" : text(artist.optString("name"));
                    if (!name.isEmpty()) names.add(name);
                }
                if (!names.isEmpty()) return join(names);
            }
        }
        String singers = text(more.optString("singers"));
        if (!singers.isEmpty()) return singers;
        return "";
    }

    private static String join(List<String> names) {
        StringBuilder out = new StringBuilder();
        for (String name : names) {
            if (out.length() > 0) out.append(", ");
            out.append(name);
        }
        return out.toString();
    }

    private static String artwork(String url) {
        if (url.isEmpty()) return "";
        return url.replace("50x50", "500x500").replace("150x150", "500x500");
    }

    private static String text(String value) {
        if (value == null || value.isEmpty()) return "";
        return HtmlCompat.fromHtml(value, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim();
    }

    private static String decrypt(String encrypted) throws Exception {
        byte[] data = Base64.decode(encrypted, Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE,
            new SecretKeySpec(DES_KEY.getBytes(StandardCharsets.UTF_8), "DES"));
        return new String(cipher.doFinal(data), StandardCharsets.UTF_8).trim();
    }
}
