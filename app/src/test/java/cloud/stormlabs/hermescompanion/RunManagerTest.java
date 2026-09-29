package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class RunManagerTest {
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
