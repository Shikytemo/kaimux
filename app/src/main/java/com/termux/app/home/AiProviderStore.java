package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Multi-provider AI profile manager. Migrates legacy AgnesAi preferences
 * automatically and keeps them synced with the active profile.
 */
public final class AiProviderStore {

    private static final String PREFS = "kaimux_ai_profiles";
    private static final String KEY_PROFILES = "profiles_json";
    private static final String KEY_ACTIVE = "active_profile_id";

    private AiProviderStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized List<AiProfile> list(Context context) {
        List<AiProfile> out = new ArrayList<>();
        String raw = prefs(context).getString(KEY_PROFILES, null);
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj != null) out.add(AiProfile.fromJson(obj));
                }
            } catch (Exception ignored) {
            }
        }
        // Label migration (Kaii 2026-12-19): saved provider/assistant names
        // containing the old brand display as "Agent" now. Only the label
        // fields change; apiKey, model ID, base URL and id are untouched.
        boolean relabeled = false;
        for (AiProfile p : out) {
            String name = AiProfile.displayLabel(p.name);
            String assistant = AiProfile.displayLabel(p.assistantName);
            if (!name.equals(p.name) || !assistant.equals(p.assistantName)) {
                p.name = name;
                p.assistantName = assistant;
                relabeled = true;
            }
        }
        if (relabeled) saveList(context, out);
        if (out.isEmpty()) {
            AiProfile migrated = new AiProfile();
            migrated.id = "agnes";
            migrated.name = "Agent Default";
            migrated.assistantName = "Agent";
            migrated.protocol = AiProfile.PROTO_OPENAI;
            migrated.baseUrl = AgnesAi.legacyBaseUrl(context);
            migrated.apiKey = AgnesAi.legacyApiKey(context);
            migrated.model = AgnesAi.legacyModel(context);
            out.add(migrated);
            saveList(context, out);
            setActiveId(context, migrated.id);
        }
        return out;
    }

    private static void saveList(Context context, List<AiProfile> list) {
        JSONArray arr = new JSONArray();
        for (AiProfile p : list) arr.put(p.toJson());
        prefs(context).edit().putString(KEY_PROFILES, arr.toString()).apply();
    }

    public static synchronized String activeId(Context context) {
        String id = prefs(context).getString(KEY_ACTIVE, "");
        if (id == null || id.trim().isEmpty()) return "agnes";
        return id.trim();
    }

    public static synchronized void setActiveId(Context context, String id) {
        prefs(context).edit().putString(KEY_ACTIVE, id == null ? "agnes" : id).apply();
        AiProfile active = active(context);
        AgnesAi.syncLegacyFromProfile(context, active);
    }

    public static synchronized AiProfile active(Context context) {
        List<AiProfile> all = list(context);
        String id = activeId(context);
        for (AiProfile p : all) {
            if (id.equals(p.id)) return p;
        }
        return all.get(0);
    }

    public static synchronized void saveProfile(Context context, AiProfile profile, boolean activate) {
        if (profile == null) return;
        if (profile.id == null || profile.id.trim().isEmpty()) {
            profile.id = "p-" + System.currentTimeMillis();
        }
        profile.baseUrl = cleanBaseUrl(profile.baseUrl, profile.protocol);
        profile.apiKey = profile.apiKey == null ? "" : profile.apiKey.trim();
        profile.model = profile.model == null ? "" : profile.model.trim();
        List<AiProfile> all = list(context);
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (profile.id.equals(all.get(i).id)) {
                all.set(i, profile.copy());
                replaced = true;
                break;
            }
        }
        if (!replaced) all.add(profile.copy());
        saveList(context, all);
        if (activate || profile.id.equals(activeId(context))) {
            setActiveId(context, profile.id);
        }
    }

    public static synchronized void deleteProfile(Context context, String id) {
        List<AiProfile> all = list(context);
        if (all.size() <= 1) return;
        List<AiProfile> next = new ArrayList<>();
        for (AiProfile p : all) {
            if (!p.id.equals(id)) next.add(p);
        }
        if (next.isEmpty()) return;
        saveList(context, next);
        if (id.equals(activeId(context))) {
            setActiveId(context, next.get(0).id);
        }
    }

    public static String cleanBaseUrl(String baseUrl, String protocol) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) {
            if (AiProfile.PROTO_ANTHROPIC.equals(protocol)) return "https://api.anthropic.com/v1";
            if (AiProfile.PROTO_GEMINI.equals(protocol)) return "https://generativelanguage.googleapis.com/v1beta";
            return AgnesAi.DEFAULT_BASE_URL;
        }
        return base;
    }

    /** Built-in provider templates for quick setup in UI. */
    public static List<AiProfile> presets() {
        List<AiProfile> list = new ArrayList<>();

        AiProfile agnes = new AiProfile();
        agnes.id = "preset-agnes";
        agnes.name = "Agent Flash";
        agnes.assistantName = "Agent";
        agnes.protocol = AiProfile.PROTO_OPENAI;
        agnes.baseUrl = AgnesAi.DEFAULT_BASE_URL;
        agnes.model = AgnesAi.DEFAULT_MODEL;
        list.add(agnes);

        // Bansos (Kaii 2026-12-18): OpenAI-compatible gateway from a
        // friend. No key is bundled; Kaii enters his own in the app.
        AiProfile bansos = new AiProfile();
        bansos.id = "preset-bansos";
        bansos.name = "Bansos";
        bansos.assistantName = "Bansos";
        bansos.protocol = AiProfile.PROTO_OPENAI;
        bansos.baseUrl = "https://maikaverse.cv/v1";
        bansos.model = "deepseek-v4-1-flash-1214-uncensored";
        bansos.models = new java.util.ArrayList<>(java.util.Arrays.asList(
            "deepseek-v4-1-flash-1214-uncensored",
            "brna/deepseek-4.1-flash-1m",
            "brna/deepseek-v4.1-flash",
            "brna/gpt-oss-120b",
            "brna/qwen-3.8-27b",
            "brna/subq-savant-1.4",
            "tknr/z-ai/glm-5.3-flash-free",
            "tknr/deepseek/deepseek-v4.1-flash-1214-free",
            "tknr/deepseek/deepseek-v4.1-flash-1017-free",
            "nd/qwen/qwen4-35b-a3b"));
        list.add(bansos);

        AiProfile openai = new AiProfile();
        openai.id = "preset-openai";
        openai.name = "OpenAI GPT";
        openai.assistantName = "Codex";
        openai.protocol = AiProfile.PROTO_OPENAI;
        openai.baseUrl = "https://api.openai.com/v1";
        openai.model = "gpt-4.1";
        list.add(openai);

        AiProfile claude = new AiProfile();
        claude.id = "preset-anthropic";
        claude.name = "Anthropic Claude";
        claude.assistantName = "Claude";
        claude.protocol = AiProfile.PROTO_ANTHROPIC;
        claude.baseUrl = "https://api.anthropic.com/v1";
        claude.model = "claude-sonnet-4-20250514";
        list.add(claude);

        AiProfile gemini = new AiProfile();
        gemini.id = "preset-gemini";
        gemini.name = "Google Gemini";
        gemini.assistantName = "Gemini";
        gemini.protocol = AiProfile.PROTO_GEMINI;
        gemini.baseUrl = "https://generativelanguage.googleapis.com/v1beta";
        gemini.model = "gemini-2.5-flash";
        list.add(gemini);

        AiProfile openrouter = new AiProfile();
        openrouter.id = "preset-openrouter";
        openrouter.name = "OpenRouter";
        openrouter.assistantName = "Kaimux Agent";
        openrouter.protocol = AiProfile.PROTO_OPENAI;
        openrouter.baseUrl = "https://openrouter.ai/api/v1";
        openrouter.model = "anthropic/claude-sonnet-4";
        list.add(openrouter);

        AiProfile deepseek = new AiProfile();
        deepseek.id = "preset-deepseek";
        deepseek.name = "DeepSeek";
        deepseek.assistantName = "DeepSeek";
        deepseek.protocol = AiProfile.PROTO_OPENAI;
        deepseek.baseUrl = "https://api.deepseek.com/v1";
        deepseek.model = "deepseek-chat";
        list.add(deepseek);

        AiProfile groq = new AiProfile();
        groq.id = "preset-groq";
        groq.name = "Groq";
        groq.assistantName = "Groq";
        groq.protocol = AiProfile.PROTO_OPENAI;
        groq.baseUrl = "https://api.groq.com/openai/v1";
        groq.model = "llama-3.3-70b-versatile";
        list.add(groq);

        AiProfile ollama = new AiProfile();
        ollama.id = "preset-ollama";
        ollama.name = "Ollama Lokal";
        ollama.assistantName = "Local Agent";
        ollama.protocol = AiProfile.PROTO_OPENAI;
        ollama.baseUrl = "http://127.0.0.1:11434/v1";
        ollama.model = "qwen2.5-coder:7b";
        ollama.supportsTools = false;
        list.add(ollama);

        return list;
    }
}
