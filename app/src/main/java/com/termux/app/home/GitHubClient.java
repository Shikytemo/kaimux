package com.termux.app.home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Small GitHub REST client built on HttpURLConnection. */
public final class GitHubClient {

    public interface Callback {
        void onSuccess(Object result);
        void onError(String message);
    }

    private static final String API = "https://api.github.com";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private GitHubClient() {}

    public static void getUser(String token, Callback callback) {
        request(API + "/user", token, callback);
    }

    public static void getRepos(String token, Callback callback) {
        request(API + "/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member",
            token, callback);
    }

    public static void getLatestRelease(Context context, String repo, Callback callback) {
        request(API + "/repos/" + repo + "/releases/latest", GitHubAuth.getToken(context), callback);
    }

    private static void request(String url, String token, Callback callback) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                connection.setRequestProperty("User-Agent", "Kaimux");
                if (!TextUtils.isEmpty(token))
                    connection.setRequestProperty("Authorization", "Bearer " + token);

                int code = connection.getResponseCode();
                InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                String body = read(stream).trim();
                if (code >= 200 && code < 300) {
                    Object parsed;
                    if (body.startsWith("[")) parsed = new JSONArray(body);
                    else if (body.startsWith("{")) parsed = new JSONObject(body);
                    else parsed = body;
                    Object result = parsed;
                    MAIN.post(() -> callback.onSuccess(result));
                } else {
                    String message = body;
                    try {
                        JSONObject json = new JSONObject(body);
                        if (json.has("message")) message = json.optString("message");
                    } catch (Exception ignored) {}
                    if (code == 401)
                        message = "Token ditolak GitHub (401). Pastikan token masih berlaku dan belum kedaluwarsa.";
                    else if (code == 403 && message.toLowerCase().contains("rate limit"))
                        message = "Batas permintaan GitHub tercapai. Coba lagi nanti.";
                    else if (TextUtils.isEmpty(message))
                        message = "GitHub menjawab error (HTTP " + code + "). Coba lagi nanti.";
                    String finalMessage = message;
                    MAIN.post(() -> callback.onError(finalMessage));
                }
            } catch (Exception e) {
                String message = "Tidak bisa menghubungi GitHub. Cek internetmu, lalu coba lagi.";
                String finalMessage = message;
                MAIN.post(() -> callback.onError(finalMessage));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "kaimux-github").start();
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
