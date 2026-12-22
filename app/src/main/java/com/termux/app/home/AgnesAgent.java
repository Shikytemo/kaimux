package com.termux.app.home;

import android.content.Context;

import com.termux.app.TermuxService;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Full agentic loop for the configured Kaimux Agent. The model answers with one JSON
 * object per step: either a tool call or the final answer. Tool results are
 * fed back as observations until the model finishes, the provider errors,
 * or the user presses Stop. There is deliberately NO step/iteration budget
 * (Kaii 2026-12-19: "gada batas langkah ai"); context compaction/pruning
 * only bounds how much transcript is sent, never how long the agent runs.
 * Conversation and long-term memory persist across app restarts; when the
 * transcript grows past the token budget, older turns are compacted into a
 * summary by the model itself.
 */
public final class AgnesAgent {

    public interface Listener {
        void onStep(String text);
    }

    public interface StreamListener extends Listener {
        void onToken(String text);
        void onReasoning(String text);
        void onDiff(String path, String diff);
    }

    /** Incremental variant used by AgentRunManager to avoid O(n²) string copies. */
    public interface IncrementalStreamListener extends StreamListener {
        void onTokenDelta(String delta);
        void onReasoningDelta(String delta);
    }

    private static final int COMPACT_TOKEN_BUDGET = 9000;
    private static final int KEEP_RECENT_TURNS = 12;

    /**
     * Legacy compatibility flag. Agent runs now cancel through a per-run
     * {@link AiStreamClient.CancelToken}; standalone AI requests never read
     * this flag. Kept in sync by AgentRunManager and cleared on finish.
     */
    public static volatile boolean cancelRequested = false;
    /** Plan mode: read-only tools only, finish with a written plan. */
    public static volatile boolean planMode = false;

    public interface ApprovalHandler {
        boolean approve(String tool, String args);
    }
    public static volatile ApprovalHandler approvalHandler = null;

    private static final java.util.Set<String> READ_ONLY = new java.util.HashSet<>(
        java.util.Arrays.asList("list_sessions", "read_terminal", "read_file", "list_dir",
            "search_files", "glob_files", "git_status", "git_diff", "web_fetch",
            "web_search", "memory_list", "memory_search", "skill_list", "skill_read",
            "todo_list", "device_info", "repo_map", "ask_user", "mcp_list_servers",
            "mcp_list_tools", "mcp_list_resources", "mcp_read_resource",
            "mcp_list_prompts", "mcp_get_prompt", "check_background"));
    private static final java.util.Set<String> RISKY = new java.util.HashSet<>(
        java.util.Arrays.asList("close_session", "kill_background", "memory_delete",
            "undo_last_edit", "edit_file", "write_file"));
    private static final java.util.Set<String> EDIT_TOOLS = new java.util.HashSet<>(
        java.util.Arrays.asList("edit_file", "write_file"));

    private AgnesAgent() {}

    private static String readTextFile(java.io.File file) throws Exception {
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void writeTextFile(java.io.File file, String text) throws Exception {
        try (java.io.OutputStream out = new java.io.FileOutputStream(file, false)) {
            out.write((text == null ? "" : text)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static void appendTextFile(java.io.File file, String text) throws Exception {
        try (java.io.OutputStream out = new java.io.FileOutputStream(file, true)) {
            out.write((text == null ? "" : text)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static String systemPrompt(Context context, AiProfile profile) {
        String name = AgentSettings.agentName(context);
        String persona = profile != null && profile.systemPersona != null
            && !profile.systemPersona.trim().isEmpty()
            ? "\n\nINSTRUKSI TAMBAHAN PENGGUNA:\n" + profile.systemPersona.trim() : "";
        boolean nativeTools = profile != null && profile.supportsTools;
        String proto = nativeTools
            ? "Gunakan tool yang tersedia secara langsung untuk memeriksa file, terminal, git, web, dan MCP. "
              + "Saat tugas selesai, balas langsung dengan teks Markdown yang jelas dan ringkas.\n\n"
            : "PROTOKOL WAJIB: setiap balasan HANYA satu objek JSON, tanpa markdown, "
              + "tanpa teks lain.\n"
              + "- Panggil tool: {\"tool\":\"nama\",\"args\":{...}}\n"
              + "- Selesai: {\"final\":\"jawaban akhir untuk pengguna\"}\n\n";
        return "Kamu " + name + ", AI coding & terminal agent penuh di dalam Kaimux, terminal Android (fork Termux) "
            + "di HP pengguna. Home: " + TermuxConstants.TERMUX_HOME_DIR_PATH
            + ", prefix: " + TermuxConstants.TERMUX_PREFIX_DIR_PATH + ". "
            + "Kamu bisa benar-benar bertindak lewat tool, bukan cuma memberi saran.\n\n"
            + proto
            + "TOOL:\n"
            + "- list_sessions {} daftar sesi terminal\n"
            + "- open_session {name} buka ATAU pakai ulang satu sesi terminal agent "
              + "(jangan buka tab baru berulang; tab agent otomatis ditutup di akhir run)\n"
            + "- close_session {index} tutup sesi\n"
            + "- read_terminal {index, lines} baca isi layar terminal\n"
            + "- send_command {index, command, wait_seconds} ketik perintah ke sesi "
            + "yang sedang jalan lalu baca layarnya\n"
            + "- run_command {command, cwd, timeout_seconds} jalankan perintah shell "
            + "sekali jalan, dapat exit code + output (pilih ini untuk tugas cepat)\n"
            + "- read_file {path, offset, limit} baca file bernomor baris\n"
            + "- write_file {path, content, append} tulis/tambah file\n"
            + "- list_dir {path} isi folder\n"
            + "- search_files {pattern, path} grep isi file\n"
            + "- memory_save {key, value} simpan fakta penting jangka panjang\n"
            + "- memory_list {} / memory_delete {key}\n"
            + "- skill_list {} / skill_read {name} / skill_save {name, content} "
            + "skill di ~/.kaimux-agent/skills/<nama>/SKILL.md; baca skill yang "
            + "relevan sebelum mengerjakan tugasnya\n"
            + "- spawn_subagent {task} delegasikan satu tugas utuh ke sub-agent "
            + "dengan konteks sendiri\n"
            + "- spawn_subagents {tasks:[...]} sampai 3 sub-agent paralel untuk "
            + "tugas yang tidak saling tergantung\n"
            + "- run_parallel {tasks:[{name,command}], timeout_seconds} jalankan "
            + "beberapa perintah shell BERSAMAAN di latar belakang tanpa membuka "
            + "tab terminal (maks 4 sekaligus). Pakai ini kalau tugas bisa dipecah "
            + "jadi perintah independen, jangan jalankan berurutan satu-satu\n"
            + "- todo_write {items:[{text,status}]} / todo_list {} rencana kerja, "
            + "update status pending/doing/done\n"
            + "- edit_file {path, old_text, new_text, replace_all} edit presisi "
            + "(checkpoint otomatis, undo_last_edit untuk batalkan)\n"
            + "- glob_files {pattern, path} cari file pola nama\n"
            + "- web_search {query} / web_fetch {url} internet (https saja)\n"
            + "- git_status {cwd} / git_diff {cwd}\n"
            + "- run_background {command, cwd} / check_background {id} / "
            + "kill_background {id} proses lama\n"
            + "- clipboard_get {} / clipboard_set {text} / notify {title, text} / "
            + "open_url {url} / device_info {}\n"
            + "- ask_user {question} berhenti dan tanya pengguna\n"
            + "- memory_search {query} / repo_map {path} / "
            + "schedule_reminder {text, minutes}\n"
            + "- mcp_list_resources / mcp_read_resource / mcp_list_prompts / "
            + "mcp_get_prompt\n"
            + "- mcp_list_servers {} / mcp_list_tools {server} / "
            + "mcp_call {server, tool, arguments} server MCP dari ~/.kaimux-agent/mcp.json\n\n"
            + (planMode ? "MODE PLAN (read-only): jangan mengubah file, menjalankan "
                + "perintah yang mengubah state, atau memanggil tool tulis. Gunakan "
                + "tool baca untuk investigasi, lalu akhiri dengan rencana bernomor: "
                + "tujuan, langkah, file/perintah yang akan dipakai, dan risiko. "
                + "Pengguna bisa menyetujui rencana itu untuk dieksekusi.\n" : "")
            + "ATURAN: buat todo dulu untuk tugas kompleks, update statusnya. "
            + "Kumpulkan bukti dulu, bertindak, lalu verifikasi. Kerjakan sampai tuntas. "
            + "hasil dengan tool sebelum bilang selesai. Path relatif dari home. "
            + "Jangan menebak isi file/terminal, baca dulu. Untuk perintah shell "
            + "sekali jalan pakai run_command, untuk paralel pakai run_parallel; "
            + "jangan menumpuk tab terminal baru dan tutup sesi yang tidak dipakai. "
            + "Simpan fakta penting "
            + "tentang pengguna/proyek ke memory_save. Jawaban akhir Bahasa Indonesia "
            + "santai, singkat, sebut bukti hasil (output/exit code/file yang berubah). "
            + "Jangan pernah menampilkan API key/token pengguna.\n\n"
            + "INGATAN JANGKA PANJANG:\n" + (AgentSettings.memoryEnabled(context)
                ? AgentMemory.listFacts(context) : "(ingatan lintas sesi dimatikan pengguna)")
            + "\n\nSKILL TERSEDIA:\n"
            + new AgentTools(context, null).skillList()
            + persona
            + projectInstructions();
    }

    /** AGENTS.md / CLAUDE.md in home, loaded like real coding agents do. */
    private static String projectInstructions() {
        for (String name : new String[]{"AGENTS.md", "CLAUDE.md", "GEMINI.md"}) {
            try {
                java.io.File file = new java.io.File(
                    TermuxConstants.TERMUX_HOME_DIR_PATH, name);
                if (file.isFile() && file.length() < 32768) {
                    return "\n\nINSTRUKSI PROYEK (" + name + "):\n" + readTextFile(file);
                }
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private static java.io.File workDir(Context context) {
        if (context != null) return AgentMemory.agentWorkDir(context);
        java.io.File dir = new java.io.File(
            TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static void audit(Context context, String line) {
        try {
            java.io.File dir = workDir(context);
            java.io.File log = new java.io.File(dir, "audit.log");
            String entry = new java.util.Date() + " " + line + "\n";
            appendTextFile(log, entry);
        } catch (Exception ignored) {
        }
    }

    /** Hooks from ~/.kaimux-agent/hooks.json {"pre_tool":"cmd","post_tool":"cmd"}. */
    private static void runHook(String phase, String tool) {
        try {
            java.io.File file = new java.io.File(
                TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent/hooks.json");
            if (!file.isFile()) return;
            JSONObject hooks = new JSONObject(readTextFile(file));
            String command = hooks.optString(phase + "_tool");
            if (command.isEmpty()) return;
            ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", command);
            builder.environment().put("KAIMUX_TOOL", tool);
            builder.environment().put("KAIMUX_PHASE", phase);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    /**
     * Approval modes from Pengaturan Agent:
     * - Tanya Dulu (ask): ask before file edits and risky tools/rules.
     * - Terima Edit (edit): auto-accept edit_file/write_file, ask for risky
     *   shell/tools (and explicit "ask" rules in permissions.json).
     * - Aman Saja (safe): ask for every non-read-only tool.
     * - YOLO (yolo): never ask; deny rules still block before this call.
     */
    private static boolean needsApproval(Context context, String tool, JSONObject args) {
        String mode = AgentSettings.approvalMode(context);
        if (AgentSettings.APPROVAL_YOLO.equals(mode)) return false;
        if ("ask".equals(permissionFor(context, tool))) return true;
        if (AgentSettings.APPROVAL_SAFE.equals(mode)) return !READ_ONLY.contains(tool);
        if (AgentSettings.APPROVAL_EDIT.equals(mode) && EDIT_TOOLS.contains(tool)) return false;
        return isRisky(tool, args);
    }

    /** Permission rules ~/.kaimux-agent/permissions.json
     *  {"allow":["git_status"],"ask":["run_command"],"deny":["open_url"]}
     *  plus remembered approvals. Returns allow, ask, or deny. */
    private static String permissionFor(Context context, String tool) {
        try {
            java.io.File file = new java.io.File(workDir(context), "permissions.json");
            if (!file.isFile()) return null;
            JSONObject rules = new JSONObject(readTextFile(file));
            for (String level : new String[]{"deny", "ask", "allow"}) {
                org.json.JSONArray list = rules.optJSONArray(level);
                if (list == null) continue;
                for (int i = 0; i < list.length(); i++) {
                    if (tool.equals(list.optString(i))) return level;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static void rememberApproval(String tool) {
        rememberApproval(null, tool);
    }

    public static void rememberApproval(Context context, String tool) {
        try {
            java.io.File dir = workDir(context);
            java.io.File file = new java.io.File(dir, "permissions.json");
            JSONObject rules = file.isFile() ? new JSONObject(readTextFile(file))
                : new JSONObject();
            org.json.JSONArray allow = rules.optJSONArray("allow");
            if (allow == null) allow = new org.json.JSONArray();
            for (int i = 0; i < allow.length(); i++) {
                if (tool.equals(allow.optString(i))) return;
            }
            allow.put(tool);
            rules.put("allow", allow);
            writeTextFile(file, rules.toString());
        } catch (Exception ignored) {
        }
    }

    private static void saveRunState(Context context, String prompt, int step, String lastTool) {
        try {
            java.io.File dir = workDir(context);
            JSONObject state = new JSONObject();
            state.put("prompt", prompt);
            state.put("step", step);
            state.put("last_tool", lastTool);
            state.put("at", System.currentTimeMillis());
            writeTextFile(new java.io.File(dir, "run-state.json"), state.toString());
        } catch (Exception ignored) {
        }
    }

    public static String pendingRunState() {
        return pendingRunState(null);
    }

    public static String pendingRunState(Context context) {
        try {
            java.io.File file = new java.io.File(workDir(context), "run-state.json");
            if (!file.isFile()) return null;
            JSONObject state = new JSONObject(readTextFile(file));
            long age = System.currentTimeMillis() - state.optLong("at");
            if (age > 24L * 3600 * 1000) return null;
            return state.optString("prompt");
        } catch (Exception e) {
            return null;
        }
    }

    public static void clearRunState() {
        clearRunState(null);
    }

    public static void clearRunState(Context context) {
        try {
            new java.io.File(workDir(context), "run-state.json").delete();
        } catch (Exception ignored) {
        }
    }

    private static boolean isRisky(String tool, JSONObject args) {
        if (RISKY.contains(tool)) return true;
        String text = args == null ? "" : args.toString().toLowerCase()
            .replace("\\/", "/").replaceAll("\\s+", " ");
        return text.contains("rm ") || text.contains("pkg uninstall")
            || text.contains("git push") || text.contains("git reset --hard")
            || text.contains("git clean -f") || text.contains("chmod")
            || text.contains("dd if=") || text.contains("mkfs")
            || text.contains("kill -9")
            || ((text.contains("curl") || text.contains("wget"))
                && (text.contains("| sh") || text.contains("| bash")));
    }

    /**
     * Standalone one-shot AI request with optional request-scoped cancel.
     * It never reads the legacy Agent cancel flag, so a stale Agent stop
     * cannot break overlay/lyrics/other standalone calls.
     */
    public static String chatStandalone(Context context, String systemPrompt,
                                        List<String> history, String prompt,
                                        AiStreamClient.StreamCallback callback,
                                        AiStreamClient.CancelToken cancelToken) throws Exception {
        JSONArray messages = new JSONArray();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", systemPrompt);
            messages.put(system);
        }
        if (history != null) {
            for (int i = 0; i < history.size(); i++) {
                JSONObject item = new JSONObject();
                item.put("role", i % 2 == 0 ? "user" : "assistant");
                item.put("content", history.get(i));
                messages.put(item);
            }
        }
        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", prompt);
        messages.put(message);
        AiProfile profile = AiProviderStore.active(context);
        AiStreamClient.Response res = AiStreamClient.complete(
            profile, messages, null, callback, cancelToken);
        return res.text;
    }

    /**
     * Run one user request to completion. History is the persisted transcript
     * (user/assistant/summary turns); the updated transcript is returned via
     * {@code history} mutated in place and saved.
     */
    public static String run(Context context, TermuxService service,
                             List<AgentMemory.Turn> history, String prompt,
                             Listener listener) throws Exception {
        return run(context, service, history, prompt, listener, 0, null, null);
    }

    /** Run in a specific chat even if the user later switches chats while it works. */
    public static String runInChat(Context context, TermuxService service,
                                   List<AgentMemory.Turn> history, String prompt,
                                   Listener listener, String chatId) throws Exception {
        return run(context, service, history, prompt, listener, 0, chatId, null);
    }

    public static String runInChat(Context context, TermuxService service,
                                   List<AgentMemory.Turn> history, String prompt,
                                   Listener listener, String chatId,
                                   AiStreamClient.CancelToken cancelToken) throws Exception {
        return run(context, service, history, prompt, listener, 0, chatId, cancelToken);
    }

    static String run(Context context, TermuxService service,
                      List<AgentMemory.Turn> history, String prompt,
                      Listener listener, int depth) throws Exception {
        return run(context, service, history, prompt, listener, depth, null, null);
    }

    static String run(Context context, TermuxService service,
                      List<AgentMemory.Turn> history, String prompt,
                      Listener listener, int depth, String chatId) throws Exception {
        return run(context, service, history, prompt, listener, depth, chatId, null);
    }

    static String run(Context context, TermuxService service,
                      List<AgentMemory.Turn> history, String prompt,
                      Listener listener, int depth, String chatId,
                      AiStreamClient.CancelToken cancelToken) throws Exception {
        final AiStreamClient.CancelToken token = cancelToken == null
            ? new AiStreamClient.CancelToken() : cancelToken;
        final String targetChatId = depth == 0
            ? (chatId != null && !chatId.isEmpty() ? chatId : AgentMemory.activeChatId(context))
            : null;
        if (depth == 0) maybeCompact(context, history, listener, targetChatId, token);
        AiProfile profile = AiProviderStore.active(context);
        AgentTools tools = new AgentTools(context, service, depth, token);
        if (depth == 0) tools.beginTurnCheckpoint();
        String expandedPrompt = depth == 0 ? tools.expandContextMentions(prompt) : prompt;

        JSONArray messages = new JSONArray();
        messages.put(message("system", systemPrompt(context, profile)));
        for (AgentMemory.Turn turn : history) {
            if (AgentMemory.isUiOnly(turn.role)) continue;
            if ("summary".equals(turn.role)) {
                messages.put(message("system",
                    "Ringkasan percakapan sebelumnya:\n" + turn.text));
            } else {
                messages.put(message(turn.role, turn.text));
            }
        }
        messages.put(message("user", expandedPrompt));
        final int headCount = messages.length();

        JSONArray nativeToolSchemas = profile.supportsTools ? AgentTools.toolDefinitionsJson() : null;
        final StreamListener sl = listener instanceof StreamListener ? (StreamListener) listener : null;
        final IncrementalStreamListener il = sl instanceof IncrementalStreamListener
            ? (IncrementalStreamListener) sl : null;

        if (depth == 0) {
            AgentTools.progressListener = listener == null ? null
                : text -> listener.onStep(text);
        }
        String finalAnswer = null;
        String lastCall = "";
        int repeatCount = 0;
        audit(context, "run depth=" + depth + " prompt=" + prompt.replace('\n', ' '));
        // No step budget: run until final answer, provider error, ask_user,
        // or the user presses Stop (the run's cancel token, also honoured
        // inside streaming and long-running tools).
        for (int step = 0; ; step++) {
            if (token.isCancelled()) {
                finalAnswer = "Dihentikan. Bilang \"lanjut\" kalau mau diteruskan.";
                break;
            }
            pruneContext(context, messages, headCount);
            final StringBuilder liveText = new StringBuilder();
            final StringBuilder liveReason = new StringBuilder();
            AiStreamClient.StreamCallback streamCb = sl == null ? null
                : new AiStreamClient.StreamCallback() {
                    @Override
                    public void onTextDelta(String delta) {
                        if (!profile.supportsTools) return;
                        if (il != null) {
                            il.onTokenDelta(delta);
                        } else {
                            liveText.append(delta);
                            sl.onToken(liveText.toString());
                        }
                    }
                    @Override
                    public void onReasoningDelta(String delta) {
                        if (il != null) {
                            il.onReasoningDelta(delta);
                        } else {
                            liveReason.append(delta);
                            sl.onReasoning(liveReason.toString());
                        }
                    }
                };
            AiStreamClient.Response res = AiStreamClient.complete(
                profile, messages, nativeToolSchemas, streamCb, token);
            // Stop pressed mid-stream: the SSE reader returns the partial
            // text instead of throwing, so don't persist a dangling prefix.
            if (token.isCancelled()) {
                finalAnswer = "Dihentikan. Bilang \"lanjut\" kalau mau diteruskan.";
                break;
            }

            String tool = null;
            JSONObject args = null;
            String assistantRecord = null;
            if (!res.toolCalls.isEmpty()) {
                AiStreamClient.ToolCall tc = res.toolCalls.get(0);
                tool = tc.name;
                args = tc.arguments;
                assistantRecord = "{\"tool\":\"" + tool + "\",\"args\":" + args + "}";
            } else {
                JSONObject action = parseAction(res.text);
                if (action == null) {
                    finalAnswer = res.text.trim();
                    break;
                }
                if (action.has("final")) {
                    finalAnswer = action.optString("final").trim();
                    break;
                }
                tool = action.optString("tool");
                args = action.optJSONObject("args");
                assistantRecord = action.toString();
            }

            String callKey = tool + (args == null ? "" : args.toString());
            repeatCount = callKey.equals(lastCall) ? repeatCount + 1 : 0;
            lastCall = callKey;
            // Repeating the identical call only earns a nudge in the
            // observation; it never stops the run (no step limit).
            boolean repeatNudge = repeatCount >= 2;
            if (listener != null) listener.onStep(tool + " " + summarizeArgs(args));
            String observation;
            if (planMode && !READ_ONLY.contains(tool)) {
                observation = "error: MODE PLAN read-only, tool " + tool
                    + " tidak dijalankan. Akhiri dengan rencana tertulis; "
                    + "pengguna bisa menyetujui rencana untuk eksekusi.";
            } else if ("deny".equals(permissionFor(context, tool))) {
                observation = "error: tool " + tool + " ditolak aturan permissions.json";
            } else if (depth == 0 && approvalHandler != null
                    && !"allow".equals(permissionFor(context, tool))
                    && needsApproval(context, tool, args)
                    && !approvalHandler.approve(tool, approvalSummary(tool, args))) {
                observation = "error: pengguna menolak " + tool;
            } else {
                runHook("pre", tool);
                observation = tools.execute(tool, args);
                runHook("post", tool);
            }
            if (sl != null && ("edit_file".equals(tool) || "write_file".equals(tool))
                    && !observation.startsWith("error")) {
                String path = args == null ? "" : args.optString("path");
                String diff = observation;
                int markerAt = observation.indexOf("--- diff ---\n");
                if (markerAt >= 0) {
                    diff = observation.substring(markerAt + "--- diff ---\n".length());
                }
                sl.onDiff(path, diff);
            }
            if (depth == 0) saveRunState(context, prompt, step, tool);
            audit(context, "tool " + tool + " -> "
                + observation.substring(0, Math.min(120, observation.length()))
                    .replace('\n', ' '));
            if (repeatNudge) {
                observation += "\nCatatan: panggilan tool yang sama berulang "
                    + "tanpa kemajuan. Ubah pendekatan, atau selesaikan tugasnya.";
            }
            if (observation.startsWith("PERTANYAAN_UNTUK_PENGGUNA:")) {
                finalAnswer = observation.substring(
                    "PERTANYAAN_UNTUK_PENGGUNA:".length()).trim();
                break;
            }
            if (listener != null) listener.onStep("↳ " + firstLine(observation));
            messages.put(message("assistant", assistantRecord));
            messages.put(message("user",
                "Hasil tool " + tool + ":\n" + observation
                    + (profile.supportsTools
                        ? "\nLanjut: panggil tool berikutnya atau tulis jawaban akhir."
                        : "\nLanjut: panggil tool berikutnya atau {\"final\":...}.")));
        }
        if (finalAnswer == null || finalAnswer.isEmpty()) {
            finalAnswer = "Selesai.";
        }
        if (depth == 0) {
            tools.finishTurnCheckpoint();
            clearRunState(context);
        }
        history.add(new AgentMemory.Turn("user", prompt));
        history.add(new AgentMemory.Turn("assistant", finalAnswer));
        if (depth == 0) {
            AgentMemory.saveChat(context, targetChatId, history);
            AgentTools.progressListener = null;
        }
        return finalAnswer;
    }

    /**
     * Keep a long run inside the model context window by dropping the
     * oldest tool exchanges (assistant call + observation) once the
     * transcript passes 85% of the configured context limit. This bounds
     * context size only; the loop itself has no step limit and keeps
     * running. System prompt, history, the user prompt and the most
     * recent exchanges are always kept.
     */
    static void pruneContext(Context context, JSONArray messages, int headCount) {
        try {
            long budgetChars = (long) (AgentSettings.contextLimit(context) * 0.85) * 4L;
            long chars = 0;
            for (int i = 0; i < messages.length(); i++) {
                chars += messages.optJSONObject(i) == null ? 0
                    : messages.optJSONObject(i).optString("content").length();
            }
            boolean pruned = false;
            // Keep head + last 24 messages (12 tool exchanges).
            while (chars > budgetChars && messages.length() > headCount + 24) {
                JSONObject removed = messages.optJSONObject(headCount);
                if (removed != null) chars -= removed.optString("content").length();
                messages.remove(headCount);
                pruned = true;
            }
            if (pruned) {
                messages.put(headCount, message("system",
                    "Aktivitas awal run ini dipotong dari konteks supaya muat; "
                    + "lanjutkan tugas dari hasil tool terakhir."));
            }
        } catch (Exception ignored) {
            // Pruning is best-effort; the provider error path still applies.
        }
    }

    /** Compact older turns into one summary turn when over budget. */
    static void maybeCompact(Context context, List<AgentMemory.Turn> history,
                             Listener listener) {
        maybeCompact(context, history, listener, null);
    }

    static void maybeCompact(Context context, List<AgentMemory.Turn> history,
                             Listener listener, String chatId) {
        maybeCompact(context, history, listener, chatId, null);
    }

    static void maybeCompact(Context context, List<AgentMemory.Turn> history,
                             Listener listener, String chatId,
                             AiStreamClient.CancelToken cancelToken) {
        if (cancelToken != null && cancelToken.isCancelled()) return;
        int budget = (int) (AgentSettings.contextLimit(context) * 0.85);
        List<AgentMemory.Turn> convo = new ArrayList<>();
        for (AgentMemory.Turn turn : history) {
            if (!AgentMemory.isUiOnly(turn.role)) convo.add(turn);
        }
        if (!AgentSettings.autoCompact(context)
                || convo.size() <= KEEP_RECENT_TURNS
                || AgentMemory.estimateTokens(convo) <= budget) return;
        int cutConvo = convo.size() - KEEP_RECENT_TURNS;
        AgentMemory.Turn cutTurn = convo.get(cutConvo);
        int cut = history.indexOf(cutTurn);
        if (cut < 0) cut = Math.max(0, history.size() - KEEP_RECENT_TURNS);
        StringBuilder old = new StringBuilder();
        for (int i = 0; i < cutConvo; i++) {
            AgentMemory.Turn turn = convo.get(i);
            old.append(turn.role).append(": ").append(turn.text).append("\n\n");
        }
        try {
            if (listener != null) listener.onStep("compact context…");
            JSONArray messages = new JSONArray();
            messages.put(message("system",
                "Ringkas percakapan berikut jadi catatan padat Bahasa Indonesia: "
                    + "fakta pengguna, keputusan, file/perintah penting, status tugas "
                    + "yang belum selesai. Maksimal 400 kata, tanpa basa-basi."));
            messages.put(message("user", AgentTools.cap(old.toString())));
            String summary = chatMessagesWithToken(context, messages, 900, cancelToken).trim();
            if (summary.isEmpty()) return;
            List<AgentMemory.Turn> compacted = new ArrayList<>();
            compacted.add(new AgentMemory.Turn("summary", summary));
            compacted.addAll(history.subList(cut, history.size()));
            history.clear();
            history.addAll(compacted);
            if (chatId != null && !chatId.isEmpty()) {
                AgentMemory.saveChat(context, chatId, history);
            } else {
                AgentMemory.saveChat(context, history);
            }
        } catch (Exception ignored) {
            // Compaction is best-effort; the raw transcript still works.
        }
    }

    private static String chatMessagesWithToken(Context context, JSONArray messages,
                                                int maxTokens,
                                                AiStreamClient.CancelToken cancelToken)
            throws Exception {
        AiProfile profile = AiProviderStore.active(context).copy();
        profile.maxTokens = Math.max(profile.maxTokens, maxTokens);
        return AiStreamClient.complete(profile, messages, null, null, cancelToken).text;
    }

    static JSONObject parseAction(String reply) {
        if (reply == null) return null;
        String trimmed = reply.trim();
        if (trimmed.isEmpty()) return null;
        // Fast path: whole reply (or single fenced block) is JSON.
        String unfenced = trimmed;
        if (unfenced.startsWith("```")) {
            int nl = unfenced.indexOf('\n');
            int lastFence = unfenced.lastIndexOf("```");
            if (nl > 0 && lastFence > nl) {
                unfenced = unfenced.substring(nl + 1, lastFence).trim();
            }
        }
        if (unfenced.startsWith("{") && unfenced.endsWith("}")) {
            try {
                JSONObject action = new JSONObject(unfenced);
                if (action.has("tool") || action.has("final")) return action;
            } catch (Exception ignored) {
            }
        }
        // Balanced brace scanner so plain-text answers mentioning '{...}' don't break.
        int len = trimmed.length();
        for (int i = 0; i < len; i++) {
            if (trimmed.charAt(i) != '{') continue;
            int depth = 0;
            boolean inStr = false;
            boolean esc = false;
            for (int j = i; j < len; j++) {
                char c = trimmed.charAt(j);
                if (inStr) {
                    if (esc) esc = false;
                    else if (c == '\\') esc = true;
                    else if (c == '"') inStr = false;
                } else {
                    if (c == '"') inStr = true;
                    else if (c == '{') depth++;
                    else if (c == '}') {
                        depth--;
                        if (depth == 0) {
                            try {
                                JSONObject action = new JSONObject(trimmed.substring(i, j + 1));
                                if (action.has("tool") || action.has("final")) return action;
                            } catch (Exception ignored) {
                            }
                            break;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static JSONObject message(String role, String content) throws Exception {
        JSONObject item = new JSONObject();
        item.put("role", role);
        item.put("content", content);
        return item;
    }

    private static String summarizeArgs(JSONObject args) {
        if (args == null) return "";
        String text = args.toString();
        return text.length() > 90 ? text.substring(0, 90) + "…" : text;
    }

    /** Fuller argument preview for the approval card (edits need context). */
    private static String approvalSummary(String tool, JSONObject args) {
        if (args == null) return "";
        String text = args.toString();
        int cap = ("edit_file".equals(tool) || "write_file".equals(tool)) ? 2400 : 800;
        return text.length() > cap ? text.substring(0, cap) + "…" : text;
    }

    private static String firstLine(String text) {
        if (text == null || text.isEmpty()) return "(kosong)";
        String line = text.split("\n", 2)[0].trim();
        return line.length() > 110 ? line.substring(0, 110) + "…" : line;
    }
}
