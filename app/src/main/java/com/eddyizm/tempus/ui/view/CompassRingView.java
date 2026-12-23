package com.eddyizm.tempus.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;

import com.eddyizm.tempus.util.PlaybackProgress;

/** A compass-dial progress ring: track, progress arc, 60 ticks (every 5th major) and a square needle at the play position. */
public class CompassRingView extends View implements PlaybackProgress.Listener {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint minor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint major = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needleEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private float fraction;

    public CompassRingView(Context context) { this(context, null); }

    public CompassRingView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        int accent = resolve(context, androidx.appcompat.R.attr.colorPrimary, 0xFFFF5A1F);
        int onSurface = resolve(context, com.google.android.material.R.attr.colorOnSurface, 0xFFECE7DA);
        int outline = resolve(context, com.google.android.material.R.attr.colorOutlineVariant, 0xFF2A2A2D);
        setupStroke(track, outline, dp(4));
        setupStroke(arc, accent, dp(4));
        setupStroke(minor, (onSurface & 0x00FFFFFF) | 0x55000000, dp(1));
        setupStroke(major, onSurface, dp(2));
        needle.setColor(accent);
        needle.setStyle(Paint.Style.FILL);
        setupStroke(needleEdge, resolve(context, com.google.android.material.R.attr.colorSurface, 0xFF0B0B0C), dp(2));
        setContentDescription(null);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static void setupStroke(Paint p, int color, float width) {
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(width); p.setStrokeCap(Paint.Cap.BUTT);
    }

    private float dp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private static int resolve(Context c, int attr, int fallback) {
        TypedValue tv = new TypedValue();
        return c.getTheme().resolveAttribute(attr, tv, true) ? tv.data : fallback;
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); PlaybackProgress.addListener(this); }
    @Override protected void onDetachedFromWindow() { PlaybackProgress.removeListener(this); super.onDetachedFromWindow(); }

    @Override
    public void onProgress(long positionMs, long durationMs) {
        float f = durationMs > 0 ? Math.min(1f, positionMs / (float) durationMs) : 0f;
        if (f != fraction) { fraction = f; postInvalidateOnAnimation(); }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = size / 2f - dp(8);
        oval.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawCircle(cx, cy, r, track);
        canvas.drawArc(oval, -90f, 360f * fraction, false, arc);
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6 - 90);
            boolean isMajor = i % 5 == 0;
            float r1 = r - dp(8), r2 = r - (isMajor ? dp(20) : dp(14));
            canvas.drawLine(cx + (float) (r1 * Math.cos(a)), cy + (float) (r1 * Math.sin(a)),
                    cx + (float) (r2 * Math.cos(a)), cy + (float) (r2 * Math.sin(a)), isMajor ? major : minor);
        }
        double na = Math.toRadians(360 * fraction - 90);
        float nx = cx + (float) (r * Math.cos(na)), ny = cy + (float) (r * Math.sin(na)), h = dp(7);
        canvas.drawRect(nx - h, ny - h, nx + h, ny + h, needle);
        canvas.drawRect(nx - h, ny - h, nx + h, ny + h, needleEdge);
    }
}
