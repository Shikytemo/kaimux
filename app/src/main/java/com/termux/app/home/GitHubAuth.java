package com.termux.app.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Stores the GitHub token in private app preferences and mirrors it into the
 * Termux home so shell tools can use the same credentials.
 */
public final class GitHubAuth {

    public static final String OAUTH_CLIENT_ID = "Ov23liXXGHkF4Et7Y4pN";
    public static final String OAUTH_SCOPE = "repo user gist read:org workflow";

    private static final String PREFS = "kaimux_github";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_LOGIN = "login";
    private static final String KEY_NAME = "name";
    private static final String KEY_AVATAR = "avatar";
    private static final String KEY_REPOS = "public_repos";
    private static final String KEY_FOLLOWERS = "followers";
    private static final String KEY_URL = "html_url";
    private static final String KEY_ACCOUNTS = "accounts_json";

    public static final File TOKEN_FILE =
        new File(TermuxConstants.TERMUX_HOME_DIR_PATH + "/.config/kaimux/github_token");
    public static final File HELPER_FILE =
        new File(TermuxConstants.TERMUX_HOME_DIR_PATH + "/.local/bin/kaimux-github");

    private GitHubAuth() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isConnected(Context context) {
        return !TextUtils.isEmpty(getToken(context));
    }

    public static String getToken(Context context) {
        String token = prefs(context).getString(KEY_TOKEN, null);
        if (token == null) return null;
        token = token.trim();
        // Whitespace/control-only stale token must not read as connected.
        return token.isEmpty() || hasControl(token) ? null : token;
    }

    public static String getLogin(Context context) {
        String login = prefs(context).getString(KEY_LOGIN, "");
        if (login == null) return "";
        login = login.trim();
        // GitHub logins: alphanumerics and single hyphens, max 39 chars.
        return login.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?") ? login : "";
    }

    public static String getName(Context context) {
        String name = prefs(context).getString(KEY_NAME, "");
        if (name != null) {
            name = name.replaceAll("\\p{Cc}", " ").replaceAll("\\s+", " ").trim();
            if (name.length() > 60) name = name.substring(0, 60).trim();
        }
        // GitHub returns JSON null for an unset profile name, which
        // optString stored as the literal text "null".
        if (name == null || name.isEmpty() || "null".equalsIgnoreCase(name)) {
            return getLogin(context);
        }
        return name;
    }

    public static String getAvatarUrl(Context context) {
        String url = prefs(context).getString(KEY_AVATAR, "");
        return url != null && url.trim().startsWith("https://") ? url.trim() : "";
    }

    public static int getPublicRepos(Context context) {
        return Math.max(0, prefs(context).getInt(KEY_REPOS, 0));
    }

    public static int getFollowers(Context context) {
        return Math.max(0, prefs(context).getInt(KEY_FOLLOWERS, 0));
    }

    public static String getHtmlUrl(Context context) {
        String url = prefs(context).getString(KEY_URL, "");
        if (url != null && url.trim().startsWith("https://github.com/")) return url.trim();
        String login = getLogin(context);
        return login.isEmpty() ? "https://github.com" : "https://github.com/" + login;
    }

    /**
     * Persists the profile and writes the terminal token. Returns an error for the
     * terminal export, or null when everything was written.
     */
    public static String save(Context context, String token, JSONObject user) {
        String login = user.optString("login", "");
        String name = user.isNull("name") ? "" : user.optString("name", "");
        String avatar = user.optString("avatar_url", "");
        int repos = user.optInt("public_repos", 0);
        int followers = user.optInt("followers", 0);
        String url = user.optString("html_url", "https://github.com/" + login);
        prefs(context).edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_LOGIN, login)
            .putString(KEY_NAME, name)
            .putString(KEY_AVATAR, avatar)
            .putInt(KEY_REPOS, repos)
            .putInt(KEY_FOLLOWERS, followers)
            .putString(KEY_URL, url)
            .apply();
        upsertAccount(context, token, login, name, avatar, repos, followers, url);
        return exportTerminalToken(token);
    }

    public static java.util.List<JSONObject> listAccounts(Context context) {
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_ACCOUNTS, "[]");
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item != null && !item.optString("login").isEmpty()) out.add(item);
            }
        } catch (Exception ignored) {
        }
        String curLogin = getLogin(context);
        String curToken = getToken(context);
        if (!curLogin.isEmpty() && !TextUtils.isEmpty(curToken)) {
            boolean found = false;
            for (JSONObject item : out) {
                if (curLogin.equalsIgnoreCase(item.optString("login"))) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                try {
                    JSONObject cur = new JSONObject();
                    cur.put("login", curLogin);
                    cur.put("token", curToken);
                    cur.put("name", getName(context));
                    cur.put("avatar_url", getAvatarUrl(context));
                    cur.put("public_repos", getPublicRepos(context));
                    cur.put("followers", getFollowers(context));
                    cur.put("html_url", getHtmlUrl(context));
                    out.add(0, cur);
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    private static void upsertAccount(Context context, String token, String login,
                                      String name, String avatar, int repos,
                                      int followers, String url) {
        if (TextUtils.isEmpty(login) || TextUtils.isEmpty(token)) return;
        try {
            java.util.List<JSONObject> all = listAccounts(context);
            org.json.JSONArray arr = new org.json.JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("login", login);
            entry.put("token", token);
            entry.put("name", name);
            entry.put("avatar_url", avatar);
            entry.put("public_repos", repos);
            entry.put("followers", followers);
            entry.put("html_url", url);
            arr.put(entry);
            for (JSONObject item : all) {
                if (!login.equalsIgnoreCase(item.optString("login"))) arr.put(item);
            }
            prefs(context).edit().putString(KEY_ACCOUNTS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static boolean switchAccount(Context context, String login) {
        for (JSONObject item : listAccounts(context)) {
            if (login.equalsIgnoreCase(item.optString("login"))) {
                String token = item.optString("token");
                if (TextUtils.isEmpty(token)) return false;
                save(context, token, item);
                return true;
            }
        }
        return false;
    }

    public static void disconnect(Context context) {
        String current = getLogin(context);
        java.util.List<JSONObject> remaining = new java.util.ArrayList<>();
        for (JSONObject item : listAccounts(context)) {
            if (!current.equalsIgnoreCase(item.optString("login"))) remaining.add(item);
        }
        if (remaining.isEmpty()) {
            prefs(context).edit().clear().apply();
            deleteIfExists(TOKEN_FILE);
            deleteIfExists(HELPER_FILE);
        } else {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (JSONObject item : remaining) arr.put(item);
            prefs(context).edit().putString(KEY_ACCOUNTS, arr.toString()).apply();
            JSONObject next = remaining.get(0);
            save(context, next.optString("token"), next);
        }
    }

    /**
     * Called after {@link #save(Context, String, JSONObject)} so the token file can be
     * created directly from the freshly validated token, even before the prefs mirror
     * on disk is visible.
     */
    public static String exportTerminalToken(String token) {
        try {
            File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
            if (!home.isDirectory()) return null;
            ensureParent(TOKEN_FILE);
            writePrivate(TOKEN_FILE, token + "\n", false);
            ensureParent(HELPER_FILE);
            writePrivate(HELPER_FILE, HELPER_SCRIPT, true);
            return null;
        } catch (Exception e) {
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    public static String syncTerminalToken(Context context) {
        String token = getToken(context);
        if (TextUtils.isEmpty(token)) return null;
        return exportTerminalToken(token);
    }

    private static String readFile(File file) throws IOException {
        byte[] data = new byte[(int) Math.min(file.length(), 4096)];
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            int read = 0;
            while (read < data.length) {
                int count = in.read(data, read, data.length - read);
                if (count < 0) break;
                read += count;
            }
            return new String(data, 0, read, StandardCharsets.UTF_8).trim();
        }
    }

    private static void ensureParent(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs())
            throw new IOException("Tidak bisa membuat " + parent.getAbsolutePath());
    }

    private static void writePrivate(File file, String content, boolean executable) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        file.setReadable(false, false);
        file.setWritable(false, false);
        file.setExecutable(false, false);
        file.setReadable(true, true);
        file.setWritable(true, true);
        if (executable) file.setExecutable(true, true);
    }

    private static void deleteIfExists(File file) {
        if (file.exists()) //noinspection ResultOfMethodCallIgnored
            file.delete();
    }

    private static final String HELPER_SCRIPT =
        "#!" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/sh\n" +
        "# Kaimux GitHub helper. Token: ~/.config/kaimux/github_token\n" +
        "set -e\n" +
        "TOKEN_FILE=\"$HOME/.config/kaimux/github_token\"\n" +
        "if [ ! -r \"$TOKEN_FILE\" ]; then\n" +
        "  echo \"kaimux-github: connect GitHub in Kaimux Home first\" >&2\n" +
        "  exit 1\n" +
        "fi\n" +
        "TOKEN=$(cat \"$TOKEN_FILE\")\n" +
        "cmd=\"${1:-whoami}\"\n" +
        "if [ $# -gt 0 ]; then shift; fi\n" +
        "case \"$cmd\" in\n" +
        "  whoami)\n" +
        "    curl -fsS -H \"Authorization: Bearer $TOKEN\" -H \"Accept: application/vnd.github+json\" https://api.github.com/user ;;\n" +
        "  repos)\n" +
        "    curl -fsS -H \"Authorization: Bearer $TOKEN\" -H \"Accept: application/vnd.github+json\" \"https://api.github.com/user/repos?per_page=100&sort=updated\" ;;\n" +
        "  api)\n" +
        "    path=\"$1\"\n" +
        "    if [ -z \"$path\" ]; then echo \"usage: kaimux-github api <path>\" >&2; exit 2; fi\n" +
        "    case \"$path\" in\n" +
        "      http*) url=\"$path\" ;;\n" +
        "      *) url=\"https://api.github.com/${path#/}\" ;;\n" +
        "    esac\n" +
        "    curl -fsS -H \"Authorization: Bearer $TOKEN\" -H \"Accept: application/vnd.github+json\" \"$url\" ;;\n" +
        "  clone)\n" +
        "    repo=\"$1\"\n" +
        "    if [ -z \"$repo\" ]; then echo \"usage: kaimux-github clone <owner/repo> [dir]\" >&2; exit 2; fi\n" +
        "    if [ -n \"$2\" ]; then\n" +
        "      git clone \"https://x-access-token:${TOKEN}@github.com/${repo}.git\" \"$2\"\n" +
        "    else\n" +
        "      git clone \"https://x-access-token:${TOKEN}@github.com/${repo}.git\"\n" +
        "    fi ;;\n" +
        "  token) printf '%s\\n' \"$TOKEN\" ;;\n" +
        "  *)\n" +
        "    echo \"usage: kaimux-github whoami | repos | api <path> | clone <owner/repo> [dir] | token\" >&2\n" +
        "    exit 2 ;;\n" +
        "esac\n";

    // String.chars() needs API 24; minSdk is 21.
    private static boolean hasControl(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) <= 32) return true;
        }
        return false;
    }
}
