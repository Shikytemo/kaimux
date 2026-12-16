package com.termux.app.home;

import android.content.Context;
import android.content.Intent;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import com.termux.R;

/**
 * Shared icon-only bottom navigation: destinations stay silent until a long
 * press previews their name. Every main page embeds it so navigation is always
 * one tap away.
 */
public class KaimuxBottomNav extends LinearLayout {

    public interface Listener {
        void onNavSelected(int id);
    }

    private static final int[] IDS = {
        R.id.nav_home, R.id.nav_files, R.id.nav_music, R.id.nav_github, R.id.nav_terminal
    };
    private static final int[] ICONS = {
        R.drawable.ic_kaimux_home, R.drawable.ic_kaimux_folder, R.drawable.ic_kaimux_music_note,
        R.drawable.ic_kaimux_github, R.drawable.ic_kaimux_prompt
    };
    private static final int[] LABELS = {
        R.string.kaimux_nav_home, R.string.kaimux_nav_files, R.string.kaimux_nav_music,
        R.string.kaimux_nav_github, R.string.kaimux_nav_terminal
    };

    private static final int COLOR_ACTIVE = 0xFFF4F4F5;
    private static final int COLOR_IDLE = 0xFFA1A1AA;

    private final ImageView[] mIcons = new ImageView[IDS.length];
    private final View[] mItems = new View[IDS.length];
    private int mActive = R.id.nav_home;
    private Listener mListener;

    public KaimuxBottomNav(Context context) {
        this(context, null);
    }

    public KaimuxBottomNav(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundResource(R.drawable.bg_kaimux_nav);
        setElevation(dp(10));
        setPadding(dp(6), dp(5), dp(6), dp(5));
        for (int i = 0; i < IDS.length; i++) addItem(i);
        applyActive();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void addItem(int index) {
        LinearLayout item = new LinearLayout(getContext());
        item.setOrientation(HORIZONTAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(12), dp(12), dp(12), dp(12));
        item.setLayoutParams(new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        item.setContentDescription(getContext().getString(LABELS[index]));

        ImageView icon = new ImageView(getContext());
        icon.setImageResource(ICONS[index]);
        icon.setLayoutParams(new LayoutParams(dp(22), dp(22)));
        item.addView(icon);

        final int id = IDS[index];
        item.setOnClickListener(v -> select(id));
        item.setOnLongClickListener(v -> {
            showNamePreview(v, LABELS[index]);
            return true;
        });
        addView(item);

        mItems[index] = item;
        mIcons[index] = icon;
    }

    /** Icons stay silent; the destination name only appears while long-pressing. */
    private void showNamePreview(View anchor, int label) {
        TextView preview = new TextView(getContext());
        preview.setText(label);
        preview.setTextSize(11);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextColor(COLOR_ACTIVE);
        preview.setBackgroundResource(R.drawable.bg_kaimux_nav);
        preview.setPadding(dp(14), dp(7), dp(14), dp(7));
        int spec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        preview.measure(spec, spec);

        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int x = location[0] + anchor.getWidth() / 2 - preview.getMeasuredWidth() / 2;
        int y = location[1] - preview.getMeasuredHeight() - dp(8);

        PopupWindow popup = new PopupWindow(preview,
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, false);
        popup.setBackgroundDrawable(new ColorDrawable(0x00000000));
        popup.setOutsideTouchable(true);
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
        anchor.postDelayed(popup::dismiss, 1300);
    }

    public void setActive(int id) {
        mActive = id;
        applyActive();
    }

    public int getActive() {
        return mActive;
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    private void select(int id) {
        if (id == mActive) return;
        mActive = id;
        applyActive();
        if (mListener != null) {
            mListener.onNavSelected(id);
        } else {
            navigate(id);
        }
    }

    private void applyActive() {
        for (int i = 0; i < IDS.length; i++) {
            boolean active = IDS[i] == mActive;
            mIcons[i].setColorFilter(active ? COLOR_ACTIVE : COLOR_IDLE, PorterDuff.Mode.SRC_IN);
            mItems[i].setBackgroundResource(active ? R.drawable.bg_kaimux_nav_item : 0);
        }
    }

    private void navigate(int id) {
        Context context = getContext();
        Class<?> target;
        if (id == R.id.nav_files) {
            target = FileBrowserActivity.class;
        } else if (id == R.id.nav_music) {
            target = MusicActivity.class;
        } else if (id == R.id.nav_github) {
            target = GitHubAuth.isConnected(context) ? GitHubActivity.class
                : GitHubConnectActivity.class;
        } else if (id == R.id.nav_terminal) {
            target = com.termux.app.TermuxActivity.class;
        } else {
            target = KaimuxHomeActivity.class;
        }
        Intent intent = new Intent(context, target);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }
}
