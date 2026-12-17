package com.termux.app.home;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.StatFs;
import android.os.SystemClock;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import java.util.ArrayList;
import java.util.List;

/** Collects the small set of numbers shown on the home status card. */
public final class DeviceStatus {

    public static final class Item {
        public final String label;
        public final String value;
        public final int progress;

        Item(String label, String value, int progress) {
            this.label = label;
            this.value = value;
            this.progress = progress;
        }
    }

    private DeviceStatus() {}

    public static List<Item> snapshot(Context context) {
        List<Item> items = new ArrayList<>();

        try {
            Intent battery = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int percent = scale > 0 && level >= 0 ? Math.round(level * 100f / scale) : 0;
                int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
                String label = IdFormat.percent(percent);
                if (charging) label += " · " + context.getString(R.string.kaimux_status_charging);
                items.add(new Item(context.getString(R.string.kaimux_status_battery), label, percent));
            }
        } catch (Exception ignored) {}

        try {
            StatFs stat = new StatFs(TermuxConstants.TERMUX_FILES_DIR_PATH);
            long total = stat.getBlockCountLong() * stat.getBlockSizeLong();
            long free = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            long used = total - free;
            int percent = total > 0 ? (int) Math.round(used * 100d / total) : 0;
            items.add(new Item(context.getString(R.string.kaimux_status_storage), IdFormat.bytes(used) + " / " + IdFormat.bytes(total), percent));
        } catch (Exception ignored) {}

        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                manager.getMemoryInfo(info);
                long used = info.totalMem - info.availMem;
                int percent = info.totalMem > 0 ? (int) Math.round(used * 100d / info.totalMem) : 0;
                items.add(new Item(context.getString(R.string.kaimux_status_memory), IdFormat.bytes(used) + " / " + IdFormat.bytes(info.totalMem), percent));
            }
        } catch (Exception ignored) {}

        String network = "luring";
        try {
            ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = manager == null ? null : manager.getActiveNetworkInfo();
            if (info != null && info.isConnected()) {
                String type = info.getTypeName();
                if (type == null || type.isEmpty()) type = "jaringan";
                if (info.getType() == ConnectivityManager.TYPE_VPN) type = "VPN";
                network = type.toLowerCase(IdFormat.LOCALE) + " · terhubung";
            }
        } catch (Exception ignored) {}
        items.add(new Item(context.getString(R.string.kaimux_status_network), network, -1));

        long uptime = SystemClock.elapsedRealtime() / 1000;
        items.add(new Item(context.getString(R.string.kaimux_status_uptime),
            IdFormat.uptime(uptime), -1));

        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
        items.add(new Item(context.getString(R.string.kaimux_status_device),
            capitalized(Build.MANUFACTURER) + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE,
            -1));

        return items;
    }

    private static String capitalized(String value) {
        if (value == null || value.isEmpty()) return "";
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }
}
