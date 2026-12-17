package com.termux.app.home;

import android.content.Context;

import com.termux.app.TermuxService;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Full agentic loop for Agnes inside Kaimux. The model answers with one JSON
 * object per step: either a tool call or the final answer. Tool results are
 * fed back as observations until the task is done or the step budget ends.
 * Conversation and long-term memory persist across app restarts; when the
 * transcript grows past the token budget, older turns are compacted into a
 * summary by the model itself.
 */
public final class AgnesAgent {

    public interface Listener {
        void onStep(String text);
    }

    private static final int MAX_STEPS = 16;
    private static final int COMPACT_TOKEN_BUDGET = 9000;
    private static final int KEEP_RECENT_TURNS = 12;

    /** Set from the UI stop button; checked between steps. */
    public static volatile boolean cancelRequested = false;

    private AgnesAgent() {}

    private static String systemPrompt(Context context) {
        return "Kamu Agnes, agent penuh di dalam Kaimux, terminal Android (fork Termux) "
            + "di HP pengguna. Home: " + TermuxConstants.TERMUX_HOME_DIR_PATH
            + ", prefix: " + TermuxConstants.TERMUX_PREFIX_DIR_PATH + ". "
            + "Kamu bisa benar-benar bertindak lewat tool, bukan cuma memberi saran.\n\n"
            + "PROTOKOL WAJIB: setiap balasan HANYA satu objek JSON, tanpa markdown, "
            + "tanpa teks lain.\n"
            + "- Panggil tool: {\"tool\":\"nama\",\"args\":{...}}\n"
            + "- Selesai: {\"final\":\"jawaban akhir untuk pengguna\"}\n\n"
            + "TOOL:\n"
            + "- list_sessions {} daftar sesi terminal\n"
            + "- open_session {name} buka sesi terminal baru\n"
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
            + "- mcp_list_servers {} / mcp_list_tools {server} / "
            + "mcp_call {server, tool, arguments} server MCP dari ~/.kaimux-agent/mcp.json\n\n"
            + "ATURAN: kerjakan sampai tuntas, jangan berhenti di rencana. Verifikasi "
            + "hasil dengan tool sebelum bilang selesai. Path relatif dari home. "
            + "Jangan menebak isi file/terminal, baca dulu. Simpan fakta penting "
            + "tentang pengguna/proyek ke memory_save. Jawaban akhir Bahasa Indonesia "
            + "santai, singkat, sebut bukti hasil (output/exit code/file yang berubah). "
            + "Jangan pernah menampilkan API key/token pengguna.\n\n"
            + "INGATAN JANGKA PANJANG:\n" + AgentMemory.listFacts(context)
            + "\n\nSKILL TERSEDIA:\n"
            + new AgentTools(context, null).skillList();
    }

    /**
     * Run one user request to completion. History is the persisted transcript
     * (user/assistant/summary turns); the updated transcript is returned via
     * {@code history} mutated in place and saved.
     */
    public static String run(Context context, TermuxService service,
                             List<AgentMemory.Turn> history, String prompt,
                             Listener listener) throws Exception {
        return run(context, service, history, prompt, listener, 0);
    }

    static String run(Context context, TermuxService service,
                      List<AgentMemory.Turn> history, String prompt,
                      Listener listener, int depth) throws Exception {
        if (depth == 0) maybeCompact(context, history, listener);
        AgentTools tools = new AgentTools(context, service, depth);
        JSONArray messages = new JSONArray();
        messages.put(message("system", systemPrompt(context)));
        for (AgentMemory.Turn turn : history) {
            if ("summary".equals(turn.role)) {
                messages.put(message("system",
                    "Ringkasan percakapan sebelumnya:\n" + turn.text));
            } else {
                messages.put(message(turn.role, turn.text));
            }
        }
        messages.put(message("user", prompt));

        if (depth == 0) cancelRequested = false;
        String finalAnswer = null;
        for (int step = 0; step < MAX_STEPS; step++) {
            if (cancelRequested) {
                finalAnswer = "Dihentikan. Bilang \"lanjut\" kalau mau diteruskan.";
                break;
            }
            String reply = AgnesAi.chatMessages(context, messages, 2000);
            JSONObject action = parseAction(reply);
            if (action == null) {
                // Model answered in plain text: treat as final.
                finalAnswer = reply.trim();
                break;
            }
            if (action.has("final")) {
                finalAnswer = action.optString("final").trim();
                break;
            }
            String tool = action.optString("tool");
            JSONObject args = action.optJSONObject("args");
            if (listener != null) listener.onStep("⚙ " + tool + " " + summarizeArgs(args));
            String observation = tools.execute(tool, args);
            if (listener != null) listener.onStep("↳ " + firstLine(observation));
            messages.put(message("assistant", action.toString()));
            messages.put(message("user",
                "Hasil tool " + tool + ":\n" + observation
                    + "\nLanjut: panggil tool berikutnya atau {\"final\":...}."));
        }
        if (finalAnswer == null || finalAnswer.isEmpty()) {
            finalAnswer = "Budget langkah agent habis sebelum tugas tuntas. "
                + "Kirim \"lanjut\" untuk meneruskan dari sini.";
        }
        history.add(new AgentMemory.Turn("user", prompt));
        history.add(new AgentMemory.Turn("assistant", finalAnswer));
        if (depth == 0) AgentMemory.saveChat(context, history);
        return finalAnswer;
    }

    /** Compact older turns into one summary turn when over budget. */
    static void maybeCompact(Context context, List<AgentMemory.Turn> history,
                             Listener listener) {
        if (history.size() <= KEEP_RECENT_TURNS
                || AgentMemory.estimateTokens(history) <= COMPACT_TOKEN_BUDGET) return;
        int cut = history.size() - KEEP_RECENT_TURNS;
        StringBuilder old = new StringBuilder();
        for (int i = 0; i < cut; i++) {
            AgentMemory.Turn turn = history.get(i);
            old.append(turn.role).append(": ").append(turn.text).append("\n\n");
        }
        try {
            if (listener != null) listener.onStep("⚙ compact context…");
            JSONArray messages = new JSONArray();
            messages.put(message("system",
                "Ringkas percakapan berikut jadi catatan padat Bahasa Indonesia: "
                    + "fakta pengguna, keputusan, file/perintah penting, status tugas "
                    + "yang belum selesai. Maksimal 400 kata, tanpa basa-basi."));
            messages.put(message("user", AgentTools.cap(old.toString())));
            String summary = AgnesAi.chatMessages(context, messages, 900).trim();
            if (summary.isEmpty()) return;
            List<AgentMemory.Turn> compacted = new ArrayList<>();
            compacted.add(new AgentMemory.Turn("summary", summary));
            compacted.addAll(history.subList(cut, history.size()));
            history.clear();
            history.addAll(compacted);
            AgentMemory.saveChat(context, history);
        } catch (Exception ignored) {
            // Compaction is best-effort; the raw transcript still works.
        }
    }

    static JSONObject parseAction(String reply) {
        if (reply == null) return null;
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            JSONObject action = new JSONObject(reply.substring(start, end + 1));
            return action.has("tool") || action.has("final") ? action : null;
        } catch (Exception e) {
            return null;
        }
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

    private static String firstLine(String text) {
        if (text == null || text.isEmpty()) return "(kosong)";
        String line = text.split("\n", 2)[0].trim();
        return line.length() > 110 ? line.substring(0, 110) + "…" : line;
    }
}
