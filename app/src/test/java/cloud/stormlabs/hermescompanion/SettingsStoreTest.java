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

    @Test public void unknownTypeCannotReadHermesCredentials() {
        assertEquals("endpoint.unsupported", SettingsStore.keyFor("endpoint", ""));
        assertEquals("api_key.unsupported", SettingsStore.keyFor("api_key", null));
    }

    @Test public void screenControlReminderNeedsPriorConnectionAndCurrentLoss() {
        assertFalse(SettingsStore.showScreenControlReminder(false, false, false));
        assertFalse(SettingsStore.showScreenControlReminder(false, true, false));
        assertFalse(SettingsStore.showScreenControlReminder(true, true, false));
        assertTrue(SettingsStore.showScreenControlReminder(true, false, false));
        assertFalse(SettingsStore.showScreenControlReminder(true, false, true));
    }
}
