package com.termux.app.home;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.activities.SettingsActivity;

/**
 * One island, one navigation, every screen. iOS glass pill at the top
 * centre; collapsed it names the current screen, tapping expands the
 * full navigation with labels. Replaces the bottom nav everywhere.
 */
public final class KaimuxIsland {

    private KaimuxIsland() {
    }

    public static void attach(Activity activity, String current) {
        float density = activity.getResources().getDisplayMetrics().density;
        java.util.function.IntFunction<Integer> dp = v -> (int) (v * density);

        final float[] interceptX = {0};
        final java.util.function.Consumer<Float>[] swipeHandler =
            new java.util.function.Consumer[1];
        LinearLayout root = new LinearLayout(activity) {
            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
                if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    interceptX[0] = event.getX();
                } else if (event.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = event.getX() - interceptX[0];
                    if (Math.abs(dx) > 24 * getResources().getDisplayMetrics().density
                            && swipeHandler[0] != null) {
                        swipeHandler[0].accept(dx);
                        interceptX[0] = event.getX();
                        return true;
                    }
                }
                return super.onInterceptTouchEvent(event);
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent event) {
                if (event.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    interceptX[0] = event.getX();
                } else if (event.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = event.getX() - interceptX[0];
                    if (Math.abs(dx) > 24 * getResources().getDisplayMetrics().density
                            && swipeHandler[0] != null) {
                        swipeHandler[0].accept(dx);
                        interceptX[0] = event.getX();
                        return true;
                    }
                }
                return super.onTouchEvent(event);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF2E2F34, 0xFF1C1D21, 0xFF121316});
        bg.setCornerRadius(dp.apply(32));
        bg.setStroke(dp.apply(1), 0x66FFFFFF);
        root.setBackground(bg);
        root.setPadding(dp.apply(14), dp.apply(8), dp.apply(14), dp.apply(8));
        root.setElevation(dp.apply(12));

        // One island, one icon. Swipe changes the icon, tap opens it.
        String[] names = {"Home", "Files", "Music", "Terminal", "GitHub", "AI", "Settings"};
        String[] labels = {"Beranda", "File", "Musik", "Terminal", "GitHub", "AI", "Pengaturan"};
        int[] icons = {R.drawable.ic_kaimux_home, R.drawable.ic_kaimux_files,
            R.drawable.ic_kaimux_music_note, R.drawable.ic_kaimux_terminal,
            R.drawable.ic_kaimux_github, R.drawable.ic_kaimux_sparkles,
            R.drawable.ic_kaimux_settings};
        Class<?>[] targets = {KaimuxHomeActivity.class, FileBrowserActivity.class,
            MusicActivity.class, TermuxActivity.class, GitHubActivity.class,
            AiActivity.class, SettingsActivity.class};
        int[] index = {0};
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(current)) index[0] = i;
        }

        ImageView icon = new ImageView(activity);
        icon.setColorFilter(0xFFFFFFFF);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
            dp.apply(28), dp.apply(28));
        iconParams.gravity = Gravity.CENTER_HORIZONTAL;
        icon.setLayoutParams(iconParams);
        root.addView(icon);

        TextView dots = new TextView(activity);
        dots.setTextColor(0xFF96D5AF);
        dots.setTextSize(8);
        dots.setGravity(Gravity.CENTER);
        root.addView(dots);

        java.util.function.IntConsumer show = i -> {
            index[0] = (i + names.length) % names.length;
            icon.setImageResource(icons[index[0]]);
            icon.setContentDescription(labels[index[0]]);
            StringBuilder sb = new StringBuilder();
            for (int d = 0; d < names.length; d++) {
                sb.append(d == index[0] ? "\u25CF" : "\u25CB");
            }
            dots.setText(sb.toString());
        };
        show.accept(index[0]);

        boolean[] suppressClick = {false};
        long[] lastSwipe = {0};
        swipeHandler[0] = dx -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastSwipe[0] < 450) return;
            lastSwipe[0] = now;
            suppressClick[0] = true;
            show.accept(index[0] + (dx < 0 ? 1 : -1));
            root.setTranslationX(dx < 0 ? dp.apply(18) : -dp.apply(18));
            root.animate().translationX(0).setDuration(260)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f))
                .start();
        };
        root.setOnClickListener(v -> {
            if (suppressClick[0]) { suppressClick[0] = false; return; }
            go(activity, targets[index[0]]);
        });

        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.topMargin = dp.apply(10);
        params.leftMargin = dp.apply(16);
        params.rightMargin = dp.apply(16);
        decor.addView(root, params);

        // Content starts below the island so nothing collides.
        View content = decor.getChildAt(0);
        if (content != null) {
            content.setPadding(content.getPaddingLeft(),
                content.getPaddingTop() + dp.apply(54),
                content.getPaddingRight(), content.getPaddingBottom());
        }
    }

    private static int iconFor(String current) {
        switch (current) {
            case "Files": return R.drawable.ic_kaimux_files;
            case "Music": return R.drawable.ic_kaimux_music_note;
            case "GitHub": return R.drawable.ic_kaimux_github;
            case "Settings": return R.drawable.ic_kaimux_settings;
            case "AI": return R.drawable.ic_kaimux_sparkles;
            case "Terminal": return R.drawable.ic_kaimux_terminal;
            default: return R.drawable.ic_kaimux_home;
        }
    }

    private static void go(Activity activity, Class<?> target) {
        if (activity.getClass() == target) return;
        activity.startActivity(new Intent(activity, target));
    }

    private static LinearLayout navItem(Activity activity, int icon, String label,
            View.OnClickListener listener) {
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout item = new LinearLayout(activity);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setLayoutParams(new LinearLayout.LayoutParams(
            (int) (62 * density), ViewGroup.LayoutParams.WRAP_CONTENT));
        ImageButton button = new ImageButton(activity);
        button.setImageResource(icon);
        button.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        button.setColorFilter(0xFFFFFFFF);
        int size = (int) (40 * density);
        button.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        button.setOnClickListener(listener);
        item.addView(button);
        TextView text = new TextView(activity);
        text.setText(label);
        text.setTextColor(0xFFC4C4CC);
        text.setTextSize(10);
        text.setGravity(Gravity.CENTER);
        item.addView(text);
        item.setOnClickListener(listener);
        return item;
    }
}
