package cloud.stormlabs.hermescompanion;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The conversation screen.
 *
 * Runs are owned by {@link RunManager}, not by this Activity: the screen attaches as an observer,
 * draws the live run (streamed Markdown, thinking, tool cards, approvals) at the bottom of the
 * transcript, and reloads the server transcript when the run ends. Leaving the screen never
 * interrupts Hermes.
 */
public final class ChatActivity extends Activity implements RunManager.Observer {
    public static final String EXTRA_SESSION_ID = "session_id", EXTRA_TITLE = "title", EXTRA_MODEL = "model", EXTRA_PROMPT = "prompt",
            EXTRA_VOICE = "voice", EXTRA_IMAGES = "images", EXTRA_AUTOSEND = "autosend", EXTRA_DICTATE = "dictate";
    private static final int MIC_REQ = 92, CAMERA_REQ = 81, GALLERY_REQ = 82, FILE_REQ = 83, DOCUMENT_REQ = 84, NOTIFY_REQ = 93;
    private static final int PAGE = 60, MAX_IMAGES = 6;
    private static final String[][] COMMANDS = {
            {"new", "Start a fresh conversation"}, {"sessions", "Switch conversation"}, {"stop", "Stop the active run"},
            {"steer", "Redirect the active run"}, {"model", "Change this conversation's model"}, {"fork", "Branch this conversation"},
            {"rename", "Rename this conversation"}, {"pin", "Pin or unpin this conversation"}, {"archive", "Archive this conversation"},
            {"delete", "Delete this conversation"}, {"skills", "Browse installed skills"}, {"tools", "Browse toolsets"},
            {"jobs", "Scheduled jobs"}, {"status", "Server status and usage"}, {"health", "Test the API connection"},
            {"voice", "Talk to Hermes"}, {"export", "Share this transcript"}, {"server", "Audit homelab services"},
            {"home", "Check Home Assistant"}, {"next", "Highest-value next actions"}, {"settings", "Companion settings"}, {"profile", "Switch Hermes profile or server"},
            {"assistant", "Set Hermes as the phone's assistant"}};

    private SettingsStore store; private AgentBackend api; private RunManager runs;
    private String apiProfile;
    private final ExecutorService network = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String sessionId, title, model;
    private boolean pinned, resumed, resumedBefore, lastInputVoice, liveDirty, hasMore;
    private int loadedCount;

    private TextView titleView, subView, accessView, runStrip, replyText, attachLabel, jumpButton;
    private View screenControlReminder;
    private LinearLayout messages, liveBox, replyBar, commandPanel, attachBar, attachThumbs;
    private ScrollView scroller; private EditText composer; private ImageButton sendMic;
    private final java.util.Set<Long> freshMessages = new java.util.HashSet<>();
    private RunManager.LiveRun animatedRun;
    private boolean animatedUser, animatedReply, animatedTyping;
    private HermesApi.Message replyTarget; private Speaker speaker;
    private final List<HermesApi.Message> history = new ArrayList<>();
    private java.util.Map<String, String> actionReports = new java.util.HashMap<>();
    private final List<String> pendingImages = new ArrayList<>();
    /** Text files ride inline as fenced blocks: the gateway rejects file parts on this endpoint. */
    private final List<String[]> pendingFiles = new ArrayList<>();
    private Uri pendingCameraUri;
    private VoiceSheet.Mode requestedVoiceMode = VoiceSheet.Mode.CHAT;
    private String lastDraft;

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }

    // ── lifecycle ───────────────────────────────────────────────────────────────────────────────

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        CrashReporter.install(this);
        Ui.legacyWindowInsets(this);
        store = new SettingsStore(this);
        apiProfile = store.profileId();
        runs = RunManager.get(this);
        sessionId = getIntent().getStringExtra(EXTRA_SESSION_ID);
        if (sessionId == null || sessionId.isEmpty()) { startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_CHAT, true)); finish(); return; }
        title = n(getIntent().getStringExtra(EXTRA_TITLE), "Hermes");
        model = HermesApi.clean(n(getIntent().getStringExtra(EXTRA_MODEL), ""));
        api = client();
        getWindow().setStatusBarColor(Ui.BAR); getWindow().setNavigationBarColor(Ui.BG);
        buildUi();
        initTts();
        composer.setText(store.draft(sessionId));
        composer.setSelection(composer.length());
        loadMessages(true);
        handleLaunchExtras(getIntent());
        refreshSessionMeta();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String target = intent.getStringExtra(EXTRA_SESSION_ID);
        if (target != null && !target.isEmpty() && !target.equals(sessionId)) {
            saveDraft();
            openSession(target, n(intent.getStringExtra(EXTRA_TITLE), "Hermes"), HermesApi.clean(n(intent.getStringExtra(EXTRA_MODEL), "")));
        }
        handleLaunchExtras(intent);
    }

    /** Voice, a prompt to send, or images shared into the conversation. */
    private void handleLaunchExtras(Intent intent) {
        ArrayList<Uri> images = intent.getParcelableArrayListExtra(EXTRA_IMAGES);
        if (images != null) for (Uri u : images) stageImage(u);
        String prompt = intent.getStringExtra(EXTRA_PROMPT);
        boolean autosend = intent.getBooleanExtra(EXTRA_AUTOSEND, true)
                && store.intentSecret().equals(intent.getStringExtra(MainActivity.EXTRA_PROFILE_SECRET));
        if (prompt != null && !prompt.trim().isEmpty()) {
            intent.removeExtra(EXTRA_PROMPT);
            if (autosend && (images == null || images.isEmpty())) ui.postDelayed(() -> sendText(prompt, false), 250);
            else loadIntoComposer(prompt);
        }
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) { intent.removeExtra(EXTRA_VOICE); composer.postDelayed(this::startVoice, 450); }
        else if (intent.getBooleanExtra(EXTRA_DICTATE, false)) { intent.removeExtra(EXTRA_DICTATE); composer.postDelayed(() -> startVoice(VoiceSheet.Mode.DICTATE), 450); }
    }

    @Override protected void onResume() {
        super.onResume();
        if ("Full access".equals(store.actionMode())) Ui.showFade(accessView);
        else accessView.setVisibility(View.GONE);
        screenControlReminder.setVisibility(store.shouldShowScreenControlReminder(HermesAccessibilityService.listed(this)) ? View.VISIBLE : View.GONE);
        WakeWordService.ensure(this);
        askNotificationPermission();
        // Agent follow-ups and other devices add turns while we're away; onCreate already loaded once.
        if (resumedBefore && !busy() && loadedCount <= PAGE && isNearBottom()) loadMessages(false);
        if (resumedBefore) refreshSessionMeta(); // an agent task may have pinned another model
        resumedBefore = true;
        resumed = true;
        runs.addObserver(this);
        runs.setVisibleSession(apiProfile, sessionId);
        PhoneAgent.attachFallback(this, apiProfile, sessionId);
        attachLiveRun();
        PushPoller.schedule(this);
        PushPoller.pollOnce(this);
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        runs.clearVisibleSession(apiProfile, sessionId);
        runs.removeObserver(this);
        PhoneAgent.detachFallback(this);
        saveDraft();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        network.shutdownNow();
        if (speaker != null) speaker.shutdown();
    }

    private AgentBackend client() { return Backends.create(store, apiProfile); }
    private Capabilities features() { return api.capabilitiesForUi(); }
    private Sheets.Item[] visibleItems(Sheets.Item... items) {
        List<Sheets.Item> visible = new ArrayList<>();
        Capabilities c = features();
        for (Sheets.Item item : items) {
            String title = item.title;
            if ((title.equals("Skills") || title.equals("Use a skill")) && !c.skills) continue;
            if ((title.equals("Schedule") || title.equals("Schedule this")) && !c.jobs) continue;
            if ((title.equals("Audit server")) && !c.hub) continue;
            if (title.equals("Recall") && !c.sessionSearch) continue;
            if (title.equals("Model") && !c.models) continue;
            if (title.equals("Fork") && !c.forks) continue;
            if (title.equals("Delete") && !c.deletes) continue;
            if ((title.equals("Camera") || title.equals("Photos") || title.equals("Receipt") || title.equals("Take photo") || title.equals("Choose photos")) && !c.images) continue;
            visible.add(item);
        }
        return visible.toArray(new Sheets.Item[0]);
    }
    private void saveDraft() { if (composer != null && sessionId != null) store.draft(sessionId, composer.getText().toString()); }

    // ── layout ──────────────────────────────────────────────────────────────────────────────────

    private void buildUi() {
        FrameLayout root = new FrameLayout(this); root.setBackgroundColor(Ui.BG);
        LinearLayout column = new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));
        column.addView(buildHeader(), match(focus() ? 48 : 58));
        screenControlReminder = Ui.screenControlReminder(this, store);
        column.addView(screenControlReminder);
        runStrip = Ui.text(this, "", 12, Ui.SUB, true);
        runStrip.setGravity(Gravity.CENTER_VERTICAL); runStrip.setPadding(dp(16), 0, dp(16), 0);
        runStrip.setBackgroundColor(Ui.RAISED); runStrip.setSingleLine(true); runStrip.setEllipsize(TextUtils.TruncateAt.END);
        runStrip.setVisibility(View.GONE);
        runStrip.setOnClickListener(v -> confirmStop());
        column.addView(runStrip, match(34));
        FrameLayout chatLayer = new FrameLayout(this);
        chatLayer.addView(new ChatCanvasView(), new FrameLayout.LayoutParams(-1, -1));
        scroller = new ScrollView(this); scroller.setFillViewport(true);
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(9), dp(12), dp(9), dp(12));
        messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL);
        liveBox = new LinearLayout(this); liveBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(messages, match(-2)); content.addView(liveBox, match(-2));
        scroller.addView(content);
        chatLayer.addView(scroller, new FrameLayout.LayoutParams(-1, -1));
        jumpButton = Ui.text(this, "↓", 20, Ui.TEXT, true);
        jumpButton.setGravity(Gravity.CENTER); jumpButton.setBackground(Ui.stroke(this, Ui.RAISED, Ui.LINE, 99));
        jumpButton.setElevation(dp(6)); jumpButton.setContentDescription("Jump to latest");
        jumpButton.setVisibility(View.GONE);
        jumpButton.setOnClickListener(v -> { scroller.smoothScrollTo(0, scroller.getChildAt(0).getBottom()); jumpButton.setVisibility(View.GONE); });
        FrameLayout.LayoutParams jp = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM | Gravity.END); jp.setMargins(0, 0, dp(14), dp(14));
        chatLayer.addView(jumpButton, jp);
        scroller.setOnScrollChangeListener((v, x, y, ox, oy) -> jumpButton.setVisibility(isNearBottom() ? View.GONE : View.VISIBLE));
        column.addView(chatLayer, new LinearLayout.LayoutParams(-1, 0, 1));

        replyBar = new LinearLayout(this); replyBar.setGravity(Gravity.CENTER_VERTICAL);
        replyBar.setPadding(dp(12), dp(6), dp(6), dp(6)); replyBar.setBackgroundColor(Ui.BAR);
        View line = new View(this); line.setBackgroundColor(Ui.BLUE); replyBar.addView(line, new LinearLayout.LayoutParams(dp(3), dp(36)));
        replyText = Ui.text(this, "", 13, Ui.SUB, false); replyText.setPadding(dp(10), 0, dp(6), 0); replyText.setMaxLines(2);
        replyBar.addView(replyText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = closeGlyph("Cancel reply"); close.setOnClickListener(v -> clearReply()); replyBar.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));
        replyBar.setVisibility(View.GONE); column.addView(replyBar, match(-2));

        commandPanel = new LinearLayout(this); commandPanel.setOrientation(LinearLayout.VERTICAL); commandPanel.setBackgroundColor(Ui.BAR);
        commandPanel.setVisibility(View.GONE); column.addView(commandPanel, match(-2));

        attachBar = new LinearLayout(this); attachBar.setOrientation(LinearLayout.VERTICAL);
        attachBar.setPadding(dp(12), dp(6), dp(6), dp(6)); attachBar.setBackgroundColor(Ui.BAR);
        LinearLayout attachHead = new LinearLayout(this); attachHead.setGravity(Gravity.CENTER_VERTICAL);
        attachLabel = Ui.text(this, "", 13, Ui.TEXT, false); attachLabel.setMaxLines(1); attachLabel.setEllipsize(TextUtils.TruncateAt.END);
        attachHead.addView(attachLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView dropAttach = closeGlyph("Clear attachments"); dropAttach.setOnClickListener(v -> clearAttachments());
        attachHead.addView(dropAttach, new LinearLayout.LayoutParams(dp(44), dp(40)));
        attachBar.addView(attachHead, match(-2));
        HorizontalScrollView thumbScroll = new HorizontalScrollView(this); thumbScroll.setHorizontalScrollBarEnabled(false);
        attachThumbs = new LinearLayout(this); thumbScroll.addView(attachThumbs);
        attachBar.addView(thumbScroll, match(-2));
        attachBar.setVisibility(View.GONE); column.addView(attachBar, match(-2));

        column.addView(buildComposer(), match(-2));
        Nav.tabBar(this, column, Layout.Tab.ASSISTANT);
        Ui.keepAboveKeyboard(root, column);
        setContentView(root);
        if (getIntent().getBooleanExtra(MainActivity.EXTRA_SWITCHING, false)) { getIntent().removeExtra(MainActivity.EXTRA_SWITCHING); // profile switch: fade the chat in from the overlay
            SwitchOverlay.Overlay o = SwitchOverlay.still(this, store.profileName(), store.profileId());
            o.postDelayed(o::dismiss, 100);
        }
    }

    private TextView closeGlyph(String description) { TextView t = Ui.text(this, "×", 28, Ui.SUB, false); t.setGravity(Gravity.CENTER); t.setContentDescription(description); return t; }

    private View buildHeader() {
        LinearLayout bar = new LinearLayout(this); bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(2), 0, dp(2), 0); bar.setBackgroundColor(Ui.BAR);
        if (focus()) return buildFocusHeader(bar);
        if (Ui.layout.drawer()) {
            ImageButton menu = Ui.icon(this, R.drawable.ic_menu, "Conversations"); menu.setOnClickListener(v -> showSessionsDrawer());
            bar.addView(menu, new LinearLayout.LayoutParams(dp(52), dp(56)));
        } else if (Ui.layout == Layout.DASHBOARD) {
            ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back to dashboard"); back.setOnClickListener(v -> onBackPressed());
            bar.addView(back, new LinearLayout.LayoutParams(dp(52), dp(56)));
        } else bar.setPadding(dp(14), 0, dp(2), 0);
        TextView avatar = Ui.avatar(this, title, Ui.BLUE, 39); avatar.setContentDescription("Conversation info"); avatar.setOnClickListener(v -> showSessionInfo());
        bar.addView(avatar, new LinearLayout.LayoutParams(dp(39), dp(39)));
        LinearLayout names = new LinearLayout(this); names.setOrientation(LinearLayout.VERTICAL); names.setPadding(dp(10), 0, 0, 0);
        titleView = Ui.text(this, title, 16, Ui.TEXT, true); titleView.setSingleLine(true); titleView.setEllipsize(TextUtils.TruncateAt.END);
        subView = Ui.text(this, modelLine(), 12, Ui.BLUE, false); subView.setSingleLine(true); subView.setEllipsize(TextUtils.TruncateAt.END);
        if (features().models) subView.setOnClickListener(v -> showModelPicker());
        // Renames and auto-titles only touch titleView; keep the avatar's initial in step.
        titleView.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence x, int a, int b, int c) {}
            public void onTextChanged(CharSequence x, int a, int b, int c) {}
            public void afterTextChanged(Editable e) { String t = e.toString().trim(); avatar.setText(t.isEmpty() ? "H" : t.substring(0, 1).toUpperCase(Locale.ROOT)); }
        });
        names.addView(titleView); names.addView(subView);
        names.setContentDescription("Conversation info"); names.setOnClickListener(v -> showSessionInfo());
        bar.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        accessView = Ui.text(this, "Full access", 11, Ui.AMBER, true);
        accessView.setPadding(dp(4), 0, dp(4), 0);
        accessView.setVisibility("Full access".equals(store.actionMode()) ? View.VISIBLE : View.GONE);
        bar.addView(accessView);
        ImageButton more = Ui.icon(this, R.drawable.ic_more, "More"); more.setOnClickListener(v -> showMore());
        bar.addView(more, new LinearLayout.LayoutParams(dp(48), dp(56)));
        return bar;
    }

    private boolean focus() { return Ui.layout == Layout.FOCUS; }

    /** Focus: one thin title line (tap for info), the command palette and the ⋮ menu. */
    private View buildFocusHeader(LinearLayout bar) {
        bar.setPadding(dp(16), 0, dp(2), 0);
        titleView = Ui.text(this, title, 15, Ui.TEXT, true); titleView.setSingleLine(true); titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setGravity(Gravity.CENTER_VERTICAL); titleView.setContentDescription(null);
        titleView.setOnClickListener(v -> showSessionInfo());
        bar.addView(titleView, new LinearLayout.LayoutParams(0, dp(48), 1));
        subView = Ui.text(this, modelLine(), 12, Ui.BLUE, false); // not shown; the palette has Model
        accessView = Ui.text(this, "Full access", 11, Ui.AMBER, true);
        accessView.setPadding(dp(4), 0, dp(4), 0);
        accessView.setVisibility("Full access".equals(store.actionMode()) ? View.VISIBLE : View.GONE);
        bar.addView(accessView);
        ImageButton palette = Ui.icon(this, R.drawable.ic_search, "Command palette"); palette.setOnClickListener(v -> showPalette());
        bar.addView(palette, new LinearLayout.LayoutParams(dp(48), dp(48)));
        ImageButton more = Ui.icon(this, R.drawable.ic_more, "More"); more.setOnClickListener(v -> showMore());
        bar.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return bar;
    }

    private View buildComposer() {
        LinearLayout outer = new LinearLayout(this); outer.setGravity(Gravity.BOTTOM);
        outer.setPadding(dp(6), dp(6), dp(6), dp(8)); outer.setBackgroundColor(Ui.BG);
        LinearLayout pill = new LinearLayout(this); pill.setGravity(Gravity.BOTTOM);
        pill.setBackground(Ui.stroke(this, Ui.SURFACE, Ui.LINE, 24));
        ImageButton plus = Ui.icon(this, R.drawable.ic_new, "Attach, skills and quick actions"); plus.setOnClickListener(v -> showPlusSheet());
        pill.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));
        composer = new EditText(this);
        composer.setTextColor(Ui.TEXT); composer.setHintTextColor(Ui.FAINT); composer.setHint("Message " + store.serverType());
        composer.setTextSize(focus() ? 18 : 16); composer.setBackgroundColor(Color.TRANSPARENT);
        composer.setPadding(dp(2), dp(focus() ? 16 : 12), dp(14), dp(focus() ? 16 : 12)); composer.setMinLines(focus() ? 2 : 1); composer.setMaxLines(focus() ? 10 : 6);
        composer.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        composer.setImeOptions(EditorInfo.IME_ACTION_SEND);
        composer.setOnEditorActionListener((v, a, e) -> { if (a == EditorInfo.IME_ACTION_SEND) { sendComposer(); return true; } return false; });
        composer.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                updateComposerState(s.toString());
                // Focus: "/" typed into an empty composer opens the palette; the "/" stays for slash commands.
                if (resumed && focus() && c == 1 && st == 0 && s.length() == 1 && s.charAt(0) == '/') showPalette();
            }
            public void afterTextChanged(Editable e) {}
        });
        pill.addView(composer, new LinearLayout.LayoutParams(0, -2, 1));
        outer.addView(pill, new LinearLayout.LayoutParams(0, -2, 1));
        sendMic = Ui.icon(this, R.drawable.ic_mic, "Talk to " + store.serverType());
        sendMic.setTag(R.drawable.ic_mic);
        sendMic.setImageTintList(ColorStateList.valueOf(Color.WHITE)); sendMic.setBackground(Ui.circle(Ui.BLUE));
        sendMic.setOnClickListener(v -> {
            String text = composer.getText().toString().trim();
            if (!text.isEmpty() || hasAttachments()) sendComposer();
            else if (busy()) confirmStop();
            else startVoice();
        });
        sendMic.setOnLongClickListener(v -> { if (busy()) { stopRun(); return true; } return false; });
        int send = focus() ? 56 : 48;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(send), dp(send)); sp.setMargins(dp(6), 0, 0, 0);
        outer.addView(sendMic, sp);
        return outer;
    }

    private boolean busy() { return runs.active(apiProfile, sessionId) != null; }
    private boolean hasAttachments() { return !pendingImages.isEmpty() || !pendingFiles.isEmpty(); }

    private void updateComposerState(String text) {
        boolean has = !text.trim().isEmpty() || hasAttachments();
        if (has) Ui.swapIcon(sendMic,R.drawable.ic_send,busy() ? (features().steer ? "Steer the run" : "Wait for the current run") : "Send");
        else if (busy()) Ui.swapIcon(sendMic,R.drawable.ic_stop,"Stop");
        else Ui.swapIcon(sendMic,R.drawable.ic_mic,"Talk to " + store.serverType());
        composer.setHint(busy() ? (features().steer ? "Steer Hermes while it works…" : "Wait for the current run…") : "Message " + store.serverType());
        renderCommandSuggestions(text);
    }

    private void renderCommandSuggestions(String text) {
        commandPanel.removeAllViews();
        String q = text.trim();
        if (!q.startsWith("/") || q.contains(" ") || q.contains("\n")) { commandPanel.setVisibility(View.GONE); return; }
        String needle = q.substring(1).toLowerCase(Locale.ROOT);
        int count = 0;
        for (String[] c : COMMANDS) {
            if (!c[0].startsWith(needle) || !features().allowsCommand(c[0])) continue;
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(6), dp(12), dp(6)); row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 0));
            TextView cmd = Ui.text(this, "/" + c[0], 14, Ui.BLUE, true); cmd.setTypeface(Typeface.MONOSPACE);
            row.addView(cmd, new LinearLayout.LayoutParams(dp(104), dp(40)));
            row.addView(Ui.text(this, c[1], 13, Ui.SUB, false), new LinearLayout.LayoutParams(0, -2, 1));
            String name = c[0];
            row.setOnClickListener(v -> {
                boolean args = name.equals("new") || name.equals("steer") || name.equals("fork") || name.equals("rename");
                composer.setText("/" + name + (args ? " " : "")); composer.setSelection(composer.length());
                if (!args) sendComposer();
            });
            commandPanel.addView(row, match(48));
            if (++count >= 6) break;
        }
        commandPanel.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
    }

    // ── transcript ──────────────────────────────────────────────────────────────────────────────

    private void loadMessages(boolean showSpinner) {
        final String sid = sessionId;
        if (showSpinner) {
            messages.removeAllViews();
            TextView loading = Ui.text(this, "Loading messages…", 12, Ui.SUB, true);
            loading.setGravity(Gravity.CENTER); loading.setPadding(0, dp(28), 0, 0);
            messages.addView(loading, match(70));
        }
        network.submit(() -> {
            try {
                List<HermesApi.Message> loaded = api.messages(sid, PAGE, 0);
                java.util.Map<String, String> reports = loadActionReports(sid);
                runOnUiThread(() -> {
                    if (!sid.equals(sessionId)) return;
                    freshMessages.clear();
                    if (!showSpinner && !history.isEmpty()) {
                        java.util.Set<Long> old = new java.util.HashSet<>();
                        for (HermesApi.Message m : history) old.add(m.id);
                        for (HermesApi.Message m : loaded) if (m.id != 0 && !old.contains(m.id)) freshMessages.add(m.id);
                    }
                    history.clear(); history.addAll(loaded);
                    actionReports = reports;
                    loadedCount = loaded.size(); hasMore = loaded.size() >= PAGE;
                    renderMessages(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!sid.equals(sessionId)) return;
                    messages.removeAllViews();
                    String error = HermesApi.friendly(e);
                    boolean missing = HermesApi.isSessionNotFound(error);
                    if (missing) forgetMissingSession(sid);
                    TextView err = systemBubble(missing ? "This conversation was deleted · tap to start a new one"
                            : "Could not load this conversation · tap to retry\n" + error, Ui.RED);
                    err.setOnClickListener(v -> { if (missing) createSession("New conversation"); else loadMessages(true); });
                });
            }
        });
    }

    private void loadEarlier(TextView button) {
        final String sid = sessionId;
        button.setText("Loading…");
        network.submit(() -> {
            try {
                List<HermesApi.Message> older = api.messages(sid, PAGE, loadedCount);
                java.util.Map<String, String> reports = loadActionReports(sid);
                runOnUiThread(() -> {
                    if (!sid.equals(sessionId)) return;
                    loadedCount += older.size(); hasMore = older.size() >= PAGE;
                    history.addAll(0, older);
                    actionReports = reports;
                    int before = messages.getHeight();
                    int y = scroller.getScrollY();
                    renderMessages(false);
                    messages.post(() -> scroller.scrollTo(0, y + messages.getHeight() - before));
                });
            } catch (Exception e) { runOnUiThread(() -> { button.setText("Couldn't load · tap to retry"); }); }
        });
    }

    private boolean unansweredProposal;
    void proposalShownUnanswered() { unansweredProposal = true; }

    private void renderMessages(boolean toBottom) {
        messages.removeAllViews();
        unansweredProposal = false;
        java.util.Map<String, String> reports = actionReports;
        if (history.isEmpty() && runs.run(apiProfile, sessionId) == null) { renderEmptyState(); return; }
        if (hasMore) {
            TextView more = pill("Load earlier messages", Ui.BLUE);
            more.setOnClickListener(v -> loadEarlier(more));
        }
        String lastDay = "", lastRole = "", previousUser = "";
        HermesApi.Message lastReply = null;
        for (HermesApi.Message m : history) if ("assistant".equals(m.role) && !DeviceActions.stripForDisplay(m.content).trim().isEmpty()) lastReply = m;
        for (HermesApi.Message m : history) {
            String day = day(m.timestamp);
            if (!day.equals(lastDay)) { datePill(day); lastDay = day; }
            if ("tool".equals(m.role) && m.pairedToolResult) continue;
            if ("tool".equals(m.role)) { for (HermesApi.ToolCall t : m.toolCalls) messages.addView(toolCard(t), toolParams()); continue; }
            if ("system".equals(m.role)) continue;
            if (!m.reasoning.isEmpty() && store.showReasoning() && features().reasoning && !"user".equals(m.role)) messages.addView(reasoningBlock(m.reasoning, false), toolParams());
            // Hermes' own continuation nudges ("[System: The previous response was cut off…]") are stored
            // as user turns; show a quiet note instead of a bubble the user never wrote.
            if ("user".equals(m.role) && m.content.startsWith("[System:")) { systemNote(m.content); continue; }
            if ("user".equals(m.role) && m.content.startsWith(DeviceActionRunner.RESULTS_PREFIX)) {
                messages.addView(resultsCard(m.content), toolParams());
                lastRole = "tool";
                continue;
            }
            if (!m.content.isEmpty() || !m.images.isEmpty()) {
                groupedWithPrevious = m.role.equals(lastRole);
                View bubble = addBubble(m, messages);
                if (bubble != null && freshMessages.contains(m.id)) Ui.riseIn(bubble);
                if (bubble != null) lastRole = m.role;
                String report = "assistant".equals(m.role) ? reports.get(replyKey(sessionId, m.content)) : null;
                if (report != null) messages.addView(actionChip(report), toolParams());
                if (bubble != null && m == lastReply) messages.addView(replyActions(m, previousUser.startsWith("Rewrite this dictation")), match(-2));
            } else if (!m.toolCalls.isEmpty()) lastRole = "tool";
            if ("user".equals(m.role)) previousUser = m.content;
            for (HermesApi.ToolCall t : m.toolCalls) messages.addView(toolCard(t), toolParams());
        }
        if (toBottom) scrollBottom();
        freshMessages.clear();
        store.pendingProposal(sessionId, unansweredProposal);
    }

    private java.util.Map<String, String> loadActionReports(String sid) {
        java.util.Map<String, StringBuilder> reports = new java.util.HashMap<>();
        List<ActivityLog.Entry> entries = ActivityLog.forSession(this, sid, Integer.MAX_VALUE);
        for (int i = entries.size() - 1; i >= 0; i--) {
            ActivityLog.Entry e = entries.get(i);
            if (e.replyKey == null) continue;
            StringBuilder report = reports.computeIfAbsent(e.replyKey, key -> new StringBuilder());
            if (report.length() > 0) report.append('\n');
            report.append(e.ok ? "✓ " : "✕ ").append(e.detail.split("\n", 2)[0]);
        }
        java.util.Map<String, String> result = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, StringBuilder> e : reports.entrySet()) result.put(e.getKey(), e.getValue().toString());
        return result;
    }

    /** A fresh conversation shows what Hermes can do instead of a blank screen. */
    private void renderEmptyState() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(18), dp(48), dp(18), dp(12));
        TextView greetingAvatar = Ui.avatar(this, "Hermes", Ui.BLUE, 64);
        greetingAvatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(greetingAvatar, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView h = Ui.text(this, "What can I do for you?", 18, Ui.TEXT, true); h.setPadding(0, dp(14), 0, dp(4)); h.setGravity(Gravity.CENTER);
        box.addView(h);
        TextView s = Ui.text(this, "Hermes runs tools on your server and can act on this phone.", 13, Ui.SUB, false); s.setGravity(Gravity.CENTER);
        box.addView(s);
        String[][] ideas = {
                {"Plan my day", "Look at what's on my plate today and plan my day in priority order."},
                {"Set a 10-minute timer", "Set a 10 minute timer for a break."},
                {"What's new on the server?", "Check the server's health and tell me anything that needs attention."},
                {"Research something", "Research the latest news on a topic I care about and summarise it with sources."}};
        for (String[] idea : ideas) {
            TextView chip = Ui.text(this, idea[0], 14, Ui.TEXT, false);
            chip.setPadding(dp(16), dp(12), dp(16), dp(12));
            chip.setBackground(Ui.stroke(this, Ui.SURFACE, Ui.LINE, 14));
            chip.setOnClickListener(v -> sendText(idea[1], false));
            LinearLayout.LayoutParams p = match(-2); p.setMargins(dp(12), dp(10), dp(12), 0);
            box.addView(chip, p);
        }
        messages.addView(box, match(-2));
    }

    private LinearLayout.LayoutParams toolParams() { LinearLayout.LayoutParams p = match(-2); p.setMargins(dp(8), dp(3), dp(8), dp(3)); return p; }

    private MarkdownView.Fetcher fetcher() { return url -> api.fetchBytes(url, 8 * 1024 * 1024); }

    private static String replyKey(String session, String reply) {
        return ReplyKeys.key(session, DeviceActions.parse(reply == null ? "" : reply).cleanText);
    }

    /** Set while rendering history: a bubble right after one from the same sender sits tighter. */
    private boolean groupedWithPrevious;

    /** Copy / read aloud / share / retry under Hermes' latest answer, without a long-press. */
    private View replyActions(HermesApi.Message m, boolean dictated) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(6), dp(4), 0, dp(4));
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        String clean = DeviceActions.parse(m.content).cleanText;
        row.addView(miniAction(R.drawable.ic_copy, "Copy", () -> copy(clean)));
        row.addView(miniAction(R.drawable.ic_speaker, "Read aloud", () -> speak(Markdown.speakable(m.content), false)));
        row.addView(miniAction(R.drawable.ic_share, "Share", () -> shareText(Markdown.plain(m.content))));
        row.addView(miniAction(R.drawable.ic_reply, "Reply", () -> beginReply(m)));
        box.addView(row);
        if (dictated) {
            LinearLayout more = new LinearLayout(this); more.setPadding(0, dp(6), 0, 0);
            more.addView(replyTextAction("Text it", R.drawable.ic_phone, () -> composeDraft("sms", clean)));
            more.addView(replyTextAction("Email it", R.drawable.ic_compose, () -> composeDraft("email", clean)));
            box.addView(more);
        }
        return box;
    }

    private View replyTextAction(String label, int icon, Runnable action) {
        TextView button = Ui.pillButton(this, label, icon, Ui.RAISED, Ui.LINE, Ui.BLUE);
        button.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); action.run(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMarginEnd(dp(8));
        button.setLayoutParams(p);
        return button;
    }

    private void composeDraft(String type, String body) {
        try {
            JSONObject args = new JSONObject().put("body", Markdown.plain(body));
            DeviceActionRunner.Outcome outcome = DeviceActionRunner.run(this, new DeviceActions.Action(type, args));
            if (!outcome.ok) toast(outcome.message);
        } catch (Exception e) { toast("No message app available"); }
    }

    private static int tint(int c, int alpha) { return (c & 0xffffff) | (alpha << 24); }

    /** Folded card: rotating chevron + label + count in a pressable header, body shown on tap. */
    private LinearLayout foldCard(String label, String count, int labelColor, View body, boolean open, int fill, int line) {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(4), dp(12), dp(4));
        card.setBackground(Ui.press(this, fill, line, 12));
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL); head.setMinimumHeight(dp(40));
        ImageView chev = new ImageView(this); chev.setImageResource(R.drawable.ic_chevron);
        chev.setImageTintList(ColorStateList.valueOf(labelColor)); chev.setRotation(open ? 0 : -90);
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(18), dp(18)); cp.setMarginEnd(dp(8));
        head.addView(chev, cp);
        TextView l = Ui.text(this, label, 12, labelColor, true);
        head.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
        if (count != null) head.addView(Ui.text(this, count, 11.5f, Ui.FAINT, false));
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2); bp.setMargins(0, 0, 0, dp(6));
        body.setVisibility(open ? View.VISIBLE : View.GONE);
        card.addView(body, bp);
        card.setContentDescription(label + (count == null ? "" : ", " + count));
        card.setOnClickListener(v -> {
            boolean now = body.getVisibility() != View.VISIBLE;
            body.setVisibility(now ? View.VISIBLE : View.GONE);
            chev.animate().rotation(now ? 0 : -90).setDuration(Ui.motionEnabled() ? 150 : 0).start();
        });
        return card;
    }

    /** An automatic phone-results message: a folded card, not a bubble the user typed. */
    private View resultsCard(String content) {
        String body = content.substring(content.indexOf('\n') < 0 ? content.length() : content.indexOf('\n') + 1).trim();
        int sections = body.split("\n## ").length;
        TextView b = Ui.text(this, body.replace("## ", ""), 12, Ui.CODE_TEXT, false);
        b.setTypeface(Typeface.MONOSPACE); b.setLineSpacing(0, 1.12f); b.setTextIsSelectable(true);
        b.setPadding(dp(10), dp(8), dp(10), dp(8)); b.setBackground(Ui.round(this, Ui.CODE_BG, 8));
        return foldCard("Phone → Hermes", sections + " result" + (sections == 1 ? "" : "s"), Ui.BLUE, b, false, tint(Ui.BLUE, 0x14), tint(Ui.BLUE, 0x44));
    }

    /** "Done on this phone" card listing each device action and whether it worked. */
    private View actionChip(String report) {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        boolean failed = report.contains("✕");
        int accent = failed ? Ui.RED : Ui.GREEN;
        card.setBackground(Ui.stroke(this, tint(accent, 0x1a), tint(accent, 0x55), 12));
        TextView h = Ui.text(this, failed ? "ON THIS PHONE · FAILED" : "ON THIS PHONE", 10.5f, accent, true); h.setLetterSpacing(.08f);
        card.addView(h);
        TextView body = Ui.text(this, report, 13.5f, Ui.TEXT, false); body.setPadding(0, dp(4), 0, 0); body.setLineSpacing(0, 1.2f);
        card.addView(body);
        if (report.contains("in Hermes settings") || report.contains("permission not granted")) {
            TextView fix = Ui.pillButton(this, "Open settings", 0, Ui.RAISED, Ui.LINE, Ui.BLUE);
            fix.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2); fp.topMargin = dp(8);
            card.addView(fix, fp);
        }
        return card;
    }

    private View miniAction(int icon, String label, Runnable action) {
        ImageButton b = Ui.icon(this, icon, label);
        b.setImageTintList(ColorStateList.valueOf(Ui.SUB));
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setBackground(Ui.press(this, Ui.RAISED, Ui.LINE, 20));
        b.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); action.run(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40)); p.setMarginEnd(dp(8));
        b.setLayoutParams(p);
        return b;
    }

    /**
     * Per-concept message chrome (Settings › Appearance): bubbles (Graphite, Midnight: narrower,
     * squarer), flat full-width rows with an accent line for Hermes and a right-aligned pill for the
     * user (Paper), or a console log with "> you:" / "hermes:" prefixes (Terminal).
     */
    private LinearLayout.LayoutParams styleMessage(LinearLayout wrap, LinearLayout bubble, boolean mine, boolean grouped) {
        Concept.Chat style = Ui.concept.chat;
        int top = grouped ? dp(1) : Ui.space(this, 5);
        if (style == Concept.Chat.CONSOLE) {
            bubble.setPadding(dp(4), dp(2), dp(4), dp(2));
            if (!grouped) {
                TextView who = Ui.text(this, mine ? "> you:" : "hermes:", 12, mine ? Ui.AMBER : Ui.GREEN, true);
                who.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                bubble.addView(who);
            }
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2); bp.setMargins(0, top, 0, 0);
            return bp;
        }
        if (style == Concept.Chat.FLAT) {
            if (mine) {
                wrap.setGravity(Gravity.END);
                bubble.setPadding(Ui.space(this, 12), Ui.space(this, 7), Ui.space(this, 12), Ui.space(this, 5));
                bubble.setBackground(Ui.round(this, Ui.MINE_TOP, 16));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2); bp.setMargins(dp(56), top, 0, dp(1));
                return bp;
            }
            View accent = new View(this); accent.setBackgroundColor(Ui.BLUE);
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(2), -1); ap.setMargins(0, top, 0, dp(1));
            wrap.addView(accent, ap);
            bubble.setPadding(Ui.space(this, 12), Ui.space(this, 4), Ui.space(this, 4), Ui.space(this, 4));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -2, 1); bp.setMargins(0, top, 0, dp(1));
            return bp;
        }
        wrap.setGravity(mine ? Gravity.END : Gravity.START);
        boolean narrow = Ui.concept.density < 1f;
        bubble.setPadding(Ui.space(this, 14), Ui.space(this, 10), Ui.space(this, 12), Ui.space(this, 6));
        bubble.setBackground(mine ? Ui.gradient(this, Ui.MINE_TOP, Ui.MINE_BOTTOM, 18) : Ui.round(this, Ui.SURFACE, 18));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.setMargins(mine ? dp(narrow ? 80 : 48) : 0, top, mine ? 0 : dp(narrow ? 64 : 28), dp(1));
        return bp;
    }

    private View addBubble(HermesApi.Message m, LinearLayout into) {
        boolean mine = "user".equals(m.role);
        String content = mine ? m.content : DeviceActions.parse(m.content).cleanText;
        if ((mine ? content : DeviceActions.stripForDisplay(m.content)).trim().isEmpty() && m.images.isEmpty()) return null;
        LinearLayout wrap = new LinearLayout(this);
        LinearLayout bubble = new LinearLayout(this); bubble.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = styleMessage(wrap, bubble, mine, groupedWithPrevious);
        View.OnLongClickListener lc = v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showMessageActions(m); return true; };
        for (String img : m.images) {
            View iv = MarkdownView.render(this, "![image](" + img + ")", Ui.TEXT, 15, lc, fetcher());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(220), -2); p.bottomMargin = dp(4);
            bubble.addView(iv, p);
        }
        if (!content.trim().isEmpty()) {
            View body = mine ? MarkdownView.text(this, content, Ui.TEXT, 15, lc) : MarkdownView.render(this, content, Ui.TEXT, 15, lc, fetcher());
            bubble.addView(body);
        }
        TextView time = Ui.text(this, time(m.timestamp) + (mine ? "  ✓✓" : ""), 10, mine ? Ui.MINE_META : Ui.FAINT, false);
        time.setGravity(Gravity.END); time.setPadding(dp(24), dp(4), dp(2), 0);
        bubble.addView(time);
        bubble.setOnLongClickListener(lc);
        wrap.addView(bubble, bp);
        into.addView(wrap, match(-2));
        enableSwipeToReply(wrap, m);
        groupedWithPrevious = false;
        return bubble;
    }

    /** Swipe a message to the right to reply to it, like a messaging app. Taps and long-presses still work. */
    private void enableSwipeToReply(View row, HermesApi.Message m) {
        final float threshold = dp(72), start = dp(18);
        final float[] down = new float[2];
        final boolean[] swiping = {false};
        row.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN: down[0] = e.getRawX(); down[1] = e.getRawY(); swiping[0] = false; return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - down[0], dy = Math.abs(e.getRawY() - down[1]);
                    if (!swiping[0] && dx > start && dx > dy * 2) { swiping[0] = true; v.getParent().requestDisallowInterceptTouchEvent(true); }
                    if (swiping[0]) { v.setTranslationX(Math.min(dx, threshold * 1.4f) * .7f); return true; }
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP: case android.view.MotionEvent.ACTION_CANCEL: {
                    if (!swiping[0]) return false;
                    boolean reply = e.getActionMasked() == android.view.MotionEvent.ACTION_UP && e.getRawX() - down[0] > threshold;
                    v.animate().translationX(0).setDuration(160).start();
                    if (reply) { v.performHapticFeedback(HapticFeedbackConstants.CONFIRM); beginReply(m); }
                    swiping[0] = false;
                    return true;
                }
                default: return false;
            }
        });
    }

    private View toolCard(HermesApi.ToolCall t) {
        LinearLayout card = new LinearLayout(this); card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(56));
        card.setPadding(dp(12), dp(8), dp(10), dp(8)); card.setBackground(Ui.press(this, Ui.RAISED, Ui.LINE, 12));
        TextView icon = Ui.text(this, Tools.glyph(t.name), 14, Color.WHITE, true); icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.round(this, Tools.color(t.name), 9));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout text = new LinearLayout(this); text.setOrientation(LinearLayout.VERTICAL); text.setPadding(dp(10), 0, dp(8), 0);
        text.addView(Ui.text(this, Tools.label(t.name), 14, Ui.TEXT, true));
        String summary = Tools.summary(t);
        if ("{}".equals(summary) && !t.result.isEmpty()) summary = t.result;
        TextView sum = Ui.text(this, summary, 12, Ui.SUB, false);
        sum.setTypeface("terminal".equals(t.name) || Ui.concept.mono ? Typeface.MONOSPACE : Typeface.DEFAULT); sum.setSingleLine(true); sum.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(sum);
        card.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        boolean failed = "failed".equals(t.status), running = "running".equals(t.status);
        int state = failed ? Ui.RED : running ? Ui.AMBER : Ui.GREEN;
        TextView pill = Ui.text(this, failed ? "Failed" : running ? "Running" : "Done", 11, state, true);
        pill.setPadding(dp(8), dp(3), dp(8), dp(3)); pill.setBackground(Ui.round(this, tint(state, 0x26), 20));
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        ImageView arrow = new ImageView(this); arrow.setImageResource(R.drawable.ic_chevron); arrow.setRotation(-90);
        arrow.setImageTintList(ColorStateList.valueOf(Ui.FAINT));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(20), dp(20)); ap.setMarginStart(dp(6));
        card.addView(arrow, ap);
        card.setOnClickListener(v -> openTool(t));
        card.setContentDescription(Tools.label(t.name) + ", " + (failed ? "failed" : running ? "running" : "done") + ". " + summary);
        return card;
    }

    /** Collapsible reasoning. Live reasoning starts open; stored reasoning starts folded. */
    private View reasoningBlock(String reasoning, boolean live) {
        String r = reasoning.trim();
        TextView body = Ui.text(this, live && r.length() > 700 ? "…" + r.substring(r.length() - 700) : r, 12.5f, Ui.SUB, false);
        body.setLineSpacing(0, 1.2f); body.setPadding(dp(26), 0, 0, 0);
        int words = r.isEmpty() ? 0 : r.split("\\s+").length;
        return foldCard(live ? "Thinking" : "Reasoning", live ? null : words + " words", Ui.SUB, body, live, tint(Ui.SUB, 0x14), tint(Ui.SUB, 0x33));
    }

    private void openTool(HermesApi.ToolCall t) {
        String result = t.result;
        if (result.length() > 300000) result = result.substring(0, 300000) + "\n\n[truncated in mobile viewer]";
        startActivity(new Intent(this, ToolDetailActivity.class).putExtra(ToolDetailActivity.EXTRA_NAME, t.name)
                .putExtra(ToolDetailActivity.EXTRA_ARGS, t.arguments).putExtra(ToolDetailActivity.EXTRA_RESULT, result)
                .putExtra(ToolDetailActivity.EXTRA_STATUS, t.status));
    }

    // ── live run ────────────────────────────────────────────────────────────────────────────────

    @Override public void onRunUpdate(RunManager.LiveRun run, String kind) {
        if (!apiProfile.equals(run.profileId)) return;
        if (!run.sessionId.equals(sessionId)) { if (RunManager.UPDATE_FINISHED.equals(kind) || RunManager.UPDATE_ERROR.equals(kind)) toast("Hermes finished in " + run.sessionTitle); return; }
        switch (kind) {
            case RunManager.UPDATE_APPROVAL:
                getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                renderLive(run);
                break;
            case RunManager.UPDATE_FINISHED: case RunManager.UPDATE_ERROR:
                finishRun(run);
                break;
            default:
                scheduleLive(run);
        }
        updateRunStrip(run);
        updateComposerState(composer.getText().toString());
    }

    private void attachLiveRun() {
        RunManager.LiveRun run = runs.run(apiProfile, sessionId);
        if (run == null) { liveBox.removeAllViews(); updateRunStrip(null); return; }
        if (run.active()) { renderLive(run); updateRunStrip(run); }
        else if (!run.actionsHandled || (run.voice && !run.spoken)) finishRun(run);
        updateComposerState(composer.getText().toString());
    }

    /** Coalesce stream deltas: re-render at most every 90 ms. */
    private void scheduleLive(RunManager.LiveRun run) {
        if (liveDirty) return;
        liveDirty = true;
        ui.postDelayed(() -> { liveDirty = false; if (run.active() && run.sessionId.equals(sessionId)) renderLive(run); }, 90);
    }

    private void renderLive(RunManager.LiveRun run) {
        if (animatedRun != run) { animatedRun = run; animatedUser = false; animatedReply = false; animatedTyping = false; }
        boolean newUser = false, newTyping = false;
        boolean atBottom = isNearBottom();
        liveBox.removeAllViews();
        if (run.userText != null && run.userText.startsWith(DeviceActionRunner.RESULTS_PREFIX)) {
            liveBox.addView(resultsCard(run.userText), toolParams());
        } else if (run.userText != null && !run.userText.isEmpty() && !historyEndsWith(run.userText)) {
            HermesApi.Message u = new HermesApi.Message(0, "user", run.userText, null, run.startedAt / 1000.0);
            View user = addBubble(u, liveBox);
            if (user != null && !animatedUser) { newUser = true; animatedUser = true; }
        }
        String reasoning, text; List<HermesApi.ToolCall> tools; List<String> commentary;
        synchronized (run) {
            reasoning = run.reasoning.toString(); text = run.text.toString();
            tools = new ArrayList<>(run.tools); commentary = new ArrayList<>(run.commentary);
        }
        if (!reasoning.trim().isEmpty() && store.showReasoning() && features().reasoning) liveBox.addView(reasoningBlock(reasoning, text.isEmpty()), toolParams());
        for (String c : commentary) {
            TextView t = Ui.text(this, c.trim(), 13, Ui.SUB, false); t.setPadding(dp(14), dp(4), dp(14), dp(4));
            liveBox.addView(t, match(-2));
        }
        for (HermesApi.ToolCall t : tools) liveBox.addView(toolCard(t), toolParams());
        if (features().approvals && run.approval != null) liveBox.addView(approvalCard(run), toolParams());
        String shown = DeviceActions.stripForDisplay(text);
        LinearLayout wrap = new LinearLayout(this);
        LinearLayout bubble = new LinearLayout(this); bubble.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = styleMessage(wrap, bubble, false, false);
        if (shown.trim().isEmpty()) {
            String status = run.approval != null ? "Waiting for your approval…" : !run.lastToolLine.isEmpty() ? "Working · " + run.lastToolLine : run.runId == null ? "Connecting…" : "Thinking…";
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            TypingDots dots = new TypingDots(this);
            row.addView(dots);
            if (!animatedTyping) { newTyping = true; animatedTyping = true; }
            if (run.approval != null || !run.lastToolLine.isEmpty() || run.runId == null) {
                TextView t = Ui.text(this, status, 13, Ui.SUB, false); t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
                t.setPadding(dp(6), 0, 0, 0);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            }
            bubble.addView(row);
        } else {
            bubble.addView(MarkdownView.render(this, shown + " ▍", Ui.TEXT, 15, null, fetcher()));
        }
        wrap.addView(bubble, bp);
        liveBox.addView(wrap, match(-2));
        boolean newReply = !shown.trim().isEmpty() && !animatedReply;
        if (newReply) animatedReply = true;
        if (newUser || newReply) Ui.riseIn(liveBox);
        else if (newTyping) Ui.fadeIn(liveBox);
        if (atBottom) scrollBottom();
    }

    private boolean historyEndsWith(String userText) {
        for (int i = history.size() - 1; i >= Math.max(0, history.size() - 3); i--) {
            HermesApi.Message m = history.get(i);
            if ("user".equals(m.role)) return m.content.trim().endsWith(userText.trim());
        }
        return false;
    }

    private View approvalCard(RunManager.LiveRun run) {
        HermesApi.Approval a = run.approval;
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(10)); card.setBackground(Ui.stroke(this, 0x22e7b24c, Ui.AMBER, 14));
        card.addView(Ui.text(this, "⚠  Hermes needs your approval", 14, Ui.AMBER, true));
        if (!a.description.isEmpty()) { TextView d = Ui.text(this, a.description, 13, Ui.TEXT, false); d.setPadding(0, dp(6), 0, 0); card.addView(d); }
        if (!a.command.isEmpty()) {
            TextView cmd = Ui.text(this, a.command, 12.5f, Ui.CODE_TEXT, false); cmd.setTypeface(Typeface.MONOSPACE);
            cmd.setPadding(dp(10), dp(8), dp(10), dp(8)); cmd.setBackground(Ui.round(this, Ui.CODE_BG, 8)); cmd.setTextIsSelectable(true);
            LinearLayout.LayoutParams p = match(-2); p.topMargin = dp(8); card.addView(cmd, p);
        }
        LinearLayout buttons = new LinearLayout(this); buttons.setGravity(Gravity.END); buttons.setPadding(0, dp(8), 0, 0);
        for (String choice : a.choices) {
            boolean deny = "deny".equals(choice);
            TextView b = Ui.text(this, HermesApi.Approval.label(choice).toUpperCase(Locale.ROOT), 12, deny ? Ui.RED : "once".equals(choice) ? Ui.GREEN : Ui.BLUE, true);
            b.setGravity(Gravity.CENTER); b.setLetterSpacing(.04f); b.setPadding(dp(10), dp(10), dp(10), dp(10));
            b.setBackground(Ui.ripple(this, Color.TRANSPARENT, 10));
            b.setOnClickListener(v -> {
                if ("always".equals(choice)) Sheets.confirm(this, "Always allow?", "Hermes will run commands matching this pattern without asking again.", "Always allow", true, () -> answer(run, choice));
                else answer(run, choice);
            });
            buttons.addView(b, new LinearLayout.LayoutParams(-2, dp(44)));
        }
        HorizontalScrollView hs = new HorizontalScrollView(this); hs.setHorizontalScrollBarEnabled(false); hs.addView(buttons);
        card.addView(hs, match(-2));
        return card;
    }

    private void answer(RunManager.LiveRun run, String choice) {
        runs.approve(run, choice, r -> { toast(r.ok ? HermesApi.Approval.label(choice) : r.text); if (run.active()) renderLive(run); });
    }

    private void updateRunStrip(RunManager.LiveRun run) {
        boolean working = run != null && run.active();
        subView.setText(working ? (run.approval != null ? "waiting for approval" : "working…") : modelLine());
        subView.setTextColor(working ? Ui.AMBER : Ui.BLUE);
        if (!working) { runStrip.setVisibility(View.GONE); return; }
        Ui.showFade(runStrip);
        if (run.approval != null) { runStrip.setText("⚠  Waiting for your approval"); runStrip.setTextColor(Ui.AMBER); return; }
        runStrip.setText("●  " + (run.lastToolLine.isEmpty() ? "Hermes is working" : run.lastToolLine) + " · tap to stop");
        runStrip.setTextColor(Ui.AMBER);
    }

    private void finishRun(RunManager.LiveRun run) {
        liveBox.removeAllViews();
        updateRunStrip(null);
        if (run.error != null && !"Cancelled".equals(run.error)) {
            boolean missing = HermesApi.isSessionNotFound(run.error);
            if (missing) forgetMissingSession(run.sessionId);
            TextView err = systemBubble(missing ? "This conversation no longer exists on the server · tap to send in a new conversation"
                    : "Failed: " + run.error + " · tap to retry", Ui.RED);
            final String retry = run.userText;
            err.setOnClickListener(v -> {
                runs.forget(run.profileId, run.sessionId);
                if (missing) { createSession("New conversation", retry); return; }
                ViewGroup p = (ViewGroup) err.getParent(); if (p != null) p.removeView(err);
                if (retry != null) sendText(retry, false, false, run.payload, run.systemMessage);
            });
            return;
        }
        HermesApi.RunOutcome o = run.outcome;
        if (o != null && !o.completed()) {
            String why = "cancelled".equals(o.status) ? "Stopped" : "The run ended early" + (o.turnExitReason.isEmpty() ? "" : " (" + o.turnExitReason.replace('_', ' ') + ")");
            systemBubble(why, "cancelled".equals(o.status) ? Ui.SUB : Ui.AMBER);
        }
        if (!run.actionsHandled) {
            if (PhoneAgent.isRunning(run.profileId, run.sessionId)) {
                loadMessages(false);
            } else {
                run.actionsHandled = true;
                if (PhoneAgent.shouldStart(run)) { PhoneAgent.start(this, run); loadMessages(false); }
                else if (!run.pendingActions.isEmpty()) runPendingActions(run, 0, new ArrayList<>());
                else loadMessages(false);
            }
        } else loadMessages(false);
        if (run.voice && !run.spoken && store.speakReplies()) { run.spoken = true; speak(Markdown.speakable(run.finalText()), store.conversationMode()); }
        runs.forget(apiProfile, sessionId);
    }

    // ── sending ─────────────────────────────────────────────────────────────────────────────────

    private void sendComposer() {
        String text = composer.getText().toString().trim();
        if (text.isEmpty() && !hasAttachments()) return;
        composer.setText(""); store.draft(sessionId, "");
        commandPanel.setVisibility(View.GONE);
        CompanionCommand c = CompanionCommand.parse(text);
        if (c != null && !hasAttachments()) { executeCommand(c); return; }
        sendText(text, false);
    }

    /** Automatic follow-ups in the current agent chain; reset whenever the user sends something. */
    private int agentRound;

    private void runPendingActions(RunManager.LiveRun run, int index, List<DeviceActionRunner.Outcome> results) {
        if (index == run.pendingActions.size()) {
            loadMessages(false);
            String followUp = DeviceActionRunner.resultsMessage(results);
            if (followUp != null) {
                if (agentRound < store.agentRounds()) {
                    agentRound++;
                    ui.postDelayed(() -> sendText(followUp, run.voice, true), 400);
                } else {
                    systemBubble("Hermes wanted more phone data — paused after " + agentRound + " steps. Reply to let it continue.", Ui.AMBER);
                }
            }
            return;
        }
        DeviceActions.Action action = run.pendingActions.get(index);
        String key = replyKey(run.sessionId, run.finalText());
        if (DeviceActions.isScreenStep(action.type) && DeviceActions.needsConfirmation(action, store) && !store.agentPaused()) {
            if (!HermesAccessibilityService.enabled()) {
                results.addAll(DeviceActionRunner.runAll(this, java.util.Collections.singletonList(action), run.sessionId, key));
                runPendingActions(run, index + 1, results);
                return;
            }
            int end = index + 1;
            while (end < run.pendingActions.size() && DeviceActions.isScreenStep(run.pendingActions.get(end).type)) end++;
            final int next = end;
            List<DeviceActions.Action> steps = run.pendingActions.subList(index, end);
            String app = DeviceActionRunner.screenStepApp(results);
            if ("Unknown app".equals(app)) {
                results.addAll(DeviceActionRunner.runAll(this, steps, run.sessionId, key));
                runPendingActions(run, next, results);
                return;
            }
            StringBuilder detail = new StringBuilder("App: ").append(app);
            for (DeviceActions.Action step : steps) detail.append("\n").append(step.describe());
            Runnable refusedSteps = () -> {
                results.addAll(DeviceActionRunner.runAll(this, steps, run.sessionId, key));
                runPendingActions(run, next, results);
            };
            Confirm.strong(this, "Screen steps in " + app, detail.toString(), () -> {
                results.addAll(DeviceActionRunner.runAll(this, steps, run.sessionId, key, true, app));
                runPendingActions(run, next, results);
            }, refusedSteps);
            return;
        }
        if (DeviceActions.isQuery(action.type)) {
            network.submit(() -> {
                List<DeviceActionRunner.Outcome> done = DeviceActionRunner.runAll(this,
                        java.util.Collections.singletonList(action), run.sessionId, key);
                runOnUiThread(() -> {
                    if (!run.sessionId.equals(sessionId) || isFinishing() || isDestroyed()) return;
                    results.addAll(done);
                    runPendingActions(run, index + 1, results);
                });
            });
            return;
        }
        Runnable refused = () -> {
            results.addAll(DeviceActionRunner.runAll(this, java.util.Collections.singletonList(action), run.sessionId, key));
            runPendingActions(run, index + 1, results);
        };
        if (!DeviceActions.needsConfirmation(action, store) || store.agentPaused()) {
            refused.run();
        } else {
            Confirm.strong(this, action.describe(), () -> {
                results.addAll(DeviceActionRunner.runAll(this, java.util.Collections.singletonList(action), run.sessionId, key, true));
                runPendingActions(run, index + 1, results);
            }, refused);
        }
    }

    private void sendText(String text, boolean voice) { sendText(text, voice, false); }

    private void sendText(String text, boolean voice, boolean automatic) {
        sendText(text, voice, automatic, null, null);
    }

    private void sendText(String text, boolean voice, boolean automatic, Object retryPayload, String retrySystemMessage) {
        // First message in a placeholder-titled chat names it; only when the whole history is loaded.
        boolean first = !hasMore && AutoTitle.isPlaceholder(title);
        if (first) for (HermesApi.Message m : history) if ("user".equals(m.role)) { first = false; break; }
        // Hermes titles the chat itself (instant title, then an AI one); renaming here would mark it as a
        // user-chosen title and switch that off. Just pick the new title up once the reply lands.
        if (first) { final String sid = sessionId; ui.postDelayed(() -> { if (sid.equals(sessionId)) refreshSessionMeta(); }, 3000); ui.postDelayed(() -> { if (sid.equals(sessionId)) refreshSessionMeta(); }, 15000); }
        sendText(text, voice, automatic, null, retryPayload, retrySystemMessage);
    }

    private void sendText(String text, boolean voice, boolean automatic, String newTitle, Object retryPayload, String retrySystemMessage) {
        if (!features().images && !pendingImages.isEmpty()) { toast("This server does not support images; remove the image before sending"); return; }
        if (!automatic) agentRound = 0;
        RunManager.LiveRun live = runs.active(apiProfile, sessionId);
        if (live != null) {
            if (!features().steer) { toast("Wait for the current run to finish"); return; }
            runs.steer(live, text, r -> toast(r.ok ? "Hermes will take that into account" : r.text));
            return;
        }
        lastInputVoice = voice;
        String payloadText = text;
        if (replyTarget != null) {
            String q = replyTarget.content.replace("\n", "\n> ");
            if (q.length() > 600) q = q.substring(0, 600) + "…";
            payloadText = "[Replying to " + ("user".equals(replyTarget.role) ? "my earlier message" : "your earlier message") + "]\n> " + q + "\n\n" + text;
            clearReply();
        }
        for (String[] f : pendingFiles) payloadText += "\n\n[Attached file: " + f[0] + "]\n```" + f[2] + "\n" + f[1] + "\n```";
        if (payloadText.trim().isEmpty() && !pendingImages.isEmpty()) payloadText = "What's in this image?";
        Object payload = retryPayload == null ? payload(payloadText, pendingImages) : retryPayload;
        String shown = text.isEmpty() ? (pendingImages.isEmpty() ? "" : "📷 " + pendingImages.size() + " image" + (pendingImages.size() == 1 ? "" : "s")) : text;
        if (!pendingFiles.isEmpty()) shown += (shown.isEmpty() ? "" : "\n") + "📎 " + pendingFiles.size() + " file" + (pendingFiles.size() == 1 ? "" : "s");
        lastDraft = text;
        if (retryPayload == null) clearAttachments();
        RunManager.LiveRun run = runs.start(api, apiProfile, sessionId, title, payload, retryPayload == null ? DeviceContext.systemMessage(this, store, voice) : retrySystemMessage, shown, false);
        if (run == null) { toast("Hermes is already working here"); return; }
        if (newTitle != null) {
            final String sid = sessionId;
            network.submit(() -> {
                HermesApi.Result result = api.renameSession(sid, newTitle);
                if (result.ok) runOnUiThread(() -> {
                    if (sid.equals(sessionId)) { title = newTitle; titleView.setText(newTitle); }
                });
            });
        }
        run.voice = voice;
        if (history.isEmpty()) messages.removeAllViews();
        renderLive(run);
        updateRunStrip(run);
        updateComposerState("");
        scrollBottom();
    }

    static Object payload(String text, List<String> images) {
        if (images == null || images.isEmpty()) return text;
        try {
            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("type", "text").put("text", text));
            for (String img : images) parts.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", img)));
            return parts;
        } catch (Exception e) { return text; }
    }

    private void confirmStop() {
        RunManager.LiveRun run = runs.active(apiProfile, sessionId);
        if (run == null) return;
        Sheets.confirm(this, "Stop Hermes?", "The current run will be interrupted. Anything already done stays done.", "Stop", true, this::stopRun);
    }

    private void stopRun() {
        RunManager.LiveRun run = runs.active(apiProfile, sessionId);
        if (run == null) { toast("Nothing is running"); return; }
        runStrip.setText("Stopping…");
        runs.stop(run);
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || store.notificationPermissionAsked()) return;
        store.markNotificationPermissionAsked();
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY_REQ);
    }

    private void executeCommand(CompanionCommand c) {
        if (!features().allowsCommand(c.name)) return;
        switch (c.name) {
            case "new": case "clear": createSession(c.args.isEmpty() ? "New conversation" : c.args); break;
            case "sessions": showSessionsDrawer(); break;
            case "stop": stopRun(); break;
            case "steer": if (c.args.isEmpty()) toast("Use /steer message"); else sendText(c.args, false); break;
            case "model": showModelPicker(); break;
            case "fork": forkSession(c.args); break;
            case "rename": if (c.args.isEmpty()) prompt("Rename conversation", title, this::rename); else rename(c.args); break;
            case "pin": togglePin(); break;
            case "archive": archiveCurrent(); break;
            case "delete": deleteSession(); break;
            case "skills": startActivity(new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_SKILLS, true)); break;
            case "tools": startActivity(new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_SKILLS, false)); break;
            case "jobs": startActivity(new Intent(this, JobsActivity.class)); break;
            case "status": startActivity(new Intent(this, StatusActivity.class)); break;
            case "export": shareTranscript(); break;
            case "server": sendText("Audit the homelab critical services now. Failures first, then warnings and direct actions.", false); break;
            case "home": sendText("Check Home Assistant now. Show important state and anything requiring attention.", false); break;
            case "next": sendText("Give me the three highest-value next actions from our current context and offer to execute the first.", false); break;
            case "health": network.submit(() -> { HermesApi.Result r = api.health(); runOnUiThread(() -> systemBubble(r.text, r.ok ? Ui.GREEN : Ui.RED)); }); break;
            case "voice": startVoice(); break;
            case "settings": startActivity(new Intent(this, SettingsActivity.class)); break;
            case "profile": Profiles.show(this); break;
            case "assistant": openAssistantSettings(); break;
            default:
                // Unknown to the companion: let Hermes interpret it (skills and gateway commands).
                sendText("/" + c.name + (c.args.isEmpty() ? "" : " " + c.args), false);
        }
    }

    // ── sessions ────────────────────────────────────────────────────────────────────────────────

    private Dialog drawerDialog; private ConversationList drawerConversations;
    private View drawerLogo; private TextView drawerProfileName; private LinearLayout profileDots;
    private float logoDownX; private boolean logoSwiping;

    private void showSessionsDrawer() {
        drawerDialog = new Dialog(this); drawerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE); drawerDialog.setCanceledOnTouchOutside(true);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Ui.BAR);
        LinearLayout hero = new LinearLayout(this); hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(18), dp(22), dp(16), dp(14)); hero.setBackground(Ui.gradient(this, Ui.pick(0xff262c34, Ui.RAISED), Ui.pick(0xff1a1e24, Ui.SURFACE), 0));
        LinearLayout identityRow = new LinearLayout(this); identityRow.setGravity(Gravity.CENTER_VERTICAL);
        String profile = store.profileName();
        drawerLogo = Ui.hermesLogo(this, 52);
        drawerLogo.setBackground(SwitchOverlay.ring(SwitchOverlay.accent(store.profileId()), dp(2)));
        drawerLogo.setContentDescription("Switch profile, current " + profile);
        drawerLogo.setOnClickListener(v -> switchProfileRelative(1));
        drawerLogo.setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); if (drawerDialog != null) drawerDialog.dismiss(); Profiles.show(this); return true; });
        drawerLogo.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { logoDownX = e.getX(); logoSwiping = false; return false; }
            if (e.getAction() == MotionEvent.ACTION_MOVE && Math.abs(e.getX() - logoDownX) > dp(20)) logoSwiping = true;
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                float dx = e.getX() - logoDownX;
                if (logoSwiping && Math.abs(dx) > dp(42)) { switchProfileRelative(dx < 0 ? 1 : -1); return true; }
            }
            return false;
        });
        identityRow.addView(drawerLogo, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout identity = new LinearLayout(this); identity.setOrientation(LinearLayout.VERTICAL); identity.setPadding(dp(14), 0, 0, 0);
        drawerProfileName = Ui.text(this, profile, 20, Ui.TEXT, true); identity.addView(drawerProfileName);
        identity.addView(Ui.text(this, Profiles.where(store.endpoint()), 12, Ui.SUB, false));
        profileDots = new LinearLayout(this); profileDots.setGravity(Gravity.CENTER_VERTICAL); profileDots.setPadding(0, dp(6), 0, 0);
        identity.addView(profileDots, match(-2));
        identityRow.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
        // Telegram-style account switcher: the header is the way to other profiles and servers.
        TextView switchHint = Ui.text(this, "SWITCH", 11, Ui.BLUE, true); switchHint.setLetterSpacing(.08f);
        identityRow.addView(switchHint, new LinearLayout.LayoutParams(-2, -2));
        hero.setContentDescription("Profile " + profile + ", tap to switch");
        hero.setOnClickListener(v -> { if (drawerDialog != null) drawerDialog.dismiss(); Profiles.show(this); });
        hero.addView(identityRow, match(-2));
        renderProfileDots();
        root.addView(hero, match(-2));
        LinearLayout shortcuts = new LinearLayout(this); shortcuts.setOrientation(LinearLayout.VERTICAL); shortcuts.setPadding(dp(10), dp(8), dp(10), dp(4));
        Ui.appearing(shortcuts);
        List<View> tiles = new ArrayList<>();
        tiles.add(drawerTile(R.drawable.ic_new, Ui.BLUE, "New", () -> createSession("New conversation")));
        if (features().jobs) tiles.add(drawerTile(R.drawable.ic_clock, 0xff916239, "Agents", () -> startActivity(new Intent(this, JobsActivity.class))));
        if (features().skills) tiles.add(drawerTile(R.drawable.ic_skills, 0xff7658b6, "Skills", () -> startActivity(new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_SKILLS, true))));
        tiles.add(drawerTile(R.drawable.ic_pulse, 0xff318f88, "System", () -> startActivity(new Intent(this, StatusActivity.class))));
        tiles.add(drawerTile(R.drawable.ic_home, 0xff318f88, "Home", () -> startActivity(new Intent(this, HomeActivity.class))));
        if (store.essentialsReady()) tiles.add(drawerTile(R.drawable.ic_compose, 0xff4d675f, "Capture", this::openCaptureLane));
        tiles.add(drawerTile(R.drawable.ic_settings, 0xff5d56a0, "Settings", () -> startActivity(new Intent(this, SettingsActivity.class))));
        for (int i = 0; i < tiles.size(); i += 5) {
            LinearLayout row = new LinearLayout(this);
            for (int j = 0; j < 5; j++) row.addView(i + j < tiles.size() ? tiles.get(i + j) : new View(this), new LinearLayout.LayoutParams(0, dp(66), 1));
            shortcuts.addView(row, match(-2));
        }
        root.addView(shortcuts, match(-2));
        drawerConversations = new ConversationList(this, api, apiProfile, network, conversationHost());
        drawerConversations.addTo(root);
        drawerDialog.setContentView(root); drawerDialog.show();
        ConversationList shown = drawerConversations;
        drawerDialog.setOnDismissListener(d -> shown.close());
        Window w = drawerDialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); w.setGravity(Gravity.START);
            WindowManager.LayoutParams a = w.getAttributes(); a.width = (int) (getResources().getDisplayMetrics().widthPixels * .9f); a.height = -1; a.dimAmount = .6f;
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); w.setAttributes(a);
        }
        drawerConversations.load();
    }

    /** Tap/swipe on the drawer logo: step to the next (delta 1) or previous (delta -1) saved profile. */
    private void switchProfileRelative(int delta) {
        if (busy()) { toast("Stop the active run before switching profile"); return; }
        List<SettingsStore.Profile> profiles = store.profiles();
        if (profiles.size() < 2) { toast("Add another profile in Settings › Profile"); return; }
        int current = 0;
        for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).id.equals(store.profileId())) current = i;
        int next = Profiles.nextIndex(current, delta, profiles.size());
        Profiles.switchTo(this, profiles.get(next).id, drawerLogo, delta);
        if (drawerDialog != null) drawerDialog.dismiss(); // the overlay lives in the activity window, under the drawer dialog
    }

    /** One dot per saved profile, the active one wider; hidden with fewer than two profiles. */
    private void renderProfileDots() {
        if (profileDots == null) return;
        profileDots.removeAllViews();
        List<SettingsStore.Profile> profiles = store.profiles();
        if (profiles.size() < 2) { profileDots.setVisibility(View.GONE); return; }
        profileDots.setVisibility(View.VISIBLE);
        String current = store.profileId();
        for (SettingsStore.Profile p : profiles) {
            View dot = new View(this);
            boolean active = p.id.equals(current);
            int accent = SwitchOverlay.accent(p.id);
            dot.setBackground(Ui.circle(active ? accent : (accent & 0xffffff) | 0x66000000));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(active ? 16 : 6), dp(6));
            lp.setMargins(0, 0, dp(6), 0);
            profileDots.addView(dot, lp);
        }
    }

    private View drawerTile(int icon, int color, String label, Runnable action) {
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.ripple(this, Color.TRANSPARENT, 12));
        ImageView image = new ImageView(this); image.setImageResource(icon); image.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        image.setPadding(dp(8), dp(8), dp(8), dp(8)); image.setBackground(Ui.gradient(this, Ui.lighten(color, 24), color, 11));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        t.addView(image, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView l = Ui.text(this, label, 11, Ui.SUB, false); l.setPadding(0, dp(4), 0, 0);
        l.setGravity(Gravity.CENTER); l.setSingleLine(true); l.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(l, new LinearLayout.LayoutParams(-1, -2));
        t.setOnClickListener(v -> { if (drawerDialog != null) drawerDialog.dismiss(); action.run(); });
        t.setContentDescription(label);
        return t;
    }


    private ConversationList.Host conversationHost() {
        return new ConversationList.Host() {
            public String currentSessionId() { return sessionId; }
            public void open(HermesApi.SessionInfo si) { if (drawerDialog != null) drawerDialog.dismiss(); switchSession(si); }
            public void openMessage(String id, String t) { if (drawerDialog != null) drawerDialog.dismiss(); saveDraft(); openSession(id, t, ""); }
            public void renamed(String id, String t) { if (id.equals(sessionId)) { title = t; titleView.setText(t); } }
            public void removed(String id) { if (id.equals(sessionId)) goHome(); }
        };
    }

    static String scheduledPreview(String preview) {
        String cleaned = preview.trim();
        if (cleaned.startsWith("[IMPORTANT:")) {
            int end = cleaned.indexOf(']');
            cleaned = end >= 0 ? cleaned.substring(end + 1).trim() : ""; // previews are truncated, often mid-preamble
        }
        return cleaned.isEmpty() ? "Scheduled run" : cleaned;
    }

    private void switchSession(HermesApi.SessionInfo s) { saveDraft(); pinned = s.pinned; openSession(s.id, s.displayTitle(), s.model); }

    private void openSession(String id, String newTitle, String newModel) {
        runs.setVisibleSession(apiProfile, id);
        sessionId = id; title = newTitle; model = n(newModel, "");
        store.sessionId(id);
        titleView.setText(title); subView.setText(modelLine());
        history.clear(); liveBox.removeAllViews(); clearReply(); clearAttachments();
        composer.setText(store.draft(id)); composer.setSelection(composer.length());
        api = client();
        loadMessages(true);
        attachLiveRun();
        refreshSessionMeta();
    }

    /** Pull pinned state and unread flag; opening a conversation marks it read. */
    private void refreshSessionMeta() {
        final String sid = sessionId;
        final String titleAtRequest = title;
        network.submit(() -> {
            try {
                HermesApi.SessionInfo s = api.getSession(sid);
                if (s.unread) api.markUnread(sid, false);
                runOnUiThread(() -> {
                    if (!sid.equals(sessionId)) return;
                    pinned = s.pinned;
                    if (!s.model.isEmpty() && !s.model.equals(model)) { model = s.model; subView.setText(modelLine()); }
                    if (!s.displayTitle().equals(title) && !s.title.isEmpty() && title.equals(titleAtRequest)) {
                        title = s.displayTitle(); titleView.setText(title);
                    }
                });
            } catch (Exception ignored) {}
        });
    }

    private void createSession(String name) {
        createSession(name, null);
    }
    private void createSession(String name, String text) {
        network.submit(() -> {
            try { HermesApi.SessionInfo s = api.createSession(name); runOnUiThread(() -> { switchSession(s); if (text != null) sendText(text, false); }); }
            catch (Exception e) { runOnUiThread(() -> toast(HermesApi.friendly(e))); }
        });
    }
    private void forgetMissingSession(String id) {
        if (id.equals(store.sessionId())) store.sessionId("");
        if (id.equals(store.assistantSessionId())) store.assistantSessionId("");
    }
    private void forkSession(String name) {
        network.submit(() -> {
            try { HermesApi.SessionInfo s = api.forkSession(sessionId, name.isEmpty() ? title + " fork" : name); runOnUiThread(() -> { toast("Forked"); switchSession(s); }); }
            catch (Exception e) { runOnUiThread(() -> toast(HermesApi.friendly(e))); }
        });
    }
    private void rename(String name) {
        network.submit(() -> { HermesApi.Result r = api.renameSession(sessionId, name); runOnUiThread(() -> { if (r.ok) { title = name; titleView.setText(name); } toast(r.text); }); });
    }
    private void togglePin() {
        boolean target = !pinned;
        network.submit(() -> { HermesApi.Result r = api.pinSession(sessionId, target); runOnUiThread(() -> { if (r.ok) pinned = target; toast(r.text); }); });
    }
    private void archiveCurrent() {
        Sheets.confirm(this, "Archive conversation?", "It leaves the list but its transcript stays on the server.", "Archive", false, () -> network.submit(() -> {
            HermesApi.Result r = api.archiveSession(sessionId, true);
            runOnUiThread(() -> { toast(r.text); if (r.ok) goHome(); });
        }));
    }
    private void deleteSession() {
        Sheets.confirm(this, "Delete conversation?", "This permanently removes the server-side session and transcript.", "Delete", true, () -> network.submit(() -> {
            HermesApi.Result r = api.deleteSession(sessionId);
            runOnUiThread(() -> { toast(r.text); if (r.ok) goHome(); });
        }));
    }
    private void goHome() {
        store.sessionId("");
        if (Ui.layout.home != Layout.Home.CHAT) { startActivity(Nav.home(this)); finish(); return; }
        startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_CHAT, true));
        finish();
    }

    private void prompt(String t, String value, java.util.function.Consumer<String> done) {
        if (t.startsWith("Fork")) Sheets.input(this, t, "Makes a copy to take in a new direction; this conversation stays as it is.", value, "Name for the copy", done, "Fork");
        else Sheets.input(this, t, "Changes apply to the server-side conversation.", value, "Enter a title", done);
    }

    // ── message actions ─────────────────────────────────────────────────────────────────────────

    private void showMessageActions(HermesApi.Message m) {
        boolean mine = "user".equals(m.role);
        String plain = mine ? m.content : Markdown.plain(m.content);
        Sheets.actions(this, mine ? "Your message" : "Hermes", "Choose an action",
                Sheets.Item.of(R.drawable.ic_reply, Ui.BLUE, "Reply", "Quote this message", () -> beginReply(m)),
                Sheets.Item.of(R.drawable.ic_copy, 0xff4d675f, "Copy", "Copy the whole message", () -> copy(mine ? m.content : DeviceActions.parse(m.content).cleanText)),
                Sheets.Item.of(R.drawable.ic_edit, 0xff916239, "Select text", "Pick out part of it", () -> selectText(plain)),
                Sheets.Item.of(R.drawable.ic_send, 0xff3f82d0, mine ? "Edit & resend" : "Use as draft", "Load it into the composer", () -> loadIntoComposer(mine ? m.content : plain)),
                Sheets.Item.of(R.drawable.ic_speaker, 0xff7658b6, "Read aloud", "Speak this message", () -> speak(mine ? m.content : Markdown.speakable(m.content), false)),
                Sheets.Item.of(R.drawable.ic_share, 0xff318f88, "Share", "Send to another app", () -> shareText(plain)));
    }

    /** A plain selectable copy of the message: reliable selection without fighting long-press handlers. */
    private void selectText(String text) {
        Dialog d = new Dialog(this); d.requestWindowFeature(Window.FEATURE_NO_TITLE); d.setCanceledOnTouchOutside(true);
        ScrollView sv = new ScrollView(this);
        TextView t = Ui.text(this, text, 15, Ui.TEXT, false);
        t.setTextIsSelectable(true); t.setPadding(dp(18), dp(18), dp(18), dp(18)); t.setLineSpacing(0, 1.15f);
        sv.addView(t); sv.setBackground(Ui.round(this, Ui.BAR, 18));
        d.setContentView(sv);
        if (d.getWindow() != null) { d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); d.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * .94f), -2); }
        d.show();
    }

    private void loadIntoComposer(String text) {
        composer.setText(text); composer.setSelection(composer.getText().length()); composer.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(composer, InputMethodManager.SHOW_IMPLICIT);
    }
    private void shareText(String text) { try { startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share")); } catch (Throwable t) { toast("Nothing to share to"); } }
    private void beginReply(HermesApi.Message m) {
        replyTarget = m;
        String value = Markdown.plain(m.content);
        replyText.setText(value.length() > 120 ? value.substring(0, 120) + "…" : value);
        replyBar.setVisibility(View.VISIBLE);
        composer.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(composer, InputMethodManager.SHOW_IMPLICIT);
    }
    private void clearReply() { replyTarget = null; if (replyBar != null) replyBar.setVisibility(View.GONE); }

    // ── attachments ─────────────────────────────────────────────────────────────────────────────

    /** The composer's single "+" menu: attach and act in one tap, quick prompts below. */
    private void showPlusSheet() {
        Sheets.Item[] tiles = visibleItems(
                Sheets.Item.of(R.drawable.ic_camera, Ui.BLUE, "Camera", null, this::takePhoto),
                Sheets.Item.of(R.drawable.ic_image, 0xff318f88, "Photos", null, this::pickPhoto),
                Sheets.Item.of(R.drawable.ic_attach, 0xff916239, "File", null, this::pickFile),
                Sheets.Item.of(R.drawable.ic_file, 0xff318f88, "Document", null, this::pickDocument),
                Sheets.Item.of(R.drawable.ic_search, 0xff3f82d0, "Recall", null, () -> Sheets.input(this, "Recall", "Search memory and past conversations", "", "A person, decision, or topic", q -> sendText("Search your memory and our past conversations (session search) and tell me: " + q + ". Cite which conversation it came from.", false), "Search")),
                Sheets.Item.of(R.drawable.ic_copy, 0xff5d56a0, "Clipboard", null, this::pasteClipboard),
                Sheets.Item.of(R.drawable.ic_mic, 0xff7658b6, "Dictate", null, () -> startVoice(VoiceSheet.Mode.DICTATE)),
                Sheets.Item.of(R.drawable.ic_receipt, 0xff916239, "Receipt", null, () -> { receiptPhoto = true; takePhoto(); }),
                Sheets.Item.of(R.drawable.ic_cart, 0xff318f88, "Shopping", null, () -> Sheets.input(this, "Add to shopping list", "What should Hermes add?", "", "Milk, bread…", items -> sendText("Add to my Home Assistant shopping list: " + items + ". Reply with the updated list.", false), "Add")),
                Sheets.Item.of(R.drawable.ic_skills, 0xffb0793f, "Skills", null, () -> startActivity(new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_SKILLS, true))),
                Sheets.Item.of(R.drawable.ic_clock, 0xff916239, "Schedule", null, () -> startActivity(new Intent(this, JobsActivity.class).putExtra(JobsActivity.EXTRA_PROMPT, composer.getText().toString()))));
        Sheets.grid(this, "Add to message", tiles, visibleItems(
                Sheets.Item.of(R.drawable.ic_next, 0xff3f82d0, "Next actions", "Prioritise the current context", () -> sendText("Give me the three highest-value next actions from our current context and offer to execute the first.", false)),
                Sheets.Item.of(R.drawable.ic_server, 0xff4d675f, "Audit server", "Check critical homelab services", () -> sendText("Audit the homelab critical services now. Failures first.", false)),
                Sheets.Item.of(R.drawable.ic_home, 0xff318f88, "Home Assistant", "Anything requiring attention", () -> sendText("Check Home Assistant now and show anything requiring attention.", false))));
    }

    private void showAttachSheet() {
        Sheets.actions(this, "Attach", "Photos go to Hermes as images; text files are sent inline", visibleItems(
                Sheets.Item.of(R.drawable.ic_attach, Ui.BLUE, "Take photo", "Use the camera", this::takePhoto),
                Sheets.Item.of(R.drawable.ic_attach, 0xff4d675f, "Choose photos", "Up to " + MAX_IMAGES + " from the gallery", this::pickPhoto),
                Sheets.Item.of(R.drawable.ic_share, 0xff916239, "Choose file", "Text, code, logs, CSV, JSON…", this::pickFile),
                Sheets.Item.of(R.drawable.ic_copy, 0xff7658b6, "Paste clipboard", "Attach what you copied", this::pasteClipboard)));
    }

    private boolean receiptPhoto;
    private void takePhoto() {
        try {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "hermes-" + System.currentTimeMillis() + ".jpg");
            v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            pendingCameraUri = getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            startActivityForResult(new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, pendingCameraUri), CAMERA_REQ);
        } catch (Throwable t) { receiptPhoto = false; toast("No camera app available"); }
    }
    private void pickPhoto() {
        try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), GALLERY_REQ); }
        catch (Throwable t) { toast("No gallery available"); }
    }
    private void pickFile() {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), FILE_REQ); }
        catch (Throwable t) { toast("No file picker available"); }
    }
    private void pickDocument() {
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), DOCUMENT_REQ); }
        catch (Throwable t) { toast("No file picker available"); }
    }
    private void pasteClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) { toast("The clipboard is empty"); return; }
        ClipData.Item item = clip.getItemAt(0);
        if (item.getUri() != null) { stageUri(item.getUri()); return; }
        CharSequence text = item.coerceToText(this);
        if (text == null || text.length() == 0) { toast("The clipboard is empty"); return; }
        pendingFiles.add(new String[]{"clipboard", text.toString(), ""});
        refreshAttachBar();
    }

    private void handleAttachmentResult(int req, int res, Intent data) {
        if (req != CAMERA_REQ && req != GALLERY_REQ && req != FILE_REQ && req != DOCUMENT_REQ) return;
        if (res != RESULT_OK) { if (req == CAMERA_REQ) receiptPhoto = false; return; }
        try {
            if (req == CAMERA_REQ) { if (pendingCameraUri != null) stageImage(pendingCameraUri, receiptPhoto); receiptPhoto = false; return; }
            List<Uri> uris = new ArrayList<>();
            if (data != null && data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data != null && data.getData() != null) uris.add(data.getData());
            if (uris.isEmpty()) { toast("Nothing selected"); return; }
            for (Uri u : uris) { if (req == DOCUMENT_REQ) uploadDocument(u, queryName(u), getContentResolver().getType(u)); else stageUri(u); }
        } catch (Throwable t) { CrashReporter.show(this, t); }
    }

    private void stageUri(Uri uri) {
        String type = getContentResolver().getType(uri);
        if (type != null && type.startsWith("image/")) stageImage(uri); else stageFile(uri, type);
    }

    /** Downscale first: a 12 MP photo would otherwise be a multi-megabyte request body. */
    private void stageImage(final Uri uri) { stageImage(uri, false); }
    private void stageImage(final Uri uri, boolean receipt) {
        if (pendingImages.size() >= MAX_IMAGES) { toast("Up to " + MAX_IMAGES + " images per message"); return; }
        network.submit(() -> {
            try {
                byte[] raw = readAll(uri, 30 * 1024 * 1024);
                Bitmap bmp = MarkdownView.decode(raw, 1600);
                if (bmp == null) { runOnUiThread(() -> toast("Could not read that image")); return; }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out);
                final String url = "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
                runOnUiThread(() -> { if (pendingImages.size() < MAX_IMAGES) { pendingImages.add(url); refreshAttachBar();
                    if (receipt) sendText("This is a receipt. Use the receipts skill: extract vendor, date, total, currency, category and append it to my expenses. Reply with one line confirming.", false);
                } bmp.recycle(); });
            } catch (Throwable t) { runOnUiThread(() -> toast("Could not read that image")); }
        });
    }

    private void stageFile(final Uri uri, final String mime) {
        network.submit(() -> {
            try {
                String name = queryName(uri);
                byte[] data = readAll(uri, 512 * 1024 + 1);
                if (looksLikeText(name, mime, data)) {
                    String text = new String(data, 0, Math.min(data.length, 512 * 1024), java.nio.charset.StandardCharsets.UTF_8);
                    if (data.length > 512 * 1024) text += "\n…[truncated at 512 KB]";
                    String lang = ext(name);
                    final String body = text;
                    runOnUiThread(() -> { pendingFiles.add(new String[]{name, body, lang}); refreshAttachBar(); });
                } else {
                    runOnUiThread(() -> uploadDocument(uri, name, mime));
                }
            } catch (Throwable t) { runOnUiThread(() -> toast("Could not read that file")); }
        });
    }

    private void uploadDocument(Uri uri, String name, String mime) {
        toast("Uploading " + name + "…");
        network.submit(() -> {
            try {
                byte[] data = readAll(uri, 20 * 1024 * 1024 + 1);
                if (data.length > 20 * 1024 * 1024) throw new IllegalStateException("File is over 20 MB");
                String path = new HubApi(store.hubUrl(), store.hubKey()).uploadFile(name, mime, data);
                if (path.isEmpty()) throw new IllegalStateException("Hub returned no file path");
                runOnUiThread(() -> documentActions(path));
            } catch (Throwable t) { runOnUiThread(() -> toast("Upload failed: " + t.getMessage())); }
        });
    }

    private void documentActions(String path) {
        String prefix = "I uploaded a file for you: " + path + ". ";
        Sheets.actions(this, "Document uploaded", path,
                Sheets.Item.of(R.drawable.ic_file, Ui.BLUE, "Summarise it", "Give me the key points", () -> sendText(prefix + "Summarise it", false)),
                Sheets.Item.of(R.drawable.ic_clock, 0xff916239, "Extract dates and deadlines", "Add them to my calendar with device actions", () -> sendText(prefix + "Extract dates and deadlines (add them to my calendar with device actions)", false)),
                Sheets.Item.of(R.drawable.ic_search, 0xff318f88, "Answer questions about it", "Write a question before sending", () -> loadIntoComposer(prefix + "Answer questions about it: ")));
    }

    static boolean looksLikeText(String name, String mime, byte[] data) {
        if (mime != null && (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("yaml") || mime.contains("javascript") || mime.contains("csv"))) return true;
        String e = ext(name);
        if (e.matches("txt|md|markdown|csv|tsv|json|jsonl|xml|yaml|yml|toml|ini|cfg|conf|log|py|js|ts|tsx|jsx|java|kt|kts|go|rs|c|h|cpp|hpp|cs|rb|php|sh|bash|zsh|sql|html|css|scss|swift|dart|lua|r|m|tex|srt|vtt|env|gradle|properties|dockerfile")) return true;
        int n = Math.min(data.length, 4096), bad = 0;
        for (int i = 0; i < n; i++) { int b = data[i] & 0xff; if (b == 0) return false; if (b < 9 || (b > 13 && b < 32)) bad++; }
        return n > 0 && bad * 20 < n;
    }
    private static String ext(String name) { int dot = name == null ? -1 : name.lastIndexOf('.'); return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT); }

    private byte[] readAll(Uri uri, int max) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("unreadable");
            ByteArrayOutputStream buf = new ByteArrayOutputStream(); byte[] chunk = new byte[65536]; int n;
            while ((n = in.read(chunk)) > 0) { buf.write(chunk, 0, n); if (buf.size() >= max) break; }
            return buf.toByteArray();
        }
    }

    private String queryName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) { int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (i >= 0 && c.getString(i) != null) return c.getString(i); }
        } catch (Throwable ignored) {}
        String last = uri.getLastPathSegment();
        return last == null ? "file" : last;
    }

    private void refreshAttachBar() {
        attachThumbs.removeAllViews();
        for (int i = 0; i < pendingImages.size(); i++) {
            final int idx = i;
            ImageView iv = new ImageView(this); iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.round(this, Ui.RAISED, 8)); iv.setClipToOutline(true);
            Bitmap b = MarkdownView.load(pendingImages.get(i), null);
            if (b != null) iv.setImageBitmap(b);
            iv.setOnClickListener(v -> { pendingImages.remove(idx); refreshAttachBar(); });
            iv.setContentDescription("Image " + (i + 1) + ", tap to remove");
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(56), dp(56)); p.setMargins(0, dp(2), dp(6), dp(2));
            attachThumbs.addView(iv, p);
        }
        for (int i = 0; i < pendingFiles.size(); i++) {
            final int idx = i;
            TextView chip = Ui.text(this, "📎 " + pendingFiles.get(i)[0] + "  ×", 12, Ui.TEXT, false);
            chip.setPadding(dp(10), dp(8), dp(10), dp(8)); chip.setBackground(Ui.round(this, Ui.RAISED, 99));
            chip.setOnClickListener(v -> { pendingFiles.remove(idx); refreshAttachBar(); });
            chip.setContentDescription("Remove attachment " + pendingFiles.get(i)[0]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(0, dp(2), dp(6), dp(2)); p.gravity = Gravity.CENTER_VERTICAL;
            attachThumbs.addView(chip, p);
        }
        int total = pendingImages.size() + pendingFiles.size();
        attachLabel.setText(total == 0 ? "" : total + " attachment" + (total == 1 ? "" : "s") + " · tap one to remove");
        attachBar.setVisibility(total == 0 ? View.GONE : View.VISIBLE);
        updateComposerState(composer.getText().toString());
    }

    private void clearAttachments() { pendingImages.clear(); pendingFiles.clear(); if (attachBar != null) refreshAttachBar(); }

    // ── menus ───────────────────────────────────────────────────────────────────────────────────

    private void openCaptureLane() {
        if (!store.essentialsReady()) { toast("Set the capture URL and token in Settings first"); return; }
        startActivity(new Intent(this, EssentialsActivity.class).putExtra(EssentialsActivity.EXTRA_BASE, store.essentialsBase()).putExtra(EssentialsActivity.EXTRA_TOKEN, store.essentialsToken()));
    }

    private void showMore() {
        Sheets.Item[] tiles = {
                Sheets.Item.of(R.drawable.ic_edit, 0xff4d7fc4, "Rename", null, () -> prompt("Rename conversation", title, this::rename)),
                Sheets.Item.of(R.drawable.ic_pin, 0xff7658b6, pinned ? "Unpin" : "Pin", null, this::togglePin),
                Sheets.Item.of(R.drawable.ic_fork, 0xff916239, "Fork", null, () -> prompt("Fork conversation", title + " fork", this::forkSession)),
                Sheets.Item.of(R.drawable.ic_share, 0xff318f88, "Export", null, this::shareTranscript),
                Sheets.Item.of(R.drawable.ic_assistant, 0xff3f82d0, "Model", null, this::showModelPicker),
                Sheets.Item.of(R.drawable.ic_archive, 0xff4d675f, "Archive", null, this::archiveCurrent),
                Sheets.Item.of(R.drawable.ic_settings, 0xff5d56a0, "Settings", null, () -> startActivity(new Intent(this, SettingsActivity.class)))};
        if (features().deletes) Sheets.grid(this, title, visibleItems(tiles),
                Sheets.Item.danger(R.drawable.ic_delete, "Delete conversation", "Remove the session and its transcript", this::deleteSession));
        else Sheets.grid(this, title, visibleItems(tiles));
    }

    /**
     * Focus layout's command palette: live search over conversations, a new conversation (optionally
     * about the typed text), recent conversations and the app's actions, in one sheet.
     */
    private void showPalette() {
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        EditText search = new EditText(this); search.setHint("Search conversations and actions");
        search.setTextColor(Ui.TEXT); search.setHintTextColor(Ui.FAINT); search.setTextSize(15); search.setSingleLine(true);
        search.setPadding(dp(14), 0, dp(14), 0); search.setMinHeight(dp(48)); search.setBackground(Ui.stroke(this, Ui.RAISED, Ui.LINE, 12));
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0); search.setCompoundDrawablePadding(dp(10));
        LinearLayout.LayoutParams sp = match(-2); sp.setMargins(dp(16), 0, dp(16), dp(6)); content.addView(search, sp);
        ScrollView scroll = new ScrollView(this); LinearLayout rows = new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows); content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        Dialog[] sheet = new Dialog[1];
        List<HermesApi.SessionInfo> sessions = new ArrayList<>();
        List<Sheets.Item> actions = new ArrayList<>(java.util.Arrays.asList(visibleItems(
                Sheets.Item.of(R.drawable.ic_voice, 0xff7658b6, "Talk", "Hands-free conversation", this::startVoice),
                Sheets.Item.of(R.drawable.ic_mic, 0xff3f82d0, "Dictate", "Speak a message, get clean text", () -> startVoice(VoiceSheet.Mode.DICTATE)),
                Sheets.Item.of(R.drawable.ic_compose, 0xff4d675f, "Capture", "Essentials inbox", this::openCaptureLane),
                Sheets.Item.of(R.drawable.ic_clock, 0xff916239, "Agents", "Scheduled jobs and templates", () -> startActivity(new Intent(this, JobsActivity.class))),
                Sheets.Item.of(R.drawable.ic_pulse, 0xff318f88, "System", "Health, usage and services", () -> startActivity(new Intent(this, StatusActivity.class))),
                Sheets.Item.of(R.drawable.ic_settings, 0xff5d56a0, "Settings", "Companion settings", () -> startActivity(new Intent(this, SettingsActivity.class))),
                Sheets.Item.of(R.drawable.ic_assistant, 0xff3f82d0, "Model", n(model, "Default model"), this::showModelPicker),
                Sheets.Item.of(R.drawable.ic_archive, 0xff4d675f, "Archive", "Archive this conversation", this::archiveCurrent))));
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            rows.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (q.startsWith("/")) q = q.substring(1);
            String typed = q;
            paletteRow(rows, sheet, R.drawable.ic_new, Ui.BLUE, q.isEmpty() ? "New conversation" : "New conversation about “" + search.getText().toString().trim() + "”",
                    "Start with clean context", () -> createSession("New conversation", typed.isEmpty() ? null : search.getText().toString().trim()));
            int shown = 0;
            for (HermesApi.SessionInfo si : sessions) {
                if (!q.isEmpty() && !si.displayTitle().toLowerCase(Locale.ROOT).contains(q) && !ConversationList.previewOf(si).toLowerCase(Locale.ROOT).contains(q)) continue;
                if (shown == 0) paletteHeader(rows, q.isEmpty() ? "RECENT" : "CONVERSATIONS");
                paletteRow(rows, sheet, 0, Ui.avatarColor(si.id), si.displayTitle(), relTime(si.lastActive) + " · " + ConversationList.previewOf(si), () -> switchSession(si));
                if (++shown >= (q.isEmpty() ? 5 : 12)) break;
            }
            if (sessions.isEmpty() && q.isEmpty()) paletteHeader(rows, "LOADING CONVERSATIONS…");
            boolean header = false;
            for (Sheets.Item item : actions) {
                if (!q.isEmpty() && !item.title.toLowerCase(Locale.ROOT).contains(q)) continue;
                if (!header) { paletteHeader(rows, "ACTIONS"); header = true; }
                paletteRow(rows, sheet, item.icon, item.color, item.title, item.subtitle, item.action);
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) { render[0].run(); }
            public void afterTextChanged(Editable e) {}
        });
        render[0].run();
        sheet[0] = Sheets.tall(this, "Commands", null, content);
        network.submit(() -> {
            try {
                List<HermesApi.SessionInfo> all = api.listSessions(150, 0);
                runOnUiThread(() -> { sessions.addAll(all); if (sheet[0].isShowing()) render[0].run(); });
            } catch (Exception ignored) { runOnUiThread(() -> { if (sheet[0].isShowing()) render[0].run(); }); }
        });
        search.postDelayed(() -> { if (!sheet[0].isShowing()) return; search.requestFocus(); ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search, InputMethodManager.SHOW_IMPLICIT); }, 200);
    }

    private void paletteHeader(LinearLayout rows, String t) {
        TextView h = Ui.text(this, t, 11, Ui.FAINT, true); h.setLetterSpacing(.09f); h.setPadding(dp(18), dp(12), 0, dp(4)); rows.addView(h, match(-2));
    }

    private void paletteRow(LinearLayout rows, Dialog[] sheet, int icon, int color, String label, String sub, Runnable action) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(14), dp(6)); row.setMinimumHeight(dp(56)); row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 0));
        View mark;
        if (icon == 0) { mark = Ui.avatar(this, label, color, 36); }
        else { ImageView iv = new ImageView(this); iv.setImageResource(icon); iv.setImageTintList(ColorStateList.valueOf(Color.WHITE)); iv.setPadding(dp(8), dp(8), dp(8), dp(8)); iv.setBackground(Ui.round(this, color, 10)); mark = iv; }
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(mark, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout copy = new LinearLayout(this); copy.setOrientation(LinearLayout.VERTICAL); copy.setPadding(dp(12), 0, 0, 0);
        TextView t = Ui.text(this, label, 15, Ui.TEXT, false); t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); copy.addView(t);
        if (sub != null && !sub.isEmpty()) { TextView st = Ui.text(this, sub, 12, Ui.SUB, false); st.setSingleLine(true); st.setEllipsize(TextUtils.TruncateAt.END); copy.addView(st); }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.setContentDescription(label + (sub == null || sub.isEmpty() ? "" : ", " + sub));
        row.setOnClickListener(v -> { if (sheet[0] != null) sheet[0].dismiss(); action.run(); });
        rows.addView(row, match(-2));
    }

    private void showSessionInfo() {
        Sheets.info(this, title, "Current " + store.serverType() + " conversation", new String[][]{{"Conversation", sessionId}, {"Model", n(model, "Default provider model")}, {"Messages loaded", String.valueOf(history.size())}, {"Server", store.endpoint()}});
    }

    private String modelLine() { return (model == null || model.isEmpty() ? "Default model" : model) + (features().models ? "  ▾" : ""); }

    private void showModelPicker() {
        if (!features().models) { toast("Model selection is unavailable for this server"); return; }
        final String sid = sessionId;
        toast("Loading models…");
        network.submit(() -> {
            try {
                final List<HermesApi.ModelOption> options = api.modelOptions();
                final List<Sheets.Choice> choices = new ArrayList<>();
                for (HermesApi.ModelOption o : options) choices.add(new Sheets.Choice(o.id, o.current ? o.provider + " · gateway default" : o.provider, o.id.equals(model)));
                java.util.Collections.sort(choices, (x, y) -> (y.selected ? 1 : 0) - (x.selected ? 1 : 0));
                runOnUiThread(() -> {
                    if (choices.isEmpty()) { toast("The gateway reported no usable models"); return; }
                    Sheets.picker(this, "Model", "Now: " + (model.isEmpty() ? "default provider model" : model) + " · " + choices.size() + " available", choices, choice -> {
                        HermesApi.ModelOption pick = null;
                        for (HermesApi.ModelOption o : options) if (o.id.equals(choice.title) && (choice.subtitle == null || choice.subtitle.startsWith(o.provider))) { pick = o; break; }
                        final String provider = pick == null ? "" : pick.provider;
                        network.submit(() -> {
                            HermesApi.Result r = api.setSessionModel(sid, provider, choice.title);
                            runOnUiThread(() -> { toast(r.text); if (r.ok && sid.equals(sessionId)) { model = choice.title; subView.setText(modelLine()); } });
                        });
                    });
                });
            } catch (Exception e) { runOnUiThread(() -> toast("Could not load models: " + HermesApi.friendly(e))); }
        });
    }

    private void showActionSheet() {
        Sheets.actions(this, "Quick actions", "Fast paths into real assistant work", visibleItems(
                Sheets.Item.of(R.drawable.ic_voice, 0xff7658b6, "Talk", "Hands-free conversation", this::startVoice),
                Sheets.Item.of(R.drawable.ic_next, 0xff3f82d0, "Next actions", "Prioritise the current context", () -> sendText("Give me the three highest-value next actions from our current context and offer to execute the first.", false)),
                Sheets.Item.of(R.drawable.ic_server, 0xff4d675f, "Audit server", "Check critical homelab services", () -> sendText("Audit the homelab critical services now. Failures first.", false)),
                Sheets.Item.of(R.drawable.ic_home, 0xff318f88, "Home Assistant", "Anything requiring attention", () -> sendText("Check Home Assistant now and show anything requiring attention.", false)),
                Sheets.Item.of(R.drawable.ic_skills, 0xff916239, "Use a skill", "Pick from installed skills", () -> startActivity(new Intent(this, CatalogActivity.class).putExtra(CatalogActivity.EXTRA_SKILLS, true))),
                Sheets.Item.of(R.drawable.ic_clock, 0xff916239, "Schedule this", "Turn a prompt into a recurring job", () -> startActivity(new Intent(this, JobsActivity.class).putExtra(JobsActivity.EXTRA_PROMPT, composer.getText().toString()))),
                Sheets.Item.of(R.drawable.ic_new, Ui.BLUE, "New conversation", "Start with clean context", () -> createSession("New conversation"))));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        handleAttachmentResult(request, result, data);
    }

    // ── voice ───────────────────────────────────────────────────────────────────────────────────

    /** Record, transcribe with the selected speech recognizer, and send. */
    private void startVoice() { startVoice(VoiceSheet.Mode.CHAT); }
    private void startVoice(VoiceSheet.Mode mode) {
        requestedVoiceMode = mode;
        if (speaker != null) speaker.stop();
        VoiceSheet.show(this, store, mode, text -> {
            if (mode == VoiceSheet.Mode.DICTATE) { sendText("Rewrite this dictation as a clean, well-punctuated message in my voice. Reply with ONLY the message text: " + text, false); return; }
            CompanionCommand c = CompanionCommand.parse(text);
            if (c != null) executeCommand(c); else sendText(text, true);
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] p, int[] g) {
        super.onRequestPermissionsResult(request, p, g);
        if (request == MIC_REQ && g.length > 0) {
            if (g[0] == PackageManager.PERMISSION_GRANTED) startVoice(requestedVoiceMode);
            else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) VoiceSheet.showPermissionDenied(this);
        }
    }

    private void openAssistantSettings() {
        try { startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
    }

    private void initTts() {
        speaker = new Speaker(this, store);
        // Hands-free: when a spoken reply finishes, listen for the follow-up.
        speaker.onDone(id -> { if ("converse".equals(id)) runOnUiThread(() -> { if (resumed && !busy()) startVoice(); }); });
    }

    private void speak(String text, boolean thenListen) {
        if (speaker == null || text == null || text.trim().isEmpty()) return;
        speaker.speak(text, thenListen ? "converse" : "hermes");
    }

    // ── small helpers ───────────────────────────────────────────────────────────────────────────

    private TextView systemBubble(String text, int color) {
        TextView v = Ui.text(this, text, 12, color, true);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(12), dp(7), dp(12), dp(7)); v.setBackground(Ui.round(this, Ui.pick(0xcc1c2535, (Ui.SURFACE & 0xffffff) | 0xcc000000), 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.gravity = Gravity.CENTER_HORIZONTAL; p.setMargins(dp(12), dp(6), dp(12), dp(6));
        messages.addView(v, p);
        Ui.fadeIn(v);
        scrollBottom();
        return v;
    }
    private TextView pill(String text, int color) {
        TextView v = Ui.text(this, text, 12, color, true);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(14), dp(8), dp(14), dp(8)); v.setBackground(Ui.round(this, Ui.pick(0xcc2a303a, (Ui.RAISED & 0xffffff) | 0xcc000000), 99));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.gravity = Gravity.CENTER_HORIZONTAL; p.setMargins(0, dp(4), 0, dp(8));
        messages.addView(v, p);
        return v;
    }
    /** "Approved"/"Rejected" if the user already answered proposal #id in this conversation, else null. */
    String proposalAnswer(String id) {
        for (HermesApi.Message m : history) if ("user".equals(m.role)) {
            String c = m.content.trim();
            if (c.equalsIgnoreCase("Approved #" + id)) return "Approved";
            if (c.equalsIgnoreCase("Rejected #" + id)) return "Rejected";
        }
        return null;
    }
    void answerProposal(String id, boolean approved) {
        if (busy()) { toast("Wait for Hermes to finish, then answer"); renderMessages(false); return; }
        // Bare text via the retry path: no reply quote or attachments, so proposalAnswer() matches it later.
        String text = (approved ? "Approved #" : "Rejected #") + id;
        sendText(text, false, false, payload(text, new ArrayList<>()), DeviceContext.systemMessage(this, store, false));
    }

    private void systemNote(String content) {
        String text = content.contains("network error") ? "Reply was interrupted · Hermes continued"
                : content.contains("length limit") ? "Reply hit the length limit · Hermes continued" : "Hermes continued";
        TextView v = Ui.text(this, text, 11, Ui.FAINT, false);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(0, dp(4), 0, dp(4));
        messages.addView(v, p);
    }
    private void datePill(String day) {
        TextView v = Ui.text(this, day.toUpperCase(Locale.ROOT), 10, Ui.SUB, true);
        v.setLetterSpacing(.06f); v.setGravity(Gravity.CENTER); v.setPadding(dp(12), dp(5), dp(12), dp(5)); v.setBackground(Ui.round(this, Ui.pick(0xcc2a303a, (Ui.RAISED & 0xffffff) | 0xcc000000), 99));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.gravity = Gravity.CENTER_HORIZONTAL; p.setMargins(0, dp(8), 0, dp(6));
        messages.addView(v, p);
    }
    private boolean isNearBottom() {
        View child = scroller.getChildAt(0);
        return child == null || child.getBottom() - (scroller.getHeight() + scroller.getScrollY()) < dp(160);
    }
    private void scrollBottom() { scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN)); }
    private void toast(String s) { Toast.makeText(this, s == null ? "Done" : s, Toast.LENGTH_SHORT).show(); }
    private void copy(String s) { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Hermes", s)); toast("Copied"); }
    private static String n(String s, String f) { return s == null || s.isEmpty() ? f : s; }
    private static String time(double ts) { return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(ts <= 0 ? new Date() : new Date((long) (ts * 1000))); }
    static String day(double ts) {
        if (ts <= 0) return "Today";
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance(); b.setTimeInMillis((long) (ts * 1000));
        if (a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)) return "Today";
        a.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)) return "Yesterday";
        return new SimpleDateFormat("d MMMM", Locale.getDefault()).format(b.getTime());
    }
    static String relTime(double ts) {
        if (ts <= 0) return "";
        long t = (long) (ts * 1000), diff = System.currentTimeMillis() - t;
        if (diff < 60_000) return "now";
        if (diff < 3_600_000) return (diff / 60_000) + "m";
        String d = day(ts);
        if ("Today".equals(d)) return (diff / 3_600_000) + "h";
        if ("Yesterday".equals(d)) return "yesterday";
        return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(t));
    }
    static String host(String endpoint) { try { return new java.net.URL(endpoint).getHost(); } catch (Exception e) { return endpoint; } }

    private final class ChatCanvasView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        ChatCanvasView() { super(ChatActivity.this); p.setStrokeWidth(dp(1)); }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(Ui.BG); p.setColor(0x0d94a1b3);
            for (int y = dp(28); y < getHeight(); y += dp(62))
                for (int x = ((y / dp(62)) % 2) * dp(32); x < getWidth(); x += dp(64)) { c.drawCircle(x, y, dp(1), p); c.drawLine(x, y, x + dp(18), y + dp(18), p); }
        }
    }

    private void shareTranscript() {
        StringBuilder sb = new StringBuilder();
        sb.append(title == null ? "Hermes" : title).append(" · Hermes conversation\n\n");
        for (HermesApi.Message m : history) {
            if ("tool".equals(m.role)) continue;
            for (HermesApi.ToolCall t : m.toolCalls) sb.append("• ").append(Tools.label(t.name)).append(": ").append(t.summary()).append('\n');
            String body = "user".equals(m.role) ? m.content.trim() : DeviceActions.parse(m.content).cleanText.trim();
            if (body.isEmpty()) continue;
            sb.append("user".equals(m.role) ? "You: " : "Hermes: ").append(body).append("\n\n");
        }
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title + " · Hermes transcript").putExtra(Intent.EXTRA_TEXT, sb.toString().trim());
        try { startActivity(Intent.createChooser(i, "Export conversation")); } catch (Exception e) { toast("Nothing to share yet"); }
    }

    @Override public void onBackPressed() {
        if (drawerDialog != null && drawerDialog.isShowing()) { drawerDialog.dismiss(); return; }
        if (replyBar.getVisibility() == View.VISIBLE) { clearReply(); return; }
        if (commandPanel.getVisibility() == View.VISIBLE) { commandPanel.setVisibility(View.GONE); return; }
        if (Nav.leaveFromTab(this, Layout.Tab.ASSISTANT)) return;
        if (isTaskRoot() && Ui.layout == Layout.DASHBOARD) { startActivity(Nav.home(this)); finish(); return; }
        if (isTaskRoot()) moveTaskToBack(true); else super.onBackPressed();
    }
}
