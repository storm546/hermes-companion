package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Dashboard for the connected Hermes server: health, gateway state, platforms and capabilities. */
public final class StatusActivity extends Activity {
    public static final String EXTRA_SKILLS = "skills", EXTRA_PROMPT = "prompt";

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private SettingsStore store;
    private AgentBackend api;
    private LinearLayout body;

    private volatile boolean healthLoading = true, capsLoading = true;
    private volatile JSONObject health, caps;
    private volatile String healthError, capsError;

    private TextView testRow;
    private boolean testing;

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.legacyWindowInsets(this);
        store = new SettingsStore(this);
        api = Backends.create(store);
        getWindow().setStatusBarColor(Ui.BAR);
        getWindow().setNavigationBarColor(Ui.BG);
        build();
        refresh();
    }

    @Override protected void onDestroy() { super.onDestroy(); network.shutdownNow(); }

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
        bar.addView(Ui.text(this, "Status", 19, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton refresh = Ui.icon(this, R.drawable.ic_refresh, "Refresh");
        refresh.setOnClickListener(v -> refresh());
        bar.addView(refresh, new LinearLayout.LayoutParams(dp(48), dp(56)));
        root.addView(bar, match(56));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(28));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        Ui.fitInsets(root, root);
    }

    private void refresh() {
        healthLoading = true; capsLoading = true; health = null; caps = null; healthError = null; capsError = null;
        render();
        network.submit(() -> {
            try { JSONObject h = api.healthDetailed(); healthLoading = false; health = h; }
            catch (Exception e) { healthLoading = false; healthError = HermesApi.friendly(e); }
            runOnUiThread(this::render);
        });
        network.submit(() -> {
            try { JSONObject c = api.capabilities(); capsLoading = false; caps = c; }
            catch (Exception e) { capsLoading = false; capsError = HermesApi.friendly(e); }
            runOnUiThread(this::render);
        });
    }

    private void render() {
        body.removeAllViews();
        LinearLayout homelab = new LinearLayout(this);
        homelab.setGravity(Gravity.CENTER_VERTICAL);
        homelab.setPadding(dp(16), 0, dp(16), 0);
        homelab.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        homelab.addView(Ui.text(this, "Homelab", 16, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        homelab.addView(Ui.text(this, "HOST & SERVICES  ›", 11, Ui.BLUE, true));
        homelab.setOnClickListener(v -> startActivity(new Intent(this, OpsActivity.class)));
        if (api.capabilitiesForUi().hub) body.addView(homelab, match(56));
        overviewCard();
        if (health != null) {
            JSONObject metrics = health.optJSONObject("metrics_today");
            if (metrics != null) usageCard(metrics);
            JSONObject platforms = health.optJSONObject("platforms");
            if (platforms != null && HermesApi.keys(platforms).size() > 0) platformsCard(platforms);
        }
        capabilitiesCard();
        connectionCard();
    }

    // ---------------------------------------------------------------- overview

    private void overviewCard() {
        LinearLayout card = section("OVERVIEW");
        if (healthLoading) { card.addView(loadingRow(), match(-2)); body.addView(card, match(-2)); return; }
        if (healthError != null) { card.addView(errorRow(healthError, this::refresh), match(-2)); body.addView(card, match(-2)); return; }
        JSONObject h = health == null ? new JSONObject() : health;

        String status = firstText(h, "status", "state", "ready", "readiness");
        boolean healthy = status.toLowerCase(Locale.ROOT).matches(".*(ok|ready|healthy|online|up).*") || h.optBoolean("ready", false);
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(14), dp(10), dp(14), dp(6));
        int statusColor = healthy ? Ui.GREEN : Ui.RED;
        View dot = dot(statusColor);
        statusRow.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView label = Ui.text(this, status.isEmpty() ? (healthy ? "Online" : "Unknown") : status, 16, Ui.TEXT, true);
        label.setPadding(dp(10), 0, 0, 0);
        statusRow.addView(label);
        card.addView(statusRow, match(-2));

        JSONObject readiness = h.optJSONObject("readiness");
        for (String line : ReadinessChecks.lines(readiness == null ? null : readiness.optJSONObject("checks"))) {
            TextView reason = Ui.text(this, line, 13, statusColor, false);
            reason.setSingleLine(true);
            reason.setEllipsize(TextUtils.TruncateAt.END);
            reason.setPadding(dp(14), dp(2), dp(14), dp(2));
            card.addView(reason, match(-2));
        }

        kv(card, "Version", firstText(h, "version", "hermes_version", "app_version"));
        kv(card, "Gateway state", firstText(h, "gateway_state", "gateway"));
        kv(card, "Active agents", firstText(h, "active_agents", "agents_active"));
        String busy = firstText(h, "gateway_busy", "busy");
        if (!busy.isEmpty()) kv(card, "Gateway busy", busy);
        String heartbeat = firstText(h, "last_heartbeat", "updated_at", "heartbeat_at");
        if (!heartbeat.isEmpty()) kv(card, "Last heartbeat", TimeFmt.relative(heartbeat) + "  (" + heartbeat + ")");
        String pid = firstText(h, "pid");
        if (!pid.isEmpty()) kv(card, "PID", pid);
        body.addView(card, match(-2));
    }

    private void usageCard(JSONObject metrics) {
        double tokens = number(metrics, "tokens", "total_tokens", "tokens_total");
        double requests = number(metrics, "requests", "total_requests", "request_count");
        double latency = number(metrics, "latency_p95_ms", "latency_p95", "p95_latency_ms");
        int budget = store.dailyTokenBudget();
        if (budget > 0 && tokens > budget) {
            TextView banner = Ui.text(this, String.format(Locale.US, "Daily token budget exceeded · %,.0f / %,d tokens", tokens, budget), 14, Ui.RED, true);
            banner.setPadding(dp(16), dp(14), dp(16), dp(14));
            banner.setBackground(Ui.stroke(this, 0xff2b2023, Ui.RED, 14));
            LinearLayout.LayoutParams bp = match(-2); bp.topMargin = dp(12); body.addView(banner, bp);
        }
        LinearLayout card = section("USAGE TODAY");
        usageBar(card, "Tokens", String.format(Locale.US, "%,.0f", tokens), tokens, budget > 0 ? budget : 100_000);
        usageBar(card, "Requests", String.format(Locale.US, "%,.0f", requests), requests, 100);
        usageBar(card, "Latency p95", String.format(Locale.US, "%,.0f ms", latency), latency, 5_000);
        body.addView(card, match(-2));
    }

    private static double number(JSONObject metrics, String... keys) {
        for (String key : keys) if (metrics.has(key)) return metrics.optDouble(key, 0);
        return 0;
    }

    private void usageBar(LinearLayout card, String label, String value, double current, double scale) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(8));
        LinearLayout line = new LinearLayout(this);
        line.addView(Ui.text(this, label, 13, Ui.SUB, false), new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(Ui.text(this, value, 14, Ui.TEXT, true)); row.addView(line);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000); bar.setProgress((int) Math.min(1000, Math.max(0, current / scale * 1000)));
        bar.setProgressTintList(ColorStateList.valueOf(label.equals("Tokens") && store.dailyTokenBudget() > 0 && current > store.dailyTokenBudget() ? Ui.RED : Ui.BLUE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.RAISED));
        LinearLayout.LayoutParams p = match(5); p.topMargin = dp(8); row.addView(bar, p);
        card.addView(row, match(-2));
    }

    // ---------------------------------------------------------------- platforms

    private void platformsCard(JSONObject platforms) {
        LinearLayout card = section("PLATFORMS");
        for (String name : HermesApi.keys(platforms)) {
            Object raw = platforms.opt(name);
            String state = raw instanceof JSONObject ? firstText((JSONObject) raw, "state", "status") : String.valueOf(raw);
            String s = state.toLowerCase(Locale.ROOT);
            int color = (s.contains("connect") || s.contains("run") || s.contains("online") || s.contains("ok"))
                    ? Ui.GREEN : (s.contains("error") || s.contains("fail") || s.contains("disconnect")) ? Ui.RED : Ui.AMBER;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(9), dp(14), dp(9));
            row.addView(dot(color), new LinearLayout.LayoutParams(dp(9), dp(9)));
            TextView n = Ui.text(this, TimeFmt.humanizeKey(name), 14, Ui.TEXT, false);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
            np.setMargins(dp(10), 0, 0, 0);
            row.addView(n, np);
            row.addView(Ui.text(this, state.isEmpty() ? "unknown" : state, 12, Ui.SUB, false));
            card.addView(row, match(-2));
        }
        body.addView(card, match(-2));
    }

    // ---------------------------------------------------------------- capabilities

    private void capabilitiesCard() {
        LinearLayout card = section("CAPABILITIES");
        if (capsLoading) { card.addView(loadingRow(), match(-2)); body.addView(card, match(-2)); return; }
        if (capsError != null) { card.addView(errorRow(capsError, this::refresh), match(-2)); body.addView(card, match(-2)); return; }
        JSONObject c = caps == null ? new JSONObject() : caps;

        String model = firstText(c, "model", "default_model");
        if (!model.isEmpty()) kv(card, "Model", model);
        String platform = firstText(c, "platform");
        if (!platform.isEmpty()) kv(card, "Platform", platform);

        JSONObject features = c.optJSONObject("features");
        if (features != null && HermesApi.keys(features).size() > 0) {
            TextView label = Ui.text(this, "FEATURES", 11, Ui.BLUE, true);
            label.setLetterSpacing(.08f);
            LinearLayout.LayoutParams lp = match(-2);
            lp.setMargins(dp(14), dp(12), dp(14), dp(6));
            card.addView(label, lp);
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
        LinearLayout.LayoutParams gp = match(-2);
        gp.setMargins(dp(6), 0, dp(6), dp(8));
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
        LinearLayout card = section("CONNECTION");
        kv(card, "Endpoint", store.endpoint().isEmpty() ? "Not configured" : store.endpoint());
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(12));
        row.setBackground(Ui.ripple(this, Ui.SURFACE, 0));
        TextView label = Ui.text(this, "Test connection", 14, Ui.TEXT, false);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        testRow = Ui.text(this, "TAP TO TEST", 12, Ui.BLUE, true);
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

    private LinearLayout section(String title) {
        TextView label = Ui.text(this, title, 11, Ui.BLUE, true);
        label.setLetterSpacing(.09f);
        LinearLayout.LayoutParams lp = match(-2);
        lp.setMargins(dp(10), dp(16), 0, dp(8));
        body.addView(label, lp);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(this, Ui.SURFACE, 16));
        return card;
    }

    private void kv(LinearLayout card, String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(7), dp(14), dp(7));
        TextView k = Ui.text(this, key, 13, Ui.SUB, false);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, -2, 1);
        row.addView(k, kp);
        String shown = value == null || value.isEmpty() ? "—" : value;
        TextView v = Ui.text(this, shown, 13, Ui.TEXT, false);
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
        card.addView(row, match(-2));
    }

    private View loadingRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(16), dp(14), dp(16));
        ProgressBar p = new ProgressBar(this);
        p.setIndeterminateTintList(ColorStateList.valueOf(Ui.BLUE));
        row.addView(p, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = Ui.text(this, "Loading…", 13, Ui.SUB, false);
        t.setPadding(dp(10), 0, 0, 0);
        row.addView(t);
        return row;
    }

    private View errorRow(String error, Runnable retry) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(14));
        row.setOnClickListener(v -> retry.run());
        TextView t = Ui.text(this, error == null ? "Couldn't load" : error, 13, Ui.RED, false);
        t.setLineSpacing(0, 1.15f);
        row.addView(t);
        TextView r = Ui.text(this, "TAP TO RETRY", 11, Ui.BLUE, true);
        r.setLetterSpacing(.05f);
        r.setPadding(0, dp(8), 0, 0);
        row.addView(r);
        return row;
    }

    private View dot(int color) {
        View v = new View(this);
        v.setBackground(Ui.circle(color));
        return v;
    }

    private static String firstText(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = HermesApi.clean(o.optString(k, ""));
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s == null || s.isEmpty() ? "Done" : s, android.widget.Toast.LENGTH_SHORT).show(); }
    @Override public void onBackPressed() { Ui.back(this); }
}
