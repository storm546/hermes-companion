package cloud.stormlabs.hermescompanion;

import android.app.Notification;
import android.app.RemoteInput;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Opt-in notification bridge. The source app's reply action never fires until Send is tapped. */
public final class ReplyListenerService extends NotificationListenerService {
    static final String[][] SUGGESTED_APPS = {
            {"com.whatsapp", "WhatsApp"}, {"org.telegram.messenger", "Telegram"},
            {"org.thoughtcrime.securesms", "Signal"}, {"com.google.android.apps.messaging", "Google Messages"},
            {"com.samsung.android.messaging", "Samsung Messages"}, {"com.google.android.gm", "Gmail"}};
    static final long LIFETIME_MS = 10 * 60 * 1000L;
    static final Map<String, Source> SOURCES = new ConcurrentHashMap<>();

    static final class Source {
        final Notification.Action action;
        final RemoteInput input;
        final String app, sender, message;
        final long seen = System.currentTimeMillis();
        String draft;
        Source(Notification.Action action, RemoteInput input, String app, String sender, String message) {
            this.action = action; this.input = input; this.app = app; this.sender = sender; this.message = message;
        }
        boolean fresh() { return System.currentTimeMillis() - seen < LIFETIME_MS; }
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        SettingsStore store = new SettingsStore(this);
        if (!store.replyDrafting() || store.agentPaused() || !store.replyApps().contains(sbn.getPackageName())) return;
        SOURCES.entrySet().removeIf(entry -> !entry.getValue().fresh());
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || n.actions == null) return;
        Bundle extras = n.extras;
        if (extras == null) return;
        CharSequence sender = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence body = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (sender == null || body == null || body.toString().trim().isEmpty()) return;
        for (Notification.Action action : n.actions) {
            if (action.actionIntent == null || action.getRemoteInputs() == null) continue;
            for (RemoteInput input : action.getRemoteInputs()) {
                if (!input.getAllowFreeFormInput()) continue;
                String key = sbn.getKey();
                Source source = new Source(action, input, sbn.getPackageName(), sender.toString(), body.toString());
                Source old = SOURCES.putIfAbsent(key, source);
                if (old != null) {
                    if (old.message.equals(source.message)) return;
                    SOURCES.put(key, source);
                }
                ActivityLog.log(this, "listener", "Read message · " + source.app, source.sender + ": " + source.message, true, null);
                Notifier.replyOffer(this, key, source.sender);
                return;
            }
        }
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        SOURCES.remove(sbn.getKey());
        Notifier.cancelReplyDraft(this, sbn.getKey());
    }
}
