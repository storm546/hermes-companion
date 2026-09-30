package cloud.stormlabs.hermescompanion;

import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.voice.VoiceInteractionSession;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A real assistant overlay: a bottom card shown over whatever app the user was in, invoked by the
 * assist gesture or a power-button hold. It listens, streams the reply from {@link RunManager} and
 * speaks it, without ever leaving the app the user was already using.
 */
public final class HermesVoiceSession extends VoiceInteractionSession implements RunManager.Observer {
    /** Show arg: opened by the wake word, which is already recording the command. */
    static final String ARG_FROM_WAKE = "hermes_from_wake";


    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();

    private SettingsStore store;
    private AgentBackend api;
    private RunManager runs;

    // Resolved lazily on first show, cached across shows within this session's lifetime.
    private String sessionId, sessionTitle = "Hermes";

    private RunManager.LiveRun currentRun;
    private VoiceRecorder recorder;
    private boolean listening;
    private boolean takeInFlight, waitingForWake;
    private int takeToken;
    private Speaker speaker;
    private int invocationToken;
    private int submissionToken = -1;

    // Screen context captured by the framework for this invocation only.
    private String screenText;
    private String screenshotDataUrl;
    private boolean useScreen = true;

    // Views
    private LinearLayout card;
    private TextView statusLine, transcriptLine, toolLine, replyText;
    private ScrollView replyScroll;
    private LinearLayout approvalRow;
    private EditText textInput;
    private ImageButton micButton, sendButton;
    private TextView stopButton, openInAppButton, useScreenChip, accessView;
    private View permissionRow;

    public HermesVoiceSession(Context context) { super(context); }

    @Override public void onCreate() {
        super.onCreate();
        store = new SettingsStore(getContext());
        Ui.apply(getContext());
        apiProfile = store.profileId();
        api = Backends.create(store, apiProfile);
        runs = RunManager.get(getContext());
    }

    /** The session outlives hide(): after a profile switch it must not keep talking to the old profile. */
    private String apiProfile;

    // ── content view ────────────────────────────────────────────────────────────────────────────

    @Override public View onCreateContentView() {
        Context c = getContext();
        FrameLayout root = new FrameLayout(c);
        root.setOnClickListener(v -> hide());

        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(c, Ui.BAR, 20));
        card.setPadding(0, 0, 0, dp(c, 10));
        card.setOnClickListener(v -> { });

        View handle = new View(c);
        handle.setBackground(Ui.round(c, Ui.FAINT, 99));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(c, 36), dp(c, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL; hp.setMargins(0, dp(c, 10), 0, dp(c, 8));
        card.addView(handle, hp);

        LinearLayout headerRow = new LinearLayout(c);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(c, 16), 0, dp(c, 8), dp(c, 4));
        TextView title = Ui.text(c, "Hermes", 16, Ui.TEXT, true);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        accessView = Ui.text(c, "Full access", 11, Ui.AMBER, true);
        accessView.setPadding(dp(c, 4), 0, dp(c, 4), 0);
        accessView.setVisibility(View.GONE);
        headerRow.addView(accessView);
        useScreenChip = Ui.text(c, "Use screen", 12, Ui.BLUE, true);
        useScreenChip.setVisibility(View.GONE);
        useScreenChip.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        useScreenChip.setOnClickListener(v -> { useScreen = !useScreen; renderScreenChip(); });
        headerRow.addView(useScreenChip, new LinearLayout.LayoutParams(-2, -2));
        Ui.touchTarget(useScreenChip, headerRow);
        TextView close = Ui.text(c, "×", 26, Ui.SUB, false);
        close.setPadding(dp(c, 12), 0, dp(c, 4), 0);
        close.setContentDescription("Close voice overlay");
        close.setOnClickListener(v -> hide());
        headerRow.addView(close, new LinearLayout.LayoutParams(-2, dp(c, 40)));
        card.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));
        Ui.touchTarget(close, card);

        statusLine = Ui.text(c, "Listening…", 13, Ui.SUB, false);
        statusLine.setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 4));
        card.addView(statusLine, new LinearLayout.LayoutParams(-1, -2));

        transcriptLine = Ui.text(c, "", 17, Ui.TEXT, false);
        transcriptLine.setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 8));
        transcriptLine.setLineSpacing(0, 1.15f);
        card.addView(transcriptLine, new LinearLayout.LayoutParams(-1, -2));

        toolLine = Ui.text(c, "", 12, Ui.AMBER, false);
        toolLine.setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 4));
        toolLine.setVisibility(View.GONE);
        card.addView(toolLine, new LinearLayout.LayoutParams(-1, -2));

        replyScroll = new ScrollView(c);
        replyText = Ui.text(c, "", 15, Ui.TEXT, false);
        replyText.setLineSpacing(0, 1.18f);
        replyText.setPadding(dp(c, 16), 0, dp(c, 16), dp(c, 8));
        replyScroll.addView(replyText);
        replyScroll.setVisibility(View.GONE);
        card.addView(replyScroll, new LinearLayout.LayoutParams(-1, -2));

        approvalRow = new LinearLayout(c);
        approvalRow.setPadding(dp(c, 8), 0, dp(c, 8), dp(c, 4));
        approvalRow.setVisibility(View.GONE);
        HorizontalScrollView approvalScroll = new HorizontalScrollView(c);
        approvalScroll.setHorizontalScrollBarEnabled(false);
        approvalScroll.addView(approvalRow);
        card.addView(approvalScroll, new LinearLayout.LayoutParams(-1, -2));

        permissionRow = buildPermissionRow(c);
        permissionRow.setVisibility(View.GONE);
        card.addView(permissionRow, new LinearLayout.LayoutParams(-1, -2));

        card.addView(buildInputRow(c), new LinearLayout.LayoutParams(-1, -2));
        card.addView(buildButtonRow(c), new LinearLayout.LayoutParams(-1, -2));

        root.addView(card, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        Ui.liftAboveSystemBars(card);
        return root;
    }

    private View buildPermissionRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 10));
        TextView msg = Ui.text(c, "Hermes needs microphone access to listen.", 13, Ui.SUB, false);
        row.addView(msg, new LinearLayout.LayoutParams(-1, -2));
        TextView grant = Ui.text(c, "GRANT MICROPHONE ACCESS", 13, Color.WHITE, true);
        grant.setGravity(Gravity.CENTER); grant.setLetterSpacing(.03f);
        grant.setBackground(Ui.gradient(c, 0xff4a7ae8, 0xff3b61c2, 12));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, dp(c, 46));
        gp.topMargin = dp(c, 8);
        grant.setOnClickListener(v -> {
            try {
                getContext().startActivity(new Intent(getContext(), MainActivity.class)
                        .putExtra(MainActivity.EXTRA_START_VOICE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            } catch (Throwable ignored) { }
            hide();
        });
        row.addView(grant, gp);
        return row;
    }

    private View buildInputRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
        LinearLayout pill = new LinearLayout(c);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.stroke(c, Ui.SURFACE, Ui.LINE, 22));
        textInput = new EditText(c);
        textInput.setTextColor(Ui.TEXT); textInput.setHintTextColor(Ui.FAINT);
        textInput.setHint("Message Hermes"); textInput.setTextSize(15);
        textInput.setBackground(null);
        textInput.setPadding(dp(c, 16), dp(c, 10), dp(c, 6), dp(c, 10));
        textInput.setMinLines(1); textInput.setMaxLines(4);
        textInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        textInput.setOnEditorActionListener((v, a, e) -> {
            if (a == EditorInfo.IME_ACTION_SEND) { submitTyped(); return true; }
            return false;
        });
        pill.addView(textInput, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(pill, new LinearLayout.LayoutParams(0, -2, 1));

        sendButton = Ui.icon(c, R.drawable.ic_send, "Send");
        sendButton.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        sendButton.setBackground(Ui.circle(Ui.BLUE));
        sendButton.setOnClickListener(v -> submitTyped());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        sp.setMargins(dp(c, 8), 0, 0, 0);
        row.addView(sendButton, sp);
        Ui.touchTarget(sendButton, row);
        return row;
    }

    private View buildButtonRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 4));

        micButton = Ui.icon(c, R.drawable.ic_mic, "Listen");
        micButton.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.BLUE));
        micButton.setOnClickListener(v -> { if (listening) stopListening(); else startListening(false); });
        row.addView(micButton, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        Ui.touchTarget(micButton, row);

        stopButton = Ui.text(c, "STOP", 12, Ui.RED, true);
        stopButton.setGravity(Gravity.CENTER); stopButton.setLetterSpacing(.04f);
        stopButton.setVisibility(View.GONE);
        stopButton.setOnClickListener(v -> { if (currentRun != null) runs.stop(currentRun); });
        row.addView(stopButton, new LinearLayout.LayoutParams(0, dp(c, 48), 1));

        openInAppButton = Ui.text(c, "OPEN IN APP", 12, Ui.SUB, true);
        openInAppButton.setGravity(Gravity.CENTER); openInAppButton.setLetterSpacing(.03f);
        openInAppButton.setOnClickListener(v -> openInApp());
        row.addView(openInAppButton, new LinearLayout.LayoutParams(0, dp(c, 48), 1));
        return row;
    }

    private int dp(Context c, int v) { return Ui.dp(c, v); }

    // ── lifecycle ───────────────────────────────────────────────────────────────────────────────

    @Override public void onShow(Bundle args, int flags) {
        super.onShow(args, flags);
        accessView.setVisibility("Full access".equals(store.actionMode()) ? View.VISIBLE : View.GONE);
        final int token = ++invocationToken;
        if (recorder != null) { recorder.cancel(); recorder = null; }
        listening = false;
        if (!shown) { shown = true; WakeWordService.suspendForOverlay(); }
        String selectedProfile = store.profileId();
        if (!selectedProfile.equals(apiProfile)) { apiProfile = selectedProfile; api = Backends.create(store, apiProfile); sessionId = null; }
        boolean fromWake = args != null && args.getBoolean(ARG_FROM_WAKE);
        try {
            screenText = null; screenshotDataUrl = null; useScreen = true;
            renderScreenChip();
            approvalRow.setVisibility(View.GONE);
            toolLine.setVisibility(View.GONE);
            replyScroll.setVisibility(View.GONE);
            transcriptLine.setText("");
            stopButton.setVisibility(View.GONE);
            statusLine.setText("Tap the mic, or type below");
            takeInFlight = false;
            ++takeToken;
            runs.addObserver(this);
            boolean hasMic = getContext().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            permissionRow.setVisibility(hasMic ? View.GONE : View.VISIBLE);
            micButton.setVisibility(hasMic ? View.VISIBLE : View.GONE);
            micButton.setContentDescription("Listen");
            waitingForWake = fromWake;
            if (fromWake) {
                listening = true; micButton.setContentDescription("Stop listening"); statusLine.setText("Listening…");
                main.postDelayed(() -> {
                    if (token != invocationToken || !shown || !waitingForWake) return;
                    waitingForWake = false;
                    listening = false;
                    WakeWordService.abortCapture();
                    WakeWordService.detachCapture(wakeCapture);
                    micButton.setContentDescription("Listen");
                    statusLine.setText("Tap the mic, or type below");
                }, 35_000);
                wakeCapture = new WakeWordService.Capture() {
                    public void onLevel(float level) { if (token == invocationToken && shown && listening && waitingForWake) statusLine.setText(levelText(level)); }
                    public void onCaptured(byte[] pcm, boolean heardSpeech) {
                        if (token == invocationToken && shown && waitingForWake) {
                            waitingForWake = false;
                            handleTake(pcm, heardSpeech, true);
                        }
                    }
                };
                WakeWordService.attachCapture(wakeCapture);
            }
            resolveSession(() -> {
                RunManager.LiveRun active = runs.active(apiProfile, sessionId);
                if (active != null) { attach(active); return; }
                if (fromWake || submissionToken == token) return;
                if (hasMic) startListening(false);
                else statusLine.setText("Microphone access needed");
            });
        } catch (Throwable t) { statusLine.setText("Hermes couldn't start: " + t.getMessage()); }
    }

    @Override public void onHide() {
        super.onHide();
        ++invocationToken;
        waitingForWake = false;
        WakeWordService.detachCapture(wakeCapture);
        if (shown) { shown = false; WakeWordService.resumeForOverlay(); }
        stopListening();
        if (recorder != null) { recorder.cancel(); recorder = null; }
        if (speaker != null) { speaker.shutdown(); speaker = null; }
        runs.removeObserver(this);
        if (sessionId != null && runs.isVisible(apiProfile, sessionId)) runs.clearVisibleSession(apiProfile, sessionId);
        currentRun = null;
    }

    @Override public void onDestroy() {
        super.onDestroy();
        ++invocationToken;
        bg.shutdownNow();
    }

    // ── screen context ──────────────────────────────────────────────────────────────────────────

    @Override public void onHandleAssist(Bundle data, AssistStructure structure, AssistContent content) {
        super.onHandleAssist(data, structure, content);
        if (!store.useScreenContext() || structure == null) return;
        try {
            String extracted = extractText(structure);
            main.post(() -> { screenText = extracted; renderScreenChip(); });
        } catch (Throwable ignored) { }
    }

    @Override public void onHandleScreenshot(Bitmap screenshot) {
        super.onHandleScreenshot(screenshot);
        if (!store.useScreenContext() || screenshot == null) return;
        bg.submit(() -> {
            try {
                int w = screenshot.getWidth(), h = screenshot.getHeight();
                int max = Math.max(w, h);
                Bitmap scaled = max > 1280 ? Bitmap.createScaledBitmap(screenshot, Math.round(w * 1280f / max), Math.round(h * 1280f / max), true) : screenshot;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out);
                final String url = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                main.post(() -> { screenshotDataUrl = url; renderScreenChip(); });
            } catch (Throwable ignored) { }
        });
    }

    private String extractText(AssistStructure structure) {
        StringBuilder sb = new StringBuilder();
        int windows = structure.getWindowNodeCount();
        for (int i = 0; i < windows && sb.length() < 6000; i++) {
            AssistStructure.WindowNode w = structure.getWindowNodeAt(i);
            AssistStructure.ViewNode root = w == null ? null : w.getRootViewNode();
            if (root != null) collectText(root, sb);
        }
        return sb.length() > 6000 ? sb.substring(0, 6000) : sb.toString();
    }

    private void collectText(AssistStructure.ViewNode node, StringBuilder sb) {
        if (node == null || sb.length() >= 6000) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) sb.append(t).append('\n');
        CharSequence cd = node.getContentDescription();
        if (cd != null && cd.length() > 0 && !cd.equals(t)) sb.append(cd).append('\n');
        int n = node.getChildCount();
        for (int i = 0; i < n && sb.length() < 6000; i++) collectText(node.getChildAt(i), sb);
    }

    private void renderScreenChip() {
        boolean has = (screenText != null && !screenText.trim().isEmpty()) || screenshotDataUrl != null;
        useScreenChip.setVisibility(has ? View.VISIBLE : View.GONE);
        useScreenChip.setBackground(Ui.stroke(getContext(), useScreen ? 0x225a9cf4 : Color.TRANSPARENT, Ui.BLUE, 99));
        useScreenChip.setText(useScreen ? "Use screen ✓" : "Use screen");
        useScreenChip.setContentDescription("Use screen, " + (useScreen ? "On" : "Off"));
    }

    // ── session resolution ──────────────────────────────────────────────────────────────────────

    private boolean sessionResolving;
    private final List<Runnable> sessionWaiters = new ArrayList<>();
    private void resolveSession(Runnable then) {
        if (sessionId != null) { then.run(); return; }
        final int token = invocationToken;
        sessionWaiters.add(() -> {
            if (token != invocationToken) return;
            if (sessionId != null) then.run();
        });
        if (sessionResolving) return;
        sessionResolving = true;
        bg.submit(() -> {
            String sid; String stitle = "Hermes", error = null;
            try {
                if (store.assistantOwnSession()) {
                    String cached = store.assistantSessionId();
                    if (cached != null && !cached.isEmpty()) { sid = cached; stitle = "Assistant"; }
                    else {
                        HermesApi.SessionInfo s;
                        try { s = api.ensureSession("Assistant"); }
                        catch (Exception first) { s = api.ensureSession("Assistant"); }
                        sid = s.id; stitle = s.displayTitle(); store.assistantSessionId(sid);
                    }
                } else {
                    sid = store.sessionId(); stitle = "Hermes";
                }
            } catch (Throwable t) {
                String stored = store.assistantOwnSession() ? store.assistantSessionId() : store.sessionId();
                sid = stored == null || stored.isEmpty() ? null : stored;
                stitle = "Hermes";
                error = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String fsid = sid, ftitle = stitle, failure = error;
            main.post(() -> {
                if (token == invocationToken) {
                    sessionId = fsid; sessionTitle = ftitle;
                    if (fsid == null) statusLine.setText("Can't reach Hermes · " + failure);
                }
                sessionResolving = false;
                List<Runnable> waiters = new ArrayList<>(sessionWaiters);
                sessionWaiters.clear();
                for (Runnable waiter : waiters) waiter.run();
            });
        });
    }

    // ── speech recognition ──────────────────────────────────────────────────────────────────────

    /** Record with end-of-speech detection and use the selected recognizer. */
    /** {@code followUp}: opened by conversation mode after a reply, where silence just means "done". */
    private void startListening(boolean followUp) {
        if (!shown) return;
        this.followUp = followUp;
        if (getContext().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionRow.setVisibility(View.VISIBLE); micButton.setVisibility(View.GONE);
            return;
        }
        if (currentRun != null && currentRun.active()) return;
        if (speaker != null) speaker.stop();
        // running() rather than != null: a stopped recorder whose callback never comes must not disable the mic;
        // stale callbacks from it are ignored by the activeRecorder checks below.
        if (recorder != null && recorder.running()) return;
        ++takeToken;
        takeInFlight = false;
        listening = true;
        micButton.setContentDescription("Stop listening");
        transcriptLine.setText("");
        statusLine.setText("Listening…");
        final VoiceRecorder activeRecorder = new VoiceRecorder(true);
        recorder = activeRecorder;
        final int token = invocationToken;
        recorder.start(new VoiceRecorder.Listener() {
            public void onLevel(float level) { main.post(() -> { if (token == invocationToken && shown && recorder == activeRecorder) statusLine.setText(levelText(level)); }); }
            public void onError(String message) { main.post(() -> { if (token != invocationToken || !shown || recorder != activeRecorder) return; recorder = null; listening = false; micButton.setContentDescription("Listen"); statusLine.setText("Microphone problem · " + message); }); }
            public void onDone(byte[] pcm, boolean heardSpeech) { main.post(() -> { if (token == invocationToken && shown && recorder == activeRecorder) { recorder = null; handleTake(pcm, heardSpeech, false); } }); }
        });
    }

    private boolean shown, followUp;

    /** The command the wake word recorded right after "Hermes". */
    private WakeWordService.Capture wakeCapture;

    private static String levelText(float level) {
        StringBuilder b = new StringBuilder("Listening ");
        for (int i = 0; i < Math.min(8, 1 + (int) (level * 12)); i++) b.append('•');
        return b.toString();
    }

    /** Main thread: a finished recording, from the mic button, conversation mode or the wake word. */
    private void handleTake(byte[] pcm, boolean heardSpeech, boolean fromWake) {
        if (takeInFlight) return;
        takeInFlight = true;
        final int token = invocationToken;
        final int take = takeToken;
        listening = false;
        micButton.setContentDescription("Listen");
        statusLine.setText(heardSpeech ? "Transcribing…" : followUp && !fromWake ? "Tap the mic to keep talking" : "Didn't catch that · tap the mic, or type below");
        if (!heardSpeech) return;
        new Thread(() -> {
            try {
                String raw = SpeechRecognition.transcribe(getContext(), store, pcm);
                String text = fromWake ? WakeWordService.stripWake(raw) : raw.trim();
                main.post(() -> {
                    if (token != invocationToken || take != takeToken || !shown) return;
                    if (!text.isEmpty()) submit(text, true);
                    // Only "Hermes" made it into the take: the command is still coming, so listen for it.
                    else if (fromWake && !raw.trim().isEmpty()) startListening(false);
                    else statusLine.setText("Nothing recognised · tap the mic to retry");
                });
            } catch (Exception e) {
                main.post(() -> { if (token == invocationToken && take == takeToken && shown) statusLine.setText("Speech recognition failed · type below"); });
            }
        }, "whisper").start();
    }

    private void stopListening() {
        if (listening) statusLine.setText("Tap the mic, or type below");
        listening = false;
        waitingForWake = false;
        micButton.setContentDescription("Listen");
        WakeWordService.abortCapture();
        if (recorder != null) recorder.stop();
    }

    private void submitTyped() {
        String text = textInput.getText().toString().trim();
        if (text.isEmpty()) return;
        textInput.setText("");
        submit(text, false);
    }

    // ── sending ─────────────────────────────────────────────────────────────────────────────────

    private String lastText;
    private int agentRound;
    private boolean lastVoice;

    private void submit(String text, boolean voice) { submit(text, voice, false); }

    private void submit(String text, boolean voice, boolean automatic) {
        if (!shouldStopSpeakerForSubmit(text)) return;
        if (speaker != null) speaker.stop();
        ++takeToken;
        if (recorder != null) { recorder.cancel(); recorder = null; }
        PhoneAgent agent = PhoneAgent.current();
        if (!automatic && agent != null && isAgentStopCommand(text)) {
            stopListening();
            agent.stop();
            transcriptLine.setText("Stopped");
            statusLine.setText("Stopped");
            return;
        }
        if (!automatic) agentRound = 0;
        submissionToken = invocationToken;
        lastText = text; lastVoice = voice;
        stopListening();
        transcriptLine.setText(automatic ? "Hermes is continuing…" : text);
        resolveSession(() -> {
            List<String> images = (!automatic && useScreen && screenshotDataUrl != null) ? java.util.Collections.singletonList(screenshotDataUrl) : null;
            String screenForContext = !automatic && useScreen ? screenText : null;
            String screenBlock = DeviceContext.screenBlock(screenForContext == null ? null : screenForContext.substring(0, Math.min(6000, screenForContext.length())));
            String userText = text + (screenBlock.isEmpty() ? "" : "\n\n" + screenBlock);
            Object payload = ChatActivity.payload(userText, images);
            String systemMessage = DeviceContext.systemMessage(getContext(), store, voice);
            RunManager.LiveRun run = runs.start(api, apiProfile, sessionId, sessionTitle, payload, systemMessage, text, false);
            if (run == null) { statusLine.setText("Hermes is already working · wait a moment"); return; }
            run.voice = voice;
            attach(run);
        });
    }

    static boolean shouldStopSpeakerForSubmit(String text) { return text != null && !text.trim().isEmpty(); }
    static boolean shouldSpeakReply(boolean voice, boolean spoken, boolean enabled, String error) {
        return voice && !spoken && enabled && error == null;
    }
    static boolean shouldListenAfterRun(boolean conversation, boolean voice, String error) {
        return conversation && voice && error == null;
    }
    static boolean shouldSubmitDelayed(int expectedToken, int currentToken, boolean shown) {
        return expectedToken == currentToken && shown;
    }
    static boolean isAgentStopCommand(String text) {
        switch (normalizeStopCommand(text)) {
            case "stop": case "cancel": case "stop it": case "cancel it": case "thats enough": return true;
            default: return false;
        }
    }

    static String normalizeStopCommand(String text) {
        if (text == null) return "";
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) words.append(c);
            else if (c != '\'' && c != '’' && words.length() > 0 && words.charAt(words.length() - 1) != ' ') words.append(' ');
        }
        String normalized = words.toString().trim();
        return normalized.startsWith("hermes ") ? normalized.substring(7) : normalized;
    }

    private void attach(RunManager.LiveRun run) {
        currentRun = run;
        // The overlay is showing this run, so the manager should not also notify about it.
        runs.setVisibleSession(run.profileId, run.sessionId);
        statusLine.setText(run.active() ? "Hermes" : "");
        render(run);
    }

    // ── RunManager.Observer ─────────────────────────────────────────────────────────────────────

    @Override public void onRunUpdate(RunManager.LiveRun run, String kind) {
        if (currentRun == null || !run.belongsTo(currentRun.profileId, currentRun.sessionId) || run != currentRun) return;
        if (RunManager.UPDATE_ERROR.equals(kind) && resendInFreshSession(run)) return;
        if (RunManager.UPDATE_FINISHED.equals(kind) || RunManager.UPDATE_ERROR.equals(kind)) finishRun(run);
        else render(run);
    }

    /** The saved assistant session was deleted (drawer, another client): start a fresh one and send again, once. */
    private boolean resendInFreshSession(RunManager.LiveRun run) {
        if (lastText == null || run.error == null || !run.error.contains("Session not found") || !run.sessionId.equals(store.assistantSessionId())) return false;
        store.assistantSessionId(null);
        runs.forget(run.profileId, run.sessionId);
        currentRun = null; sessionId = null;
        submit(lastText, lastVoice);
        lastText = null; // submit() set it again; a second 404 should show, not loop
        return true;
    }

    private void render(RunManager.LiveRun run) {
        String text;
        synchronized (run) { text = run.text.toString(); }
        String shown = Markdown.plain(DeviceActions.stripForDisplay(text));
        replyScroll.setVisibility(shown.trim().isEmpty() ? View.GONE : View.VISIBLE);
        replyText.setText(shown);
        toolLine.setVisibility(TextUtils.isEmpty(run.lastToolLine) || run.approval != null ? View.GONE : View.VISIBLE);
        toolLine.setText(run.lastToolLine);
        stopButton.setVisibility(run.active() ? View.VISIBLE : View.GONE);
        micButton.setVisibility(run.active() ? View.GONE : (getContext().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ? View.VISIBLE : View.GONE));
        statusLine.setText(run.error != null ? run.error : run.approval != null ? "Waiting for your approval" : run.active() ? (run.lastToolLine.isEmpty() ? "Thinking…" : "Working…") : "Hermes");
        renderApproval(run);
        capReplyHeight();
    }

    private void renderApproval(RunManager.LiveRun run) {
        approvalRow.removeAllViews();
        View scroller = (View) approvalRow.getParent();
        if (!api.capabilitiesForUi().approvals || run.approval == null) { scroller.setVisibility(View.GONE); return; }
        scroller.setVisibility(View.VISIBLE);
        for (String choice : run.approval.choices) {
            boolean deny = "deny".equals(choice);
            TextView b = Ui.text(getContext(), HermesApi.Approval.label(choice), 13, deny ? Ui.RED : Ui.BLUE, true);
            b.setPadding(dp(getContext(), 14), dp(getContext(), 8), dp(getContext(), 14), dp(getContext(), 8));
            b.setBackground(Ui.stroke(getContext(), Color.TRANSPARENT, deny ? Ui.RED : Ui.BLUE, 99));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(getContext(), 8), 0, 0, 0);
            b.setOnClickListener(v -> runs.approve(run, choice, r -> { if (run.active()) render(run); }));
            approvalRow.addView(b, lp);
        }
    }

    /** The reply area is capped to roughly half the screen and scrolls beyond that. */
    private void capReplyHeight() {
        replyScroll.post(() -> {
            int max = getContext().getResources().getDisplayMetrics().heightPixels / 2;
            ViewGroup.LayoutParams lp = replyScroll.getLayoutParams();
            int wanted = replyText.getHeight() > max ? max : ViewGroup.LayoutParams.WRAP_CONTENT;
            if (lp.height != wanted) { lp.height = wanted; replyScroll.setLayoutParams(lp); }
        });
    }

    private void finishRun(RunManager.LiveRun run) {
        render(run);
        if (PhoneAgent.isRunning(run.profileId, run.sessionId)) { if (currentRun == run) currentRun = null; runs.forget(run.profileId, run.sessionId); return; }
        boolean screenConfirmation = false;
        String followUp = null;
        if (!run.actionsHandled) {
            if (PhoneAgent.shouldStart(run)) {
                run.actionsHandled = true;
                PhoneAgent.start(getContext(), run);
                if (currentRun == run) currentRun = null;
                runs.forget(run.profileId, run.sessionId);
                hide(); // don't cover the app while the agent works
                return;
            }
            run.actionsHandled = true;
            if (!run.pendingActions.isEmpty()) {
                List<DeviceActions.Action> screenSteps = new ArrayList<>();
                List<DeviceActions.Action> otherActions = new ArrayList<>();
                for (DeviceActions.Action action : run.pendingActions)
                    (DeviceActions.isScreenStep(action.type) ? screenSteps : otherActions).add(action);
                List<DeviceActionRunner.Outcome> results = DeviceActionRunner.runAll(getContext(), otherActions, run.sessionId);
                followUp = DeviceActionRunner.resultsMessage(results);
                String summary = DeviceActionRunner.summary(results);
                if (!screenSteps.isEmpty() && !DeviceActions.needsConfirmation(screenSteps.get(0), store)) {
                    results.addAll(DeviceActionRunner.runAll(getContext(), screenSteps, run.sessionId));
                    summary = DeviceActionRunner.summary(results);
                } else if (!screenSteps.isEmpty()) {
                    if (HermesAccessibilityService.enabled()) {
                        Intent confirmation = ScreenStepConfirmActivity.intent(getContext(), screenSteps, run.sessionId,
                                DeviceActionRunner.screenStepApp(results));
                        try {
                            try { startAssistantActivity(confirmation); }
                            catch (Throwable fallback) { getContext().startActivity(confirmation); }
                            screenConfirmation = true;
                            summary += (summary.isEmpty() ? "" : "\n") + "Screen steps awaiting confirmation";
                        } catch (Throwable unavailable) {
                            results.addAll(DeviceActionRunner.runAll(getContext(), screenSteps, run.sessionId));
                            summary = DeviceActionRunner.summary(results);
                        }
                    } else {
                        results.addAll(DeviceActionRunner.runAll(getContext(), screenSteps, run.sessionId));
                        summary = DeviceActionRunner.summary(results);
                    }
                }
                if (!summary.isEmpty()) toolLine.setText(summary);
            }
        }
        if (screenConfirmation) {
            if (currentRun == run) currentRun = null;
            runs.forget(run.profileId, run.sessionId);
            hide();
            return;
        }
        if (run.error == null && followUp != null && agentRound < store.agentRounds()) {
            agentRound++;
            if (currentRun == run) currentRun = null;
            runs.forget(run.profileId, run.sessionId);
            String next = followUp;
            final int token = invocationToken;
            main.postDelayed(() -> { if (shouldSubmitDelayed(token, invocationToken, shown)) submit(next, run.voice, true); }, 150);
            return;
        }
        boolean shouldSpeak = shouldSpeakReply(run.voice, run.spoken, store.speakReplies(), run.error);
        if (shouldSpeak) { run.spoken = true; speak(Markdown.speakable(run.finalText())); }
        else if (shouldListenAfterRun(store.conversationMode(), run.voice, run.error)) startListening(true);
        if (currentRun == run) currentRun = null;
        runs.forget(run.profileId, run.sessionId);
    }

    // ── text to speech ──────────────────────────────────────────────────────────────────────────

    private void speak(String text) {
        if (text == null || text.trim().isEmpty()) {
            if (shown && store.conversationMode()) startListening(true);
            return;
        }
        if (speaker == null) {
            final int token = invocationToken;
            speaker = new Speaker(getContext(), store);
            speaker.onDone(id -> { if ("converse".equals(id) && store.conversationMode()) main.post(() -> {
                if (token == invocationToken && shown) startListening(true);
            }); });
        }
        speaker.speak(text, store.conversationMode() ? "converse" : "hermes");
    }

    // ── open in app / close ─────────────────────────────────────────────────────────────────────

    private void openInApp() {
        try {
            Intent i = new Intent(getContext(), MainActivity.class)
                    .putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (sessionId != null) i.putExtra(MainActivity.EXTRA_SESSION, sessionId);
            if (Build.VERSION.SDK_INT >= 34) {
                try { startAssistantActivity(i); } catch (Throwable fallback) { getContext().startActivity(i); }
            } else {
                getContext().startActivity(i);
            }
        } catch (Throwable ignored) { }
        hide();
    }
}
