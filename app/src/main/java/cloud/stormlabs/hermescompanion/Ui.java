package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.animation.LayoutTransition;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.TouchDelegate;
import android.view.WindowInsets;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.animation.DecelerateInterpolator;

public final class Ui {
    /** Return to the caller, or open chat when a direct entry has no caller. */
    public static void back(Activity activity) {
        if (activity.isTaskRoot()) activity.startActivity(new Intent(activity, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN_CHAT, true));
        activity.finish();
    }
    // Neutral graphite lets blue mean "interactive" rather than tinting every surface.
    public static final int BG=0xff101214, BAR=0xff171a1e, SURFACE=0xff1d2126, RAISED=0xff252a31;
    public static final int LINE=0xff30363f, TEXT=0xfff1f3f5, SUB=0xffa1a9b4, FAINT=0xff8590a0;
    public static final int BLUE=0xff5a9cf4, BLUE_DARK=0xff23578f, GREEN=0xff38c992, AMBER=0xffe7b24c, RED=0xffed6b72;
    private Ui(){}
    /** TargetSdk-35 devices enforce edge-to-edge; opt back into inset-fitted bars for our fixed-chrome layout. */
    public static void legacyWindowInsets(Activity a){if(android.os.Build.VERSION.SDK_INT>=35)a.getWindow().setDecorFitsSystemWindows(true);}
    public static int dp(Context c,int v){return Math.round(v*c.getResources().getDisplayMetrics().density);}
    public static boolean motionEnabled(){return ValueAnimator.areAnimatorsEnabled();}
    public static void fadeIn(View v){
        if(!motionEnabled()){v.setAlpha(1f);return;}
        v.animate().cancel();v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
    }
    public static void riseIn(View v){
        if(!motionEnabled()){v.setAlpha(1f);v.setTranslationY(0);return;}
        v.animate().cancel();v.setAlpha(0f);v.setTranslationY(dp(v.getContext(),8));
        v.animate().alpha(1f).translationY(0).setDuration(200).setInterpolator(new DecelerateInterpolator()).start();
    }
    public static void showFade(View v){
        if(v.getVisibility()==View.VISIBLE)return;
        v.setVisibility(View.VISIBLE);fadeIn(v);
    }
    public static void swapIcon(ImageButton v,int res,String description){
        v.setContentDescription(description);
        if(java.util.Objects.equals(v.getTag(),res))return;
        v.setTag(res);
        v.animate().cancel();
        if(!motionEnabled()){v.setImageResource(res);v.setAlpha(1f);v.setScaleX(1f);v.setScaleY(1f);return;}
        v.animate().alpha(0f).scaleX(.88f).scaleY(.88f).setDuration(80)
                .withEndAction(()->{v.setImageResource(res);v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(100).setInterpolator(new DecelerateInterpolator()).start();}).start();
    }
    public static void appearing(ViewGroup group){
        if(!motionEnabled())return;
        LayoutTransition t=new LayoutTransition();
        t.disableTransitionType(LayoutTransition.CHANGING);
        t.disableTransitionType(LayoutTransition.CHANGE_APPEARING);
        t.disableTransitionType(LayoutTransition.CHANGE_DISAPPEARING);
        t.setDuration(180);
        t.setInterpolator(LayoutTransition.APPEARING,new DecelerateInterpolator());
        t.setInterpolator(LayoutTransition.DISAPPEARING,new DecelerateInterpolator());
        group.setLayoutTransition(t);
    }
    public static void pressFeedback(View v){
        v.setOnTouchListener((target,event)->{
            int action=event.getActionMasked();
            if((action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)
                    && !(target.getBackground() instanceof RippleDrawable)){
                float scale=action==MotionEvent.ACTION_DOWN&&target.isEnabled()&&motionEnabled()?.97f:1f;
                target.animate().scaleX(scale).scaleY(scale).setDuration(150)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            return false;
        });
    }
    public static TextView text(Context c,String value,float size,int color,boolean bold){TextView v=new TextView(c);v.setText(value);v.setTextSize(size);v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);return v;}
    /** Shared reminder on both landing screens; dismissal lasts until screen control connects again. */
    public static View screenControlReminder(Activity a, SettingsStore store) {
        LinearLayout row = new LinearLayout(a); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 12), dp(a, 8), dp(a, 4), dp(a, 8));
        row.setBackground(stroke(a, SURFACE, 0x66e7b24c, 12));
        LinearLayout.LayoutParams margins = new LinearLayout.LayoutParams(-1, -2);
        margins.setMargins(dp(a, 9), dp(a, 9), dp(a, 9), 0); row.setLayoutParams(margins);
        TextView message = text(a, "Screen control was turned off (usually after an update).", 12, TEXT, false);
        row.addView(message, new LinearLayout.LayoutParams(0, -2, 1));
        TextView action = text(a, "Turn it on", 12, BLUE, true);
        action.setGravity(Gravity.CENTER); action.setContentDescription("Turn on screen control in Accessibility settings");
        action.setBackground(ripple(a, Color.TRANSPARENT, 10));
        action.setOnClickListener(v -> a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        row.addView(action, new LinearLayout.LayoutParams(dp(a, 78), dp(a, 48)));
        TextView close = text(a, "×", 24, SUB, false);
        close.setGravity(Gravity.CENTER); close.setContentDescription("Dismiss screen control reminder");
        close.setBackground(ripple(a, Color.TRANSPARENT, 10));
        close.setOnClickListener(v -> { store.dismissScreenControlReminder(); row.setVisibility(View.GONE); });
        row.addView(close, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        row.setVisibility(View.GONE);
        return row;
    }
    public static GradientDrawable round(Context c,int fill,int radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(c,radius));return d;}
    public static GradientDrawable stroke(Context c,int fill,int stroke,int radius){GradientDrawable d=round(c,fill,radius);d.setStroke(dp(c,1),stroke);return d;}
    public static GradientDrawable gradient(Context c,int top,int bottom,int radius){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});d.setCornerRadius(dp(c,radius));return d;}
    public static Drawable ripple(Context c,int fill,int radius){return new RippleDrawable(ColorStateList.valueOf(0x225a9cf4),round(c,fill,radius),null);}
    public static GradientDrawable circle(int fill){GradientDrawable d=new GradientDrawable();d.setShape(GradientDrawable.OVAL);d.setColor(fill);return d;}
    public static ImageButton icon(Context c,int res,String description){ImageButton b=new ImageButton(c);b.setImageResource(res);b.setContentDescription(description);b.setBackgroundColor(Color.TRANSPARENT);b.setImageTintList(ColorStateList.valueOf(SUB));b.setPadding(dp(c,10),dp(c,10),dp(c,10),dp(c,10));pressFeedback(b);return b;}
    /** Expand a small control's hit area in an ancestor without changing its layout. An ancestor holds one TouchDelegate, so one control per ancestor. */
    public static void touchTarget(View target, ViewGroup ancestor) {
        target.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (target.getWidth() == 0 || target.getHeight() == 0) return;
            Rect bounds = new Rect(0, 0, target.getWidth(), target.getHeight());
            ancestor.offsetDescendantRectToMyCoords(target, bounds);
            int size = dp(target.getContext(), 48);
            bounds.inset(-Math.max(0, (size - bounds.width() + 1) / 2), -Math.max(0, (size - bounds.height() + 1) / 2));
            if (bounds.left < 0) bounds.offset(-bounds.left, 0);
            if (bounds.right > ancestor.getWidth()) bounds.offset(ancestor.getWidth() - bounds.right, 0);
            if (bounds.top < 0) bounds.offset(0, -bounds.top);
            if (bounds.bottom > ancestor.getHeight()) bounds.offset(0, ancestor.getHeight() - bounds.bottom);
            ancestor.setTouchDelegate(new TouchDelegate(bounds, target));
        });
    }
    public static TextView avatar(Context c,String title,int color,int size){String clean=title==null?"H":title.trim();String initial=clean.isEmpty()?"H":clean.substring(0,1).toUpperCase();TextView v=text(c,initial,size*.34f,Color.WHITE,true);v.setGravity(Gravity.CENTER);v.setBackground(circle(color));return v;}
    /** Lighten a colour per channel (adding to the packed int overflows one channel into the next). */
    public static int lighten(int c, int amount) {
        int r = Math.min(255, ((c >> 16) & 255) + amount), g = Math.min(255, ((c >> 8) & 255) + amount), b = Math.min(255, (c & 255) + amount);
        return (c & 0xff000000) | (r << 16) | (g << 8) | b;
    }
    public static int avatarColor(String id){int[] colors={0xff4f86c6,0xff6f64c2,0xffc06868,0xff4f9a83,0xffb07a47,0xff8b6aae};int h=id==null?0:id.hashCode();return colors[(h&0x7fffffff)%colors.length];}

    /**
     * Fit the layout to the system bars and to the soft keyboard.
     *
     * The app draws edge to edge, so the window is never resized for either: the header sat under the
     * status bar clock, and with the keyboard open the composer and its send button sat behind it —
     * invisible, untappable, with a tap aimed at send landing on the keyboard instead. Padding the
     * column by both insets puts the chrome back where the system expects it.
     *
     * On API 35+ legacyWindowInsets opts the decor back into fitting the windows, so the bars are
     * already accounted for there and only the IME is left to this helper.
     */
    public static void fitInsets(final View root, final View column) {
        final int l = column.getPaddingLeft(), t = column.getPaddingTop(), r = column.getPaddingRight();
        final int fallbackTop = statusBarHeight(column.getContext());
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int rawTop, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    rawTop = bars.top;
                    // One UI in gesture mode under-reports navigationBars(), so the swipe area is
                    // unioned in: on its own the dock and composer sat under the gesture handle.
                    android.graphics.Insets bottomBars = insets.getInsets(
                            WindowInsets.Type.navigationBars() | WindowInsets.Type.systemGestures());
                    bottom = Math.max(insets.getInsets(WindowInsets.Type.ime()).bottom,
                                      Math.max(bars.bottom, bottomBars.bottom));
                } else {
                    rawTop = insets.getSystemWindowInsetTop();
                    bottom = Math.max(insets.getSystemWindowInsetBottom(), 0);
                }
                // On API 35+ setDecorFitsSystemWindows is ignored for targetSdk 35 apps, so nothing
                // insets our content and the reported top can be zero. Fall back to the real status
                // bar height rather than stacking the header under the clock.
                int top = rawTop > 0 ? rawTop : fallbackTop;
                column.setPadding(l, t + top, r, bottom);
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    /** Real status-bar height from the framework, used when no inset is reported. */
    private static int statusBarHeight(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? c.getResources().getDimensionPixelSize(id) : dp(c, 24);
    }

    /**
     * Lift a floating view — the capture dock — clear of the navigation and gesture area.
     *
     * The dock is a sibling of the scrolling column rather than a child of it, so the padding
     * fitInsets applies to the column never reached it and the record button sat under the swipe
     * handle. Gesture mode is unioned in because One UI under-reports navigationBars() there.
     */
    public static void liftAboveSystemBars(final View view) {
        final int l = view.getPaddingLeft(), t = view.getPaddingTop(), r = view.getPaddingRight(), b = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int bottom, left = 0, right = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets nav = insets.getInsets(
                            WindowInsets.Type.navigationBars() | WindowInsets.Type.systemGestures());
                    bottom = nav.bottom; left = nav.left; right = nav.right;
                } else {
                    bottom = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(l + left, t, r + right, b + bottom);
                return insets;
            }
        });
        view.requestApplyInsets();
    }

    /** Kept as a named call for screens that only care about the keyboard. */
    public static void keepAboveKeyboard(final View root, final View column) {
        fitInsets(root, column);
    }
}
