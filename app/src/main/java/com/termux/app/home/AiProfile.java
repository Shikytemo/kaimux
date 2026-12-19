package com.termux.app.home;

import org.json.JSONObject;

/**
 * Configuration profile for an AI provider/model used by Kaimux Agent and Music AI.
 * Supports OpenAI-compatible, Anthropic Messages, and Google Gemini protocols.
 */
public final class AiProfile {

    public static final String PROTO_OPENAI = "openai";
    public static final String PROTO_ANTHROPIC = "anthropic";
    public static final String PROTO_GEMINI = "gemini";

    public String id;
    public String name;
    public String assistantName;
    public String protocol;
    public String baseUrl;
    public String apiKey;
    public String model;
    /** Known model ids for this provider (preset picker), may be empty. */
    public java.util.List<String> models = new java.util.ArrayList<>();
    public String systemPersona;
    public int maxTokens;
    public double temperature;
    public boolean supportsTools;
    public boolean supportsStreaming;

    public AiProfile() {
        this.id = "default";
        this.name = "Agent";
        this.assistantName = "Agent";
        this.protocol = PROTO_OPENAI;
        this.baseUrl = AgnesAi.DEFAULT_BASE_URL;
        this.apiKey = "";
        this.model = AgnesAi.DEFAULT_MODEL;
        this.systemPersona = "";
        this.maxTokens = 4096;
        this.temperature = 0.4;
        this.supportsTools = true;
        this.supportsStreaming = true;
    }

    public AiProfile copy() {
        AiProfile p = new AiProfile();
        p.id = id;
        p.name = name;
        p.assistantName = assistantName;
        p.protocol = protocol;
        p.baseUrl = baseUrl;
        p.apiKey = apiKey;
        p.model = model;
        p.models = models == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(models);
        p.systemPersona = systemPersona;
        p.maxTokens = maxTokens;
        p.temperature = temperature;
        p.supportsTools = supportsTools;
        p.supportsStreaming = supportsStreaming;
        return p;
    }

    public boolean isConfigured() {
        if (baseUrl == null || !baseUrl.trim().startsWith("http")) return false;
        if (PROTO_OPENAI.equals(protocol) && isLocalUrl(baseUrl)) {
            return model != null && !model.trim().isEmpty();
        }
        return apiKey != null && !apiKey.trim().isEmpty()
            && model != null && !model.trim().isEmpty();
    }

    public static boolean isLocalUrl(String url) {
        if (url == null) return false;
        String low = url.toLowerCase();
        return low.contains("://localhost") || low.contains("://127.0.0.1")
            || low.contains("://192.168.") || low.contains("://10.");
    }

    /**
     * User-visible label for a provider/model name. The real API model ID
     * and base URL stay untouched in config; only the display text drops
     * the provider brand (Kaii 2026-12-19: brand provider diganti Agent).
     * e.g. legacy provider model ids display as a neutral Agent label.
     */
    public static String displayLabel(String raw) {
        if (raw == null) return "";
        String out = raw.replaceAll("(?i)agnes", "Agent");
        if (out.matches("Agent-[0-9].*")) {
            out = out.replaceFirst("Agent-", "Agent ")
                .replaceAll("(?i)-flash$", " Flash");
        }
        return out;
    }

    public String displayAssistantName() {
        return displayLabel(assistantName == null || assistantName.trim().isEmpty()
            ? (name == null || name.trim().isEmpty() ? "Kaimux AI" : name.trim())
            : assistantName.trim());
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name);
            obj.put("assistantName", assistantName);
            obj.put("protocol", protocol);
            obj.put("baseUrl", baseUrl);
            obj.put("apiKey", apiKey);
            obj.put("model", model);
            org.json.JSONArray modelArray = new org.json.JSONArray();
            if (models != null) for (String m : models) modelArray.put(m);
            obj.put("models", modelArray);
            obj.put("systemPersona", systemPersona);
            obj.put("maxTokens", maxTokens);
            obj.put("temperature", temperature);
            obj.put("supportsTools", supportsTools);
            obj.put("supportsStreaming", supportsStreaming);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static AiProfile fromJson(JSONObject obj) {
        AiProfile p = new AiProfile();
        if (obj == null) return p;
        p.id = obj.optString("id", "default");
        p.name = obj.optString("name", "Agent");
        p.assistantName = obj.optString("assistantName", p.name);
        String proto = obj.optString("protocol", PROTO_OPENAI);
        if (!PROTO_OPENAI.equals(proto) && !PROTO_ANTHROPIC.equals(proto)
                && !PROTO_GEMINI.equals(proto)) {
            proto = PROTO_OPENAI;
        }
        p.protocol = proto;
        p.baseUrl = obj.optString("baseUrl", AgnesAi.DEFAULT_BASE_URL);
        p.apiKey = obj.optString("apiKey", "");
        p.model = obj.optString("model", AgnesAi.DEFAULT_MODEL);
        org.json.JSONArray modelArray = obj.optJSONArray("models");
        if (modelArray != null) {
            for (int i = 0; i < modelArray.length(); i++) {
                String m = modelArray.optString(i);
                if (m != null && !m.trim().isEmpty()) p.models.add(m.trim());
            }
        }
        p.systemPersona = obj.optString("systemPersona", "");
        p.maxTokens = Math.max(256, Math.min(32768, obj.optInt("maxTokens", 4096)));
        p.temperature = Math.max(0.0, Math.min(2.0, obj.optDouble("temperature", 0.4)));
        p.supportsTools = obj.optBoolean("supportsTools", true);
        p.supportsStreaming = obj.optBoolean("supportsStreaming", true);
        return p;
    }
}
