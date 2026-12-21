package com.example.converter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** ছবির ওপর ৪টা কোণা টেনে কাগজের কিনারা ঠিক করার ভিউ */
class ScanCropView extends View {
    private Bitmap bmp;
    private final float[] pts = new float[8];   // বিটম্যাপের পিক্সেলে: TL, TR, BR, BL
    private float scale = 1f, ox, oy;
    private int drag = -1;
    private final Paint pBmp = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    ScanCropView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        pLine.setColor(0xFFFFD166);
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(2.5f * d);
        pFill.setColor(0x22FFD166);
        pFill.setStyle(Paint.Style.FILL);
        pDot.setColor(0xFFFFFFFF);
        pDot.setStyle(Paint.Style.FILL);
    }

    void setBitmap(Bitmap b, float[] corners) {
        bmp = b;
        System.arraycopy(corners, 0, pts, 0, 8);
        invalidate();
    }

    /** TL, TR, BR, BL — বিটম্যাপের পিক্সেল স্থানাঙ্কে */
    float[] getCorners() { return pts.clone(); }

    private void layoutFit() {
        if (bmp == null) return;
        float vw = getWidth(), vh = getHeight();
        scale = Math.min(vw / bmp.getWidth(), vh / bmp.getHeight());
        ox = (vw - bmp.getWidth() * scale) / 2f;
        oy = (vh - bmp.getHeight() * scale) / 2f;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (bmp == null) return;
        layoutFit();
        c.drawBitmap(bmp, null, new RectF(ox, oy, ox + bmp.getWidth() * scale, oy + bmp.getHeight() * scale), pBmp);
        Path p = new Path();
        for (int i = 0; i < 4; i++) {
            float x = ox + pts[2 * i] * scale, y = oy + pts[2 * i + 1] * scale;
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.close();
        c.drawPath(p, pFill);
        c.drawPath(p, pLine);
        for (int i = 0; i < 4; i++) {
            float x = ox + pts[2 * i] * scale, y = oy + pts[2 * i + 1] * scale;
            c.drawCircle(x, y, 13 * d, pDot);
            c.drawCircle(x, y, 13 * d, pLine);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null) return false;
        layoutFit();
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = 48 * d;
                drag = -1;
                for (int i = 0; i < 4; i++) {
                    float px = ox + pts[2 * i] * scale, py = oy + pts[2 * i + 1] * scale;
                    float dist = (float) Math.hypot(x - px, y - py);
                    if (dist < best) { best = dist; drag = i; }
                }
                if (drag >= 0 && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return drag >= 0;
            }
            case MotionEvent.ACTION_MOVE:
                if (drag >= 0) {
                    pts[2 * drag] = Math.max(0, Math.min(bmp.getWidth(), (x - ox) / scale));
                    pts[2 * drag + 1] = Math.max(0, Math.min(bmp.getHeight(), (y - oy) / scale));
                    invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                drag = -1;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return false;
        }
    }
}
