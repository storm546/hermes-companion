package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.animation.LayoutTransition;
import android.animation.ValueAnimator;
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
                .putExtra(MainActivity.EXTRA_OPEN_HOME, true));
        activity.finish();
    }
    // Colours come from the active Concept (Settings › Appearance); Graphite is the default.
    // BLUE is the concept's accent ("interactive"), whatever its hue.
    public static int BG, BAR, SURFACE, RAISED, LINE, TEXT, SUB, FAINT;
    public static int BLUE, BLUE_DARK, GREEN, AMBER, RED;
    public static int LINK, CODE, CODE_BG, CODE_TEXT, MINE_TOP, MINE_BOTTOM, MINE_META;
    public static Concept concept;
    /** Navigation structure (Settings › Appearance › Layout); Classic is the default. */
    public static Layout layout = Layout.CLASSIC;
    public static Typeface BOLD;
    static { use(Concept.GRAPHITE); }
    private Ui(){}
    /** Copy a concept's palette and tokens into the shared fields. */
    static void use(Concept k){
        concept=k;BG=k.bg;BAR=k.bar;SURFACE=k.surface;RAISED=k.raised;LINE=k.line;TEXT=k.text;SUB=k.sub;FAINT=k.faint;
        BLUE=k.blue;BLUE_DARK=k.blueDark;GREEN=k.green;AMBER=k.amber;RED=k.red;
        LINK=k.link;CODE=k.code;CODE_BG=k.codeBg;CODE_TEXT=k.codeText;MINE_TOP=k.mineTop;MINE_BOTTOM=k.mineBottom;MINE_META=k.mineMeta;
        BOLD=k.mono?Typeface.create(Typeface.MONOSPACE,Typeface.BOLD):Typeface.DEFAULT_BOLD;
    }
    /** Load the stored concept (cheap: SharedPreferences are cached). */
    public static void apply(Context c){SettingsStore s=new SettingsStore(c);use(Concept.byId(s.uiConcept()));layout=Layout.byId(s.uiLayout());}
    /** Switch layout and start over at its home screen in a fresh task. */
    public static void switchLayout(Activity a,Layout l){
        new SettingsStore(a).uiLayout(l.id);layout=l;
        a.startActivity(new Intent(a,MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_HOME,true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }
    private static final java.util.Map<Activity,Boolean> screens=new java.util.WeakHashMap<>();
    /** Switch concept and rebuild every open screen so the change shows at once. */
    public static void switchTo(Context c,Concept k){
        new SettingsStore(c).uiConcept(k.id);use(k);
        for(Activity a:new java.util.ArrayList<>(screens.keySet()))if(a!=null&&!a.isFinishing()&&!a.isDestroyed())a.recreate();
    }
    /**
     * Called first thing in every screen's onCreate: applies the concept (theme for text fields and
     * the monospace font, light system bars for Paper) and remembers the screen for switchTo.
     * TargetSdk-35 devices enforce edge-to-edge; opt back into inset-fitted bars for our fixed-chrome layout.
     */
    public static void legacyWindowInsets(Activity a){
        apply(a);screens.put(a,true);
        if(themed(a)&&concept!=Concept.GRAPHITE)a.setTheme(concept.light?R.style.AppTheme_Paper:concept.mono?R.style.AppTheme_Terminal:R.style.AppTheme_Midnight);
        if(concept.light){
            int flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if(Build.VERSION.SDK_INT>=27)flags|=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            View decor=a.getWindow().getDecorView();decor.setSystemUiVisibility(decor.getSystemUiVisibility()|flags);
        }
        if(android.os.Build.VERSION.SDK_INT>=35)a.getWindow().setDecorFitsSystemWindows(true);
    }
    /** Only screens on the app theme are re-themed; translucent ones keep theirs. */
    private static boolean themed(Activity a){
        try{return a.getPackageManager().getActivityInfo(a.getComponentName(),0).getThemeResource()==R.style.AppTheme;}catch(Exception e){return false;}
    }
    /** A Graphite-tuned literal colour, or its concept-token stand-in elsewhere (keeps Graphite pixel-identical). */
    public static int pick(int graphite,int token){return concept==Concept.GRAPHITE?graphite:token;}
    /** Padding/margin in dp scaled by the concept's density (Paper roomier, Midnight/Terminal tighter). */
    public static int space(Context c,int v){return dp(c,Math.round(v*concept.density));}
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
    public static TextView text(Context c,String value,float size,int color,boolean bold){TextView v=new TextView(c);v.setText(value);v.setTextSize(size*concept.type);v.setTextColor(color);if(bold)v.setTypeface(BOLD);else if(concept.mono)v.setTypeface(Typeface.MONOSPACE);return v;}
    /** Shared reminder on both landing screens; dismissal lasts until screen control connects again. */
    public static View screenControlReminder(Activity a, SettingsStore store) {
        LinearLayout row = new LinearLayout(a); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 12), dp(a, 8), dp(a, 4), dp(a, 8));
        row.setBackground(stroke(a, SURFACE, (AMBER&0xffffff)|0x66000000, 12));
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
    public static GradientDrawable round(Context c,int fill,int radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(c,radius)*concept.radius);return d;}
    public static GradientDrawable stroke(Context c,int fill,int stroke,int radius){GradientDrawable d=round(c,fill,radius);d.setStroke(dp(c,1),stroke);return d;}
    public static GradientDrawable gradient(Context c,int top,int bottom,int radius){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});d.setCornerRadius(dp(c,radius)*concept.radius);return d;}
    public static Drawable ripple(Context c,int fill,int radius){return new RippleDrawable(ColorStateList.valueOf((BLUE&0xffffff)|0x22000000),round(c,fill,radius),null);}
    /** Bordered surface with a ripple clipped to its shape: the look of every tappable card/button in chat. */
    public static Drawable press(Context c,int fill,int stroke,int radius){return new RippleDrawable(ColorStateList.valueOf((BLUE&0xffffff)|0x33000000),stroke(c,fill,stroke,radius),round(c,Color.WHITE,radius));}
    /** A 40dp-high pill button: optional tinted icon + label, ripple, concept-scaled corners. */
    public static TextView pillButton(Context c,String label,int iconRes,int fill,int stroke,int color){
        TextView b=text(c,label,13,color,true);b.setGravity(Gravity.CENTER);b.setMinHeight(dp(c,40));b.setMinWidth(dp(c,40));
        b.setPadding(dp(c,14),0,dp(c,14),0);b.setBackground(press(c,fill,stroke,20));b.setClickable(true);
        if(iconRes!=0){Drawable d=c.getDrawable(iconRes).mutate();d.setTint(color);d.setBounds(0,0,dp(c,16),dp(c,16));b.setCompoundDrawablesRelative(d,null,null,null);b.setCompoundDrawablePadding(dp(c,6));}
        return b;
    }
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
    /**
     * Branded Hermes mark: custom-drawn winged H on its own filled blue circle. Fixed brand blues
     * (not Concept colours) so it reads as a badge on every theme, including Paper's light background.
     * Path/shader are built once per size in onSizeChanged, not per frame.
     */
    public static View hermesLogo(Context c,int size){return new HermesLogoView(c,size);}
    /** Icon V5e (matches the launcher icon): glossy blue orb, stencil H, tilted orbit with one node. Drawn in the 108-unit icon grid. */
    private static final class HermesLogoView extends View {
        private static final android.graphics.Path H=new android.graphics.Path(),BACK=new android.graphics.Path(),FRONT=new android.graphics.Path();
        static {
            for(float[] r:new float[][]{{38,34,47,51},{38,57,47,74},{61,34,70,51},{61,57,70,74},{49.5f,50.5f,58.5f,57.5f}})H.addRect(r[0],r[1],r[2],r[3],android.graphics.Path.Direction.CW);
            android.graphics.RectF orbit=new android.graphics.RectF(14,40,94,68);BACK.addArc(orbit,180,180);FRONT.addArc(orbit,0,180);
        }
        private final android.graphics.Paint p=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RadialGradient orb=new android.graphics.RadialGradient(41,30,68.5f,new int[]{0xff86c6ff,0xff3f86e6,0xff163f82},new float[]{0,.5f,1},android.graphics.Shader.TileMode.CLAMP);
        HermesLogoView(Context c,int size){super(c);setLayerType(View.LAYER_TYPE_SOFTWARE,null);setContentDescription("Hermes mark");setMinimumWidth(dp(c,size));setMinimumHeight(dp(c,size));}
        @Override protected void onDraw(android.graphics.Canvas canvas){super.onDraw(canvas);float s=Math.min(getWidth(),getHeight());if(s<=0)return;
            canvas.save();canvas.translate((getWidth()-s)/2f,(getHeight()-s)/2f);canvas.scale(s/108f,s/108f);
            p.setStyle(android.graphics.Paint.Style.FILL);p.setShader(orb);p.setShadowLayer(8,0,5,0x55000000);canvas.drawCircle(54,54,50.76f,p);p.clearShadowLayer();p.setShader(null);
            p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(2.7f);p.setColor(0x66d9eeff);canvas.drawCircle(54,54,48.6f,p);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            canvas.save();canvas.rotate(-22,54,54);p.setStrokeWidth(3);p.setColor(0x73d6ebff);canvas.drawPath(BACK,p);canvas.restore();
            p.setStyle(android.graphics.Paint.Style.FILL);p.setColor(Color.WHITE);canvas.drawPath(H,p);
            canvas.save();canvas.rotate(-22,54,54);p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(3.4f);p.setColor(0xffd6ebff);canvas.drawPath(FRONT,p);
            p.setStyle(android.graphics.Paint.Style.FILL);p.setColor(Color.WHITE);canvas.drawCircle(88.64f,61,5.2f,p);canvas.restore();
            canvas.restore();
        }
    }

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
