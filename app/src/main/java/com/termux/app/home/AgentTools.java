package com.termux.app.home;

import android.content.Context;

import com.termux.app.TermuxService;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.TermuxConstants;
import com.termux.terminal.TerminalSession;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Tools the Kaimux Agent can call: terminal sessions it can open, read, drive
 * and close; one-shot shell commands; files; its own long-term memory; and
 * MCP servers (stdio or Streamable HTTP) from ~/.kaimux-agent/mcp.json.
 * Every result is capped so a huge output cannot blow up the context.
 */
public final class AgentTools {

    static final int MAX_OUTPUT_CHARS = 12000;
    private static final int DEFAULT_TIMEOUT_SEC = 60;
    private static final int MAX_TIMEOUT_SEC = 300;

    private final Context mContext;
    private final TermuxService mService;
    private final int mDepth;
    private final AiStreamClient.CancelToken mCancelToken;
    private JSONArray mTurnBackups;

    /** Live progress for parallel tasks, wired to the agent ThoughtLine. */
    public static volatile java.util.function.Consumer<String> progressListener;
    static final int MAX_PARALLEL = 4;
    /** Agent-created terminal tabs all live under this prefix and are reused. */
    static final String AGENT_SESSION_PREFIX = "Agent: ";
    static final int MAX_AGENT_SESSIONS = 2;

    public AgentTools(Context context, TermuxService service) {
        this(context, service, 0, null);
    }

    public AgentTools(Context context, TermuxService service, int depth) {
        this(context, service, depth, null);
    }

    public AgentTools(Context context, TermuxService service, int depth,
                      AiStreamClient.CancelToken cancelToken) {
        mContext = context.getApplicationContext();
        mService = service;
        mDepth = depth;
        mCancelToken = cancelToken;
    }

    private static byte[] readBytes(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String readText(File file) throws Exception {
        return new String(readBytes(file), StandardCharsets.UTF_8);
    }

    private static List<String> readLines(File file) throws Exception {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) lines.add(line);
        }
        return lines;
    }

    private static void writeBytes(File file, byte[] bytes) throws Exception {
        try (OutputStream out = new FileOutputStream(file, false)) {
            out.write(bytes);
        }
    }

    private static void writeText(File file, String text) throws Exception {
        writeBytes(file, (text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    private static void copyFile(File source, File target, boolean replace) throws Exception {
        if (!replace && target.exists()) {
            throw new java.io.IOException("File already exists: " + target);
        }
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target, false)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    private boolean isCancelled() {
        return mCancelToken != null && mCancelToken.isCancelled();
    }

    public void beginTurnCheckpoint() {
        mTurnBackups = new JSONArray();
    }

    public void finishTurnCheckpoint() {
        if (mTurnBackups != null && mTurnBackups.length() > 0) {
            try {
                writeText(agentHomeFile("turn-checkpoint.json"), mTurnBackups.toString());
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean hasTurnCheckpoint(Context context) {
        return new File(AgentMemory.agentWorkDir(context), "turn-checkpoint.json").isFile();
    }

    public static String undoTurnCheckpoint(Context context) {
        try {
            File dir = AgentMemory.agentWorkDir(context);
            File file = new File(dir, "turn-checkpoint.json");
            if (!file.isFile()) return "error: tidak ada checkpoint turn terakhir";
            JSONArray arr = new JSONArray(readText(file));
            File cpDir = new File(dir, "checkpoints");
            int restored = 0;
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                File target = new File(item.optString("target"));
                if (item.optBoolean("existed", true)) {
                    File saved = new File(cpDir, item.optString("stamp"));
                    if (saved.isFile()) {
                        copyFile(saved, target, true);
                        restored++;
                    }
                } else if (target.isFile()) {
                    target.delete();
                    restored++;
                }
            }
            file.delete();
            return "Checkpoint turn dipulihkan (" + restored + " file)";
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }

    public String expandContextMentions(String prompt) {
        if (prompt == null || !prompt.contains("@")) return prompt;
        StringBuilder extra = new StringBuilder();
        try {
            if (prompt.contains("@terminal")) {
                String term = readTerminal(0, 80);
                extra.append("\n\n[Konteks @terminal]:\n").append(term);
            }
            if (prompt.contains("@git")) {
                String git = runCommand("git status --short --branch && git diff --stat", null, 15);
                extra.append("\n\n[Konteks @git]:\n").append(git);
            }
            if (prompt.contains("@repo")) {
                String map = repoMap("");
                extra.append("\n\n[Konteks @repo]:\n").append(map);
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("@file:([^\\s]+)").matcher(prompt);
            int filesAdded = 0;
            while (m.find() && filesAdded < 4) {
                String path = m.group(1);
                extra.append("\n\n[Konteks @file:").append(path).append("]:\n")
                    .append(readFile(path, 0, 200));
                filesAdded++;
            }
        } catch (Exception ignored) {
        }
        return extra.length() == 0 ? prompt : prompt + extra.toString();
    }

    public String execute(String tool, JSONObject args) {
        if (args == null) args = new JSONObject();
        try {
            switch (tool) {
                case "list_sessions": return listSessions();
                case "open_session": return openSession(args.optString("name"));
                case "close_session": return closeSession(args.optInt("index", -1));
                case "read_terminal": return readTerminal(
                    args.optInt("index", -1), args.optInt("lines", 80));
                case "send_command": return sendCommand(
                    args.optInt("index", -1), args.optString("command"),
                    args.optInt("wait_seconds", 3));
                case "run_command": return runCommand(
                    args.optString("command"), args.optString("cwd"),
                    args.optInt("timeout_seconds", DEFAULT_TIMEOUT_SEC));
                case "read_file": return readFile(
                    args.optString("path"), args.optInt("offset", 0),
                    args.optInt("limit", 400));
                case "write_file": return writeFile(
                    args.optString("path"), args.optString("content"),
                    args.optBoolean("append", false));
                case "list_dir": return listDir(args.optString("path"));
                case "search_files": return searchFiles(
                    args.optString("pattern"), args.optString("path"));
                case "memory_save": return AgentMemory.saveFact(
                    mContext, args.optString("key"), args.optString("value"));
                case "memory_list": return AgentMemory.listFacts(mContext);
                case "memory_delete": return AgentMemory.deleteFact(
                    mContext, args.optString("key"));
                case "skill_list": return skillList();
                case "skill_read": return skillRead(args.optString("name"));
                case "skill_save": return skillSave(
                    args.optString("name"), args.optString("content"));
                case "spawn_subagent": return spawnSubagent(args.optString("task"));
                case "spawn_subagents": return spawnSubagents(args.optJSONArray("tasks"));
                case "run_parallel": return runParallel(args.optJSONArray("tasks"),
                    args.optInt("timeout_seconds", 120));
                case "todo_write": return todoWrite(args.optJSONArray("items"));
                case "todo_list": return todoList();
                case "edit_file": return editFile(args.optString("path"),
                    args.optString("old_text"), args.optString("new_text"),
                    args.optBoolean("replace_all", false));
                case "glob_files": return globFiles(args.optString("pattern"),
                    args.optString("path"));
                case "web_fetch": return webFetch(args.optString("url"));
                case "web_search": return webSearch(args.optString("query"));
                case "git_status": return runCommand("git status --short --branch",
                    args.optString("cwd"), 30);
                case "git_diff": return runCommand("git diff --stat && git diff | head -300",
                    args.optString("cwd"), 30);
                case "run_background": return runBackground(args.optString("command"),
                    args.optString("cwd"));
                case "check_background": return checkBackground(args.optInt("id", -1));
                case "kill_background": return killBackground(args.optInt("id", -1));
                case "undo_last_edit": return undoLastEdit();
                case "clipboard_get": return clipboardGet();
                case "clipboard_set": return clipboardSet(args.optString("text"));
                case "notify": return notifyUser(args.optString("title"),
                    args.optString("text"));
                case "open_url": return openUrl(args.optString("url"));
                case "device_info": return deviceInfo();
                case "ask_user": return "PERTANYAAN_UNTUK_PENGGUNA: "
                    + args.optString("question");
                case "mcp_list_resources": return mcpListResources(args.optString("server"));
                case "mcp_read_resource": return mcpReadResource(
                    args.optString("server"), args.optString("uri"));
                case "mcp_list_prompts": return mcpListPrompts(args.optString("server"));
                case "mcp_get_prompt": return mcpGetPrompt(args.optString("server"),
                    args.optString("name"), args.optJSONObject("arguments"));
                case "memory_search": return memorySearch(args.optString("query"));
                case "repo_map": return repoMap(args.optString("path"));
                case "schedule_reminder": return scheduleReminder(
                    args.optString("text"), args.optInt("minutes", 30));
                case "mcp_list_servers": return mcpListServers();
                case "mcp_list_tools": return mcpListTools(args.optString("server"));
                case "mcp_call": return mcpCall(args.optString("server"),
                    args.optString("tool"), args.optJSONObject("arguments"));
                default: return "error: tool tidak dikenal: " + tool;
            }
        } catch (Exception | LinkageError e) {
            android.util.Log.e("KaimuxAgent", "tool " + tool + " failed", e);
            return "error: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    static String cap(String text) {
        if (text == null) return "";
        if (text.length() <= MAX_OUTPUT_CHARS) return text;
        return text.substring(0, MAX_OUTPUT_CHARS)
            + "\n...[dipotong, total " + text.length() + " karakter]";
    }

    // ---- Terminal sessions ------------------------------------------------

    /**
     * TermuxService session creation/removal touches the live Terminal
     * activity/drawer, so it must run on the main thread. Agent tools execute
     * on a worker thread, so marshal those calls over and wait for the result.
     */
    private static <T> T callOnMain(java.util.concurrent.Callable<T> task) throws Exception {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return task.call();
        }
        final java.util.concurrent.atomic.AtomicReference<T> value =
            new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<Exception> error =
            new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.CountDownLatch latch =
            new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                value.set(task.call());
            } catch (Exception e) {
                error.set(e);
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(20, TimeUnit.SECONDS)) {
            throw new RuntimeException("timeout menunggu main thread");
        }
        if (error.get() != null) throw error.get();
        return value.get();
    }

    private List<TermuxSession> sessions() {
        if (mService == null) return new ArrayList<>();
        return new ArrayList<>(mService.getTermuxSessions());
    }

    private String noService() {
        return "error: TermuxService belum terhubung, buka tab Terminal sekali lalu coba lagi";
    }

    private String listSessions() {
        if (mService == null) return noService();
        List<TermuxSession> list = sessions();
        if (list.isEmpty()) return "(belum ada sesi terminal)";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            TerminalSession session = list.get(i).getTerminalSession();
            String name = session.mSessionName;
            out.append(i).append(": ")
                .append(name == null || name.isEmpty() ? "Sesi " + (i + 1) : name)
                .append(session.isRunning() ? " (jalan)" : " (berhenti)")
                .append('\n');
        }
        return out.toString().trim();
    }

    /**
     * Reuse the existing agent-owned terminal tab instead of piling up new
     * tabs on every call. Only opens a new tab when none exists and the
     * agent tab cap has not been reached; names are capped and prefixed so
     * Kaimux can recognise and clean up agent tabs at the end of a run.
     */
    private String openSession(String name) {
        if (mService == null) return noService();
        String label = name == null ? "" : name.trim();
        if (label.length() > 32) label = label.substring(0, 32);
        if (label.isEmpty()) label = "utama";
        List<TermuxSession> list = sessions();
        TermuxSession firstAgent = null;
        TermuxSession sameName = null;
        int agentCount = 0;
        for (TermuxSession s : list) {
            String sn = s.getTerminalSession().mSessionName;
            if (sn != null && sn.startsWith(AGENT_SESSION_PREFIX)) {
                agentCount++;
                if (firstAgent == null) firstAgent = s;
                if (sn.substring(AGENT_SESSION_PREFIX.length())
                        .equalsIgnoreCase(label)) sameName = s;
            }
        }
        TermuxSession reuse = sameName != null ? sameName : firstAgent;
        if (reuse != null) {
            int index = list.indexOf(reuse);
            return "memakai ulang sesi agent yang ada, index=" + index
                + ", nama=" + reuse.getTerminalSession().mSessionName
                + " (tidak membuka tab baru)";
        }
        if (agentCount >= MAX_AGENT_SESSIONS) {
            return "error: batas sesi agent (" + MAX_AGENT_SESSIONS
                + ") tercapai; pakai sesi yang ada lewat list_sessions/send_command "
                + "atau close_session dulu\n" + listSessions();
        }
        final String sessionName = AGENT_SESSION_PREFIX + label;
        TermuxSession created;
        try {
            created = callOnMain(() -> mService.createTermuxSession(
                null, null, null, TermuxConstants.TERMUX_HOME_DIR_PATH, false, sessionName));
        } catch (Exception e) {
            return "error: gagal membuka sesi: " + e.getMessage();
        }
        if (created == null) return "error: gagal membuka sesi";
        try {
            ensureSessionSized(created.getTerminalSession());
        } catch (Exception ignored) {
        }
        int index = sessions().indexOf(created);
        return "sesi dibuka, index=" + index + ", nama=" + sessionName;
    }

    /**
     * Close every terminal tab created by the agent (prefix "Agent: ").
     * Called at the start/end of a top-level run so tabs never pile up.
     * User-created tabs are never touched. Returns how many were closed.
     */
    public static int closeAgentSessions(final TermuxService service) {
        if (service == null) return 0;
        try {
            return callOnMain(() -> {
                int closed = 0;
                List<TermuxSession> copy = new ArrayList<>(service.getTermuxSessions());
                for (TermuxSession s : copy) {
                    TerminalSession ts = s == null ? null : s.getTerminalSession();
                    String sn = ts == null ? null : ts.mSessionName;
                    if (sn == null || !sn.startsWith(AGENT_SESSION_PREFIX)) continue;
                    // TermuxService.removeTermuxSession() only cleans up an
                    // already-exited session; a live tab must be killed first.
                    // The exit callback (Activity/Service client) then removes
                    // it from the session list.
                    if (ts.isRunning()) ts.finishIfRunning();
                    else service.removeTermuxSession(ts);
                    closed++;
                }
                return closed;
            });
        } catch (Exception e) {
            return 0;
        }
    }

    /** Background sessions have no TerminalView; size them so the shell starts. */
    private static void ensureSessionSized(final TerminalSession session) throws Exception {
        if (session == null || session.getEmulator() != null) return;
        callOnMain(() -> {
            try {
                session.updateSize(100, 40, 10, 20);
            } catch (Exception ignored) {
            }
            return null;
        });
    }

    private String closeSession(int index) {
        if (mService == null) return noService();
        List<TermuxSession> list = sessions();
        if (index < 0 || index >= list.size()) return "error: index sesi tidak ada: " + index;
        final TerminalSession target = list.get(index).getTerminalSession();
        try {
            callOnMain(() -> {
                mService.removeTermuxSession(target);
                return null;
            });
        } catch (Exception e) {
            return "error: gagal menutup sesi: " + e.getMessage();
        }
        return "sesi " + index + " ditutup";
    }

    private String readTerminal(int index, int lines) {
        if (mService == null) return noService();
        List<TermuxSession> list = sessions();
        if (index < 0 || index >= list.size()) return "error: index sesi tidak ada: " + index;
        TerminalSession session = list.get(index).getTerminalSession();
        if (session.getEmulator() == null) return "(terminal belum siap)";
        String transcript = session.getEmulator().getScreen().getTranscriptText();
        String[] all = transcript.split("\n", -1);
        int keep = Math.max(1, Math.min(lines, 500));
        StringBuilder out = new StringBuilder();
        for (int i = Math.max(0, all.length - keep); i < all.length; i++) {
            out.append(all[i]).append('\n');
        }
        return cap(out.toString().trim());
    }

    private String sendCommand(int index, String command, int waitSeconds) throws Exception {
        if (mService == null) return noService();
        if (command == null || command.trim().isEmpty()) return "error: command kosong";
        String blocked = blockedReason(command);
        if (blocked != null) return blocked;
        List<TermuxSession> list = sessions();
        if (index < 0 || index >= list.size()) return "error: index sesi tidak ada: " + index;
        TerminalSession session = list.get(index).getTerminalSession();
        byte[] bytes = (command + "\n").getBytes(StandardCharsets.UTF_8);
        session.write(bytes, 0, bytes.length);
        int wait = Math.max(0, Math.min(waitSeconds, 30));
        if (wait > 0) Thread.sleep(wait * 1000L);
        return "terkirim ke sesi " + index + ". Layar sekarang:\n" + readTerminal(index, 60);
    }

    // ---- One-shot shell ----------------------------------------------------

    /** Catastrophic commands stay blocked even for a full agent. */
    static String blockedReason(String command) {
        String c = command.toLowerCase().replaceAll("\\s+", " ");
        if (c.contains("rm -rf /") || c.contains("rm -rf /*") || c.contains("mkfs")
                || c.contains("dd if=") && c.contains("of=/dev/")
                || c.contains(":(){") || c.contains("chmod -r 777 /")) {
            return "error: perintah destruktif total diblokir demi keamanan perangkat";
        }
        return null;
    }

    private File resolve(String path) {
        if (path == null || path.trim().isEmpty()) {
            return new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        }
        String p = path.trim();
        if (p.equals("~")) p = TermuxConstants.TERMUX_HOME_DIR_PATH;
        else if (p.startsWith("~/")) p = TermuxConstants.TERMUX_HOME_DIR_PATH + p.substring(1);
        File file = new File(p);
        if (!file.isAbsolute()) file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, p);
        return file;
    }

    private ProcessBuilder shell(String command, File cwd) {
        File bash = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "bash");
        String shell = bash.isFile() ? bash.getAbsolutePath() : "/system/bin/sh";
        String flag = bash.isFile() ? "-lc" : "-c";
        ProcessBuilder builder = new ProcessBuilder(shell, flag, command);
        builder.directory(cwd != null && cwd.isDirectory()
            ? cwd : new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        builder.redirectErrorStream(true);
        builder.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
        builder.environment().put("PREFIX", TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        builder.environment().put("PATH",
            TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":/system/bin:/system/xbin");
        builder.environment().put("TMPDIR", TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/tmp");
        builder.environment().put("LANG", "en_US.UTF-8");
        return builder;
    }

    private String runCommand(String command, String cwd, int timeoutSec) throws Exception {
        if (command == null || command.trim().isEmpty()) return "error: command kosong";
        String blocked = blockedReason(command);
        if (blocked != null) return blocked;
        int timeout = Math.max(1, Math.min(timeoutSec, MAX_TIMEOUT_SEC));
        Process process = shell(command, resolve(cwd)).start();
        StringBuilder out = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    synchronized (out) {
                        if (out.length() < MAX_OUTPUT_CHARS * 2) out.append(line).append('\n');
                    }
                }
            } catch (Exception ignored) {
            }
        });
        reader.setDaemon(true);
        reader.start();
        long deadline = System.currentTimeMillis() + timeout * 1000L;
        boolean done = false;
        while (System.currentTimeMillis() < deadline) {
            if (isCancelled()) {
                process.destroyForcibly();
                return "error: perintah dibatalkan pengguna. Output sebagian:\n"
                    + cap(out.toString());
            }
            if (process.waitFor(250, TimeUnit.MILLISECONDS)) {
                done = true;
                break;
            }
        }
        if (!done) {
            process.destroyForcibly();
            return "error: timeout " + timeout + " detik. Output sebagian:\n" + cap(out.toString());
        }
        reader.join(2000);
        return "exit=" + process.exitValue() + "\n" + cap(out.toString().trim());
    }

    // ---- Files --------------------------------------------------------------

    private String readFile(String path, int offset, int limit) throws Exception {
        File file = resolve(path);
        if (!file.isFile()) return "error: file tidak ada: " + file.getAbsolutePath();
        if (file.length() > 2L * 1024 * 1024) {
            return "error: file terlalu besar (" + file.length()
                + " byte), pakai run_command dengan head/sed";
        }
        List<String> lines = readLines(file);
        int from = Math.max(0, offset);
        int keep = Math.max(1, Math.min(limit, 1000));
        StringBuilder out = new StringBuilder();
        out.append(file.getAbsolutePath()).append(" (").append(lines.size()).append(" baris)\n");
        for (int i = from; i < Math.min(lines.size(), from + keep); i++) {
            out.append(i + 1).append(": ").append(lines.get(i)).append('\n');
        }
        return cap(out.toString());
    }

    private String writeFile(String path, String content, boolean append) throws Exception {
        File file = resolve(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        backup(file);
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        if (append && file.isFile()) {
            try (OutputStream out = new FileOutputStream(file, true)) {
                out.write(bytes);
            }
        } else {
            writeBytes(file, bytes);
        }
        String preview = content == null ? "" : content;
        if (preview.length() > 1200) preview = preview.substring(0, 1200) + "\n…";
        String diffLines = preview.isEmpty() ? "+ (kosong)"
            : "+ " + preview.replace("\n", "\n+ ");
        return "tertulis " + bytes.length + " byte ke " + file.getAbsolutePath()
            + "\n--- diff ---\n" + diffLines;
    }

    private String listDir(String path) {
        File dir = resolve(path);
        if (!dir.isDirectory()) return "error: bukan folder: " + dir.getAbsolutePath();
        File[] children = dir.listFiles();
        if (children == null || children.length == 0) return dir.getAbsolutePath() + " (kosong)";
        java.util.Arrays.sort(children, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        StringBuilder out = new StringBuilder(dir.getAbsolutePath()).append('\n');
        for (int i = 0; i < Math.min(children.length, 200); i++) {
            File child = children[i];
            out.append(child.isDirectory() ? "[dir] " : "      ")
                .append(child.getName());
            if (child.isFile()) out.append(" (").append(child.length()).append(" B)");
            out.append('\n');
        }
        if (children.length > 200) out.append("...dan ").append(children.length - 200).append(" lagi\n");
        return cap(out.toString());
    }

    private String searchFiles(String pattern, String path) throws Exception {
        if (pattern == null || pattern.trim().isEmpty()) return "error: pattern kosong";
        File dir = resolve(path);
        String command = "grep -rn --include='*' -m 3 -e "
            + shellQuote(pattern) + " " + shellQuote(dir.getAbsolutePath())
            + " 2>/dev/null | head -60";
        return runCommand(command, null, 30);
    }

    private static String shellQuote(String text) {
        return "'" + text.replace("'", "'\\''") + "'";
    }


    // ---- Todo, edit, glob, web, background, Android, undo -------------------

    private File agentHomeFile(String name) {
        return new File(AgentMemory.agentWorkDir(mContext), name);
    }

    private String todoWrite(JSONArray items) throws Exception {
        if (items == null) return "error: items kosong";
        writeText(agentHomeFile("todo.json"), items.toString());
        return todoList();
    }

    private String todoList() {
        try {
            File file = agentHomeFile("todo.json");
            if (!file.isFile()) return "(todo kosong)";
            JSONArray items = new JSONArray(readText(file));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    out.append("- [ ] ").append(items.optString(i)).append('\n');
                } else {
                    String status = item.optString("status", "pending");
                    out.append("- [").append("done".equals(status) ? "x"
                            : "doing".equals(status) ? "~" : " ").append("] ")
                        .append(item.optString("text")).append('\n');
                }
            }
            return out.toString().trim();
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }

    private void backup(File file) {
        try {
            File dir = agentHomeFile("checkpoints");
            if (!dir.exists()) dir.mkdirs();
            boolean existed = file.isFile();
            String stamp = System.currentTimeMillis() + "__"
                + file.getAbsolutePath().replace('/', '_');
            if (existed) {
                copyFile(file, new File(dir, stamp), false);
                writeText(agentHomeFile("last-edit.txt"),
                    file.getAbsolutePath() + "\n" + stamp);
            }
            if (mTurnBackups != null) {
                JSONObject item = new JSONObject();
                item.put("target", file.getAbsolutePath());
                item.put("stamp", stamp);
                item.put("existed", existed);
                mTurnBackups.put(item);
                // Keep the on-disk checkpoint current during the turn so the
                // live diff card's Undo is already usable mid-run.
                writeText(agentHomeFile("turn-checkpoint.json"), mTurnBackups.toString());
            }
        } catch (Exception ignored) {
        }
    }

    private String undoLastEdit() throws Exception {
        File marker = agentHomeFile("last-edit.txt");
        if (!marker.isFile()) return "error: belum ada edit yang bisa di-undo";
        String[] lines = readText(marker).split("\n");
        File target = new File(lines[0].trim());
        File saved = new File(agentHomeFile("checkpoints"), lines[1].trim());
        if (!saved.isFile()) return "error: checkpoint hilang";
        copyFile(saved, target, true);
        marker.delete();
        return "di-undo: " + target.getAbsolutePath();
    }

    private String editFile(String path, String oldText, String newText,
                            boolean replaceAll) throws Exception {
        File file = resolve(path);
        if (!file.isFile()) return "error: file tidak ada: " + file.getAbsolutePath();
        if (oldText == null || oldText.isEmpty()) return "error: old_text kosong";
        String content = readText(file);
        int count = 0, at = 0;
        while ((at = content.indexOf(oldText, at)) >= 0) { count++; at += oldText.length(); }
        if (count == 0) return "error: old_text tidak ditemukan, baca file lagi";
        if (count > 1 && !replaceAll) {
            return "error: old_text muncul " + count + " kali, buat lebih spesifik "
                + "atau replace_all=true";
        }
        backup(file);
        String updated = replaceAll ? content.replace(oldText, newText == null ? "" : newText)
            : content.replaceFirst(java.util.regex.Pattern.quote(oldText),
                java.util.regex.Matcher.quoteReplacement(newText == null ? "" : newText));
        writeText(file, updated);
        return "edit ok (" + count + " lokasi) di " + file.getAbsolutePath()
            + ". Undo tersedia via undo_last_edit.\n--- diff ---\n- "
            + cap(oldText) + "\n+ " + cap(newText == null ? "" : newText);
    }

    private String globFiles(String pattern, String path) throws Exception {
        if (pattern == null || pattern.trim().isEmpty()) return "error: pattern kosong";
        File dir = resolve(path);
        return runCommand("find " + shellQuote(dir.getAbsolutePath())
            + " -name " + shellQuote(pattern.trim())
            + " -not -path '*/.git/*' 2>/dev/null | head -100", null, 30);
    }

    private String webFetch(String url) throws Exception {
        if (url == null || !url.startsWith("https://")) {
            return "error: hanya URL https yang boleh diambil";
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) KaimuxAgent");
        try {
            int code = connection.getResponseCode();
            String text = readStream(code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream());
            String clean = text.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("&nbsp;", " ").replaceAll("&amp;", "&")
                .replaceAll("\\s+", " ").trim();
            return "HTTP " + code + " " + url + "\n" + cap(clean);
        } finally {
            connection.disconnect();
        }
    }

    private String webSearch(String query) throws Exception {
        if (query == null || query.trim().isEmpty()) return "error: query kosong";
        String encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8");
        return webFetch("https://html.duckduckgo.com/html/?q=" + encoded);
    }

    private static final java.util.Map<Integer, Process> BACKGROUND =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Integer, StringBuilder> BACKGROUND_OUT =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger BACKGROUND_ID =
        new java.util.concurrent.atomic.AtomicInteger(1);

    private String runBackground(String command, String cwd) throws Exception {
        if (command == null || command.trim().isEmpty()) return "error: command kosong";
        String blocked = blockedReason(command);
        if (blocked != null) return blocked;
        Process process = shell(command, resolve(cwd)).start();
        int id = BACKGROUND_ID.getAndIncrement();
        StringBuilder out = new StringBuilder();
        BACKGROUND.put(id, process);
        BACKGROUND_OUT.put(id, out);
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    synchronized (out) {
                        if (out.length() < MAX_OUTPUT_CHARS * 2) out.append(line).append('\n');
                    }
                }
            } catch (Exception ignored) {
            }
        });
        reader.setDaemon(true);
        reader.start();
        return "background id=" + id + " jalan. Cek dengan check_background.";
    }

    private String checkBackground(int id) {
        Process process = BACKGROUND.get(id);
        if (process == null) return "error: id background tidak ada: " + id;
        StringBuilder out = BACKGROUND_OUT.get(id);
        return (process.isAlive() ? "masih jalan" : "selesai exit=" + process.exitValue())
            + "\n" + cap(out == null ? "" : out.toString().trim());
    }

    private String killBackground(int id) {
        Process process = BACKGROUND.remove(id);
        if (process == null) return "error: id background tidak ada: " + id;
        process.destroyForcibly();
        return "background " + id + " dimatikan";
    }

    private String clipboardGet() {
        final String[] result = {"(clipboard kosong)"};
        runOnMainSync(() -> {
            android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                mContext.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return;
            android.content.ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence text = clip.getItemAt(0).coerceToText(mContext);
            result[0] = cap(text == null ? "" : text.toString());
        });
        return result[0];
    }

    private String clipboardSet(String text) {
        final String value = text == null ? "" : text;
        runOnMainSync(() -> {
            android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                mContext.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "kaimux-agent", value));
            }
        });
        return "clipboard terisi";
    }

    private void runOnMainSync(Runnable task) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            task.run();
            return;
        }
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try { task.run(); } finally { latch.countDown(); }
        });
        try { latch.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    private String notifyUser(String title, String text) {
        android.app.NotificationManager manager = (android.app.NotificationManager)
            mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return "error: NotificationManager tidak tersedia";
        String channel = "kaimux-agent";
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new android.app.NotificationChannel(
                    channel, "Agent", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.app.Notification.Builder builder =
                android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(mContext, channel)
                    : new android.app.Notification.Builder(mContext);
            android.app.Notification notification = builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title == null || title.isEmpty() ? "Agent" : title)
                .setContentText(text == null ? "" : text)
                .setAutoCancel(true)
                .build();
            manager.notify((int) (System.currentTimeMillis() % 100000), notification);
            return "notifikasi terkirim";
        } catch (Throwable e) {
            android.util.Log.e("KaimuxAgent", "notify failed", e);
            return "error: notifikasi gagal: " + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
    }

    private String openUrl(String url) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) {
            return "error: URL tidak valid";
        }
        android.content.Intent intent = new android.content.Intent(
            android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        mContext.startActivity(intent);
        return "dibuka: " + url;
    }

    private String deviceInfo() {
        android.app.ActivityManager activity = (android.app.ActivityManager)
            mContext.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo memory =
            new android.app.ActivityManager.MemoryInfo();
        if (activity != null) activity.getMemoryInfo(memory);
        File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        return "Android " + android.os.Build.VERSION.RELEASE
            + " (" + android.os.Build.MODEL + ")\nRAM bebas: "
            + (memory.availMem / 1048576) + " MB / " + (memory.totalMem / 1048576)
            + " MB\nStorage home bebas: " + (home.getFreeSpace() / 1048576) + " MB";
    }

    private String mcpListResources(String server) throws Exception {
        JSONObject result = mcpRequest(mcpServer(server), "resources/list", new JSONObject());
        return cap(result.toString());
    }

    private String mcpReadResource(String server, String uri) throws Exception {
        JSONObject params = new JSONObject();
        params.put("uri", uri == null ? "" : uri);
        JSONObject result = mcpRequest(mcpServer(server), "resources/read", params);
        return cap(result.toString());
    }

    private String mcpListPrompts(String server) throws Exception {
        JSONObject result = mcpRequest(mcpServer(server), "prompts/list", new JSONObject());
        return cap(result.toString());
    }

    private String mcpGetPrompt(String server, String name, JSONObject arguments)
            throws Exception {
        JSONObject params = new JSONObject();
        params.put("name", name == null ? "" : name);
        params.put("arguments", arguments != null ? arguments : new JSONObject());
        JSONObject result = mcpRequest(mcpServer(server), "prompts/get", params);
        return cap(result.toString());
    }


    private String memorySearch(String query) {
        if (query == null || query.trim().isEmpty()) return AgentMemory.listFacts(mContext);
        String[] terms = query.toLowerCase().split("\\s+");
        java.util.List<String> scored = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, String> e
                : AgentMemory.factsMap(mContext).entrySet()) {
            String hay = (e.getKey() + " " + e.getValue()).toLowerCase();
            int score = 0;
            for (String term : terms) if (hay.contains(term)) score++;
            if (score > 0) scored.add(score + "\t- " + e.getKey() + ": " + e.getValue());
        }
        if (scored.isEmpty()) return "(tidak ada ingatan yang cocok)";
        java.util.Collections.sort(scored, java.util.Collections.reverseOrder());
        StringBuilder out = new StringBuilder();
        for (String line : scored) out.append(line.substring(line.indexOf('\t') + 1)).append('\n');
        return out.toString().trim();
    }

    private String repoMap(String path) throws Exception {
        File dir = resolve(path);
        return runCommand("find " + shellQuote(dir.getAbsolutePath())
            + " -type f -not -path '*/.git/*' -not -path '*/build/*' | head -120; "
            + "echo ---SIMBOL---; grep -rn -E '^(public )?(final )?(class|interface|object) |^def |^function ' "
            + shellQuote(dir.getAbsolutePath())
            + " --include='*.java' --include='*.kt' --include='*.py' --include='*.js' "
            + "2>/dev/null | head -80", null, 60);
    }

    private String scheduleReminder(String text, int minutes) {
        int mins = Math.max(1, Math.min(minutes, 10080));
        android.app.AlarmManager alarms = (android.app.AlarmManager)
            mContext.getSystemService(Context.ALARM_SERVICE);
        android.content.Intent intent = new android.content.Intent(
            mContext, AgentAlarmReceiver.class);
        intent.putExtra("text", text == null ? "Pengingat Agent" : text);
        android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(
            mContext, (int) (System.currentTimeMillis() % 100000), intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                | android.app.PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + mins * 60000L;
        try {
            alarms.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pending);
        } catch (Exception e) {
            alarms.set(android.app.AlarmManager.RTC_WAKEUP, at, pending);
        }
        return "pengingat dijadwalkan " + mins + " menit lagi: " + text;
    }

    // ---- Skills -------------------------------------------------------------
    // ~/.kaimux-agent/skills/<nama>/SKILL.md, format bebas markdown.

    private File skillsDir() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent/skills");
    }

    static String skillName(String name) {
        if (name == null) return "";
        return name.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "-")
            .replaceAll("^-+|-+$", "");
    }

    public String skillList() {
        File[] dirs = skillsDir().listFiles(File::isDirectory);
        if (dirs == null || dirs.length == 0) {
            return "(belum ada skill. Buat dengan skill_save, tersimpan di "
                + skillsDir().getAbsolutePath() + "/<nama>/SKILL.md)";
        }
        StringBuilder out = new StringBuilder();
        java.util.Arrays.sort(dirs, (a, b) -> a.getName().compareTo(b.getName()));
        for (File dir : dirs) {
            if (mContext != null && !AgentSettings.isSkillEnabled(mContext, dir.getName())) continue;
            File skill = new File(dir, "SKILL.md");
            String desc = "";
            try {
                if (skill.isFile()) {
                    for (String line : readLines(skill)) {
                        String clean = line.replaceFirst("^#+\\s*", "").trim();
                        if (!clean.isEmpty() && !clean.startsWith("---")
                                && !clean.startsWith("name:") && !clean.startsWith("description:")) {
                            desc = clean;
                            break;
                        }
                        if (clean.startsWith("description:")) {
                            desc = clean.substring("description:".length()).trim();
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            out.append("- ").append(dir.getName());
            if (!desc.isEmpty()) out.append(": ").append(desc);
            out.append('\n');
        }
        return cap(out.toString());
    }

    private String skillRead(String name) throws Exception {
        String clean = skillName(name);
        if (clean.isEmpty()) return "error: nama skill kosong";
        File skill = new File(new File(skillsDir(), clean), "SKILL.md");
        if (!skill.isFile()) return "error: skill tidak ada: " + clean + "\n" + skillList();
        return cap(readText(skill));
    }

    private String skillSave(String name, String content) throws Exception {
        String clean = skillName(name);
        if (clean.isEmpty() || content == null || content.trim().isEmpty()) {
            return "error: nama dan isi skill wajib diisi";
        }
        File dir = new File(skillsDir(), clean);
        if (!dir.exists()) dir.mkdirs();
        File skill = new File(dir, "SKILL.md");
        writeText(skill, content);
        return "skill tersimpan: " + skill.getAbsolutePath();
    }

    // ---- Sub-agents -----------------------------------------------------------

    /**
     * Run up to MAX_PARALLEL shell tasks at once as background processes
     * (no terminal tabs opened), extra tasks queue. Stop (the run's
     * cancel token) kills running processes. Approval for
     * risky commands happens in the agent loop before this runs; catastrophic
     * commands stay blocked per task here too.
     */
    private String runParallel(JSONArray tasks, int timeoutSeconds) throws Exception {
        if (tasks == null || tasks.length() == 0) return "error: daftar tugas paralel kosong";
        int count = tasks.length();
        int timeout = Math.max(5, Math.min(timeoutSeconds, MAX_TIMEOUT_SEC));
        String[] names = new String[count];
        String[] commands = new String[count];
        for (int i = 0; i < count; i++) {
            JSONObject item = tasks.optJSONObject(i);
            if (item != null) {
                names[i] = item.optString("name");
                commands[i] = item.optString("command");
            } else {
                commands[i] = tasks.optString(i);
            }
            if (names[i] == null || names[i].trim().isEmpty())
                names[i] = "tugas " + (i + 1);
            if (commands[i] == null || commands[i].trim().isEmpty())
                return "error: perintah tugas " + (i + 1) + " kosong";
            String blocked = blockedReason(commands[i]);
            if (blocked != null) return blocked + " (tugas: " + names[i] + ")";
        }
        String[] results = new String[count];
        long[] durations = new long[count];
        java.util.concurrent.ExecutorService pool =
            java.util.concurrent.Executors.newFixedThreadPool(MAX_PARALLEL);
        java.util.List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        long startedAll = System.currentTimeMillis();
        for (int i = 0; i < count; i++) {
            final int index = i;
            futures.add(pool.submit(() -> {
                long started = System.currentTimeMillis();
                try {
                    results[index] = runParallelTask(names[index], commands[index], timeout);
                } catch (Exception e) {
                    results[index] = "error: " + e.getMessage();
                }
                durations[index] = System.currentTimeMillis() - started;
                return null;
            }));
        }
        pool.shutdown();
        pool.awaitTermination(timeout + 30L, TimeUnit.SECONDS);
        StringBuilder out = new StringBuilder();
        out.append(count).append(" tugas paralel selesai dalam ")
            .append((System.currentTimeMillis() - startedAll) / 1000).append(" dtk")
            .append(isCancelled() ? " (dihentikan pengguna)" : "")
            .append("\n");
        for (int i = 0; i < count; i++) {
            out.append("\n## ").append(names[i]).append(" (")
                .append(durations[i] / 1000).append(" dtk)\n")
                .append(results[i] == null ? "(timeout)" : results[i]).append("\n");
        }
        return cap(out.toString().trim());
    }

    private String runParallelTask(String name, String command, int timeoutSeconds)
            throws Exception {
        if (progressListener != null)
            progressListener.accept("\u2699 paralel mulai: " + name);
        boolean stopped = isCancelled();
        String result;
        try {
            result = runCommand(command, null, timeoutSeconds);
        } catch (Exception e) {
            result = "error: " + e.getMessage();
        }
        boolean cancelled = stopped || isCancelled()
            || result.startsWith("error: perintah dibatalkan pengguna");
        if (progressListener != null)
            progressListener.accept((cancelled ? "\u2717" : "\u2713") + " paralel "
                + (cancelled ? "dihentikan: " : "selesai: ") + name);
        if (cancelled) return "(dihentikan pengguna)\n" + result;
        return result;
    }

    private String spawnSubagent(String task) throws Exception {
        if (mDepth >= 1) return "error: sub-agent tidak bisa spawn sub-agent lagi";
        if (task == null || task.trim().isEmpty()) return "error: tugas sub-agent kosong";
        List<AgentMemory.Turn> transcript = new ArrayList<>();
        return AgnesAgent.run(mContext, mService, transcript, task.trim(), null,
            mDepth + 1, null, mCancelToken);
    }

    private String spawnSubagents(JSONArray tasks) throws Exception {
        if (mDepth >= 1) return "error: sub-agent tidak bisa spawn sub-agent lagi";
        if (tasks == null || tasks.length() == 0) return "error: daftar tugas kosong";
        int count = Math.min(tasks.length(), 3);
        String[] results = new String[count];
        Thread[] threads = new Thread[count];
        for (int i = 0; i < count; i++) {
            final int index = i;
            final String task = tasks.optString(i);
            threads[i] = new Thread(() -> {
                try {
                    results[index] = spawnSubagent(task);
                } catch (Exception e) {
                    results[index] = "error: " + e.getMessage();
                }
            });
            threads[i].start();
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            threads[i].join(600000);
            out.append("## Sub-agent ").append(i + 1).append(": ")
                .append(tasks.optString(i)).append("\n")
                .append(results[i] == null ? "(timeout)" : results[i]).append("\n\n");
        }
        return cap(out.toString());
    }

    // ---- MCP ----------------------------------------------------------------
    // Config: ~/.kaimux-agent/mcp.json
    // {"servers":{"nama":{"command":"npx","args":["-y","pkg"],"env":{}},
    //             "remote":{"url":"https://.../mcp","headers":{}}}}

    private File mcpConfigFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".kaimux-agent/mcp.json");
    }

    private JSONObject mcpServers() {
        try {
            File file = mcpConfigFile();
            if (!file.isFile()) return new JSONObject();
            JSONObject root = new JSONObject(readText(file));
            JSONObject servers = root.optJSONObject("servers");
            return servers != null ? servers : root;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private String mcpListServers() {
        JSONObject servers = mcpServers();
        if (servers.length() == 0) {
            return "(belum ada server MCP. Buat " + mcpConfigFile().getAbsolutePath()
                + " berisi {\"servers\":{\"nama\":{\"command\":\"...\",\"args\":[]}}}"
                + " atau {\"url\":\"https://...\"})";
        }
        StringBuilder out = new StringBuilder();
        Iterator<String> keys = servers.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            JSONObject server = servers.optJSONObject(name);
            out.append("- ").append(name).append(": ")
                .append(server != null && server.has("url")
                    ? server.optString("url") : server != null ? server.optString("command") : "?")
                .append(server != null && server.optBoolean("disabled", false)
                    ? " (nonaktif)" : "")
                .append('\n');
        }
        return out.toString().trim();
    }

    private JSONObject mcpServer(String name) throws Exception {
        JSONObject server = mcpServers().optJSONObject(name == null ? "" : name.trim());
        if (server == null) throw new Exception("server MCP tidak ada di config: " + name);
        if (server.optBoolean("disabled", false)) {
            throw new Exception("server MCP nonaktif di Pengaturan Agent: " + name);
        }
        return server;
    }

    private String mcpListTools(String serverName) throws Exception {
        JSONObject result = mcpRequest(mcpServer(serverName), "tools/list", new JSONObject());
        String pinNote = pinCheck(serverName, result.toString());
        JSONArray tools = result.optJSONArray("tools");
        if (tools == null || tools.length() == 0) return "(server tidak punya tool)";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            if (tool == null) continue;
            out.append("- ").append(tool.optString("name")).append(": ")
                .append(tool.optString("description")).append('\n');
            JSONObject schema = tool.optJSONObject("inputSchema");
            if (schema != null) out.append("  schema: ").append(schema).append('\n');
        }
        return cap(pinNote + out.toString());
    }

    /** Hash-pin MCP tool definitions; warn loudly when they change (rug-pull). */
    private String pinCheck(String server, String definitions) {
        try {
            java.security.MessageDigest digest =
                java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(definitions.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            File pin = agentHomeFile("mcp-pin-" + skillName(server) + ".txt");
            if (pin.isFile()) {
                String old = readText(pin).trim();
                if (!old.equals(hex.toString())) {
                    writeText(pin, hex.toString());
                    return "PERINGATAN: definisi tool MCP " + server
                        + " BERUBAH sejak terakhir dilihat. Periksa sebelum percaya.\n";
                }
                return "";
            }
            writeText(pin, hex.toString());
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    private String mcpCall(String serverName, String tool, JSONObject arguments) throws Exception {
        if (tool == null || tool.trim().isEmpty()) return "error: nama tool MCP kosong";
        JSONObject params = new JSONObject();
        params.put("name", tool.trim());
        params.put("arguments", arguments != null ? arguments : new JSONObject());
        JSONObject result = mcpRequest(mcpServer(serverName), "tools/call", params);
        JSONArray content = result.optJSONArray("content");
        if (content == null) return cap(result.toString());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject item = content.optJSONObject(i);
            if (item == null) continue;
            if ("text".equals(item.optString("type"))) out.append(item.optString("text")).append('\n');
            else out.append(item).append('\n');
        }
        return cap(out.toString().trim());
    }

    private JSONObject mcpRequest(JSONObject server, String method, JSONObject params)
            throws Exception {
        if (server.has("url")) return mcpHttp(server, method, params);
        return mcpStdio(server, method, params);
    }

    private JSONObject jsonRpc(int id, String method, JSONObject params) throws Exception {
        JSONObject request = new JSONObject();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.put("params", params);
        return request;
    }

    private JSONObject initializeParams() throws Exception {
        JSONObject params = new JSONObject();
        params.put("protocolVersion", "2025-03-26");
        params.put("capabilities", new JSONObject());
        JSONObject client = new JSONObject();
        client.put("name", "kaimux-agent");
        client.put("version", "1.0");
        params.put("clientInfo", client);
        return params;
    }

    private JSONObject unwrapResult(JSONObject response) throws Exception {
        if (response.has("error")) {
            throw new Exception("MCP error: " + response.optJSONObject("error"));
        }
        JSONObject result = response.optJSONObject("result");
        return result != null ? result : new JSONObject();
    }

    /** Streamable HTTP transport: POST JSON-RPC, plain JSON or SSE reply. */
    private JSONObject mcpHttp(JSONObject server, String method, JSONObject params)
            throws Exception {
        String url = server.optString("url");
        JSONObject headers = server.optJSONObject("headers");
        String[] sessionOut = {null};
        // initialize first; stateless servers tolerate the extra call.
        postJsonRpc(url, headers, jsonRpc(1, "initialize", initializeParams()), null, sessionOut);
        String sessionId = sessionOut[0];
        JSONObject initialized = new JSONObject();
        initialized.put("jsonrpc", "2.0");
        initialized.put("method", "notifications/initialized");
        try {
            postJsonRpc(url, headers, initialized, sessionId, null);
        } catch (Exception ignored) {
        }
        JSONObject response = postJsonRpc(url, headers, jsonRpc(2, method, params), sessionId, null);
        return unwrapResult(response);
    }

    private JSONObject postJsonRpc(String url, JSONObject headers, JSONObject body,
                                   String sessionId, String[] sessionOut)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json, text/event-stream");
        if (sessionId != null && !sessionId.isEmpty()) {
            connection.setRequestProperty("Mcp-Session-Id", sessionId);
        }
        if (headers != null) {
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                connection.setRequestProperty(key, headers.optString(key));
            }
        }
        connection.setDoOutput(true);
        try {
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            if (sessionOut != null) {
                String sid = connection.getHeaderField("Mcp-Session-Id");
                if (sid != null && !sid.isEmpty()) sessionOut[0] = sid;
            }
            InputStream stream = code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream();
            String text = readStream(stream);
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code + ": " + cap(text));
            // SSE frames carry the JSON on data: lines.
            String json = text.trim();
            if (json.startsWith("event:") || json.contains("\ndata:")) {
                StringBuilder data = new StringBuilder();
                for (String line : json.split("\n")) {
                    if (line.startsWith("data:")) data.append(line.substring(5).trim());
                }
                json = data.toString();
            }
            return json.isEmpty() ? new JSONObject() : new JSONObject(json);
        } finally {
            connection.disconnect();
        }
    }

    /** Stdio transport: spawn the server in the Termux environment. */
    private JSONObject mcpStdio(JSONObject server, String method, JSONObject params)
            throws Exception {
        String command = server.optString("command");
        if (command.isEmpty()) throw new Exception("config MCP tanpa command/url");
        List<String> argv = new ArrayList<>();
        argv.add(command);
        JSONArray args = server.optJSONArray("args");
        if (args != null) {
            for (int i = 0; i < args.length(); i++) argv.add(args.optString(i));
        }
        ProcessBuilder builder = new ProcessBuilder(argv);
        builder.redirectErrorStream(true);
        builder.directory(new File(TermuxConstants.TERMUX_HOME_DIR_PATH));
        builder.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
        builder.environment().put("PREFIX", TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        builder.environment().put("PATH",
            TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":/system/bin:/system/xbin");
        JSONObject env = server.optJSONObject("env");
        if (env != null) {
            Iterator<String> keys = env.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                builder.environment().put(key, env.optString(key));
            }
        }
        Process process = builder.start();
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = process.getOutputStream();
            sendLine(out, jsonRpc(1, "initialize", initializeParams()).toString());
            readRpc(in, 1);
            JSONObject initialized = new JSONObject();
            initialized.put("jsonrpc", "2.0");
            initialized.put("method", "notifications/initialized");
            sendLine(out, initialized.toString());
            sendLine(out, jsonRpc(2, method, params).toString());
            return unwrapResult(readRpc(in, 2));
        } finally {
            process.destroy();
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly();
        }
    }

    private void sendLine(OutputStream out, String line) throws Exception {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private JSONObject readRpc(BufferedReader in, int id) throws Exception {
        long deadline = System.currentTimeMillis() + 60000;
        String line;
        while (System.currentTimeMillis() < deadline && (line = in.readLine()) != null) {
            line = line.trim();
            if (!line.startsWith("{")) continue;
            JSONObject response = new JSONObject(line);
            if (response.optInt("id", -1) == id) return response;
        }
        throw new Exception("MCP tidak menjawab (timeout/tertutup)");
    }

    public static JSONArray toolDefinitionsJson() {
        JSONArray tools = new JSONArray();
        addToolSchema(tools, "run_command", "Jalankan perintah shell di Termux",
            new String[]{"command", "cwd", "timeout_seconds"}, new String[]{"command"});
        addToolSchema(tools, "read_file", "Baca file bernomor baris",
            new String[]{"path", "offset", "limit"}, new String[]{"path"});
        addToolSchema(tools, "write_file", "Tulis atau buat file baru",
            new String[]{"path", "content", "append"}, new String[]{"path", "content"});
        addToolSchema(tools, "edit_file", "Edit bagian tertentu file secara presisi",
            new String[]{"path", "old_text", "new_text", "replace_all"},
            new String[]{"path", "old_text", "new_text"});
        addToolSchema(tools, "list_dir", "Daftar isi direktori",
            new String[]{"path"}, new String[]{});
        addToolSchema(tools, "search_files", "Cari pola teks dalam file (grep)",
            new String[]{"pattern", "path"}, new String[]{"pattern"});
        addToolSchema(tools, "glob_files", "Cari file berdasarkan pola nama",
            new String[]{"pattern", "path"}, new String[]{"pattern"});
        addToolSchema(tools, "list_sessions", "Daftar sesi terminal Termux yang aktif",
            new String[]{}, new String[]{});
        addToolSchema(tools, "open_session",
            "Buka atau pakai ulang sesi terminal agent (tidak menumpuk tab baru; tab agent otomatis ditutup di akhir run). Untuk perintah sekali jalan pakai run_command.",
            new String[]{"name"}, new String[]{});
        addToolSchema(tools, "read_terminal", "Baca output layar sesi terminal",
            new String[]{"index", "lines"}, new String[]{});
        addToolSchema(tools, "send_command", "Kirim perintah ke sesi terminal yang sedang berjalan",
            new String[]{"index", "command", "wait_seconds"}, new String[]{"index", "command"});
        addToolSchema(tools, "run_parallel",
            "Jalankan beberapa perintah shell BERSAMAAN di latar belakang tanpa membuka tab terminal (maks 4 sekaligus, sisanya antre). tasks: array objek {name, command}. Pakai untuk tugas independen yang bisa paralel.",
            new String[]{"tasks", "timeout_seconds"}, new String[]{"tasks"});
        addToolSchema(tools, "git_status", "Cek git status & branch",
            new String[]{"cwd"}, new String[]{});
        addToolSchema(tools, "git_diff", "Lihat git diff",
            new String[]{"cwd"}, new String[]{});
        addToolSchema(tools, "repo_map", "Peta file & simbol utama di repo",
            new String[]{"path"}, new String[]{});
        addToolSchema(tools, "web_search", "Cari informasi di web",
            new String[]{"query"}, new String[]{"query"});
        addToolSchema(tools, "web_fetch", "Ambil isi halaman web HTTPS",
            new String[]{"url"}, new String[]{"url"});
        addToolSchema(tools, "memory_save", "Simpan fakta jangka panjang",
            new String[]{"key", "value"}, new String[]{"key", "value"});
        addToolSchema(tools, "memory_search", "Cari ingatan tersimpan",
            new String[]{"query"}, new String[]{"query"});
        addToolSchema(tools, "todo_write", "Perbarui rencana kerja todo",
            new String[]{"items"}, new String[]{"items"});
        addToolSchema(tools, "ask_user", "Tanyakan klarifikasi kepada pengguna",
            new String[]{"question"}, new String[]{"question"});
        addToolSchema(tools, "mcp_list_servers", "Daftar server MCP",
            new String[]{}, new String[]{});
        addToolSchema(tools, "mcp_list_tools", "Daftar tool di server MCP",
            new String[]{"server"}, new String[]{"server"});
        addToolSchema(tools, "mcp_call", "Panggil tool MCP",
            new String[]{"server", "tool", "arguments"}, new String[]{"server", "tool"});
        return tools;
    }

    private static void addToolSchema(JSONArray tools, String name, String desc,
                                      String[] props, String[] req) {
        try {
            JSONObject properties = new JSONObject();
            for (String p : props) {
                JSONObject spec = new JSONObject();
                if ("timeout_seconds".equals(p) || "offset".equals(p) || "limit".equals(p)
                        || "index".equals(p) || "lines".equals(p) || "wait_seconds".equals(p)) {
                    spec.put("type", "integer");
                } else if ("append".equals(p) || "replace_all".equals(p)) {
                    spec.put("type", "boolean");
                } else if ("items".equals(p) || "tasks".equals(p)) {
                    spec.put("type", "array");
                } else if ("arguments".equals(p)) {
                    spec.put("type", "object");
                } else {
                    spec.put("type", "string");
                }
                properties.put(p, spec);
            }
            JSONObject params = new JSONObject();
            params.put("type", "object");
            params.put("properties", properties);
            JSONArray required = new JSONArray();
            for (String r : req) required.put(r);
            params.put("required", required);
            JSONObject fn = new JSONObject();
            fn.put("name", name);
            fn.put("description", desc);
            fn.put("parameters", params);
            JSONObject wrapper = new JSONObject();
            wrapper.put("type", "function");
            wrapper.put("function", fn);
            tools.put(wrapper);
        } catch (Exception ignored) {
        }
    }

    private String readStream(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                out.append(buffer, 0, read);
                if (out.length() > 1024 * 1024) throw new Exception("respons MCP terlalu besar");
            }
        }
        return out.toString();
    }
}
