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
        Capabilities c = new Capabilities(false, false, true, false, false, true, true, false, false, false, false, false);
        assertFalse(c.allowsCommand("jobs"));
        assertFalse(c.allowsCommand("skills"));
        assertFalse(c.allowsCommand("steer"));
        assertFalse(c.allowsCommand("model"));
        assertFalse(c.allowsCommand("fork"));
        assertFalse(c.allowsCommand("delete"));
        assertFalse(c.allowsCommand("server"));
        assertTrue(c.allowsCommand("tools"));
        assertTrue(c.allowsCommand("new"));
    }

    @Test public void claudeCodeFactorySelectsBridge() {
        AgentBackend backend = Backends.create("Claude Code", "http://localhost", "key", "session");
        assertTrue(backend instanceof ClaudeBridgeApi);
    }

    @Test public void claudeCodeCapabilitiesAreAllFalse() {
        Capabilities c = new ClaudeBridgeApi("http://localhost", "key", "session").capabilitiesForUi();
        assertFalse(c.jobs); assertFalse(c.skills); assertFalse(c.toolsets); assertFalse(c.approvals);
        assertFalse(c.steer); assertFalse(c.reasoning); assertFalse(c.sessionSearch);
        assertFalse(c.images); assertFalse(c.hub); assertFalse(c.models);
        assertFalse(c.forks); assertFalse(c.deletes);
    }

    @Test public void claudeCodeUnsupportedCallsFailLocally() {
        ClaudeBridgeApi bridge = new ClaudeBridgeApi("http://localhost", "key", "session");
        try { bridge.skillList(); fail("expected UnsupportedOperationException"); }
        catch (UnsupportedOperationException expected) {}
        catch (Exception e) { fail("expected UnsupportedOperationException, got " + e); }

        assertFalse(bridge.pauseJob("job-1").ok);
        assertFalse(bridge.steerRun("run-1", "hi").ok);
        assertFalse(bridge.approveRun("run-1", "once", null).ok);
        assertFalse(bridge.setSessionModel("session-1", "anthropic", "claude").ok);
        assertFalse(bridge.deleteSession("session-1").ok);
    }

    @Test public void hermesFactoryUnaffectedByClaudeBridge() {
        AgentBackend backend = Backends.create("Hermes", "http://localhost", "key", "session");
        assertFalse(backend instanceof ClaudeBridgeApi);
        assertTrue(backend instanceof HermesApi);
    }
}
