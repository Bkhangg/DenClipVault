package com.bkggds.denclipvault;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * A small Material-style switch drawn by hand: rounded track, circular thumb and a short
 * slide animation. Framework Switch is themed by the device (colour, size, extra text) and
 * looked out of place inside the settings cards, so this keeps the sheet consistent.
 */
class Toggle extends View {

    interface OnChange {
        void onChanged(boolean on);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private final Context ctx;

    private final int trackOn;
    private final int trackOff;
    private final int thumbOn;
    private final int thumbOff;

    private boolean on;
    private float pos;
    private OnChange listener;
    private ValueAnimator animator;

    Toggle(Context c, boolean checked, int trackOn, int trackOff, int thumbOn, int thumbOff) {
        super(c);
        this.ctx = c;
        this.on = checked;
        this.pos = checked ? 1f : 0f;
        this.trackOn = trackOn;
        this.trackOff = trackOff;
        this.thumbOn = thumbOn;
        this.thumbOff = thumbOff;
        setClickable(true);
        setFocusable(true);
    }

    void setOnChange(OnChange l) {
        listener = l;
    }

    boolean isChecked() {
        return on;
    }

    void toggle() {
        setChecked(!on, true);
        if (listener != null) listener.onChanged(on);
    }

    void setChecked(boolean checked, boolean animate) {
        if (on == checked && animate) return;
        on = checked;
        float target = checked ? 1f : 0f;
        if (animator != null) animator.cancel();
        if (!animate) {
            pos = target;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(pos, target);
        animator.setDuration(170L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            pos = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(U.dp(ctx, 46), U.dp(ctx, 28));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int h = getHeight();
        int w = getWidth();
        float radius = h / 2f;

        // track: blends from off-colour to on-colour with the thumb position
        track.set(0, 0, w, h);
        paint.setColor(blend(trackOff, trackOn, pos));
        canvas.drawRoundRect(track, radius, radius, paint);

        // thumb
        float inset = U.dp(ctx, 3);
        float thumbR = radius - inset;
        float left = inset + thumbR;
        float right = w - inset - thumbR;
        float cx = left + (right - left) * pos;
        paint.setColor(blend(thumbOff, thumbOn, pos));
        canvas.drawCircle(cx, radius, thumbR, paint);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        toggle();
        return true;
    }

    private static int blend(int from, int to, float t) {
        float f = Math.max(0f, Math.min(1f, t));
        int a = (int) (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }
}
