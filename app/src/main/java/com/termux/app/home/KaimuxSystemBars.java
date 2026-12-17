package com.termux.app.home;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.Window;

/**
 * The app applies night mode after the window is created, so the status bar
 * keeps the light-theme surface color unless it is painted again explicitly.
 */
public final class KaimuxSystemBars {

    private KaimuxSystemBars() {}

    public static void apply(Activity activity) {
        if (activity == null) return;
        Window window = activity.getWindow();
        int surface = resolve(activity, com.google.android.material.R.attr.colorSurface,
            Color.BLACK);
        window.setStatusBarColor(surface);
        window.setNavigationBarColor(surface);

        boolean light = isLight(surface);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        flags = light
            ? flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            : flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            flags = light
                ? flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                : flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    private static int resolve(Activity activity, int attribute, int fallback) {
        TypedValue value = new TypedValue();
        if (activity.getTheme().resolveAttribute(attribute, value, true)
            && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
            && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return fallback;
    }

    private static boolean isLight(int color) {
        double luminance = 0.299 * Color.red(color)
            + 0.587 * Color.green(color)
            + 0.114 * Color.blue(color);
        return luminance > 160;
    }
}
