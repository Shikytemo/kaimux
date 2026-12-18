package com.termux.app.home;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;

/**
 * One shared OTA update flow for Home and Settings: check, glass dialog,
 * download with progress/cancel (UpdateChecker keeps .part resume), install.
 * Settings must never bounce the user to Home to install (Kaii bug
 * 2026-12-18).
 */
public final class UpdateFlow {
    private UpdateFlow() { }

    public interface Listener {
        void onInfo(UpdateChecker.UpdateInfo info);
    }

    public static void checkAndShow(Activity activity, boolean silent, Listener listener) {
        if (!silent) {
            Toast.makeText(activity, R.string.kaimux_checking, Toast.LENGTH_SHORT).show();
        }
        UpdateChecker.check(activity, new UpdateChecker.Callback() {
            @Override
            public void onResult(UpdateChecker.UpdateInfo info) {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (listener != null) listener.onInfo(info);
                if (silent) return;
                if (info.newer) {
                    showUpdateDialog(activity, info);
                } else {
                    Toast.makeText(activity, R.string.kaimux_update_none,
                        Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String message) {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (!silent) {
                    Toast.makeText(activity,
                        activity.getString(R.string.kaimux_update_error, message),
                        Toast.LENGTH_LONG).show();
                }
            }
        });
    }

public static void showUpdateDialog(Activity activity, UpdateChecker.UpdateInfo info) {
    String sizeMb = info.apkSize > 0
        ? String.format(java.util.Locale.US, " (%.1f MB)", info.apkSize / (1024f * 1024f))
        : "";
    StringBuilder msg = new StringBuilder();
    msg.append("Versi terbaru: ").append(info.tag).append(sizeMb).append("\n");
    msg.append("Terpasang: ").append(UpdateChecker.installedVersion(activity));
    if (info.notes != null && !info.notes.trim().isEmpty()) {
        msg.append("\n\n").append(info.notes.trim());
    }
    MaterialAlertDialogBuilder builder = KaimuxDialogs.materialBuilder(activity)
        .setTitle("Pembaruan Kaimux")
        .setMessage(msg.toString())
        .setNegativeButton(R.string.kaimux_cancel, null);
    if (info.apkUrl != null && !info.apkUrl.isEmpty()) {
        builder.setPositiveButton("Unduh & Pasang", (d, w) -> startInAppUpdate(activity, info));
    }
    if (info.htmlUrl != null && !info.htmlUrl.isEmpty()) {
        builder.setNeutralButton("GitHub", (d, w) -> openUrl(activity, info.htmlUrl));
    }
    builder.show();
}

private static void startInAppUpdate(Activity activity, UpdateChecker.UpdateInfo info) {
    if (!UpdateChecker.canInstallPackages(activity)) {
        KaimuxDialogs.materialBuilder(activity)
            .setTitle("Izin Pasang Aplikasi")
            .setMessage("Izinkan Kaimux memasang pembaruan APK dari sumber ini, lalu ketuk Unduh & Pasang lagi.")
            .setPositiveButton("Buka Setelan", (d, w) -> UpdateChecker.requestInstallPermission(activity))
            .setNegativeButton(R.string.kaimux_cancel, null)
            .show();
        return;
    }
    android.widget.LinearLayout box = new android.widget.LinearLayout(activity);
    box.setOrientation(android.widget.LinearLayout.VERTICAL);
    int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    box.setPadding(pad, pad, pad, pad);

    android.widget.ProgressBar bar = new android.widget.ProgressBar(
        activity, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(100);
    bar.setIndeterminate(true);
    box.addView(bar);

    android.widget.TextView status = new android.widget.TextView(activity);
    status.setPadding(0, Math.round(12 * activity.getResources().getDisplayMetrics().density), 0, 0);
    status.setText("Menghubungkan ke rilis...");
    box.addView(status);

    androidx.appcompat.app.AlertDialog progressDialog = KaimuxDialogs.materialBuilder(activity)
        .setTitle("Mengunduh " + info.tag)
        .setView(box)
        .setCancelable(false)
        .setNegativeButton("Batalkan", (d, w) -> UpdateChecker.cancelDownload())
        .show();

    UpdateChecker.downloadApk(activity, info.apkUrl, new UpdateChecker.DownloadCallback() {
        @Override
        public void onProgress(int percent, long downloadedBytes, long totalBytes) {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (percent >= 0) {
                bar.setIndeterminate(false);
                bar.setProgress(percent);
                status.setText(String.format(java.util.Locale.US,
                    "%d%% (%.1f / %.1f MB)", percent,
                    downloadedBytes / (1024f * 1024f), totalBytes / (1024f * 1024f)));
            } else {
                status.setText(String.format(java.util.Locale.US,
                    "%.1f MB diunduh...", downloadedBytes / (1024f * 1024f)));
            }
        }

        @Override
        public void onComplete(java.io.File apkFile) {
            if (progressDialog.isShowing()) progressDialog.dismiss();
            if (activity.isFinishing() || activity.isDestroyed()) return;
            try {
                UpdateChecker.installApk(activity, apkFile);
            } catch (Exception e) {
                Toast.makeText(activity,
                    "Gagal membuka installer: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }

        @Override
        public void onError(String message) {
            if (progressDialog.isShowing()) progressDialog.dismiss();
            if (activity.isFinishing() || activity.isDestroyed()) return;
            Toast.makeText(activity,
                "Gagal mengunduh update: " + message, Toast.LENGTH_LONG).show();
        }
    });
}

private static void openUrl(Activity activity, String url) {
    try {
        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (Exception e) {
        Toast.makeText(activity, url, Toast.LENGTH_LONG).show();
    }
}
}
