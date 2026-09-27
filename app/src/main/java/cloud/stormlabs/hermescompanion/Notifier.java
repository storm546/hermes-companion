package cloud.stormlabs.hermescompanion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Every notification the companion posts: live-run status, approvals and finished replies. */
final class Notifier {
    private Notifier() {}

    static final String CH_RUNS = "runs", CH_RESULTS = "results", CH_APPROVALS = "approvals";
    static final String CH_EVENTS = "hermes-events", CH_ALERTS = "alerts";
    static final String CH_DRAFTS = "reply-drafts";
    static final int ID_RUNNING = 4100;
    static final String KEY_REPLY = "reply_text";

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel runs = new NotificationChannel(CH_RUNS, "Working", NotificationManager.IMPORTANCE_LOW);
        runs.setDescription("Shown while Hermes is working in the background");
        runs.setShowBadge(false);
        NotificationChannel results = new NotificationChannel(CH_RESULTS, "Replies", NotificationManager.IMPORTANCE_DEFAULT);
        results.setDescription("Hermes finished a reply while you were away");
        NotificationChannel approvals = new NotificationChannel(CH_APPROVALS, "Approvals", NotificationManager.IMPORTANCE_HIGH);
        approvals.setDescription("Hermes needs your permission to run a command");
        NotificationChannel events = new NotificationChannel(CH_EVENTS, "Hub events", NotificationManager.IMPORTANCE_DEFAULT);
        events.setDescription("Jobs, briefings and proposals pushed from the hub");
        NotificationChannel alerts = new NotificationChannel(CH_ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH);
        alerts.setDescription("High-priority events pushed from the hub");
        NotificationChannel drafts = new NotificationChannel(CH_DRAFTS, "Reply drafts", NotificationManager.IMPORTANCE_DEFAULT);
        drafts.setDescription("Opt-in drafts for selected messaging apps");
        nm.createNotificationChannel(runs);
        nm.createNotificationChannel(results);
        nm.createNotificationChannel(approvals);
        nm.createNotificationChannel(events);
        nm.createNotificationChannel(alerts);
        nm.createNotificationChannel(drafts);
    }

    private static NotificationManager nm(Context c) { return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); }
    private static int resultId(String sessionId) { return 5000 + (sessionId.hashCode() & 0xfff); }
    private static int approvalId(String sessionId) { return 9000 + (sessionId.hashCode() & 0xfff); }

    static PendingIntent openChat(Context c, String sessionId, String title) {
        Intent i = new Intent(c, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
                .putExtra(MainActivity.EXTRA_SESSION, sessionId).putExtra(ChatActivity.EXTRA_TITLE, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, sessionId.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static PendingIntent action(Context c, String action, String sessionId, String extra, boolean mutable) {
        Intent i = new Intent(c, RunActionReceiver.class).setAction(action).putExtra(RunActionReceiver.EXTRA_SESSION, sessionId);
        if (extra != null) i.putExtra(RunActionReceiver.EXTRA_CHOICE, extra);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (mutable && Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_IMMUTABLE);
        return PendingIntent.getBroadcast(c, (action + sessionId + extra).hashCode(), i, flags);
    }

    static Notification.Builder builder(Context c, String channel) {
        channels(c);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
        return b.setSmallIcon(R.drawable.ic_launcher_mono).setColor(Ui.BLUE);
    }

    /** The foreground-service notification: what is running, with a Stop button for one run. */
    static Notification running(Context c, java.util.List<RunManager.LiveRun> runs) {
        Notification.Builder b = builder(c, CH_RUNS).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(true);
        if (runs.isEmpty()) return b.setContentTitle("Hermes").setContentText("Finishing up…").build();
        RunManager.LiveRun r = runs.get(0);
        String title = runs.size() == 1 ? "Hermes is working · " + r.sessionTitle : "Hermes is working on " + runs.size() + " conversations";
        String text = r.approval != null ? "Waiting for your approval" : r.lastToolLine.isEmpty() ? "Thinking…" : r.lastToolLine;
        b.setContentTitle(title).setContentText(text).setWhen(r.startedAt).setUsesChronometer(true)
                .setContentIntent(openChat(c, r.sessionId, r.sessionTitle));
        if (runs.size() == 1) b.addAction(new Notification.Action.Builder(null, "Stop", action(c, RunActionReceiver.ACTION_STOP, r.sessionId, null, false)).build());
        return b.build();
    }

    static void approval(Context c, RunManager.LiveRun run) {
        HermesApi.Approval a = run.approval;
        if (a == null) return;
        String cmd = a.command.isEmpty() ? a.description : a.command;
        Notification.Builder b = builder(c, CH_APPROVALS)
                .setContentTitle("Approve command? · " + run.sessionTitle)
                .setContentText(cmd)
                .setStyle(new Notification.BigTextStyle().bigText((a.description.isEmpty() ? "" : a.description + "\n\n") + cmd))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openChat(c, run.sessionId, run.sessionTitle));
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH);
        if (a.choices.contains("once")) b.addAction(new Notification.Action.Builder(null, "Allow once", action(c, RunActionReceiver.ACTION_APPROVE, run.sessionId, "once", false)).build());
        if (a.choices.contains("session")) b.addAction(new Notification.Action.Builder(null, "This session", action(c, RunActionReceiver.ACTION_APPROVE, run.sessionId, "session", false)).build());
        b.addAction(new Notification.Action.Builder(null, "Deny", action(c, RunActionReceiver.ACTION_APPROVE, run.sessionId, "deny", false)).build());
        post(c, approvalId(run.sessionId), b.build());
    }

    static void result(Context c, RunManager.LiveRun run) {
        boolean failed = run.error != null || (run.outcome != null && !run.outcome.completed());
        String body = run.error != null ? run.error : Markdown.plain(run.finalText());
        if (body.trim().isEmpty()) body = failed ? "The run did not finish" : "Done";
        if (run.error == null && run.outcome != null && "cancelled".equals(run.outcome.status)) body = "Stopped. " + body;
        if (!run.pendingActions.isEmpty()) body = body + "\n\nTap to run on this phone: " + run.pendingActions.get(0).describe()
                + (run.pendingActions.size() > 1 ? " +" + (run.pendingActions.size() - 1) : "");
        Notification.Builder b = builder(c, CH_RESULTS)
                .setContentTitle((failed ? "Hermes hit a problem · " : "Hermes · ") + run.sessionTitle)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body.length() > 4000 ? body.substring(0, 4000) + "…" : body))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(openChat(c, run.sessionId, run.sessionTitle));
        RemoteInput input = new RemoteInput.Builder(KEY_REPLY).setLabel("Reply to Hermes").build();
        b.addAction(new Notification.Action.Builder(null, "Reply", action(c, RunActionReceiver.ACTION_REPLY, run.sessionId, run.sessionTitle, true))
                .addRemoteInput(input).build());
        post(c, resultId(run.sessionId), b.build());
    }

    static void presence(Context c, String title, String reply, String sessionId) {
        String body = Markdown.plain(reply);
        if (body.length() > 4000) body = body.substring(0, 4000) + "…";
        post(c, 13000 + (title.hashCode() & 0xfff), builder(c, CH_RESULTS)
                .setContentTitle("Home · " + title).setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true).setContentIntent(openChat(c, sessionId, "Home")).build());
    }

    private static int eventId(long id) { return 6000 + (int) (id & 0xfff); }
    private static final int ID_EVENT_SUMMARY = 5999;

    /** A hermes-hub event pushed or polled in: alerts, jobs, briefings, proposals. */
    static void event(Context c, HubApi.Event e) {
        if (e.body.trim().isEmpty()) return;
        boolean urgent = "5".equals(e.priority) || "high".equalsIgnoreCase(e.priority);
        String title = e.title.isEmpty() ? "Hermes" : e.title;
        Notification.Builder b = builder(c, urgent ? CH_ALERTS : CH_EVENTS)
                .setContentTitle(title)
                .setContentText(e.body)
                .setStyle(new Notification.BigTextStyle().bigText(e.body))
                .setAutoCancel(true)
                .setGroup(CH_EVENTS)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(eventTarget(c, e, title));
        if (!e.sessionId.isEmpty()) {
            RemoteInput input = new RemoteInput.Builder(KEY_REPLY).setLabel("Reply to Hermes").build();
            b.addAction(new Notification.Action.Builder(null, "Reply", action(c, RunActionReceiver.ACTION_REPLY, e.sessionId, title, true))
                    .addRemoteInput(input).build());
        }
        post(c, eventId(e.id), b.build());
    }

    static void eventSummary(Context c, int hidden) {
        String title = hidden > 0 ? hidden + " more updates from Hermes" : "Hermes updates";
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent target = PendingIntent.getActivity(c, ID_EVENT_SUMMARY, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        post(c, ID_EVENT_SUMMARY, builder(c, CH_EVENTS).setContentTitle(title)
                .setContentIntent(target).setAutoCancel(true).setOnlyAlertOnce(true)
                .setGroup(CH_EVENTS).setGroupSummary(true).build());
    }

    /** Where tapping the event notification lands: its session, its job, a linked URL, or just the app. */
    private static PendingIntent eventTarget(Context c, HubApi.Event e, String title) {
        if (!e.sessionId.isEmpty()) return openChat(c, e.sessionId, title);
        Intent i;
        if (!e.jobId.isEmpty()) i = new Intent(c, JobsActivity.class).putExtra(JobsActivity.EXTRA_JOB_ID, e.jobId);
        else if (!e.url.isEmpty()) i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(e.url));
        else i = new Intent(c, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, (int) e.id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void cancelResult(Context c, String sessionId) { try { nm(c).cancel(resultId(sessionId)); } catch (Throwable ignored) {} }
    static void cancelApproval(Context c, String sessionId) { try { nm(c).cancel(approvalId(sessionId)); } catch (Throwable ignored) {} }

    private static int draftId(String key) { return 16000 + (key.hashCode() & 0x7fff); }

    private static PendingIntent draftAction(Context c, String action, String key) {
        Intent i = new Intent(c, ReplyDraftReceiver.class).setAction(action).putExtra(ReplyDraftReceiver.KEY, key);
        return PendingIntent.getBroadcast(c, (action + key).hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void replyOffer(Context c, String key, String sender) {
        Notification n = builder(c, CH_DRAFTS).setContentTitle("Draft reply with Hermes?")
                .setContentText("Message from " + sender).setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "Draft", draftAction(c, ReplyDraftReceiver.DRAFT, key)).build())
                .build();
        post(c, draftId(key), n);
    }

    static void replyDraft(Context c, String key, String sender, String draft) {
        Notification n = builder(c, CH_DRAFTS).setContentTitle("Reply to " + sender)
                .setContentText(draft).setStyle(new Notification.BigTextStyle().bigText(draft))
                .addAction(new Notification.Action.Builder(null, "Send", draftAction(c, ReplyDraftReceiver.SEND, key)).build())
                .addAction(new Notification.Action.Builder(null, "Edit", draftAction(c, ReplyDraftReceiver.EDIT, key)).build())
                .build();
        post(c, draftId(key), n);
    }

    static void replyError(Context c, String key, String error) {
        post(c, draftId(key), builder(c, CH_DRAFTS).setContentTitle("Could not draft reply")
                .setContentText(error).setAutoCancel(true).build());
    }

    static void cancelReplyDraft(Context c, String key) { try { nm(c).cancel(draftId(key)); } catch (Throwable ignored) {} }

    static void post(Context c, int id, Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            nm(c).notify(id, n);
        } catch (Throwable ignored) {}
    }
}
