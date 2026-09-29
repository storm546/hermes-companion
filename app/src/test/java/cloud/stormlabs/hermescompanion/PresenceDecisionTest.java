package cloud.stormlabs.hermescompanion;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PresenceDecisionTest {
    @Test public void firstAndRepeatedStatesDoNotRun() {
        assertFalse(PresenceDecision.shouldRun(true, -1, 0, 1_000_000));
        assertFalse(PresenceDecision.shouldRun(true, 1, 0, 1_000_000));
        assertFalse(PresenceDecision.shouldRun(false, 0, 0, 1_000_000));
    }

    @Test public void transitionRunsOnlyAfterCooldown() {
        long lastRun = 1_000_000;
        assertFalse(PresenceDecision.shouldRun(false, 1, lastRun, lastRun + 599_999));
        assertTrue(PresenceDecision.shouldRun(false, 1, lastRun, lastRun + 600_000));
        assertTrue(PresenceDecision.shouldRun(true, 0, 0, lastRun));
    }
}
