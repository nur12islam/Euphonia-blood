package com.euphonia.blood;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

/** Displays the exact compensated filter plan. No JNI during drawing. */
public final class EqCurveView extends View {
    interface BandEditor { void change(int band, int tenths); }
    private BandEditor editor;
    private final float dp = getResources().getDisplayMetrics().density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curve = new Path();
    private final int[] bands = new int[15];
    private final int[] labels = {32, 125, 500, 2000, 8000, 16000};
    private ResonanceProcessor.Plan plan;
    private int primary, secondary;
    private int drag = -1;
    private float lastY;
    private double maxHz;
    private float floor;

    public EqCurveView(Context context) {
        super(context);
        for (int i = 0; i < bands.length; i++) bands[i] = BloodBridge.bandFreqHz(i);
        setContentDescription("Frequency response. Drag a band vertically or use the sliders below.");
    }

    void setBandEditor(BandEditor value) { editor = value; }

    void updateState(ResonanceProcessor.Plan next, int accent, int highlight, int bg) {
        if (plan == next) return;
        plan = next;
        primary = next.enabled ? accent : 0xff89999c;
        secondary = next.enabled ? highlight : 0xff89999c;
        maxHz = Math.min(20000, plan.rate * 0.49);
        floor = -12;
        for (int i = 0; i < 112; i++) {
            floor = Math.min(floor, (float)Math.floor(plan.point(i) / 6) * 6);
        }
        setBackgroundColor(bg);
        invalidate();
    }

    private float x(double hz) {
        return 18 * dp + (getWidth() - 36 * dp) * (float)(Math.log(hz / 20) / Math.log(maxHz / 20));
    }

    private float y(double db) {
        return 18 * dp + (getHeight() - 46 * dp) * (float)(db / floor);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (plan == null) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(10 * dp);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeWidth(dp);
        paint.setColor(0x999bb9ba);
        for (int hz : labels) {
            if (hz <= maxHz) canvas.drawText(BloodBridge.bandLabel(hz), x(hz), getHeight() - 8 * dp, paint);
        }
        paint.setColor(0x338abac2);
        for (int i = 0; i <= 4; i++) {
            float h = y(floor * i / 4);
            canvas.drawLine(x(20), h, x(maxHz), h, paint);
        }
        for (int hz : bands) if (hz <= maxHz) canvas.drawLine(x(hz), y(0), x(hz), y(floor), paint);
        curve.reset();
        curve.moveTo(x(20), y(plan.point(0)));
        for (int i = 1; i <= 96; i++) {
            curve.lineTo(x(20) + (x(maxHz) - x(20)) * i / 96, y(plan.point(i)));
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp * 2);
        paint.setColor(primary);
        canvas.drawPath(curve, paint);
        curve.lineTo(x(maxHz), y(floor));
        curve.lineTo(x(20), y(floor));
        curve.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, y(0), 0, y(floor),
            (primary & 0xffffff) | 0x48000000, primary & 0xffffff, Shader.TileMode.CLAMP));
        canvas.drawPath(curve, paint);
        paint.setShader(null);
        paint.setColor(secondary);
        for (int i = 0; i < bands.length; i++) {
            if (bands[i] <= maxHz) canvas.drawCircle(x(bands[i]), y(plan.point(97 + i)), dp * (i == drag ? 6 : 3), paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (plan == null || !plan.enabled || editor == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float nearest = dp * 22;
                for (int i = 0; i < bands.length; i++) {
                    if (bands[i] > maxHz) continue;
                    float d = (float)Math.hypot(event.getX() - x(bands[i]), event.getY() - y(plan.point(97 + i)));
                    if (d < nearest) { nearest = d; drag = i; }
                }
                if (drag == -1) return false;
                lastY = event.getY();
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (drag < 0) return false;
                int change = Math.round((lastY - event.getY()) / dp);
                if (change != 0) {
                    editor.change(drag, change);
                    lastY -= change * dp;
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                drag = -1;
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            default: return true;
        }
    }
}
