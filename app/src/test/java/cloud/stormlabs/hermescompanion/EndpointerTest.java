package cloud.stormlabs.hermescompanion;

import org.junit.Test;
import static org.junit.Assert.*;

public class EndpointerTest {
    private static final int FRAME = 800; // 50 ms at 16 kHz

    private static short[] tone(int amplitude) {
        short[] s = new short[FRAME];
        for (int i = 0; i < FRAME; i++) s[i] = (short) (amplitude * Math.sin(i * 0.3));
        return s;
    }

    /** Feeds frames until done; returns elapsed ms, or -1 if it never finished. */
    private static int run(VoiceRecorder.Endpointer ep, short[][] script, int maxFrames) {
        for (int f = 0; f < maxFrames; f++) if (ep.feed(script[Math.min(f, script.length - 1)], FRAME)) return (f + 1) * 50;
        return -1;
    }

    @Test public void silenceAloneEndsAfterNoSpeechWindow() {
        VoiceRecorder.Endpointer ep = new VoiceRecorder.Endpointer(1300, 6000);
        int ms = run(ep, new short[][]{tone(50)}, 400);
        assertFalse(ep.speech);
        assertTrue("ended at " + ms, ms > 6000 && ms <= 6100);
    }

    @Test public void speechThenSilenceEndsAfterSilenceWindow() {
        VoiceRecorder.Endpointer ep = new VoiceRecorder.Endpointer(1300, 6000);
        short[][] script = new short[60][];
        for (int i = 0; i < 60; i++) script[i] = i < 10 ? tone(50) : i < 30 ? tone(8000) : tone(50);
        int ms = run(ep, script, 400);
        assertTrue(ep.speech);
        assertTrue("ended at " + ms, ms > 1500 + 1300 && ms <= 1500 + 1400);
    }

    @Test public void seededFloorCountsSpeechFromTheFirstFrame() {
        // Right after the wake word there is no quiet lead-in to learn the room from.
        VoiceRecorder.Endpointer ep = new VoiceRecorder.Endpointer(1300, 6000, 40);
        ep.feed(tone(4000), FRAME);
        assertTrue(ep.speech);
    }

    @Test public void wakeKeywordsAreWellFormed() {
        int wake = 0;
        for (String line : WakeWordService.KEYWORDS.split("\n")) {
            assertTrue(line, line.matches("(▁?[A-Z]+ )+@(HERMES|DECOY)"));
            if (line.endsWith("@" + WakeWordService.WAKE)) wake++;
        }
        assertTrue(wake >= 1);
    }

    @Test public void wakeWordIsStrippedFromCommandTranscripts() {
        assertEquals("what time is it?", WakeWordService.stripWake("Hermes, what time is it?"));
        assertEquals("what time is it?", WakeWordService.stripWake(" Hey Hermès what time is it?"));
        assertEquals("lights off", WakeWordService.stripWake("s, lights off".replaceFirst("^s, ", "Herms, ")));
        assertEquals("", WakeWordService.stripWake("Hermes."));
    }

    @Test public void ordinaryFirstWordsSurvive() {
        assertEquals("Harm reduction tips", WakeWordService.stripWake("Harm reduction tips"));
        assertEquals("Ham sandwich recipe", WakeWordService.stripWake("Ham sandwich recipe"));
        assertEquals("Hermits live alone", WakeWordService.stripWake("Hermits live alone"));
        assertEquals("What time is it?", WakeWordService.stripWake("What time is it?"));
    }
}
