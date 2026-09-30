package cloud.stormlabs.hermescompanion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SystemHealthTest {
    private static HubApi.Service service(String name, String state) throws Exception {
        return new HubApi.Service(new JSONObject().put("name", name).put("state", state).put("kind", "systemd"));
    }

    private static HubApi.Services ops(double diskUsed, HubApi.Service... services) throws Exception {
        JSONObject host = new JSONObject().put("hostname", "openclaw").put("cpu_pct", 10).put("mem_used_mb", 1000).put("mem_total_mb", 8000)
                .put("disk_used_gb", diskUsed).put("disk_total_gb", 100);
        return new HubApi.Services(new ArrayList<>(Arrays.asList(services)), new HubApi.Host(host));
    }

    private static final String DEGRADED_DISK = "{\"gateway_state\":\"running\",\"readiness\":{\"checks\":{"
            + "\"disk\":{\"status\":\"degraded\",\"used_percent\":92.9,\"free_bytes\":2396303360}}}}";

    @Test public void allGoodWhenNothingReportsAProblem() throws Exception {
        List<SystemHealth.Reason> r = SystemHealth.reasons(new JSONObject("{\"gateway_state\":\"running\",\"status\":\"ok\"}"), null,
                ops(40, service("hermes-gateway", "active")), null, 0);
        assertTrue(r.isEmpty());
        assertEquals("All good", SystemHealth.label(SystemHealth.overall(r)));
    }

    @Test public void unreachableHermesIsDownAndFirst() throws Exception {
        List<SystemHealth.Reason> r = SystemHealth.reasons(null, "Connection refused", ops(96), null, 0);
        assertEquals(SystemHealth.DOWN, SystemHealth.overall(r));
        assertEquals("Down", SystemHealth.label(SystemHealth.overall(r)));
        assertEquals("Hermes unreachable: Connection refused", r.get(0).text);
        assertEquals("Disk 96% full on openclaw", r.get(1).text);
        assertEquals("host", r.get(1).section);
    }

    @Test public void failedServiceNeedsAttentionAndCarriesTheService() throws Exception {
        HubApi.Service failed = service("hermes-gateway", "failed");
        List<SystemHealth.Reason> r = SystemHealth.reasons(null, null, ops(10, service("ntfy", "active"), failed), null, 0);
        assertEquals(1, r.size());
        assertEquals("Needs attention", SystemHealth.label(SystemHealth.overall(r)));
        assertEquals("hermes-gateway failed", r.get(0).text);
        assertEquals(failed, r.get(0).service);
    }

    @Test public void readinessDiskIsDroppedWhenHostMetricExists() throws Exception {
        JSONObject health = new JSONObject(DEGRADED_DISK);
        assertTrue(SystemHealth.reasons(health, null, ops(50), null, 0).isEmpty());
        List<SystemHealth.Reason> noHub = SystemHealth.reasons(health, null, null, null, 0);
        assertEquals(1, noHub.size());
        assertTrue(noHub.get(0).text.endsWith("(Hermes server)"));
    }

    @Test public void budgetAndGatewayAndPlatformReasons() throws Exception {
        JSONObject health = new JSONObject("{\"gateway_state\":\"degraded\",\"metrics_today\":{\"tokens\":1500},"
                + "\"platforms\":{\"telegram\":{\"state\":\"connected\"},\"discord\":\"disconnected\"}}");
        List<SystemHealth.Reason> r = SystemHealth.reasons(health, null, null, null, 1000);
        assertEquals(3, r.size());
        assertEquals("Gateway degraded", r.get(0).text);
        assertTrue(r.get(1).text.startsWith("Daily token budget exceeded"));
        assertEquals("platforms", r.get(2).section);
        assertEquals(SystemHealth.WARN, r.get(2).level);
    }

    @Test public void stateLevels() {
        assertEquals(SystemHealth.OK, SystemHealth.stateLevel("running"));
        assertEquals(SystemHealth.OK, SystemHealth.stateLevel(""));
        assertEquals(SystemHealth.BAD, SystemHealth.stateLevel("not_ready"));
        assertEquals(SystemHealth.BAD, SystemHealth.stateLevel("unhealthy"));
        assertEquals(SystemHealth.DOWN, SystemHealth.stateLevel("stopped"));
        assertEquals(SystemHealth.BAD, SystemHealth.serviceLevel("inactive"));
        assertEquals(SystemHealth.WARN, SystemHealth.serviceLevel("activating"));
        assertEquals(SystemHealth.OK, SystemHealth.serviceLevel("running"));
    }

    @Test public void servicesSortFailedFirstThenByName() throws Exception {
        List<HubApi.Service> sorted = SystemHealth.sortServices(Arrays.asList(
                service("b", "active"), service("z", "failed"), service("a", "active"), service("m", "activating")));
        assertEquals("z", sorted.get(0).name);
        assertEquals("m", sorted.get(1).name);
        assertEquals("a", sorted.get(2).name);
        assertEquals("b", sorted.get(3).name);
    }

    @Test public void meterThresholdsAndFormatting() throws Exception {
        assertEquals(0, HostThresholds.percent(79.9));
        assertEquals(1, HostThresholds.percent(80));
        assertEquals(2, HostThresholds.percent(90));
        assertEquals("2d 3h", SystemHealth.uptime(2 * 86400 + 3 * 3600 + 59));
        assertEquals("45m", SystemHealth.uptime(45 * 60));
        assertTrue(Double.isNaN(SystemHealth.cost(new JSONObject())));
        assertEquals(1.25, SystemHealth.cost(new JSONObject().put("cost_usd", 1.25)), 1e-9);
        assertFalse(SystemHealth.reasons(null, null, ops(85), null, 0).isEmpty());
    }

    @Test public void dockerStatesAreClassified() {
        org.junit.Assert.assertEquals(SystemHealth.OK, SystemHealth.serviceLevel("Up 4 days"));
        org.junit.Assert.assertEquals(SystemHealth.OK, SystemHealth.serviceLevel("Up 4 days (healthy)"));
        org.junit.Assert.assertEquals(SystemHealth.BAD, SystemHealth.serviceLevel("Up 2 hours (unhealthy)"));
        org.junit.Assert.assertEquals(SystemHealth.WARN, SystemHealth.serviceLevel("Up 5 seconds (health: starting)"));
        org.junit.Assert.assertEquals(SystemHealth.WARN, SystemHealth.serviceLevel("Created"));
        org.junit.Assert.assertEquals(SystemHealth.WARN, SystemHealth.serviceLevel("Exited (0) 3 days ago"));
        org.junit.Assert.assertEquals(SystemHealth.BAD, SystemHealth.serviceLevel("Exited (137) 4 days ago"));
        org.junit.Assert.assertEquals(SystemHealth.OK, SystemHealth.serviceLevel("active"));
    }
}
