package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Map;

/**
 * Settings extras (Kaii 2026-12-18): configuration backup/restore and
 * reset. Backups never contain API keys, passwords, or private keys.
 */
public final class SettingsExtras {

    public static final String PREFS = "kaimux_settings";
    public static final String KEY_HAPTIC = "haptic_tap";
    public static final String KEY_BIOMETRIC = "biometric_lock";
    public static final String KEY_BACKGROUND = "background_session";

    private static final String[] BACKUP_PREF_FILES = {
        "kaimux_home", "kaimux_agent_settings", PREFS, "kaimux_ssh_tunnels"
    };

    private SettingsExtras() {}

    public static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean hapticEnabled(Context context) {
        return prefs(context).getBoolean(KEY_HAPTIC, true);
    }

    public static String exportBackup(Context context) throws Exception {
        JSONObject root = new JSONObject();
        root.put("kaimuxBackup", 1);
        JSONObject prefsObj = new JSONObject();
        for (String file : BACKUP_PREF_FILES) {
            SharedPreferences sp = context.getSharedPreferences(
                file, Context.MODE_PRIVATE);
            JSONObject entries = new JSONObject();
            for (Map.Entry<String, ?> entry : sp.getAll().entrySet()) {
                String key = entry.getKey().toLowerCase();
                if (key.contains("key") || key.contains("token")
                        || key.contains("password") || key.contains("secret")) {
                    continue;
                }
                Object value = entry.getValue();
                if (value instanceof String || value instanceof Boolean
                        || value instanceof Integer || value instanceof Long
                        || value instanceof Float) {
                    entries.put(entry.getKey(), value);
                }
            }
            prefsObj.put(file, entries);
        }
        root.put("prefs", prefsObj);
        JSONArray profiles = new JSONArray();
        for (SftpStore.Profile profile : SftpStore.list(context)) {
            JSONObject item = new JSONObject();
            item.put("name", profile.name);
            item.put("host", profile.host);
            item.put("port", profile.port);
            item.put("username", profile.username);
            // passwordEnc and keyPath intentionally excluded.
            profiles.put(item);
        }
        root.put("sftpProfiles", profiles);
        return root.toString(2);
    }

    public static int importBackup(Context context, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        if (root.optInt("kaimuxBackup", 0) != 1) {
            throw new Exception("bukan file cadangan Kaimux");
        }
        int applied = 0;
        JSONObject prefsObj = root.optJSONObject("prefs");
        if (prefsObj != null) {
            for (String file : BACKUP_PREF_FILES) {
                JSONObject entries = prefsObj.optJSONObject(file);
                if (entries == null) continue;
                SharedPreferences.Editor editor = context
                    .getSharedPreferences(file, Context.MODE_PRIVATE).edit();
                java.util.Iterator<String> keys = entries.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    String lower = key.toLowerCase();
                    if (lower.contains("key") || lower.contains("token")
                            || lower.contains("password") || lower.contains("secret")) {
                        continue;
                    }
                    Object value = entries.get(key);
                    if (value instanceof String) editor.putString(key, (String) value);
                    else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                    else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                    else if (value instanceof Long) editor.putLong(key, (Long) value);
                    else if (value instanceof Double) {
                        editor.putFloat(key, ((Double) value).floatValue());
                    } else continue;
                    applied++;
                }
                editor.apply();
            }
        }
        JSONArray profiles = root.optJSONArray("sftpProfiles");
        if (profiles != null) {
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject item = profiles.getJSONObject(i);
                String host = item.optString("host", "");
                String username = item.optString("username", "");
                if (host.isEmpty() || username.isEmpty()) continue;
                boolean exists = false;
                for (SftpStore.Profile existing : SftpStore.list(context)) {
                    if (existing.host.equals(host)
                            && existing.username.equals(username)
                            && existing.port == item.optInt("port", 22)) {
                        exists = true;
                    }
                }
                if (exists) continue;
                SftpStore.Profile profile = new SftpStore.Profile();
                profile.id = java.util.UUID.randomUUID().toString();
                profile.name = item.optString("name", host);
                profile.host = host;
                profile.port = item.optInt("port", 22);
                profile.username = username;
                SftpStore.save(context, profile);
                applied++;
            }
        }
        return applied;
    }

    /** Reset preferences to defaults; files, sessions, hosts, keys stay. */
    public static void resetSettings(Context context) {
        for (String file : new String[]{"kaimux_home", "kaimux_agent_settings", PREFS}) {
            context.getSharedPreferences(file, Context.MODE_PRIVATE)
                .edit().clear().apply();
        }
        Kaimux2026.INSTANCE.setGlassTheme(context, true);
    }
}
