package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ChatGPT-agent-style observe → act loop for on-screen tasks.
 *
 * A reply's device actions used to run once and stop. This drives Hermes through repeated
 * "[PHONE RESULTS] step N" follow-ups — run the actions, wait for the screen to settle, describe
 * it, send it back — until the reply has no more device actions, the user stops it, the kill
 * switch is on, the step cap is hit, or the screen is stuck. It runs headless (RunManager/
 * RunService keep the stream alive without an Activity), so the target app can stay in front
 * while ChatActivity or the voice overlay step aside.
 */
final class PhoneAgent implements RunManager.Observer {

    /** Ask-mode pause and status, rendered by the agent overlay (or a fallback dialog). */
    interface Listener {
        void onStep(int step, int cap, DeviceActions.Action action, boolean askMode);
        void onPendingConfirmation(DeviceActions.Action action, Runnable allow, Runnable stop);
        void onFinished(String summary, boolean ok, boolean needsScreenContent);
        /** Before a tap: highlight {@code bounds}, then call {@code proceed}. Default: no highlight, proceed at once. */
        default void onBeforeTap(Rect bounds, Runnable proceed) { proceed.run(); }
    }

    private static volatile PhoneAgent active;
    static boolean isRunning(String sessionId) { PhoneAgent a = active; return a != null && sessionId != null && sessionId.equals(a.sessionId); }
    static PhoneAgent current() { return active; }

    /** A fallback for the Ask-mode confirmation UI (see {@link #confirm}) before the overlay exists. */
    private static volatile Activity fallbackActivity;
    private static volatile String fallbackSessionId;
    static void attachFallback(Activity activity, String sessionId) { fallbackActivity = activity; fallbackSessionId = sessionId; }
    static void detachFallback(Activity activity) { if (fallbackActivity == activity) { fallbackActivity = null; fallbackSessionId = null; } }

    /** True when a reply is worth handing to the agent loop instead of running its actions once. */
    static boolean shouldStart(RunManager.LiveRun run) {
        if (!HermesAccessibilityService.enabled()) return false;
        for (DeviceActions.Action a : run.pendingActions)
            if (DeviceActions.isScreenStep(a.type) || "open_app".equals(a.type)) return true;
        return false;
    }

    static PhoneAgent start(Context context, AgentBackend api, RunManager.LiveRun run) {
        PhoneAgent agent = new PhoneAgent(context, api, run.sessionId, run.sessionTitle);
        active = agent;
        agent.runs.addObserver(agent);
        HermesAccessibilityService.attachAgentOverlay(agent);
        agent.runStep(run, new ArrayList<>(run.pendingActions));
        return agent;
    }

    final String sessionId;
    private final Context app;
    private final AgentBackend api;
    private final String sessionTitle;
    private final SettingsStore store;
    private final RunManager runs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final StuckDetector stuck = new StuckDetector();
    private volatile Listener listener;
    private volatile boolean stopped;
    private volatile RunManager.LiveRun lastRun;
    private int step;
    // Screenshots (claude-agent-screens): the last follow-up sent and its parts, kept only to
    // retry once without an image if the server rejects it.
    private boolean imagesRejected, lastFollowUpHadImage;
    private RunManager.LiveRun pendingRun;
    private List<DeviceActionRunner.Outcome> pendingResults;
    private String pendingScreen;

    private PhoneAgent(Context context, AgentBackend api, String sessionId, String sessionTitle) {
        this.app = context.getApplicationContext();
        this.api = api; this.sessionId = sessionId; this.sessionTitle = sessionTitle == null ? "Hermes" : sessionTitle;
        this.store = new SettingsStore(app);
        this.runs = RunManager.get(app);
    }

    void setListener(Listener l) { listener = l; }

    void stop() {
        if (stopped) return;
        RunManager.LiveRun run = runs.active(sessionId);
        if (run != null) runs.stop(run);
        finish("Stopped", false, false);
    }

    // ── steps ───────────────────────────────────────────────────────────────────────────────────

    private void runStep(RunManager.LiveRun run, List<DeviceActions.Action> actions) {
        if (stopped) return;
        run.actionsHandled = true;
        lastRun = run;
        switch (stopReason(!actions.isEmpty(), false, store.agentPaused(), step, store.agentSteps(), false)) {
            case DONE: finish(run.finalText(), true, false); return;
            case PAUSED: finish("Paused in the permission centre", false, false); return;
            case CAP: finish("Reached the step limit (" + store.agentSteps() + " steps)", false, false); return;
            default:
        }
        step++;
        runActions(run, actions, 0, new ArrayList<>());
    }

    private void runActions(RunManager.LiveRun run, List<DeviceActions.Action> actions, int i, List<DeviceActionRunner.Outcome> results) {
        if (stopped) return;
        if (i == actions.size()) { afterActions(run, results); return; }
        DeviceActions.Action action = actions.get(i);
        boolean ask = DeviceActions.needsConfirmation(action, store);
        Listener l = listener;
        if (l != null) l.onStep(step, store.agentSteps(), action, ask);
        String replyKey = ReplyKeys.key(sessionId, run.finalText());
        if (ask) {
            confirm(action, () -> runAction(run, actions, i, results, true, replyKey), () -> {
                results.add(DeviceActionRunner.refused(action, "Stopped by user"));
                runActions(run, actions, i + 1, results);
            });
            return;
        }
        runAction(run, actions, i, results, false, replyKey);
    }

    private void runAction(RunManager.LiveRun run, List<DeviceActions.Action> actions, int i, List<DeviceActionRunner.Outcome> results, boolean approved, String replyKey) {
        DeviceActions.Action action = actions.get(i);
        Listener l = listener;
        Rect bounds = l != null && "tap".equals(action.type) ? HermesAccessibilityService.boundsOf(action.str("target")) : null;
        if (bounds != null) l.onBeforeTap(bounds, () -> executeAction(run, actions, i, results, approved, replyKey));
        else executeAction(run, actions, i, results, approved, replyKey);
    }

    private void executeAction(RunManager.LiveRun run, List<DeviceActions.Action> actions, int i, List<DeviceActionRunner.Outcome> results, boolean approved, String replyKey) {
        DeviceActions.Action action = actions.get(i);
        worker.execute(() -> {
            List<DeviceActionRunner.Outcome> out = approved
                    ? DeviceActionRunner.runAll(app, Collections.singletonList(action), sessionId, replyKey, true)
                    : DeviceActionRunner.runAll(app, Collections.singletonList(action), sessionId, replyKey);
            main.post(() -> { if (!stopped) { results.addAll(out); runActions(run, actions, i + 1, results); } });
        });
    }

    /** Ask mode: pause for the overlay, falling back to the existing Confirm flow, or stop. */
    private void confirm(DeviceActions.Action action, Runnable allow, Runnable deny) {
        Listener l = listener;
        if (l != null) { l.onPendingConfirmation(action, allow, deny); return; }
        Activity a = fallbackActivity;
        if (a != null && sessionId.equals(fallbackSessionId) && !a.isFinishing()) {
            Confirm.strong(a, action.describe(), "Allow Hermes to do this on your phone?", allow, deny);
            return;
        }
        finish("Needs your OK — open Hermes", false, false);
    }

    private void afterActions(RunManager.LiveRun run, List<DeviceActionRunner.Outcome> results) {
        if (stopped) return;
        if (!store.allowScreenContent()) { finish("Needs Screen content on in Settings to see what happened.", false, true); return; }
        if (!HermesAccessibilityService.enabled()) { finish("Screen control turned off.", false, false); return; }
        settle(run, results, new SettleWatcher());
    }

    private void settle(RunManager.LiveRun run, List<DeviceActionRunner.Outcome> results, SettleWatcher watcher) {
        if (stopped) return;
        String text = HermesAccessibilityService.describeScreen();
        if (watcher.sample(SystemClock.elapsedRealtime(), text)) { observe(run, results, text); return; }
        main.postDelayed(() -> settle(run, results, watcher), 150);
    }

    private void observe(RunManager.LiveRun run, List<DeviceActionRunner.Outcome> results, String screen) {
        if (stopped) return;
        if (stuck.sample(screen)) { finish("Stuck — the screen isn't changing.", false, false); return; }
        pendingRun = run; pendingResults = results; pendingScreen = screen;
        if (!imagesRejected && store.sendScreenshots() && store.allowScreenContent() && HermesAccessibilityService.canScreenshot()) {
            HermesAccessibilityService.screenshot(url -> main.post(() -> sendFollowUp(run, results, screen, url)));
        } else {
            sendFollowUp(run, results, screen, null);
        }
    }

    private void sendFollowUp(RunManager.LiveRun run, List<DeviceActionRunner.Outcome> results, String screen, String screenshotUrl) {
        if (stopped) return;
        String text = followUpMessage(step, results, screen);
        if (imagesRejected) text += "\n\n(Screenshots turned off after the server rejected an image; continuing with text only.)";
        Object payload = screenshotUrl == null ? text : ChatActivity.payload(text, Collections.singletonList(screenshotUrl));
        String systemMessage = DeviceContext.systemMessage(app, store, run.voice);
        lastFollowUpHadImage = screenshotUrl != null;
        RunManager.LiveRun next = runs.start(api, sessionId, sessionTitle, payload, systemMessage, text);
        if (next == null) { finish("Hermes is already working on this task.", false, false); return; }
        next.voice = run.voice;
        lastRun = next;
    }

    // ── RunManager.Observer: drives the loop for follow-ups this agent started ────────────────────

    @Override public void onRunUpdate(RunManager.LiveRun run, String kind) {
        if (stopped || !sessionId.equals(run.sessionId)) return;
        if (RunManager.UPDATE_APPROVAL.equals(kind) && run.approval != null) { finish("Needs your approval — open Hermes", false, false); return; }
        if (RunManager.UPDATE_ERROR.equals(kind)) {
            if (lastFollowUpHadImage && !imagesRejected && looksLikeImageRejection(run.error) && pendingRun != null) {
                imagesRejected = true; lastFollowUpHadImage = false;
                sendFollowUp(pendingRun, pendingResults, pendingScreen, null);
                return;
            }
            finish(run.error == null ? "Run failed" : run.error, false, false);
            return;
        }
        if (RunManager.UPDATE_FINISHED.equals(kind) && !run.actionsHandled) runStep(run, new ArrayList<>(run.pendingActions));
    }

    private void finish(String summary, boolean ok, boolean needsScreenContent) {
        if (stopped) return;
        stopped = true;
        if (active == this) active = null;
        runs.removeObserver(this);
        worker.shutdown();
        RunManager.LiveRun run = lastRun;
        if (run != null) run.actionsHandled = true;
        Listener l = listener;
        if (l != null) l.onFinished(summary, ok, needsScreenContent);
        if (run != null && !sessionId.equals(runs.visibleSession())) Notifier.result(app, run);
    }

    // ── pure parts: unit-tested directly ───────────────────────────────────────────────────────────

    enum StopReason { NONE, STOPPED, PAUSED, DONE, CAP, STUCK }

    /** No Android/network dependency: how the loop decides to end a task. */
    static StopReason stopReason(boolean hasActions, boolean userStopped, boolean paused, int stepsTaken, int cap, boolean stuck) {
        if (userStopped) return StopReason.STOPPED;
        if (paused) return StopReason.PAUSED;
        if (!hasActions) return StopReason.DONE;
        if (stuck) return StopReason.STUCK;
        if (stepsTaken >= cap) return StopReason.CAP;
        return StopReason.NONE;
    }

    /** The server rejecting an attached screenshot ("this model does not support images", etc.). */
    static boolean looksLikeImageRejection(String error) {
        if (error == null) return false;
        String e = error.toLowerCase(Locale.ROOT);
        return e.contains("image") || e.contains("vision") || e.contains("multimodal");
    }

    /** The "[PHONE RESULTS] step N" follow-up: each action's outcome, then the current screen. */
    static String followUpMessage(int step, List<DeviceActionRunner.Outcome> outcomes, String screen) {
        StringBuilder b = new StringBuilder(DeviceActionRunner.RESULTS_PREFIX).append(" step ").append(step).append('\n');
        for (DeviceActionRunner.Outcome o : outcomes) b.append(o.ok ? "✓ " : "✕ ").append(o.message).append('\n');
        b.append('\n').append(screen == null ? "" : screen);
        return b.toString();
    }

    /** Poll-until-stable: true once the same text has held for STABLE_MS, or MAX_MS has elapsed. */
    static final class SettleWatcher {
        static final long STABLE_MS = 300, MAX_MS = 2000;
        private String lastText; private long lastChangeAt = -1, startedAt = -1;
        boolean sample(long nowMs, String text) {
            if (startedAt < 0) { startedAt = lastChangeAt = nowMs; lastText = text; }
            else if (text == null ? lastText != null : !text.equals(lastText)) { lastText = text; lastChangeAt = nowMs; }
            return nowMs - lastChangeAt >= STABLE_MS || nowMs - startedAt >= MAX_MS;
        }
    }

    /** True once the same non-empty screen text has been observed 3 times in a row (no progress). */
    static final class StuckDetector {
        private String lastText; private int repeats;
        boolean sample(String text) {
            if (text != null && text.equals(lastText)) repeats++; else { lastText = text; repeats = 1; }
            return repeats >= 3;
        }
    }
}
