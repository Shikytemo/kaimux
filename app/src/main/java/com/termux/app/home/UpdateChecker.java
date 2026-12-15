package com.termux.app.home;

import android.content.Context;
import android.content.pm.PackageInfo;

import org.json.JSONObject;

/** Checks the upstream Termux release feed that this fork tracks. */
public final class UpdateChecker {

    public static final String UPSTREAM_REPO = "termux/termux-app";

    public interface Callback {
        void onResult(String latestTag, String releaseUrl, boolean newer);
        void onError(String message);
    }

    private UpdateChecker() {}

    public static String installedVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "0" : info.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    public static void check(Context context, Callback callback) {
        GitHubClient.getLatestRelease(context, UPSTREAM_REPO, new GitHubClient.Callback() {
            @Override
            public void onSuccess(Object result) {
                if (!(result instanceof JSONObject)) {
                    callback.onError("Unexpected release response");
                    return;
                }
                JSONObject release = (JSONObject) result;
                String tag = release.optString("tag_name", release.optString("name", "unknown"));
                String url = release.optString("html_url", "");
                boolean newer = compareVersions(tag, installedVersion(context)) > 0;
                callback.onResult(tag, url, newer);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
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
