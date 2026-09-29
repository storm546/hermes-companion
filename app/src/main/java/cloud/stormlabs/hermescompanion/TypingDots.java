package cloud.stormlabs.hermescompanion;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Soft pulsing dots while nothing has streamed yet. */
final class TypingDots extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator anim = ValueAnimator.ofFloat(0, 1);
    private float t;

    TypingDots(Context c) {
        super(c);
        anim.setDuration(220); anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.REVERSE); anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> { long phase = SystemClock.uptimeMillis() % 440; t = phase <= 220 ? phase / 220f : (440 - phase) / 220f; invalidate(); });
        setContentDescription("Hermes is thinking");
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (Ui.motionEnabled()) anim.start(); }
    @Override protected void onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow(); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(Ui.dp(getContext(), 44), Ui.dp(getContext(), 20)); }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, cy = getHeight() / 2f;
        for (int i = 0; i < 3; i++) {
            p.setColor(0xffc9d3e0);
            p.setAlpha(Ui.motionEnabled() ? (int)(100 + 155 * Math.max(0f, 1f - Math.abs(t - i * .35f))) : 180);
            c.drawCircle(d * (8 + i * 13), cy, d * 3.6f, p);
        }
    }
}
