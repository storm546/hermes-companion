package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The System screen: one health summary over Hermes (gateway, usage, platforms) and, when the hub
 * is set up, the host and its services. Each source loads and fails on its own. OpsActivity
 * redirects here.
 */
public final class StatusActivity extends Activity {
    public static final String EXTRA_SKILLS = "skills", EXTRA_PROMPT = "prompt";

    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SettingsStore store;
    private AgentBackend api;
    private HubApi hub;
    private boolean hubOn, visible;
    private ScrollView scroll;
    private LinearLayout body;
    private final Map<String, View> anchors = new HashMap<>();

    // Written and read on the UI thread only; null data and null error means "still loading".
    private JSONObject health, caps;
    private HubApi.Services ops;
    private String healthError, capsError, opsError;
    private boolean healthBusy, capsBusy, opsBusy;

    private TextView testRow;
    private boolean testing;
    private final Runnable poll = new Runnable() { @Override public void run() { load(false); handler.postDelayed(this, 15_000); } };

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.legacyWindowInsets(this);
        store = new SettingsStore(this);
        api = Backends.create(store);
        hubOn = api.capabilitiesForUi().hub && !store.hubUrl().isEmpty();
        if (hubOn) hub = new HubApi(store.hubUrl(), store.hubKey());
        getWindow().setStatusBarColor(Ui.BAR);
        getWindow().setNavigationBarColor(Ui.BG);
        build();
        render();
    }

    @Override protected void onResume() { super.onResume(); visible = true; handler.removeCallbacks(poll); load(true); handler.postDelayed(poll, 15_000); }
    @Override protected void onPause() { visible = false; handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { super.onDestroy(); handler.removeCallbacks(poll); network.shutdownNow(); }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(2), 0, dp(8), 0);
        bar.setBackgroundColor(Ui.BAR);
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back");
        back.setOnClickListener(v -> onBackPressed());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(56)));
        bar.addView(Ui.text(this, "System", 19, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton refresh = Ui.icon(this, R.drawable.ic_refresh, "Refresh");
        refresh.setOnClickListener(v -> load(true));
        bar.addView(refresh, new LinearLayout.LayoutParams(dp(48), dp(56)));
        root.addView(bar, match(56));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(28));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        Nav.tabBar(this, root, Layout.Tab.SYSTEM);
        setContentView(root);
        Ui.fitInsets(root, root);
    }

    // ---------------------------------------------------------------- loading

    /** Polls keep the last good data on screen; capabilities only reload on an explicit refresh. */
    private void load(boolean withCaps) {
        if (!healthBusy) {
            healthBusy = true;
            network.submit(() -> {
                JSONObject h = null; String err = null;
                try { h = api.healthDetailed(); } catch (Exception e) { err = HermesApi.friendly(e); }
                JSONObject result = h; String error = err;
                runOnUiThread(() -> { healthBusy = false; if (result != null) health = result; healthError = error; render(); });
            });
        }
        if (withCaps && !capsBusy) {
            capsBusy = true;
            network.submit(() -> {
                JSONObject c = null; String err = null;
                try { c = api.capabilities(); } catch (Exception e) { err = HermesApi.friendly(e); }
                JSONObject result = c; String error = err;
                runOnUiThread(() -> { capsBusy = false; if (result != null) caps = result; capsError = error; render(); });
            });
        }
        if (hubOn && !opsBusy) {
            opsBusy = true;
            network.submit(() -> {
                HubApi.Services s = null; String err = null;
                try { s = hub.opsServices(); } catch (Exception e) { err = HermesApi.friendly(e); }
                HubApi.Services result = s; String error = err;
                runOnUiThread(() -> { opsBusy = false; if (result != null) ops = result; opsError = error; render(); });
            });
        }
    }

    private void render() {
        if (isDestroyed()) return;
        body.removeAllViews();
        anchors.clear();
        summaryCard();
        hermesCard();
        usageCard();
        if (hubOn) { hostCard(); servicesCard(); } else hubHint();
        platformsCard();
        capabilitiesCard();
        connectionCard();
    }

    // ---------------------------------------------------------------- summary

    private void summaryCard() {
        boolean waiting = health == null && healthError == null || hubOn && ops == null && opsError == null;
        List<SystemHealth.Reason> reasons = SystemHealth.reasons(health, healthError, ops, opsError, store.dailyTokenBudget());
        int overall = SystemHealth.overall(reasons);
        int color = overall == SystemHealth.OK ? (waiting ? Ui.SUB : Ui.GREEN) : levelColor(overall);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(10));
        card.setBackground(Ui.stroke(this, Ui.SURFACE, color, 18));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(dot(color), new LinearLayout.LayoutParams(dp(14), dp(14)));
        String title = overall == SystemHealth.OK && waiting ? "Checking…" : SystemHealth.label(overall);
        TextView label = Ui.text(this, title, 22, Ui.TEXT, true);
        label.setPadding(dp(12), 0, 0, 0);
        head.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        head.setContentDescription("System " + title);
        card.addView(head, match(-2));

        if (reasons.isEmpty()) {
            String sub = waiting ? "Loading health, usage" + (hubOn ? ", host and services" : "")
                    : hubOn ? "Hermes, host and " + (ops == null ? 0 : ops.services.size()) + " services healthy" : "Hermes healthy";
            TextView t = Ui.text(this, sub, 13, Ui.SUB, false);
            t.setPadding(dp(26), dp(4), 0, dp(6));
            card.addView(t, match(-2));
        }
        for (int i = 0; i < Math.min(3, reasons.size()); i++) card.addView(reasonRow(reasons.get(i)), match(-2));
        if (reasons.size() > 3) {
            TextView more = Ui.text(this, "+" + (reasons.size() - 3) + " more below", 12, Ui.FAINT, false);
            more.setPadding(dp(26), dp(2), 0, dp(6));
            card.addView(more, match(-2));
        }
        body.addView(card, match(-2));
    }

    private View reasonRow(SystemHealth.Reason r) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(2), dp(6), dp(2), dp(6));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 10));
        row.addView(dot(levelColor(r.level)), new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView t = Ui.text(this, r.text, 14, Ui.TEXT, false);
        t.setMaxLines(3);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(16), 0, dp(8), 0);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Ui.text(this, "›", 18, Ui.FAINT, true));
        row.setContentDescription(r.text + ", tap for details");
        row.setOnClickListener(v -> {
            if (r.service != null) { showLogs(r.service); return; }
            View anchor = anchors.get(r.section);
            if (anchor != null) scroll.smoothScrollTo(0, anchor.getTop());
        });
        return row;
    }

    // ---------------------------------------------------------------- hermes

    private void hermesCard() {
        LinearLayout card = section("HERMES", "hermes");
        if (health == null) { card.addView(healthError != null ? errorRow(healthError) : skeleton(), match(-2)); body.addView(card, match(-2)); return; }
        JSONObject h = health;
        kv(card, "Version", SystemHealth.text(h, "version", "hermes_version", "app_version"));
        String model = caps == null ? "" : SystemHealth.text(caps, "model", "default_model");
        if (!model.isEmpty()) kv(card, "Model", model);
        String gateway = SystemHealth.text(h, "gateway_state", "gateway");
        kvColored(card, "Gateway", gateway.isEmpty() ? SystemHealth.text(h, "status", "state") : gateway,
                levelColor(SystemHealth.stateLevel(gateway)));
        kv(card, "Active agents", SystemHealth.text(h, "active_agents", "agents_active"));
        String busy = SystemHealth.text(h, "gateway_busy", "busy");
        if (!busy.isEmpty()) kv(card, "Busy", busy);
        String heartbeat = SystemHealth.text(h, "last_heartbeat", "updated_at", "heartbeat_at");
        if (!heartbeat.isEmpty()) kv(card, "Last heartbeat", TimeFmt.lastSeen(heartbeat));
        String pid = SystemHealth.text(h, "pid");
        if (!pid.isEmpty()) kv(card, "PID", pid);
        List<String> readiness = SystemHealth.readinessLines(h.optJSONObject("readiness"), ops != null);
        if (!readiness.isEmpty()) {
            subLabel(card, "READINESS");
            for (String line : readiness) {
                TextView reason = Ui.text(this, line, 13, Ui.AMBER, false);
                reason.setMaxLines(3);
                reason.setEllipsize(TextUtils.TruncateAt.END);
                reason.setPadding(dp(14), dp(2), dp(14), dp(4));
                card.addView(reason, match(-2));
            }
        }
        if (healthError != null) card.addView(errorRow("Last refresh failed: " + healthError), match(-2));
        card.setPadding(0, dp(4), 0, dp(6));
        body.addView(card, match(-2));
    }

    private void usageCard() {
        JSONObject metrics = health == null ? null : health.optJSONObject("metrics_today");
        if (health == null && healthError != null) return; // the Hermes card already explains
        LinearLayout card = section("USAGE TODAY", "usage");
        if (health == null) { card.addView(skeleton(), match(-2)); body.addView(card, match(-2)); return; }
        if (metrics == null) { card.addView(note("The server doesn't report usage"), match(-2)); body.addView(card, match(-2)); return; }
        double tokens = SystemHealth.number(metrics, "tokens", "total_tokens", "tokens_total");
        double requests = SystemHealth.number(metrics, "requests", "total_requests", "request_count");
        double latency = SystemHealth.number(metrics, "latency_p95_ms", "latency_p95", "p95_latency_ms");
        int budget = store.dailyTokenBudget();
        String tokenText = String.format(Locale.US, "%,.0f", tokens) + (budget > 0 ? String.format(Locale.US, " / %,d", budget) : "");
        meter(card, "Tokens", tokenText, tokens / (budget > 0 ? budget : 100_000) * 100, budget > 0 && tokens > budget ? Ui.RED : Ui.BLUE);
        meter(card, "Requests", String.format(Locale.US, "%,.0f", requests), requests, Ui.BLUE);
        meter(card, "Latency p95", String.format(Locale.US, "%,.0f ms", latency), latency / 50, latency >= 5_000 ? Ui.AMBER : Ui.BLUE);
        double cost = SystemHealth.cost(metrics);
        if (!Double.isNaN(cost)) kv(card, "Cost", String.format(Locale.US, "$%.2f", cost));
        body.addView(card, match(-2));
    }

    // ---------------------------------------------------------------- host & services

    private void hubHint() {
        LinearLayout card = section("HOST & SERVICES", "host");
        TextView t = note("Set up the hub in Settings to see host CPU, RAM, disk and services. Tap to open Settings.");
        t.setTextColor(Ui.BLUE);
        t.setMinHeight(dp(48));
        t.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        t.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        card.addView(t, match(-2));
        body.addView(card, match(-2));
    }

    private void hostCard() {
        HubApi.Host h = ops == null ? null : ops.host;
        LinearLayout card = section(h == null ? "HOST" : "HOST · " + h.hostname.toUpperCase(Locale.ROOT), "host");
        if (h == null) { card.addView(opsError != null ? errorRow(opsError) : skeleton(), match(-2)); body.addView(card, match(-2)); return; }
        double ram = HostThresholds.ratio(h.memUsedMb, h.memTotalMb), disk = HostThresholds.ratio(h.diskUsedGb, h.diskTotalGb);
        meter(card, "CPU", String.format(Locale.US, "%.0f%%", h.cpuPct), h.cpuPct, thresholdColor(HostThresholds.percent(h.cpuPct)));
        if (h.load1 > 0 || h.cores > 0) {
            TextView load = Ui.text(this, String.format(Locale.US, "Load %.2f", h.load1) + (h.cores > 0 ? " on " + h.cores + " cores" : ""), 12,
                    HostThresholds.load(h.load1, h.cores) > 0 ? Ui.AMBER : Ui.FAINT, false);
            load.setPadding(dp(14), 0, dp(14), dp(4));
            card.addView(load, match(-2));
        }
        meter(card, "RAM", String.format(Locale.US, "%.0f%% · %.1f / %.1f GB", ram, h.memUsedMb / 1024.0, h.memTotalMb / 1024.0), ram, thresholdColor(HostThresholds.percent(ram)));
        meter(card, "Disk (host, via hub)", String.format(Locale.US, "%.0f%% · %.0f / %.0f GB", disk, h.diskUsedGb, h.diskTotalGb), disk, thresholdColor(HostThresholds.percent(disk)));
        kv(card, "Uptime", SystemHealth.uptime(h.uptimeS));
        if (opsError != null) card.addView(errorRow("Last refresh failed: " + opsError), match(-2));
        body.addView(card, match(-2));
    }

    private void servicesCard() {
        if (ops == null) return; // the host card shows loading or the error for the hub
        int bad = 0;
        for (HubApi.Service s : ops.services) if (SystemHealth.serviceLevel(s.state) != SystemHealth.OK) bad++;
        LinearLayout card = section("SERVICES · " + ops.services.size() + (bad > 0 ? " · " + bad + " need attention" : ""), "services");
        if (ops.services.isEmpty()) card.addView(note("No services reported"), match(-2));
        for (HubApi.Service s : SystemHealth.sortServices(ops.services)) card.addView(serviceRow(s), match(-2));
        body.addView(card, match(-2));
    }

    private View serviceRow(HubApi.Service service) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(14), dp(8), dp(12), dp(8));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        int color = levelColor(SystemHealth.serviceLevel(service.state));
        row.addView(dot(color), new LinearLayout.LayoutParams(dp(10), dp(10)));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(12), 0, dp(8), 0);
        TextView name = Ui.text(this, service.name, 15, Ui.TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(name);
        String detail = service.state + (service.sub.isEmpty() ? "" : " · " + service.sub) + (service.since.isEmpty() ? "" : " · since " + service.since);
        TextView d = Ui.text(this, detail, 12, color == Ui.GREEN ? Ui.SUB : color, false);
        d.setMaxLines(2);
        d.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(d);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (!service.kind.isEmpty()) {
            TextView kind = Ui.text(this, service.kind.toUpperCase(Locale.ROOT), 10, Ui.BLUE, true);
            kind.setPadding(dp(8), dp(4), dp(8), dp(4));
            kind.setBackground(Ui.stroke(this, Ui.RAISED, Ui.LINE, 20));
            row.addView(kind);
        }
        row.setContentDescription(service.name + ", " + detail + (service.kind.isEmpty() ? "" : ", " + service.kind) + ". Tap for logs, restart and diagnose");
        row.setOnClickListener(v -> showLogs(service));
        return row;
    }

    private void showLogs(HubApi.Service service) {
        ScrollView logScroll = new ScrollView(this);
        TextView logs = Ui.text(this, "Loading last 200 lines…", 12, Ui.SUB, false);
        logs.setTypeface(Typeface.MONOSPACE);
        logs.setTextIsSelectable(true);
        logs.setPadding(dp(16), dp(12), dp(16), dp(18));
        logScroll.addView(logs);
        Dialog sheet = Sheets.tall(this, service.name, service.kind + " · " + service.state, logScroll,
                Sheets.Item.of(R.drawable.ic_refresh, Ui.AMBER, "Restart", "Confirm and authenticate", () ->
                        Confirm.strong(this, "Restart " + service.name, () -> restart(service.name))),
                Sheets.Item.of(R.drawable.ic_server, Ui.BLUE, "Diagnose with Hermes", "Send recent logs to chat", () -> diagnose(service)));
        network.submit(() -> {
            try {
                List<String> lines = hub.opsLogs(service.name, 200);
                runOnUiThread(() -> {
                    if (!sheet.isShowing()) return;
                    logs.setText(lines.isEmpty() ? "No recent logs" : String.join("\n", lines));
                    logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (sheet.isShowing()) logs.setText(HermesApi.friendly(e)); });
            }
        });
    }

    private void restart(String name) {
        network.submit(() -> {
            try {
                String state = hub.opsRestart(name);
                runOnUiThread(() -> { toast("Restarted " + name + (state.isEmpty() ? "" : " · " + state)); load(false); });
            } catch (Exception e) { runOnUiThread(() -> toast("Restart failed: " + HermesApi.friendly(e))); }
        });
    }

    private void diagnose(HubApi.Service service) {
        network.submit(() -> {
            try {
                List<String> lines = hub.opsLogs(service.name, 60);
                String prompt = "Diagnose why " + service.name + " is " + service.state + ". Recent logs:\n```\n"
                        + String.join("\n", lines.subList(Math.max(0, lines.size() - 60), lines.size())) + "\n```";
                runOnUiThread(() -> startActivity(new Intent(this, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
                        .putExtra(ChatActivity.EXTRA_PROMPT, prompt)
                        .putExtra(ChatActivity.EXTRA_AUTOSEND, true)
                        .putExtra(MainActivity.EXTRA_PROFILE_SECRET, store.intentSecret())));
            } catch (Exception e) { runOnUiThread(() -> toast("Could not load logs: " + HermesApi.friendly(e))); }
        });
    }

    // ---------------------------------------------------------------- platforms

    private void platformsCard() {
        JSONObject platforms = health == null ? null : health.optJSONObject("platforms");
        if (platforms == null || HermesApi.keys(platforms).isEmpty()) return;
        LinearLayout card = section("PLATFORMS", "platforms");
        for (String name : HermesApi.keys(platforms)) {
            String state = SystemHealth.platformState(platforms, name);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(9), dp(14), dp(9));
            row.addView(dot(levelColor(SystemHealth.platformLevel(state))), new LinearLayout.LayoutParams(dp(9), dp(9)));
            TextView n = Ui.text(this, TimeFmt.humanizeKey(name), 14, Ui.TEXT, false);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
            np.setMargins(dp(10), 0, 0, 0);
            row.addView(n, np);
            row.addView(Ui.text(this, state.isEmpty() ? "unknown" : state, 12, Ui.SUB, false));
            row.setContentDescription(n.getText() + ", " + (state.isEmpty() ? "unknown" : state));
            card.addView(row, match(-2));
        }
        body.addView(card, match(-2));
    }

    // ---------------------------------------------------------------- capabilities

    private void capabilitiesCard() {
        LinearLayout card = section("CAPABILITIES", "capabilities");
        if (caps == null) { card.addView(capsError != null ? errorRow(capsError) : skeleton(), match(-2)); body.addView(card, match(-2)); return; }
        JSONObject c = caps;
        String platform = SystemHealth.text(c, "platform");
        if (!platform.isEmpty()) kv(card, "Platform", platform);

        JSONObject features = c.optJSONObject("features");
        if (features != null && HermesApi.keys(features).size() > 0) {
            subLabel(card, "FEATURES");
            card.addView(featureGrid(features), match(-2));
        }

        Object endpoints = c.opt("endpoints");
        int endpointCount = -1;
        if (endpoints instanceof org.json.JSONArray) endpointCount = ((org.json.JSONArray) endpoints).length();
        else if (endpoints instanceof JSONObject) endpointCount = HermesApi.keys((JSONObject) endpoints).size();
        if (endpointCount >= 0) kv(card, "Endpoints", String.valueOf(endpointCount));
        body.addView(card, match(-2));
    }

    private View featureGrid(JSONObject features) {
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setPadding(dp(6), 0, dp(6), dp(8));
        for (String key : HermesApi.keys(features)) {
            Object v = features.opt(key);
            if (!(v instanceof Boolean)) continue;
            boolean on = (Boolean) v;
            LinearLayout cell = new LinearLayout(this);
            cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setPadding(dp(8), dp(6), dp(8), dp(6));
            TextView mark = Ui.text(this, on ? "✓" : "✕", 13, on ? Ui.GREEN : Ui.FAINT, true);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(mark, new LinearLayout.LayoutParams(dp(18), -2));
            TextView label = Ui.text(this, TimeFmt.humanizeKey(key), 13, on ? Ui.TEXT : Ui.FAINT, false);
            cell.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            cell.setContentDescription(label.getText() + ", " + (on ? "Available" : "Unavailable"));
            GridLayout.LayoutParams p = new GridLayout.LayoutParams();
            p.width = 0;
            p.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            grid.addView(cell, p);
        }
        return grid;
    }

    // ---------------------------------------------------------------- connection / test

    private void connectionCard() {
        LinearLayout card = section("CONNECTION", "connection");
        kv(card, "Endpoint", store.endpoint().isEmpty() ? "Not configured" : store.endpoint());
        if (hubOn) kv(card, "Hub", store.hubUrl());
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(14), dp(10), dp(14), dp(12));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        TextView label = Ui.text(this, "Test connection", 14, Ui.TEXT, false);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        testRow = Ui.text(this, testing ? "TESTING…" : "TAP TO TEST", 12, Ui.BLUE, true);
        testRow.setLetterSpacing(.05f);
        row.addView(testRow);
        row.setOnClickListener(v -> testConnection());
        card.addView(row, match(-2));
        body.addView(card, match(-2));
    }

    private void testConnection() {
        if (testing) return;
        testing = true;
        testRow.setText("TESTING…");
        testRow.setTextColor(Ui.SUB);
        network.submit(() -> {
            long start = System.nanoTime();
            HermesApi.Result r = api.health();
            long ms = (System.nanoTime() - start) / 1_000_000;
            runOnUiThread(() -> {
                testing = false;
                if (r.ok) { testRow.setText(ms + " ms"); testRow.setTextColor(Ui.GREEN); }
                else { testRow.setText("Failed"); testRow.setTextColor(Ui.RED); toast(r.text); }
            });
        });
    }

    // ---------------------------------------------------------------- shared row builders

    private LinearLayout section(String title, String key) {
        TextView label = Ui.text(this, title, 11, Ui.BLUE, true);
        label.setLetterSpacing(.09f);
        LinearLayout.LayoutParams lp = match(-2);
        lp.setMargins(dp(10), dp(18), 0, dp(8));
        body.addView(label, lp);
        anchors.put(key, label);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(this, Ui.SURFACE, 16));
        return card;
    }

    private void subLabel(LinearLayout card, String title) {
        TextView label = Ui.text(this, title, 11, Ui.FAINT, true);
        label.setLetterSpacing(.08f);
        LinearLayout.LayoutParams lp = match(-2);
        lp.setMargins(dp(14), dp(10), dp(14), dp(4));
        card.addView(label, lp);
    }

    private void kv(LinearLayout card, String key, String value) { kvColored(card, key, value, Ui.TEXT); }

    private void kvColored(LinearLayout card, String key, String value, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(7), dp(14), dp(7));
        TextView k = Ui.text(this, key, 13, Ui.SUB, false);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, -2, 1);
        row.addView(k, kp);
        String shown = value == null || value.isEmpty() ? "—" : value;
        TextView v = Ui.text(this, shown, 13, color == Ui.GREEN ? Ui.TEXT : color, color != Ui.TEXT);
        v.setMaxLines(3);
        v.setGravity(Gravity.END);
        // Long values (timestamps, paths) take the row's width below the label instead of crushing it.
        if (shown.length() > 26) {
            row.setOrientation(LinearLayout.VERTICAL); row.setGravity(Gravity.START);
            kp.width = -1; kp.weight = 0; k.setLayoutParams(kp);
            v.setGravity(Gravity.START); v.setPadding(0, dp(2), 0, 0);
            row.addView(v, new LinearLayout.LayoutParams(-1, -2));
        } else {
            row.addView(v, new LinearLayout.LayoutParams(-2, -2));
        }
        row.setContentDescription(key + ", " + shown);
        card.addView(row, match(-2));
    }

    /** Label and value over a thin bar; percent 0-100 fills it. */
    private void meter(LinearLayout card, String label, String value, double percent, int color) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(8));
        LinearLayout line = new LinearLayout(this);
        line.addView(Ui.text(this, label, 13, Ui.SUB, false), new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(Ui.text(this, value, 14, color == Ui.BLUE ? Ui.TEXT : color, true));
        row.addView(line);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000); bar.setProgress((int) Math.min(1000, Math.max(0, percent * 10)));
        bar.setProgressTintList(ColorStateList.valueOf(color));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.RAISED));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams p = match(6); p.topMargin = dp(8); row.addView(bar, p);
        row.setContentDescription(label + ", " + value);
        card.addView(row, match(-2));
    }

    /** Placeholder bars while a source loads, so the layout doesn't jump when data arrives. */
    private View skeleton() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(14), dp(10));
        box.setContentDescription("Loading");
        for (int w : new int[]{70, 45, 58}) {
            LinearLayout line = new LinearLayout(this);
            View bar = new View(this);
            bar.setBackground(Ui.round(this, Ui.RAISED, 6));
            line.addView(bar, new LinearLayout.LayoutParams(0, dp(12), w));
            line.addView(new View(this), new LinearLayout.LayoutParams(0, dp(12), 100 - w));
            LinearLayout.LayoutParams lp = match(-2); lp.bottomMargin = dp(10);
            box.addView(line, lp);
        }
        return box;
    }

    private TextView note(String text) {
        TextView t = Ui.text(this, text, 13, Ui.SUB, false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        return t;
    }

    private View errorRow(String error) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(14), dp(10), dp(14), dp(14));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        row.setOnClickListener(v -> load(true));
        TextView t = Ui.text(this, error == null ? "Couldn't load" : error, 13, Ui.RED, false);
        t.setLineSpacing(0, 1.15f);
        row.addView(t);
        TextView r = Ui.text(this, "TAP TO RETRY", 11, Ui.BLUE, true);
        r.setLetterSpacing(.05f);
        r.setPadding(0, dp(8), 0, 0);
        row.addView(r);
        row.setContentDescription((error == null ? "Couldn't load" : error) + ". Tap to retry");
        return row;
    }

    private View dot(int color) {
        View v = new View(this);
        v.setBackground(Ui.circle(color));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private static int levelColor(int level) { return level == SystemHealth.OK ? Ui.GREEN : level == SystemHealth.WARN ? Ui.AMBER : Ui.RED; }
    private static int thresholdColor(int level) { return level == 2 ? Ui.RED : level == 1 ? Ui.AMBER : Ui.BLUE; }

    private void toast(String s) { Toast.makeText(this, s == null || s.isEmpty() ? "Done" : s, Toast.LENGTH_SHORT).show(); }
    @Override public void onBackPressed() { if (!Nav.leaveFromTab(this, Layout.Tab.SYSTEM)) Ui.back(this); }
}
