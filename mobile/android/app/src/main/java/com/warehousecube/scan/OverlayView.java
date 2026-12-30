package com.warehousecube.scan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.opengl.Matrix;
import android.util.AttributeSet;
import android.view.View;
import com.warehousecube.scan.measure.BoxEstimate;
import com.warehousecube.scan.measure.LengthUnit;
import com.warehousecube.scan.measure.ScanTracker;

/**
 * What is drawn over the camera image: the box as a wire frame with the size along its edges
 * (green when the measurement is steady, yellow while it needs more, red when it is not to be
 * trusted), the aiming mark, and the corners set by hand.
 */
public final class OverlayView extends View {
    static final int GREEN = 0xff35d07f, YELLOW = 0xfff2a90f, RED = 0xffe5484d, WHITE = 0xffffffff;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private Shown shown;
    private LengthUnit unit = LengthUnit.IN;
    private boolean aim, frozen;
    private final float[] vp = new float[16], world = new float[4], clip = new float[4];
    private final float[] sx = new float[8], sy = new float[8], sw = new float[8];

    public OverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        text.setTextSize(15 * dp);
        text.setColor(0xff101114);
        text.setTextAlign(Paint.Align.CENTER);
        tag.setStyle(Paint.Style.FILL);
    }

    void type(Typeface face) {
        text.setTypeface(face);
    }

    /** {@code aim}: draw the aiming mark in the middle. */
    void show(Shown s, LengthUnit u, boolean aim) {
        shown = s;
        unit = u;
        this.aim = aim;
        invalidate();
    }

    private boolean project(double x, double y, double z, int i) {
        world[0] = (float) x;
        world[1] = (float) y;
        world[2] = (float) z;
        world[3] = 1;
        Matrix.multiplyMV(clip, 0, vp, 0, world, 0);
        sw[i] = clip[3];
        if (clip[3] < 0.02f) {
            return false;
        }
        sx[i] = (clip[0] / clip[3] * 0.5f + 0.5f) * getWidth();
        sy[i] = (1 - (clip[1] / clip[3] * 0.5f + 0.5f)) * getHeight();
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Shown s = shown;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (s == null || s.view == null) {
            return;
        }
        Matrix.multiplyMM(vp, 0, s.projection, 0, s.view, 0);
        int color = s.state == ScanTracker.State.STABLE ? GREEN : s.state == ScanTracker.State.UNRELIABLE ? RED : YELLOW;
        if (s.corners != null) {
            boolean[] ok = new boolean[8];
            for (int i = 0; i < 8; i++) {
                ok[i] = project(s.corners[3 * i], s.corners[3 * i + 1], s.corners[3 * i + 2], i);
            }
            if (ok[4] && ok[5] && ok[6] && ok[7]) {
                Path top = new Path();
                top.moveTo(sx[4], sy[4]);
                top.lineTo(sx[5], sy[5]);
                top.lineTo(sx[6], sy[6]);
                top.lineTo(sx[7], sy[7]);
                top.close();
                fill.setColor(color & 0x00ffffff | 0x33000000);
                canvas.drawPath(top, fill);
            }
            line.setColor(0x99000000);
            line.setStrokeWidth(5.5f * dp);
            for (int[] e : BoxEstimate.EDGES) {
                if (ok[e[0]] && ok[e[1]]) {
                    canvas.drawLine(sx[e[0]], sy[e[0]], sx[e[1]], sy[e[1]], line);
                }
            }
            line.setColor(color);
            line.setStrokeWidth(3 * dp);
            for (int[] e : BoxEstimate.EDGES) {
                if (ok[e[0]] && ok[e[1]]) {
                    canvas.drawLine(sx[e[0]], sy[e[0]], sx[e[1]], sy[e[1]], line);
                }
            }
            if (s.h > 0.005) {
                // each size on the nearest edge it belongs to: along a, along b, upright
                label(canvas, nearer(ok, 4, 5, 7, 6), unit.format(s.a), color);
                label(canvas, nearer(ok, 5, 6, 4, 7), unit.format(s.b), color);
                int up = -1;
                for (int i = 0; i < 4; i++) {
                    if (ok[i] && ok[i + 4] && (up < 0 || sw[i] + sw[i + 4] < sw[up] + sw[up + 4])) {
                        up = i;
                    }
                }
                label(canvas, up < 0 ? null : new int[] {up, up + 4}, unit.format(s.h), color);
            }
        }
        if (s.manualPoints != null) {
            fill.setColor(WHITE);
            line.setColor(WHITE);
            line.setStrokeWidth(2 * dp);
            float px = 0, py = 0;
            for (int i = 0; i < s.manualPoints.length / 3; i++) {
                if (!project(s.manualPoints[3 * i], s.manualPoints[3 * i + 1], s.manualPoints[3 * i + 2], 0)) {
                    continue;
                }
                if (i > 0 && s.corners == null) {
                    canvas.drawLine(px, py, sx[0], sy[0], line);
                }
                canvas.drawCircle(sx[0], sy[0], 6 * dp, fill);
                px = sx[0];
                py = sy[0];
            }
        }
        if (aim) {
            line.setColor(0x99000000);
            line.setStrokeWidth(4 * dp);
            mark(canvas, cx, cy);
            line.setColor(WHITE);
            line.setStrokeWidth(2 * dp);
            mark(canvas, cx, cy);
        }
    }

    private void mark(Canvas canvas, float cx, float cy) {
        float r = 14 * dp, gap = 5 * dp;
        canvas.drawLine(cx - r, cy, cx - gap, cy, line);
        canvas.drawLine(cx + gap, cy, cx + r, cy, line);
        canvas.drawLine(cx, cy - r, cx, cy - gap, line);
        canvas.drawLine(cx, cy + gap, cx, cy + r, line);
    }

    /** Of two parallel edges the one nearer to the camera, when it is in view. */
    private int[] nearer(boolean[] ok, int a0, int a1, int b0, int b1) {
        boolean a = ok[a0] && ok[a1], b = ok[b0] && ok[b1];
        if (a && b) {
            return sw[a0] + sw[a1] <= sw[b0] + sw[b1] ? new int[] {a0, a1} : new int[] {b0, b1};
        }
        return a ? new int[] {a0, a1} : b ? new int[] {b0, b1} : null;
    }

    private void label(Canvas canvas, int[] edge, String words, int color) {
        if (edge == null) {
            return;
        }
        float x = (sx[edge[0]] + sx[edge[1]]) / 2, y = (sy[edge[0]] + sy[edge[1]]) / 2;
        float w = text.measureText(words) + 16 * dp, h = 26 * dp;
        x = Math.max(w / 2 + 4 * dp, Math.min(getWidth() - w / 2 - 4 * dp, x));
        RectF box = new RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2);
        tag.setColor(color);
        canvas.drawRoundRect(box, h / 2, h / 2, tag);
        canvas.drawText(words, x, y + 5.5f * dp, text);
    }
}
