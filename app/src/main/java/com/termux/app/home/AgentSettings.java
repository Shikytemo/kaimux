package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;

import com.termux.shared.termux.TermuxConstants;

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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * User-facing agent settings: the assistant name is generic and follows
 * the user's Setup profile ("<user name> Agent") or a custom override.
 * Provider/model names are configured separately in AiProviderStore.
 */
public final class AgentSettings {

    private static final String PREFS = "kaimux_agent_settings";
    private static final String KEY_NAME = "agent_name";
    private static final String KEY_CONTEXT_LIMIT = "context_limit";
    private static final String KEY_AUTO_COMPACT = "auto_compact";
    private static final String KEY_MEMORY = "memory_enabled";
    private static final String KEY_APPROVAL = "approval_mode";
    private static final String KEY_DISABLED_SKILLS = "disabled_skills";

    public static final String APPROVAL_ASK = "ask";     // Tanya Dulu (edit + tool berisiko)
    public static final String APPROVAL_EDIT = "edit";   // Terima Edit (edit file otomatis)
    public static final String APPROVAL_SAFE = "safe";   // Aman Saja (semua non-readonly)
    public static final String APPROVAL_YOLO = "yolo";   // YOLO (tanpa tanya, tolak tetap)
    /** Legacy value from older builds, mapped to YOLO. */
    public static final String APPROVAL_AUTO = "auto";

    public static final int DEFAULT_CONTEXT_LIMIT = 9000;
    public static final int[] CONTEXT_CHOICES = {4000, 9000, 16000, 32000, 64000};

    private AgentSettings() {}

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

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Effective agent name shown everywhere in the UI. */
    public static String agentName(Context context) {
        String manual = prefs(context).getString(KEY_NAME, "");
        if (manual != null && !manual.trim().isEmpty()) return manual.trim();
        String user = MusicProviders.profileName(context);
        if (user == null || user.trim().isEmpty()) return "Kaimux Agent";
        return user.trim() + " Agent";
    }

    public static boolean hasManualName(Context context) {
        String manual = prefs(context).getString(KEY_NAME, "");
        return manual != null && !manual.trim().isEmpty();
    }

    /** Empty name clears the override back to "<user> Agent". */
    public static void setAgentName(Context context, String name) {
        if (name == null || name.trim().isEmpty()) {
            prefs(context).edit().remove(KEY_NAME).apply();
        } else {
            prefs(context).edit().putString(KEY_NAME, name.trim()).apply();
        }
    }

    public static int contextLimit(Context context) {
        int v = prefs(context).getInt(KEY_CONTEXT_LIMIT, DEFAULT_CONTEXT_LIMIT);
        return v >= 1000 ? v : DEFAULT_CONTEXT_LIMIT;
    }

    /**
     * Known context window of the active model, 0 when unknown.
     * The header percentage must follow the model Kaii actually picked
     * (e.g. a deepseek-* profile), not the compaction budget below;
     * unknown models show used tokens only, never a fake percent.
     */
    public static int modelContextLimit(String model) {
        if (model == null) return 0;
        String m = model.toLowerCase(java.util.Locale.US);
        // Bansos free models: exact context windows from the public
        // https://maikaverse.cv/v1/models list (checked 2026-12-18).
        if (m.equals("brna/deepseek-4.1-flash-1m")) return 1048576;
        if (m.equals("brna/deepseek-v4.1-flash")) return 1048576;
        if (m.equals("brna/gpt-oss-120b")) return 128000;
        if (m.equals("brna/qwen-3.8-27b")) return 128000;
        if (m.equals("brna/subq-savant-1.4")) return 4000000;
        if (m.equals("tknr/z-ai/glm-5.3-flash-free")) return 1000000;
        if (m.equals("tknr/deepseek/deepseek-v4.1-flash-1214-free")) return 1000000;
        if (m.equals("tknr/deepseek/deepseek-v4.1-flash-1017-free")) return 1000000;
        if (m.equals("nd/qwen/qwen4-35b-a3b")) return 1048576;
        if (m.endsWith("-1m")) return 1000000;
        if (m.contains("deepseek")) return 128000;
        if (m.contains("claude")) return 200000;
        if (m.contains("gemini")) return 1048576;
        if (m.contains("gpt-5")) return 400000;
        if (m.contains("gpt-4") || m.contains("gpt-4o")) return 128000;
        if (m.contains("o1") || m.contains("o3") || m.contains("o4")) return 200000;
        if (m.contains("llama")) return 128000;
        if (m.contains("qwen")) return 131072;
        if (m.contains("kimi") || m.contains("moonshot")) return 131072;
        if (m.contains("glm")) return 128000;
        if (m.contains("mistral") || m.contains("mixtral")) return 128000;
        if (m.contains("grok")) return 131072;
        if (m.contains("command")) return 128000;
        return 0;
    }

    public static void setContextLimit(Context context, int limit) {
        prefs(context).edit().putInt(KEY_CONTEXT_LIMIT, limit).apply();
    }

    public static boolean autoCompact(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_COMPACT, true);
    }

    public static void setAutoCompact(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_AUTO_COMPACT, on).apply();
    }

    public static boolean memoryEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MEMORY, true);
    }

    public static void setMemoryEnabled(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_MEMORY, on).apply();
    }

    public static String approvalMode(Context context) {
        String v = prefs(context).getString(KEY_APPROVAL, APPROVAL_ASK);
        if (APPROVAL_AUTO.equals(v) || APPROVAL_YOLO.equals(v)) return APPROVAL_YOLO;
        if (APPROVAL_EDIT.equals(v) || APPROVAL_SAFE.equals(v)) return v;
        return APPROVAL_ASK;
    }

    public static void setApprovalMode(Context context, String mode) {
        if (APPROVAL_AUTO.equals(mode)) mode = APPROVAL_YOLO;
        if (!APPROVAL_EDIT.equals(mode) && !APPROVAL_SAFE.equals(mode)
                && !APPROVAL_YOLO.equals(mode)) {
            mode = APPROVAL_ASK;
        }
        prefs(context).edit().putString(KEY_APPROVAL, mode).apply();
    }

    public static String approvalModeLabel(String mode) {
        if (APPROVAL_EDIT.equals(mode)) return "Terima Edit";
        if (APPROVAL_SAFE.equals(mode)) return "Aman Saja";
        if (APPROVAL_YOLO.equals(mode) || APPROVAL_AUTO.equals(mode)) return "YOLO";
        return "Tanya Dulu";
    }

    public static String approvalModeDescription(String mode) {
        if (APPROVAL_EDIT.equals(mode)) {
            return "Edit/tulis file otomatis; perintah berisiko tetap minta izin";
        }
        if (APPROVAL_SAFE.equals(mode)) return "Minta izin untuk semua tool selain baca";
        if (APPROVAL_YOLO.equals(mode) || APPROVAL_AUTO.equals(mode)) {
            return "Jalan tanpa tanya; aturan tolak tetap berlaku";
        }
        return "Tanya dulu sebelum edit file atau perintah berisiko";
    }

    // ---- Skills on/off -----------------------------------------------------

    public static Set<String> disabledSkills(Context context) {
        Set<String> stored = prefs(context).getStringSet(KEY_DISABLED_SKILLS, null);
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    public static boolean isSkillEnabled(Context context, String name) {
        return !disabledSkills(context).contains(name);
    }

    public static void setSkillEnabled(Context context, String name, boolean on) {
        Set<String> set = disabledSkills(context);
        if (on) set.remove(name); else set.add(name);
        prefs(context).edit().putStringSet(KEY_DISABLED_SKILLS, set).apply();
    }

    /** Skill directory names under ~/.kaimux-agent/skills, sorted. */
    public static List<String> skillNames() {
        List<String> out = new ArrayList<>();
        File dir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent/skills");
        File[] dirs = dir.listFiles(File::isDirectory);
        if (dirs != null) {
            java.util.Arrays.sort(dirs, (a, b) -> a.getName().compareTo(b.getName()));
            for (File d : dirs) out.add(d.getName());
        }
        return out;
    }

    // ---- MCP servers on/off (real ~/.kaimux-agent/mcp.json) ----------------

    public static File mcpConfigFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent/mcp.json");
    }

    public static final class McpServer {
        public final String name;
        public final String transport; // "stdio · npx" or "HTTP · host"
        public final boolean enabled;
        McpServer(String name, String transport, boolean enabled) {
            this.name = name;
            this.transport = transport;
            this.enabled = enabled;
        }
    }

    private static JSONObject readMcpRoot() {
        try {
            File file = mcpConfigFile();
            if (!file.isFile()) return null;
            return new JSONObject(readText(file));
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject mcpServersObject(JSONObject root) {
        if (root == null) return null;
        JSONObject servers = root.optJSONObject("servers");
        return servers != null ? servers : root;
    }

    public static List<McpServer> mcpServers() {
        List<McpServer> out = new ArrayList<>();
        JSONObject servers = mcpServersObject(readMcpRoot());
        if (servers == null) return out;
        Iterator<String> keys = servers.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            JSONObject server = servers.optJSONObject(name);
            if (server == null) continue;
            String transport;
            if (server.has("url")) {
                String url = server.optString("url", "");
                String host = url.replaceFirst("^https?://", "").split("/")[0];
                transport = "HTTP · " + host;
            } else {
                transport = "stdio · " + server.optString("command", "?");
            }
            out.add(new McpServer(name, transport, !server.optBoolean("disabled", false)));
        }
        out.sort((a, b) -> a.name.compareTo(b.name));
        return out;
    }

    public static int mcpEnabledCount() {
        int n = 0;
        for (McpServer s : mcpServers()) if (s.enabled) n++;
        return n;
    }

    /** Writes "disabled" into the real mcp.json, preserving everything else. */
    public static boolean setMcpEnabled(String name, boolean on) {
        try {
            JSONObject root = readMcpRoot();
            JSONObject servers = mcpServersObject(root);
            if (root == null || servers == null) return false;
            JSONObject server = servers.optJSONObject(name);
            if (server == null) return false;
            if (on) server.remove("disabled");
            else server.put("disabled", true);
            File file = mcpConfigFile();
            writeText(file, root.toString(2));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Real instruction file the agent loads, or null when none exists yet. */
    public static File instructionsFile() {
        for (String name : new String[]{"AGENTS.md", "CLAUDE.md", "GEMINI.md"}) {
            File file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, name);
            if (file.isFile()) return file;
        }
        return null;
    }
}
