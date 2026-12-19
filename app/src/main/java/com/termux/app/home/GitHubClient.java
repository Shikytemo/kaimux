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
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Full GitHub REST + OAuth Device Flow client built on HttpURLConnection. */
public final class GitHubClient {

    public interface Callback {
        void onSuccess(Object result);
        void onError(String message);
    }

    private static final String API = "https://api.github.com";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private GitHubClient() {}

    // ---- OAuth Device Flow ------------------------------------------------

    public static void startDeviceFlow(String clientId, Callback callback) {
        String form = "client_id=" + urlEncode(clientId)
            + "&scope=" + urlEncode(GitHubAuth.OAUTH_SCOPE);
        postForm("https://github.com/login/device/code", form, callback);
    }

    public static void pollDeviceToken(String clientId, String deviceCode, Callback callback) {
        String form = "client_id=" + urlEncode(clientId)
            + "&device_code=" + urlEncode(deviceCode)
            + "&grant_type=" + urlEncode("urn:ietf:params:oauth:grant-type:device_code");
        postForm("https://github.com/login/oauth/access_token", form, callback);
    }

    private static void postForm(String url, String formBody, Callback callback) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                conn.setRequestProperty("User-Agent", "Kaimux");
                conn.setDoOutput(true);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(formBody.getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String body = read(stream).trim();
                if (code >= 200 && code < 300) {
                    JSONObject json = new JSONObject(body);
                    MAIN.post(() -> callback.onSuccess(json));
                } else {
                    String msg = body.isEmpty() ? "HTTP " + code : body;
                    MAIN.post(() -> callback.onError(msg));
                }
            } catch (Exception e) {
                MAIN.post(() -> callback.onError("Tidak bisa menghubungi GitHub."));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "kaimux-github-oauth").start();
    }

    // ---- Account & Repositories ------------------------------------------

    public static void getUser(String token, Callback callback) {
        request("GET", API + "/user", token, null, callback);
    }

    public static void getRepos(String token, Callback callback) {
        request("GET",
            API + "/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member",
            token, null, callback);
    }

    /** Profil publik tanpa token (read-only). */
    public static void getPublicUser(String login, Callback callback) {
        request("GET", API + "/users/" + urlEncode(login), null, null, callback);
    }

    /** Repo publik milik user, tanpa token (read-only). */
    public static void getPublicRepos(String login, Callback callback) {
        request("GET", API + "/users/" + urlEncode(login)
            + "/repos?per_page=100&sort=updated&type=owner", null, null, callback);
    }

    /** Search issues/PR, mis. "author:login type:pr is:open". */
    public static void searchIssues(String token, String query, Callback callback) {
        request("GET", API + "/search/issues?per_page=50&sort=updated&q="
            + urlEncode(query), token, null, callback);
    }

    /** Event publik user (maks ~90 hari), untuk kontribusi fallback. */
    public static void getUserEvents(String token, String login, Callback callback) {
        request("GET", API + "/users/" + urlEncode(login)
            + "/events/public?per_page=100", token, null, callback);
    }

    /** Kalender kontribusi asli lewat GraphQL (butuh token). */
    public static void getContributions(String token, String login, Callback callback) {
        try {
            String query = "query($login:String!){user(login:$login){"
                + "contributionsCollection{contributionCalendar{totalContributions "
                + "weeks{contributionDays{contributionCount date weekday}}}}}}";
            JSONObject variables = new JSONObject();
            variables.put("login", login);
            JSONObject body = new JSONObject();
            body.put("query", query);
            body.put("variables", variables);
            request("POST", API + "/graphql", token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void getStarredRepos(String token, Callback callback) {
        request("GET", API + "/user/starred?per_page=100", token, null, callback);
    }

    public static void getNotifications(String token, Callback callback) {
        request("GET", API + "/notifications?per_page=50", token, null, callback);
    }

    public static void getGists(String token, Callback callback) {
        request("GET", API + "/gists?per_page=50", token, null, callback);
    }

    public static void createRepo(String token, String name, String description,
                                  boolean isPrivate, boolean autoInit, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("name", name);
            body.put("description", description == null ? "" : description);
            body.put("private", isPrivate);
            body.put("auto_init", autoInit);
            request("POST", API + "/user/repos", token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void getLatestRelease(Context context, String repo, Callback callback) {
        request("GET", API + "/repos/" + repo + "/releases/latest",
            GitHubAuth.getToken(context), null, callback);
    }

    public static void getReleases(Context context, String repo, Callback callback) {
        request("GET", API + "/repos/" + repo + "/releases?per_page=100",
            GitHubAuth.getToken(context), null, callback);
    }

    // ---- Repo Detail Suite ------------------------------------------------

    public static void getRepoDetail(String token, String fullName, Callback callback) {
        request("GET", API + "/repos/" + fullName, token, null, callback);
    }

    public static void getBranches(String token, String fullName, Callback callback) {
        request("GET", API + "/repos/" + fullName + "/branches?per_page=100", token, null, callback);
    }

    public static void getContents(String token, String fullName, String path,
                                   String ref, Callback callback) {
        String cleanPath = path == null ? "" : path.replaceAll("^/+", "");
        String url = API + "/repos/" + fullName + "/contents"
            + (cleanPath.isEmpty() ? "" : "/" + cleanPath)
            + (TextUtils.isEmpty(ref) ? "" : "?ref=" + urlEncode(ref));
        request("GET", url, token, null, callback);
    }

    public static void getReadme(String token, String fullName, String ref, Callback callback) {
        String url = API + "/repos/" + fullName + "/readme"
            + (TextUtils.isEmpty(ref) ? "" : "?ref=" + urlEncode(ref));
        request("GET", url, token, null, callback);
    }

    public static void getCommits(String token, String fullName, String ref, Callback callback) {
        String url = API + "/repos/" + fullName + "/commits?per_page=40"
            + (TextUtils.isEmpty(ref) ? "" : "&sha=" + urlEncode(ref));
        request("GET", url, token, null, callback);
    }

    public static void getIssues(String token, String fullName, String state, Callback callback) {
        request("GET",
            API + "/repos/" + fullName + "/issues?state=" + state + "&per_page=40",
            token, null, callback);
    }

    public static void createIssue(String token, String fullName, String title,
                                   String bodyText, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("title", title);
            body.put("body", bodyText == null ? "" : bodyText);
            request("POST", API + "/repos/" + fullName + "/issues", token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void getIssueComments(String token, String fullName, int number, Callback callback) {
        request("GET",
            API + "/repos/" + fullName + "/issues/" + number + "/comments?per_page=50",
            token, null, callback);
    }

    public static void addIssueComment(String token, String fullName, int number,
                                       String comment, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("body", comment);
            request("POST",
                API + "/repos/" + fullName + "/issues/" + number + "/comments",
                token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void updateIssueState(String token, String fullName, int number,
                                        String state, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("state", state);
            request("PATCH",
                API + "/repos/" + fullName + "/issues/" + number,
                token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void getPulls(String token, String fullName, String state, Callback callback) {
        request("GET",
            API + "/repos/" + fullName + "/pulls?state=" + state + "&per_page=40",
            token, null, callback);
    }

    public static void mergePull(String token, String fullName, int number,
                                 String method, Callback callback) {
        try {
            JSONObject body = new JSONObject();
            body.put("merge_method", TextUtils.isEmpty(method) ? "merge" : method);
            request("PUT",
                API + "/repos/" + fullName + "/pulls/" + number + "/merge",
                token, body.toString(), callback);
        } catch (Exception e) {
            MAIN.post(() -> callback.onError(e.getMessage()));
        }
    }

    public static void getWorkflowRuns(String token, String fullName, Callback callback) {
        request("GET", API + "/repos/" + fullName + "/actions/runs?per_page=25",
            token, null, callback);
    }

    public static void getReleases(String token, String fullName, Callback callback) {
        request("GET", API + "/repos/" + fullName + "/releases?per_page=25",
            token, null, callback);
    }

    public static void isStarred(String token, String fullName, Callback callback) {
        request("GET", API + "/user/starred/" + fullName, token, null, callback);
    }

    public static void setStarred(String token, String fullName, boolean star, Callback callback) {
        request(star ? "PUT" : "DELETE", API + "/user/starred/" + fullName,
            token, star ? "" : null, callback);
    }

    // ---- HTTP Core --------------------------------------------------------

    private static void request(String method, String url, String token,
                                String jsonBody, Callback callback) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setRequestMethod(method);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                connection.setRequestProperty("User-Agent", "Kaimux");
                if (!TextUtils.isEmpty(token)) {
                    connection.setRequestProperty("Authorization", "Bearer " + token);
                }
                if (jsonBody != null) {
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                    }
                }

                int code = connection.getResponseCode();
                InputStream stream = code >= 400
                    ? connection.getErrorStream() : connection.getInputStream();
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
                    if (code == 401) {
                        message = "Token ditolak GitHub (401). Pastikan token masih berlaku.";
                    } else if (code == 403 && message.toLowerCase().contains("rate limit")) {
                        message = "Batas permintaan GitHub tercapai. Coba lagi nanti.";
                    } else if (TextUtils.isEmpty(message)) {
                        message = "GitHub menjawab error (HTTP " + code + ").";
                    }
                    String finalMessage = message;
                    MAIN.post(() -> callback.onError(finalMessage));
                }
            } catch (Exception e) {
                String message = "Tidak bisa menghubungi GitHub. Cek internetmu, lalu coba lagi.";
                MAIN.post(() -> callback.onError(message));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "kaimux-github").start();
    }

    private static String urlEncode(String v) {
        try {
            return URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return "";
        }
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
