package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HermesVoiceSessionTest {
    @Test public void stopCommandNormalizesCasePunctuationAndWakeWord() {
        assertEquals("thats enough", HermesVoiceSession.normalizeStopCommand("Hermes, that's enough!"));
        for (String text : new String[] {"STOP!", "cancel", "Hermes, stop it.", "hermes cancel it", "That's enough"})
            assertTrue(text, HermesVoiceSession.isAgentStopCommand(text));
        for (String text : new String[] {"stopwatch", "stop the timer", "Hermes, what time is it?", null})
            assertFalse(String.valueOf(text), HermesVoiceSession.isAgentStopCommand(text));
    }
}
