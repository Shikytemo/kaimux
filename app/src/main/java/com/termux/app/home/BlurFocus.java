package com.termux.app.home;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

/**
 * Blur-focus transitions (Kaii 2026-12-18): camera focus pull between
 * screens — old screen blurs out (110ms), new screen enters from blur to
 * sharp (260ms). Real blur needs API 31+ (RenderEffect / window blur
 * behind); below that it degrades to a short fade, never a crash.
 * Blur only runs during the transition, never while idle or scrolling.
 */
public final class BlurFocus {
    private BlurFocus() { }

    private static View content(Activity a) {
        if (a == null || a.getWindow() == null) return null;
        return a.getWindow().getDecorView().findViewById(android.R.id.content);
    }

    private static void apply(View v, float radiusPx, float alpha) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            v.setRenderEffect(radiusPx > 0.5f
                ? RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                : null);
        }
        v.setAlpha(alpha);
    }

    /** New screen: blur -> sharp. Call after setContentView/setContent. */
    public static void enter(Activity a) {
        if (a == null || a.getWindow() == null) return;
        a.getWindow().getDecorView().post(() -> {
            View v = content(a);
            if (v == null) return;
            float density = v.getResources().getDisplayMetrics().density;
            ValueAnimator anim = ValueAnimator.ofFloat(1f, 0f);
            anim.setDuration(260);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(x -> {
                float t = (Float) x.getAnimatedValue();
                apply(v, 22f * density * t, 0.55f + 0.45f * (1f - t));
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator x) { apply(v, 0f, 1f); }
                @Override public void onAnimationCancel(Animator x) { apply(v, 0f, 1f); }
            });
            anim.start();
        });
    }

    /** Old screen: sharp -> blur, then run the navigation. */
    public static void exitThen(Activity a, Runnable nav) {
        View v = content(a);
        if (v == null) { nav.run(); return; }
        float density = v.getResources().getDisplayMetrics().density;
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(110);
        anim.addUpdateListener(x -> {
            float t = (Float) x.getAnimatedValue();
            apply(v, 18f * density * t, 1f - 0.4f * t);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator x) {
                nav.run();
                // Reset so returning to this screen is sharp, not stuck blurred.
                v.postDelayed(() -> apply(v, 0f, 1f), 350);
            }
        });
        anim.start();
    }

    /** Dialog/sheet window: blur what is behind it, not just dim it. */
    public static void blurBehind(Window window) {
        if (window == null) return;
        WindowManager.LayoutParams p = window.getAttributes();
        p.dimAmount = 0.35f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            window.setBackgroundBlurRadius(64);
        }
        window.setAttributes(p);
    }

    /** View sheet (Terminal): blur siblings behind the sheet, sheet sharp. */
    public static void setBackgroundBlurred(Activity a, boolean blurred, View sheet) {
        if (sheet == null || !(sheet.getParent() instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup parent = (android.view.ViewGroup) sheet.getParent();
        float density = sheet.getResources().getDisplayMetrics().density;
        ValueAnimator anim = ValueAnimator.ofFloat(blurred ? 0f : 1f, blurred ? 1f : 0f);
        anim.setDuration(200);
        anim.addUpdateListener(x -> {
            float t = (Float) x.getAnimatedValue();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (child != sheet) apply(child, 14f * density * t, 1f);
            }
        });
        anim.start();
    }
}
