package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class PhoneAgentTest {
    @Test public void stopReasonPrioritizesUserStopThenPauseThenDone() {
        assertEquals(PhoneAgent.StopReason.STOPPED, PhoneAgent.stopReason(true, true, true, 0, 25, true));
        assertEquals(PhoneAgent.StopReason.PAUSED, PhoneAgent.stopReason(true, false, true, 0, 25, true));
        assertEquals(PhoneAgent.StopReason.DONE, PhoneAgent.stopReason(false, false, false, 0, 25, false));
        assertEquals(PhoneAgent.StopReason.STUCK, PhoneAgent.stopReason(true, false, false, 0, 25, true));
        assertEquals(PhoneAgent.StopReason.CAP, PhoneAgent.stopReason(true, false, false, 25, 25, false));
        assertEquals(PhoneAgent.StopReason.NONE, PhoneAgent.stopReason(true, false, false, 24, 25, false));
    }

    @Test public void followUpMessageListsOutcomesThenScreen() throws Exception {
        DeviceActions.Action tap = new DeviceActions.Action("tap", new JSONObject().put("target", "Timer"));
        List<DeviceActionRunner.Outcome> outcomes = Arrays.asList(
                new DeviceActionRunner.Outcome(tap, true, "Tap Timer · Tapped Timer"),
                new DeviceActionRunner.Outcome(tap, false, "Tap Timer — Target not found: Timer"));
        String msg = PhoneAgent.followUpMessage(2, outcomes, "App: com.android.deskclock\n- text=Timer clickable\n");
        assertTrue(msg.startsWith(DeviceActionRunner.RESULTS_PREFIX + " step 2\n"));
        assertTrue(msg.contains("✓ Tap Timer · Tapped Timer"));
        assertTrue(msg.contains("✕ Tap Timer — Target not found: Timer"));
        assertTrue(msg.endsWith("App: com.android.deskclock\n- text=Timer clickable\n"));
    }

    @Test public void followUpMessageWithNoOutcomesStillHasScreen() {
        String msg = PhoneAgent.followUpMessage(1, Collections.<DeviceActionRunner.Outcome>emptyList(), "App: x\n");
        assertEquals(DeviceActionRunner.RESULTS_PREFIX + " step 1\n\nApp: x\n", msg);
    }

    @Test public void settleWatcherWaitsForStableText() {
        PhoneAgent.SettleWatcher w = new PhoneAgent.SettleWatcher();
        assertFalse(w.sample(0, "loading"));
        assertFalse(w.sample(100, "loading")); // 100ms stable, not yet 300ms
        assertFalse(w.sample(250, "loaded"));   // changed, resets the stable clock
        assertFalse(w.sample(400, "loaded"));   // 150ms since change
        assertTrue(w.sample(560, "loaded"));    // 310ms since change: settled
    }

    @Test public void settleWatcherGivesUpAtMaxWait() {
        PhoneAgent.SettleWatcher w = new PhoneAgent.SettleWatcher();
        assertFalse(w.sample(0, "a"));
        assertFalse(w.sample(500, "b"));
        assertFalse(w.sample(1000, "c"));
        assertFalse(w.sample(1900, "d"));
        assertTrue(w.sample(2100, "e")); // 2100ms since start >= MAX_MS even though still changing
    }

    @Test public void stuckDetectorFiresOnThirdRepeat() {
        PhoneAgent.StuckDetector d = new PhoneAgent.StuckDetector();
        assertFalse(d.sample("App: x\n- text=Retry"));
        assertFalse(d.sample("App: x\n- text=Retry"));
        assertTrue(d.sample("App: x\n- text=Retry"));
    }

    @Test public void stuckDetectorResetsOnProgress() {
        PhoneAgent.StuckDetector d = new PhoneAgent.StuckDetector();
        assertFalse(d.sample("screen A"));
        assertFalse(d.sample("screen A"));
        assertFalse(d.sample("screen B")); // progress: counter resets
        assertFalse(d.sample("screen B"));
        assertTrue(d.sample("screen B"));
    }

    @Test public void looksLikeImageRejectionMatchesCommonPhrasing() {
        assertTrue(PhoneAgent.looksLikeImageRejection("This model does not support images"));
        assertTrue(PhoneAgent.looksLikeImageRejection("Vision is not enabled for this model"));
        assertTrue(PhoneAgent.looksLikeImageRejection("multimodal input is not supported"));
        assertFalse(PhoneAgent.looksLikeImageRejection("The server timed out"));
        assertFalse(PhoneAgent.looksLikeImageRejection(null));
    }

    @Test public void shouldStartRequiresScreenStepOrOpenApp() throws Exception {
        RunManager.LiveRun run = new RunManager.LiveRun(null, "profile", "session-1", "Hermes", "do the thing", false);
        run.pendingActions.add(new DeviceActions.Action("set_timer", new JSONObject().put("seconds", 60)));
        // HermesAccessibilityService.enabled() is false off-device, so shouldStart stays false regardless of actions.
        assertFalse(PhoneAgent.shouldStart(run));
        run.pendingActions.add(new DeviceActions.Action("open_app", new JSONObject().put("name", "Clock")));
        assertFalse(PhoneAgent.shouldStart(run));
    }
}
