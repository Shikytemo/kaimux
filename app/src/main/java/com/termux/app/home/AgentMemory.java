package com.termux.app.home;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Persistent memory for the Agnes agent, kept in the app-private files dir:
 * long-term facts the agent saves itself, the conversation transcript, and a
 * compacted summary of older turns so long chats fit the context window.
 */
public final class AgentMemory {

    private static final String DIR = "kaimux-agent";
    private static final String FACTS_FILE = "memory.json";
    private static final String CHAT_FILE = "chat.json";
    private static final int MAX_FACTS = 200;
    private static final int MAX_FACT_CHARS = 2000;
    private static final int MAX_CHAT_MESSAGES = 400;

    private AgentMemory() {}

    private static File dir(Context context) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static JSONObject readJson(File file) {
        try {
            if (!file.isFile()) return new JSONObject();
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            return text.trim().isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void writeJson(File file, JSONObject json) {
        try {
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            Files.write(tmp.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(file)) {
                Files.write(file.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }

    // ---- Long-term facts -------------------------------------------------

    public static synchronized String saveFact(Context context, String key, String value) {
        key = key == null ? "" : key.trim();
        value = value == null ? "" : value.trim();
        if (key.isEmpty() || value.isEmpty()) return "error: key dan value wajib diisi";
        if (key.length() > 80) key = key.substring(0, 80);
        if (value.length() > MAX_FACT_CHARS) value = value.substring(0, MAX_FACT_CHARS);
        File file = new File(dir(context), FACTS_FILE);
        JSONObject facts = readJson(file);
        if (!facts.has(key) && facts.length() >= MAX_FACTS) {
            return "error: ingatan penuh (" + MAX_FACTS + "), hapus yang lama dulu";
        }
        try {
            JSONObject entry = new JSONObject();
            entry.put("value", value);
            entry.put("at", System.currentTimeMillis());
            facts.put(key, entry);
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
        writeJson(file, facts);
        return "tersimpan: " + key;
    }

    public static synchronized String listFacts(Context context) {
        JSONObject facts = readJson(new File(dir(context), FACTS_FILE));
        if (facts.length() == 0) return "(ingatan kosong)";
        StringBuilder out = new StringBuilder();
        Iterator<String> keys = facts.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject entry = facts.optJSONObject(key);
            String value = entry != null ? entry.optString("value") : facts.optString(key);
            out.append("- ").append(key).append(": ").append(value).append('\n');
        }
        return out.toString().trim();
    }

    public static synchronized String deleteFact(Context context, String key) {
        File file = new File(dir(context), FACTS_FILE);
        JSONObject facts = readJson(file);
        if (key == null || !facts.has(key.trim())) return "tidak ada ingatan bernama itu";
        facts.remove(key.trim());
        writeJson(file, facts);
        return "dihapus: " + key.trim();
    }

    // ---- Conversation transcript + compaction ----------------------------

    /** One stored turn. Role is user, assistant, or summary. */
    public static final class Turn {
        public final String role;
        public final String text;
        public Turn(String role, String text) {
            this.role = role;
            this.text = text == null ? "" : text;
        }
    }

    public static synchronized List<Turn> loadChat(Context context) {
        List<Turn> turns = new ArrayList<>();
        JSONObject root = readJson(new File(dir(context), CHAT_FILE));
        JSONArray array = root.optJSONArray("messages");
        if (array == null) return turns;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String role = item.optString("role");
            if (!"user".equals(role) && !"assistant".equals(role) && !"summary".equals(role)) continue;
            turns.add(new Turn(role, item.optString("text")));
        }
        return turns;
    }

    public static synchronized void saveChat(Context context, List<Turn> turns) {
        try {
            List<Turn> kept = turns.size() > MAX_CHAT_MESSAGES
                ? turns.subList(turns.size() - MAX_CHAT_MESSAGES, turns.size()) : turns;
            JSONArray array = new JSONArray();
            for (Turn turn : kept) {
                JSONObject item = new JSONObject();
                item.put("role", turn.role);
                item.put("text", turn.text);
                array.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("messages", array);
            writeJson(new File(dir(context), CHAT_FILE), root);
        } catch (Exception ignored) {
        }
    }

    public static synchronized void clearChat(Context context) {
        saveChat(context, new ArrayList<>());
    }

    /** Rough token estimate: about four characters per token. */
    public static int estimateTokens(List<Turn> turns) {
        long chars = 0;
        for (Turn turn : turns) chars += turn.text.length();
        return (int) (chars / 4);
    }
}
