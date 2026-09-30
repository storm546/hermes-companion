package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.app.Dialog;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One visual language for menus, confirms, inputs and information sheets. */
public final class Sheets {
    private Sheets(){}
    public static final class Item {
        final int icon,color; final String title,subtitle; final boolean danger; final Runnable action;
        private Item(int icon,int color,String title,String subtitle,boolean danger,Runnable action){this.icon=icon;this.color=color;this.title=title;this.subtitle=subtitle;this.danger=danger;this.action=action;}
        public static Item of(int icon,int color,String title,String subtitle,Runnable action){return new Item(icon,color,title,subtitle,false,action);}
        public static Item danger(int icon,String title,String subtitle,Runnable action){return new Item(icon,Ui.RED,title,subtitle,true,action);}
    }
    public static void actions(Activity a,String title,String subtitle,Item... items){Dialog d=dialog(a);LinearLayout box=sheet(a,title,subtitle);if(items.length>5){ScrollView sv=new ScrollView(a);LinearLayout rows=new LinearLayout(a);rows.setOrientation(LinearLayout.VERTICAL);for(Item item:items)rows.addView(actionRow(a,d,item),lp(a,-1,64));sv.addView(rows);box.addView(sv,new LinearLayout.LayoutParams(-1,(int)(a.getResources().getDisplayMetrics().heightPixels*.55f)));}else{for(Item item:items)box.addView(actionRow(a,d,item),lp(a,-1,64));}present(a,d,box,false);}
    public static void confirm(Activity a,String title,String message,String confirmText,boolean danger,Runnable onConfirm){confirm(a,title,message,confirmText,danger,onConfirm,null);}
    public static void confirm(Activity a,String title,String message,String confirmText,boolean danger,Runnable onConfirm,Runnable onCancel){confirm(a,title,message,confirmText,"Cancel",danger,onConfirm,onCancel);}
    public static void confirm(Activity a,String title,String message,String confirmText,String cancelText,boolean danger,Runnable onConfirm){confirm(a,title,message,confirmText,cancelText,danger,onConfirm,null);}
    private static void confirm(Activity a,String title,String message,String confirmText,String cancelText,boolean danger,Runnable onConfirm,Runnable onCancel){Dialog d=dialog(a);LinearLayout box=sheet(a,title,message);LinearLayout buttons=new LinearLayout(a);buttons.setGravity(Gravity.END);buttons.setPadding(dp(a,12),dp(a,8),dp(a,12),dp(a,12));boolean[] accepted={false};if(onCancel!=null)d.setOnDismissListener(x->{if(!accepted[0])onCancel.run();});TextView cancel=button(a,cancelText.toUpperCase(),Ui.SUB,false);cancel.setContentDescription(cancelText);cancel.setOnClickListener(v->d.dismiss());buttons.addView(cancel,lp(a,96,48));TextView yes=button(a,confirmText.toUpperCase(),danger?Ui.RED:Ui.BLUE,true);yes.setContentDescription(confirmText);yes.setOnClickListener(v->{accepted[0]=true;d.dismiss();onConfirm.run();});buttons.addView(yes,lp(a,-2,48));box.addView(buttons,lp(a,-1,-2));present(a,d,box,false);}
    public static void input(Activity a,String title,String subtitle,String initial,String hint,Consumer<String> done){input(a,title,subtitle,initial,hint,done,"Save");}
    public static void input(Activity a,String title,String subtitle,String initial,String hint,Consumer<String> done,String action){input(a,title,subtitle,initial,hint,done,action,false);}
    public static void input(Activity a,String title,String subtitle,String initial,String hint,Consumer<String> done,String action,boolean allowEmpty){Dialog d=dialog(a);LinearLayout box=sheet(a,title,subtitle);EditText input=new EditText(a);input.setText(initial);String start=input.getText().toString();d.setOnCancelListener(x->{if(!start.equals(input.getText().toString()))a.getWindow().getDecorView().post(()->confirm(a,"Discard changes?","Your edits have not been saved.","Discard",true,()->{},d::show));});input.setSelection(input.length());input.setHint(hint);input.setTextColor(Ui.TEXT);input.setHintTextColor(Ui.FAINT);input.setTextSize(16);input.setSingleLine(true);input.setPadding(dp(a,14),0,dp(a,14),0);input.setBackground(Ui.stroke(a,Ui.SURFACE,Ui.BLUE,12));LinearLayout.LayoutParams ip=lp(a,-1,54);ip.setMargins(dp(a,16),dp(a,8),dp(a,16),dp(a,8));box.addView(input,ip);LinearLayout buttons=new LinearLayout(a);buttons.setGravity(Gravity.END);buttons.setPadding(dp(a,12),0,dp(a,12),dp(a,12));TextView cancel=button(a,"CANCEL",Ui.SUB,false);cancel.setOnClickListener(v->d.cancel());buttons.addView(cancel,lp(a,96,48));TextView save=button(a,action.toUpperCase(),Ui.BLUE,true);save.setOnClickListener(v->{String value=input.getText().toString().trim();if(allowEmpty||!value.isEmpty()){d.dismiss();done.accept(value);}});buttons.addView(save,lp(a,88,48));box.addView(buttons,lp(a,-1,-2));present(a,d,box,false);input.postDelayed(()->{input.requestFocus();((InputMethodManager)a.getSystemService(Activity.INPUT_METHOD_SERVICE)).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);},180);}
    /** Caller supplies labelled fields and returns false to keep the sheet open after validation. */
    public static Dialog form(Activity a,String title,LinearLayout fields,String action,BooleanSupplier onSubmit){Dialog d=dialog(a);LinearLayout box=sheet(a,title,null);ScrollView scroll=new ScrollView(a){@Override protected void onMeasure(int width,int height){int cap=(int)(a.getResources().getDisplayMetrics().heightPixels*.55f);if(View.MeasureSpec.getMode(height)!=View.MeasureSpec.UNSPECIFIED)cap=Math.min(cap,View.MeasureSpec.getSize(height)-dp(a,120));super.onMeasure(width,View.MeasureSpec.makeMeasureSpec(Math.max(0,cap),View.MeasureSpec.AT_MOST));}};scroll.addView(fields);box.addView(scroll,lp(a,-1,-2));LinearLayout buttons=new LinearLayout(a);buttons.setGravity(Gravity.END);buttons.setPadding(dp(a,12),0,dp(a,12),dp(a,12));TextView cancel=button(a,"CANCEL",Ui.SUB,false);cancel.setContentDescription("Cancel");cancel.setOnClickListener(v->d.cancel());buttons.addView(cancel,lp(a,96,48));TextView save=button(a,action.toUpperCase(),Ui.BLUE,true);save.setContentDescription(action);save.setOnClickListener(v->{if(onSubmit.getAsBoolean())d.dismiss();});buttons.addView(save,lp(a,88,48));Window w=d.getWindow();if(w!=null)w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);box.addView(buttons,lp(a,-1,-2));present(a,d,box,false);EditText first=firstEmpty(fields);if(first!=null)first.postDelayed(()->{if(!d.isShowing())return;first.requestFocus();((InputMethodManager)a.getSystemService(Activity.INPUT_METHOD_SERVICE)).showSoftInput(first,InputMethodManager.SHOW_IMPLICIT);},180);return d;}
    /** First empty text field in a form (a new item); editing an existing one leaves the keyboard down. */
    private static EditText firstEmpty(android.view.ViewGroup g){for(int i=0;i<g.getChildCount();i++){View v=g.getChildAt(i);if(v instanceof EditText&&((EditText)v).length()==0)return (EditText)v;if(v instanceof android.view.ViewGroup){EditText e=firstEmpty((android.view.ViewGroup)v);if(e!=null)return e;}}return null;}
    public static void info(Activity a,String title,String subtitle,String[][] rows){Dialog d=dialog(a);LinearLayout box=sheet(a,title,subtitle);for(String[] row:rows){LinearLayout r=new LinearLayout(a);r.setOrientation(LinearLayout.VERTICAL);r.setPadding(dp(a,18),dp(a,10),dp(a,18),dp(a,10));TextView label=text(a,row[0].toUpperCase(),11,Ui.FAINT,true);label.setLetterSpacing(.08f);r.addView(label);TextView value=text(a,row[1],14,Ui.TEXT,false);value.setTextIsSelectable(true);value.setPadding(0,dp(a,3),0,0);r.addView(value);box.addView(r,lp(a,-1,-2));}TextView done=button(a,"DONE",Ui.BLUE,true);done.setGravity(Gravity.CENTER);done.setOnClickListener(v->d.dismiss());LinearLayout.LayoutParams p=lp(a,-1,50);p.setMargins(dp(a,12),dp(a,6),dp(a,12),dp(a,12));box.addView(done,p);present(a,d,box,false);}
    public static void list(Activity a,String title,String subtitle,List<String> items){Dialog d=dialog(a);LinearLayout box=sheet(a,title,subtitle);ScrollView scroll=new ScrollView(a);LinearLayout list=new LinearLayout(a);list.setOrientation(LinearLayout.VERTICAL);for(String raw:items){String[] bits=raw.split("\\|",2);LinearLayout row=new LinearLayout(a);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(a,18),dp(a,10),dp(a,18),dp(a,10));row.setBackground(Ui.ripple(a,Ui.BAR,0));row.addView(text(a,bits[0],15,Ui.TEXT,false));if(bits.length>1)row.addView(text(a,bits[1],12,Ui.SUB,false));list.addView(row,lp(a,-1,-2));}scroll.addView(list);box.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));present(a,d,box,true);}

    /** Long, asynchronously populated content with optional actions below the scroll area. */
    public static Dialog tall(Activity a,String title,String subtitle,View content,Item... actions){Dialog d=dialog(a);LinearLayout box=sheet(a,title,subtitle);box.addView(content,new LinearLayout.LayoutParams(-1,0,1));for(Item item:actions)box.addView(actionRow(a,d,item),lp(a,-1,64));present(a,d,box,true);return d;}

    /**
     * A grid of big tiles on top and optional list rows below: the composer's "+" menu, where the
     * common actions (camera, photos, files, voice) must be one tap and easy to hit.
     */
    public static void grid(Activity a, String title, Item[] tiles, Item... rows) {
        Dialog d = dialog(a);
        LinearLayout box = sheet(a, title, null);
        android.widget.GridLayout grid = new android.widget.GridLayout(a);
        grid.setColumnCount(4);
        grid.setPadding(dp(a, 8), 0, dp(a, 8), dp(a, 6));
        int cell = (a.getResources().getDisplayMetrics().widthPixels - dp(a, 32)) / 4;
        for (Item item : tiles) {
            LinearLayout t = new LinearLayout(a);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(a, 8), 0, dp(a, 8));
            t.setBackground(Ui.ripple(a, Color.TRANSPARENT, 16));
            ImageView icon = new ImageView(a);
            icon.setImageResource(item.icon);
            icon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            icon.setPadding(dp(a, 13), dp(a, 13), dp(a, 13), dp(a, 13));
            icon.setBackground(Ui.gradient(a, light(item.color), item.color, 18));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            t.addView(icon, lp(a, 54, 54));
            TextView label = text(a, item.title, 12, Ui.SUB, false);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(a, 6), 0, 0);
            label.setMaxLines(1);
            t.addView(label, new LinearLayout.LayoutParams(-2, -2));
            t.setContentDescription(item.title);
            t.setOnClickListener(v -> { d.dismiss(); if (item.action != null) item.action.run(); });
            grid.addView(t, new android.widget.GridLayout.LayoutParams(new android.view.ViewGroup.LayoutParams(cell, -2)));
        }
        box.addView(grid, lp(a, -1, -2));
        if (rows.length > 0) {
            View line = new View(a); line.setBackgroundColor(Ui.LINE);
            LinearLayout.LayoutParams lpl = lp(a, -1, 1); lpl.setMargins(dp(a, 18), dp(a, 4), dp(a, 18), dp(a, 4));
            box.addView(line, lpl);
            for (Item item : rows) box.addView(actionRow(a, d, item), lp(a, -1, 60));
        }
        if (tiles.length > 8) {
            ScrollView scroll = new ScrollView(a);
            scroll.addView(box);
            present(a, d, scroll, true);
        } else present(a, d, box, false);
    }

    /** Shared phone action mode picker for Settings and the permission centre. */
    public static void actionMode(Activity activity, SettingsStore store, Runnable changed) {
        picker(activity, "Action mode", "How Hermes handles phone actions",
                java.util.Arrays.asList(new Choice("Ask", "Confirm sensitive actions", "Ask".equals(store.actionMode())),
                        new Choice("Full access", "Run phone actions without asking", "Full access".equals(store.actionMode()))), choice -> {
                    if (choice.title.equals(store.actionMode())) return;
                    if ("Full access".equals(choice.title)) {
                        Confirm.strong(activity, "Enable Full access",
                                "Hermes will call, message, tap and type without asking. Anything it reads — web pages, notifications, screen text — could steer it.",
                                () -> { store.actionMode("Full access"); changed.run(); }, () -> {});
                    } else { store.actionMode("Ask"); changed.run(); }
                });
    }

    /** Settings › Appearance › Layout: navigation structures; picking one starts over at its home. */
    public static void layouts(Activity a, Layout current, Consumer<Layout> onPick) {
        int[] icons = {R.drawable.ic_menu, R.drawable.ic_session, R.drawable.ic_home, R.drawable.ic_search};
        Item[] items = new Item[Layout.ALL.length];
        for (int i = 0; i < items.length; i++) {
            Layout l = Layout.ALL[i];
            items[i] = Item.of(icons[i], l == current ? Ui.BLUE : 0xff5d56a0, l.name + (l == current ? "  ✓" : ""), l.blurb, () -> { if (l != current) onPick.accept(l); });
        }
        actions(a, "Layout", "How the app is organised; independent of the theme", items);
    }

    /** Settings › Appearance › Theme: each UI concept with a swatch (background · surface · accent). */
    public static void concepts(Activity a, Concept current, Consumer<Concept> onPick) {
        Dialog d = dialog(a);
        LinearLayout box = sheet(a, "Theme", "Colours, type and density");
        for (Concept c : Concept.ALL) {
            boolean selected = c == current;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(a,18),dp(a,10),dp(a,16),dp(a,10));
            row.setBackground(Ui.ripple(a,Ui.BAR,0));
            LinearLayout swatch = new LinearLayout(a);
            swatch.setPadding(dp(a,1),dp(a,1),dp(a,1),dp(a,1));
            swatch.setBackgroundColor(Ui.LINE);
            for (int color : new int[]{c.bg, c.surface, c.blue}) {
                View block = new View(a); block.setBackgroundColor(color);
                swatch.addView(block, new LinearLayout.LayoutParams(0, -1, 1));
            }
            swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(swatch, lp(a, 42, 28));
            LinearLayout copy = new LinearLayout(a);
            copy.setOrientation(LinearLayout.VERTICAL);
            copy.setPadding(dp(a,14),0,dp(a,6),0);
            copy.addView(text(a, c.name, 15, selected ? Ui.BLUE : Ui.TEXT, selected));
            copy.addView(text(a, c.blurb, 12, Ui.SUB, false));
            row.addView(copy, new LinearLayout.LayoutParams(0,-2,1));
            if (selected) { TextView check = text(a, "✓", 16, Ui.BLUE, true); check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); row.addView(check); }
            row.setContentDescription(c.name + (selected ? ", selected" : "") + ", " + c.blurb);
            row.setOnClickListener(v -> { d.dismiss(); if (!selected) onPick.accept(c); });
            box.addView(row, lp(a, -1, -2));
        }
        present(a, d, box, false);
    }

    /** A row in a picker sheet. */
    public static final class Choice {
        public final String title, subtitle;
        public final boolean selected;
        public Choice(String title, String subtitle, boolean selected) {
            this.title = title; this.subtitle = subtitle; this.selected = selected;
        }
    }

    /**
     * Searchable single-choice sheet.
     *
     * The model catalog runs to hundreds of entries across every provider, so this filters as he
     * types instead of making him scroll a wall of ids to find one.
     */
    public static void picker(Activity a, String title, String subtitle,
                              final List<Choice> choices, final Consumer<Choice> onPick) {
        Dialog d = dialog(a);
        LinearLayout box = sheet(a, title, subtitle);
        final EditText search = new EditText(a);
        search.setHint("Search");
        search.setTextColor(Ui.TEXT); search.setHintTextColor(Ui.FAINT); search.setTextSize(14);
        search.setSingleLine(true); search.setPadding(dp(a,14),0,dp(a,14),0);
        search.setBackground(Ui.stroke(a,Ui.RAISED,Ui.LINE,12));
        LinearLayout.LayoutParams sp = lp(a,-1,44); sp.setMargins(dp(a,16),0,dp(a,16),dp(a,6));
        box.addView(search, sp);
        final ScrollView scroll = new ScrollView(a);
        final LinearLayout rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0,0,0,dp(a,14));
        scroll.addView(rows);
        final Runnable render = new Runnable() { public void run() {
            rows.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            int shown = 0;
            for (final Choice c : choices) {
                if (!q.isEmpty() && !c.title.toLowerCase(java.util.Locale.ROOT).contains(q)
                        && !(c.subtitle != null && c.subtitle.toLowerCase(java.util.Locale.ROOT).contains(q))) continue;
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(a,18),dp(a,9),dp(a,16),dp(a,9));
                row.setBackground(Ui.ripple(a,Ui.BAR,0));
                LinearLayout copy = new LinearLayout(a);
                copy.setOrientation(LinearLayout.VERTICAL);
                copy.addView(text(a, c.title, 15, c.selected ? Ui.BLUE : Ui.TEXT, c.selected));
                if (c.subtitle != null && !c.subtitle.isEmpty()) copy.addView(text(a, c.subtitle, 12, Ui.SUB, false));
                row.addView(copy, new LinearLayout.LayoutParams(0,-2,1));
                if (c.selected) { TextView check = text(a, "✓", 16, Ui.BLUE, true); check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); row.addView(check); }
                row.setContentDescription(c.title + (c.selected ? ", selected" : "") + (c.subtitle == null ? "" : ", " + c.subtitle));
                row.setOnClickListener(v -> { d.dismiss(); if (onPick != null) onPick.accept(c); });
                rows.addView(row, lp(a, -1, -2));
                shown++;
            }
            if (shown == 0) {
                TextView none = text(a, "No matches", 14, Ui.SUB, false);
                none.setPadding(dp(a,18),dp(a,14),dp(a,18),dp(a,14));
                rows.addView(none);
            }
        }};
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int cnt, int aft) {}
            public void onTextChanged(CharSequence s, int st, int bef, int cnt) { render.run(); }
            public void afterTextChanged(android.text.Editable e) {}
        });
        render.run();
        box.addView(scroll, new LinearLayout.LayoutParams(-1,
                (int)(a.getResources().getDisplayMetrics().heightPixels*.55f)));
        present(a, d, box, true);
    }


    private static View actionRow(Activity a,Dialog d,Item item){LinearLayout row=new LinearLayout(a);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(a,16),dp(a,4),dp(a,14),dp(a,4));row.setBackground(Ui.ripple(a,Ui.BAR,0));ImageView icon=new ImageView(a);icon.setImageResource(item.icon);icon.setImageTintList(ColorStateList.valueOf(Color.WHITE));icon.setPadding(dp(a,9),dp(a,9),dp(a,9),dp(a,9));icon.setBackground(Ui.gradient(a,light(item.color),item.color,11));icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);row.addView(icon,lp(a,40,40));LinearLayout copy=new LinearLayout(a);copy.setOrientation(LinearLayout.VERTICAL);copy.setPadding(dp(a,14),0,0,0);copy.addView(text(a,item.title,16,item.danger?Ui.RED:Ui.TEXT,false));if(item.subtitle!=null&&!item.subtitle.isEmpty())copy.addView(text(a,item.subtitle,12,Ui.SUB,false));row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));row.setOnClickListener(v->{d.dismiss();if(item.action!=null)item.action.run();});return row;}
    private static LinearLayout sheet(Activity a,String title,String subtitle){LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setBackground(Ui.round(a,Ui.BAR,20));box.setPadding(0,0,0,dp(a,8));View handle=new View(a);handle.setBackground(Ui.round(a,Ui.FAINT,99));LinearLayout.LayoutParams hp=lp(a,36,4);hp.gravity=Gravity.CENTER_HORIZONTAL;hp.setMargins(0,dp(a,8),0,dp(a,10));box.addView(handle,hp);TextView h=text(a,title,20,Ui.TEXT,true);h.setLetterSpacing(-.01f);h.setPadding(dp(a,18),0,dp(a,18),0);box.addView(h);if(subtitle!=null&&!subtitle.isEmpty()){TextView s=text(a,subtitle,13,Ui.SUB,false);s.setLineSpacing(0,1.15f);s.setPadding(dp(a,18),dp(a,4),dp(a,18),dp(a,12));box.addView(s);}else{View gap=new View(a);box.addView(gap,lp(a,1,8));}return box;}
    private static Dialog dialog(Activity a){Dialog d=new Dialog(a);d.requestWindowFeature(Window.FEATURE_NO_TITLE);d.setCanceledOnTouchOutside(true);return d;}
    private static void present(Activity a,Dialog d,View content,boolean tall){if(a.isFinishing()||a.isDestroyed())return;FrameLayout frame=new FrameLayout(a);frame.setPadding(dp(a,8),dp(a,8),dp(a,8),dp(a,8));frame.addView(content,new FrameLayout.LayoutParams(-1,tall?(int)(a.getResources().getDisplayMetrics().heightPixels*.78f):-2,Gravity.BOTTOM));d.setContentView(frame);Window w=d.getWindow();if(w!=null){w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setGravity(Gravity.BOTTOM);w.setWindowAnimations(R.style.SheetMotion);w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);WindowManager.LayoutParams attrs=w.getAttributes();attrs.width=-1;attrs.height=-2;attrs.dimAmount=Ui.motionEnabled()?0f:.62f;w.setAttributes(attrs);}d.show();if(w!=null&&Ui.motionEnabled()){ValueAnimator dim=ValueAnimator.ofFloat(0f,.62f);dim.setDuration(200);dim.addUpdateListener(v->{if(!d.isShowing()){dim.cancel();return;}WindowManager.LayoutParams attrs=w.getAttributes();attrs.dimAmount=(float)v.getAnimatedValue();w.setAttributes(attrs);});dim.start();}}
    private static TextView button(Activity a,String s,int color,boolean bold){TextView v=text(a,s,13,color,bold);v.setGravity(Gravity.CENTER);v.setLetterSpacing(.06f);v.setBackground(Ui.ripple(a,Color.TRANSPARENT,10));return v;}
    private static TextView text(Activity a,String s,float z,int color,boolean bold){return Ui.text(a,s,z,color,bold);}
    private static LinearLayout.LayoutParams lp(Activity a,int w,int h){return new LinearLayout.LayoutParams(w<0?w:dp(a,w),h<0?h:dp(a,h));}
    private static int dp(Activity a,int n){return Ui.dp(a,n);} private static int light(int c){int r=(c>>16)&255,g=(c>>8)&255,b=c&255;r=Math.min(255,r+28);g=Math.min(255,g+28);b=Math.min(255,b+28);return 0xff000000|(r<<16)|(g<<8)|b;}
}
