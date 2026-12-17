package com.termux.app.home;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Indonesian-first number/date/size formatting for every user-visible
 * count, regardless of the device locale: thousands grouped with dots
 * (1.234), decimals with commas (1,5 MB), dates like "17 Des 2026, 12.04".
 */
public final class IdFormat {

    public static final Locale LOCALE = new Locale("id", "ID");

    private IdFormat() {}

    /** 1234567 -> "1.234.567" */
    public static String number(long value) {
        return NumberFormat.getIntegerInstance(LOCALE).format(value);
    }

    /** 85 -> "85%" */
    public static String percent(int value) {
        return number(value) + "%";
    }

    /** 1536 -> "1,5 KB", 1073741824 -> "1 GB" */
    public static String bytes(long bytes) {
        if (bytes < 1024) return number(Math.max(0, bytes)) + " B";
        String[] units = {"KB", "MB", "GB", "TB", "PB"};
        double value = bytes;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024d;
            unit++;
        }
        NumberFormat format = NumberFormat.getNumberInstance(LOCALE);
        format.setMaximumFractionDigits(value >= 100 ? 0 : 1);
        format.setMinimumFractionDigits(0);
        return format.format(value) + " " + units[unit];
    }

    /** Epoch millis -> "17 Des 2026, 12.04" */
    public static String dateTime(long epochMs) {
        return new SimpleDateFormat("d MMM yyyy, HH.mm", LOCALE).format(new Date(epochMs));
    }

    /** ISO date/datetime ("2026-12-17T...") -> "17 Des 2026"; falls back to the raw date part. */
    public static String dateOnlyIso(String iso) {
        if (iso == null || iso.length() < 10) return iso == null ? "" : iso;
        try {
            Date parsed = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.substring(0, 10));
            if (parsed != null)
                return new SimpleDateFormat("d MMM yyyy", LOCALE).format(parsed);
        } catch (Exception ignored) {}
        return iso.substring(0, 10);
    }

    /** Uptime seconds -> "2 hari 3 jam 5 mnt" / "3 jam 5 mnt" / "5 mnt" */
    public static String uptime(long seconds) {
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        StringBuilder out = new StringBuilder();
        if (days > 0) out.append(number(days)).append(" hari ");
        if (days > 0 || hours > 0) out.append(hours).append(" jam ");
        out.append(minutes).append(" mnt");
        return out.toString();
    }

    /** Spoken duration for accessibility labels: "3 menit 48 detik" */
    public static String durationSpoken(long ms) {
        if (ms <= 0) return "";
        long totalSeconds = Math.round(ms / 1000d);
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        StringBuilder out = new StringBuilder();
        if (hours > 0) out.append(hours).append(" jam ");
        if (hours > 0 || minutes > 0) out.append(minutes).append(" menit ");
        out.append(seconds).append(" detik");
        return out.toString();
    }
}
