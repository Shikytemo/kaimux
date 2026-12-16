package com.termux.app.home;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import com.termux.R;

/**
 * Shared icon-only bottom navigation: destinations stay silent until a long
 * press previews their name. Every main page embeds it so navigation is always
 * one tap away.
 *
 * The bar is real glass: on Android 12+ it snapshots the content underneath,
 * downscaled to a quarter, and blurs it with RenderEffect. Refresh is
 * throttled and the snapshot bitmap is reused, unlike a per-frame full-screen
 * capture. Below Android 12 it falls back to the translucent dark fill.
 */
public class KaimuxBottomNav extends FrameLayout {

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
    private static final float SNAPSHOT_SCALE = 0.25f;
    private static final long REFRESH_MIN_MS = 160;

    private final ImageView[] mIcons = new ImageView[IDS.length];
    private final View[] mItems = new View[IDS.length];
    private final LinearLayout mRow;
    private final ImageView mBackdrop;
    private final View mTint;
    private int mActive = R.id.nav_home;
    private Listener mListener;
    private Bitmap mSnapshot;
    private long mLastRefresh;
    private boolean mRefreshing;

    private final ViewTreeObserver.OnPreDrawListener mPreDraw = () -> {
        refreshBackdrop(false);
        return true;
    };

    public KaimuxBottomNav(Context context) {
        this(context, null);
    }

    public KaimuxBottomNav(Context context, AttributeSet attrs) {
        super(context, attrs);
        setElevation(dp(10));
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(28));
            }
        });

        mBackdrop = new ImageView(context);
        mBackdrop.setScaleType(ImageView.ScaleType.FIT_XY);
        addView(mBackdrop, new LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mTint = new View(context);
        mTint.setBackgroundResource(R.drawable.bg_kaimux_nav);
        addView(mTint, new LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mRow = new LinearLayout(context);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        mRow.setGravity(Gravity.CENTER_VERTICAL);
        mRow.setPadding(dp(6), dp(5), dp(6), dp(5));
        addView(mRow, new LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < IDS.length; i++) addItem(i);
        applyActive();
    }

    /**
     * Height comes from the icon row only. The backdrop and tint are
     * match_parent, so without this the bar would measure itself as tall as
     * the whole screen.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        mRow.measure(widthMeasureSpec,
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int width = resolveSize(mRow.getMeasuredWidth(), widthMeasureSpec);
        int height = mRow.getMeasuredHeight();
        int exactW = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        int exactH = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        mBackdrop.measure(exactW, exactH);
        mTint.measure(exactW, exactH);
        mRow.measure(exactW, exactH);
        setMeasuredDimension(width, height);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getViewTreeObserver().addOnPreDrawListener(mPreDraw);
            post(() -> refreshBackdrop(true));
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(mPreDraw);
        super.onDetachedFromWindow();
    }

    /**
     * Snapshot only the strip under the bar, at quarter size, at most every
     * {@link #REFRESH_MIN_MS} ms. The bar hides itself while the root draws
     * into the offscreen canvas, so it never blurs its own reflection.
     */
    private void refreshBackdrop(boolean force) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || mRefreshing) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - mLastRefresh < REFRESH_MIN_MS) return;
        View root = getRootView();
        if (root == null || root == this) return;
        mLastRefresh = now;
        mRefreshing = true;
        try {
            int sw = Math.max(1, Math.round(w * SNAPSHOT_SCALE));
            int sh = Math.max(1, Math.round(h * SNAPSHOT_SCALE));
            if (mSnapshot == null || mSnapshot.getWidth() != sw || mSnapshot.getHeight() != sh) {
                mSnapshot = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            }
            int[] loc = new int[2];
            int[] rootLoc = new int[2];
            getLocationOnScreen(loc);
            root.getLocationOnScreen(rootLoc);
            Canvas canvas = new Canvas(mSnapshot);
            canvas.scale(SNAPSHOT_SCALE, SNAPSHOT_SCALE);
            canvas.translate(-(loc[0] - rootLoc[0]), -(loc[1] - rootLoc[1]));
            setVisibility(INVISIBLE);
            root.draw(canvas);
            setVisibility(VISIBLE);
            mBackdrop.setImageBitmap(mSnapshot);
            mBackdrop.setRenderEffect(RenderEffect.createBlurEffect(
                dp(18), dp(18), Shader.TileMode.CLAMP));
        } catch (Exception ignored) {
            setVisibility(VISIBLE);
        } finally {
            mRefreshing = false;
        }
    }

    private void addItem(int index) {
        LinearLayout item = new LinearLayout(getContext());
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(12), dp(12), dp(12), dp(12));
        item.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        item.setContentDescription(getContext().getString(LABELS[index]));

        ImageView icon = new ImageView(getContext());
        icon.setImageResource(ICONS[index]);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
        item.addView(icon);

        final int id = IDS[index];
        item.setOnClickListener(v -> select(id));
        item.setOnLongClickListener(v -> {
            showNamePreview(v, LABELS[index]);
            return true;
        });
        mRow.addView(item);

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
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false);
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
        // Instant tab switch, like a web hash route: no transition.
        if (context instanceof android.app.Activity) {
            ((android.app.Activity) context).overridePendingTransition(0, 0);
        }
    }
}
