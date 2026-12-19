package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * AI provider with the user's own API key, entered in the app and kept in
 * private preferences. No provider or model is bundled; the user chooses
 * both. It picks recommendation seeds (artists and search
 * queries) adapted to the user's taste: Indonesian or western artists, DJ,
 * boxing/workout, breakbeat, phonk, and whatever the play history shows.
 * Every call is cached and optional; without a key or on any error the
 * local recommendation engine runs unchanged.
 */
public final class AgnesAi {

    /** No bundled provider: the user enters a base URL and model in the app. */
    public static final String DEFAULT_BASE_URL = "";
    public static final String DEFAULT_MODEL = "";

    private static final String KEY_API_KEY = "agnes_api_key";
    private static final String KEY_MODEL = "agnes_model";
    private static final String KEY_BASE_URL = "agnes_base_url";
    private static final String KEY_TASTES = "music_tastes";
    private static final String KEY_CACHE = "agnes_seed_cache";
    private static final String KEY_CACHE_AT = "agnes_seed_cache_at";
    private static final String KEY_CACHE_SIG = "agnes_seed_cache_sig";
    private static final long CACHE_TTL_MS = 6L * 60L * 60L * 1000L;

    /** Taste lanes the user can pick; ids are stored, labels come from strings. */
    public static final String[] TASTE_IDS = {
        "indo", "western", "dj", "boxing", "breakbeat", "phonk", "dangdut", "lofi"
    };

    private AgnesAi() {}

    private static SharedPreferences prefs(Context context) {
        return MusicProviders.prefs(context);
    }

    public static String legacyApiKey(Context context) {
        return MusicProviders.value(prefs(context).getString(KEY_API_KEY, "")).trim();
    }

    public static String legacyModel(Context context) {
        String model = MusicProviders.value(prefs(context).getString(KEY_MODEL, "")).trim();
        if (model.isEmpty() || model.length() > 80 || hasControl(model)) {
            return DEFAULT_MODEL;
        }
        return model;
    }

    public static String legacyBaseUrl(Context context) {
        String base = MusicProviders.value(prefs(context).getString(KEY_BASE_URL, "")).trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        boolean valid = false;
        try {
            java.net.URL url = new java.net.URL(base);
            String proto = url.getProtocol();
            String host = url.getHost();
            if ("https".equals(proto) && host != null && host.contains(".")) valid = true;
            else if ("http".equals(proto) && isLocalHost(host)) valid = true;
        } catch (Exception ignored) {
        }
        return valid ? base : DEFAULT_BASE_URL;
    }

    static void syncLegacyFromProfile(Context context, AiProfile profile) {
        if (profile == null) return;
        prefs(context).edit()
            .putString(KEY_API_KEY, MusicProviders.value(profile.apiKey).trim())
            .putString(KEY_MODEL, MusicProviders.value(profile.model).trim())
            .putString(KEY_BASE_URL, MusicProviders.value(profile.baseUrl).trim())
            .remove(KEY_CACHE)
            .remove(KEY_CACHE_AT)
            .remove(KEY_CACHE_SIG)
            .apply();
    }

    public static String apiKey(Context context) {
        return MusicProviders.value(AiProviderStore.active(context).apiKey).trim();
    }

    public static String model(Context context) {
        String model = MusicProviders.value(AiProviderStore.active(context).model).trim();
        if (model.isEmpty() || model.length() > 120 || hasControl(model)) {
            return DEFAULT_MODEL;
        }
        return model;
    }

    public static String baseUrl(Context context) {
        return AiProviderStore.cleanBaseUrl(
            AiProviderStore.active(context).baseUrl,
            AiProviderStore.active(context).protocol);
    }

    public static void saveSettings(Context context, String apiKey, String model,
                                    String baseUrl) {
        AiProfile active = AiProviderStore.active(context).copy();
        active.apiKey = MusicProviders.value(apiKey).trim();
        active.model = MusicProviders.value(model).trim();
        active.baseUrl = MusicProviders.value(baseUrl).trim();
        AiProviderStore.saveProfile(context, active, true);
    }

    public static boolean isConfigured(Context context) {
        return AiProviderStore.active(context).isConfigured();
    }

    /**
     * Stored tastes, pruned to lanes that still exist. Unknown ids from an
     * older version (or case/space variants) are dropped and the cleaned
     * set is written back, so card reasons only name real picked lanes.
     * Canonical TASTE_IDS order keeps the reason text stable.
     */
    public static Set<String> tastes(Context context) {
        Set<String> stored = prefs(context).getStringSet(KEY_TASTES, null);
        if (stored == null) return new LinkedHashSet<>();
        Set<String> clean = cleanTastes(stored);
        if (!clean.equals(stored)) {
            prefs(context).edit().putStringSet(KEY_TASTES, new HashSet<>(clean)).apply();
        }
        return clean;
    }

    static Set<String> cleanTastes(Set<String> tastes) {
        Set<String> clean = new LinkedHashSet<>();
        if (tastes == null) return clean;
        for (String id : TASTE_IDS) {
            if (tastes.contains(id)) clean.add(id);
        }
        return clean;
    }

    public static void saveTastes(Context context, Set<String> tastes) {
        prefs(context).edit()
            .putStringSet(KEY_TASTES, new HashSet<>(cleanTastes(tastes)))
            .remove(KEY_CACHE)
            .remove(KEY_CACHE_AT)
            .remove(KEY_CACHE_SIG)
            .apply();
    }

    /**
     * Seed queries for the home feed, adapted to tastes and history.
     * Returns an empty list when unconfigured or on any failure.
     */
    public static List<String> homeSeeds(Context context, List<Track> loved,
                                         List<Track> history) {
        if (!isConfigured(context)) return new ArrayList<>();
        String signature = signature(context, loved, history, "");
        List<String> cached = cachedSeeds(context, signature);
        if (!cached.isEmpty()) return cached;
        try {
            String prompt = "You pick music recommendation seeds for an Indonesian listener. "
                + "Selected taste lanes: " + tasteText(context) + ". "
                + "Loved artists: " + artistList(loved, 8) + ". "
                + "Recently played: " + trackList(history, 10) + ". "
                + "Return ONLY a JSON array of 6 short search queries (artist names or "
                + "genre phrases like \"dj breakbeat indo\", \"boxing phonk workout\", "
                + "\"lagu indo galau\") that fit these tastes and mix familiar artists with "
                + "new ones in the same lanes. No markdown, no explanation.";
            List<String> seeds = parseSeeds(chat(context, prompt));
            if (!seeds.isEmpty()) cacheSeeds(context, signature, seeds);
            return seeds;
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    /** Seed queries for autoplay radio after the given track. */
    public static List<String> radioSeeds(Context context, Track seed) {
        if (!isConfigured(context) || seed == null) return new ArrayList<>();
        try {
            String prompt = "A listener just played \"" + seed.displayTitle() + "\" by "
                + seed.displayArtist() + ". Selected taste lanes: "
                + tasteText(context) + ". Return ONLY a JSON array of 4 short search "
                + "queries (similar artists or genre phrases, Indonesian or western as "
                + "fits) for what should play next. No markdown, no explanation.";
            return parseSeeds(chat(context, prompt));
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private static String tasteText(Context context) {
        Set<String> tastes = tastes(context);
        if (tastes.isEmpty()) return "none selected, infer from history";
        StringBuilder out = new StringBuilder();
        for (String id : TASTE_IDS) {
            if (!tastes.contains(id)) continue;
            if (out.length() > 0) out.append(", ");
            out.append(tastePrompt(id));
        }
        return out.toString();
    }

    private static String tastePrompt(String id) {
        switch (id) {
            case "indo": return "Indonesian artists";
            case "western": return "western artists";
            case "dj": return "DJ remix";
            case "boxing": return "boxing workout phonk";
            case "breakbeat": return "breakbeat";
            case "phonk": return "phonk";
            case "dangdut": return "dangdut koplo";
            case "lofi": return "lofi chill";
            default: return id;
        }
    }

    /** Local seed queries per taste lane, used when no AI key is set. */
    public static List<String> localTasteSeeds(Context context) {
        List<String> seeds = new ArrayList<>();
        Set<String> tastes = tastes(context);
        for (String id : TASTE_IDS) {
            if (!tastes.contains(id)) continue;
            switch (id) {
                case "indo": seeds.add("Hindia"); seeds.add("Tulus"); break;
                case "western": seeds.add("Taylor Swift"); seeds.add("The Weeknd"); break;
                case "dj": seeds.add("dj remix indo"); seeds.add("dj breakbeat"); break;
                case "boxing": seeds.add("boxing phonk workout"); break;
                case "breakbeat": seeds.add("breakbeat indo"); break;
                case "phonk": seeds.add("phonk"); break;
                case "dangdut": seeds.add("dangdut koplo"); break;
                case "lofi": seeds.add("lofi beats"); break;
                default: break;
            }
        }
        return seeds;
    }

    private static String artistList(List<Track> tracks, int limit) {
        Set<String> seen = new HashSet<>();
        StringBuilder out = new StringBuilder();
        for (Track track : tracks) {
            String artist = track.displayArtist();
            if (artist.isEmpty() || !seen.add(artist.toLowerCase())) continue;
            if (out.length() > 0) out.append(", ");
            out.append(artist);
            if (seen.size() >= limit) break;
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private static String trackList(List<Track> tracks, int limit) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tracks.size() && i < limit; i++) {
            Track track = tracks.get(i);
            if (out.length() > 0) out.append("; ");
            out.append(track.displayTitle()).append(" - ").append(track.displayArtist());
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private static String signature(Context context, List<Track> loved,
                                    List<Track> history, String extra) {
        return (tastes(context).toString() + "|" + artistList(loved, 8) + "|"
            + trackList(history, 5) + "|" + extra).hashCode() + "";
    }

    private static void pruneSeedCache(SharedPreferences prefs) {
        prefs.edit().remove(KEY_CACHE).remove(KEY_CACHE_AT).remove(KEY_CACHE_SIG).apply();
    }

    /**
     * Cached seeds, cleaned like fresh ones. Expired, future-dated (clock
     * skew or restored backup), signature-mismatched, or corrupt caches are
     * pruned instead of lingering, so stale seeds cannot resurrect when the
     * signature happens to match again. Blank/duplicate/overlong entries
     * from an older version are dropped and the cleaned list written back.
     */
    private static List<String> cachedSeeds(Context context, String signature) {
        SharedPreferences prefs = prefs(context);
        long age = System.currentTimeMillis() - prefs.getLong(KEY_CACHE_AT, 0L);
        if (age < 0 || age > CACHE_TTL_MS
                || !signature.equals(prefs.getString(KEY_CACHE_SIG, ""))) {
            pruneSeedCache(prefs);
            return new ArrayList<>();
        }
        try {
            JSONArray array = new JSONArray(prefs.getString(KEY_CACHE, "[]"));
            List<String> raw = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) raw.add(array.optString(i));
            List<String> seeds = cleanSeeds(raw);
            if (seeds.isEmpty()) {
                pruneSeedCache(prefs);
            } else if (seeds.size() != array.length()) {
                prefs.edit().putString(KEY_CACHE, new JSONArray(seeds).toString()).apply();
            }
            return seeds;
        } catch (Exception e) {
            pruneSeedCache(prefs);
            return new ArrayList<>();
        }
    }

    private static void cacheSeeds(Context context, String signature, List<String> seeds) {
        prefs(context).edit()
            .putString(KEY_CACHE, new JSONArray(seeds).toString())
            .putLong(KEY_CACHE_AT, System.currentTimeMillis())
            .putString(KEY_CACHE_SIG, signature)
            .apply();
    }

    /** Seeds cleaned one way everywhere: trim, non-empty, <=60 chars,
     *  case-insensitive dedupe, cap 8. Fresh AI seeds used to skip the
     *  dedupe that cached seeds got. */
    static List<String> cleanSeeds(List<String> raw) {
        List<String> seeds = new ArrayList<>();
        if (raw == null) return seeds;
        Set<String> seen = new HashSet<>();
        for (String item : raw) {
            if (seeds.size() >= 8) break;
            String seed = item == null ? "" : item.trim();
            if (!seed.isEmpty() && seed.length() <= 60
                    && seen.add(seed.toLowerCase())) seeds.add(seed);
        }
        return seeds;
    }

    static List<String> parseSeeds(String content) {
        List<String> seeds = new ArrayList<>();
        if (content == null) return seeds;
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) return seeds;
        try {
            JSONArray array = new JSONArray(content.substring(start, end + 1));
            List<String> raw = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) raw.add(array.optString(i));
            seeds.addAll(cleanSeeds(raw));
        } catch (Exception ignored) {
        }
        return seeds;
    }

    /**
     * General-purpose chat for the AI screen. History is alternating
     * user/assistant strings; systemPrompt sets the mode (chat, terminal
     * commands, error explanation, summary, translation).
     */
    public static String chat(Context context, String systemPrompt,
                              List<String> history, String prompt) throws Exception {
        return chatStream(context, systemPrompt, history, prompt, null);
    }

    public static String chatStream(Context context, String systemPrompt,
                                    List<String> history, String prompt,
                                    AiStreamClient.StreamCallback callback) throws Exception {
        JSONArray messages = new JSONArray();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", systemPrompt);
            messages.put(system);
        }
        for (int i = 0; i < history.size(); i++) {
            JSONObject item = new JSONObject();
            item.put("role", i % 2 == 0 ? "user" : "assistant");
            item.put("content", history.get(i));
            messages.put(item);
        }
        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", prompt);
        messages.put(message);
        AiProfile profile = AiProviderStore.active(context);
        AiStreamClient.Response res = AiStreamClient.complete(profile, messages, null, callback);
        return res.text;
    }

    /** Raw multi-protocol messages call, used by the agent loop. */
    public static String chatMessages(Context context, JSONArray messages,
                                      int maxTokens) throws Exception {
        AiProfile profile = AiProviderStore.active(context).copy();
        profile.maxTokens = Math.max(profile.maxTokens, maxTokens);
        return AiStreamClient.complete(profile, messages, null, null).text;
    }

    private static String chat(Context context, String prompt) throws Exception {
        JSONArray messages = new JSONArray();
        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", prompt);
        messages.put(message);
        AiProfile profile = AiProviderStore.active(context).copy();
        profile.temperature = 0.8;
        profile.maxTokens = 300;
        profile.supportsStreaming = false;
        profile.supportsTools = false;
        return AiStreamClient.complete(profile, messages, null, null).text;
    }

    private static boolean isLocalHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase();
        return "localhost".equals(h) || "127.0.0.1".equals(h)
            || h.startsWith("192.168.") || h.startsWith("10.");
    }

    // String.chars() needs API 24; minSdk is 21.
    private static boolean hasControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) <= 32) return true;
        }
        return false;
    }
}
