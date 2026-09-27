package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.*;
import org.junit.Test;

public class SettingsStoreTest {
    @Test public void hermesKeepsLegacyKey() {
        assertEquals("endpoint", SettingsStore.keyFor("endpoint", "Hermes"));
        assertEquals("api_key", SettingsStore.keyFor("api_key", "Hermes"));
        assertEquals("session", SettingsStore.keyFor("session", "Hermes"));
    }

    @Test public void claudeCodeGetsSuffixedKey() {
        assertEquals("endpoint.claude_code", SettingsStore.keyFor("endpoint", "Claude Code"));
        assertEquals("api_key.claude_code", SettingsStore.keyFor("api_key", "Claude Code"));
        assertEquals("session.claude_code", SettingsStore.keyFor("session", "Claude Code"));
    }

    @Test public void unknownTypeFallsBackToLegacyKey() {
        assertEquals("endpoint", SettingsStore.keyFor("endpoint", ""));
        assertEquals("endpoint", SettingsStore.keyFor("endpoint", null));
    }
}
