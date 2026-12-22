package com.termux.app.home;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.termux.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Crash/bug reports straight to Adit (Kaii 2026-12-19: "crash atau nemu bug
 * langsung ke send ke elu").
 *
 * Channel: GitHub Issues on the public Shikytemo/kaimux repo, sent with the
 * GitHub token already logged in inside the app (GitHubAuth). No secret is
 * embedded in the APK. Because the repo is public, every report is redacted
 * before it is queued: tokens, API keys, passwords and home paths are masked,
 * and chat/file/vault contents are never included.
 *
 * Crashes are queued persistently by an uncaught-exception handler wrapping
 * the existing Termux crash handler, then flushed on next app start (or on
 * demand). Offline / not logged in: the report stays queued, honestly shown
 * in Setelan/Log, with copy/share as a manual fallback.
 */
public final class CrashReporter {

    private static final String PREFS = "kaimux_crash_report";
    private static final String KEY_AUTO = "auto_send";
    private static final String KEY_QUEUE = "queue_json";
    private static final String KEY_SENT_HASHES = "sent_hashes";
    private static final String KEY_LAST_URL = "last_issue_url";
    private static final String KEY_LAST_SENT_AT = "last_sent_at";
    private static final String KEY_LAST_ATTEMPT_AT = "last_attempt_at";
    private static final String KEY_FAIL_COUNT = "fail_count";

    static final String REPO = "Shikytemo/kaimux";
    static final int MAX_QUEUE = 20;
    private static final int MAX_BODY_CHARS = 24000;
    private static final int MAX_LOG_CHARS = 6000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean FLUSHING = new AtomicBoolean(false);
    private static volatile boolean handlerInstalled = false;

    private CrashReporter() {}

    public interface FlushCallback {
        /** sent>0 means issues were created; message is user-facing, honest. */
        void onDone(int sent, int remaining, String lastUrl, String message);
    }

    // ---- settings / status -------------------------------------------------

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean autoSendEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO, true);
    }

    public static void setAutoSendEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO, enabled).apply();
    }

    public static int pendingCount(Context context) {
        return loadQueue(context).size();
    }

    public static String lastIssueUrl(Context context) {
        String url = prefs(context).getString(KEY_LAST_URL, "");
        return url != null && url.startsWith("https://github.com/") ? url : "";
    }

    /** One-line honest status for Setelan/Log. */
    public static String statusText(Context context) {
        int pending = pendingCount(context);
        if (pending > 0) {
            if (!GitHubAuth.isConnected(context)) {
                return pending + " laporan menunggu — login GitHub dulu";
            }
            return pending + " laporan menunggu terkirim";
        }
        String url = lastIssueUrl(context);
        if (!url.isEmpty()) return "Laporan terakhir terkirim ke Adit";
        return autoSendEnabled(context)
            ? "Crash terkirim otomatis ke Adit"
            : "Kirim otomatis mati — laporan diantrekan";
    }

    // ---- redaction (repo is public!) ---------------------------------------

    /** Masks secrets and private paths. Applied to everything before queueing. */
    public static String redact(String text) {
        if (text == null) return "";
        String out = text;
        // GitHub tokens: ghp_/gho_/ghu_/ghs_/ghr_ and fine-grained PATs.
        out = out.replaceAll("gh[pousr]_[A-Za-z0-9]{16,}", "gh*_•••");
        out = out.replaceAll("github_pat_[A-Za-z0-9_]{16,}", "github_pat_•••");
        // OpenAI/Anthropic-style and generic sk- keys.
        out = out.replaceAll("sk-(ant-)?[A-Za-z0-9_\\-]{16,}", "sk-•••");
        // Bearer / Basic credentials.
        out = out.replaceAll("(?i)(bearer|basic)\\s+[A-Za-z0-9._\\-+/=]{8,}", "$1 •••");
        // key=value / key: value secrets.
        out = out.replaceAll(
            "(?i)(password|passwd|api[_-]?key|secret|token|authorization|x-api-key)"
                + "(\\s*[:=]\\s*)\\S+", "$1$2•••");
        // Credentials embedded in URLs: https://user:pass@host
        out = out.replaceAll("(?i)(https?://)[^/@\\s:]+:[^/@\\s]+@", "$1•••@");
        // Private app home paths -> ~ (stack traces keep their shape).
        out = out.replaceAll("/data/(data|user/\\d+)/com\\.kaimux/files/home", "~");
        out = out.replaceAll("/data/(data|user/\\d+)/com\\.termux/files/home", "~");
        // Email addresses.
        out = out.replaceAll("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}",
            "•••@•••");
        return out;
    }

    // ---- system noise filter ------------------------------------------------

    /**
     * Framework/vendor chatter that floods this process's logcat on real
     * phones and is never an app bug (Kaii 2026-12-19, issues #5/#6:
     * "140 baris bug" / "49 bug" in Log Sistem were almost entirely these
     * tags — buffer queues, input transport, autofill, IME, scroll
     * identification; issue #7 added Transsion vendor Tran* tags and
     * codec setup chatter). Shared by LogActivity (display) and captureLogTail
     * (reports) so both agree on what counts as a bug line.
     * Exceptions, FATAL and AndroidRuntime are never hidden.
     */
    public static boolean isSystemNoise(String tag, String message) {
        if (tag == null) return false;
        String svc = tag.trim();
        String msg = message == null ? "" : message;
        if ("AndroidRuntime".equals(svc) || msg.contains("FATAL")) {
            return false;
        }
        // Transsion/Infinix vendor tags (Kaii 2026-12-19, issue #7 on
        // 643806c: "56baris error" was TranClassInfo stack lines for a
        // missing com.transsion class plus TranChoreographerImpl
        // skippedFrames at level E). Vendor stack traces mention
        // Exception, so this must run before the exception guard below;
        // anything naming our own package is never hidden.
        if (svc.startsWith("Tran")) {
            return !msg.contains("com.kaimux") && !msg.contains("com.termux");
        }
        if (msg.contains("Exception") || msg.contains("Throwable")) {
            return false;
        }
        switch (svc) {
            case "BLASTBufferQueue":
            case "BufferQueueConsumer":
            case "BufferQueueProducer":
            case "InputTransport":
            case "InputEventReceiver":
            case "ViewRootImpl":
            case "AutofillManager":
            case "WindowOnBackDispatcher":
            case "ImeBackDispatcher":
            case "InputMethodManager":
            case "ImeTracker":
            case "InsetsController":
            case "ScrollIdentify":
            case "config_debug":
            case "OpenGLRenderer":
            case "TranChoreographer":
            case "GraphicBufferAllocator":
            case "AHardwareBuffer":
            case "cutils-trace":
            case "libEGL":
            case "SettingsProviderUtils":
            case "BufferPoolAccessor2.0":
            case "CompatibilityChangeReporter":
            case "DMABUFHEAPS":
            case "hw-BpHwBinder":
                return true;
            // Codec setup chatter from issue #7; real decode failures
            // carry different messages and stay visible.
            case "Codec2Client":
                return msg.contains("query -- param skipped")
                    || msg.contains("Available Codec2 services");
            case "CCodecConfig":
                return msg.contains("query failed");
            case "CCodec":
                return msg.contains("setting up") || msg.contains("Created component");
            case "CCodecBufferChannel":
                return msg.contains("Created output block pool");
            case "SoundPool":
                return msg.contains("native_release");
            case "Choreographer":
                return msg.toLowerCase(Locale.US).contains("skipped");
            case "View":
                return msg.contains("assignParent");
            default:
                return svc.startsWith("VRI[") || svc.startsWith("DecorView");
        }
    }

    /**
     * Drops system-noise lines from a raw logcat tail (threadtime or time
     * format). Honest when everything was noise: says so with the count
     * instead of attaching dozens of framework lines as if they were bugs.
     */
    static String filterNoiseLines(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        StringBuilder kept = new StringBuilder();
        int hidden = 0;
        // A logcat message can itself contain newlines, so only its first
        // line carries a timestamp and tag. Continuation lines belong to the
        // entry above them: when that entry was noise they are hidden too
        // (issues #5/#6 leaked fragments like "xy@251ed78" and
        // "s=falsecallback=..." after filtered Transsion/framework lines).
        boolean lastNoise = false;
        for (String line : raw.split("\n")) {
            if (line.trim().isEmpty()) continue;
            if (line.startsWith("--------- beginning of")) continue;
            String tag = null;
            String msg = line;
            // threadtime: MM-DD HH:MM:SS.mmm PID TID LEVEL TAG: message
            java.util.regex.Matcher threadtime = java.util.regex.Pattern.compile(
                "^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+\\s+\\d+\\s+\\d+\\s+[VDIWEF]\\s+([^:]+):\\s?(.*)$")
                .matcher(line);
            // time: MM-DD HH:MM:SS.mmm LEVEL/TAG(PID): message
            java.util.regex.Matcher time = java.util.regex.Pattern.compile(
                "^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+\\s+[VDIWEF]/([^(:]+)(?:\\(\\s*\\d+\\))?:\\s?(.*)$")
                .matcher(line);
            if (threadtime.matches()) {
                tag = threadtime.group(1);
                msg = threadtime.group(2);
            } else if (time.matches()) {
                tag = time.group(1);
                msg = time.group(2);
            }
            if (tag != null) {
                lastNoise = isSystemNoise(tag, msg);
                if (lastNoise) hidden++;
                else kept.append(line).append('\n');
            } else if (lastNoise) {
                hidden++;
            } else {
                kept.append(line).append('\n');
            }
        }
        if (kept.length() == 0 && hidden > 0) {
            return "(" + hidden + " baris noise sistem disaring"
                + " — tidak ada baris error aplikasi di ekor log)";
        }
        if (hidden > 0) {
            kept.append("(").append(hidden)
                .append(" baris noise sistem disaring)\n");
        }
        return kept.toString().trim();
    }

    // ---- dedupe ------------------------------------------------------------

    /** Hash of exception class + top app frame: same crash, one issue. */
    public static String dedupeHash(String exceptionClass, String stackTrace) {
        String frame = "";
        if (stackTrace != null) {
            String first = "";
            for (String line : stackTrace.split("\n")) {
                String trimmed = line.trim();
                if (!trimmed.startsWith("at ")) continue;
                if (first.isEmpty()) first = trimmed;
                if (trimmed.contains("com.termux.") || trimmed.contains("com.kaimux.")) {
                    frame = trimmed;
                    break;
                }
            }
            if (frame.isEmpty()) frame = first;
            // Line numbers shift between builds; same crash site, same hash.
            frame = frame.replaceAll(":\\d+\\)", ")");
        }
        return sha16((exceptionClass == null ? "" : exceptionClass) + "|" + frame);
    }

    static String sha16(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format(Locale.US, "%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }

    // ---- report building ---------------------------------------------------

    static String versionTag(Context context) {
        String version = "0.118.0";
        try {
            String v = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0).versionName;
            if (v != null && !v.isEmpty()) version = v;
        } catch (Exception ignored) {
        }
        String sha = BuildConfig.KAIMUX_GIT_SHA == null ? "" : BuildConfig.KAIMUX_GIT_SHA.trim();
        return sha.isEmpty() || "dev".equals(sha) ? version : version + "+" + sha;
    }

    private static String deviceLine() {
        return Build.MANUFACTURER + " " + Build.MODEL
            + " · Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")";
    }

    private static String nowText() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(new Date());
    }

    static String crashTitle(String exceptionSimpleName, String versionTag) {
        return "[Crash] " + exceptionSimpleName + " @ " + versionTag;
    }

    static String bugTitle(String summary) {
        String clean = summary == null ? "" : summary.replaceAll("\\s+", " ").trim();
        if (clean.length() > 80) clean = clean.substring(0, 80).trim() + "…";
        return "[Bug] " + (clean.isEmpty() ? "Laporan bug" : clean);
    }

    static String buildBody(String kind, String detail, String versionTag,
                            String device, String time, String logTail) {
        StringBuilder body = new StringBuilder();
        body.append("Laporan ").append("crash".equals(kind) ? "crash otomatis" : "bug")
            .append(" dari aplikasi Kaimux untuk Adit.\n\n");
        body.append("- Waktu: ").append(time).append("\n");
        body.append("- Versi: ").append(versionTag).append("\n");
        body.append("- Perangkat: ").append(device).append("\n\n");
        body.append("crash".equals(kind) ? "## Stack trace\n\n```\n" : "## Deskripsi\n\n");
        body.append(detail == null ? "" : detail);
        if ("crash".equals(kind)) body.append("\n```\n");
        if (logTail != null && !logTail.trim().isEmpty()) {
            body.append("\n## Ekor log aplikasi (teredaksi)\n\n```\n")
                .append(logTail.trim()).append("\n```\n");
        }
        body.append("\n_Teredaksi otomatis: tanpa kunci, isi chat, atau isi file._\n");
        String out = body.toString();
        if (out.length() > MAX_BODY_CHARS) {
            out = out.substring(0, MAX_BODY_CHARS) + "\n…(dipotong)\n";
        }
        return out;
    }

    /**
     * Last lines of this process's logcat, system noise filtered out,
     * redacted and capped. Reads deeper than before (400 lines) because
     * most of a real phone's tail is framework chatter (issues #5/#6).
     */
    static String captureLogTail() {
        try {
            Process process = new ProcessBuilder(
                "logcat", "-d", "-t", "400", "--pid=" + android.os.Process.myPid())
                .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line).append('\n');
            }
            process.destroy();
            String tail = redact(filterNoiseLines(sb.toString()));
            if (tail.length() > MAX_LOG_CHARS) {
                tail = tail.substring(tail.length() - MAX_LOG_CHARS);
                // Drop the partial first line left by the cut.
                int nl = tail.indexOf('\n');
                if (nl >= 0) tail = tail.substring(nl + 1);
            }
            return tail;
        } catch (Exception e) {
            return "";
        }
    }

    // ---- queue -------------------------------------------------------------

    private static synchronized List<JSONObject> loadQueue(Context context) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(context).getString(KEY_QUEUE, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null) out.add(item);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void saveQueue(Context context, List<JSONObject> queue) {
        JSONArray arr = new JSONArray();
        for (JSONObject item : queue) arr.put(item);
        // commit(): a crash report must survive the process dying right after.
        prefs(context).edit().putString(KEY_QUEUE, arr.toString()).commit();
    }

    private static synchronized boolean hashKnown(Context context, String hash) {
        String sent = prefs(context).getString(KEY_SENT_HASHES, "");
        if (sent != null) {
            for (String h : sent.split(",")) if (h.equals(hash)) return true;
        }
        for (JSONObject item : loadQueue(context)) {
            if (hash.equals(item.optString("hash"))) return true;
        }
        return false;
    }

    private static synchronized void rememberSentHash(Context context, String hash) {
        String sent = prefs(context).getString(KEY_SENT_HASHES, "");
        List<String> hashes = new ArrayList<>();
        if (sent != null && !sent.isEmpty()) {
            for (String h : sent.split(",")) if (!h.isEmpty()) hashes.add(h);
        }
        if (!hashes.contains(hash)) hashes.add(hash);
        while (hashes.size() > 100) hashes.remove(0);
        prefs(context).edit()
            .putString(KEY_SENT_HASHES, android.text.TextUtils.join(",", hashes)).apply();
    }

    /** Adds to the queue unless this exact crash/bug is already queued/sent. */
    static synchronized boolean enqueue(Context context, String kind, String title,
                                        String body, String hash) {
        if (hashKnown(context, hash)) return false;
        List<JSONObject> queue = loadQueue(context);
        try {
            JSONObject item = new JSONObject();
            item.put("kind", kind);
            item.put("title", redact(title));
            item.put("body", redact(body));
            item.put("hash", hash);
            item.put("created_at", System.currentTimeMillis());
            queue.add(item);
        } catch (Exception e) {
            return false;
        }
        while (queue.size() > MAX_QUEUE) queue.remove(0);
        saveQueue(context, queue);
        return true;
    }

    /** Queues a crash report. Returns true when a new report was queued. */
    public static boolean enqueueCrash(Context context, Throwable throwable) {
        if (throwable == null) return false;
        StringWriter sw = new StringWriter();
        throwable.printStackTrace(new PrintWriter(sw));
        String stack = redact(sw.toString());
        if (stack.length() > 12000) stack = stack.substring(0, 12000) + "\n…(dipotong)";
        String hash = dedupeHash(throwable.getClass().getName(), stack);
        String title = crashTitle(throwable.getClass().getSimpleName(), versionTag(context));
        String body = buildBody("crash", stack, versionTag(context), deviceLine(),
            nowText(), captureLogTail());
        return enqueue(context, "crash", title, body, hash);
    }

    /** Queues a manual bug report (log tail captured on a background thread). */
    public static void enqueueBugAsync(Context context, String summary, String description,
                                       FlushCallback callback) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            String detail = redact((description == null || description.trim().isEmpty())
                ? summary : description.trim());
            String hash = sha16("bug|" + bugTitle(summary).toLowerCase(Locale.US));
            String body = buildBody("bug", detail, versionTag(app), deviceLine(),
                nowText(), captureLogTail());
            boolean queued = enqueue(app, "bug", bugTitle(summary), body, hash);
            if (!queued) {
                MAIN.post(() -> callback.onDone(0, pendingCount(app), lastIssueUrl(app),
                    "Bug yang sama sudah ada di antrean/terkirim"));
                return;
            }
            // Manual report: send right away when logged in, whatever the
            // auto-send toggle says — Kaii pressed the button himself.
            flushAsync(app, true, callback);
        }, "kaimux-bug-report").start();
    }

    // ---- crash handler -----------------------------------------------------

    /**
     * Wraps the existing default handler (TermuxCrashUtils): queue the report
     * first, then let the previous handler do its crash-log/notification work.
     */
    public static synchronized void installHandler(Context context) {
        if (handlerInstalled) return;
        handlerInstalled = true;
        Context app = context.getApplicationContext();
        Thread.UncaughtExceptionHandler previous =
            Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                enqueueCrash(app, throwable);
            } catch (Throwable ignored) {
                // Never mask the original crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    // ---- sending -----------------------------------------------------------

    private static long backoffMs(int failCount) {
        long base = 60_000L << Math.min(failCount, 5); // 1m, 2m, 4m … 32m
        return Math.min(base, 30L * 60_000L);
    }

    /**
     * Sends queued reports as GitHub issues. manual=false respects the
     * auto-send toggle and the retry backoff; manual=true (button press)
     * sends now. Without a GitHub login nothing is sent and the queue stays.
     */
    public static void flushAsync(Context context, boolean manual, FlushCallback callback) {
        Context app = context.getApplicationContext();
        if (!FLUSHING.compareAndSet(false, true)) {
            MAIN.post(() -> callback.onDone(0, pendingCount(app), lastIssueUrl(app),
                "Pengiriman laporan sedang berjalan"));
            return;
        }
        new Thread(() -> {
            int sent = 0;
            String message;
            try {
                List<JSONObject> queue = loadQueue(app);
                if (queue.isEmpty()) {
                    message = "Tidak ada laporan menunggu";
                } else if (!manual && !autoSendEnabled(app)) {
                    message = queue.size() + " laporan diantrekan (kirim otomatis mati)";
                } else if (!GitHubAuth.isConnected(app)) {
                    message = queue.size()
                        + " laporan menunggu — login GitHub untuk mengirim";
                } else if (!manual && System.currentTimeMillis()
                        - prefs(app).getLong(KEY_LAST_ATTEMPT_AT, 0)
                        < backoffMs(prefs(app).getInt(KEY_FAIL_COUNT, 0))) {
                    message = queue.size() + " laporan menunggu (jeda retry)";
                } else {
                    String token = GitHubAuth.getToken(app);
                    prefs(app).edit()
                        .putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis()).apply();
                    String error = null;
                    while (!queue.isEmpty()) {
                        JSONObject item = queue.get(0);
                        SendResult result = sendIssue(token, item);
                        if (result.url != null) {
                            queue.remove(0);
                            saveQueue(app, queue);
                            rememberSentHash(app, item.optString("hash"));
                            prefs(app).edit()
                                .putString(KEY_LAST_URL, result.url)
                                .putLong(KEY_LAST_SENT_AT, System.currentTimeMillis())
                                .putInt(KEY_FAIL_COUNT, 0).apply();
                            sent++;
                        } else {
                            error = result.error;
                            break; // keep the rest queued, retry later
                        }
                    }
                    if (error != null) {
                        int fails = prefs(app).getInt(KEY_FAIL_COUNT, 0) + 1;
                        prefs(app).edit().putInt(KEY_FAIL_COUNT, fails).apply();
                        message = sent > 0
                            ? sent + " laporan terkirim, sisanya gagal: " + error
                            : "Gagal mengirim laporan: " + error;
                    } else {
                        message = sent == 1
                            ? "Laporan terkirim ke Adit"
                            : sent + " laporan terkirim ke Adit";
                    }
                }
            } catch (Exception e) {
                message = "Gagal mengirim laporan: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } finally {
                FLUSHING.set(false);
            }
            int remaining = pendingCount(app);
            String url = lastIssueUrl(app);
            int sentFinal = sent;
            String messageFinal = message;
            MAIN.post(() -> callback.onDone(sentFinal, remaining, url, messageFinal));
        }, "kaimux-crash-flush").start();
    }

    private static final class SendResult {
        final String url;
        final String error;
        SendResult(String url, String error) { this.url = url; this.error = error; }
    }

    static JSONObject issuePayload(JSONObject item, boolean withLabels) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("title", item.optString("title"));
        payload.put("body", item.optString("body"));
        if (withLabels) {
            JSONArray labels = new JSONArray();
            labels.put("crash".equals(item.optString("kind")) ? "crash" : "bug");
            labels.put("auto-report");
            payload.put("labels", labels);
        }
        return payload;
    }

    private static SendResult sendIssue(String token, JSONObject item) {
        try {
            SendResult result = postIssue(token, issuePayload(item, true));
            // Labels may not exist on the repo yet: GitHub answers 422.
            // Retry without labels; the [Crash]/[Bug] title is the marker.
            if (result.url == null && "HTTP 422".equals(result.error)) {
                result = postIssue(token, issuePayload(item, false));
            }
            return result;
        } catch (Exception e) {
            return new SendResult(null, "tidak bisa menghubungi GitHub");
        }
    }

    private static SendResult postIssue(String token, JSONObject payload) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(
                "https://api.github.com/repos/" + REPO + "/issues").openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", "Kaimux");
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String response = readAll(stream);
            if (code == 201) {
                String url = new JSONObject(response).optString("html_url", "");
                return new SendResult(url.isEmpty() ? "https://github.com/" + REPO + "/issues"
                    : url, null);
            }
            if (code == 401 || code == 403) {
                return new SendResult(null, "login GitHub ditolak (HTTP " + code + ")");
            }
            return new SendResult(null, "HTTP " + code);
        } catch (Exception e) {
            return new SendResult(null, "tidak bisa menghubungi GitHub (offline?)");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    /** Plain-text of the whole queue, for copy/share fallback. */
    public static String queueAsText(Context context) {
        List<JSONObject> queue = loadQueue(context);
        if (queue.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (JSONObject item : queue) {
            sb.append(item.optString("title")).append("\n\n")
                .append(item.optString("body")).append("\n---\n");
        }
        return sb.toString();
    }

    // ---- UI helpers (glass dialogs, shared by Setelan + Log) ---------------

    /** "Lapor Bug ke Adit" dialog: summary + optional detail, real send. */
    public static void showBugDialog(Activity activity, Runnable onChanged) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);
        EditText summary = new EditText(activity);
        summary.setHint("Ringkasan bug, mis. Musik berhenti saat layar mati");
        summary.setSingleLine(true);
        EditText detail = new EditText(activity);
        detail.setHint("Detail (opsional): cara memunculkan bug ini");
        detail.setMinLines(3);
        layout.addView(summary);
        layout.addView(detail);
        KaimuxDialogs.builder(activity)
            .setTitle("Lapor Bug ke Adit")
            .setMessage("Terkirim sebagai issue GitHub " + REPO
                + " dengan versi, perangkat, dan ekor log teredaksi. "
                + "Tanpa kunci, isi chat, atau isi file.")
            .setView(layout)
            .setPositiveButton("Kirim", (d, w) -> {
                String text = summary.getText().toString().trim();
                if (text.isEmpty()) {
                    Toast.makeText(activity, "Isi ringkasan bug dulu",
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(activity, "Mengirim laporan bug…",
                    Toast.LENGTH_SHORT).show();
                enqueueBugAsync(activity, text, detail.getText().toString(),
                    (sent, remaining, url, message) -> {
                        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
                        if (onChanged != null) onChanged.run();
                    });
            })
            .setNegativeButton("Batal", null)
            .show();
    }

    /** Queue status dialog: send now / copy / share / open last issue. */
    public static void showQueueDialog(Activity activity, Runnable onChanged) {
        int pending = pendingCount(activity);
        String url = lastIssueUrl(activity);
        StringBuilder message = new StringBuilder();
        message.append(statusText(activity)).append(".\n\n");
        message.append("Yang dikirim: stack trace crash, versi app, model perangkat, "
            + "dan ekor log teredaksi. Tanpa kunci, isi chat, isi file, atau Brankas. "
            + "Repo ").append(REPO).append(" publik, jadi laporan terlihat publik.");
        if (!url.isEmpty()) message.append("\n\nTerakhir: ").append(url);
        List<String> actions = new ArrayList<>();
        if (pending > 0) {
            actions.add("Kirim sekarang");
            actions.add("Salin laporan");
            actions.add("Bagikan laporan");
        }
        if (!url.isEmpty()) actions.add("Buka laporan terakhir");
        // Custom view: AlertDialog message+items hides the actions below
        // the fold, and the fallback buttons must stay reachable.
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);
        android.widget.TextView messageView = new android.widget.TextView(activity);
        messageView.setText(message.toString());
        messageView.setTextSize(15);
        layout.addView(messageView);
        androidx.appcompat.app.AlertDialog dialog = KaimuxDialogs.builder(activity)
            .setTitle("Laporan ke Adit")
            .setView(layout)
            .setNegativeButton("Tutup", null)
            .create();
        for (String action : actions) {
            android.widget.TextView row = new android.widget.TextView(activity);
            row.setText(action);
            row.setTextSize(16);
            row.setPadding(0, pad * 2 / 3, 0, pad * 2 / 3);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if ("Kirim sekarang".equals(action)) {
                    Toast.makeText(activity, "Mengirim laporan…",
                        Toast.LENGTH_SHORT).show();
                    flushAsync(activity, true, (sent, remaining, lastUrl, msg) -> {
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                        if (onChanged != null) onChanged.run();
                    });
                } else if ("Salin laporan".equals(action)) {
                    ClipboardManager cm = (ClipboardManager) activity
                        .getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText(
                        "kaimux-laporan", queueAsText(activity)));
                    Toast.makeText(activity, "Laporan tersalin",
                        Toast.LENGTH_SHORT).show();
                } else if ("Bagikan laporan".equals(action)) {
                    Intent share = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Laporan Kaimux")
                        .putExtra(Intent.EXTRA_TEXT, queueAsText(activity));
                    activity.startActivity(Intent.createChooser(share, "Bagikan laporan"));
                } else if ("Buka laporan terakhir".equals(action)) {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                }
            });
            layout.addView(row);
        }
        dialog.show();
        KaimuxDialogs.glassify(dialog);
    }
}
