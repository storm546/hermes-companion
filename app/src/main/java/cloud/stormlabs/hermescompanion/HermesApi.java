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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class HermesApi {
    public static final class Message {
        public final long id;
        public final String role, content, toolName;
        public final double timestamp;
        public final List<ToolCall> toolCalls = new ArrayList<>();
        public boolean pairedToolResult;
        public Message(String role, String content) { this(0, role, content, null, 0); }
        public Message(long id, String role, String content, String toolName, double timestamp) {
            this.id = id; this.role = role; this.content = content == null ? "" : content;
            this.toolName = toolName; this.timestamp = timestamp;
        }
    }

    public static final class ToolCall {
        public final String id, name, arguments;
        public String result = "", status = "running";
        public long resultMessageId;
        ToolCall(String id, String name, String arguments) {
            this.id = id == null ? "" : id;
            this.name = name == null || name.isEmpty() ? "tool" : name;
            this.arguments = arguments == null ? "{}" : arguments;
        }
        public String summary() {
            try {
                JSONObject o = new JSONObject(arguments);
                for (String k : new String[]{"command", "query", "path", "url", "question", "pattern"}) {
                    if (o.has(k)) { String v = o.optString(k); return v.length() > 110 ? v.substring(0, 107) + "…" : v; }
                }
            } catch (Exception ignored) {}
            return arguments.length() > 110 ? arguments.substring(0, 107) + "…" : arguments;
        }
    }

    public static final class SessionInfo {
        public final String id, title, source, model, preview;
        public final int messageCount, toolCallCount;
        public final boolean pinned, archived;
        public final double lastActive;
        SessionInfo(JSONObject o) {
            id = o.optString("id"); title = clean(o.optString("title", "")); source = clean(o.optString("source", "api_server"));
            model = clean(o.optString("model", "")); preview = clean(o.optString("preview", ""));
            messageCount = o.optInt("message_count", 0); toolCallCount = o.optInt("tool_call_count", 0);
            pinned = o.optBoolean("pinned", false); archived = o.optBoolean("archived", false);
            lastActive = o.optDouble("last_active", 0);
        }
        public String displayTitle() {
            if (!title.trim().isEmpty()) return title.trim();
            if (!preview.trim().isEmpty()) return preview.trim();
            return "New session";
        }
    }

    public static final class Result {
        public final boolean ok; public final String text;
        Result(boolean ok, String text) { this.ok = ok; this.text = text; }
        public static Result ok(String text) { return new Result(true, text); }
        public static Result error(String text) { return new Result(false, text); }
    }

    /**
     * An approval request pausing a run. Not emitted by the current gateway stream protocol
     * (there is no {@code approval.*} SSE event yet); kept so RunManager/HermesVoiceSession can
     * render one the moment a future server version starts sending it, without another round of
     * plumbing. {@link #approveRun} already exists server-side and works today via the run's id.
     */
    public static final class Approval {
        public final String question;
        public final List<String> choices;
        public Approval(String question, List<String> choices) {
            this.question = question == null ? "" : question;
            this.choices = choices == null ? new ArrayList<>() : choices;
        }
        public static String label(String choice) {
            if (choice == null || choice.isEmpty()) return "";
            return Character.toUpperCase(choice.charAt(0)) + choice.substring(1).replace('_', ' ');
        }
    }

    /** Finds a session with this exact title, or creates one. Used for the assistant's own dedicated session. */
    public SessionInfo ensureSession(String title) throws Exception {
        String want = title == null ? "" : title.trim();
        if (!want.isEmpty()) {
            for (SessionInfo s : listSessions()) if (want.equalsIgnoreCase(s.title.trim())) return s;
        }
        return createSession(want.isEmpty() ? "New conversation" : want);
    }

    public interface StreamListener {
        void onRunStarted(String runId);
        void onDelta(String delta);
        void onTool(String state, String name, String preview);
        void onComplete(String finalText);
        void onError(String error);
    }

    private final String base, key, memoryScope;
    /** org.json renders a JSON null as the literal string "null", which must never reach the UI. */
    public static String clean(String value) {
        if (value == null) return "";
        String v = value.trim();
        return ("null".equalsIgnoreCase(v) || "none".equalsIgnoreCase(v)) ? "" : v;
    }
    public HermesApi(String base, String key, String memoryScope) {
        this.base = UrlUtils.normalize(base); this.key = key == null ? "" : key.trim();
        this.memoryScope = "companion:" + SessionIds.normalize(memoryScope);
    }

    public Result health() {
        try {
            JSONObject o = requestJson("GET", "/v1/capabilities", null);
            return Result.ok(o.optString("platform", "Hermes") + " online");
        } catch (Exception e) { return Result.error(friendly(e)); }
    }

    /** Compatibility path used by the v1 screen while the session UI boots. */
    public Result chat(List<Message> history) {
        try {
            JSONArray messages = new JSONArray();
            for (int i = Math.max(0, history.size() - 20); i < history.size(); i++) {
                Message m = history.get(i);
                messages.put(new JSONObject().put("role", m.role).put("content", m.content));
            }
            JSONObject body = new JSONObject().put("model", "hermes-agent").put("messages", messages).put("stream", false);
            JSONObject root = requestJson("POST", "/v1/chat/completions", body);
            String text = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "").trim();
            return text.isEmpty() ? Result.error("Hermes returned an empty response") : Result.ok(text);
        } catch (Exception e) { return Result.error(friendly(e)); }
    }

    public List<SessionInfo> listSessions() throws Exception {
        JSONObject root = requestJson("GET", "/api/sessions?limit=80", null);
        JSONArray data = root.optJSONArray("data"); List<SessionInfo> out = new ArrayList<>();
        if (data != null) for (int i = 0; i < data.length(); i++) {
            SessionInfo item = new SessionInfo(data.getJSONObject(i));
            if (!item.archived) out.add(item);
        }
        return out;
    }

    public SessionInfo createSession(String title) throws Exception {
        String base = (title == null || title.trim().isEmpty()) ? "New conversation" : title.trim();
        // Session titles are UNIQUE server-side (`Title already in use by session X`,
        // code=invalid_title) because they double as canonical addresses. A fixed
        // "New conversation" title therefore only ever works once, so walk forward to
        // the first free suffix instead of failing the create.
        String candidate = base;
        for (int n = 1; n <= 50; n++) {
            JSONObject body = new JSONObject().put("source", "api_server").put("title", candidate);
            try {
                return new SessionInfo(requestJson("POST", "/api/sessions", body).getJSONObject("session"));
            } catch (IllegalStateException e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (!msg.toLowerCase(Locale.ROOT).contains("already in use")) throw e;
                candidate = base + " " + (n + 1);
            }
        }
        throw new IllegalStateException("Could not find a free title for " + base);
    }

    public SessionInfo createSessionWithId(String id, String title) throws Exception {
        JSONObject body = new JSONObject().put("source", "api_server").put("id", SessionIds.normalize(id));
        if (title != null && !title.trim().isEmpty()) body.put("title", title.trim());
        JSONObject root = requestJson("POST", "/api/sessions", body);
        return new SessionInfo(root.getJSONObject("session"));
    }

    public SessionInfo forkSession(String sessionId, String title) throws Exception {
        JSONObject body = new JSONObject(); if (title != null && !title.trim().isEmpty()) body.put("title", title.trim());
        JSONObject root = requestJson("POST", "/api/sessions/" + path(sessionId) + "/fork", body);
        return new SessionInfo(root.getJSONObject("session"));
    }

    public Result renameSession(String sessionId, String title) {
        try { requestJson("PATCH", "/api/sessions/" + path(sessionId), new JSONObject().put("title", title.trim())); return Result.ok("Renamed"); }
        catch (Exception e) { return Result.error(friendly(e)); }
    }

    public Result deleteSession(String sessionId) {
        try { requestJson("DELETE", "/api/sessions/" + path(sessionId), null); return Result.ok("Deleted"); }
        catch (Exception e) { return Result.error(friendly(e)); }
    }

    /** One selectable model from the gateway's provider catalog. */
    public static final class ModelOption {
        public final String provider, id;
        public final boolean current;
        public ModelOption(String provider, String id, boolean current) {
            this.provider = provider == null ? "" : provider;
            this.id = id == null ? "" : id;
            this.current = current;
        }
        /** Provider is carried separately so the picker can group; the row shows the model id alone. */
        public String label() { return id; }
    }

    /** GET /api/model/options — only authenticated providers can actually serve a model. */
    public List<ModelOption> modelOptions() throws Exception {
        JSONObject root = requestJson("GET", "/api/model/options", null);
        String currentProvider = root.optString("provider", "");
        String currentModel = root.optString("model", "");
        JSONArray providers = root.optJSONArray("providers");
        List<ModelOption> out = new ArrayList<>();
        if (providers == null) return out;
        for (int i = 0; i < providers.length(); i++) {
            JSONObject p = providers.optJSONObject(i);
            if (p == null) continue;
            String slug = p.optString("slug", "");
            if (!p.optBoolean("authenticated", false)) continue;
            JSONArray models = p.optJSONArray("models");
            if (models == null) continue;
            for (int j = 0; j < models.length(); j++) {
                Object raw = models.opt(j);
                String id = raw == null ? "" : String.valueOf(raw).trim();
                if (id.isEmpty()) continue;
                out.add(new ModelOption(slug, id,
                        id.equalsIgnoreCase(currentModel) && slug.equalsIgnoreCase(currentProvider)));
            }
        }
        return out;
    }

    /** POST /api/sessions/{id}/model — pin this conversation to a model, server-side. */
    public Result setSessionModel(String sessionId, String provider, String model) {
        try {
            JSONObject body = new JSONObject().put("model", model == null ? "" : model.trim());
            if (provider != null && !provider.trim().isEmpty()) body.put("provider", provider.trim());
            requestJson("POST", "/api/sessions/" + path(sessionId) + "/model", body);
            return Result.ok("Model set to " + model);
        } catch (Exception e) { return Result.error(friendly(e)); }
    }

    /** PATCH /api/sessions/{id} — pinned conversations sort to the top of the drawer. */
    public Result pinSession(String sessionId, boolean pinned) {
        try {
            requestJson("PATCH", "/api/sessions/" + path(sessionId), new JSONObject().put("pinned", pinned));
            return Result.ok(pinned ? "Pinned" : "Unpinned");
        } catch (Exception e) { return Result.error(friendly(e)); }
    }

    public List<Message> messages(String sessionId) throws Exception {
        JSONObject root = requestJson("GET", "/api/sessions/" + path(sessionId) + "/messages?limit=120&order=latest", null);
        JSONArray data = root.optJSONArray("data"); List<Message> out = new ArrayList<>();
        Map<String, ToolCall> calls = new LinkedHashMap<>();
        if (data == null) return out;
        for (int i = 0; i < data.length(); i++) {
            JSONObject o = data.getJSONObject(i); String role = o.optString("role", "assistant");
            Message parsed = new Message(o.optLong("id"), role, o.optString("content", ""), o.isNull("tool_name") ? null : o.optString("tool_name", null), o.optDouble("timestamp", 0));
            JSONArray tc = o.optJSONArray("tool_calls");
            if (tc != null) for (int j = 0; j < tc.length(); j++) {
                JSONObject raw = tc.optJSONObject(j); if (raw == null) continue; JSONObject fn = raw.optJSONObject("function");
                String callId = raw.optString("call_id", raw.optString("id", ""));
                ToolCall call = new ToolCall(callId, fn == null ? raw.optString("name", "tool") : fn.optString("name", "tool"), fn == null ? raw.optString("arguments", "{}") : fn.optString("arguments", "{}"));
                parsed.toolCalls.add(call); calls.put(callId, call);
            }
            if (!parsed.content.isEmpty() || parsed.toolName != null || !parsed.toolCalls.isEmpty()) out.add(parsed);
        }
        for (Message m : out) {
            if (!"tool".equals(m.role)) continue;
            JSONObject raw = null;
            for (int i = 0; i < data.length(); i++) if (data.getJSONObject(i).optLong("id") == m.id) { raw = data.getJSONObject(i); break; }
            if (raw == null) continue; String callId = raw.optString("tool_call_id", ""); ToolCall call = calls.get(callId);
            if (call != null) { call.result = m.content; call.resultMessageId = m.id; call.status = detectToolStatus(m.content); m.pairedToolResult = true; }
            else { ToolCall standalone = new ToolCall(callId, m.toolName, "{}"); standalone.result = m.content; standalone.status = detectToolStatus(m.content); m.toolCalls.add(standalone); }
        }
        return out;
    }

    private static String detectToolStatus(String result) {
        try { JSONObject o = new JSONObject(result); if (o.has("exit_code") && o.optInt("exit_code", 0) != 0) return "failed"; if (o.has("error") && !o.isNull("error") && !o.optString("error").isEmpty()) return "failed"; }
        catch (Exception ignored) {}
        return "completed";
    }

    public List<Message> messages(String sessionId, int ignoredLimit) throws Exception { return messages(sessionId); }

    /** POST /v1/artifacts/upload — raw bytes plus a filename header; returns the artifact id. */
    public String uploadArtifact(String filename, String mimeType, byte[] data) throws Exception {
        HttpURLConnection c = open("POST", "/v1/artifacts/upload");
        c.setRequestProperty("Content-Type", mimeType == null || mimeType.isEmpty() ? "application/octet-stream" : mimeType);
        c.setRequestProperty("X-Artifact-Filename", filename == null || filename.isEmpty() ? "file" : filename);
        c.setDoOutput(true);
        try (OutputStream out = c.getOutputStream()) { out.write(data); }
        int code = c.getResponseCode();
        String body = read(c, code);
        if (code < 200 || code >= 300) throw new IllegalStateException(errorText(code, body));
        JSONObject o = new JSONObject(body);
        String id = o.optString("artifact_id", "");
        if (id.isEmpty()) {
            JSONObject receipt = o.optJSONObject("receipt");
            if (receipt != null) id = receipt.optString("artifact_id", "");
        }
        return id;
    }

    public void streamChat(String sessionId, Object input, StreamListener listener) {
        HttpURLConnection c = null;
        try {
            c = open("POST", "/api/sessions/" + path(sessionId) + "/chat/stream");
            c.setRequestProperty("Accept", "text/event-stream");
            byte[] data = new JSONObject().put("input", input).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = c.getOutputStream()) { out.write(data); }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) { listener.onError(errorText(code, read(c, code))); return; }
            String event = "message"; StringBuilder payload = new StringBuilder(); String finalText = "";
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (payload.length() > 0) {
                            JSONObject o = new JSONObject(payload.toString());
                            String name = event;
                            if ("run.started".equals(name)) listener.onRunStarted(o.optString("run_id"));
                            else if ("assistant.delta".equals(name)) listener.onDelta(o.optString("delta"));
                            else if (name.startsWith("tool.")) listener.onTool(name.substring(5), o.optString("tool_name", "tool"), o.optString("preview", ""));
                            else if ("assistant.completed".equals(name)) finalText = o.optString("content", finalText);
                            else if ("error".equals(name)) listener.onError(o.optString("message", "Run failed"));
                        }
                        event = "message"; payload.setLength(0); continue;
                    }
                    if (line.startsWith("event:")) event = line.substring(6).trim();
                    else if (line.startsWith("data:")) { if (payload.length() > 0) payload.append('\n'); payload.append(line.substring(5).trim()); }
                }
            }
            listener.onComplete(finalText);
        } catch (Exception e) { listener.onError(friendly(e)); }
        finally { if (c != null) c.disconnect(); }
    }

    public Result stopRun(String runId) { return simplePost("/v1/runs/" + path(runId) + "/stop", new JSONObject()); }
    public Result steerRun(String runId, String text) {
        try { return simplePost("/v1/runs/" + path(runId) + "/steer", new JSONObject().put("message", text)); }
        catch (Exception e) { return Result.error(friendly(e)); }
    }
    public Result approveRun(String runId, String choice) {
        try { return simplePost("/v1/runs/" + path(runId) + "/approval", new JSONObject().put("choice", choice)); }
        catch (Exception e) { return Result.error(friendly(e)); }
    }

    public List<String> skills() throws Exception {
        Object root = requestAny("GET", "/v1/skills", null); JSONArray data = root instanceof JSONArray ? (JSONArray) root : ((JSONObject)root).optJSONArray("data");
        List<String> out = new ArrayList<>(); if (data != null) for (int i=0;i<data.length();i++) { JSONObject o=data.getJSONObject(i); out.add(o.optString("name") + " — " + o.optString("description")); } return out;
    }
    public List<String> toolsets() throws Exception {
        Object root = requestAny("GET", "/v1/toolsets", null); JSONArray data = root instanceof JSONArray ? (JSONArray) root : ((JSONObject)root).optJSONArray("data");
        List<String> out = new ArrayList<>(); if (data != null) for (int i=0;i<data.length();i++) { JSONObject o=data.getJSONObject(i); out.add(o.optString("name") + (o.optBoolean("enabled", true) ? "  ON" : "  OFF")); } return out;
    }

    private Result simplePost(String endpoint, JSONObject body) {
        try { JSONObject o = requestJson("POST", endpoint, body); return Result.ok(o.optString("status", "ok")); }
        catch (Exception e) { return Result.error(friendly(e)); }
    }

    private JSONObject requestJson(String method, String endpoint, JSONObject body) throws Exception {
        Object value = requestAny(method, endpoint, body);
        if (!(value instanceof JSONObject)) throw new IllegalStateException("Expected JSON object");
        return (JSONObject)value;
    }

    private Object requestAny(String method, String endpoint, JSONObject body) throws Exception {
        HttpURLConnection c = open(method, endpoint);
        if (body != null) { byte[] data = body.toString().getBytes(StandardCharsets.UTF_8); try (OutputStream out = c.getOutputStream()) { out.write(data); } }
        int code = c.getResponseCode(); String response = read(c, code); c.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException(errorText(code, response));
        String trim = response.trim(); return trim.startsWith("[") ? new JSONArray(trim) : new JSONObject(trim);
    }

    private HttpURLConnection open(String method, String endpoint) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(UrlUtils.endpoint(base, endpoint)).openConnection();
        c.setRequestMethod(method); c.setConnectTimeout(15_000); c.setReadTimeout(1_800_000); c.setDoInput(true);
        c.setRequestProperty("Accept", "application/json"); c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("Authorization", "Bearer " + key); c.setRequestProperty("X-Hermes-Session-Key", memoryScope);
        c.setRequestProperty("User-Agent", "Hermes-Companion-Android/3.0");
        if ("POST".equals(method) || "PATCH".equals(method)) c.setDoOutput(true);
        return c;
    }

    private static String path(String raw) { return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20"); }
    private static String read(HttpURLConnection c, int code) throws Exception {
        InputStream stream = code >= 400 ? c.getErrorStream() : c.getInputStream(); if (stream == null) return "";
        StringBuilder b = new StringBuilder(); try (BufferedReader r = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) { String line; while ((line=r.readLine())!=null && b.length()<2_000_000) b.append(line); } return b.toString();
    }
    private static String errorText(int code, String body) {
        try { JSONObject o=new JSONObject(body); Object e=o.opt("error"); if(e instanceof JSONObject) return "HTTP "+code+": "+((JSONObject)e).optString("message",e.toString()); String d=o.optString("detail",o.optString("message","")); if(!d.isEmpty()) return "HTTP "+code+": "+d; } catch(Exception ignored){}
        return "HTTP "+code+(body.isEmpty()?"":": "+body.substring(0,Math.min(body.length(),300)));
    }
    private static String friendly(Exception e) { String m=e.getMessage(); return e.getClass().getSimpleName()+(m==null||m.isEmpty()?"":": "+m); }
}
