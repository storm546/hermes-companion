package cloud.stormlabs.hermescompanion;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Zero-typing setup: the hub's /pair hands the connection details to devices of the same Tailscale
 * user (it checks with `tailscale whois`), so a fresh install needs no URLs or keys typed in.
 */
final class Pairing {
    /** openclaw's Tailscale address, where hermes-hub listens. */
    static final String HUB = "http://192.0.2.10:8791";

    private Pairing() { }

    /** Fetches and saves the connection; returns null on success or a short reason. Network thread only. */
    static String pair(SettingsStore store) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(HUB + "/pair").openConnection();
            c.setConnectTimeout(6000); c.setReadTimeout(8000);
            int code = c.getResponseCode();
            if (code == 403) return "Only works from your own devices over Tailscale";
            if (code != 200) return "Hub answered " + code;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] b = new byte[4096]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); }
            JSONObject o = new JSONObject(out.toString("UTF-8"));
            String endpoint = o.optString("endpoint", ""), key = o.optString("key", "");
            if (endpoint.isEmpty() || key.isEmpty()) return "The hub sent no connection";
            store.endpoint(endpoint);
            store.apiKey(key);
            if (!o.optString("essentials_url", "").isEmpty()) {
                store.essentialsBase(o.optString("essentials_url"));
                store.essentialsToken(o.optString("essentials_token", ""));
            }
            return null;
        } catch (java.net.SocketTimeoutException | java.net.ConnectException e) {
            return "Can't reach the hub — is Tailscale on?";
        } catch (Exception e) {
            return HermesApi.friendly(e);
        }
    }
}
