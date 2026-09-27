package cloud.stormlabs.hermescompanion;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.util.List;

/** Executes the small set of {@link DeviceActions.Action}s a run can ask the companion to take. */
public final class DeviceActionRunner {
    private DeviceActionRunner() {}

    public static String runAll(Context ctx, List<DeviceActions.Action> actions) {
        if (actions == null || actions.isEmpty()) return "";
        StringBuilder summary = new StringBuilder();
        for (DeviceActions.Action a : actions) {
            String did = runOne(ctx, a);
            if (did == null) continue;
            if (summary.length() > 0) summary.append("; ");
            summary.append(did);
        }
        return summary.toString();
    }

    private static String runOne(Context ctx, DeviceActions.Action a) {
        try {
            switch (a.type) {
                case "open_url": {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(a.value)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "Opened " + (a.label.isEmpty() ? a.value : a.label);
                }
                case "open_app": {
                    Intent i = ctx.getPackageManager().getLaunchIntentForPackage(a.value);
                    if (i == null) return null;
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "Opened " + (a.label.isEmpty() ? a.value : a.label);
                }
                case "dial": {
                    Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + a.value)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "Opened dialer for " + a.value;
                }
                case "copy": {
                    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Hermes", a.value));
                    return "Copied to clipboard";
                }
                case "share_text": {
                    Intent i = Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.value), "Share")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "Opened share sheet";
                }
                case "open_settings": {
                    Intent i = new Intent(a.value).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "Opened settings";
                }
                default: return null;
            }
        } catch (Throwable ignored) { return null; }
    }
}
