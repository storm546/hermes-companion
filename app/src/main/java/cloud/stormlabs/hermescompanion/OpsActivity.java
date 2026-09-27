package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Host metrics and service operations from hermes-hub. */
public final class OpsActivity extends Activity {
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private HubApi hub;
    private LinearLayout body;
    private boolean visible, loading;
    private int request;
    private final Runnable poll = new Runnable() { @Override public void run() { refresh(); handler.postDelayed(this, 15_000); } };

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.legacyWindowInsets(this);
        SettingsStore store = new SettingsStore(this);
        hub = new HubApi(store.hubUrl(), store.apiKey());
        getWindow().setStatusBarColor(Ui.BAR);
        getWindow().setNavigationBarColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.BAR);
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(56)));
        bar.addView(Ui.text(this, "Homelab", 19, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton refresh = Ui.icon(this, R.drawable.ic_refresh, "Refresh");
        refresh.setOnClickListener(v -> refresh());
        bar.addView(refresh, new LinearLayout.LayoutParams(dp(48), dp(56)));
        root.addView(bar, match(56));
        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(28));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        Ui.fitInsets(root, root);
        body.addView(Ui.text(this, "Loading host and services…", 14, Ui.SUB, false));
    }

    @Override protected void onResume() { super.onResume(); visible = true; handler.removeCallbacks(poll); poll.run(); }
    @Override protected void onPause() { visible = false; handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onDestroy() { request++; network.shutdownNow(); super.onDestroy(); }

    private void refresh() {
        if (loading) return;
        loading = true;
        final int current = ++request;
        network.submit(() -> {
            try {
                HubApi.Services result = hub.opsServices();
                runOnUiThread(() -> { if (current != request) return; loading = false; if (visible) render(result); });
            } catch (Exception e) {
                String error = HermesApi.friendly(e);
                runOnUiThread(() -> {
                    loading = false;
                    if (current != request || !visible) return;
                    body.removeAllViews();
                    TextView retry = Ui.text(this, "Couldn't load homelab\n" + error + "\n\nTap to retry", 14, Ui.SUB, false);
                    retry.setPadding(dp(16), dp(28), dp(16), dp(28));
                    retry.setOnClickListener(v -> refresh());
                    body.addView(retry);
                });
            }
        });
    }

    private void render(HubApi.Services result) {
        body.removeAllViews();
        HubApi.Host h = result.host;
        double ram = HostThresholds.ratio(h.memUsedMb, h.memTotalMb);
        double disk = HostThresholds.ratio(h.diskUsedGb, h.diskTotalGb);
        String warning = HostThresholds.percent(disk) == 2 ? String.format(Locale.US, "Disk %.0f%% full on %s", disk, h.hostname)
                : HostThresholds.percent(ram) == 2 ? String.format(Locale.US, "RAM %.0f%% used on %s", ram, h.hostname)
                : HostThresholds.percent(h.cpuPct) == 2 ? String.format(Locale.US, "CPU %.0f%% on %s", h.cpuPct, h.hostname) : "";
        if (!warning.isEmpty()) {
            TextView banner = Ui.text(this, warning, 14, Ui.RED, true);
            banner.setPadding(dp(16), dp(14), dp(16), dp(14));
            banner.setBackground(Ui.stroke(this, 0xff2b2023, Ui.RED, 14));
            body.addView(banner, match(-2));
        }
        label("HOST");
        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setPadding(dp(14), dp(8), dp(14), dp(8));
        host.setBackground(Ui.round(this, Ui.SURFACE, 16));
        metricRow(host, "CPU", String.format(Locale.US, "%.1f%%", h.cpuPct), HostThresholds.percent(h.cpuPct),
                "LOAD", String.format(Locale.US, "%.2f", h.load1), HostThresholds.load(h.load1, h.cores));
        metricRow(host, "RAM", String.format(Locale.US, "%d / %d MB", h.memUsedMb, h.memTotalMb), HostThresholds.percent(ram),
                "DISK", String.format(Locale.US, "%.1f / %.1f GB", h.diskUsedGb, h.diskTotalGb), HostThresholds.percent(disk));
        long days = h.uptimeS / 86400, hours = (h.uptimeS % 86400) / 3600;
        TextView uptime = Ui.text(this, "UPTIME  " + days + "d " + hours + "h", 11, Ui.SUB, true);
        uptime.setPadding(dp(4), dp(8), 0, dp(4));
        host.addView(uptime);
        body.addView(host, match(-2));
        label("SERVICES  ·  " + result.services.size());
        if (result.services.isEmpty()) body.addView(Ui.text(this, "No services reported", 14, Ui.SUB, false));
        for (HubApi.Service service : result.services) serviceCard(service);
    }

    private void label(String value) {
        TextView label = Ui.text(this, value, 11, Ui.BLUE, true);
        label.setLetterSpacing(.09f);
        LinearLayout.LayoutParams p = match(-2);
        p.setMargins(dp(10), dp(16), 0, dp(8));
        body.addView(label, p);
    }

    private void metricRow(LinearLayout parent, String first, String value, int firstLevel, String second, String other, int secondLevel) {
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, dp(64), 1);
        left.setMargins(0, dp(2), dp(3), dp(2));
        row.addView(metric(first, value, firstLevel), left);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, dp(64), 1);
        right.setMargins(dp(3), dp(2), 0, dp(2));
        row.addView(metric(second, other, secondLevel), right);
        parent.addView(row);
    }

    private View metric(String name, String value, int level) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(9), dp(7), dp(4), 0);
        int color = level == 2 ? Ui.RED : level == 1 ? Ui.AMBER : Ui.TEXT;
        tile.setBackground(level == 0 ? Ui.round(this, Ui.SURFACE, 10)
                : Ui.stroke(this, level == 2 ? 0xff2b2023 : 0xff2d281e, color, 10));
        TextView heading = Ui.text(this, name, 10, level == 0 ? Ui.FAINT : color, true);
        heading.setLetterSpacing(.08f);
        tile.addView(heading);
        tile.addView(Ui.text(this, value, 15, color, true));
        return tile;
    }

    private void serviceCard(HubApi.Service service) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(Ui.ripple(this, Ui.SURFACE, 16));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String state = service.state.toLowerCase(Locale.ROOT);
        int color = state.equals("active") || state.equals("running") ? Ui.GREEN : state.equals("activating") ? Ui.AMBER : Ui.RED;
        View dot = new View(this);
        dot.setBackground(Ui.circle(color));
        row.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView name = Ui.text(this, service.name, 16, Ui.TEXT, true);
        name.setPadding(dp(10), 0, dp(8), 0);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView kind = Ui.text(this, service.kind.toUpperCase(Locale.ROOT), 10, Ui.BLUE, true);
        kind.setPadding(dp(8), dp(4), dp(8), dp(4));
        kind.setBackground(Ui.stroke(this, Ui.RAISED, Ui.LINE, 20));
        row.addView(kind);
        card.addView(row);
        TextView detail = Ui.text(this, service.state + (service.sub.isEmpty() ? "" : " · " + service.sub)
                + (service.since.isEmpty() ? "" : "\nSince " + service.since), 12, Ui.SUB, false);
        detail.setPadding(dp(20), dp(6), 0, 0);
        card.addView(detail);
        card.setOnClickListener(v -> showLogs(service));
        LinearLayout.LayoutParams p = match(-2);
        p.bottomMargin = dp(10);
        body.addView(card, p);
    }

    private void showLogs(HubApi.Service service) {
        ScrollView scroll = new ScrollView(this);
        TextView logs = Ui.text(this, "Loading last 200 lines…", 12, Ui.SUB, false);
        logs.setTypeface(Typeface.MONOSPACE);
        logs.setTextIsSelectable(true);
        logs.setPadding(dp(16), dp(12), dp(16), dp(18));
        scroll.addView(logs);
        Dialog sheet = Sheets.tall(this, service.name, service.kind + " · " + service.state, scroll,
                Sheets.Item.of(R.drawable.ic_refresh, Ui.AMBER, "Restart", "Confirm and authenticate", () ->
                        Sheets.confirm(this, "Restart " + service.name + "?", "This will briefly interrupt the service.", "Restart", true,
                                () -> authenticateThenRestart(service.name))),
                Sheets.Item.of(R.drawable.ic_server, Ui.BLUE, "Diagnose with Hermes", "Send recent logs to chat", () -> diagnose(service)));
        network.submit(() -> {
            try {
                List<String> lines = hub.opsLogs(service.name, 200);
                runOnUiThread(() -> {
                    if (!sheet.isShowing()) return;
                    logs.setText(lines.isEmpty() ? "No recent logs" : String.join("\n", lines));
                    scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                });
            } catch (Exception e) {
                runOnUiThread(() -> { if (sheet.isShowing()) logs.setText(HermesApi.friendly(e)); });
            }
        });
    }

    private void authenticateThenRestart(String name) {
        if (Build.VERSION.SDK_INT < 28) { restart(name); return; }
        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle("Restart " + name)
                .setSubtitle("Authenticate to restart this service")
                .setNegativeButton("Cancel", getMainExecutor(), (dialog, which) -> {})
                .build();
        prompt.authenticate(new android.os.CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) { restart(name); }
            @Override public void onAuthenticationError(int code, CharSequence message) {
                toast(message.toString());
            }
        });
    }

    private void restart(String name) {
        network.submit(() -> {
            try {
                String state = hub.opsRestart(name);
                runOnUiThread(() -> { toast("Restarted " + name + (state.isEmpty() ? "" : " · " + state)); refresh(); });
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
                        .putExtra(ChatActivity.EXTRA_AUTOSEND, true)));
            } catch (Exception e) { runOnUiThread(() -> toast("Could not load logs: " + HermesApi.friendly(e))); }
        });
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
