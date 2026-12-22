package com.termux.app.home;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified HTTP + SSE streaming client supporting OpenAI-compatible,
 * Anthropic Messages, and Google Gemini protocols, including native
 * function/tool calling and reasoning/thinking delta streams.
 */
public final class AiStreamClient {

    public interface StreamCallback {
        void onTextDelta(String delta);
        void onReasoningDelta(String delta);
    }

    public static final class ToolCall {
        public final String id;
        public final String name;
        public final JSONObject arguments;

        public ToolCall(String id, String name, JSONObject arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments == null ? new JSONObject() : arguments;
        }
    }

    public static final class Response {
        public String text = "";
        public String reasoning = "";
        public final List<ToolCall> toolCalls = new ArrayList<>();
    }

    /**
     * Request-scoped cooperative cancel signal. A token can be shared by an
     * agent run (streaming + tools + approval) or created for one standalone
     * request (overlay AI). Cancelling it also disconnects any in-flight HTTP
     * connection so a blocked SSE read returns promptly.
     */
    public static final class CancelToken {
        private volatile boolean mCancelled;
        private final java.util.Set<HttpURLConnection> mConnections =
            java.util.Collections.newSetFromMap(
                new java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>());

        public CancelToken() {}

        public void cancel() {
            mCancelled = true;
            for (HttpURLConnection conn : mConnections) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
            mConnections.clear();
        }

        public boolean isCancelled() {
            return mCancelled || Thread.currentThread().isInterrupted();
        }

        void attach(HttpURLConnection conn) {
            if (conn == null) return;
            if (mCancelled) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
                return;
            }
            mConnections.add(conn);
            if (mCancelled) {
                mConnections.remove(conn);
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }

        void detach(HttpURLConnection conn) {
            if (conn != null) mConnections.remove(conn);
        }
    }

    private AiStreamClient() {}

    private static boolean isCancelled(CancelToken token) {
        return (token != null && token.isCancelled())
            || Thread.currentThread().isInterrupted();
    }

    public static Response complete(AiProfile profile, JSONArray messages,
                                    JSONArray tools, StreamCallback callback) throws Exception {
        return complete(profile, messages, tools, callback, null);
    }

    public static Response complete(AiProfile profile, JSONArray messages,
                                    JSONArray tools, StreamCallback callback,
                                    CancelToken cancelToken) throws Exception {
        if (isCancelled(cancelToken)) {
            throw new java.util.concurrent.CancellationException("Dibatalkan");
        }
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                Response result = completeOnce(profile, messages, tools, callback, cancelToken);
                if (isCancelled(cancelToken)) {
                    throw new java.util.concurrent.CancellationException("Dibatalkan");
                }
                return result;
            } catch (Exception e) {
                last = e;
                if (isCancelled(cancelToken)) throw e;
                String msg = String.valueOf(e.getMessage()).toLowerCase();
                boolean retryable = e instanceof java.net.SocketTimeoutException
                    || msg.contains("http 429") || msg.contains("http 500")
                    || msg.contains("http 502") || msg.contains("http 503")
                    || msg.contains("timed out") || msg.contains("timeout");
                if (!retryable || attempt == 2) throw e;
                try {
                    Thread.sleep(1000L << attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
                if (isCancelled(cancelToken)) {
                    throw new java.util.concurrent.CancellationException("Dibatalkan");
                }
            }
        }
        throw last;
    }

    private static Response completeOnce(AiProfile profile, JSONArray messages,
                                        JSONArray tools, StreamCallback callback,
                                        CancelToken cancelToken) throws Exception {
        String proto = profile.protocol == null ? AiProfile.PROTO_OPENAI : profile.protocol;
        if (AiProfile.PROTO_ANTHROPIC.equals(proto)) {
            return callAnthropic(profile, messages, tools, callback, cancelToken);
        }
        if (AiProfile.PROTO_GEMINI.equals(proto)) {
            return callGemini(profile, messages, tools, callback, cancelToken);
        }
        return callOpenAi(profile, messages, tools, callback, cancelToken);
    }

    // ---- OpenAI-compatible ------------------------------------------------

    private static Response callOpenAi(AiProfile profile, JSONArray messages,
                                       JSONArray tools, StreamCallback callback,
                                       CancelToken cancelToken) throws Exception {
        String base = AiProviderStore.cleanBaseUrl(profile.baseUrl, profile.protocol);
        JSONObject body = new JSONObject();
        body.put("model", profile.model);
        body.put("messages", messages);
        body.put("temperature", profile.temperature);
        body.put("max_tokens", profile.maxTokens);
        boolean stream = profile.supportsStreaming && callback != null;
        if (stream) body.put("stream", true);
        if (profile.supportsTools && tools != null && tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }

        HttpURLConnection conn = openPost(base + "/chat/completions");
        if (profile.apiKey != null && !profile.apiKey.trim().isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + profile.apiKey.trim());
        }
        if (base.contains("openrouter.ai")) {
            conn.setRequestProperty("HTTP-Referer", "https://github.com/Shikytemo/kaimux");
            conn.setRequestProperty("X-Title", "Kaimux");
        }
        if (cancelToken != null) cancelToken.attach(conn);
        try {
            writeJson(conn, body);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw httpError(code, conn.getErrorStream());
            String ctype = String.valueOf(conn.getContentType()).toLowerCase();
            if (stream && ctype.contains("text/event-stream")) {
                return parseOpenAiSse(conn.getInputStream(), callback, cancelToken);
            }
            return parseOpenAiJson(readAll(conn.getInputStream(), cancelToken), callback);
        } finally {
            if (cancelToken != null) cancelToken.detach(conn);
            conn.disconnect();
        }
    }

    private static Response parseOpenAiJson(String raw, StreamCallback callback) throws Exception {
        Response res = new Response();
        JSONObject root = new JSONObject(raw);
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return res;
        JSONObject msg = choices.optJSONObject(0).optJSONObject("message");
        if (msg == null) return res;
        String reasoning = msg.optString("reasoning_content", "");
        if (!reasoning.isEmpty()) {
            res.reasoning = reasoning;
            if (callback != null) callback.onReasoningDelta(reasoning);
        }
        String content = msg.optString("content", "");
        if (!content.isEmpty() && !"null".equals(content)) {
            res.text = content;
            if (callback != null) callback.onTextDelta(content);
        }
        JSONArray calls = msg.optJSONArray("tool_calls");
        if (calls != null) {
            for (int i = 0; i < calls.length(); i++) {
                JSONObject tc = calls.optJSONObject(i);
                if (tc == null) continue;
                JSONObject fn = tc.optJSONObject("function");
                if (fn == null) continue;
                res.toolCalls.add(new ToolCall(
                    tc.optString("id", "call_" + i),
                    fn.optString("name"),
                    parseArgs(fn.optString("arguments", "{}"))));
            }
        }
        return res;
    }

    private static Response parseOpenAiSse(InputStream in, StreamCallback callback,
                                           CancelToken cancelToken) throws Exception {
        Response res = new Response();
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        Map<Integer, String[]> partialCalls = new LinkedHashMap<>();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (isCancelled(cancelToken)) break;
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.isEmpty() || "[DONE]".equals(payload)) break;
                JSONObject chunk;
                try {
                    chunk = new JSONObject(payload);
                } catch (Exception ignored) {
                    continue;
                }
                JSONArray choices = chunk.optJSONArray("choices");
                if (choices == null || choices.length() == 0) continue;
                JSONObject delta = choices.optJSONObject(0).optJSONObject("delta");
                if (delta == null) continue;

                String r = delta.optString("reasoning_content", "");
                if (!r.isEmpty() && !"null".equals(r)) {
                    reasonBuf.append(r);
                    if (callback != null) callback.onReasoningDelta(r);
                }
                String c = delta.optString("content", "");
                if (!c.isEmpty() && !"null".equals(c)) {
                    textBuf.append(c);
                    if (callback != null) callback.onTextDelta(c);
                }
                JSONArray tcs = delta.optJSONArray("tool_calls");
                if (tcs != null) {
                    for (int i = 0; i < tcs.length(); i++) {
                        JSONObject tc = tcs.optJSONObject(i);
                        if (tc == null) continue;
                        int idx = tc.optInt("index", i);
                        String[] entry = partialCalls.get(idx);
                        if (entry == null) {
                            entry = new String[]{"call_" + idx, "", ""};
                            partialCalls.put(idx, entry);
                        }
                        if (tc.has("id") && !tc.optString("id").isEmpty()) {
                            entry[0] = tc.optString("id");
                        }
                        JSONObject fn = tc.optJSONObject("function");
                        if (fn != null) {
                            if (fn.has("name")) entry[1] += fn.optString("name");
                            if (fn.has("arguments")) entry[2] += fn.optString("arguments");
                        }
                    }
                }
            }
        }
        res.text = textBuf.toString();
        res.reasoning = reasonBuf.toString();
        for (String[] entry : partialCalls.values()) {
            if (!entry[1].isEmpty()) {
                res.toolCalls.add(new ToolCall(entry[0], entry[1], parseArgs(entry[2])));
            }
        }
        return res;
    }

    // ---- Anthropic Messages -----------------------------------------------

    private static Response callAnthropic(AiProfile profile, JSONArray messages,
                                          JSONArray tools, StreamCallback callback,
                                          CancelToken cancelToken) throws Exception {
        String base = AiProviderStore.cleanBaseUrl(profile.baseUrl, profile.protocol);
        StringBuilder sys = new StringBuilder();
        JSONArray outMsgs = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role", "user");
            if ("system".equals(role)) {
                if (sys.length() > 0) sys.append("\n\n");
                sys.append(m.optString("content"));
            } else {
                JSONObject item = new JSONObject();
                item.put("role", "assistant".equals(role) ? "assistant" : "user");
                item.put("content", m.optString("content"));
                outMsgs.put(item);
            }
        }

        JSONObject body = new JSONObject();
        body.put("model", profile.model);
        body.put("max_tokens", profile.maxTokens);
        body.put("temperature", profile.temperature);
        if (sys.length() > 0) body.put("system", sys.toString());
        body.put("messages", outMsgs);
        boolean stream = profile.supportsStreaming && callback != null;
        if (stream) body.put("stream", true);
        if (profile.supportsTools && tools != null && tools.length() > 0) {
            body.put("tools", toAnthropicTools(tools));
        }

        HttpURLConnection conn = openPost(base + "/messages");
        conn.setRequestProperty("x-api-key", profile.apiKey == null ? "" : profile.apiKey.trim());
        conn.setRequestProperty("anthropic-version", "2023-06-01");
        if (cancelToken != null) cancelToken.attach(conn);
        try {
            writeJson(conn, body);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw httpError(code, conn.getErrorStream());
            String ctype = String.valueOf(conn.getContentType()).toLowerCase();
            if (stream && ctype.contains("text/event-stream")) {
                return parseAnthropicSse(conn.getInputStream(), callback, cancelToken);
            }
            return parseAnthropicJson(readAll(conn.getInputStream(), cancelToken), callback);
        } finally {
            if (cancelToken != null) cancelToken.detach(conn);
            conn.disconnect();
        }
    }

    private static JSONArray toAnthropicTools(JSONArray openAiTools) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 0; i < openAiTools.length(); i++) {
            JSONObject t = openAiTools.optJSONObject(i);
            JSONObject fn = t == null ? null : t.optJSONObject("function");
            if (fn == null) continue;
            JSONObject item = new JSONObject();
            item.put("name", fn.optString("name"));
            item.put("description", fn.optString("description"));
            item.put("input_schema", fn.optJSONObject("parameters"));
            out.put(item);
        }
        return out;
    }

    private static Response parseAnthropicJson(String raw, StreamCallback callback) throws Exception {
        Response res = new Response();
        JSONObject root = new JSONObject(raw);
        JSONArray content = root.optJSONArray("content");
        if (content == null) return res;
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null) continue;
            String type = block.optString("type");
            if ("thinking".equals(type)) {
                String t = block.optString("thinking");
                reasonBuf.append(t);
                if (callback != null && !t.isEmpty()) callback.onReasoningDelta(t);
            } else if ("text".equals(type)) {
                String t = block.optString("text");
                textBuf.append(t);
                if (callback != null && !t.isEmpty()) callback.onTextDelta(t);
            } else if ("tool_use".equals(type)) {
                res.toolCalls.add(new ToolCall(
                    block.optString("id", "tool_" + i),
                    block.optString("name"),
                    block.optJSONObject("input")));
            }
        }
        res.text = textBuf.toString();
        res.reasoning = reasonBuf.toString();
        return res;
    }

    private static Response parseAnthropicSse(InputStream in, StreamCallback callback,
                                              CancelToken cancelToken) throws Exception {
        Response res = new Response();
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        Map<Integer, String[]> partialCalls = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (isCancelled(cancelToken)) break;
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.isEmpty()) continue;
                JSONObject ev;
                try {
                    ev = new JSONObject(payload);
                } catch (Exception ignored) {
                    continue;
                }
                String type = ev.optString("type");
                if ("content_block_start".equals(type)) {
                    int idx = ev.optInt("index", 0);
                    JSONObject cb = ev.optJSONObject("content_block");
                    if (cb != null && "tool_use".equals(cb.optString("type"))) {
                        partialCalls.put(idx, new String[]{
                            cb.optString("id", "tool_" + idx),
                            cb.optString("name"),
                            ""
                        });
                    }
                } else if ("content_block_delta".equals(type)) {
                    int idx = ev.optInt("index", 0);
                    JSONObject delta = ev.optJSONObject("delta");
                    if (delta == null) continue;
                    String dt = delta.optString("type");
                    if ("text_delta".equals(dt)) {
                        String t = delta.optString("text");
                        textBuf.append(t);
                        if (callback != null && !t.isEmpty()) callback.onTextDelta(t);
                    } else if ("thinking_delta".equals(dt)) {
                        String t = delta.optString("thinking");
                        reasonBuf.append(t);
                        if (callback != null && !t.isEmpty()) callback.onReasoningDelta(t);
                    } else if ("input_json_delta".equals(dt)) {
                        String[] entry = partialCalls.get(idx);
                        if (entry != null) entry[2] += delta.optString("partial_json");
                    }
                } else if ("message_stop".equals(type)) {
                    break;
                }
            }
        }
        res.text = textBuf.toString();
        res.reasoning = reasonBuf.toString();
        for (String[] entry : partialCalls.values()) {
            if (!entry[1].isEmpty()) {
                res.toolCalls.add(new ToolCall(entry[0], entry[1], parseArgs(entry[2])));
            }
        }
        return res;
    }

    // ---- Google Gemini ----------------------------------------------------

    private static Response callGemini(AiProfile profile, JSONArray messages,
                                       JSONArray tools, StreamCallback callback,
                                       CancelToken cancelToken) throws Exception {
        String base = AiProviderStore.cleanBaseUrl(profile.baseUrl, profile.protocol);
        StringBuilder sys = new StringBuilder();
        JSONArray contents = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role", "user");
            if ("system".equals(role)) {
                if (sys.length() > 0) sys.append("\n\n");
                sys.append(m.optString("content"));
            } else {
                JSONObject part = new JSONObject();
                part.put("text", m.optString("content"));
                JSONArray parts = new JSONArray();
                parts.put(part);
                JSONObject item = new JSONObject();
                item.put("role", "assistant".equals(role) ? "model" : "user");
                item.put("parts", parts);
                contents.put(item);
            }
        }

        JSONObject body = new JSONObject();
        body.put("contents", contents);
        if (sys.length() > 0) {
            JSONObject sysPart = new JSONObject();
            sysPart.put("text", sys.toString());
            JSONArray sysParts = new JSONArray();
            sysParts.put(sysPart);
            JSONObject sysInstr = new JSONObject();
            sysInstr.put("parts", sysParts);
            body.put("systemInstruction", sysInstr);
        }
        JSONObject genCfg = new JSONObject();
        genCfg.put("temperature", profile.temperature);
        genCfg.put("maxOutputTokens", profile.maxTokens);
        body.put("generationConfig", genCfg);

        if (profile.supportsTools && tools != null && tools.length() > 0) {
            JSONArray decls = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject t = tools.optJSONObject(i);
                JSONObject fn = t == null ? null : t.optJSONObject("function");
                if (fn != null) decls.put(fn);
            }
            JSONObject toolObj = new JSONObject();
            toolObj.put("functionDeclarations", decls);
            JSONArray toolArr = new JSONArray();
            toolArr.put(toolObj);
            body.put("tools", toolArr);
        }

        boolean stream = profile.supportsStreaming && callback != null;
        String endpoint = base + "/models/" + profile.model
            + (stream ? ":streamGenerateContent?alt=sse" : ":generateContent");
        HttpURLConnection conn = openPost(endpoint);
        conn.setRequestProperty("x-goog-api-key", profile.apiKey == null ? "" : profile.apiKey.trim());
        if (cancelToken != null) cancelToken.attach(conn);
        try {
            writeJson(conn, body);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw httpError(code, conn.getErrorStream());
            String ctype = String.valueOf(conn.getContentType()).toLowerCase();
            if (stream && ctype.contains("text/event-stream")) {
                return parseGeminiSse(conn.getInputStream(), callback, cancelToken);
            }
            return parseGeminiJson(readAll(conn.getInputStream(), cancelToken), callback);
        } finally {
            if (cancelToken != null) cancelToken.detach(conn);
            conn.disconnect();
        }
    }

    private static Response parseGeminiJson(String raw, StreamCallback callback) throws Exception {
        Response res = new Response();
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        collectGeminiParts(new JSONObject(raw), textBuf, reasonBuf, res.toolCalls, callback);
        res.text = textBuf.toString();
        res.reasoning = reasonBuf.toString();
        return res;
    }

    private static Response parseGeminiSse(InputStream in, StreamCallback callback,
                                           CancelToken cancelToken) throws Exception {
        Response res = new Response();
        StringBuilder textBuf = new StringBuilder();
        StringBuilder reasonBuf = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (isCancelled(cancelToken)) break;
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.isEmpty()) continue;
                try {
                    collectGeminiParts(new JSONObject(payload), textBuf, reasonBuf,
                        res.toolCalls, callback);
                } catch (Exception ignored) {
                }
            }
        }
        res.text = textBuf.toString();
        res.reasoning = reasonBuf.toString();
        return res;
    }

    private static void collectGeminiParts(JSONObject root, StringBuilder textBuf,
                                           StringBuilder reasonBuf, List<ToolCall> toolCalls,
                                           StreamCallback callback) {
        JSONArray candidates = root.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return;
        JSONObject content = candidates.optJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts == null) return;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null) continue;
            if (part.has("functionCall")) {
                JSONObject fc = part.optJSONObject("functionCall");
                if (fc != null) {
                    toolCalls.add(new ToolCall(
                        "gem_" + toolCalls.size(),
                        fc.optString("name"),
                        fc.optJSONObject("args")));
                }
            } else if (part.has("text")) {
                String t = part.optString("text");
                if (part.optBoolean("thought", false)) {
                    reasonBuf.append(t);
                    if (callback != null && !t.isEmpty()) callback.onReasoningDelta(t);
                } else {
                    textBuf.append(t);
                    if (callback != null && !t.isEmpty()) callback.onTextDelta(t);
                }
            }
        }
    }

    // ---- Shared HTTP helpers ----------------------------------------------

    private static HttpURLConnection openPost(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(90000);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "text/event-stream, application/json");
        conn.setDoOutput(true);
        return conn;
    }

    private static void writeJson(HttpURLConnection conn, JSONObject body) throws Exception {
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Exception httpError(int code, InputStream errStream) throws Exception {
        String body = readAll(errStream);
        String detail = "";
        try {
            JSONObject errRoot = new JSONObject(body);
            JSONObject errObj = errRoot.optJSONObject("error");
            if (errObj != null) detail = errObj.optString("message");
            if (detail.isEmpty()) detail = errRoot.optString("message");
        } catch (Exception ignored) {
        }
        return new Exception(detail.isEmpty() ? "HTTP " + code : "HTTP " + code + ": " + detail);
    }

    private static JSONObject parseArgs(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        return readAll(in, null);
    }

    private static String readAll(InputStream in, CancelToken cancelToken) throws Exception {
        if (in == null) return "";
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = stream.read(buf)) != -1) {
                if (isCancelled(cancelToken)) {
                    throw new java.util.concurrent.CancellationException("Dibatalkan");
                }
                total += n;
                if (total > 2L * 1024 * 1024) throw new Exception("response too large");
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
