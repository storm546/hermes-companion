package cloud.stormlabs.hermescompanion;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The hermes-hub wire protocol: push, events, job outputs, files, search and ops. */
public class HubApiTest {
    private StubServer server;

    @Before public void start() throws Exception { server = new StubServer(); }
    @After public void stop() throws Exception { server.close(); }

    private HubApi api() { return new HubApi(server.base(), "k"); }

    @Test public void healthReportsVersion() throws Exception {
        server.json("GET /health", 200, "{\"ok\":true,\"version\":\"1\"}");
        HermesApi.Result r = api().health();
        assertTrue(r.text, r.ok);
        assertTrue(r.text, r.text.contains("v1"));
        assertEquals("Bearer k", server.seen.get(0).headers.get("authorization"));
    }

    @Test public void registerPushSendsEndpoint() throws Exception {
        server.json("POST /push/register", 200, "{\"ok\":true}");
        api().registerPush("https://ntfy.sh/abc123");
        JSONObject body = new JSONObject(server.seen.get(0).body);
        assertEquals("https://ntfy.sh/abc123", body.getString("endpoint"));
    }

    @Test public void notifyPostsFieldsAndReturnsId() throws Exception {
        server.json("POST /notify", 200, "{\"ok\":true,\"id\":42}");
        long id = api().notify("Title", "Body", "job", "5", "sess1", "job1", "https://x");
        assertEquals(42, id);
        JSONObject body = new JSONObject(server.seen.get(0).body);
        assertEquals("Title", body.getString("title"));
        assertEquals("job", body.getString("type"));
        assertEquals("5", body.getString("priority"));
        assertEquals("sess1", body.getString("session_id"));
        assertEquals("job1", body.getString("job_id"));
        assertEquals("https://x", body.getString("url"));
    }

    @Test public void eventsParsesEveryField() throws Exception {
        server.json("GET /events", 200, "{\"events\":[{\"id\":7,\"ts\":123.5,\"type\":\"alert\",\"title\":\"t\",\"body\":\"b\",\"priority\":\"5\",\"session_id\":\"s\",\"job_id\":\"j\",\"url\":\"u\"}]}");
        List<HubApi.Event> events = api().events(3, 50);
        assertEquals(1, events.size());
        HubApi.Event e = events.get(0);
        assertEquals(7, e.id);
        assertEquals("alert", e.type);
        assertEquals("t", e.title);
        assertEquals("b", e.body);
        assertEquals("5", e.priority);
        assertEquals("s", e.sessionId);
        assertEquals("j", e.jobId);
        assertEquals("u", e.url);
        assertEquals("since=3&limit=50", server.seen.get(0).query);
    }

    @Test public void jobOutputsRoundTrip() throws Exception {
        server.json("GET /jobs/job1/outputs", 200, "{\"outputs\":[{\"ts\":1,\"name\":\"n\",\"text\":\"hello\"}]}");
        List<HubApi.JobOutput> out = api().jobOutputs("job1", 10);
        assertEquals(1, out.size());
        assertEquals("n", out.get(0).name);
        assertEquals("hello", out.get(0).text);
    }

    @Test public void uploadFileSendsHeadersAndBody() throws Exception {
        server.json("POST /files", 200, "{\"ok\":true,\"path\":\"/data/x.txt\"}");
        String path = api().uploadFile("x.txt", "text/plain", "hi".getBytes(StandardCharsets.UTF_8));
        assertEquals("/data/x.txt", path);
        StubServer.Request req = server.seen.get(0);
        assertEquals("x.txt", req.headers.get("x-filename"));
        assertEquals("text/plain", req.headers.get("content-type"));
        assertEquals("hi", req.body);
    }

    @Test public void searchParsesResultsAndEncodesQuery() throws Exception {
        server.json("GET /search", 200, "{\"results\":[{\"session_id\":\"s\",\"title\":\"t\",\"message_id\":\"m\",\"role\":\"user\",\"snippet\":\"hey there\",\"ts\":9}]}");
        List<HubApi.SearchResult> results = api().search("hey there", 30);
        assertEquals(1, results.size());
        assertEquals("hey there", results.get(0).snippet);
        assertTrue(server.seen.get(0).query, server.seen.get(0).query.contains("q=hey"));
    }

    @Test public void opsServicesParsesServicesAndHost() throws Exception {
        server.json("GET /ops/services", 200, "{\"services\":[{\"name\":\"gateway\",\"kind\":\"systemd\",\"state\":\"running\",\"sub\":\"running\",\"since\":\"1h\",\"description\":\"d\"}],"
                + "\"host\":{\"cpu_pct\":12.5,\"load1\":0.4,\"mem_used_mb\":100,\"mem_total_mb\":200,\"disk_used_gb\":1.5,\"disk_total_gb\":10,\"uptime_s\":3600}}");
        HubApi.Services s = api().opsServices();
        assertEquals(1, s.services.size());
        assertEquals("gateway", s.services.get(0).name);
        assertEquals("running", s.services.get(0).state);
        assertEquals(12.5, s.host.cpuPct, 0.001);
        assertEquals(200, s.host.memTotalMb);
    }

    @Test public void opsLogsAndRestart() throws Exception {
        server.json("GET /ops/logs", 200, "{\"lines\":[\"a\",\"b\"]}");
        assertEquals(2, api().opsLogs("gateway", 200).size());
        server.json("POST /ops/restart", 200, "{\"ok\":true,\"state\":\"running\"}");
        assertEquals("running", api().opsRestart("gateway"));
        JSONObject body = new JSONObject(server.seen.get(server.seen.size() - 1).body);
        assertEquals("gateway", body.getString("name"));
    }

    @Test public void httpErrorIsReadable() throws Exception {
        server.json("GET /health", 401, "{\"error\":{\"message\":\"Invalid API key\"}}");
        HermesApi.Result r = api().health();
        assertTrue(r.text, r.text.contains("Invalid API key"));
    }

    @Test public void defaultHubUrlDerivesHostAndFixedPort() {
        assertEquals("http://hermes.local:8791", HubApi.defaultFor("http://hermes.local:8420"));
        assertEquals("https://hermes.local:8791", HubApi.defaultFor("https://hermes.local:8420/p/worker"));
    }
}
