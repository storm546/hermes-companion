package cloud.stormlabs.hermescompanion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Client for the hermes-hub companion service: push registration, the event feed, job outputs,
 * file uploads, cross-session search and host/service ops. Mirrors {@link HermesApi}'s plumbing
 * (open/read/errorText/friendly) so both clients fail the same readable way.
 */
public final class HubApi {
    public static final class Event {
        public final long id;
        public final double ts;
        public final String type, title, body, priority, sessionId, jobId, url;
        Event(JSONObject o) {
            id = o.optLong("id", 0);
            ts = o.optDouble("ts", 0);
            type = HermesApi.clean(o.optString("type", ""));
            title = HermesApi.clean(o.optString("title", ""));
            body = HermesApi.clean(o.optString("body", ""));
            priority = HermesApi.clean(o.optString("priority", ""));
            sessionId = HermesApi.clean(o.optString("session_id", ""));
            jobId = HermesApi.clean(o.optString("job_id", ""));
            url = HermesApi.clean(o.optString("url", ""));
        }
    }

    public static final class JobOutput {
        public final double ts;
        public final String name, text;
        JobOutput(JSONObject o) {
            ts = o.optDouble("ts", 0);
            name = HermesApi.clean(o.optString("name", ""));
            text = HermesApi.clean(o.optString("text", ""));
        }
    }

    public static final class SearchResult {
        public final String sessionId, title, messageId, role, snippet;
        public final double ts;
        SearchResult(JSONObject o) {
            sessionId = HermesApi.clean(o.optString("session_id", ""));
            title = HermesApi.clean(o.optString("title", ""));
            messageId = HermesApi.clean(o.optString("message_id", ""));
            role = HermesApi.clean(o.optString("role", ""));
            snippet = HermesApi.clean(o.optString("snippet", ""));
            ts = o.optDouble("ts", 0);
        }
    }

    public static final class Service {
        public final String name, kind, state, sub, since, description;
        Service(JSONObject o) {
            name = HermesApi.clean(o.optString("name", ""));
            kind = HermesApi.clean(o.optString("kind", ""));
            state = HermesApi.clean(o.optString("state", ""));
            sub = HermesApi.clean(o.optString("sub", ""));
            since = HermesApi.clean(o.optString("since", ""));
            description = HermesApi.clean(o.optString("description", ""));
        }
    }

    public static final class Host {
        public final double cpuPct, load1, diskUsedGb, diskTotalGb;
        public final long memUsedMb, memTotalMb, uptimeS;
        public final int cores;
        public final String hostname;
        Host(JSONObject o) {
            cpuPct = o.optDouble("cpu_pct", 0);
            load1 = o.optDouble("load1", 0);
            memUsedMb = o.optLong("mem_used_mb", 0);
            memTotalMb = o.optLong("mem_total_mb", 0);
            diskUsedGb = o.optDouble("disk_used_gb", 0);
            diskTotalGb = o.optDouble("disk_total_gb", 0);
            uptimeS = o.optLong("uptime_s", 0);
            cores = o.optInt("cpu_cores", o.optInt("cores", 0));
            hostname = o.optString("hostname", o.optString("name", "host"));
        }
    }

    public static final class Services {
        public final List<Service> services;
        public final Host host;
        Services(List<Service> services, Host host) { this.services = services; this.host = host; }
    }

    private final String base, key;
    public HubApi(String base, String key) {
        this.base = UrlUtils.normalize(base);
        this.key = key == null ? "" : key.trim();
    }

    public HermesApi.Result health() {
        try {
            JSONObject o = requestJson("GET", "/health", null);
            return HermesApi.Result.ok(o.optBoolean("ok", false) ? "Hub online · v" + o.optString("version", "?") : "Hub replied without ok");
        } catch (Exception e) { return HermesApi.Result.error(HermesApi.friendly(e)); }
    }

    public void registerPush(String endpoint) throws Exception {
        requestJson("POST", "/push/register", new JSONObject().put("endpoint", endpoint));
    }

    /** Returns the new event's id. */
    public long notify(String title, String body, String type, String priority, String sessionId, String jobId, String url) throws Exception {
        JSONObject req = new JSONObject().put("title", title == null ? "" : title).put("body", body == null ? "" : body)
                .put("type", type == null || type.isEmpty() ? "info" : type);
        if (priority != null && !priority.isEmpty()) req.put("priority", priority);
        if (sessionId != null && !sessionId.isEmpty()) req.put("session_id", sessionId);
        if (jobId != null && !jobId.isEmpty()) req.put("job_id", jobId);
        if (url != null && !url.isEmpty()) req.put("url", url);
        return requestJson("POST", "/notify", req).optLong("id", 0);
    }

    /** Hermes profiles this server serves at /p/&lt;name&gt;, each with its own key (main key only). */
    /** {url, token} for one-tap Essentials setup (hub /essentials/config, main key only). */
    public String[] essentialsConfig() throws Exception {
        JSONObject o = requestJson("GET", "/essentials/config", null);
        return new String[]{o.optString("url", ""), o.optString("token", "")};
    }

    public List<String[]> serverProfiles() throws Exception {
        JSONArray arr = requestJson("GET", "/profiles", null).optJSONArray("profiles");
        List<String[]> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !o.optString("name").isEmpty() && !o.optString("key").isEmpty()) out.add(new String[]{o.optString("name"), o.optString("key")});
        }
        return out;
    }

    public List<Event> events(long since, int limit) throws Exception {
        JSONObject root = requestJson("GET", "/events?since=" + since + "&limit=" + limit, null);
        JSONArray arr = root.optJSONArray("events");
        List<Event> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) { JSONObject o = arr.optJSONObject(i); if (o != null) out.add(new Event(o)); }
        return out;
    }

    public List<JobOutput> jobOutputs(String jobId, int limit) throws Exception {
        JSONObject root = requestJson("GET", "/jobs/" + path(jobId) + "/outputs?limit=" + limit, null);
        JSONArray arr = root.optJSONArray("outputs");
        List<JobOutput> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) { JSONObject o = arr.optJSONObject(i); if (o != null) out.add(new JobOutput(o)); }
        return out;
    }

    /** Raw-body upload; returns the server-side path. */
    public String uploadFile(String filename, String contentType, byte[] data) throws Exception {
        HttpURLConnection c = open("POST", "/files");
        c.setRequestProperty("Content-Type", contentType == null || contentType.isEmpty() ? "application/octet-stream" : contentType);
        c.setRequestProperty("X-Filename", filename == null || filename.isEmpty() ? "file" : filename);
        c.setDoOutput(true);
        try (OutputStream out = c.getOutputStream()) { out.write(data); }
        int code = c.getResponseCode();
        String body = read(c, code);
        c.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException(HermesApi.errorText(code, body));
        return new JSONObject(body).optString("path", "");
    }

    public List<SearchResult> search(String q, int limit) throws Exception {
        JSONObject root = requestJson("GET", "/search?q=" + URLEncoder.encode(q == null ? "" : q, StandardCharsets.UTF_8.name()) + "&limit=" + limit, null);
        JSONArray arr = root.optJSONArray("results");
        List<SearchResult> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) { JSONObject o = arr.optJSONObject(i); if (o != null) out.add(new SearchResult(o)); }
        return out;
    }

    public Services opsServices() throws Exception {
        JSONObject root = requestJson("GET", "/ops/services", null);
        JSONArray arr = root.optJSONArray("services");
        List<Service> services = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) { JSONObject o = arr.optJSONObject(i); if (o != null) services.add(new Service(o)); }
        JSONObject host = root.optJSONObject("host");
        return new Services(services, new Host(host == null ? new JSONObject() : host));
    }

    public List<String> opsLogs(String name, int lines) throws Exception {
        JSONObject root = requestJson("GET", "/ops/logs?name=" + URLEncoder.encode(name == null ? "" : name, StandardCharsets.UTF_8.name()) + "&lines=" + lines, null);
        JSONArray arr = root.optJSONArray("lines");
        List<String> out = new ArrayList<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i, ""));
        return out;
    }

    /** Returns the service's new state. */
    public String opsRestart(String name) throws Exception {
        return requestJson("POST", "/ops/restart", new JSONObject().put("name", name)).optString("state", "");
    }

    private JSONObject requestJson(String method, String endpoint, JSONObject body) throws Exception {
        HttpURLConnection c = open(method, endpoint);
        if (body != null) { byte[] data = body.toString().getBytes(StandardCharsets.UTF_8); try (OutputStream out = c.getOutputStream()) { out.write(data); } }
        int code = c.getResponseCode();
        String response = read(c, code);
        c.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException(HermesApi.errorText(code, response));
        String trim = response.trim();
        return trim.isEmpty() ? new JSONObject() : new JSONObject(trim);
    }

    private HttpURLConnection open(String method, String endpoint) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(UrlUtils.endpoint(base, endpoint)).openConnection();
        c.setRequestMethod(method); c.setConnectTimeout(15_000); c.setReadTimeout(60_000); c.setDoInput(true);
        c.setRequestProperty("Accept", "application/json"); c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setRequestProperty("User-Agent", "Hermes-Companion-Android/7");
        if ("POST".equals(method)) c.setDoOutput(true);
        return c;
    }

    private static String path(String raw) {
        try { return URLEncoder.encode(raw, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (Exception e) { return raw; }
    }

    private static String read(HttpURLConnection c, int code) throws Exception {
        InputStream stream = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (stream == null) return "";
        StringBuilder b = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null && b.length() < 4_000_000) b.append(line).append('\n');
        }
        return b.toString();
    }

    /** Derives the default hub URL from a Hermes API endpoint: same host, fixed port 8791. */
    static String defaultFor(String hermesEndpoint) {
        try { URL u = new URL(UrlUtils.normalize(hermesEndpoint)); return "http://" + u.getHost() + ":8791"; /* hub serves plain http only (LAN/tailnet); https needs a custom Hub URL */ }
        catch (Exception e) { return ""; }
    }
}
