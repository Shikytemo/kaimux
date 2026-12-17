package com.termux.app.home;

import android.view.View;
import android.view.ViewGroup;

import androidx.appcompat.widget.Toolbar;

import com.termux.R;

/** Pins library toolbar labels to Indonesian, matching the rest of the UI. */
final class KaimuxToolbarLabels {

    private KaimuxToolbarLabels() {
    }

    static void apply(Toolbar toolbar) {
        toolbar.post(() -> relabel(toolbar));
    }

    private static void relabel(View view) {
        CharSequence description = view.getContentDescription();
        if (description != null && "More options".contentEquals(description)) {
            view.setContentDescription(view.getContext().getString(R.string.kaimux_overflow_options));
            // Overflow ships 40dp wide; widen to the 48dp touch target.
            int min = Math.round(48 * view.getResources().getDisplayMetrics().density);
            view.setMinimumWidth(min);
            view.setMinimumHeight(min);
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params != null && params.width > 0 && params.width < min) {
                params.width = min;
                view.setLayoutParams(params);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                relabel(group.getChildAt(i));
        }
    }
}
