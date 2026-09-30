package cloud.stormlabs.hermescompanion;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SettingsActivity extends Activity {
    private static final int LOCATION_REQ = 201, CONTACTS_REQ = 202, CALENDAR_REQ = 203, NOTIFY_REQ = 204, WAKE_REQ = 205;

    private SettingsStore store;
    private ScrollView scroll;
    private LinearLayout body;
    private final List<TextView> sectionTitles = new ArrayList<>();
    private final java.util.Set<String> shownSections = new java.util.HashSet<>();
    private java.util.Set<String> previousSections = java.util.Collections.emptySet();
    private boolean sectionsRendered;
    private TextView connectionState;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private boolean hasApiKey;

    private int dp(int n) { return Ui.dp(this, n); }
    private LinearLayout.LayoutParams match(int h) { return new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h)); }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.legacyWindowInsets(this);
        store = new SettingsStore(this);
        getWindow().setStatusBarColor(Ui.BAR);
        getWindow().setNavigationBarColor(Ui.BG);
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        WakeWordService.ensure(this);
        if (body != null) {
            render(); checkConnection();
            network.submit(() -> {
                boolean present = !store.apiKey().isEmpty();
                runOnUiThread(() -> { hasApiKey = present; render(); });
            });
        }
    }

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
        bar.addView(Ui.text(this, "Settings", 19, Ui.TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar, match(56));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(28));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
        Ui.fitInsets(root, root);
    }

    private void render() {
        // An old build stored the wake flag with no engine behind it, and a revoked mic permission
        // stops the service without passing through here: never show it on when it can't listen.
        if (store.wakeEnabled() && (!WakeWordService.modelInstalled(this) || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)) {
            store.wakeEnabled(false);
            WakeWordService.stop(this);
        }
        body.setLayoutTransition(null);
        body.removeAllViews();
        previousSections = new java.util.HashSet<>(shownSections);
        shownSections.clear();
        sectionTitles.clear();
        body.addView(hero(), match(-2));
        boolean hermes = "Hermes".equals(store.serverType());

        LinearLayout trust = section("TRUST & CONTROL");
        addRow(trust, R.drawable.ic_bolt, 0xffb0793f, "Action mode", store.actionMode(), true,
                v -> Sheets.actionMode(this, store, this::render));
        addToggle(trust, R.drawable.ic_bolt, 0xffb0793f, "Ask only for risky steps (Jev)",
                "Ask mode only: skip confirming screen steps Jev judges safe", store.smartAsk(),
                checked -> store.smartAsk(checked));
        addRow(trust, R.drawable.ic_info, 0xff416f9f, "Permission centre",
                "Pause actions, review access and activity", false,
                v -> startActivity(new Intent(this, PermissionCentreActivity.class)));

        LinearLayout connection = section("CONNECTION");
        int saved = store.profiles().size();
        addRow(connection, R.drawable.ic_session, 0xff3f82d0, "Profile",
                store.profileName() + (saved > 1 ? " · " + saved + " saved · tap to switch" : " · tap to add another"), true, v -> Profiles.show(this, this::render));
        java.util.List<Sheets.Choice> serverTypeChoices = new java.util.ArrayList<>();
        serverTypeChoices.add(new Sheets.Choice("Hermes", "Hermes", "Hermes".equals(store.serverType())));
        serverTypeChoices.add(new Sheets.Choice("Claude Code", "Claude Code", "Claude Code".equals(store.serverType())));
        addRow(connection, R.drawable.ic_server, 0xff4d675f, "Server type", store.serverType(), true,
                v -> Sheets.picker(this, "Server type", "Choose the agent server", serverTypeChoices,
                        choice -> {
                            if (store.serverType().equals(choice.title)) return;
                            store.serverType(choice.title);
                            startActivity(new Intent(this, MainActivity.class)
                                    .putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                            finish();
                        }));
        addRow(connection, R.drawable.ic_link, 0xff3f82d0, store.serverType() + " server",
                host(store.endpoint()), true, v -> startActivity(new Intent(this, ConnectionActivity.class)));
        addRow(connection, R.drawable.ic_compose, 0xff318f88, "Essentials capture",
                store.essentialsReady() ? host(store.essentialsBase()) : "Not configured", true,
                v -> startActivity(new Intent(this, ConnectionActivity.class)));
        addRow(connection, R.drawable.ic_assistant, 0xff7658b6, "Default assistant",
                "Side key, corner gesture and lock screen", true, v -> openAssistant());
        addRow(connection, R.drawable.ic_pulse, 0xff4d675f, "System",
                "Health, usage, host and services", true, v -> startActivity(new Intent(this, StatusActivity.class)));
        addRow(connection, R.drawable.ic_pulse, 0xff916239, "Daily token budget",
                store.dailyTokenBudget() == 0 ? "Off" : store.dailyTokenBudget() + " tokens · warning in System", false,
                v -> Sheets.input(this, "Daily token budget", "0 turns off the local System warning", String.valueOf(store.dailyTokenBudget()), "Tokens", value -> {
                    try { store.dailyTokenBudget(Integer.parseInt(value)); render(); }
                    catch (NumberFormatException e) { Toast.makeText(this, "Enter a whole number", Toast.LENGTH_SHORT).show(); }
                }));
        if (hermes) addRow(connection, R.drawable.ic_clock, 0xff916239, "Scheduled jobs",
                "Cron-scheduled runs on your server", false, v -> startActivity(new Intent(this, JobsActivity.class)));

        LinearLayout assistant = section("ASSISTANT");
        addToggle(assistant, R.drawable.ic_bolt, 0xffb0793f, "Act on this phone",
                "Timers, alarms, calls, navigation, apps…", store.deviceActions(),
                checked -> store.deviceActions(checked));
        addToggle(assistant, R.drawable.ic_info, 0xff416f9f, "Share phone context",
                "Time, battery, network with each message", store.shareDeviceContext(),
                checked -> store.shareDeviceContext(checked));
        addToggle(assistant, R.drawable.ic_share, 0xff5d56a0, "Share approximate location",
                "Sent with each message when enabled", store.shareLocation(),
                checked -> onShareLocationToggled(checked));
        addToggle(assistant, R.drawable.ic_screen, 0xff318f88, "Assistant sees screen text",
                "Assistant overlay can read what's on screen", store.useScreenContext(),
                checked -> store.useScreenContext(checked));
        addRow(assistant, R.drawable.ic_screen, 0xff318f88, "Screen control",
                (HermesAccessibilityService.enabled() ? "Enabled" : "Off") + " · Reads and taps on request. Sideloaded? Allow restricted settings in App info.", false,
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        addToggle(assistant, R.drawable.ic_session, 0xff7658b6, "Separate assistant conversation",
                "Assistant gesture uses its own \"Assistant\" chat instead of the last one",
                store.assistantOwnSession(), checked -> store.assistantOwnSession(checked));
        addRow(assistant, R.drawable.ic_bolt, 0xff3f82d0, "Phone lookups in a row",
                store.agentRounds() + " automatic phone lookups in a row before Hermes waits for you", false, v -> pickAgentRounds());
        addRow(assistant, R.drawable.ic_bolt, 0xff3f82d0, "Max agent task steps",
                store.agentSteps() + " on-screen steps before a phone-agent task stops itself", false, v -> pickAgentSteps());
        addToggle(assistant, R.drawable.ic_bolt, 0xff3f82d0, "Fast steps (Jev)",
                "Let a fast decision model take some on-screen steps between Hermes turns", store.fastSteps(),
                checked -> store.fastSteps(checked));
        addRow(assistant, R.drawable.ic_bolt, 0xff3f82d0, "Agent model",
                store.agentModel().isEmpty() ? "Default (" + PhoneAgent.DEFAULT_AGENT_MODEL + " if available)" : store.agentModel(),
                true, v -> pickAgentModel());

        LinearLayout data = section("WHAT HERMES MAY READ ON THIS PHONE");
        addToggle(data, R.drawable.ic_clock, 0xff916239, "Calendar",
                "Upcoming events, so it can plan and find free slots", store.allowCalendar() && hasPermission(Manifest.permission.READ_CALENDAR),
                checked -> gate(checked, Manifest.permission.READ_CALENDAR, CALENDAR_REQ, store::allowCalendar));
        addToggle(data, R.drawable.ic_phone, 0xffc06868, "Contacts",
                "Look up numbers so it can call or text people by name", store.allowContacts() && hasPermission(Manifest.permission.READ_CONTACTS),
                checked -> gate(checked, Manifest.permission.READ_CONTACTS, CONTACTS_REQ, store::allowContacts));
        addToggle(data, R.drawable.ic_copy, 0xff5d56a0, "Clipboard",
                "Read what you copied when you ask about it", store.allowClipboard(),
                checked -> store.allowClipboard(checked));
        addToggle(data, R.drawable.ic_screen, 0xff318f88, "Screen content",
                "Read current screen only when asked and screen control is enabled", store.allowScreenContent(), store::allowScreenContent);
        addToggle(data, R.drawable.ic_screen, 0xff318f88, "Send screenshots",
                "Lets Hermes see the screen during tasks. Needs a model that accepts images, e.g. deepseek/deepseek-v4.1-flash — pick it in the conversation's model menu",
                store.sendScreenshots(), store::sendScreenshots);
        TextView note = Ui.text(this, "Apps list, battery and next alarm are always available. Everything read is shown in the chat as it happens.", 12, Ui.FAINT, false);
        note.setPadding(dp(10), dp(8), dp(10), 0);
        body.addView(note);

        LinearLayout voice = section("VOICE");
        addRow(voice, R.drawable.ic_mic, 0xff318f88, "Speech recognition",
                speechRecognitionLabel(), true, v -> pickSpeechRecognition());
        addRow(voice, R.drawable.ic_file, 0xff3f82d0, "On-device model",
                OnDeviceModel.installed(this) ? OnDeviceModel.NAME + " · installed" : OnDeviceModel.NAME + " · download ~116 MB", true,
                v -> manageOnDeviceModel());
        addRow(voice, R.drawable.ic_server, 0xff318f88, "Whisper server",
                store.whisperAddress() + " · self-hosted speech-to-text", true, v -> editWhisper());
        addRow(voice, R.drawable.ic_voice, 0xff3f82d0, "Speech language",
                languageLabel(store.speechLanguage()), true, v -> pickLanguage());
        addRow(voice, R.drawable.ic_voice, 0xff7658b6, "Voice engine",
                engineLabel(), true, v -> pickEngine());
        addToggle(voice, R.drawable.ic_speaker, 0xff416f9f, "Speak replies",
                "Read answers aloud when you ask by voice", store.speakReplies(),
                checked -> store.speakReplies(checked));
        addToggle(voice, R.drawable.ic_reply, 0xffb0793f, "Conversation mode",
                "Keep listening after each spoken reply", store.conversationMode(),
                checked -> store.conversationMode(checked));
        addToggle(voice, R.drawable.ic_mic, 0xff7658b6, "Wake word \"Hey Hermes\"", wakeSubtitle(),
                store.wakeEnabled(), checked -> onWakeToggled(checked));
        if (store.wakeEnabled()) addRow(voice, R.drawable.ic_mic, 0xff7658b6, "Wake word sensitivity",
                store.wakeSensitivity() + " · High wakes more easily but may wake by mistake", false,
                v -> Sheets.actions(this, "Wake word sensitivity", "High wakes more easily but may wake by mistake",
                        sensitivityItem("Low"), sensitivityItem("Normal"), sensitivityItem("High")));
        addRow(voice, R.drawable.ic_voice, 0xff4d675f, "Speech rate", speechRateLabel(), false,
                v -> openSpeechRatePicker());

        LinearLayout chat = section("CHAT");
        if (hermes) addToggle(chat, R.drawable.ic_tools, 0xff4d675f, "Show reasoning",
                "Show the model's thinking as it streams in", store.showReasoning(),
                checked -> store.showReasoning(checked));
        addToggle(chat, R.drawable.ic_compose, 0xff318f88, "Open capture inbox first",
                "Only takes effect once Essentials capture is configured", store.openCaptureFirst(),
                checked -> store.openCaptureFirst(checked));
        addRow(chat, R.drawable.ic_settings, 0xff916239, "Notifications",
                "Alerts, sounds and priority", false, v -> openNotificationSettings());
        addRow(chat, R.drawable.ic_pulse, 0xff3f82d0, "Push relay",
                store.relayUrl().isEmpty() ? "Not set · for a shared push service" : host(store.relayUrl()), true, v -> editPushRelay());

        LinearLayout hub = hermes ? section("HUB & PUSH") : null;
        if (hub != null) addRow(hub, R.drawable.ic_server, 0xff4d675f, "Hub URL", host(store.hubUrl()), true, v -> editHubUrl());
        if (hub != null) addRow(hub, R.drawable.ic_pulse, 0xff3f82d0, "Push notifications", pushStatusLabel(), true, v -> onPushRowTapped());
        if (hub != null) addRow(hub, R.drawable.ic_send, 0xff318f88, "Send test notification", "POST /notify to the hub", false, v -> sendTestNotification());

        LinearLayout interfaceGroup = section("APPEARANCE");
        addRow(interfaceGroup, R.drawable.ic_palette, 0xff916239, "Theme",
                Ui.concept.name + " · " + Ui.concept.blurb, true,
                v -> Sheets.concepts(this, Ui.concept, c -> Ui.switchTo(this, c)));
        addRow(interfaceGroup, R.drawable.ic_menu, 0xff3f82d0, "Layout",
                Ui.layout.name + " · " + Ui.layout.blurb, true,
                v -> Sheets.layouts(this, Ui.layout, l -> Ui.switchLayout(this, l)));
        addRow(interfaceGroup, R.drawable.ic_tools, 0xff4d675f, "Tool transparency",
                "Commands, inputs, output and exit codes", false,
                v -> Sheets.info(this, "Tool transparency", "Every Hermes action stays inspectable.",
                        new String[][]{{"Terminal", "Command · output · exit code"},
                                {"Web and files", "Full input and result"},
                                {"Live runs", "Running, complete and failed states"}}));

        String version = versionName();
        LinearLayout about = section("ABOUT");
        addRow(about, R.drawable.ic_info, 0xff5d56a0, "Hermes Companion", "Version " + version + " · native Android",
                false, v -> Sheets.info(this, "Hermes Companion", "A mobile control surface for your private Hermes Agent.",
                        new String[][]{{"Build", version}, {"Microphone", "Never active in background"},
                                {"Storage", "Sessions remain on your server"}}));

        addRow(about, R.drawable.ic_info, 0xff4d675f, "Show introduction", "Replay the first-run tour", true,
                v -> startActivity(new Intent(this, OnboardingActivity.class).putExtra(OnboardingActivity.EXTRA_REPLAY, true)));

        TextView foot = Ui.text(this, "Private by architecture. Direct to your server.", 12, Ui.FAINT, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(20), 0, dp(8));
        body.addView(foot, match(-2));

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        for (TextView title : sectionTitles) {
            String label;
            switch (title.getText().toString()) {
                case "TRUST & CONTROL": label = "Trust"; break;
                case "WHAT HERMES MAY READ ON THIS PHONE": label = "Phone access"; break;
                case "HUB & PUSH": label = "Push"; break;
                default: label = title.getText().toString().substring(0, 1) + title.getText().toString().substring(1).toLowerCase(Locale.ROOT);
            }
            TextView chip = Ui.text(this, label, 12.5f, Ui.SUB, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setBackground(Ui.stroke(this, Color.TRANSPARENT, Ui.LINE, 99));
            chip.setOnClickListener(v -> scroll.smoothScrollTo(0, title.getTop()));
            chip.setMinHeight(dp(40));
            LinearLayout target = new LinearLayout(this);
            target.setGravity(Gravity.CENTER_VERTICAL);
            target.addView(chip, new LinearLayout.LayoutParams(-2, -2));
            Ui.touchTarget(chip, target);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
            p.setMargins(0, 0, dp(6), 0);
            chips.addView(target, p);
        }
        chipScroll.addView(chips);
        LinearLayout.LayoutParams chipParams = match(48);
        chipParams.setMargins(0, dp(12), 0, 0);
        body.addView(chipScroll, 1, chipParams);
        Ui.appearing(body);
        sectionsRendered = true;

    }

    private View hero() {
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(Ui.gradient(this, Ui.pick(0xff22272e, Ui.RAISED), Ui.pick(0xff1b1f24, Ui.SURFACE), 18));
        IdentityGlyph glyph = new IdentityGlyph();
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(glyph, new LinearLayout.LayoutParams(dp(76), dp(76)));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(16), 0, 0, 0);
        TextView title = Ui.text(this, "Hermes", 22, Ui.TEXT, true);
        title.setLetterSpacing(-.02f);
        text.addView(title);
        text.addView(Ui.text(this, "Personal agent · " + host(store.endpoint()), 13, Ui.SUB, false));
        connectionState = Ui.text(this, "●  CHECKING CONNECTION", 11, Ui.AMBER, true);
        connectionState.setLetterSpacing(.06f);
        connectionState.setPadding(0, dp(8), 0, 0);
        text.addView(connectionState);
        card.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        return card;
    }

    private LinearLayout section(String title) {
        TextView label = Ui.text(this, title, 11, Ui.BLUE, true);
        label.setLetterSpacing(.09f);
        label.setPadding(dp(10), dp(20), 0, dp(8));
        body.addView(label, match(-2));
        sectionTitles.add(label);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(this, Ui.SURFACE, 16));
        body.addView(card, match(-2));
        shownSections.add(title);
        if (sectionsRendered && !previousSections.contains(title)) {
            label.post(() -> { Ui.fadeIn(label); Ui.fadeIn(card); });
        }
        return card;
    }

    private void addRow(LinearLayout card, int icon, int color, String title, String subtitle, boolean divider, View.OnClickListener click) {
        LinearLayout row = baseRow(icon, color, title, subtitle);
        if (click != null) {
            TextView arrow = Ui.text(this, "›", 25, Ui.FAINT, false);
            arrow.setGravity(Gravity.CENTER);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(arrow, new LinearLayout.LayoutParams(dp(26), dp(56)));
            row.setOnClickListener(click);
            row.setBackground(Ui.ripple(this, Color.TRANSPARENT, 16));
        }
        row.setMinimumHeight(Ui.space(this, 68));
        card.addView(row, match(-2));
        if (divider) addDivider(card);
    }

    private void addToggle(LinearLayout card, int icon, int color, String title, String subtitle, boolean checked, HermesSwitch.Listener listener) {
        LinearLayout row = baseRow(icon, color, title, subtitle);
        HermesSwitch sw = new HermesSwitch(this);
        sw.setChecked(checked);
        row.setContentDescription(title + ", " + (checked ? "On" : "Off"));
        sw.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sw.setListener(value -> {
            row.setContentDescription(title + ", " + (value ? "On" : "Off"));
            listener.onChanged(value);
        });
        row.addView(sw, new LinearLayout.LayoutParams(dp(44), dp(44)));
        row.setOnClickListener(v -> sw.performClick());
        row.setMinimumHeight(Ui.space(this, 68));
        card.addView(row, match(-2));
    }

    private LinearLayout baseRow(int icon, int color, String title, String subtitle) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.space(this, 14), Ui.space(this, 4), Ui.space(this, 12), Ui.space(this, 4));
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        image.setPadding(dp(8), dp(8), dp(8), dp(8));
        image.setBackground(Ui.gradient(this, light(color), color, 10));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(image, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(14), 0, dp(6), 0);
        copy.addView(Ui.text(this, title, 15, Ui.TEXT, false));
        TextView sub = Ui.text(this, subtitle, 12, Ui.SUB, false);
        sub.setMaxLines(3);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(sub);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private void addDivider(LinearLayout card) {
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(dp(66), 0, 0, 0);
        card.addView(line, lp);
    }

    private void checkConnection() {
        network.submit(() -> {
            HermesApi.Result r = Backends.create(store).health();
            runOnUiThread(() -> {
                if (connectionState != null) {
                    connectionState.setText(r.ok ? "●  ONLINE" : "●  UNREACHABLE");
                    connectionState.setTextColor(r.ok ? Ui.GREEN : Ui.RED);
                }
            });
        });
    }

    private void onShareLocationToggled(boolean checked) {
        if (!checked) { store.shareLocation(false); return; }
        if (hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            store.shareLocation(true);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQ);
        }
    }

    /** Turning a data toggle on also asks Android for the matching permission; denial turns it back off. */
    private void gate(boolean on, String permission, int request, java.util.function.Consumer<Boolean> setter) {
        setter.accept(on);
        if (on && !hasPermission(permission)) requestPermissions(new String[]{permission}, request);
    }

    private void pickAgentRounds() {
        int current = store.agentRounds();
        Sheets.actions(this, "Phone lookups in a row", "How many phone lookups Hermes may chain before waiting for you",
                roundsItem(1, current), roundsItem(3, current), roundsItem(5, current), roundsItem(8, current));
    }

    private Sheets.Item roundsItem(int n, int current) {
        return Sheets.Item.of(R.drawable.ic_bolt, 0xff3f82d0, n + (n == 1 ? " step" : " steps"), n == current ? "Current" : null, () -> { store.agentRounds(n); render(); });
    }

    private void pickAgentSteps() {
        Sheets.input(this, "Max agent task steps", "How many on-screen steps a phone-agent task may take before it stops and waits for you",
                String.valueOf(store.agentSteps()), "Steps", value -> {
                    try { store.agentSteps(Integer.parseInt(value)); render(); }
                    catch (NumberFormatException e) { Toast.makeText(this, "Enter a whole number", Toast.LENGTH_SHORT).show(); }
                });
    }

    private void pickAgentModel() {
        Toast.makeText(this, "Loading models…", Toast.LENGTH_SHORT).show();
        network.submit(() -> {
            try {
                final List<HermesApi.ModelOption> options = Backends.create(store).modelOptions();
                final List<Sheets.Choice> choices = new ArrayList<>();
                choices.add(new Sheets.Choice("Default", "Default = " + PhoneAgent.DEFAULT_AGENT_MODEL + " if available", store.agentModel().isEmpty()));
                for (HermesApi.ModelOption o : options) choices.add(new Sheets.Choice(o.id, o.provider, o.id.equals(store.agentModel())));
                runOnUiThread(() -> {
                    if (options.isEmpty()) { Toast.makeText(this, "The gateway reported no usable models", Toast.LENGTH_SHORT).show(); return; }
                    Sheets.picker(this, "Agent model", "Pinned when a phone-agent task starts", choices, choice -> {
                        store.agentModel("Default".equals(choice.title) ? "" : choice.title);
                        render();
                    });
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Could not load models: " + HermesApi.friendly(e), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void onContactsRowClicked() {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, CONTACTS_REQ);
        }
    }

    private String contactsSubtitle() {
        String state = hasPermission(Manifest.permission.READ_CONTACTS) ? "Granted" : "Not granted";
        return state + " · lets Hermes call or text people by name";
    }

    private boolean hasPermission(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == LOCATION_REQ) store.shareLocation(granted);
        if (requestCode == CALENDAR_REQ && !granted) store.allowCalendar(false);
        if (requestCode == CONTACTS_REQ && !granted) store.allowContacts(false);
        if (requestCode == WAKE_REQ && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { enableWake(); return; }
        if (body != null) render();
    }

    /** Says what the wake word will actually do: that depends on being the default assistant. */
    private String wakeSubtitle() {
        if (!store.wakeEnabled()) return "Say \"Hey Hermes\" hands-free · on-device, mic stays on";
        long remaining = WakeWordService.pauseRemaining(store);
        if (remaining > 0) return "Paused until " + android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis() + remaining);
        if (!WakeWordService.isRunning()) return "Paused · open Hermes to resume";
        if (HermesVoiceInteractionService.active()) return "Listening · opens over any app";
        boolean held = Build.VERSION.SDK_INT >= 29 && getSystemService(android.app.role.RoleManager.class).isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT);
        // An older build's assistant registration was incomplete; picking Hermes again activates the overlay.
        return held ? "Listening · pick Hermes as default assistant again" : "Listening · make Hermes the default assistant";
    }

    private Sheets.Item sensitivityItem(String level) {
        return Sheets.Item.of(R.drawable.ic_mic, 0xff7658b6, level,
                level.equals(store.wakeSensitivity()) ? "Current" : null,
                () -> { store.wakeSensitivity(level); render(); });
    }

    private void onWakeToggled(boolean on) {
        if (!on) { store.wakeEnabled(false); WakeWordService.stop(this); render(); return; }
        boolean needNotify = android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED || needNotify) {
            requestPermissions(needNotify ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, WAKE_REQ);
            render();
            return;
        }
        enableWake();
    }

    /** Model first (one-time ~18 MB), then start listening and ask to be spared from Doze. */
    private void enableWake() {
        if (!WakeWordService.modelInstalled(this)) {
            android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
            progress.setTitle("Downloading wake-word model");
            progress.setMessage("About 18 MB from GitHub, once · 0%");
            progress.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
            progress.setMax(100);
            progress.setCancelable(false);
            progress.show();
            network.submit(() -> {
                try {
                    WakeWordService.installModel(this, percent -> runOnUiThread(() -> {
                        progress.setProgress(percent);
                        progress.setMessage(percent >= 99 ? "Verifying and installing…" : "About 18 MB from GitHub, once · " + percent + "%");
                    }));
                    runOnUiThread(() -> { progress.dismiss(); enableWake(); });
                } catch (Exception e) {
                    runOnUiThread(() -> { progress.dismiss(); render(); Toast.makeText(this, "Wake-word model download failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
                }
            });
            return;
        }
        store.wakeEnabled(true);
        WakeWordService.start(this);
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName()))
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {
            // Not fatal: it still listens, Doze just pauses it more often.
        }
        if (body != null) body.postDelayed(this::render, 600);
    }

    private String speechRateLabel() {
        return String.format(java.util.Locale.US, "%.1fx", store.speechRate());
    }

    private void openSpeechRatePicker() {
        float current = store.speechRate();
        Sheets.actions(this, "Speech rate", "Playback speed for spoken replies",
                speechRateItem(0.8f, current), speechRateItem(1.0f, current),
                speechRateItem(1.2f, current), speechRateItem(1.5f, current), speechRateItem(1.8f, current));
    }

    private Sheets.Item speechRateItem(float rate, float current) {
        String label = String.format(java.util.Locale.US, "%.1fx", rate);
        String subtitle = rate == current ? "Current" : null;
        return Sheets.Item.of(R.drawable.ic_voice, 0xff416f9f, label, subtitle, () -> { store.speechRate(rate); render(); });
    }

    /** Tests /health on save, so a typo shows up immediately instead of at the next push. */
    private void editHubUrl() {
        Sheets.input(this, "Hub URL", "hermes-hub server for push, events and ops (defaults to the Hermes host, port 8791)",
                store.customHubUrl(), "http://host:8791", value -> {
                    store.hubUrl(value);
                    render();
                    network.submit(() -> {
                        HermesApi.Result r = new HubApi(store.hubUrl(), store.hubKey()).health();
                        runOnUiThread(() -> Toast.makeText(this, r.text, Toast.LENGTH_LONG).show());
                    });
                }, "Save", true);
    }

    /** Push relay: URL first, then its key (stored encrypted). Empty URL clears the relay. */
    private void editPushRelay() {
        Sheets.input(this, "Push relay", "URL of a push relay someone runs for you (shared Firebase project)",
                store.relayUrl(), "https://relay.example.com", url -> {
                    store.relayUrl(url);
                    if (store.relayUrl().isEmpty()) { store.relayKey(""); render(); return; }
                    Sheets.input(this, "Relay key", "Sent as a Bearer token; stored encrypted on this device",
                            "", "Relay key", key -> {
                                if (!Keys.clean(key).isEmpty()) store.relayKey(key);
                                FcmService.ensureRegistered(this);
                                render();
                            }, "Save", true);
                }, "Next", true);
    }

    private String pushStatusLabel() {
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS))
            return "Notifications blocked — tap to allow";
        if (!hasApiKey) return "Off";
        if (store.pushEnabled()) return "UnifiedPush via " + distributorLabel(store.pushDistributor());
        return "Polling every 15 min";
    }

    private static String distributorLabel(String pkg) { return PushReceiver.NTFY_PACKAGE.equals(pkg) ? "ntfy" : pkg; }

    private void onPushRowTapped() {
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            if (store.notificationPermissionAsked() && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
                openNotificationSettings();
            else {
                store.markNotificationPermissionAsked();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY_REQ);
            }
            return;
        }
        String distributor = PushReceiver.findDistributor(this);
        if (distributor == null) {
            Sheets.confirm(this, "Install ntfy for push", "Install the ntfy app (F-Droid) for instant push; polling fallback is active.",
                    "Open F-Droid", false, () -> startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://f-droid.org/packages/io.heckel.ntfy/"))));
            return;
        }
        boolean sent = PushReceiver.register(this);
        Toast.makeText(this, sent ? "Registering via " + distributorLabel(distributor) + "…" : "Could not reach the distributor", Toast.LENGTH_SHORT).show();
        render();
    }

    private void sendTestNotification() {
        Toast.makeText(this, "Sending…", Toast.LENGTH_SHORT).show();
        network.submit(() -> {
            String result;
            try { new HubApi(store.hubUrl(), store.hubKey()).notify("Test from phone", "Push works", "info", null, null, null, null); result = "Sent"; }
            catch (Exception e) { result = HermesApi.friendly(e); }
            String r = result;
            runOnUiThread(() -> Toast.makeText(this, r, Toast.LENGTH_LONG).show());
        });
    }

    /** Test the Wyoming Whisper server with a short silent clip before saving the address. */
    private void editWhisper() {
        Sheets.input(this, "Whisper server", "host:port of a Wyoming faster-whisper server (e.g. myserver:10300). Voice never uses Google.",
                store.customWhisperAddress(), "host:10300", value -> {
                    store.whisperAddress(value);
                    render();
                    String address = store.whisperAddress();
                    Toast.makeText(this, "Testing " + address + "…", Toast.LENGTH_SHORT).show();
                    network.submit(() -> {
                        String result;
                        try { WhisperClient.parse(address).transcribe(new byte[WhisperClient.RATE], null); result = "Whisper is reachable"; }
                        catch (Exception e) { result = "Can't reach Whisper: " + HermesApi.friendly(e); }
                        String r = result;
                        runOnUiThread(() -> Toast.makeText(this, r, Toast.LENGTH_LONG).show());
                    });
                }, "Save", true);
    }

    private static final String[][] LANGUAGES = {{"en", "English"}, {"auto", "Auto-detect (often wrong on-device)"}, {"el", "Greek"}, {"de", "German"}, {"bg", "Bulgarian"},
            {"fr", "French"}, {"es", "Spanish"}, {"it", "Italian"}, {"nl", "Dutch"}, {"pl", "Polish"}, {"ru", "Russian"}, {"tr", "Turkish"}};

    private static String languageLabel(String code) {
        for (String[] l : LANGUAGES) if (l[0].equals(code)) return l[1];
        return code;
    }

    private void pickLanguage() {
        java.util.List<Sheets.Choice> choices = new java.util.ArrayList<>();
        for (String[] l : LANGUAGES) choices.add(new Sheets.Choice(l[1], l[0], l[0].equals(store.speechLanguage())));
        Sheets.picker(this, "Speech language", "Pick the language you speak. Auto-detect guesses from each clip and often picks the wrong one.", choices, c -> { store.speechLanguage(c.subtitle); render(); });
    }

    private String speechRecognitionLabel() {
        switch (store.speechRecognition()) {
            case "phone": return "On this phone";
            case "server": return "Server (Whisper)";
            default: return "Auto · " + SpeechRecognition.source("auto", OnDeviceModel.installed(this));
        }
    }

    private void pickSpeechRecognition() {
        java.util.List<Sheets.Choice> choices = new java.util.ArrayList<>();
        choices.add(new Sheets.Choice("Auto", "auto", "auto".equals(store.speechRecognition())));
        choices.add(new Sheets.Choice("On this phone", "phone", "phone".equals(store.speechRecognition())));
        choices.add(new Sheets.Choice("Server (Whisper)", "server", "server".equals(store.speechRecognition())));
        Sheets.picker(this, "Speech recognition", "Auto uses the installed model, otherwise your server. Greek and English work with the optional model.",
                choices, choice -> { store.speechRecognition(choice.subtitle); render(); });
    }

    private void manageOnDeviceModel() {
        if (OnDeviceModel.installed(this)) {
            Sheets.confirm(this, "Delete on-device model?", "Removes the downloaded model. Auto will use your Whisper server again.",
                    "Delete", true, () -> network.submit(() -> {
                        OnDeviceModel.delete(this);
                        runOnUiThread(this::render);
                    }));
            return;
        }
        Sheets.confirm(this, "Download " + OnDeviceModel.NAME + "?",
                "About 116 MB from GitHub. Stored privately on this phone. Supports Greek and English without a server.",
                "Download", false, this::downloadOnDeviceModel);
    }

    private void downloadOnDeviceModel() {
        android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setTitle("Downloading on-device model");
        progress.setMessage("From GitHub · 0%");
        progress.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();
        network.submit(() -> {
            try {
                OnDeviceModel.install(this, percent -> runOnUiThread(() -> {
                    progress.setProgress(percent);
                    progress.setMessage(percent == 100 ? "Ready" : percent == 99 ? "Verifying and installing…" : "From GitHub · " + percent + "%");
                }));
                runOnUiThread(() -> { progress.dismiss(); render(); Toast.makeText(this, "On-device speech recognition ready", Toast.LENGTH_LONG).show(); });
            } catch (Exception e) {
                runOnUiThread(() -> { progress.dismiss(); Toast.makeText(this, "Model download failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        });
    }

    private String engineLabel() {
        String picked = Speaker.pickEngine(this, store.ttsEngine());
        if (picked == null) return "System default";
        for (android.speech.tts.TextToSpeech.EngineInfo e : Speaker.engines(this)) if (e.name.equals(picked)) return e.label + (Speaker.GOOGLE.equals(e.name) ? "" : " · not Google");
        return picked;
    }

    private void pickEngine() {
        java.util.List<Sheets.Choice> choices = new java.util.ArrayList<>();
        String current = Speaker.pickEngine(this, store.ttsEngine());
        for (android.speech.tts.TextToSpeech.EngineInfo e : Speaker.engines(this))
            choices.add(new Sheets.Choice(e.label, e.name, e.name.equals(current)));
        if (choices.isEmpty()) { Toast.makeText(this, "No text-to-speech engines installed", Toast.LENGTH_SHORT).show(); return; }
        Sheets.picker(this, "Voice engine", "Used to read replies aloud", choices, c -> { store.ttsEngine(c.subtitle); render(); });
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openAssistant() {
        try { startActivity(new Intent("android.settings.VOICE_INPUT_SETTINGS")); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
    }

    private void openVoiceSettings() {
        try { startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); }
        catch (Exception e) { openAssistant(); }
    }

    private String versionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Exception e) { return ""; }
    }

    private static String host(String endpoint) {
        try {
            java.net.URL u = new java.net.URL(endpoint);
            return u.getHost() + ":" + (u.getPort() > 0 ? u.getPort() : u.getDefaultPort()) + ("/".equals(u.getPath()) ? "" : u.getPath());
        } catch (Exception e) { return endpoint; }
    }

    private static int light(int c) {
        int r = Math.min(255, ((c >> 16) & 255) + 26), g = Math.min(255, ((c >> 8) & 255) + 26), b = Math.min(255, (c & 255) + 26);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    @Override protected void onDestroy() { super.onDestroy(); network.shutdownNow(); }

    private final class IdentityGlyph extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        IdentityGlyph() { super(SettingsActivity.this); }
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setShader(new LinearGradient(0, 0, getWidth(), getHeight(), 0xff5a9cf4, 0xff6d62c8, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, 30 * d, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1 * d);
            p.setColor(0x6699c7ff);
            c.drawCircle(cx, cy, 35 * d, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            p.setTextSize(25 * d);
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("H", cx, cy + 9 * d, p);
            p.setColor(Ui.GREEN);
            c.drawCircle(cx + 27 * d, cy + 20 * d, 4 * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            p.setColor(Ui.BAR);
            c.drawCircle(cx + 27 * d, cy + 20 * d, 5 * d, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
    @Override public void onBackPressed() { Ui.back(this); }
}
