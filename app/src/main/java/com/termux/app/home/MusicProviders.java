package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import com.termux.R;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Registry and settings for the switchable music providers. */
public final class MusicProviders {

    public static final String KAIMUX = "kaimux";
    public static final String SOUNDCLOUD = "soundcloud";
    public static final String LOCAL = "local";
    public static final String NAVIDROME = "navidrome";
    public static final String RADIO = "radio";
    public static final String JIOSAAVN = "jiosaavn";
    public static final String AUDIUS = "audius";
    public static final String MONOCHROME = "monochrome";
    public static final String OPENVERSE = "openverse";

    private static final String PREFS = "kaimux_music";
    private static final String KEY_ACTIVE = "active_provider";
    private static final String KEY_NAV_URL = "navidrome_url";
    private static final String KEY_NAV_USER = "navidrome_user";
    private static final String KEY_NAV_PASS = "navidrome_password";
    private static final String KEY_MONO_SESSION = "monochrome_session";
    private static final String KEY_MONO_EXPIRES = "monochrome_expires";
    private static final String KEY_MONO_ENABLED = "provider_monochrome_enabled";
    private static final String KEY_SOUNDCLOUD_ENABLED = "provider_soundcloud_enabled";

    private static final MusicProvider LOCAL_PROVIDER = new LocalProvider();
    private static final UnifiedMusicProvider UNIFIED_PROVIDER = new UnifiedMusicProvider();

    private MusicProviders() {}

    public static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static final int PROFILE_NAME_MAX = 24;

    /** Stale/restored names can carry control chars or run far past the
     *  dialog cap; greetings only ever show a clean single-line name. */
    public static String sanitizeProfileName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cc}\\p{Cf}]", " ")
            .replaceAll("\\s+", " ").trim();
        if (cleaned.codePointCount(0, cleaned.length()) > PROFILE_NAME_MAX) {
            cleaned = cleaned.substring(0,
                cleaned.offsetByCodePoints(0, PROFILE_NAME_MAX)).trim();
        }
        return cleaned;
    }

    /** Recent searches pruned like stale prefs: blanks, 1-char terms,
     *  case/whitespace duplicates, anything past the cap of 8. */
    public static List<String> cleanSearchHistory(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String item : raw) {
            String value = item == null ? "" : item.trim();
            if (value.length() < 2) continue;
            boolean dup = false;
            for (String kept : out) if (kept.equalsIgnoreCase(value)) { dup = true; break; }
            if (dup) continue;
            out.add(value);
            if (out.size() >= 8) break;
        }
        return out;
    }

    public static String profileName(Context context) {
        return sanitizeProfileName(prefs(context).getString("profile_name", ""));
    }

    public static void saveProfileName(Context context, String raw) {
        prefs(context).edit().putString("profile_name", sanitizeProfileName(raw)).apply();
    }

    /** One catalog only: Monochrome and SoundCloud merged. */
    public static List<MusicProvider> all() {
        List<MusicProvider> providers = new ArrayList<>();
        providers.add(UNIFIED_PROVIDER);
        return providers;
    }

    public static MusicProvider get(String id) {
        return UNIFIED_PROVIDER;
    }

    public static UnifiedMusicProvider unified() {
        return UNIFIED_PROVIDER;
    }

    public static String activeId(Context context) {
        return KAIMUX;
    }

    // ------------------------------------------------- source on/off switches

    /**
     * Kaimux has exactly two catalog sources and both can be switched off in
     * Music settings. A disabled source is skipped everywhere: search, home
     * feed, radio autoplay and the source pills, so turning SoundCloud off
     * leaves a Monochrome-only catalog instead of silently mixing it back in.
     */
    public static boolean isMonochromeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MONO_ENABLED, true);
    }

    public static void setMonochromeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_MONO_ENABLED, enabled).apply();
    }

    public static boolean isSoundCloudEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SOUNDCLOUD_ENABLED, true);
    }

    public static void setSoundCloudEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SOUNDCLOUD_ENABLED, enabled).apply();
    }

    /** Generic form for the two source rows. Unknown ids are always off. */
    public static boolean isSourceEnabled(Context context, String providerId) {
        if (MONOCHROME.equals(providerId)) return isMonochromeEnabled(context);
        if (SOUNDCLOUD.equals(providerId)) return isSoundCloudEnabled(context);
        return false;
    }

    public static void setSourceEnabled(Context context, String providerId, boolean enabled) {
        if (MONOCHROME.equals(providerId)) setMonochromeEnabled(context, enabled);
        else if (SOUNDCLOUD.equals(providerId)) setSoundCloudEnabled(context, enabled);
    }

    public static boolean anySourceEnabled(Context context) {
        return isMonochromeEnabled(context) || isSoundCloudEnabled(context);
    }

    public static void setActiveId(Context context, String id) {
        prefs(context).edit().putString(KEY_ACTIVE, id).apply();
    }

    public static String navidromeUrl(Context context) {
        return value(prefs(context).getString(KEY_NAV_URL, ""));
    }

    public static String navidromeUser(Context context) {
        return value(prefs(context).getString(KEY_NAV_USER, ""));
    }

    public static String navidromePassword(Context context) {
        return value(prefs(context).getString(KEY_NAV_PASS, ""));
    }

    public static void saveNavidrome(Context context, String url, String user, String password) {
        prefs(context).edit()
            .putString(KEY_NAV_URL, normalizeServer(url))
            .putString(KEY_NAV_USER, value(user))
            .putString(KEY_NAV_PASS, value(password))
            .apply();
    }

    public static String monochromeSession(Context context) {
        SharedPreferences prefs = prefs(context);
        long expires = prefs.getLong(KEY_MONO_EXPIRES, 0L);
        if (expires <= System.currentTimeMillis() / 1000L) return "";
        return value(prefs.getString(KEY_MONO_SESSION, ""));
    }

    public static long monochromeSessionExpiresAt(Context context) {
        return prefs(context).getLong(KEY_MONO_EXPIRES, 0L);
    }

    public static void saveMonochromeSession(Context context, String session, long expiresAt) {
        prefs(context).edit()
            .putString(KEY_MONO_SESSION, value(session))
            .putLong(KEY_MONO_EXPIRES, expiresAt)
            .apply();
    }

    public static void clearMonochromeSession(Context context) {
        prefs(context).edit()
            .remove(KEY_MONO_SESSION)
            .remove(KEY_MONO_EXPIRES)
            .apply();
    }

    public static String normalizeServer(String url) {
        String value = value(url).trim();
        if (value.isEmpty()) return "";
        if (!value.startsWith("http://") && !value.startsWith("https://")) value = "https://" + value;
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    public static String value(String value) {
        return value == null ? "" : value;
    }

    public static String md5(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append(String.format(Locale.US, "%02x", b));
            return out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** Small JSON fetch helper shared by the network providers. */
    static String readUrl(String address) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent", "Kaimux/1.0 (Android)");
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
                    // API replies are small; cap the body so a huge error page
                    // cannot exhaust memory
                    if (total > 8L * 1024 * 1024) throw new Exception("response too large");
                    out.write(buffer, 0, read);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    static String encode(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static final class LocalProvider extends MusicProvider {
        @Override public String id() { return LOCAL; }

        @Override public String label(Context context) {
            return context.getString(R.string.kaimux_music_provider_local);
        }

        @Override public String summary(Context context) {
            return context.getString(R.string.kaimux_music_provider_local_summary);
        }

        @Override public boolean isConfigured(Context context) { return true; }

        @Override public void search(Context context, String query, Result callback) {
            List<Track> tracks = MusicLibrary.load(context.getApplicationContext());
            String needle = value(query).trim().toLowerCase(Locale.US);
            List<Track> result = new ArrayList<>();
            for (Track track : tracks) {
                if (needle.isEmpty()
                    || track.displayTitle().toLowerCase(Locale.US).contains(needle)
                    || track.displayArtist().toLowerCase(Locale.US).contains(needle)
                    || track.displayAlbum().toLowerCase(Locale.US).contains(needle)) {
                    result.add(track);
                }
            }
            callback.onResult(result, null);
        }
    }
}
