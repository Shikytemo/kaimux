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
 * Brankas (Kaii 2026-12-18): secrets encrypted with AES-256-GCM, key in
 * Android Keystore. Values are never stored plaintext, logged, or included
 * in configuration backups.
 */
public final class VaultStore {

    private static final String PREFS = "kaimux_vault";
    private static final String KEY_ITEMS = "items";
    private static final String KEYSTORE_ALIAS = "kaimux_vault_aes256";

    public static final class Item {
        public String id = "";
        public String name = "";
        public String project = "";
        public String category = "API Key";
        /** Encrypted value: base64(iv):base64(ciphertext). */
        public String valueEnc = "";

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id); o.put("name", name); o.put("project", project);
                o.put("category", category); o.put("valueEnc", valueEnc);
            } catch (Exception ignored) {}
            return o;
        }

        static Item fromJson(JSONObject o) {
            Item item = new Item();
            item.id = o.optString("id", "");
            item.name = o.optString("name", "");
            item.project = o.optString("project", "");
            item.category = o.optString("category", "API Key");
            item.valueEnc = o.optString("valueEnc", "");
            return item;
        }
    }

    private VaultStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Item> list(Context context) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(context).getString(KEY_ITEMS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Item.fromJson(o));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void save(Context context, Item item) {
        List<Item> all = list(context);
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(item.id)) {
                all.set(i, item);
                replaced = true;
            }
        }
        if (!replaced) all.add(item);
        writeAll(context, all);
    }

    public static void delete(Context context, String id) {
        List<Item> all = list(context);
        all.removeIf(item -> item.id.equals(id));
        writeAll(context, all);
    }

    private static void writeAll(Context context, List<Item> all) {
        JSONArray arr = new JSONArray();
        for (Item item : all) arr.put(item.toJson());
        prefs(context).edit().putString(KEY_ITEMS, arr.toString()).apply();
    }

    private static SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEYSTORE_ALIAS, null))
                .getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return gen.generateKey();
    }

    public static String encrypt(String plain) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(
                    cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)),
                    Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    public static String decrypt(String enc) {
        try {
            String[] parts = enc.split(":", 2);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(
                Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static String mask(String value) {
        if (value == null || value.isEmpty()) return "••••";
        if (value.length() <= 8) return "••••" + value.substring(value.length() - 2);
        return value.substring(0, 3) + "••••" + value.substring(value.length() - 4);
    }
}
