package com.euphonia.blood;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/**
 * Renders the live 15-band parametric EQ frequency-response curve computed
 * directly by Blood's native RBJ biquad DSP engine (BloodBridge.customResponseDb).
 */
public final class EqCurveView extends View {
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curvePath = new Path();
    private final Path fillPath = new Path();

    private double[] gainsDb = new double[15];
    private double preampDb = 0.0;
    private boolean eqEnabled = true;
    private int primaryColor = 0xFFC9FB00;
    private int secondaryColor = 0xFF38E5B7;
    private int bgColor = 0xFF011E22;

    public EqCurveView(Context context) {
        super(context);
        gridPaint.setColor(0x33A1CACE);
        gridPaint.setStrokeWidth(2f);
        zeroPaint.setColor(0x66A1CACE);
        zeroPaint.setStrokeWidth(2.5f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(5f);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        labelPaint.setColor(0xBBA1CACE);
        labelPaint.setTextSize(24f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void updateState(double[] gains, double preamp, boolean enabled, int primary, int secondary, int bg) {
        if (gains != null && gains.length == 15) {
            System.arraycopy(gains, 0, this.gainsDb, 0, 15);
        }
        this.preampDb = preamp;
        this.eqEnabled = enabled;
        this.primaryColor = primary;
        this.secondaryColor = secondary;
        this.bgColor = bg;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padX = 28f;
        float padTop = 24f;
        float padBot = 36f;
        float plotW = w - padX * 2f;
        float plotH = h - padTop - padBot;
        float midY = padTop + plotH * 0.5f;

        canvas.drawColor(bgColor);

        // Horizontal dB guide lines (+8, +4, 0, -4, -8)
        for (int db = -8; db <= 8; db += 4) {
            float y = midY - (db / 10f) * (plotH * 0.5f);
            canvas.drawLine(padX, y, w - padX, y, db == 0 ? zeroPaint : gridPaint);
        }

        // Compute curve points from Blood RBJ biquad engine on log-frequency axis (20 Hz -> 20 kHz)
        int steps = 96;
        double minLog = Math.log10(20.0);
        double maxLog = Math.log10(20000.0);
        curvePath.reset();
        fillPath.reset();

        for (int i = 0; i <= steps; i++) {
            float t = (float) i / steps;
            double freq = Math.pow(10.0, minLog + (maxLog - minLog) * t);
            double db = eqEnabled ? BloodBridge.customResponseDb(gainsDb, preampDb, 48000.0, freq) : 0.0;
            if (db > 10.0) db = 10.0;
            if (db < -10.0) db = -10.0;
            float x = padX + plotW * t;
            float y = midY - (float) (db / 10.0) * (plotH * 0.5f);
            if (i == 0) {
                curvePath.moveTo(x, y);
                fillPath.moveTo(x, midY);
                fillPath.lineTo(x, y);
            } else {
                curvePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }
        fillPath.lineTo(padX + plotW, midY);
        fillPath.close();

        int strokeColor = eqEnabled ? primaryColor : 0xFF557075;
        int gradTop = (strokeColor & 0x00FFFFFF) | 0x66000000;
        int gradBot = (secondaryColor & 0x00FFFFFF) | 0x08000000;
        fillPaint.setShader(new LinearGradient(0, padTop, 0, padTop + plotH, gradTop, gradBot, Shader.TileMode.CLAMP));
        canvas.drawPath(fillPath, fillPaint);

        linePaint.setColor(strokeColor);
        canvas.drawPath(curvePath, linePaint);

        // Draw key frequency axis labels
        int[] labels = {32, 125, 500, 2000, 8000, 16000};
        for (int hz : labels) {
            float t = (float) ((Math.log10(hz) - minLog) / (maxLog - minLog));
            float x = padX + plotW * t;
            canvas.drawLine(x, padTop, x, padTop + plotH, gridPaint);
            canvas.drawText(BloodBridge.bandLabel(hz), x, h - 10f, labelPaint);
        }

        // Draw 15 ISO band dots
        dotPaint.setColor(eqEnabled ? secondaryColor : 0xFF557075);
        for (int i = 0; i < 15; i++) {
            int hz = BloodBridge.bandFreqHz(i);
            float t = (float) ((Math.log10(hz) - minLog) / (maxLog - minLog));
            float x = padX + plotW * t;
            double db = eqEnabled ? BloodBridge.customResponseDb(gainsDb, preampDb, 48000.0, hz) : 0.0;
            if (db > 10.0) db = 10.0;
            if (db < -10.0) db = -10.0;
            float y = midY - (float) (db / 10.0) * (plotH * 0.5f);
            canvas.drawCircle(x, y, 5.5f, dotPaint);
        }
    }
}
