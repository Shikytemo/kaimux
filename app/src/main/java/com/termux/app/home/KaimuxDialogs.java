package com.termux.app.home;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.termux.R;

/**
 * Every dialog/popup uses the same Home glass: gradient white .11 -> .03 -> .08
 * over near-opaque dark, border white .20, radius 24, text #F4F0EF / #C4C7C7,
 * no green. Use {@link #builder(Context)} / {@link #materialBuilder(Context)}
 * instead of the raw builders, or call {@link #glassify(Dialog)} after show().
 */
public final class KaimuxDialogs {

    private static final int TEXT = 0xFFF4F0EF;
    private static final int TEXT_VARIANT = 0xFFC4C7C7;

    private KaimuxDialogs() { }

    /** AppCompat builder whose show() returns a glass dialog. */
    public static AlertDialog.Builder builder(Context context) {
        return new AlertDialog.Builder(context) {
            @NonNull
            @Override
            public AlertDialog show() {
                return glassify(super.show());
            }
        };
    }

    /** Material builder whose show() returns a glass dialog. */
    public static MaterialAlertDialogBuilder materialBuilder(Context context) {
        return new MaterialAlertDialogBuilder(context) {
            @NonNull
            @Override
            public AlertDialog show() {
                return glassify(super.show());
            }
        };
    }

    /** Apply the glass surface + text/button/slider colors to a shown dialog. */
    public static <T extends Dialog> T glassify(T dialog) {
        if (dialog == null) return null;
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(R.drawable.bg_kaimux_dialog);
            WindowManager.LayoutParams params = window.getAttributes();
            window.setAttributes(params);
            BlurFocus.blurBehind(window);
            View decor = window.getDecorView();
            if (decor != null) {
                styleTree(decor);
            }
        }
        if (dialog instanceof AlertDialog) {
            AlertDialog alert = (AlertDialog) dialog;
            styleButton(alert.getButton(AlertDialog.BUTTON_POSITIVE), Color.WHITE);
            styleButton(alert.getButton(AlertDialog.BUTTON_NEGATIVE), TEXT_VARIANT);
            styleButton(alert.getButton(AlertDialog.BUTTON_NEUTRAL), TEXT_VARIANT);
            ListView list = alert.getListView();
            if (list != null) {
                list.setDivider(new ColorDrawable(0x1FFFFFFF));
                list.setDividerHeight(1);
                // Rows are created lazily; style once laid out.
                list.post(() -> styleTree(list));
            }
        }
        return dialog;
    }

    private static void styleButton(Button button, int color) {
        if (button != null) button.setTextColor(color);
    }

    private static void styleTree(View view) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(TEXT);
        }
        if (view instanceof SeekBar) {
            SeekBar bar = (SeekBar) view;
            ColorStateList white = ColorStateList.valueOf(Color.WHITE);
            bar.setThumbTintList(white);
            bar.setProgressTintList(white);
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x40FFFFFF));
        } else if (view instanceof ProgressBar) {
            ProgressBar bar = (ProgressBar) view;
            ColorStateList white = ColorStateList.valueOf(Color.WHITE);
            bar.setProgressTintList(white);
            bar.setIndeterminateTintList(white);
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x40FFFFFF));
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                styleTree(group.getChildAt(i));
            }
        }
    }
}
