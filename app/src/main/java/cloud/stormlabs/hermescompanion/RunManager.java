package cloud.stormlabs.hermescompanion;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Process-wide owner of the one assistant run that may be in flight at a time, independent of
 * any particular Activity/Session's lifecycle. The voice overlay starts a run and may be torn
 * down before it finishes (the user backed out, the call ended); ChatActivity may be in the
 * foreground watching the same run. Both simply attach as {@link Observer}s.
 */
public final class RunManager {
    private static RunManager instance;
    public static synchronized RunManager get(Context ctx) {
        if (instance == null) instance = new RunManager(ctx.getApplicationContext());
        return instance;
    }

    public enum Outcome { RUNNING, DONE, ERROR, STOPPED }
    public enum Kind { UPDATE_DELTA, TOOL, REASONING, APPROVAL, FINISHED, ERROR }

    public interface Observer { void onRunUpdate(LiveRun run, Kind kind); }

    /** Mutable, shared state for one run. All mutation happens on the main thread. */
    public static final class LiveRun {
        public final String sessionId, title;
        public volatile String runId = "";
        public final StringBuilder text = new StringBuilder();
        public volatile String lastToolLine = "";
        public volatile HermesApi.Approval approval;     // reserved: not emitted by the current gateway protocol
        public volatile List<DeviceActions.Action> pendingActions = new ArrayList<>();
        public volatile boolean actionsHandled;
        public volatile boolean voice;                    // this prompt came from speech
        public volatile boolean spoken;                    // the reply has already been read aloud (skip TTS elsewhere)
        public volatile Outcome outcome = Outcome.RUNNING;
        public volatile String error = "";
        LiveRun(String sessionId, String title) { this.sessionId = sessionId; this.title = title == null ? "" : title; }
        public String finalText() { return text.toString(); }
    }

    private final Context appCtx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newCachedThreadPool();
    private final List<Observer> observers = new CopyOnWriteArrayList<>();
    private volatile LiveRun current;

    private RunManager(Context appCtx) { this.appCtx = appCtx; }

    public void addObserver(Observer o) { if (o != null) observers.add(o); }
    public void removeObserver(Observer o) { observers.remove(o); }
    public LiveRun current() { return current; }

    /**
     * Starts a new run and returns the {@link LiveRun} immediately; the caller may attach to it as
     * an observer to watch progress. systemMessage (device/screen context) is folded into the
     * outgoing payload since the gateway's /chat/stream endpoint takes a single input, not a
     * separate system role.
     */
    public LiveRun start(HermesApi api, String sessionId, String title, Object payload, String systemMessage, String userText) {
        final LiveRun run = new LiveRun(sessionId, title);
        current = run;
        final Object sendPayload = withSystemMessage(payload, systemMessage);
        network.submit(() -> api.streamChat(sessionId, sendPayload, new HermesApi.StreamListener() {
            @Override public void onRunStarted(String runId) {
                main.post(() -> { if (current != run) return; run.runId = runId == null ? "" : runId; notifyObservers(run, Kind.UPDATE_DELTA); });
            }
            @Override public void onDelta(String delta) {
                main.post(() -> { if (current != run) return; run.text.append(delta == null ? "" : delta); notifyObservers(run, Kind.UPDATE_DELTA); });
            }
            @Override public void onTool(String state, String name, String preview) {
                main.post(() -> {
                    if (current != run) return;
                    run.lastToolLine = ("started".equals(state) ? "Using " : "completed".equals(state) ? "Used " : "")
                            + friendlyToolName(name) + (preview == null || preview.isEmpty() ? "" : " · " + preview);
                    DeviceActions.Action action = DeviceActions.parse(name, preview);
                    if (action != null) run.pendingActions.add(action);
                    notifyObservers(run, Kind.TOOL);
                });
            }
            @Override public void onComplete(String finalText) {
                main.post(() -> {
                    if (current != run) return;
                    if (finalText != null && !finalText.isEmpty()) { run.text.setLength(0); run.text.append(finalText); }
                    run.outcome = Outcome.DONE;
                    notifyObservers(run, Kind.FINISHED);
                });
            }
            @Override public void onError(String error) {
                main.post(() -> {
                    if (current != run) return;
                    run.outcome = Outcome.ERROR; run.error = error == null ? "Run failed" : error;
                    notifyObservers(run, Kind.ERROR);
                });
            }
        }));
        return run;
    }

    public void stop(LiveRun run) {
        if (run == null || run.runId.isEmpty()) return;
        network.submit(() -> api(run).stopRun(run.runId));
        run.outcome = Outcome.STOPPED;
    }

    public void approve(LiveRun run, String choice, java.util.function.Consumer<HermesApi.Result> cb) {
        if (run == null || run.runId.isEmpty()) return;
        network.submit(() -> {
            HermesApi.Result r = api(run).approveRun(run.runId, choice);
            if (cb != null) main.post(() -> cb.accept(r));
        });
    }

    /** approve()/stop() need an HermesApi but only carry a run; callers pass their own api into start(), so build a fresh one from settings for these follow-ups. */
    private HermesApi api(LiveRun run) {
        SettingsStore store = new SettingsStore(appCtx);
        return new HermesApi(store.endpoint(), store.apiKey(), store.sessionId());
    }

    private void notifyObservers(LiveRun run, Kind kind) { for (Observer o : observers) o.onRunUpdate(run, kind); }

    private static String friendlyToolName(String name) {
        if (name == null || name.isEmpty()) return "a tool";
        String x = name.replace('_', ' ');
        return Character.toUpperCase(x.charAt(0)) + x.substring(1);
    }

    private static Object withSystemMessage(Object payload, String systemMessage) {
        if (systemMessage == null || systemMessage.trim().isEmpty()) return payload;
        String preamble = "[Context]\n" + systemMessage.trim() + "\n\n[User]\n";
        try {
            if (payload instanceof JSONArray) {
                JSONArray parts = (JSONArray) payload;
                JSONArray out = new JSONArray();
                boolean prefixed = false;
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.optJSONObject(i);
                    if (!prefixed && part != null && "text".equals(part.optString("type"))) {
                        out.put(new JSONObject(part.toString()).put("text", preamble + part.optString("text", "")));
                        prefixed = true;
                    } else out.put(part);
                }
                return out;
            }
            return preamble + String.valueOf(payload);
        } catch (Exception e) { return payload; }
    }
}
