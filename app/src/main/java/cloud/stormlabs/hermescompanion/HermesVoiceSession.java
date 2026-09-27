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
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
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

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();

    private SettingsStore store;
    private HermesApi api;
    private RunManager runs;

    // Resolved lazily on first show, cached across shows within this session's lifetime.
    private String sessionId, sessionTitle = "Hermes";

    private RunManager.LiveRun currentRun;
    private SpeechRecognizer recognizer;
    private boolean listening;
    private TextToSpeech tts;
    private boolean ttsReady;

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
    private TextView stopButton, openInAppButton, useScreenChip;
    private View permissionRow;

    public HermesVoiceSession(Context context) { super(context); }

    @Override public void onCreate() {
        super.onCreate();
        store = new SettingsStore(getContext());
        api = new HermesApi(store.endpoint(), store.apiKey(), store.sessionId());
        runs = RunManager.get(getContext());
    }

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
        useScreenChip = Ui.text(c, "Use screen", 12, Ui.BLUE, true);
        useScreenChip.setVisibility(View.GONE);
        useScreenChip.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        useScreenChip.setOnClickListener(v -> { useScreen = !useScreen; renderScreenChip(); });
        headerRow.addView(useScreenChip, new LinearLayout.LayoutParams(-2, -2));
        TextView close = Ui.text(c, "×", 26, Ui.SUB, false);
        close.setPadding(dp(c, 12), 0, dp(c, 4), 0);
        close.setOnClickListener(v -> hide());
        headerRow.addView(close, new LinearLayout.LayoutParams(-2, dp(c, 40)));
        card.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));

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
        return row;
    }

    private View buildButtonRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 4));

        micButton = Ui.icon(c, R.drawable.ic_mic, "Listen");
        micButton.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.BLUE));
        micButton.setOnClickListener(v -> { if (listening) stopListening(); else startListening(); });
        row.addView(micButton, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));

        stopButton = Ui.text(c, "STOP", 12, Ui.RED, true);
        stopButton.setGravity(Gravity.CENTER); stopButton.setLetterSpacing(.04f);
        stopButton.setVisibility(View.GONE);
        stopButton.setOnClickListener(v -> { if (currentRun != null) runs.stop(currentRun); });
        row.addView(stopButton, new LinearLayout.LayoutParams(0, dp(c, 40), 1));

        openInAppButton = Ui.text(c, "OPEN IN APP", 12, Ui.SUB, true);
        openInAppButton.setGravity(Gravity.CENTER); openInAppButton.setLetterSpacing(.03f);
        openInAppButton.setOnClickListener(v -> openInApp());
        row.addView(openInAppButton, new LinearLayout.LayoutParams(0, dp(c, 40), 1));
        return row;
    }

    private int dp(Context c, int v) { return Ui.dp(c, v); }

    // ── lifecycle ───────────────────────────────────────────────────────────────────────────────

    @Override public void onShow(Bundle args, int flags) {
        super.onShow(args, flags);
        try {
            screenText = null; screenshotDataUrl = null; useScreen = true;
            renderScreenChip();
            approvalRow.setVisibility(View.GONE);
            toolLine.setVisibility(View.GONE);
            replyScroll.setVisibility(View.GONE);
            transcriptLine.setText("");
            runs.addObserver(this);
            boolean hasMic = getContext().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            permissionRow.setVisibility(hasMic ? View.GONE : View.VISIBLE);
            micButton.setVisibility(hasMic ? View.VISIBLE : View.GONE);
            resolveSession(() -> {
                RunManager.LiveRun active = runs.active(sessionId);
                if (active != null) { attach(active); return; }
                if (hasMic) startListening();
                else statusLine.setText("Microphone access needed");
            });
        } catch (Throwable t) { statusLine.setText("Hermes couldn't start: " + t.getMessage()); }
    }

    @Override public void onHide() {
        super.onHide();
        stopListening();
        if (recognizer != null) { try { recognizer.destroy(); } catch (Throwable ignored) { } recognizer = null; }
        if (tts != null) { try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) { } tts = null; ttsReady = false; }
        runs.removeObserver(this);
        currentRun = null;
    }

    @Override public void onDestroy() {
        super.onDestroy();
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

    /** API 34+ delivers assist data this way instead when there are multiple visible activities; reuse the same extraction. */
    @Override public void onHandleAssist(VoiceInteractionSession.AssistState state) {
        super.onHandleAssist(state);
        if (state == null) return;
        try { onHandleAssist(state.getAssistData(), state.getAssistStructure(), state.getAssistContent()); } catch (Throwable ignored) { }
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
    }

    // ── session resolution ──────────────────────────────────────────────────────────────────────

    private boolean sessionResolving;
    private void resolveSession(Runnable then) {
        if (sessionId != null) { then.run(); return; }
        if (sessionResolving) return;
        sessionResolving = true;
        bg.submit(() -> {
            String sid; String stitle = "Hermes";
            try {
                if (store.assistantOwnSession()) {
                    String cached = store.assistantSessionId();
                    if (cached != null && !cached.isEmpty()) { sid = cached; stitle = "Assistant"; }
                    else {
                        HermesApi.SessionInfo s = api.ensureSession("Assistant");
                        sid = s.id; stitle = s.displayTitle(); store.assistantSessionId(sid);
                    }
                } else {
                    sid = store.sessionId(); stitle = "Hermes";
                }
            } catch (Throwable t) { sid = store.sessionId(); stitle = "Hermes"; }
            final String fsid = sid, ftitle = stitle;
            main.post(() -> { sessionId = fsid; sessionTitle = ftitle; sessionResolving = false; then.run(); });
        });
    }

    // ── speech recognition ──────────────────────────────────────────────────────────────────────

    private void startListening() {
        if (getContext().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionRow.setVisibility(View.VISIBLE); micButton.setVisibility(View.GONE);
            return;
        }
        if (currentRun != null && currentRun.active()) return;
        if (tts != null) try { tts.stop(); } catch (Throwable ignored) { }
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(getContext());
                recognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle params) { statusLine.setText("Listening…"); }
                    @Override public void onBeginningOfSpeech() { }
                    @Override public void onRmsChanged(float rmsdB) { }
                    @Override public void onBufferReceived(byte[] buffer) { }
                    @Override public void onEndOfSpeech() { statusLine.setText("Thinking…"); }
                    @Override public void onError(int error) {
                        listening = false;
                        if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) statusLine.setText("Didn't catch that · tap the mic to try again");
                        else statusLine.setText("Tap the mic, or type below");
                    }
                    @Override public void onResults(Bundle results) {
                        listening = false;
                        List<String> matches = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty() && !matches.get(0).trim().isEmpty()) submit(matches.get(0).trim(), true);
                        else statusLine.setText("Tap the mic, or type below");
                    }
                    @Override public void onPartialResults(Bundle partialResults) {
                        List<String> matches = partialResults == null ? null : partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) transcriptLine.setText(matches.get(0));
                    }
                    @Override public void onEvent(int eventType, Bundle params) { }
                });
            }
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getContext().getPackageName());
            listening = true;
            transcriptLine.setText("");
            statusLine.setText("Listening…");
            recognizer.startListening(i);
        } catch (Throwable t) {
            listening = false;
            statusLine.setText("Speech recognition isn't available · type below");
        }
    }

    private void stopListening() {
        listening = false;
        if (recognizer != null) try { recognizer.stopListening(); } catch (Throwable ignored) { }
    }

    private void submitTyped() {
        String text = textInput.getText().toString().trim();
        if (text.isEmpty()) return;
        textInput.setText("");
        submit(text, false);
    }

    // ── sending ─────────────────────────────────────────────────────────────────────────────────

    private void submit(String text, boolean voice) {
        if (text == null || text.trim().isEmpty()) return;
        stopListening();
        transcriptLine.setText(text);
        resolveSession(() -> {
            List<String> images = (useScreen && screenshotDataUrl != null) ? java.util.Collections.singletonList(screenshotDataUrl) : null;
            Object payload = ChatActivity.payload(text, images);
            String screenForContext = useScreen ? screenText : null;
            String systemMessage = DeviceContext.systemMessage(getContext(), store, voice, screenForContext);
            RunManager.LiveRun run = runs.start(api, sessionId, sessionTitle, payload, systemMessage, text);
            if (run == null) { statusLine.setText("Hermes is already working · wait a moment"); return; }
            run.voice = voice;
            attach(run);
        });
    }

    private void attach(RunManager.LiveRun run) {
        currentRun = run;
        statusLine.setText(run.active() ? "Hermes" : "");
        render(run);
    }

    // ── RunManager.Observer ─────────────────────────────────────────────────────────────────────

    @Override public void onRunUpdate(RunManager.LiveRun run, String kind) {
        if (currentRun == null || !run.sessionId.equals(currentRun.sessionId) || run != currentRun) return;
        if (RunManager.UPDATE_FINISHED.equals(kind) || RunManager.UPDATE_ERROR.equals(kind)) finishRun(run);
        else render(run);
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
        statusLine.setText(run.approval != null ? "Waiting for your approval" : run.active() ? (run.lastToolLine.isEmpty() ? "Thinking…" : "Working…") : "Hermes");
        renderApproval(run);
        capReplyHeight();
    }

    private void renderApproval(RunManager.LiveRun run) {
        approvalRow.removeAllViews();
        View scroller = (View) approvalRow.getParent();
        if (run.approval == null) { scroller.setVisibility(View.GONE); return; }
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
        if (!run.actionsHandled) {
            run.actionsHandled = true;
            if (!run.pendingActions.isEmpty()) {
                List<DeviceActionRunner.Outcome> results = DeviceActionRunner.runAll(getContext(), run.pendingActions);
                String summary = DeviceActionRunner.summary(results);
                if (!summary.isEmpty()) toolLine.setText(summary);
            }
        }
        boolean shouldSpeak = run.voice && !run.spoken && store.speakReplies();
        if (shouldSpeak) { run.spoken = true; speak(Markdown.speakable(run.finalText())); }
        else if (store.conversationMode() && run.voice) startListening();
        if (currentRun == run) currentRun = null;
        runs.forget(run.sessionId);
    }

    // ── text to speech ──────────────────────────────────────────────────────────────────────────

    private void ensureTts(Runnable whenReady) {
        if (tts != null) { if (ttsReady) whenReady.run(); return; }
        tts = new TextToSpeech(getContext(), status -> {
            if (status != TextToSpeech.SUCCESS) return;
            ttsReady = true;
            tts.setLanguage(Locale.getDefault());
            tts.setSpeechRate(store.speechRate());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) { }
                @Override public void onDone(String utteranceId) {
                    if ("converse".equals(utteranceId) && store.conversationMode()) main.post(HermesVoiceSession.this::startListening);
                }
                @Override public void onError(String utteranceId) { }
            });
            whenReady.run();
        });
    }

    private void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        ensureTts(() -> {
            tts.setSpeechRate(store.speechRate());
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, store.conversationMode() ? "converse" : "hermes");
        });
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
