package cloud.stormlabs.hermescompanion;

import android.content.Context;
import android.os.BatteryManager;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Builds the short "you are a device assistant" preamble sent alongside a voice/on-device
 * prompt so Hermes knows it may be running as Android's default assistant, what device it is on,
 * and (optionally) what is currently on screen.
 */
public final class DeviceContext {
    private DeviceContext() {}

    public static String systemMessage(Context ctx, SettingsStore store, boolean voice, String screenText) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are Hermes, acting as the on-device assistant on the user's Android phone");
        sb.append(voice ? " (invoked by voice/assistant gesture)." : " (invoked from a companion shortcut).");
        sb.append(" Keep replies short and conversational unless the user is clearly asking for detail");
        sb.append(voice ? " — this reply may be read aloud." : ".");
        sb.append("\nDevice: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL);
        sb.append(", Android ").append(Build.VERSION.RELEASE);
        sb.append("\nLocal time: ").append(new SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(new Date()));
        String battery = batteryLine(ctx);
        if (!battery.isEmpty()) sb.append("\nBattery: ").append(battery);
        if (screenText != null && !screenText.trim().isEmpty()) {
            sb.append("\n\nVisible on the user's screen right now (may be from another app; use it only if relevant to the request):\n");
            sb.append(cap(screenText.trim(), 6000));
        }
        return sb.toString();
    }

    private static String batteryLine(Context ctx) {
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return "";
            int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            boolean charging = bm.isCharging();
            return pct >= 0 ? (pct + "%" + (charging ? " (charging)" : "")) : "";
        } catch (Throwable ignored) { return ""; }
    }

    private static String cap(String s, int max) { return s.length() > max ? s.substring(0, max) + "…" : s; }
}
