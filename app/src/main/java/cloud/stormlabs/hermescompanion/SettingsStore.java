package cloud.stormlabs.hermescompanion;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class SettingsStore {
    private static final String PREFS = "hermes_companion";
    private static final String KEY_ALIAS = "hermes_companion_api_key";
    private final SharedPreferences prefs;

    public SettingsStore(Context context) { prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    public String endpoint() { return UrlUtils.normalize(prefs.getString("endpoint", "")); }
    public void endpoint(String value) { prefs.edit().putString("endpoint", UrlUtils.normalize(value)).apply(); }
    public String sessionId() {
        String current = prefs.getString("session", "");
        if (current == null || current.isEmpty()) { current = SessionIds.normalize(""); prefs.edit().putString("session", current).apply(); }
        return current;
    }
    public void sessionId(String value) { prefs.edit().putString("session", SessionIds.normalize(value)).apply(); }
    public boolean speakReplies() { return prefs.getBoolean("speak", true); }
    public void speakReplies(boolean value) { prefs.edit().putBoolean("speak", value).apply(); }
    public boolean wakeEnabled() { return prefs.getBoolean("wake", false); }
    public void wakeEnabled(boolean value) { prefs.edit().putBoolean("wake", value).apply(); }
    public String history() { return prefs.getString("history", "[]"); }
    public void history(String value) { prefs.edit().putString("history", value).apply(); }

    /* ---- On-device assistant (voice overlay) preferences ---- */

    /** true: voice prompts go to a dedicated "Assistant" session instead of the last-open chat session. */
    public boolean assistantOwnSession() { return prefs.getBoolean("assistant_own_session", true); }
    public void assistantOwnSession(boolean value) { prefs.edit().putBoolean("assistant_own_session", value).apply(); }
    /** Cached id of that dedicated session, so it is only looked up/created once. */
    public String assistantSessionId() { return prefs.getString("assistant_session_id", ""); }
    public void assistantSessionId(String value) { prefs.edit().putString("assistant_session_id", value == null ? "" : value).apply(); }

    /** true: pass on-screen text (and, when relevant, a screenshot) from the invoking app to Hermes. */
    public boolean useScreenContext() { return prefs.getBoolean("use_screen_context", true); }
    public void useScreenContext(boolean value) { prefs.edit().putBoolean("use_screen_context", value).apply(); }

    /** true: after speaking the reply, automatically start listening again. */
    public boolean conversationMode() { return prefs.getBoolean("conversation_mode", false); }
    public void conversationMode(boolean value) { prefs.edit().putBoolean("conversation_mode", value).apply(); }

    public float speechRate() { return prefs.getFloat("speech_rate", 1.0f); }
    public void speechRate(float value) { prefs.edit().putFloat("speech_rate", value).apply(); }

    /** true: let a finished run act on the device (open links/apps, copy text, dial) without asking each time. */
    public boolean deviceActions() { return prefs.getBoolean("device_actions", true); }
    public void deviceActions(boolean value) { prefs.edit().putBoolean("device_actions", value).apply(); }

    public String apiKey() { return unseal("api_key", KEY_ALIAS); }

    public void apiKey(String value) {
        try { prefs.edit().putString("api_key", seal(Keys.clean(value), KEY_ALIAS)).apply(); }
        catch (Exception e) { throw new IllegalStateException("Could not protect API key", e); }
    }

    /* ---- Essentials (the capture lane) ----
       Its own token and its own keystore alias: a stolen/rotated Essentials token must not be
       interchangeable with the gateway key that can drive the whole agent. */
    private static final String ESS_ALIAS = "hermes_companion_essentials_token";

    public String essentialsBase() { return UrlUtils.normalize(prefs.getString("ess_base", "")); }
    public void essentialsBase(String value) {
        prefs.edit().putString("ess_base", UrlUtils.normalize(value)).apply();
    }
    public String essentialsToken() { return unseal("ess_token", ESS_ALIAS); }
    public void essentialsToken(String value) {
        try { prefs.edit().putString("ess_token", seal(Keys.clean(value), ESS_ALIAS)).apply(); }
        catch (Exception e) { throw new IllegalStateException("Could not protect the Essentials token", e); }
    }
    public boolean essentialsReady() { return !essentialsBase().isEmpty() && !essentialsToken().isEmpty(); }

    private String seal(String value, String alias) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "." +
                Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private String unseal(String prefKey, String alias) {
        try {
            String packed = prefs.getString(prefKey, "");
            if (packed == null || packed.isEmpty()) return "";
            String[] parts = packed.split("\\.", 2);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias),
                    new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception ignored) { return ""; }
    }

    private SecretKey getOrCreateKey(String alias) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
}
