package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SoundCloud through its public web-player API (api-v2). There is no
 * registerable API key, so the web player's client_id is derived at runtime
 * from the homepage hydration data and cached; a 4xx forces one re-derive.
 * Only tracks with a progressive MP3 or plain HLS transcoding are returned;
 * encrypted HLS cannot be played by MediaPlayer. The track uri holds the
 * transcoding endpoint; the player service resolves it to a stream URL at
 * play time because those URLs expire.
 */
public class SoundCloudProvider extends MusicProvider {

    private static final String API = "https://api-v2.soundcloud.com";
    private static final String PREFS = "kaimux_music";
    private static final String KEY_CLIENT_ID = "soundcloud_client_id";
    private static final String KEY_CLIENT_ID_AT = "soundcloud_client_id_at";
    private static final long CLIENT_ID_TTL_MS = 24L * 60L * 60L * 1000L;
    // Desktop UA: the mobile UA gets an empty homepage, so no client_id.
    private static final String UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120 Safari/537.36";
    private static final Pattern HYDRATION_ID =
        Pattern.compile("\"apiClient\".*?\"id\"\\s*:\\s*\"([A-Za-z0-9]{16,})\"");
    private static final Pattern BUNDLE_ID =
        Pattern.compile("client_id\\s*[:=]\\s*\"([A-Za-z0-9]{32})\"");
    private static final Pattern SCRIPT_SRC =
        Pattern.compile("src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"");

    @Override public String id() { return MusicProviders.SOUNDCLOUD; }

    @Override public String label(Context context) {
        return context.getString(R.string.kaimux_music_provider_soundcloud);
    }

    @Override public String summary(Context context) {
        return context.getString(R.string.kaimux_music_provider_soundcloud_summary);
    }

    @Override public boolean isConfigured(Context context) { return true; }

    @Override public boolean supportsBrowse() { return true; }

    @Override
    public void search(Context context, String query, Result callback) {
        try {
            List<Track> tracks = searchTracks(context,
                MusicProviders.value(query).trim(), 40);
            callback.onResult(tracks, null);
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            callback.onResult(null, context.getString(
                R.string.kaimux_music_soundcloud_error, message));
        }
    }

    public List<Track> searchTracks(Context context, String query, int limit)
            throws Exception {
        String needle = query.isEmpty() ? "trending" : query;
        JSONObject root = new JSONObject(apiGet(context,
            "/search/tracks?q=" + MusicProviders.encode(needle)
                + "&limit=" + limit + "&offset=0"));
        return parseCollection(root.optJSONArray("collection"));
    }

    /** SoundCloud's own related-tracks graph, the closest thing to Spotify radio. */
    public List<Track> related(Context context, long trackId, int limit) throws Exception {
        JSONObject root = new JSONObject(apiGet(context,
            "/tracks/" + trackId + "/related?limit=" + limit));
        return parseCollection(root.optJSONArray("collection"));
    }

    private List<Track> parseCollection(JSONArray items) {
        List<Track> tracks = new ArrayList<>();
        if (items == null) return tracks;
        for (int i = 0; i < items.length(); i++) {
            Track track = parse(items.optJSONObject(i));
            if (track != null) tracks.add(track);
        }
        return tracks;
    }

    private Track parse(JSONObject item) {
        if (item == null || !"track".equals(item.optString("kind"))) return null;
        String title = item.optString("title").trim();
        long id = item.optLong("id");
        if (title.isEmpty() || id <= 0) return null;
        if (!item.optBoolean("streamable", true)) return null;

        String transcoding = playableTranscoding(item);
        if (transcoding.isEmpty()) return null;

        Track track = new Track();
        track.id = id;
        track.title = title;
        JSONObject user = item.optJSONObject("user");
        track.artist = user == null ? "" : user.optString("username").trim();
        track.album = item.optString("genre").trim();
        track.uri = transcoding;
        track.durationMs = item.optLong("duration");
        String art = item.optString("artwork_url").trim();
        if (art.isEmpty() && user != null) art = user.optString("avatar_url").trim();
        track.artUrl = art.replace("-large.", "-t500x500.");
        track.provider = MusicProviders.SOUNDCLOUD;
        return track;
    }

    /** Progressive MP3 first, plain HLS second, encrypted HLS never. */
    private String playableTranscoding(JSONObject item) {
        JSONObject media = item.optJSONObject("media");
        JSONArray transcodings = media == null ? null : media.optJSONArray("transcodings");
        if (transcodings == null) return "";
        String hls = "";
        for (int i = 0; i < transcodings.length(); i++) {
            JSONObject transcoding = transcodings.optJSONObject(i);
            if (transcoding == null) continue;
            JSONObject format = transcoding.optJSONObject("format");
            String protocol = format == null ? "" : format.optString("protocol");
            String url = transcoding.optString("url").trim();
            if (url.isEmpty()) continue;
            if ("progressive".equals(protocol)) return url;
            if ("hls".equals(protocol) && hls.isEmpty()) hls = url;
        }
        return hls;
    }

    /** Resolve a transcoding endpoint to the short-lived stream URL. */
    public static String resolveStream(Context context, String transcodingUrl)
            throws Exception {
        SoundCloudProvider provider = new SoundCloudProvider();
        String separator = transcodingUrl.contains("?") ? "&" : "?";
        JSONObject root = new JSONObject(provider.getWithClientId(context,
            transcodingUrl + separator + "client_id=", true));
        String url = root.optString("url").trim();
        if (url.isEmpty()) throw new Exception("no stream url");
        return url;
    }

    private String apiGet(Context context, String path) throws Exception {
        String separator = path.contains("?") ? "&" : "?";
        return getWithClientId(context, API + path + separator + "client_id=", true);
    }

    /** GET a URL whose client_id value is appended here; one re-derive on 4xx. */
    private String getWithClientId(Context context, String urlPrefix, boolean retry)
            throws Exception {
        String clientId = clientId(context, false);
        try {
            return httpGet(urlPrefix + clientId);
        } catch (Exception e) {
            if (!retry) throw e;
            String fresh = clientId(context, true);
            if (fresh.equals(clientId)) throw e;
            return httpGet(urlPrefix + fresh);
        }
    }

    private String clientId(Context context, boolean force) throws Exception {
        SharedPreferences prefs =
            context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!force) {
            String cached = prefs.getString(KEY_CLIENT_ID, "");
            long at = prefs.getLong(KEY_CLIENT_ID_AT, 0L);
            if (cached != null && !cached.isEmpty()
                && System.currentTimeMillis() - at < CLIENT_ID_TTL_MS) {
                return cached;
            }
        }
        String derived = deriveClientId();
        prefs.edit()
            .putString(KEY_CLIENT_ID, derived)
            .putLong(KEY_CLIENT_ID_AT, System.currentTimeMillis())
            .apply();
        return derived;
    }

    private String deriveClientId() throws Exception {
        String html = httpGet("https://soundcloud.com/");
        Matcher hydration = HYDRATION_ID.matcher(html);
        if (hydration.find()) return hydration.group(1);
        List<String> scripts = new ArrayList<>();
        Matcher script = SCRIPT_SRC.matcher(html);
        while (script.find()) scripts.add(script.group(1));
        for (int i = scripts.size() - 1; i >= 0; i--) {
            Matcher bundle = BUNDLE_ID.matcher(httpGet(scripts.get(i)));
            if (bundle.find()) return bundle.group(1);
        }
        throw new Exception("client id not found");
    }

    static String httpGet(String address) throws Exception {
        HttpURLConnection connection =
            (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent", UA);
        connection.setRequestProperty("Accept", "application/json");
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                long total = 0;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > 8L * 1024 * 1024) throw new Exception("response too large");
                    out.write(buffer, 0, read);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
