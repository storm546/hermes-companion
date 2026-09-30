package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class RunManagerTest {
    @Test public void sessionIdentityIncludesTheOriginProfile() {
        RunManager.LiveRun run = new RunManager.LiveRun(null, "main", "same-session", "Hermes", "text", false);
        org.junit.Assert.assertTrue(run.belongsTo("main", "same-session"));
        org.junit.Assert.assertFalse(run.belongsTo("other", "same-session"));
        org.junit.Assert.assertFalse(run.belongsTo("main", "other-session"));
        org.junit.Assert.assertNotEquals(RunManager.runKey("main", "same-session"), RunManager.runKey("other", "same-session"));
        org.junit.Assert.assertNotEquals(RunManager.runKey("ab", "c"), RunManager.runKey("a", "bc"));
    }

    @Test public void liveRunKeepsOriginalRetryInput() {
        Object payload = new Object();
        RunManager.LiveRun run = new RunManager.LiveRun(null, "profile", "session", "Hermes",
                "📷 1 image", false, payload, "device context");

        assertEquals("📷 1 image", run.userText);
        assertSame(payload, run.payload);
        assertEquals("device context", run.systemMessage);
    }

    @Test public void olderLiveRunHasNoOriginalRetryInput() {
        RunManager.LiveRun run = new RunManager.LiveRun(null, "profile", "session", "Hermes", "text", false);

        assertNull(run.payload);
        assertNull(run.systemMessage);
    }
}
