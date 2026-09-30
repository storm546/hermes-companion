package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Dashboard layout's home: ask box, system health, continue, needs you, captures, quick actions, agents. */
public final class DashboardActivity extends Activity {
    private final ExecutorService network = Executors.newCachedThreadPool();
    private SettingsStore store;
    private AgentBackend api;
    private RunManager runs;
    private EditText ask;
    private LinearLayout systemBody, continueBody, needsBody, capturesBody, agentsBody;
    private int loadGeneration;

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match() { return new LinearLayout.LayoutParams(-1, -2); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        CrashReporter.install(this);
        Ui.legacyWindowInsets(this);
        store = new SettingsStore(this);
        if (store.apiKey().isEmpty()) { startActivity(new Intent(this, ConnectionActivity.class)); finish(); return; }
        api = Backends.create(store);
        runs = RunManager.get(this);
        getWindow().setStatusBarColor(Ui.BG); getWindow().setNavigationBarColor(Ui.BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Ui.BG);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.space(this, 12), Ui.space(this, 12), Ui.space(this, 12), dp(28));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        body.addView(greeting(), match());
        systemBody = card(body, "SYSTEM", "Open System", () -> startActivity(new Intent(this, StatusActivity.class)));
        continueBody = card(body, "CONTINUE", null, null);
        needsBody = card(body, "NEEDS YOU", null, null);
        if (store.essentialsReady()) capturesBody = card(body, "RECENT CAPTURES", "Open Capture", this::openCapture);
        quickActions(card(body, "QUICK ACTIONS", null, null));
        if (api.capabilitiesForUi().jobs) agentsBody = card(body, "AGENTS", "Open Agents", () -> startActivity(new Intent(this, JobsActivity.class)));
        setContentView(root);
        Ui.fitInsets(root, root);
    }

    @Override protected void onResume() { super.onResume(); if (api != null) load(); }
    @Override protected void onDestroy() { super.onDestroy(); network.shutdownNow(); }
    @Override public void onBackPressed() { if (isTaskRoot()) moveTaskToBack(true); else super.onBackPressed(); }

    // ---------------------------------------------------------------- layout

    private View greeting() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.space(this, 16), Ui.space(this, 16), Ui.space(this, 12), Ui.space(this, 14));
        box.setBackground(Ui.gradient(this, Ui.pick(0xff262c34, Ui.RAISED), Ui.pick(0xff1a1e24, Ui.SURFACE), 18));
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this); names.setOrientation(LinearLayout.VERTICAL);
        names.addView(Ui.text(this, greetingWord(), 22, Ui.TEXT, true));
        TextView who = Ui.text(this, store.profileName() + " · " + Profiles.where(store.endpoint()), 12, Ui.SUB, false);
        who.setSingleLine(true); who.setEllipsize(TextUtils.TruncateAt.END); names.addView(who);
        names.setContentDescription("Profile " + store.profileName() + ", tap to switch");
        names.setOnClickListener(v -> Profiles.show(this));
        top.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton settings = Ui.icon(this, R.drawable.ic_settings, "Settings");
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(48)));
        box.addView(top, match());
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0, dp(12), 0, 0);
        ask = new EditText(this); ask.setHint("Ask Hermes…"); ask.setTextColor(Ui.TEXT); ask.setHintTextColor(Ui.FAINT);
        ask.setTextSize(16); ask.setMinHeight(dp(48)); ask.setMaxLines(4); ask.setPadding(dp(14), dp(8), dp(14), dp(8));
        ask.setBackground(Ui.stroke(this, Ui.SURFACE, Ui.LINE, 24));
        ask.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ask.setImeOptions(EditorInfo.IME_ACTION_SEND);
        ask.setOnEditorActionListener((v, a, e) -> { if (a == EditorInfo.IME_ACTION_SEND) { sendAsk(); return true; } return false; });
        row.addView(ask, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton send = Ui.icon(this, R.drawable.ic_send, "Send in a new conversation");
        send.setImageTintList(ColorStateList.valueOf(Color.WHITE)); send.setBackground(Ui.circle(Ui.BLUE));
        send.setOnClickListener(v -> sendAsk());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(48)); sp.setMargins(dp(8), 0, 0, 0);
        row.addView(send, sp);
        box.addView(row, match());
        LinearLayout.LayoutParams p = match(); p.setMargins(0, 0, 0, dp(10)); box.setLayoutParams(p);
        return box;
    }

    private static String greetingWord() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h < 5 ? "Good night" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
    }

    /** A titled card; returns its body. With an action, the title row becomes a 48dp "open" target. */
    private LinearLayout card(LinearLayout parent, String title, String actionLabel, Runnable action) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.stroke(this, Ui.SURFACE, Ui.LINE, 16));
        box.setPadding(0, 0, 0, Ui.space(this, 8));
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.space(this, 16), 0, Ui.space(this, 12), 0); head.setMinimumHeight(dp(44));
        TextView h = Ui.text(this, title, 11, Ui.FAINT, true); h.setLetterSpacing(.09f);
        head.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) {
            head.addView(Ui.text(this, "›", 20, Ui.SUB, false));
            head.setMinimumHeight(dp(48)); head.setBackground(Ui.ripple(this, Color.TRANSPARENT, 16));
            head.setContentDescription(actionLabel); head.setOnClickListener(v -> action.run());
        }
        box.addView(head, match());
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        box.addView(body, match());
        note(body, "Loading…");
        LinearLayout.LayoutParams p = match(); p.setMargins(0, 0, 0, dp(10));
        parent.addView(box, p);
        return body;
    }

    private void note(LinearLayout body, String text) {
        TextView t = Ui.text(this, text, 13, Ui.SUB, false); t.setPadding(Ui.space(this, 16), dp(4), Ui.space(this, 16), dp(8));
        body.addView(t, match());
    }

    /** A tappable two-line row: dot/avatar colour, title, detail, optional right text. */
    private void row(LinearLayout body, int color, String title, String detail, String right, Runnable action) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.space(this, 16), dp(6), Ui.space(this, 14), dp(6)); row.setMinimumHeight(dp(56));
        if (action != null) { row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 0)); row.setOnClickListener(v -> action.run()); }
        TextView av = Ui.avatar(this, title, color, 34); av.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(av, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout copy = new LinearLayout(this); copy.setOrientation(LinearLayout.VERTICAL); copy.setPadding(dp(12), 0, dp(6), 0);
        TextView t = Ui.text(this, title, 15, Ui.TEXT, false); t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); copy.addView(t);
        if (detail != null && !detail.isEmpty()) { TextView d = Ui.text(this, detail, 12, Ui.SUB, false); d.setMaxLines(2); d.setEllipsize(TextUtils.TruncateAt.END); copy.addView(d); }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        if (right != null && !right.isEmpty()) row.addView(Ui.text(this, right, 11, Ui.FAINT, false));
        row.setContentDescription(title + (detail == null || detail.isEmpty() ? "" : ", " + detail));
        body.addView(row, match());
    }

    private void quickActions(LinearLayout body) {
        body.removeAllViews();
        Object[][] items = {
                {R.drawable.ic_voice, 0xff7658b6, "Talk", (Runnable) () -> openChatLane(MainActivity.EXTRA_START_VOICE)},
                {R.drawable.ic_mic, 0xff3f82d0, "Dictate", (Runnable) () -> openChatLane(ChatActivity.EXTRA_DICTATE)},
                {R.drawable.ic_compose, 0xff4d675f, "Capture", (Runnable) this::openCapture},
                {R.drawable.ic_clock, 0xff916239, "Agents", (Runnable) () -> startActivity(new Intent(this, JobsActivity.class))},
                {R.drawable.ic_pulse, 0xff318f88, "System", (Runnable) () -> startActivity(new Intent(this, StatusActivity.class))},
                {R.drawable.ic_settings, 0xff5d56a0, "Settings", (Runnable) () -> startActivity(new Intent(this, SettingsActivity.class))}};
        LinearLayout line = null;
        for (int i = 0; i < items.length; i++) {
            if (i % 3 == 0) { line = new LinearLayout(this); line.setPadding(dp(6), 0, dp(6), 0); body.addView(line, match()); }
            Object[] it = items[i];
            LinearLayout tile = new LinearLayout(this); tile.setOrientation(LinearLayout.VERTICAL); tile.setGravity(Gravity.CENTER);
            tile.setPadding(0, dp(8), 0, dp(8)); tile.setMinimumHeight(dp(76)); tile.setBackground(Ui.ripple(this, Color.TRANSPARENT, 14));
            ImageView icon = new ImageView(this); icon.setImageResource((Integer) it[0]); icon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            icon.setPadding(dp(9), dp(9), dp(9), dp(9)); icon.setBackground(Ui.gradient(this, Ui.lighten((Integer) it[1], 24), (Integer) it[1], 12));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView l = Ui.text(this, (String) it[2], 12, Ui.SUB, false); l.setGravity(Gravity.CENTER); l.setSingleLine(true); l.setPadding(0, dp(5), 0, 0);
            tile.addView(l, new LinearLayout.LayoutParams(-1, -2));
            tile.setContentDescription((String) it[2]);
            Runnable run = (Runnable) it[3];
            tile.setOnClickListener(v -> run.run());
            line.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    // ---------------------------------------------------------------- actions

    private void openChatLane(String flag) {
        startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_CHAT, true).putExtra(flag, true));
    }

    private void openCapture() {
        if (!store.essentialsReady()) { Toast.makeText(this, "Set the capture URL and token in Settings first", Toast.LENGTH_SHORT).show(); return; }
        startActivity(new Intent(this, EssentialsActivity.class).putExtra(EssentialsActivity.EXTRA_BASE, store.essentialsBase()).putExtra(EssentialsActivity.EXTRA_TOKEN, store.essentialsToken()));
    }

    private void openChat(String id, String title, String model) {
        store.sessionId(id);
        startActivity(Nav.chat(this, id, title, model));
    }

    /** "Ask Hermes…" starts a new conversation and sends the text there. */
    private void sendAsk() {
        String text = ask.getText().toString().trim();
        if (text.isEmpty()) return;
        ask.setText("");
        network.submit(() -> {
            try {
                HermesApi.SessionInfo s = api.createSession("New conversation");
                runOnUiThread(() -> {
                    store.sessionId(s.id);
                    startActivity(Nav.chat(this, s.id, s.displayTitle(), s.model).putExtra(ChatActivity.EXTRA_PROMPT, text)
                            .putExtra(ChatActivity.EXTRA_AUTOSEND, true).putExtra(MainActivity.EXTRA_PROFILE_SECRET, store.intentSecret()));
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (ask.length() == 0) ask.setText(text); Toast.makeText(this, HermesApi.friendly(e), Toast.LENGTH_SHORT).show(); });
            }
        });
    }

    // ---------------------------------------------------------------- data

    private void load() {
        int gen = ++loadGeneration;
        String profile = store.profileId();
        boolean hubOn = api.capabilitiesForUi().hub && !store.hubUrl().isEmpty();
        network.submit(() -> {
            JSONObject health = null; String healthError = null; HubApi.Services ops = null; String opsError = null;
            try { health = api.healthDetailed(); } catch (Exception e) { healthError = HermesApi.friendly(e); }
            if (hubOn) try { ops = new HubApi(store.hubUrl(), store.hubKey()).opsServices(); } catch (Exception e) { opsError = HermesApi.friendly(e); }
            List<SystemHealth.Reason> reasons = SystemHealth.reasons(health, healthError, ops, opsError, store.dailyTokenBudget());
            runOnUiThread(() -> { if (gen == loadGeneration) renderSystem(reasons); });
        });
        network.submit(() -> {
            try {
                List<HermesApi.SessionInfo> all = api.listSessions(150, 0);
                runOnUiThread(() -> { if (gen == loadGeneration) renderSessions(all, profile); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (gen != loadGeneration) return; String why = "Could not load conversations · " + HermesApi.friendly(e); continueBody.removeAllViews(); note(continueBody, why); needsBody.removeAllViews(); note(needsBody, why); });
            }
        });
        if (capturesBody != null) network.submit(() -> {
            try {
                List<EssentialsApi.Item> items = new EssentialsApi(store.essentialsBase(), store.essentialsToken()).items(3);
                runOnUiThread(() -> { if (gen == loadGeneration) renderCaptures(items); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (gen != loadGeneration) return; capturesBody.removeAllViews(); note(capturesBody, "Could not load captures · " + HermesApi.friendly(e)); });
            }
        });
        if (agentsBody != null) network.submit(() -> {
            try {
                List<HermesApi.Job> jobs = api.jobs();
                runOnUiThread(() -> { if (gen == loadGeneration) renderAgents(jobs); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (gen != loadGeneration) return; agentsBody.removeAllViews(); note(agentsBody, "Could not load agents · " + HermesApi.friendly(e)); });
            }
        });
    }

    private void renderSystem(List<SystemHealth.Reason> reasons) {
        systemBody.removeAllViews();
        int overall = SystemHealth.overall(reasons);
        int color = overall == SystemHealth.OK ? Ui.GREEN : overall == SystemHealth.DOWN ? Ui.RED : Ui.AMBER;
        String top = reasons.isEmpty() ? "Hermes, host and services look healthy" : reasons.get(0).text
                + (reasons.size() > 1 ? " · +" + (reasons.size() - 1) + " more" : "");
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.space(this, 16), dp(4), Ui.space(this, 16), dp(8)); row.setMinimumHeight(dp(48));
        row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 0));
        View dot = new View(this); dot.setBackground(Ui.circle(color));
        row.addView(dot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        LinearLayout copy = new LinearLayout(this); copy.setOrientation(LinearLayout.VERTICAL); copy.setPadding(dp(12), 0, 0, 0);
        copy.addView(Ui.text(this, SystemHealth.label(overall), 16, color, true));
        TextView why = Ui.text(this, top, 13, Ui.SUB, false); why.setMaxLines(2); why.setEllipsize(TextUtils.TruncateAt.END); copy.addView(why);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription("System " + SystemHealth.label(overall) + ", " + top + ". Open System");
        row.setOnClickListener(v -> startActivity(new Intent(this, StatusActivity.class)));
        systemBody.addView(row, match());
    }

    private void renderSessions(List<HermesApi.SessionInfo> all, String profile) {
        continueBody.removeAllViews();
        HermesApi.SessionInfo last = null;
        String wanted = store.sessionId();
        for (HermesApi.SessionInfo s : all) if (s.id.equals(wanted)) { last = s; break; }
        if (last == null) for (HermesApi.SessionInfo s : all) if ("chats".equals(ConversationList.kindOf(s))) { last = s; break; }
        if (last == null) row(continueBody, Ui.BLUE, "Start a conversation", "Nothing to continue yet", null, () -> openChatLane(MainActivity.EXTRA_OPEN_CHAT));
        else { HermesApi.SessionInfo s = last; row(continueBody, Ui.avatarColor(s.id), s.displayTitle(), ConversationList.previewOf(s), ChatActivity.relTime(s.lastActive), () -> openChat(s.id, s.displayTitle(), s.model)); }

        needsBody.removeAllViews();
        List<HermesApi.SessionInfo> needs = ConversationList.needsYou(all, id -> ConversationList.approvalPending(runs, profile, id), store.pendingProposals());
        if (needs.isEmpty()) note(needsBody, "Nothing needs you right now");
        for (int i = 0; i < needs.size() && i < 5; i++) {
            HermesApi.SessionInfo s = needs.get(i);
            String why = ConversationList.approvalPending(runs, profile, s.id) ? "Waiting for your approval"
                    : store.pendingProposals().contains(s.id) ? "Proposal waiting for an answer" : ConversationList.previewOf(s);
            row(needsBody, Ui.avatarColor(s.id), s.displayTitle(), why, ChatActivity.relTime(s.lastActive), () -> openChat(s.id, s.displayTitle(), s.model));
        }
        if (needs.size() > 5) note(needsBody, "+" + (needs.size() - 5) + " more in the conversation list");
    }

    private void renderCaptures(List<EssentialsApi.Item> items) {
        capturesBody.removeAllViews();
        if (items.isEmpty()) { note(capturesBody, "No captures yet"); return; }
        for (EssentialsApi.Item it : items) {
            String title = !it.title.isEmpty() ? it.title : !it.text.isEmpty() ? it.text : !it.transcript.isEmpty() ? it.transcript : "Capture";
            row(capturesBody, 0xff4d675f, title.replace('\n', ' '), it.kind + (it.status.isEmpty() ? "" : " · " + it.status), ChatActivity.relTime(it.ts), this::openCapture);
        }
    }

    private void renderAgents(List<HermesApi.Job> jobs) {
        agentsBody.removeAllViews();
        if (jobs.isEmpty()) { note(agentsBody, "No scheduled agents yet"); return; }
        int failed = 0;
        for (HermesApi.Job j : jobs) if (failedRun(j)) failed++;
        note(agentsBody, jobs.size() + (jobs.size() == 1 ? " agent" : " agents") + (failed > 0 ? " · " + failed + " failed last run" : " · no failures"));
        List<HermesApi.Job> recent = new ArrayList<>(jobs);
        // Failures first, then most recent runs (ISO timestamps sort as text).
        recent.sort((x, y) -> failedRun(x) != failedRun(y) ? (failedRun(x) ? -1 : 1) : y.lastRunAt.compareTo(x.lastRunAt));
        for (int i = 0; i < recent.size() && i < 3; i++) {
            HermesApi.Job j = recent.get(i);
            String detail = failedRun(j) ? "Failed: " + JobsActivity.shortError(j.lastError) : j.lastRunAt.isEmpty() ? "Not run yet · " + j.schedule : "Last run " + TimeFmt.relativePast(j.lastRunAt) + (j.lastStatus.isEmpty() ? "" : " · " + j.lastStatus);
            row(agentsBody, failedRun(j) ? Ui.RED : 0xff916239, j.name.isEmpty() ? "Agent" : j.name, detail, null, () -> startActivity(new Intent(this, JobsActivity.class)));
        }
    }

    private static boolean failedRun(HermesApi.Job j) {
        String s = j.lastStatus.toLowerCase(java.util.Locale.ROOT);
        return !j.lastError.isEmpty() || s.startsWith("fail") || s.startsWith("error");
    }
}
