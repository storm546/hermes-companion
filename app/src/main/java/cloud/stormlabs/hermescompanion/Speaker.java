package cloud.stormlabs.hermescompanion;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.List;
import java.util.Locale;

/**
 * Text-to-speech that stays off Google: it binds the engine chosen in Settings, or else the first
 * installed engine that is not Google's (Samsung TTS on Galaxy phones), and only falls back to the
 * system default when nothing else exists.
 */
final class Speaker {
    interface Done { void onDone(String utteranceId); }

    static final String GOOGLE = "com.google.android.tts";
    private TextToSpeech tts;
    private volatile boolean ready;
    private volatile boolean failed, closed;
    private final SettingsStore store;
    private Done done;
    private String pendingText, pendingId;

    Speaker(Context c, SettingsStore store) {
        this.store = store;
        Context app = c.getApplicationContext();
        String engine = pickEngine(app, store.ttsEngine());
        TextToSpeech.OnInitListener init = status -> {
            if (closed) return;
            if (status != TextToSpeech.SUCCESS) {
                failed = true;
                if (pendingText != null) { String id = pendingId; pendingText = null; if (done != null) done.onDone(id); }
                return;
            }
            ready = true;
            try { tts.setLanguage(Locale.getDefault()); } catch (Throwable ignored) {}
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                public void onStart(String id) { WakeWordService.speaking(true); }
                public void onError(String id) { WakeWordService.speaking(false); if (done != null) done.onDone(id); }
                public void onDone(String id) { WakeWordService.speaking(false); if (done != null) done.onDone(id); }
                @Override public void onStop(String id, boolean interrupted) { WakeWordService.speaking(false); }
            });
            if (pendingText != null) { speak(pendingText, pendingId); pendingText = null; }
        };
        tts = engine == null ? new TextToSpeech(app, init) : new TextToSpeech(app, init, engine);
    }

    /** Preferred engine if installed, else the first non-Google engine, else null (system default). */
    static String pickEngine(Context c, String preferred) {
        List<TextToSpeech.EngineInfo> engines = engines(c);
        if (preferred != null && !preferred.isEmpty()) for (TextToSpeech.EngineInfo e : engines) if (e.name.equals(preferred)) return preferred;
        for (TextToSpeech.EngineInfo e : engines) if (!GOOGLE.equals(e.name)) return e.name;
        return null;
    }

    /** Installed engines, found by package query so no engine (Google's included) gets bound just to list them. */
    static List<TextToSpeech.EngineInfo> engines(Context c) {
        List<TextToSpeech.EngineInfo> out = new java.util.ArrayList<>();
        android.content.pm.PackageManager pm = c.getPackageManager();
        for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(new android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)) {
            if (ri.serviceInfo == null) continue;
            TextToSpeech.EngineInfo e = new TextToSpeech.EngineInfo();
            e.name = ri.serviceInfo.packageName;
            e.label = String.valueOf(ri.loadLabel(pm));
            e.icon = ri.getIconResource();
            out.add(e);
        }
        return out;
    }

    void onDone(Done d) { done = d; }
    boolean ready() { return ready; }

    void speak(String text, String utteranceId) {
        if (text == null || text.trim().isEmpty() || failed) { if (done != null) done.onDone(utteranceId); return; }
        if (!ready) { pendingText = text; pendingId = utteranceId; return; }
        try {
            tts.setSpeechRate(store.speechRate());
            if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) != TextToSpeech.SUCCESS && done != null) done.onDone(utteranceId);
        } catch (Throwable t) { if (done != null) done.onDone(utteranceId); }
    }

    void stop() { pendingText = null; WakeWordService.speaking(false); try { if (tts != null) tts.stop(); } catch (Throwable ignored) {} }
    boolean speaking() { try { return tts != null && tts.isSpeaking(); } catch (Throwable t) { return false; } }
    void shutdown() { closed = true; pendingText = null; WakeWordService.speaking(false); try { if (tts != null) tts.shutdown(); } catch (Throwable ignored) {} tts = null; ready = false; }
}
