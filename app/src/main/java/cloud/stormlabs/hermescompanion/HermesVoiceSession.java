package cloud.stormlabs.hermescompanion;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

public class HermesVoiceSession extends VoiceInteractionSession {
    public HermesVoiceSession(Context context) { super(context); }
    @Override public View onCreateContentView() {
        LinearLayout shell = new LinearLayout(getContext()); shell.setGravity(Gravity.CENTER); shell.setPadding(30,20,30,20); shell.setBackgroundColor(Color.rgb(8,10,15));
        TextView text = new TextView(getContext()); text.setText("Opening Hermes…"); text.setTextColor(Color.WHITE); text.setTextSize(18); shell.addView(text); return shell;
    }
    @Override public void onShow(Bundle args, int flags) {
        super.onShow(args, flags);
        Intent i = new Intent(getContext(), MainActivity.class).putExtra(MainActivity.EXTRA_START_VOICE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try { getContext().startActivity(i); } finally { hide(); }
    }
}
