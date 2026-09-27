package cloud.stormlabs.hermescompanion;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Launcher/router: the companion opens straight into the last Hermes conversation. */
public final class MainActivity extends Activity {
    public static final String EXTRA_START_VOICE="start_voice";
    /** Set to open the Hermes chat lane instead of the capture lane (used by EssentialsActivity). */
    public static final String EXTRA_OPEN_CHAT="open_chat";
    /** Open this exact conversation (from a notification or shortcut). */
    public static final String EXTRA_SESSION="open_session";
    private final ExecutorService network=Executors.newSingleThreadExecutor(); private SettingsStore store; private TextView status;
    @Override public void onCreate(Bundle b){super.onCreate(b);CrashReporter.install(this);try{Ui.legacyWindowInsets(this);getWindow().setStatusBarColor(Ui.BG);getWindow().setNavigationBarColor(Ui.BG);store=new SettingsStore(this);buildSplash();route();}catch(Throwable t){CrashReporter.show(this,t);}}
    private void buildSplash(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setGravity(Gravity.CENTER);root.setBackgroundColor(Ui.BG);root.addView(Ui.avatar(this,"Hermes",Ui.BLUE,72),new LinearLayout.LayoutParams(Ui.dp(this,72),Ui.dp(this,72)));TextView name=Ui.text(this,"Hermes",21,Ui.TEXT,true);name.setPadding(0,Ui.dp(this,14),0,0);root.addView(name);status=Ui.text(this,"Opening conversation…",13,Ui.SUB,false);status.setPadding(0,Ui.dp(this,6),0,Ui.dp(this,18));root.addView(status);ProgressBar p=new ProgressBar(this);p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.BLUE));root.addView(p,new LinearLayout.LayoutParams(Ui.dp(this,28),Ui.dp(this,28)));setContentView(root);}
    /** Capture is the primary action: land there, and reach the chat lane on demand. */
    private void route(){
        if(getIntent().getBooleanExtra(EXTRA_OPEN_CHAT,false)){openChat();return;}
        if(store.essentialsReady()&&store.openCaptureFirst()&&getIntent().getStringExtra(EXTRA_SESSION)==null&&!getIntent().getBooleanExtra(EXTRA_START_VOICE,false)&&getIntent().getStringExtra(ChatActivity.EXTRA_PROMPT)==null){
            startActivity(new Intent(this,EssentialsActivity.class)
                    .putExtra(EssentialsActivity.EXTRA_BASE,store.essentialsBase())
                    .putExtra(EssentialsActivity.EXTRA_TOKEN,store.essentialsToken()));
            finish();return;
        }
        openChat();
    }
    private void openChat(){if(store.apiKey().isEmpty()){startActivity(new Intent(this,ConnectionActivity.class));finish();return;}String direct=getIntent().getStringExtra(EXTRA_SESSION);if(direct!=null&&!direct.isEmpty()){store.sessionId(direct);Intent i=new Intent(this,ChatActivity.class).putExtra(ChatActivity.EXTRA_SESSION_ID,direct).putExtra(ChatActivity.EXTRA_TITLE,getIntent().getStringExtra(ChatActivity.EXTRA_TITLE)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);startActivity(i);finish();return;}HermesApi api=new HermesApi(store.endpoint(),store.apiKey(),store.sessionId());network.submit(()->{try{List<HermesApi.SessionInfo> list=api.listSessions();HermesApi.SessionInfo chosen=null;String wanted=store.sessionId();for(HermesApi.SessionInfo s:list)if(s.id.equals(wanted)){chosen=s;break;}if(chosen==null)for(HermesApi.SessionInfo s:list)if("api_server".equals(s.source)){chosen=s;break;}if(chosen==null&&!list.isEmpty())chosen=list.get(0);if(chosen==null)chosen=api.createSession("Mobile");HermesApi.SessionInfo target=chosen;runOnUiThread(()->open(target));}catch(Exception e){runOnUiThread(()->{status.setText("Can't reach Hermes · tap to retry");status.setTextColor(Ui.RED);status.setOnClickListener(v->{status.setText("Opening conversation…");openChat();});});}});}
    private void open(HermesApi.SessionInfo s){store.sessionId(s.id);Intent i=new Intent(this,ChatActivity.class).putExtra(ChatActivity.EXTRA_SESSION_ID,s.id).putExtra(ChatActivity.EXTRA_TITLE,s.displayTitle()).putExtra(ChatActivity.EXTRA_MODEL,s.model).putExtra(ChatActivity.EXTRA_VOICE,getIntent().getBooleanExtra(EXTRA_START_VOICE,false)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);String prompt=getIntent().getStringExtra(ChatActivity.EXTRA_PROMPT);if(prompt!=null)i.putExtra(ChatActivity.EXTRA_PROMPT,prompt);startActivity(i);finish();}
    /** A new intent while we are already on screen (widget, tile, ASSIST) must still route. */
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);try{route();}catch(Throwable t){CrashReporter.show(this,t);}}
    @Override protected void onDestroy(){super.onDestroy();network.shutdownNow();}
}
