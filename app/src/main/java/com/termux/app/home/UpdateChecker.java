package com.termux.app.home;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import com.termux.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Real-time OTA updater tracking Shikytemo/kaimux GitHub Releases (major, minor & commit updates). */
public final class UpdateChecker {

    public static final String REPO = BuildConfig.KAIMUX_REPO;
    private static final Pattern SHA_PATTERN = Pattern.compile("(?:\\+|sha[:\\s-]*|commit[:\\s-]*)([0-9a-f]{7,40})", Pattern.CASE_INSENSITIVE);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile boolean sCancelDownload = false;

    /** Cancel the running download; the partial cache stays for resume. */
    public static void cancelDownload() { sCancelDownload = true; }

    public static final class UpdateInfo {
        public final String tag;
        public final String title;
        public final String notes;
        public final String htmlUrl;
        public final String apkUrl;
        public final String apkName;
        public final long apkSize;
        public final String remoteSha;
        public final boolean newer;

        UpdateInfo(String tag, String title, String notes, String htmlUrl,
                   String apkUrl, String apkName, long apkSize, String remoteSha, boolean newer) {
            this.tag = tag;
            this.title = title;
            this.notes = notes;
            this.htmlUrl = htmlUrl;
            this.apkUrl = apkUrl;
            this.apkName = apkName;
            this.apkSize = apkSize;
            this.remoteSha = remoteSha;
            this.newer = newer;
        }
    }

    public interface Callback {
        void onResult(UpdateInfo info);
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onComplete(File apkFile);
        void onError(String message);
    }

    private UpdateChecker() {}

    public static String installedVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0);
            String v = info.versionName == null ? "0" : info.versionName;
            String sha = BuildConfig.KAIMUX_GIT_SHA;
            if (sha != null && !sha.isEmpty() && !"dev".equals(sha) && !v.contains(sha)) {
                return v + "+" + sha;
            }
            return v;
        } catch (Exception e) {
            return "0";
        }
    }

    public static void check(Context context, Callback callback) {
        GitHubClient.getReleases(context, REPO, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (!(result instanceof JSONArray)) {
                    callback.onError("respons rilis tidak terduga");
                    return;
                }
                JSONArray arr = (JSONArray) result;
                // GitHub does not sort releases by publish time, so pick the
                // non-draft release with an APK asset and the newest
                // published_at instead of trusting index 0.
                JSONObject release = null;
                String newestPublished = "";
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null || item.optBoolean("draft", false)) continue;
                    JSONArray itemAssets = item.optJSONArray("assets");
                    boolean hasApk = false;
                    if (itemAssets != null) {
                        for (int j = 0; j < itemAssets.length(); j++) {
                            JSONObject asset = itemAssets.optJSONObject(j);
                            if (asset != null
                                    && asset.optString("name", "").endsWith(".apk")) {
                                hasApk = true;
                                break;
                            }
                        }
                    }
                    if (!hasApk) continue;
                    String published = item.optString("published_at",
                        item.optString("created_at", ""));
                    if (release == null || published.compareTo(newestPublished) > 0) {
                        release = item;
                        newestPublished = published;
                    }
                }
                if (release == null) {
                    callback.onResult(new UpdateInfo(
                        installedVersion(context), "", "", "", "", "", 0, BuildConfig.KAIMUX_GIT_SHA, false));
                    return;
                }

                String tag = release.optString("tag_name", release.optString("name", "unknown"));
                String title = release.optString("name", tag);
                String notes = release.optString("body", "");
                String htmlUrl = release.optString("html_url", "");
                String remoteSha = extractSha(tag + " " + title + " " + notes);

                String bestApkUrl = "";
                String bestApkName = "";
                long bestApkSize = 0;
                JSONArray assets = release.optJSONArray("assets");
                if (assets != null) {
                    String primaryAbi = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                        ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
                    int bestScore = -1;
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        if (!name.endsWith(".apk")) continue;
                        int score = 1;
                        if (name.contains(primaryAbi)) score = 100;
                        else if (name.contains("universal")) score = 50;
                        if (score > bestScore) {
                            bestScore = score;
                            bestApkUrl = a.optString("browser_download_url", "");
                            bestApkName = name;
                            bestApkSize = a.optLong("size", 0);
                        }
                    }
                }

                boolean versionNewer = compareVersions(tag, installedVersion(context)) > 0;
                boolean shaNewer = !remoteSha.isEmpty()
                    && ("dev".equalsIgnoreCase(BuildConfig.KAIMUX_GIT_SHA)
                        || !remoteSha.regionMatches(true, 0, BuildConfig.KAIMUX_GIT_SHA, 0,
                        Math.min(remoteSha.length(), BuildConfig.KAIMUX_GIT_SHA.length())));
                boolean newer = !bestApkUrl.isEmpty() && (versionNewer || shaNewer);

                callback.onResult(new UpdateInfo(
                    tag, title, notes, htmlUrl, bestApkUrl, bestApkName, bestApkSize, remoteSha, newer));
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    public static void downloadApk(Context context, String downloadUrl, DownloadCallback callback) {
        final Context appCtx = context.getApplicationContext();
        sCancelDownload = false;
        IO.execute(() -> {
            HttpURLConnection conn = null;
            try {
                File dir = new File(appCtx.getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                String key = Integer.toHexString(downloadUrl.hashCode());
                File outFile = new File(dir, "kaimux-update-" + key + ".apk");
                File partFile = new File(dir, "kaimux-update-" + key + ".part");
                // Clean caches of older updates so they do not pile up.
                File[] cached = dir.listFiles();
                if (cached != null) {
                    for (File f : cached) {
                        if (!f.equals(outFile) && !f.equals(partFile)) f.delete();
                    }
                }
                if (outFile.exists() && outFile.length() > 0) {
                    // Already fully cached from an earlier attempt.
                    MAIN.post(() -> callback.onComplete(outFile));
                    return;
                }
                long existing = partFile.exists() ? partFile.length() : 0;

                URL url = new URL(downloadUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Kaimux-Updater");
                if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");

                int code = conn.getResponseCode();
                int redirects = 0;
                while (code >= 300 && code < 400 && redirects < 5) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) break;
                    conn = (HttpURLConnection) new URL(loc).openConnection();
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("User-Agent", "Kaimux-Updater");
                    if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
                    code = conn.getResponseCode();
                    redirects++;
                }
                if (code == 416) { // range beyond end: partial is complete or stale
                    if (existing > 0 && partFile.renameTo(outFile)) {
                        MAIN.post(() -> callback.onComplete(outFile));
                    } else {
                        partFile.delete();
                        MAIN.post(() -> callback.onError("cache unduhan tidak valid, coba lagi"));
                    }
                    return;
                }
                if (code < 200 || code >= 300) {
                    final int finalCode = code;
                    MAIN.post(() -> callback.onError("HTTP " + finalCode));
                    return;
                }
                boolean resume = existing > 0 && code == 206;
                long downloaded = resume ? existing : 0;
                long remaining = conn.getContentLengthLong();
                long total = remaining > 0 ? downloaded + remaining : -1;
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(partFile, resume)) {
                    byte[] buf = new byte[16384];
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (sCancelDownload) {
                            out.flush();
                            MAIN.post(() -> callback.onError(
                                "dibatalkan, unduhan tersimpan dan bisa dilanjutkan"));
                            return;
                        }
                        out.write(buf, 0, n);
                        downloaded += n;
                        int pct = total > 0 ? (int) ((downloaded * 100L) / total) : -1;
                        if (pct != lastPct || downloaded == total) {
                            lastPct = pct;
                            final long d = downloaded;
                            final long t = total;
                            final int pp = pct;
                            MAIN.post(() -> callback.onProgress(pp, d, t));
                        }
                    }
                    out.flush();
                }
                if (total > 0 && downloaded < total) {
                    MAIN.post(() -> callback.onError(
                        "koneksi terputus, unduhan tersimpan dan bisa dilanjutkan"));
                    return;
                }
                if (!partFile.renameTo(outFile)) {
                    MAIN.post(() -> callback.onError("gagal menyimpan APK"));
                    return;
                }
                MAIN.post(() -> callback.onComplete(outFile));
            } catch (Exception e) {
                MAIN.post(() -> callback.onError(e.getMessage() == null ? "gagal mengunduh" : e.getMessage()));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static boolean canInstallPackages(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return context.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    public static void requestInstallPermission(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        }
    }

    public static void installApk(Activity activity, File apkFile) {
        Uri uri = FileProvider.getUriForFile(
            activity, activity.getPackageName() + ".fileprovider", apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
    }

    private static String extractSha(String text) {
        if (text == null) return "";
        Matcher m = SHA_PATTERN.matcher(text);
        if (m.find()) {
            String sha = m.group(1);
            return sha.length() > 7 ? sha.substring(0, 7) : sha;
        }
        return "";
    }

    /** Numeric version comparison that tolerates a leading v and suffixes. */
    public static int compareVersions(String left, String right) {
        String[] a = normalize(left);
        String[] b = normalize(right);
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            int x = i < a.length ? parse(a[i]) : 0;
            int y = i < b.length ? parse(b[i]) : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    private static String[] normalize(String version) {
        if (version == null) return new String[0];
        String clean = version.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        int plus = clean.indexOf('+');
        if (plus >= 0) clean = clean.substring(0, plus);
        int dash = clean.indexOf('-');
        if (dash >= 0) clean = clean.substring(0, dash);
        return clean.split("[^0-9]+");
    }

    private static int parse(String part) {
        if (part == null || part.isEmpty()) return 0;
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
