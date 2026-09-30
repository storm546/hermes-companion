package cloud.stormlabs.hermescompanion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** The profile-switch transition: accent flood from the logo, logo + name in, then the chat fades in. */
final class SwitchOverlay {
    private SwitchOverlay() {}

    /** Mid-tone hues that read on all four concepts (light Paper through black Midnight). */
    static final int[] PALETTE = {0xff4f86c6, 0xff8b6aae, 0xffc06868, 0xff4f9a83, 0xffc0873f, 0xff3aa5b8, 0xffb5628f, 0xff7d9a3c};

    /** Stable accent for a profile: same id, same colour, on every launch. */
    static int accent(String id) { return PALETTE[((id == null ? 0 : id.hashCode()) & 0x7fffffff) % PALETTE.length]; }

    /** {@code t} of the way from {@code a} to {@code b}, per channel. */
    static int mix(int a, int b, float t) {
        int r = 0xff000000;
        for (int s = 0; s <= 16; s += 8) r |= Math.round(((a >> s) & 255) * (1 - t) + ((b >> s) & 255) * t) << s;
        return r;
    }

    static GradientDrawable ring(int color, int px) {
        GradientDrawable d = new GradientDrawable(); d.setShape(GradientDrawable.OVAL); d.setColor(0); d.setStroke(px, color); return d;
    }

    static final class Overlay extends FrameLayout {
        final View logo; final TextView name, sub;
        Overlay(Context c, String profile, int accent) {
            super(c);
            setBackgroundColor(mix(Ui.BG, accent, .3f)); setClickable(true);
            LinearLayout col = new LinearLayout(c); col.setOrientation(LinearLayout.VERTICAL); col.setGravity(Gravity.CENTER);
            logo = Ui.hermesLogo(c, 96); logo.setBackground(ring(accent, Ui.dp(c, 3)));
            col.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 96), Ui.dp(c, 96)));
            name = Ui.text(c, profile, 26, Ui.TEXT, true); name.setGravity(Gravity.CENTER); name.setPadding(0, Ui.dp(c, 20), 0, 0);
            sub = Ui.text(c, "Switching…", 14, Ui.SUB, false); sub.setGravity(Gravity.CENTER); sub.setPadding(0, Ui.dp(c, 4), 0, 0);
            col.addView(name); col.addView(sub);
            addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }

        /** Fade out and remove (a failed switch, or the chat is ready underneath). */
        void dismiss() {
            animate().alpha(0).setDuration(Ui.motionEnabled() ? 200 : 0).withEndAction(() -> { if (getParent() != null) ((ViewGroup) getParent()).removeView(this); }).start();
        }
    }

    /** The finished overlay, instantly: MainActivity's splash and ChatActivity's first frame. */
    static Overlay still(Activity a, String profile, String id) {
        Overlay o = new Overlay(a, profile, accent(id));
        ((ViewGroup) a.getWindow().getDecorView()).addView(o, new FrameLayout.LayoutParams(-1, -1));
        return o;
    }

    /** Flood from {@code origin} (screen centre when null), logo and name in, then {@code done}. dir &gt; 0: name enters from the right. */
    static void play(Activity a, View origin, String profile, String id, int dir, Consumer<Overlay> done) {
        Overlay o = still(a, profile, id);
        if (!Ui.motionEnabled()) { o.post(() -> done.accept(o)); return; }
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        int[] loc = new int[2]; int x = dm.widthPixels / 2, y = dm.heightPixels / 2;
        if (origin != null) { origin.getLocationOnScreen(loc); x = loc[0] + origin.getWidth() / 2; y = loc[1] + origin.getHeight() / 2; }
        final int cx = x, cy = y;
        o.setVisibility(View.INVISIBLE);
        o.logo.setAlpha(0); o.logo.setScaleX(.5f); o.logo.setScaleY(.5f); o.logo.setRotation(-30f * dir);
        float shift = Ui.dp(a, 56) * dir;
        for (TextView t : new TextView[]{o.name, o.sub}) { t.setAlpha(0); t.setTranslationX(shift); }
        o.post(() -> {
            float r = (float) Math.hypot(Math.max(cx, dm.widthPixels - cx), Math.max(cy, dm.heightPixels - cy));
            Animator reveal = ViewAnimationUtils.createCircularReveal(o, cx, cy, 0, r);
            reveal.setDuration(350);
            reveal.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator an) { o.postDelayed(() -> done.accept(o), 150); } });
            o.setVisibility(View.VISIBLE); reveal.start();
            o.logo.animate().alpha(1).scaleX(1).scaleY(1).rotation(0).setStartDelay(120).setDuration(300).start();
            o.name.animate().alpha(1).translationX(0).setStartDelay(200).setDuration(260).start();
            o.sub.animate().alpha(1).translationX(0).setStartDelay(260).setDuration(260).start();
        });
    }
}
