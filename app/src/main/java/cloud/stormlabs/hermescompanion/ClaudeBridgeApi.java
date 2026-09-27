package cloud.stormlabs.hermescompanion;

import java.util.List;
import org.json.JSONObject;

/**
 * First Claude Agent SDK bridge client. Reuses the Hermes-compatible session/chat/stop wire
 * contract as-is; operations the bridge does not yet support fail locally instead of being sent.
 */
public final class ClaudeBridgeApi extends HermesApi {
    public ClaudeBridgeApi(String base, String key, String memoryScope) { super(base, key, memoryScope); }

    @Override public HermesApi.SessionInfo forkSession(String id, String title) {
        throw new UnsupportedOperationException("Claude Code bridge does not support forking yet");
    }
    @Override public HermesApi.Result deleteSession(String id) {
        return HermesApi.Result.error("Claude Code bridge does not support deletion yet");
    }

    @Override public Capabilities capabilitiesForUi() {
        return new Capabilities(false, false, false, false, false, false, false, false, false, false, false, false);
    }

    @Override public List<HermesApi.Skill> skillList() throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support skills yet");
    }
    @Override public List<HermesApi.Toolset> toolsetList() throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support toolsets yet");
    }
    @Override public List<HermesApi.Job> jobs() throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Job createJob(String name, String schedule, String prompt, String deliver, List<String> skills, Integer repeat) throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Job updateJob(String jobId, JSONObject fields) throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Result deleteJob(String jobId) {
        return HermesApi.Result.error("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Result pauseJob(String jobId) {
        return HermesApi.Result.error("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Result resumeJob(String jobId) {
        return HermesApi.Result.error("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Result runJob(String jobId) {
        return HermesApi.Result.error("Claude Code bridge does not support jobs yet");
    }
    @Override public HermesApi.Result steerRun(String runId, String text) {
        return HermesApi.Result.error("Claude Code bridge does not support steering yet");
    }
    @Override public HermesApi.Result approveRun(String runId, String choice, String requestId) {
        return HermesApi.Result.error("Claude Code bridge does not support approvals yet");
    }
    @Override public List<HermesApi.ModelOption> modelOptions() throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support model options yet");
    }
    @Override public HermesApi.Result setSessionModel(String sessionId, String provider, String model) {
        return HermesApi.Result.error("Claude Code bridge does not support model selection yet");
    }
    @Override public JSONObject healthDetailed() throws Exception {
        throw new UnsupportedOperationException("Claude Code bridge does not support detailed health yet");
    }
}
