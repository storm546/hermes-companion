package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.Base64;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Renders {@link Markdown} blocks as native views: styled text, code cards, tables and images. */
final class MarkdownView {
    private MarkdownView() {}

    /** Fetches remote image bytes (with auth when the URL is on the Hermes server). */
    interface Fetcher { byte[] fetch(String url) throws Exception; }

    private static final ExecutorService DECODE = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    static View render(Activity a, String markdown, int color, float size, View.OnLongClickListener longClick, Fetcher fetcher) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        List<Markdown.Block> blocks = Markdown.parse(markdown);
        boolean first = true;
        for (Markdown.Block b : blocks) {
            View v;
            int top = first ? 0 : dp(a, 6);
            switch (b.kind) {
                case HEADING: {
                    TextView t = text(a, b.text, color, size * (b.level <= 1 ? 1.3f : b.level == 2 ? 1.18f : 1.06f), longClick);
                    t.setTypeface(Ui.BOLD);
                    v = t; top = first ? 0 : dp(a, 10);
                    break;
                }
                case CODE: v = code(a, b.text, b.extra, longClick); top = first ? 0 : dp(a, 8); break;
                case QUOTE: {
                    LinearLayout q = new LinearLayout(a);
                    View bar = new View(a); bar.setBackgroundColor(Ui.BLUE);
                    q.addView(bar, new LinearLayout.LayoutParams(dp(a, 3), -1));
                    View inner = render(a, b.text, Ui.SUB, size, longClick, fetcher);
                    inner.setPadding(dp(a, 10), 0, 0, 0);
                    q.addView(inner, new LinearLayout.LayoutParams(0, -2, 1));
                    v = q;
                    break;
                }
                case BULLET: case ORDERED: {
                    LinearLayout row = new LinearLayout(a);
                    row.setPadding(dp(a, 4 + b.level * 14), 0, 0, 0);
                    TextView mark = Ui.text(a, b.kind == Markdown.Kind.BULLET ? (b.level == 0 ? "•" : "◦") : b.extra + ".", size, b.kind == Markdown.Kind.BULLET ? Ui.BLUE : Ui.SUB, b.kind == Markdown.Kind.ORDERED);
                    row.addView(mark, new LinearLayout.LayoutParams(dp(a, b.kind == Markdown.Kind.BULLET ? 16 : 24), -2));
                    row.addView(text(a, b.text, color, size, longClick), new LinearLayout.LayoutParams(0, -2, 1));
                    v = row; top = first ? 0 : dp(a, 3);
                    break;
                }
                case RULE: {
                    View line = new View(a); line.setBackgroundColor(Ui.LINE);
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(a, 1)); p.setMargins(0, dp(a, 10), 0, dp(a, 4));
                    col.addView(line, p); first = false; continue;
                }
                case IMAGE: v = image(a, b.extra, b.text, fetcher); top = first ? 0 : dp(a, 8); break;
                case TABLE: v = table(a, b.text, color, longClick); top = first ? 0 : dp(a, 8); break;
                default: v = text(a, b.text, color, size, longClick);
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = top;
            col.addView(v, p);
            first = false;
        }
        return col;
    }

    static TextView text(Activity a, String md, int color, float size, View.OnLongClickListener longClick) {
        TextView t = Ui.text(a, "", size, color, false);
        t.setLineSpacing(0, 1.18f);
        t.setText(spans(a, md));
        t.setLinkTextColor(Ui.LINK);
        if (hasLink(md)) t.setMovementMethod(LinkMovementMethod.getInstance());
        if (longClick != null) t.setOnLongClickListener(longClick);
        return t;
    }

    private static boolean hasLink(String md) { return md != null && (md.contains("](") || md.contains("http://") || md.contains("https://")); }

    static CharSequence spans(final Activity a, String md) {
        Markdown.Inline in = Markdown.inline(md);
        SpannableStringBuilder sb = new SpannableStringBuilder(in.text);
        for (Markdown.Span s : in.spans) {
            if (s.start >= s.end || s.end > sb.length()) continue;
            switch (s.style) {
                case BOLD: sb.setSpan(new StyleSpan(Typeface.BOLD), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                case ITALIC: sb.setSpan(new StyleSpan(Typeface.ITALIC), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                case STRIKE: sb.setSpan(new StrikethroughSpan(), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); break;
                case CODE:
                    sb.setSpan(new TypefaceSpan("monospace"), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new BackgroundColorSpan(0x33a1a9b4), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new ForegroundColorSpan(Ui.CODE), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new RelativeSizeSpan(.92f), s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                case LINK: {
                    final String url = s.url;
                    sb.setSpan(new ClickableSpan() {
                        @Override public void onClick(View widget) { openUrl(a, url); }
                        @Override public void updateDrawState(TextPaint ds) { ds.setColor(Ui.LINK); ds.setUnderlineText(true); }
                    }, s.start, s.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                }
            }
        }
        return sb;
    }

    static void openUrl(Activity a, String url) {
        try {
            String u = url.matches("(?i)^[a-z][a-z0-9+.-]*:.*") ? url : "https://" + url;
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
        } catch (Throwable t) { Toast.makeText(a, "No app can open this link", Toast.LENGTH_SHORT).show(); }
    }

    private static View code(final Activity a, final String code, String lang, View.OnLongClickListener longClick) {
        if ("proposal".equals(lang)) { View p = proposal(a, code); if (p != null) return p; }
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.stroke(a, Ui.CODE_BG, Ui.LINE, 10));
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(a, 12), dp(a, 4), dp(a, 6), dp(a, 4));
        TextView l = Ui.text(a, lang == null || lang.isEmpty() ? "code" : lang, 11, Ui.FAINT, true);
        l.setTypeface(Typeface.MONOSPACE);
        head.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        TextView copy = Ui.pillButton(a, "Copy", R.drawable.ic_copy, Ui.RAISED, Ui.LINE, Ui.BLUE);
        copy.setContentDescription("Copy code");
        copy.setOnClickListener(v -> {
            ((ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("code", code));
            Toast.makeText(a, "Code copied", Toast.LENGTH_SHORT).show();
        });
        head.addView(copy);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        TextView body = Ui.text(a, code, 12.5f, Ui.CODE_TEXT, false);
        body.setTypeface(Typeface.MONOSPACE);
        body.setLineSpacing(0, 1.15f);
        body.setPadding(dp(a, 12), 0, dp(a, 12), dp(a, 10));
        if (longClick != null) body.setOnLongClickListener(longClick);
        hs.addView(body);
        card.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    /** The companion skills' approval protocol: a ```proposal {"id","title","summary","action"} block answered with
     *  "Approved #id" / "Rejected #id". Anything that isn't valid proposal JSON falls back to a code block. */
    private static View proposal(final Activity a, String json) {
        final String id, title, summary, action;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json.trim());
            id = o.optString("id", "").trim(); title = o.optString("title", "").trim();
            summary = o.optString("summary", "").trim(); action = o.optString("action", "").trim();
        } catch (Exception e) { return null; }
        if (id.isEmpty() || title.isEmpty()) return null;
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 8));
        card.setBackground(Ui.stroke(a, Ui.pick(0xff1f2630, Ui.RAISED), Ui.AMBER, 12));
        TextView eyebrow = Ui.text(a, "NEEDS YOUR OK · #" + id, 11, Ui.AMBER, true);
        eyebrow.setLetterSpacing(.06f);
        card.addView(eyebrow);
        TextView t = Ui.text(a, title, 16, Ui.TEXT, true); t.setPadding(0, dp(a, 4), 0, 0); card.addView(t);
        if (!summary.isEmpty()) { TextView v = Ui.text(a, summary, 13, Ui.SUB, false); v.setPadding(0, dp(a, 2), 0, 0); card.addView(v); }
        if (!action.isEmpty()) { TextView v = Ui.text(a, "If approved: " + action, 12, Ui.FAINT, false); v.setPadding(0, dp(a, 6), 0, 0); card.addView(v); }
        final ChatActivity chat = a instanceof ChatActivity ? (ChatActivity) a : null;
        String answered = chat == null ? null : chat.proposalAnswer(id);
        if (chat != null && answered == null) chat.proposalShownUnanswered();
        LinearLayout row = new LinearLayout(a); row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(a, 6), 0, 0);
        if (answered != null) {
            row.addView(Ui.text(a, "Approved".equals(answered) ? "✓ Approved" : "✕ Rejected", 13, "Approved".equals(answered) ? Ui.GREEN : Ui.SUB, true));
        } else {
            final TextView reject = Ui.text(a, "REJECT", 13, Ui.SUB, true), approve = Ui.text(a, "APPROVE", 13, 0xffffffff, true);
            reject.setGravity(Gravity.CENTER); approve.setGravity(Gravity.CENTER);
            reject.setBackground(Ui.press(a, 0x00000000, Ui.LINE, 20)); approve.setBackground(Ui.press(a, Ui.BLUE, Ui.BLUE, 20));
            reject.setContentDescription("Reject " + title); approve.setContentDescription("Approve " + title);
            View.OnClickListener answer = v -> {
                boolean ok = v == approve;
                reject.setEnabled(false); approve.setEnabled(false); approve.setAlpha(.5f);
                if (chat != null) { chat.answerProposal(id, ok); return; }
                // Outside a chat (agent run output) there's no conversation to answer into: open the chat with the
                // answer and the proposal's own action pre-filled, for the user to review and send.
                String text = (ok ? "Approved #" : "Rejected #") + id + " (from a scheduled run): " + title + (action.isEmpty() ? "" : " — " + action);
                a.startActivity(new android.content.Intent(a, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
                        .putExtra(ChatActivity.EXTRA_PROMPT, text).putExtra(ChatActivity.EXTRA_AUTOSEND, false));
            };
            reject.setOnClickListener(answer); approve.setOnClickListener(answer);
            row.addView(reject, new LinearLayout.LayoutParams(dp(a, 96), dp(a, 44)));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(a, 110), dp(a, 44)); ap.setMargins(dp(a, 8), 0, 0, 0);
            row.addView(approve, ap);
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private static View table(Activity a, String raw, int color, View.OnLongClickListener longClick) {
        List<String[]> rows = Markdown.tableRows(raw);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        LinearLayout grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setBackground(Ui.stroke(a, Ui.concept.light ? 0x0a000000 : 0x14ffffff, Ui.LINE, 8));
        int cols = 0; for (String[] r : rows) cols = Math.max(cols, r.length);
        int[] widths = new int[cols];
        for (String[] r : rows) for (int k = 0; k < r.length; k++) widths[k] = Math.max(widths[k], Math.min(40, Markdown.inline(r[k]).text.length()));
        for (int ri = 0; ri < rows.size(); ri++) {
            LinearLayout row = new LinearLayout(a);
            if (ri == 0) row.setBackgroundColor(Ui.concept.light ? 0x14000000 : 0x22ffffff);
            String[] r = rows.get(ri);
            for (int k = 0; k < cols; k++) {
                TextView cell = Ui.text(a, "", 13, color, ri == 0);
                cell.setText(spans(a, k < r.length ? r[k] : ""));
                cell.setPadding(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 6));
                cell.setMinWidth(dp(a, Math.max(48, Math.min(260, widths[k] * 8 + 20))));
                cell.setMaxWidth(dp(a, 280));
                if (longClick != null) cell.setOnLongClickListener(longClick);
                row.addView(cell);
            }
            grid.addView(row);
            if (ri < rows.size() - 1) { View line = new View(a); line.setBackgroundColor(Ui.LINE); grid.addView(line, new LinearLayout.LayoutParams(-1, 1)); }
        }
        hs.addView(grid);
        return hs;
    }

    private static View image(final Activity a, final String url, final String alt, final Fetcher fetcher) {
        final ImageView iv = new ImageView(a);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_START);
        iv.setBackground(Ui.round(a, 0x22ffffff, 10));
        iv.setClipToOutline(true);
        iv.setMinimumHeight(dp(a, 60));
        iv.setContentDescription(alt == null || alt.isEmpty() ? "Image" : alt);
        Bitmap cached = CACHE.get(key(url));
        if (cached != null) show(a, iv, cached);
        else DECODE.submit(() -> {
            Bitmap bmp = load(url, fetcher);
            if (bmp != null) CACHE.put(key(url), bmp);
            a.runOnUiThread(() -> { if (bmp != null) show(a, iv, bmp); else { iv.setImageDrawable(null); iv.setContentDescription("Image could not be loaded"); } });
        });
        return iv;
    }

    private static void show(final Activity a, ImageView iv, final Bitmap bmp) {
        iv.setImageBitmap(bmp);
        iv.setOnClickListener(v -> viewer(a, bmp));
    }

    static String key(String url) { return url.length() > 200 ? url.length() + ":" + url.hashCode() + ":" + url.substring(url.length() - 40) : url; }

    static Bitmap load(String url, Fetcher fetcher) {
        try {
            byte[] bytes;
            if (url.startsWith("data:")) {
                int comma = url.indexOf(',');
                if (comma < 0) return null;
                bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
            } else if (fetcher != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                bytes = fetcher.fetch(url);
            } else return null;
            return decode(bytes, 1600);
        } catch (Throwable t) { return null; }
    }

    static Bitmap decode(byte[] bytes, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        int sample = 1; while (o.outWidth / sample > max || o.outHeight / sample > max) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options(); d.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, d);
    }

    /** Full-screen image with Save. */
    static void viewer(final Activity a, final Bitmap bmp) {
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.BLACK);
        ImageView iv = new ImageView(a);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setOnClickListener(v -> d.dismiss());
        root.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, 8), dp(a, 32), dp(a, 8), dp(a, 8));
        ImageButton back = Ui.icon(a, R.drawable.ic_back, "Back");
        back.setOnClickListener(v -> d.dismiss());
        bar.addView(back, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        TextView save = Ui.text(a, "SAVE", 13, Color.WHITE, true);
        save.setPadding(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10));
        save.setBackground(Ui.round(a, 0x66000000, 99));
        save.setOnClickListener(v -> DECODE.submit(() -> {
            boolean saved = saveToGallery(a, bmp);
            a.runOnUiThread(() -> Toast.makeText(a, saved ? "Saved to Pictures" : "Could not save", Toast.LENGTH_SHORT).show());
        }));
        bar.addView(save);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        d.setContentView(root);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        d.show();
    }

    static boolean saveToGallery(Context c, Bitmap bmp) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "hermes-" + System.currentTimeMillis() + ".png");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= 29) v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Hermes");
            Uri uri = c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return false;
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) { return out != null && bmp.compress(Bitmap.CompressFormat.PNG, 100, out); }
        } catch (Throwable t) { return false; }
    }

    private static int dp(Context c, int v) { return Ui.dp(c, v); }
}
