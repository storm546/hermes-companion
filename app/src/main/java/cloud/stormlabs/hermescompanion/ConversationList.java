package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.Predicate;

/**
 * The conversation list: search box, filter chips (incl. "Needs you"), pinned/date groups, message
 * search and the long-press actions. Shared by the chat drawer and the Tabs layout's Chats screen.
 */
final class ConversationList {
    interface Host {
        /** The conversation on screen, highlighted in the list (null for none). */
        String currentSessionId();
        void open(HermesApi.SessionInfo si);
        void openMessage(String sessionId, String title);
        void renamed(String id, String title);
        /** Archived or deleted. */
        void removed(String id);
    }

    private final Activity a;
    private final AgentBackend api;
    private final String apiProfile;
    private final ExecutorService network;
    private final Host host;
    private final SettingsStore store;
    private final RunManager runs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<HermesApi.SessionInfo> sessions = new ArrayList<>();
    /** all, needs, chats (this app / API), auto (cron jobs), other (messaging platforms, CLI). */
    private String filter = "all";
    private LinearLayout list, chips;
    private EditText search;
    private List<HubApi.SearchResult> messages = new ArrayList<>();
    private String searchState = "";
    private Runnable searchTask;
    private boolean searching, searchError, closed;

    ConversationList(Activity a, AgentBackend api, String apiProfile, ExecutorService network, Host host) {
        this.a = a; this.api = api; this.apiProfile = apiProfile; this.network = network; this.host = host;
        store = new SettingsStore(a); runs = RunManager.get(a);
    }

    private int dp(int n) { return Ui.dp(a, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }
    private void toast(String s) { Toast.makeText(a, s == null ? "Done" : s, Toast.LENGTH_SHORT).show(); }

    /** Adds the search box, the chips and the list (filling the rest) to a vertical column. */
    void addTo(LinearLayout root) {
        search = new EditText(a); search.setTextColor(Ui.TEXT); search.setHintTextColor(Ui.FAINT);
        search.setHint("Search conversations"); search.setTextSize(14); search.setSingleLine(true);
        search.setPadding(dp(14), 0, dp(14), 0); search.setBackground(Ui.stroke(a, Ui.RAISED, Ui.LINE, 12));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0); search.setCompoundDrawablePadding(dp(10));
        search.setMinHeight(dp(48));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int b, int c) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) { searchState = ""; messages.clear(); render(s.toString()); }
            public void afterTextChanged(Editable e) {}
        });
        FrameLayout searchWrap = new FrameLayout(a); searchWrap.setPadding(dp(16), dp(6), dp(16), dp(4));
        searchWrap.addView(search, new FrameLayout.LayoutParams(-1, -2));
        root.addView(searchWrap, match(-2));
        HorizontalScrollView chipScroll = new HorizontalScrollView(a); chipScroll.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(a); chips.setPadding(dp(16), dp(6), dp(16), dp(4));
        Ui.appearing(chips);
        chipScroll.addView(chips); root.addView(chipScroll, match(-2));
        ScrollView scroll = new ScrollView(a); list = new LinearLayout(a); list.setOrientation(LinearLayout.VERTICAL);
        TextView loading = Ui.text(a, "Loading conversations…", 13, Ui.SUB, false); loading.setPadding(dp(18), dp(18), 0, 0);
        list.addView(loading); scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    /** Stop pending message searches (the drawer closed or the screen went away). */
    void close() { closed = true; if (searchTask != null) ui.removeCallbacks(searchTask); searchState = ""; }

    private String query() { return search == null ? "" : search.getText().toString(); }

    void load() {
        network.submit(() -> {
            try {
                List<HermesApi.SessionInfo> all = api.listSessions(150, 0);
                a.runOnUiThread(() -> { sessions.clear(); sessions.addAll(all); renderChips(); render(query()); });
            } catch (Exception e) {
                a.runOnUiThread(() -> {
                    if (list == null) return;
                    list.removeAllViews();
                    TextView err = Ui.text(a, "Could not load conversations · tap to retry\n" + HermesApi.friendly(e), 13, Ui.RED, false);
                    err.setPadding(dp(18), dp(18), dp(18), 0);
                    err.setOnClickListener(v -> load());
                    list.addView(err);
                });
            }
        });
    }

    static String kindOf(HermesApi.SessionInfo si) {
        String src = si.source == null ? "" : si.source.toLowerCase(Locale.ROOT);
        if (src.isEmpty() || src.equals("api_server") || src.equals("api")) return "chats";
        if (src.contains("cron") || src.contains("job") || src.contains("schedul")) return "auto";
        return "other";
    }

    /** "Needs you": unread, waiting on an approval, or holding an unanswered proposal. */
    static boolean needsYou(HermesApi.SessionInfo si, boolean approvalPending, Set<String> pendingProposals) {
        return si.unread || approvalPending || pendingProposals.contains(si.id);
    }

    /** The "Needs you" subset in list order; approvalPending answers by session id. */
    static List<HermesApi.SessionInfo> needsYou(List<HermesApi.SessionInfo> all, Predicate<String> approvalPending, Set<String> pendingProposals) {
        List<HermesApi.SessionInfo> out = new ArrayList<>();
        for (HermesApi.SessionInfo si : all) if (needsYou(si, approvalPending.test(si.id), pendingProposals)) out.add(si);
        return out;
    }

    /** Approval pending on a live run of this profile. */
    static boolean approvalPending(RunManager runs, String profile, String id) {
        RunManager.LiveRun run = runs.active(profile, id);
        return run != null && run.approval != null;
    }

    private void renderChips() {
        if (chips == null) return;
        chips.removeAllViews();
        int[] counts = new int[4];
        for (HermesApi.SessionInfo si : sessions) { counts[0]++; String k = kindOf(si); counts[k.equals("chats") ? 1 : k.equals("auto") ? 2 : 3]++; }
        // {key, label, index into counts (all, chats, auto, other) or -1 for no count}; "Needs you" sits next to All.
        String[][] defs = {{"all", "All", "0"}, {"needs", "Needs you", "-1"}, {"chats", "Chats", "1"}, {"auto", "Auto", "2"}, {"other", "Other", "3"}};
        for (String[] def : defs) {
            int ci = Integer.parseInt(def[2]);
            if (ci > 0 && counts[ci] == 0) continue;
            final String key = def[0];
            boolean on = key.equals(filter);
            TextView c = Ui.text(a, def[1] + (ci >= 0 && counts[ci] > 0 ? "  " + counts[ci] : ""), 12.5f, on ? Color.WHITE : Ui.SUB, on);
            c.setGravity(Gravity.CENTER); c.setPadding(dp(10), 0, dp(10), 0);
            c.setBackground(on ? Ui.round(a, Ui.BLUE_DARK, 99) : Ui.stroke(a, Color.TRANSPARENT, Ui.LINE, 99));
            c.setOnClickListener(v -> { filter = key; renderChips(); render(query()); });
            c.setMinHeight(dp(40));
            c.setSelected(on);
            LinearLayout target = new LinearLayout(a);
            target.setGravity(Gravity.CENTER_VERTICAL);
            target.addView(c, new LinearLayout.LayoutParams(-2, -2));
            Ui.touchTarget(c, target);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(0, 0, dp(6), 0);
            target.setMinimumHeight(dp(48));
            chips.addView(target, p);
            if (on) {
                HorizontalScrollView scroll = (HorizontalScrollView) chips.getParent();
                scroll.post(() -> scroll.smoothScrollTo(target.getLeft() - dp(16), 0));
            }
        }
    }

    static String dateBucket(double ts) {
        if (ts <= 0) return "EARLIER";
        long diff = System.currentTimeMillis() - (long) (ts * 1000);
        String d = ChatActivity.day(ts);
        if ("Today".equals(d)) return "TODAY";
        if ("Yesterday".equals(d)) return "YESTERDAY";
        if (diff < 7L * 86_400_000) return "THIS WEEK";
        if (diff < 31L * 86_400_000) return "THIS MONTH";
        return "EARLIER";
    }

    private void render(String query) {
        if (list == null) return;
        list.removeAllViews();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<HermesApi.SessionInfo> inbox = new ArrayList<>(), pinnedList = new ArrayList<>(), rest = new ArrayList<>();
        Set<String> pendingProposals = store.pendingProposals();
        for (HermesApi.SessionInfo si : sessions) {
            if (!q.isEmpty() && !si.displayTitle().toLowerCase(Locale.ROOT).contains(q) && !n(si.preview).toLowerCase(Locale.ROOT).contains(q)) continue;
            if ("needs".equals(filter)) { if (!needsYou(si, approvalPending(runs, apiProfile, si.id), pendingProposals)) continue; }
            else if (!"all".equals(filter) && !kindOf(si).equals(filter)) continue;
            if (isInboxSession(si)) inbox.add(si); else (si.pinned ? pinnedList : rest).add(si);
        }
        if (!pinnedList.isEmpty()) { header("PINNED"); for (HermesApi.SessionInfo si : pinnedList) list.addView(row(si), match(70)); }
        String bucket = "";
        for (HermesApi.SessionInfo si : rest) {
            String b = dateBucket(si.lastActive);
            if (!b.equals(bucket)) { header(b); bucket = b; }
            list.addView(row(si), match(70));
        }
        if (!inbox.isEmpty()) { header("ESSENTIALS"); for (HermesApi.SessionInfo si : inbox) list.addView(row(si), match(70)); }
        if (inbox.isEmpty() && pinnedList.isEmpty() && rest.isEmpty() && (q.length() < 3 || "needs".equals(filter))) {
            TextView t = Ui.text(a, "needs".equals(filter) ? "Nothing needs you right now" : q.isEmpty() ? "Nothing here yet" : "No matching conversations", 13, Ui.SUB, false);
            t.setPadding(dp(18), dp(20), 0, 0); list.addView(t);
        }
        int localCount = inbox.size() + pinnedList.size() + rest.size();
        if (q.length() >= 3 && localCount < 5 && !"needs".equals(filter)) {
            if (!q.equals(searchState)) {
                searchState = q; messages.clear(); searchError = false; searching = true;
                if (searchTask != null) ui.removeCallbacks(searchTask);
                searchTask = () -> network.submit(() -> {
                    try {
                        List<HubApi.SearchResult> found = new HubApi(store.hubUrl(), store.hubKey()).search(q, 30);
                        a.runOnUiThread(() -> { if (q.equals(searchState) && !closed) { messages = found; searching = false; render(q); } });
                    } catch (Exception e) {
                        a.runOnUiThread(() -> { if (q.equals(searchState) && !closed) { searchError = true; searching = false; render(q); } });
                    }
                });
                ui.postDelayed(searchTask, 400);
            }
            header("MESSAGES");
            if (searching || searchError) {
                TextView state = Ui.text(a, searching ? "Searching…" : "Message search unavailable", 12, Ui.FAINT, false);
                state.setPadding(dp(18), dp(8), 0, dp(10)); list.addView(state);
            } else if (messages.isEmpty()) {
                TextView empty = Ui.text(a, "No matching messages", 12, Ui.FAINT, false);
                empty.setPadding(dp(18), dp(8), 0, dp(10)); list.addView(empty);
            } else for (HubApi.SearchResult result : messages) list.addView(messageRow(result, q), match(-2));
        } else {
            if (searchTask != null) ui.removeCallbacks(searchTask);
            searchState = ""; messages.clear(); searching = false;
        }
    }

    private View messageRow(HubApi.SearchResult result, String q) {
        LinearLayout row = new LinearLayout(a); row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(18), dp(9), dp(18), dp(9)); row.setBackground(Ui.ripple(a, Color.TRANSPARENT, 0));
        TextView heading = Ui.text(a, result.title.isEmpty() ? "Conversation" : result.title, 14, Ui.TEXT, true);
        heading.setSingleLine(true); heading.setEllipsize(TextUtils.TruncateAt.END); row.addView(heading);
        row.addView(Ui.text(a, result.role + " · " + ChatActivity.relTime(result.ts), 11, Ui.FAINT, false));
        String snippet = result.snippet; SpannableString marked = new SpannableString(snippet);
        String lower = snippet.toLowerCase(Locale.ROOT); int from = 0, at;
        while ((at = lower.indexOf(q, from)) >= 0) {
            marked.setSpan(new StyleSpan(Typeface.BOLD), at, at + q.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            marked.setSpan(new BackgroundColorSpan((Ui.BLUE & 0xffffff) | 0x66000000), at, at + q.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            from = at + q.length();
        }
        TextView body = Ui.text(a, "", 13, Ui.SUB, false); body.setText(marked); body.setMaxLines(3);
        body.setEllipsize(TextUtils.TruncateAt.END); row.addView(body);
        row.setOnClickListener(v -> host.openMessage(result.sessionId, result.title));
        return row;
    }

    private void header(String t) { TextView h = Ui.text(a, t, 11, Ui.FAINT, true); h.setLetterSpacing(.09f); h.setPadding(dp(18), dp(12), 0, dp(2)); list.addView(h, match(-2)); }

    private View row(HermesApi.SessionInfo si) {
        LinearLayout row = new LinearLayout(a); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(14), dp(4), dp(12), dp(4));
        boolean active = si.id.equals(host.currentSessionId());
        boolean working = runs.active(apiProfile, si.id) != null;
        row.setBackground(active ? Ui.stroke(a, (Ui.BLUE & 0xffffff) | 0x1f000000, (Ui.BLUE & 0xffffff) | 0x33000000, 0) : Ui.ripple(a, Color.TRANSPARENT, 0));
        row.setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showActions(si); return true; });
        row.setOnClickListener(v -> host.open(si));
        row.setContentDescription(si.displayTitle() + (active ? ", current conversation" : "") + (si.pinned ? ", pinned" : "") + (si.unread ? ", unread" : "")
                + (working ? ", Hermes is working" : "") + ", " + previewOf(si));
        TextView av = Ui.text(a, init(si.displayTitle()), 15, Color.WHITE, true); av.setGravity(Gravity.CENTER);
        av.setBackground(active ? Ui.gradient(a, Ui.pick(0xff3a63b8, Ui.BLUE_DARK), Ui.pick(0xff4e7ff1, Ui.BLUE), 24) : Ui.circle(isInboxSession(si) ? 0xff318f88 : Ui.avatarColor(si.id)));
        av.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(av, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout mid = new LinearLayout(a); mid.setOrientation(LinearLayout.VERTICAL); mid.setPadding(dp(12), 0, dp(8), 0);
        TextView name = Ui.text(a, si.displayTitle(), 15, active || si.unread ? Ui.TEXT : Ui.pick(0xffd6dce4, Ui.TEXT), active || si.unread);
        name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END); mid.addView(name);
        String kind = kindOf(si);
        String prefix = kind.equals("chats") ? "" : (kind.equals("auto") ? "⏱ " : "◆ " + si.source + " · ");
        TextView prev = Ui.text(a, working ? "Hermes is working…" : prefix + (kind.equals("auto") ? ChatActivity.scheduledPreview(previewOf(si)) : previewOf(si)), 13, working ? Ui.AMBER : Ui.SUB, false);
        prev.setSingleLine(true); prev.setEllipsize(TextUtils.TruncateAt.END); mid.addView(prev);
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout right = new LinearLayout(a); right.setOrientation(LinearLayout.VERTICAL); right.setGravity(Gravity.END);
        TextView when = Ui.text(a, ChatActivity.relTime(si.lastActive), 11, si.unread ? Ui.BLUE : Ui.FAINT, false); when.setGravity(Gravity.END); right.addView(when);
        if (si.unread) {
            TextView badge = Ui.text(a, "●", 12, Ui.BLUE, true);
            badge.setGravity(Gravity.END); badge.setPadding(0, dp(4), 0, 0); right.addView(badge);
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        row.addView(right, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    static String init(String t) { String c = t == null ? "" : t.trim(); return c.isEmpty() ? "?" : c.substring(0, 1).toUpperCase(Locale.ROOT); }
    private static String n(String s) { return s == null ? "" : s; }
    /** Sessions the Essentials inbox owns: follow-ups on captures, not the user's own conversations. */
    static boolean isInboxSession(HermesApi.SessionInfo si) { return si != null && n(si.displayTitle()).trim().toLowerCase(Locale.ROOT).startsWith("essentials"); }
    static String previewOf(HermesApi.SessionInfo si) { String p = n(si.preview).trim(); if (!p.isEmpty()) return p; String m = n(si.model).trim(); return m.isEmpty() ? "No messages yet" : "Model · " + m; }

    private void showActions(final HermesApi.SessionInfo si) {
        Capabilities c = api.capabilitiesForUi();
        List<Sheets.Item> items = new ArrayList<>();
        items.add(Sheets.Item.of(R.drawable.ic_edit, 0xff3f82d0, "Rename", "Change the title", () -> Sheets.input(a, "Rename conversation", "Changes apply to the server-side conversation.", si.displayTitle(), "Enter a title", value -> network.submit(() -> {
            HermesApi.Result r = api.renameSession(si.id, value); a.runOnUiThread(() -> { toast(r.text); if (r.ok) host.renamed(si.id, value); load(); });
        }))));
        items.add(Sheets.Item.of(R.drawable.ic_pin, 0xff7658b6, si.pinned ? "Unpin" : "Pin", si.pinned ? "Move out of the pinned group" : "Keep this at the top", () -> network.submit(() -> {
            HermesApi.Result r = api.pinSession(si.id, !si.pinned); a.runOnUiThread(() -> { toast(r.text); load(); });
        })));
        items.add(Sheets.Item.of(R.drawable.ic_info, 0xff318f88, si.unread ? "Mark read" : "Mark unread", "Flag it for later", () -> network.submit(() -> {
            HermesApi.Result r = api.markUnread(si.id, !si.unread); a.runOnUiThread(() -> { toast(r.text); load(); });
        })));
        if (c.forks) items.add(Sheets.Item.of(R.drawable.ic_fork, 0xff916239, "Fork", "Branch a copy of this context", () -> Sheets.input(a, "Fork conversation", "Makes a copy to take in a new direction; this conversation stays as it is.", si.displayTitle() + " fork", "Name for the copy", value -> network.submit(() -> {
            try { api.forkSession(si.id, value); a.runOnUiThread(() -> { toast("Forked"); load(); }); }
            catch (Exception e) { a.runOnUiThread(() -> toast("Fork failed: " + HermesApi.friendly(e))); }
        }), "Fork")));
        items.add(Sheets.Item.of(R.drawable.ic_archive, 0xff4d675f, "Archive", "Hide it, keep the transcript", () -> network.submit(() -> {
            HermesApi.Result r = api.archiveSession(si.id, true);
            a.runOnUiThread(() -> { toast(r.text); if (r.ok) host.removed(si.id); load(); });
        })));
        if (c.deletes) items.add(Sheets.Item.danger(R.drawable.ic_delete, "Delete", "Remove the session and its transcript", () -> Sheets.confirm(a, "Delete conversation?",
                "This permanently removes the server-side session and transcript.", "Delete", true, () -> network.submit(() -> {
                    HermesApi.Result r = api.deleteSession(si.id);
                    a.runOnUiThread(() -> { toast(r.text); if (r.ok) host.removed(si.id); load(); });
                }))));
        Sheets.actions(a, si.displayTitle(), si.pinned ? "Pinned conversation" : "Conversation actions", items.toArray(new Sheets.Item[0]));
    }
}
