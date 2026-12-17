package com.termux.app.home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lyrics chain: local .lrc sidecar, disk cache, then LRCLIB (api/get, api/search).
 * Results are delivered on the main thread; callers guard against stale tracks.
 */
public final class LyricsLoader {

    public interface Callback {
        void onResult(Result result);
    }

    public enum Kind { SYNCED, PLAIN, INSTRUMENTAL, NONE, ERROR }

    public static final class Result {
        public final Kind kind;
        public final List<LyricsParser.Line> lines;
        public final String source;
        public final int retryAfterSec;

        Result(Kind kind, List<LyricsParser.Line> lines, String source, int retryAfterSec) {
            this.kind = kind;
            this.lines = lines == null ? Collections.emptyList() : lines;
            this.source = source;
            this.retryAfterSec = retryAfterSec;
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long INSTRUMENTAL_TTL_MS = 30L * 24 * 60 * 60 * 1000;
    // Positive cache also expires: a wrong LRCLIB match or a plain-only result
    // must not stick forever when better lyrics appear upstream.
    private static final long SYNCED_TTL_MS = 90L * 24 * 60 * 60 * 1000;
    private static final long PLAIN_TTL_MS = 30L * 24 * 60 * 60 * 1000;
    private static final String[] CACHE_SUFFIXES = {".lrc", ".plain", ".instrumental", ".miss"};

    private LyricsLoader() {}

    public static void load(Context context, Track track, int durationHintMs, Callback callback) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            Result result;
            try {
                result = loadBlocking(app, track, durationHintMs);
            } catch (Exception e) {
                result = new Result(Kind.ERROR, null, "error", 0);
            }
            Result delivered = result;
            MAIN.post(() -> callback.onResult(delivered));
        });
    }

    public static void clearNegativeCache(Context context, Track track) {
        clearNegativeCache(context, track, 0);
    }

    public static void clearNegativeCache(Context context, Track track, int durationHintMs) {
        File dir = new File(context.getApplicationContext().getCacheDir(), "lyrics");
        String hash = cacheKey(track, durationSeconds(track, durationHintMs));
        File miss = new File(dir, hash + ".miss");
        if (miss.isFile()) miss.delete();
        File instrumental = new File(dir, hash + ".instrumental");
        if (instrumental.isFile()) instrumental.delete();
    }

    private static Result loadBlocking(Context context, Track track, int durationHintMs) throws Exception {
        if (track == null) return new Result(Kind.NONE, null, "none", 0);

        File sidecar = LyricsParser.findLyricsFile(track);
        if (sidecar != null) {
            try {
                LyricsParser.Parsed parsed = LyricsParser.load(sidecar);
                if (!parsed.lines.isEmpty()) return fromParsed(parsed, "sidecar");
            } catch (Exception ignored) {}
        }

        String title = track.title == null ? "" : track.title.trim();
        if (title.isEmpty() || "Untitled".equalsIgnoreCase(title)) {
            return new Result(Kind.NONE, null, "none", 0);
        }
        boolean radio = "radio".equals(track.provider);
        int durationSec = durationSeconds(track, durationHintMs);
        String hash = cacheKey(track, durationSec);
        File dir = new File(context.getCacheDir(), "lyrics");

        Result cached = readCache(dir, hash);
        if (cached != null) return cached;
        if (radio) return new Result(Kind.NONE, null, "none", 0);

        String artist = track.displayArtist();
        String album = track.displayAlbum();

        JSONObject found = null;
        if (!TextUtils.isEmpty(artist)) {
            List<String[]> combos = new ArrayList<>();
            for (String titleVariant : titleVariants(title)) {
                for (String artistVariant : artistVariants(artist)) {
                    combos.add(new String[]{titleVariant, artistVariant});
                }
            }
            for (String[] combo : combos) {
                NetResponse response = httpGetJson(context, buildGetUrl(combo[0], combo[1], album, durationSec));
                if (response.status == 429 || response.status == 503) {
                    return new Result(Kind.ERROR, null, "error", response.retryAfterSec);
                }
                if (response.status == 200 && response.json != null) {
                    found = response.json;
                    break;
                }
                if (response.status >= 500) {
                    return new Result(Kind.ERROR, null, "error", response.retryAfterSec);
                }
            }
        }
        if (found == null) {
            NetResponse search = httpGetJson(context, buildSearchUrl(title, artist, album));
            if (search.status == 429 || search.status == 503) {
                return new Result(Kind.ERROR, null, "error", search.retryAfterSec);
            }
            if (search.status == 200 && search.array != null) {
                found = pickCandidate(search.array, title, artist, album, durationSec);
            } else if (search.status >= 500) {
                return new Result(Kind.ERROR, null, "error", search.retryAfterSec);
            }
        }
        if (found == null) {
            writeMarker(dir, hash + ".miss");
            return new Result(Kind.NONE, null, "lrclib", 0);
        }
        if (found.optBoolean("instrumental", false)) {
            writeMarker(dir, hash + ".instrumental");
            return new Result(Kind.INSTRUMENTAL, null, "lrclib", 0);
        }
        String synced = optLyricsText(found, "syncedLyrics");
        if (!TextUtils.isEmpty(synced)) {
            writeCache(dir, hash + ".lrc", synced);
            return fromParsed(LyricsParser.parse(synced), "lrclib");
        }
        String plain = optLyricsText(found, "plainLyrics");
        if (!TextUtils.isEmpty(plain)) {
            writeCache(dir, hash + ".plain", plain);
            return new Result(Kind.PLAIN, LyricsParser.parse(plain).lines, "lrclib", 0);
        }
        writeMarker(dir, hash + ".miss");
        return new Result(Kind.NONE, null, "lrclib", 0);
    }

    private static Result fromParsed(LyricsParser.Parsed parsed, String source) {
        if (parsed.lines.isEmpty()) return new Result(Kind.NONE, null, source, 0);
        return new Result(parsed.synced ? Kind.SYNCED : Kind.PLAIN, parsed.lines, source, 0);
    }

    private static Result readCache(File dir, String hash) {
        File synced = new File(dir, hash + ".lrc");
        if (synced.isFile()) {
            if (!isFresh(synced, SYNCED_TTL_MS)) {
                synced.delete();
            } else {
                String content = readText(synced);
                Result parsed = TextUtils.isEmpty(content)
                    ? null : fromParsed(LyricsParser.parse(content), "cache");
                if (parsed != null && parsed.kind != Kind.NONE) return parsed;
                synced.delete(); // corrupt/empty cache must not block refetch forever
            }
        }
        File plain = new File(dir, hash + ".plain");
        if (plain.isFile()) {
            if (!isFresh(plain, PLAIN_TTL_MS)) {
                plain.delete();
            } else {
                String content = readText(plain);
                List<LyricsParser.Line> lines = TextUtils.isEmpty(content)
                    ? Collections.emptyList() : LyricsParser.parse(content).lines;
                if (!lines.isEmpty()) return new Result(Kind.PLAIN, lines, "cache", 0);
                plain.delete();
            }
        }
        File instrumental = new File(dir, hash + ".instrumental");
        if (instrumental.isFile()) {
            if (isFresh(instrumental, INSTRUMENTAL_TTL_MS)) {
                return new Result(Kind.INSTRUMENTAL, null, "cache", 0);
            }
            instrumental.delete();
        }
        File miss = new File(dir, hash + ".miss");
        if (miss.isFile()) {
            if (isFresh(miss, MISS_TTL_MS)) return new Result(Kind.NONE, null, "cache", 0);
            miss.delete();
        }
        return null;
    }

    private static boolean isFresh(File file, long ttlMs) {
        return System.currentTimeMillis() - file.lastModified() < ttlMs;
    }

    private static JSONObject pickCandidate(JSONArray results, String title, String artist,
                                             String album, int durationSec) {
        String wantedTitle = norm(title);
        String wantedArtist = norm(artist);
        JSONObject best = null;
        int bestScore = -1;
        for (int i = 0; i < results.length(); i++) {
            JSONObject candidate = results.optJSONObject(i);
            if (candidate == null) continue;
            int score = score(candidate, wantedTitle, wantedArtist, norm(album), durationSec);
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return bestScore >= 60 ? best : null;
    }

    private static int score(JSONObject candidate, String title, String artist, String album, int durationSec) {
        String candidateTitle = norm(firstNonEmpty(candidate.optString("trackName"),
            candidate.optString("name")));
        if (candidateTitle.isEmpty()) return -1;
        int score;
        if (candidateTitle.equals(title)) score = 50;
        else if (candidateTitle.contains(title) || title.contains(candidateTitle)) score = 25;
        else return -1;
        if (!artist.isEmpty()) {
            String candidateArtist = norm(candidate.optString("artistName"));
            if (candidateArtist.equals(artist)) score += 30;
            else if (!candidateArtist.isEmpty()
                && (candidateArtist.contains(artist) || artist.contains(candidateArtist))) score += 15;
        }
        if (!album.isEmpty() && norm(candidate.optString("albumName")).equals(album)) score += 10;
        int candidateDuration = candidate.optInt("duration", 0);
        if (durationSec > 0 && candidateDuration > 0) {
            int diff = Math.abs(candidateDuration - durationSec);
            if (diff > 5) return -1;
            score += diff == 0 ? 20 : diff <= 2 ? 15 : 5;
        }
        if (!candidate.optBoolean("instrumental", false)
            && !TextUtils.isEmpty(optLyricsText(candidate, "syncedLyrics"))) score += 10;
        return score;
    }

    private static String buildGetUrl(String title, String artist, String album, int durationSec) {
        StringBuilder url = new StringBuilder("https://lrclib.net/api/get?track_name=" + encode(title));
        if (!TextUtils.isEmpty(artist)) url.append("&artist_name=").append(encode(artist));
        if (!TextUtils.isEmpty(album)) url.append("&album_name=").append(encode(album));
        if (durationSec > 0) url.append("&duration=").append(durationSec);
        return url.toString();
    }

    private static String buildSearchUrl(String title, String artist, String album) {
        if (!TextUtils.isEmpty(artist)) {
            StringBuilder url = new StringBuilder(
                "https://lrclib.net/api/search?track_name=" + encode(title));
            url.append("&artist_name=").append(encode(artist));
            if (!TextUtils.isEmpty(album)) url.append("&album_name=").append(encode(album));
            return url.toString();
        }
        String query = TextUtils.isEmpty(album) ? title : title + " " + album;
        return "https://lrclib.net/api/search?q=" + encode(query);
    }

    private static final class NetResponse {
        final int status;
        final JSONObject json;
        final JSONArray array;
        final int retryAfterSec;

        NetResponse(int status, JSONObject json, JSONArray array, int retryAfterSec) {
            this.status = status;
            this.json = json;
            this.array = array;
            this.retryAfterSec = retryAfterSec;
        }
    }

    private static NetResponse httpGetJson(Context context, String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", userAgent(context));
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            int retryAfter = 0;
            String header = connection.getHeaderField("Retry-After");
            if (header != null) {
                try {
                    retryAfter = Integer.parseInt(header.trim());
                } catch (Exception ignored) {}
            }
            if (status != 200) return new NetResponse(status, null, null, retryAfter);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            int total = 0;
            java.io.InputStream stream = connection.getInputStream();
            while ((read = stream.read(chunk)) != -1) {
                total += read;
                if (total > 1000000) break;
                buffer.write(chunk, 0, read);
            }
            String body = new String(buffer.toByteArray(), StandardCharsets.UTF_8).trim();
            if (body.startsWith("[")) return new NetResponse(status, null, new JSONArray(body), retryAfter);
            return new NetResponse(status, new JSONObject(body), null, retryAfter);
        } catch (Exception e) {
            return new NetResponse(e instanceof java.net.SocketTimeoutException ? 503 : 500, null, null, 0);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String userAgent(Context context) {
        try {
            String version = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionName;
            if (!TextUtils.isEmpty(version)) return "Kaimux/" + version + " (Android)";
        } catch (Exception ignored) {}
        return "Kaimux/0.118.0 (Android)";
    }

    private static int durationSeconds(Track track, int durationHintMs) {
        long seconds;
        if (durationHintMs > 0) {
            seconds = Math.round(durationHintMs / 1000.0);
        } else if (track.durationMs <= 0) {
            seconds = 0;
        } else if (track.durationMs >= 30 && track.durationMs < 3600) {
            seconds = track.durationMs; // provider stored seconds instead of ms
        } else {
            seconds = Math.round(track.durationMs / 1000.0);
        }
        return seconds >= 1 && seconds <= 3600 ? (int) seconds : 0;
    }

    private static String cacheKey(Track track, int durationSec) {
        String identity;
        if (track != null && !TextUtils.isEmpty(track.path)) {
            identity = "local|" + track.path.toLowerCase(Locale.US);
        } else if (track != null) {
            identity = "remote|" + nullToEmpty(track.provider) + "|" + norm(track.title) + "|"
                + norm(track.displayArtist()) + "|" + norm(track.displayAlbum()) + "|" + durationSec;
        } else {
            identity = "none";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte value : hash) hex.append(String.format(Locale.US, "%02x", value & 0xff));
            return hex.substring(0, 32);
        } catch (Exception e) {
            return String.valueOf(identity.hashCode());
        }
    }

    private static List<String> titleVariants(String title) {
        List<String> variants = new ArrayList<>();
        variants.add(title);
        String cleaned = cleanTitle(title);
        if (!cleaned.equals(title) && !cleaned.isEmpty()) variants.add(cleaned);
        return variants;
    }

    private static List<String> artistVariants(String artist) {
        List<String> variants = new ArrayList<>();
        variants.add(artist);
        String first = artist.split("[,&]")[0].trim();
        if (!first.isEmpty() && !first.equals(artist)) variants.add(first);
        return variants;
    }

    private static String cleanTitle(String title) {
        String cleaned = title.replaceAll(
            "(?i)\\s*[\\(\\[]\\s*(feat\\.?|ft\\.?|featuring)[^\\]\\)]*[\\]\\)]\\s*$", "").trim();
        cleaned = cleaned.replaceAll("(?i)\\s*-\\s*(feat\\.?|ft\\.?|featuring).*", "").trim();
        return cleaned;
    }

    private static String optLyricsText(JSONObject object, String key) {
        if (object == null || !object.has(key) || object.isNull(key)) return "";
        String value = object.optString(key, "");
        return value == null ? "" : value.trim();
    }

    private static String readText(File file) {
        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
            new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (!first) content.append('\n');
                first = false;
                content.append(line);
            }
        } catch (Exception e) {
            return "";
        }
        return content.toString();
    }

    private static void writeCache(File dir, String name, String content) {
        try {
            if (!dir.exists()) dir.mkdirs();
            // One verdict per track: drop contradictory siblings (e.g. an old
            // .lrc must not outrank a newer .miss/.instrumental marker).
            for (String suffix : CACHE_SUFFIXES) {
                if (name.endsWith(suffix)) {
                    String hash = name.substring(0, name.length() - suffix.length());
                    for (String other : CACHE_SUFFIXES) {
                        if (!other.equals(suffix)) new File(dir, hash + other).delete();
                    }
                    break;
                }
            }
            File temp = new File(dir, name + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
            File target = new File(dir, name);
            if (!temp.renameTo(target)) {
                // best effort: a stale cache file is preferable to failing the display
                try (FileOutputStream out = new FileOutputStream(target)) {
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                }
                temp.delete();
            }
        } catch (Exception ignored) {}
    }

    private static void writeMarker(File dir, String name) {
        writeCache(dir, name, String.valueOf(System.currentTimeMillis()));
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value;
        }
    }

    private static String norm(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.US).trim().replaceAll("\\s+", " ");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String firstNonEmpty(String first, String second) {
        return TextUtils.isEmpty(first) ? (second == null ? "" : second) : first;
    }
}
