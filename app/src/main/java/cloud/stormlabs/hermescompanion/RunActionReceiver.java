package cloud.stormlabs.hermescompanion;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** Notification buttons: stop a run, answer an approval, or reply straight from the shade. */
public final class RunActionReceiver extends BroadcastReceiver {
    static final String ACTION_STOP = "cloud.stormlabs.hermescompanion.STOP_RUN";
    static final String ACTION_APPROVE = "cloud.stormlabs.hermescompanion.APPROVE_RUN";
    static final String ACTION_REPLY = "cloud.stormlabs.hermescompanion.REPLY_RUN";
    static final String ACTION_STOP_WAKE = "cloud.stormlabs.hermescompanion.STOP_WAKE";
    static final String EXTRA_SESSION = "session", EXTRA_CHOICE = "choice";

    @Override public void onReceive(Context context, Intent intent) {
        if (ACTION_STOP_WAKE.equals(intent.getAction())) {
            new SettingsStore(context).wakeEnabled(false);
            WakeWordService.stop(context);
            return;
        }
        Context c = context.getApplicationContext();
        String session = intent.getStringExtra(EXTRA_SESSION);
        String action = intent.getAction();
        if (session == null || action == null) return;
        RunManager rm = RunManager.get(c);
        switch (action) {
            case ACTION_STOP:
                rm.stop(rm.active(session));
                break;
            case ACTION_APPROVE: {
                RunManager.LiveRun run = rm.active(session);
                String choice = intent.getStringExtra(EXTRA_CHOICE);
                if (run == null || choice == null) { Notifier.cancelApproval(c, session); return; }
                rm.approve(run, choice, r -> Toast.makeText(c, r.ok ? HermesApi.Approval.label(choice) : r.text, Toast.LENGTH_SHORT).show());
                break;
            }
            case ACTION_REPLY: {
                Bundle results = RemoteInput.getResultsFromIntent(intent);
                CharSequence text = results == null ? null : results.getCharSequence(Notifier.KEY_REPLY);
                if (text == null || text.toString().trim().isEmpty()) return;
                SettingsStore store = new SettingsStore(c);
                AgentBackend api = Backends.create(store);
                String title = intent.getStringExtra(EXTRA_CHOICE);
                Notifier.cancelResult(c, session);
                RunManager.LiveRun started = rm.start(api, session, title, text.toString().trim(), DeviceContext.systemMessage(c, store), text.toString().trim());
                if (started == null) Toast.makeText(c, "Hermes is still working on that conversation", Toast.LENGTH_SHORT).show();
                break;
            }
            default:
        }
    }
}
