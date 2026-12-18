package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * SFTP host profiles (Kaii 2026-12-18). Passwords are encrypted with an
 * AndroidKeyStore AES-GCM key and never shown or logged; private keys are
 * copied into app-private storage by the UI. Host key fingerprints are
 * remembered per host so a changed key can be warned about.
 */
public final class SftpStore {

    private static final String PREFS = "kaimux_sftp";
    private static final String KEY_PROFILES = "profiles";
    private static final String KEY_FINGERPRINTS = "fingerprints";
    private static final String KEYSTORE_ALIAS = "kaimux_sftp_passwords";

    public static final class Profile {
        public String id = "";
        public String name = "";
        public String host = "";
        public int port = 22;
        public String username = "";
        /** Encrypted password (base64 iv:ciphertext), never plaintext. */
        public String passwordEnc = "";
        /** App-private path of the copied private key file, or empty. */
        public String keyPath = "";

        public boolean hasPassword() { return passwordEnc != null && !passwordEnc.isEmpty(); }
        public boolean hasKey() { return keyPath != null && !keyPath.isEmpty(); }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id); o.put("name", name); o.put("host", host);
                o.put("port", port); o.put("username", username);
                o.put("passwordEnc", passwordEnc); o.put("keyPath", keyPath);
            } catch (Exception ignored) {}
            return o;
        }

        static Profile fromJson(JSONObject o) {
            Profile p = new Profile();
            p.id = o.optString("id", "");
            p.name = o.optString("name", "");
            p.host = o.optString("host", "");
            p.port = o.optInt("port", 22);
            p.username = o.optString("username", "");
            p.passwordEnc = o.optString("passwordEnc", "");
            p.keyPath = o.optString("keyPath", "");
            return p;
        }
    }

    private SftpStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Profile> list(Context context) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(context).getString(KEY_PROFILES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Profile.fromJson(o));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void save(Context context, Profile profile) {
        List<Profile> all = list(context);
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(profile.id)) {
                all.set(i, profile);
                replaced = true;
            }
        }
        if (!replaced) all.add(profile);
        writeAll(context, all);
    }

    public static void delete(Context context, String id) {
        List<Profile> all = list(context);
        all.removeIf(p -> p.id.equals(id));
        writeAll(context, all);
    }

    private static void writeAll(Context context, List<Profile> all) {
        JSONArray arr = new JSONArray();
        for (Profile p : all) arr.put(p.toJson());
        prefs(context).edit().putString(KEY_PROFILES, arr.toString()).apply();
    }

    // ---- Password encryption (AndroidKeyStore AES-GCM) ---------------------

    private static SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEYSTORE_ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return gen.generateKey();
    }

    public static String encryptPassword(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    public static String decryptPassword(String enc) {
        if (enc == null || enc.isEmpty()) return "";
        try {
            String[] parts = enc.split(":", 2);
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] ct = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    // ---- Host key fingerprints ----------------------------------------------

    private static String fingerprintKey(Profile p) {
        return p.host.toLowerCase() + ":" + p.port;
    }

    public static String knownFingerprint(Context context, Profile p) {
        try {
            JSONObject obj = new JSONObject(
                prefs(context).getString(KEY_FINGERPRINTS, "{}"));
            return obj.optString(fingerprintKey(p), "");
        } catch (Exception e) {
            return "";
        }
    }

    public static void rememberFingerprint(Context context, Profile p, String fingerprint) {
        try {
            JSONObject obj = new JSONObject(
                prefs(context).getString(KEY_FINGERPRINTS, "{}"));
            obj.put(fingerprintKey(p), fingerprint);
            prefs(context).edit().putString(KEY_FINGERPRINTS, obj.toString()).apply();
        } catch (Exception ignored) {}
    }
}
