package com.zen.bmwdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * A small window that shows a close-up of the traffic light or stop sign the app is looking at,
 * with the colour it reads. It hides itself a moment after the last picture.
 */
final class FocusView extends View {
    private static final long KEEP_MS = 2500;

    private Bitmap picture;
    private String label = "";
    private int color = 0xFFFFFFFF;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF(), shot = new RectF();
    private final float px;
    private final Runnable hide = () -> { setVisibility(GONE); release(); };

    FocusView(Context c) {
        super(c);
        px = c.getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3 * px);
        text.setColor(0xFFFFFFFF);
        text.setTextSize(11 * px);
        text.setFakeBoldText(true);
        text.setTextAlign(Paint.Align.CENTER);
        back.setColor(0xCC000000);
        setVisibility(GONE);
    }

    /** takes over the picture: it is recycled when replaced or hidden */
    void show(Bitmap crop, String text, int ringColor) {
        if (crop == null || crop.isRecycled()) return;
        Bitmap old = picture;
        picture = crop;
        label = text;
        color = ringColor;
        if (old != null && old != crop) old.recycle();
        setVisibility(VISIBLE);
        removeCallbacks(hide);
        postDelayed(hide, KEEP_MS);
        invalidate();
    }

    void clear() { removeCallbacks(hide); setVisibility(GONE); release(); }

    private void release() {
        Bitmap old = picture;
        picture = null;
        if (old != null) old.recycle();
    }

    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(hide); release(); }

    @Override protected void onDraw(Canvas canvas) {
        Bitmap b = picture;
        if (b == null || b.isRecycled()) return;
        float w = getWidth(), h = getHeight(), cap = 18 * px, inset = 2 * px;
        box.set(inset, inset, w - inset, h - inset);
        canvas.drawRoundRect(box, 10 * px, 10 * px, back);
        // the close-up keeps its shape and sits inside the frame above the caption
        float availW = w - 2 * inset - 4 * px, availH = h - cap - 2 * inset - 4 * px;
        float scale = Math.min(availW / b.getWidth(), availH / b.getHeight());
        float dw = b.getWidth() * scale, dh = b.getHeight() * scale;
        float left = (w - dw) / 2f, top = inset + 2 * px + (availH - dh) / 2f;
        shot.set(left, top, left + dw, top + dh);
        canvas.drawBitmap(b, null, shot, paint);
        ring.setColor(color);
        canvas.drawRoundRect(box, 10 * px, 10 * px, ring);
        text.setColor(color);
        canvas.drawText(label, w / 2f, h - 6 * px, text);
    }
}
