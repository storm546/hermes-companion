package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.*;
import org.junit.Test;

public class BackendsTest {
    @Test public void hermesFactoryKeepsAllFeatures() {
        AgentBackend backend = Backends.create("Hermes", "http://localhost", "key", "session");
        assertTrue(backend instanceof HermesApi);
        Capabilities c = backend.capabilitiesForUi();
        assertTrue(c.jobs && c.skills && c.toolsets && c.approvals && c.steer && c.reasoning
                && c.sessionSearch && c.images && c.hub);
    }

    @Test public void commandGateFollowsCapabilities() {
        Capabilities c = new Capabilities(false, false, true, false, false, true, true, false, false);
        assertFalse(c.allowsCommand("jobs"));
        assertFalse(c.allowsCommand("skills"));
        assertFalse(c.allowsCommand("steer"));
        assertFalse(c.allowsCommand("server"));
        assertTrue(c.allowsCommand("tools"));
        assertTrue(c.allowsCommand("new"));
    }
}
