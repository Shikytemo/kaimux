package com.termux.app.home;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Persistent memory for the Kaimux Agent, kept in the app-private files dir:
 * long-term facts the agent saves itself, the conversation transcript, and a
 * compacted summary of older turns so long chats fit the context window.
 */
public final class AgentMemory {

    private static final String DIR = "kaimux-agent";
    private static final String FACTS_FILE = "memory.json";
    private static final String CHAT_FILE = "chat.json";
    private static final String CHATS_DIR = "chats";
    private static final String ACTIVE_FILE = "active-chat.txt";
    private static final int MAX_FACTS = 200;
    private static final int MAX_FACT_CHARS = 2000;
    private static final int MAX_CHAT_MESSAGES = 400;

    private AgentMemory() {}

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeText(File file, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static File agentWorkDir(Context context) {
        File dir = new File(com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH,
            ".kaimux-agent");
        if (!dir.exists()) dir.mkdirs();
        if (!dir.canWrite()) {
            dir = new File(context.getApplicationContext().getFilesDir(), "kaimux-agent-home");
            if (!dir.exists()) dir.mkdirs();
        }
        return dir;
    }

    private static File dir(Context context) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static JSONObject readJson(File file) {
        try {
            if (!file.isFile()) return new JSONObject();
            String text = readText(file);
            return text.trim().isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void writeJson(File file, JSONObject json) {
        try {
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            String text = json.toString();
            writeText(tmp, text);
            if (!tmp.renameTo(file)) {
                writeText(file, text);
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }

    // ---- Long-term facts -------------------------------------------------

    /** Deletes every long-term fact (Pengaturan Agent: Hapus semua ingatan). */
    public static synchronized void clearFacts(Context context) {
        writeJson(new File(dir(context), FACTS_FILE), new JSONObject());
    }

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

    public static synchronized java.util.Map<String, String> factsMap(Context context) {
        java.util.Map<String, String> out = new java.util.TreeMap<>();
        JSONObject facts = readJson(new File(dir(context), FACTS_FILE));
        Iterator<String> keys = facts.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject entry = facts.optJSONObject(key);
            out.put(key, entry != null ? entry.optString("value") : facts.optString(key));
        }
        return out;
    }

    // ---- Conversation transcript + compaction ----------------------------

    /** One stored turn. Role is user, assistant, summary, or UI-only step/diff. */
    public static final class Turn {
        public final String role;
        public final String text;
        public Turn(String role, String text) {
            this.role = role;
            this.text = text == null ? "" : text;
        }
    }

    public static synchronized String activeChatId(Context context) {
        try {
            File file = new File(dir(context), ACTIVE_FILE);
            if (file.isFile()) {
                String id = readText(file).trim();
                if (!id.isEmpty()) return id;
            }
        } catch (Exception ignored) {
        }
        return "utama";
    }

    public static synchronized void setActiveChatId(Context context, String id) {
        try {
            writeText(new File(dir(context), ACTIVE_FILE), id);
        } catch (Exception ignored) {
        }
    }

    private static File chatFile(Context context, String id) {
        if ("utama".equals(id)) return new File(dir(context), CHAT_FILE);
        File chats = new File(dir(context), CHATS_DIR);
        if (!chats.exists()) chats.mkdirs();
        return new File(chats, id.replaceAll("[^a-zA-Z0-9_-]", "-") + ".json");
    }

    /** Chat ids, newest first, "utama" (the original transcript) included. */
    public static synchronized List<String> listChats(Context context) {
        List<String> ids = new ArrayList<>();
        File chats = new File(dir(context), CHATS_DIR);
        File[] files = chats.listFiles((d, name) -> name.endsWith(".json"));
        if (files != null) {
            java.util.Arrays.sort(files,
                (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File file : files) {
                ids.add(file.getName().substring(0, file.getName().length() - 5));
            }
        }
        // "utama" is only listed while its transcript file exists; after the
        // user closes that session it must not resurrect in the pill row
        // (Kaii 2026-12-18: "session chat gabisa di close").
        if (chatFile(context, "utama").isFile()) ids.add("utama");
        if (ids.isEmpty()) ids.add("utama");
        return ids;
    }

    public static synchronized String newChat(Context context) {
        String id = "chat-" + System.currentTimeMillis();
        setActiveChatId(context, id);
        saveChat(context, new ArrayList<>());
        return id;
    }

    public static synchronized void deleteChat(Context context, String id) {
        boolean wasActive = id.equals(activeChatId(context));
        chatFile(context, id).delete();
        if (wasActive) {
            List<String> remaining = listChats(context);
            // Closing the last session starts a fresh empty one instead of
            // pointing at the just-deleted transcript.
            if (remaining.size() == 1 && "utama".equals(remaining.get(0))
                    && !chatFile(context, "utama").isFile()) {
                newChat(context);
            } else {
                setActiveChatId(context, remaining.get(0));
            }
        }
    }

    public static synchronized List<Turn> loadChat(Context context) {
        return loadChat(context, activeChatId(context));
    }

    public static synchronized List<Turn> loadChat(Context context, String id) {
        List<Turn> turns = new ArrayList<>();
        JSONObject root = readJson(chatFile(context, id));
        JSONArray array = root.optJSONArray("messages");
        if (array == null) return turns;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String role = item.optString("role");
            if (!"user".equals(role) && !"assistant".equals(role) && !"summary".equals(role)
                    && !"step".equals(role) && !"diff".equals(role)) continue;
            turns.add(new Turn(role, item.optString("text")));
        }
        return turns;
    }

    public static synchronized void saveChat(Context context, List<Turn> turns) {
        saveChat(context, activeChatId(context), turns);
    }

    public static synchronized void saveChat(Context context, String chatId, List<Turn> turns) {
        try {
            String targetId = (chatId == null || chatId.trim().isEmpty())
                ? activeChatId(context) : chatId;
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
            writeJson(chatFile(context, targetId), root);
        } catch (Exception ignored) {
        }
    }

    public static synchronized void clearChat(Context context) {
        saveChat(context, new ArrayList<>());
    }

    /** True for transcript entries that are rendered but never sent to the model. */
    public static boolean isUiOnly(String role) {
        return "step".equals(role) || "diff".equals(role);
    }

    /** Rough token estimate: about four characters per token. */
    public static int estimateTokens(List<Turn> turns) {
        long chars = 0;
        for (Turn turn : turns) {
            if (isUiOnly(turn.role)) continue;
            chars += turn.text.length();
        }
        return (int) (chars / 4);
    }
}
