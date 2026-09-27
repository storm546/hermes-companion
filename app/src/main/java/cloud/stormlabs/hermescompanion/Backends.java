package cloud.stormlabs.hermescompanion;

public final class Backends {
    private Backends() {}

    public static AgentBackend create(SettingsStore store) {
        return create(store.serverType(), store.endpoint(), store.apiKey(), store.sessionId());
    }

    static AgentBackend create(String type, String endpoint, String key, String sessionId) {
        switch (type) {
            case "Hermes": return new HermesApi(endpoint, key, sessionId);
            case "Claude Code": return new ClaudeBridgeApi(endpoint, key, sessionId);
            default: throw new IllegalArgumentException("Unsupported server type: " + type);
        }
    }
}
