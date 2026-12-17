package com.termux.app.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;

import com.google.android.material.card.MaterialCardView;

/**
 * Glass surface used by every Kaimux card. The card fill stays translucent
 * (termux_glass_surface) so wallpaper and the ambient background show through,
 * and this view paints the iOS-style gloss on top: a white gradient that
 * fades down the top half plus a 1dp catchlight along the top edge.
 *
 * No backdrop blur here on purpose. Cards sit in a scroll view over a mostly
 * static background, so per-frame blur would cost frame rate for nothing.
 * Real backdrop blur lives on the floating bottom nav, where content
 * actually moves underneath. See DESIGN.md.
 */
public class KaimuxGlassCard extends MaterialCardView {

    private final Paint mGlossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final android.graphics.Path mClipPath = new android.graphics.Path();
    private LinearGradient mGloss;

    public KaimuxGlassCard(Context context) {
        super(context);
        init();
    }

    public KaimuxGlassCard(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public KaimuxGlassCard(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        mHighlightPaint.setStyle(Paint.Style.STROKE);
        mHighlightPaint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density));
        mHighlightPaint.setColor(0x59FFFFFF);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Gloss: bright at the top edge, gone by 55% of the height.
        mGloss = new LinearGradient(0, 0, 0, h * 0.55f,
            new int[]{0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        float radius = getRadius();
        mRect.set(0, 0, w, h);
        mClipPath.rewind();
        mClipPath.addRoundRect(mRect, radius, radius, android.graphics.Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || mGloss == null) return;
        float radius = getRadius();
        canvas.save();
        canvas.clipPath(mClipPath);
        mGlossPaint.setShader(mGloss);
        canvas.drawRect(mRect, mGlossPaint);
        canvas.restore();
        // Top catchlight, inset so it follows the rounded corners.
        float inset = radius * 0.6f;
        float y = mHighlightPaint.getStrokeWidth() / 2f;
        canvas.drawLine(inset, y, w - inset, y, mHighlightPaint);
    }
}
