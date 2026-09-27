package cloud.stormlabs.hermescompanion;

import org.json.JSONObject;

/**
 * A single on-device action the assistant asked the companion to perform after a run finishes
 * (e.g. "open Maps", "copy this code", "call this number"). The gateway does not have a
 * dedicated wire format for these yet, so they are recognised defensively from a tool named
 * {@code device_action} (or {@code open_url}/{@code dial}/etc.) if a skill on the server emits
 * one; parsing is best-effort and never throws.
 */
public final class DeviceActions {
    private DeviceActions() {}

    public static final class Action {
        public final String type;   // open_url | open_app | dial | copy | share_text | open_settings
        public final String value;
        public final String label;
        public Action(String type, String value, String label) {
            this.type = type == null ? "" : type;
            this.value = value == null ? "" : value;
            this.label = label == null ? "" : label;
        }
    }

    /** Best-effort parse of a tool-call's JSON arguments/result into an Action; null if it isn't one. */
    public static Action parse(String toolName, String json) {
        if (toolName == null) return null;
        String name = toolName.toLowerCase(java.util.Locale.ROOT);
        boolean recognised = name.equals("device_action") || name.equals("open_url") || name.equals("open_app")
                || name.equals("dial") || name.equals("copy_text") || name.equals("share_text") || name.equals("open_settings");
        if (!recognised || json == null || json.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            String type = o.optString("type", name.equals("device_action") ? "" : name);
            String value = o.optString("value", o.optString("url", o.optString("text", o.optString("number", ""))));
            String label = o.optString("label", "");
            if (type.isEmpty() || value.isEmpty()) return null;
            return new Action(type, value, label);
        } catch (Exception ignored) { return null; }
    }
}
