package cloud.stormlabs.hermescompanion;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ChatActivity extends Activity {
    public static final String EXTRA_SESSION_ID="session_id", EXTRA_TITLE="title", EXTRA_MODEL="model", EXTRA_PROMPT="prompt", EXTRA_VOICE="voice";
    /** Extra image(s) to stage before EXTRA_PROMPT is (auto)sent; the caller must have granted read permission. */
    public static final String EXTRA_IMAGES="images";
    /** false: EXTRA_PROMPT is loaded into the composer instead of being sent immediately. Defaults to true. */
    public static final String EXTRA_AUTOSEND="autosend";
    private static final int VOICE_REQ=91, MIC_REQ=92;
    private static final String[][] COMMANDS={
            {"new","Start a fresh conversation"},{"sessions","Switch Hermes session"},{"stop","Stop the active run"},
            {"steer","Correct the active run"},{"fork","Branch this conversation"},{"rename","Rename this session"},
            {"delete","Delete this session"},{"skills","Browse installed skills"},{"tools","Browse available toolsets"},
            {"server","Audit homelab services"},{"home","Control Home Assistant"},{"next","Show highest-value next actions"},
            {"health","Test API connection"},{"voice","Speak a prompt"},{"settings","Open companion settings"},{"assistant","Set default assistant"}
    };

    private SettingsStore store; private HermesApi api; private final ExecutorService network=Executors.newCachedThreadPool();
    private String sessionId,title,model,activeRunId;
    /** A photo staged for the next send: a data: URL the gateway reads as a vision part. */
    private String pendingImageData, pendingImageName;
    private LinearLayout attachBar; private TextView attachLabel; private android.net.Uri pendingCameraUri;
    private static final int CAMERA_REQ = 81, GALLERY_REQ = 82, FILE_REQ = 83; private TextView titleView,subView,runStrip,replyText; private LinearLayout messages,replyBar,commandPanel; private ScrollView scroller; private EditText composer; private ImageButton sendMic; private TextView pending; private boolean busy,voiceAutoSend,promptConsumed; private HermesApi.Message replyTarget; private TextToSpeech tts; private final List<HermesApi.Message> history=new ArrayList<>();

    private int dp(int n){return Ui.dp(this,n);} private LinearLayout.LayoutParams match(int h){return new LinearLayout.LayoutParams(-1,h<0?h:dp(h));}

    @Override public void onCreate(Bundle b){super.onCreate(b);Ui.legacyWindowInsets(this);store=new SettingsStore(this);sessionId=getIntent().getStringExtra(EXTRA_SESSION_ID);title=n(getIntent().getStringExtra(EXTRA_TITLE),"Hermes");model=HermesApi.clean(n(getIntent().getStringExtra(EXTRA_MODEL),""));api=client();getWindow().setStatusBarColor(Ui.BAR);getWindow().setNavigationBarColor(Ui.BG);buildUi();initTts();loadMessages();if(getIntent().getBooleanExtra(EXTRA_VOICE,false))composer.postDelayed(this::startVoice,450);}

    private HermesApi client(){return new HermesApi(store.endpoint(),store.apiKey(),store.sessionId());}

    private void buildUi(){FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Ui.BG);LinearLayout column=new LinearLayout(this);column.setOrientation(LinearLayout.VERTICAL);root.addView(column,new FrameLayout.LayoutParams(-1,-1));
        column.addView(buildHeader(),match(58));
        runStrip=Ui.text(this,"",12,Ui.SUB,true);runStrip.setGravity(Gravity.CENTER_VERTICAL);runStrip.setPadding(dp(16),0,dp(16),0);runStrip.setBackgroundColor(Ui.RAISED);runStrip.setVisibility(View.GONE);column.addView(runStrip,match(34));
        FrameLayout chatLayer=new FrameLayout(this);chatLayer.addView(new ChatCanvasView(),new FrameLayout.LayoutParams(-1,-1));scroller=new ScrollView(this);scroller.setFillViewport(true);messages=new LinearLayout(this);messages.setOrientation(LinearLayout.VERTICAL);messages.setPadding(dp(9),dp(12),dp(9),dp(12));scroller.addView(messages);chatLayer.addView(scroller,new FrameLayout.LayoutParams(-1,-1));column.addView(chatLayer,new LinearLayout.LayoutParams(-1,0,1));
        replyBar=new LinearLayout(this);replyBar.setGravity(Gravity.CENTER_VERTICAL);replyBar.setPadding(dp(12),dp(6),dp(6),dp(6));replyBar.setBackgroundColor(Ui.BAR);View line=new View(this);line.setBackgroundColor(Ui.BLUE);replyBar.addView(line,new LinearLayout.LayoutParams(dp(3),dp(36)));replyText=Ui.text(this,"",13,Ui.SUB,false);replyText.setPadding(dp(10),0,dp(6),0);replyText.setMaxLines(2);replyBar.addView(replyText,new LinearLayout.LayoutParams(0,-2,1));TextView close=Ui.text(this,"×",28,Ui.SUB,false);close.setGravity(Gravity.CENTER);close.setOnClickListener(v->clearReply());replyBar.addView(close,new LinearLayout.LayoutParams(dp(44),dp(44)));replyBar.setVisibility(View.GONE);column.addView(replyBar,match(-2));
        commandPanel=new LinearLayout(this);commandPanel.setOrientation(LinearLayout.VERTICAL);commandPanel.setBackgroundColor(Ui.BAR);commandPanel.setVisibility(View.GONE);column.addView(commandPanel,match(-2));
        attachBar=new LinearLayout(this);attachBar.setGravity(Gravity.CENTER_VERTICAL);attachBar.setPadding(dp(12),dp(6),dp(6),dp(6));attachBar.setBackgroundColor(Ui.BAR);TextView glyph=Ui.text(this,"📷",16,Ui.TEXT,false);glyph.setPadding(dp(2),0,dp(4),0);attachBar.addView(glyph);attachLabel=Ui.text(this,"",13,Ui.TEXT,false);attachLabel.setMaxLines(1);attachLabel.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);attachBar.addView(attachLabel,new LinearLayout.LayoutParams(0,-2,1));TextView dropAttach=Ui.text(this,"×",28,Ui.SUB,false);dropAttach.setGravity(Gravity.CENTER);dropAttach.setOnClickListener(v->clearAttachment());attachBar.addView(dropAttach,new LinearLayout.LayoutParams(dp(44),dp(44)));attachBar.setVisibility(View.GONE);column.addView(attachBar,match(-2));
        column.addView(buildComposer(),match(-2));Ui.keepAboveKeyboard(root,column);setContentView(root);}

    private View buildHeader(){LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);bar.setPadding(dp(2),0,dp(2),0);bar.setBackgroundColor(Ui.BAR);ImageButton menu=Ui.icon(this,R.drawable.ic_menu,"Sessions");menu.setOnClickListener(v->showSessionsDrawer());bar.addView(menu,new LinearLayout.LayoutParams(dp(52),dp(56)));TextView avatar=Ui.avatar(this,title,Ui.BLUE,39);avatar.setOnClickListener(v->showSessionInfo());bar.addView(avatar,new LinearLayout.LayoutParams(dp(39),dp(39)));LinearLayout names=new LinearLayout(this);names.setOrientation(LinearLayout.VERTICAL);names.setPadding(dp(10),0,0,0);titleView=Ui.text(this,title,16,Ui.TEXT,true);titleView.setSingleLine(true);subView=Ui.text(this,modelLine(),12,Ui.BLUE,false);subView.setOnClickListener(v->showModelPicker());names.addView(titleView);names.addView(subView);names.setOnClickListener(v->showSessionInfo());bar.addView(names,new LinearLayout.LayoutParams(0,-2,1));ImageButton more=Ui.icon(this,R.drawable.ic_more,"More");more.setOnClickListener(v->showMore());bar.addView(more,new LinearLayout.LayoutParams(dp(52),dp(56)));return bar;}

    private View buildComposer(){LinearLayout outer=new LinearLayout(this);outer.setGravity(Gravity.BOTTOM);outer.setPadding(dp(6),dp(6),dp(6),dp(8));outer.setBackgroundColor(Ui.BG);LinearLayout pill=new LinearLayout(this);pill.setGravity(Gravity.BOTTOM);pill.setBackground(Ui.stroke(this,Ui.SURFACE,Ui.LINE,22));ImageButton attach=Ui.icon(this,R.drawable.ic_bolt,"Quick actions");attach.setOnClickListener(v->showActionSheet());pill.addView(attach,new LinearLayout.LayoutParams(dp(46),dp(46)));ImageButton clip=Ui.icon(this,R.drawable.ic_attach,"Attach photo or file");clip.setOnClickListener(v->showAttachSheet());pill.addView(clip,new LinearLayout.LayoutParams(dp(46),dp(46)));composer=new EditText(this);composer.setTextColor(Ui.TEXT);composer.setHintTextColor(Ui.FAINT);composer.setHint("Message");composer.setTextSize(16);composer.setBackgroundColor(Color.TRANSPARENT);composer.setPadding(0,dp(11),dp(6),dp(10));composer.setMinLines(1);composer.setMaxLines(5);composer.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);composer.setImeOptions(EditorInfo.IME_ACTION_SEND);composer.setOnEditorActionListener((v,a,e)->{if(a==EditorInfo.IME_ACTION_SEND){sendComposer();return true;}return false;});composer.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int b,int c){updateComposerState(s.toString());}public void afterTextChanged(Editable e){}});pill.addView(composer,new LinearLayout.LayoutParams(0,-2,1));outer.addView(pill,new LinearLayout.LayoutParams(0,-2,1));sendMic=Ui.icon(this,R.drawable.ic_mic,"Voice message");sendMic.setImageTintList(ColorStateList.valueOf(Color.WHITE));sendMic.setBackground(Ui.circle(Ui.BLUE));sendMic.setOnClickListener(v->{if(busy)stopRun();else if(composer.getText().toString().trim().isEmpty())startVoice();else sendComposer();});LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(dp(46),dp(46));sp.setMargins(dp(6),0,0,0);outer.addView(sendMic,sp);return outer;}

    private void updateComposerState(String text){boolean has=!text.trim().isEmpty();sendMic.setImageResource(busy?R.drawable.ic_stop:has?R.drawable.ic_send:R.drawable.ic_mic);renderCommandSuggestions(text);}

    private void renderCommandSuggestions(String text){commandPanel.removeAllViews();String q=text.trim();if(!q.startsWith("/")||q.contains(" ")||q.contains("\n")){commandPanel.setVisibility(View.GONE);return;}String needle=q.substring(1).toLowerCase(Locale.ROOT);int count=0;for(String[] c:COMMANDS){if(!c[0].startsWith(needle))continue;LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(16),dp(6),dp(12),dp(6));TextView cmd=Ui.text(this,"/"+c[0],14,Ui.BLUE,true);cmd.setTypeface(Typeface.MONOSPACE);row.addView(cmd,new LinearLayout.LayoutParams(dp(100),dp(40)));row.addView(Ui.text(this,c[1],13,Ui.SUB,false),new LinearLayout.LayoutParams(0,-2,1));String name=c[0];row.setOnClickListener(v->{boolean args=name.equals("new")||name.equals("steer")||name.equals("fork")||name.equals("rename");composer.setText("/"+name+(args?" ":""));composer.setSelection(composer.length());if(!args)sendComposer();});commandPanel.addView(row,match(50));if(++count>=6)break;}commandPanel.setVisibility(count==0?View.GONE:View.VISIBLE);}

    private void loadMessages(){messages.removeAllViews();TextView loading=Ui.text(this,"Loading messages…",12,Ui.SUB,true);loading.setGravity(Gravity.CENTER);loading.setPadding(0,dp(28),0,0);messages.addView(loading,match(70));network.submit(()->{try{List<HermesApi.Message> loaded=api.messages(sessionId);runOnUiThread(()->{history.clear();history.addAll(loaded);renderMessages();handleIncomingPrompt();});}catch(Exception e){runOnUiThread(()->{messages.removeAllViews();systemBubble("Could not load this session: "+e.getMessage(),Ui.RED);});}});}

    /** Handles EXTRA_PROMPT (+ optional EXTRA_IMAGES / EXTRA_AUTOSEND) from AskActivity, the voice overlay or a "use in chat" shortcut. */
    private void handleIncomingPrompt(){
        String prompt=getIntent().getStringExtra(EXTRA_PROMPT);
        if(prompt==null||promptConsumed)return;
        promptConsumed=true;
        boolean autosend=getIntent().getBooleanExtra(EXTRA_AUTOSEND,true);
        java.util.ArrayList<android.net.Uri> images=getIntent().getParcelableArrayListExtra(EXTRA_IMAGES);
        android.net.Uri firstImage=(images!=null&&!images.isEmpty())?images.get(0):null;
        if(firstImage!=null){
            if(autosend) stageImage(firstImage,"photo",()->sendText(prompt));
            else{stageImage(firstImage,"photo",null);loadIntoComposer(prompt);}
        }else if(autosend) sendText(prompt);
        else loadIntoComposer(prompt);
    }

    private void renderMessages(){messages.removeAllViews();if(history.isEmpty()){TextView empty=Ui.text(this,"No messages yet\nSend the first message to Hermes",14,Ui.SUB,false);empty.setGravity(Gravity.CENTER);empty.setPadding(dp(20),dp(70),dp(20),dp(20));messages.addView(empty,match(150));return;}String lastDay="";for(HermesApi.Message m:history){String day=day(m.timestamp);if(!day.equals(lastDay)){datePill(day);lastDay=day;}if("tool".equals(m.role)&&m.pairedToolResult)continue;if("tool".equals(m.role)){for(HermesApi.ToolCall t:m.toolCalls)addToolCard(t);continue;}if(!m.content.isEmpty())addBubble(m);for(HermesApi.ToolCall t:m.toolCalls)addToolCard(t);}scrollBottom();}

    private void addBubble(HermesApi.Message m){boolean mine="user".equals(m.role);LinearLayout wrap=new LinearLayout(this);wrap.setGravity(mine?Gravity.END:Gravity.START);LinearLayout bubble=new LinearLayout(this);bubble.setOrientation(LinearLayout.VERTICAL);bubble.setPadding(dp(12),dp(8),dp(10),dp(5));bubble.setBackground(mine?Ui.gradient(this,0xff4a7ae8,0xff3b61c2,18):Ui.round(this,Ui.SURFACE,18));TextView body=Ui.text(this,m.content,15,Ui.TEXT,false);body.setLineSpacing(0,1.12f);bubble.addView(body);TextView time=Ui.text(this,time(m.timestamp)+(mine?"  ✓✓":""),10,mine?0xff9dc7f3:Ui.FAINT,false);time.setGravity(Gravity.END);time.setPadding(dp(18),dp(3),0,0);bubble.addView(time);bubble.setOnLongClickListener(v->{v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);showMessageActions(m,body);return true;});LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(-2,-2);bp.setMargins(mine?dp(54):0,dp(2),mine?0:dp(54),dp(2));wrap.addView(bubble,bp);messages.addView(wrap,match(-2));}

    private void addToolCard(HermesApi.ToolCall t){LinearLayout card=new LinearLayout(this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(10),dp(9),dp(8),dp(9));card.setBackground(Ui.stroke(this,Ui.RAISED,Ui.LINE,12));TextView icon=Ui.text(this,toolGlyph(t.name),15,Color.WHITE,true);icon.setGravity(Gravity.CENTER);icon.setBackground(Ui.round(this,toolColor(t.name),9));card.addView(icon,new LinearLayout.LayoutParams(dp(38),dp(38)));LinearLayout text=new LinearLayout(this);text.setOrientation(LinearLayout.VERTICAL);text.setPadding(dp(10),0,dp(6),0);TextView name=Ui.text(this,toolLabel(t.name),14,Ui.TEXT,true);text.addView(name);TextView summary=Ui.text(this,t.summary(),12,Ui.SUB,false);summary.setTypeface("terminal".equals(t.name)?Typeface.MONOSPACE:Typeface.DEFAULT);summary.setSingleLine(true);text.addView(summary);card.addView(text,new LinearLayout.LayoutParams(0,-2,1));int state="failed".equals(t.status)?Ui.RED:"running".equals(t.status)?Ui.AMBER:Ui.GREEN;TextView dot=Ui.text(this,"●",12,state,true);card.addView(dot,new LinearLayout.LayoutParams(dp(24),dp(38)));TextView arrow=Ui.text(this,"›",25,Ui.FAINT,false);arrow.setGravity(Gravity.CENTER);card.addView(arrow,new LinearLayout.LayoutParams(dp(22),dp(38)));card.setOnClickListener(v->openTool(t));LinearLayout.LayoutParams p=match(-2);p.setMargins(dp(8),dp(4),dp(8),dp(4));messages.addView(card,p);}

    private void openTool(HermesApi.ToolCall t){String result=t.result; if(result.length()>300000)result=result.substring(0,300000)+"\n\n[truncated in mobile viewer]";startActivity(new Intent(this,ToolDetailActivity.class).putExtra(ToolDetailActivity.EXTRA_NAME,t.name).putExtra(ToolDetailActivity.EXTRA_ARGS,t.arguments).putExtra(ToolDetailActivity.EXTRA_RESULT,result).putExtra(ToolDetailActivity.EXTRA_STATUS,t.status));}

    private void sendComposer(){String text=composer.getText().toString().trim();if(text.isEmpty())return;composer.setText("");commandPanel.setVisibility(View.GONE);CompanionCommand c=CompanionCommand.parse(text);if(c!=null){executeCommand(c);return;}sendText(text);}
    private void sendText(String text){if(busy){if(activeRunId==null){toast("Run is starting");return;}network.submit(()->{HermesApi.Result r=api.steerRun(activeRunId,text);runOnUiThread(()->toast(r.text));});return;}String payload=text;if(replyTarget!=null){String q=replyTarget.content.replace("\n","\n> ");if(q.length()>600)q=q.substring(0,600)+"…";payload="[Replying to "+replyTarget.role+"]\n> "+q+"\n\n"+text;clearReply();}HermesApi.Message user=new HermesApi.Message("user",(pendingImageData!=null?"📷 ":"")+text);addBubble(user);pending=Ui.text(this,"Hermes is thinking…",14,Ui.SUB,false);pending.setPadding(dp(14),dp(10),dp(14),dp(10));pending.setBackground(Ui.round(this,Ui.SURFACE,18));LinearLayout pw=new LinearLayout(this);pw.addView(pending);messages.addView(pw,match(-2));setBusy(true);scrollBottom();String finalPayload=payload;final String runSession=sessionId;lastDraft=text;
final String finalImage=pendingImageData;
final Object sendPayload=buildSendPayload(finalPayload,finalImage);
clearAttachment();
network.submit(()->api.streamChat(sessionId,sendPayload,new HermesApi.StreamListener(){StringBuilder all=new StringBuilder();public void onRunStarted(String id){runOnUiThread(()->{if(!runSession.equals(sessionId))return;activeRunId=id;runStrip.setText("●  Hermes is working · tap to stop");runStrip.setTextColor(Ui.AMBER);runStrip.setVisibility(View.VISIBLE);runStrip.setOnClickListener(v->stopRun());});}public void onDelta(String d){all.append(d);runOnUiThread(()->{if(!runSession.equals(sessionId))return;pending.setText(all.toString());pending.setTextColor(Ui.TEXT);scrollBottom();});}public void onTool(String state,String name,String preview){runOnUiThread(()->{if(!runSession.equals(sessionId))return;runStrip.setText(("started".equals(state)?"●  ":"✓  ")+toolLabel(name)+(preview.isEmpty()?"":" · "+preview));runStrip.setTextColor("failed".equals(state)?Ui.RED:"completed".equals(state)?Ui.GREEN:Ui.AMBER);});}public void onComplete(String finalText){runOnUiThread(()->{if(!runSession.equals(sessionId))return;setBusy(false);if(store.speakReplies()&&!finalText.isEmpty()&&tts!=null)tts.speak(finalText,TextToSpeech.QUEUE_FLUSH,null,"hermes");loadMessages();});}public void onError(String err){runOnUiThread(()->{if(!runSession.equals(sessionId))return;pending.setText("Failed · tap to retry");pending.setTextColor(Ui.RED);pending.setClickable(true);pending.setOnClickListener(v->{ViewGroup w=(ViewGroup)pending.getParent();if(w!=null)w.removeView(pending);setBusy(false);sendText(lastDraft==null?text:lastDraft);});setBusy(false);});}}));}

    private void setBusy(boolean value){busy=value;if(!value){activeRunId=null;runStrip.setVisibility(View.GONE);}updateComposerState(composer.getText().toString());}
    private void stopRun(){if(activeRunId==null){toast("No active run");return;}String id=activeRunId;runStrip.setText("Stopping…");network.submit(()->{HermesApi.Result r=api.stopRun(id);runOnUiThread(()->toast(r.text));});}

    private void executeCommand(CompanionCommand c){switch(c.name){case"new":createSession(c.args.isEmpty()?"New conversation":c.args);break;case"sessions":showSessionsDrawer();break;case"stop":stopRun();break;case"steer":if(c.args.isEmpty())toast("Use /steer message");else sendText(c.args);break;case"fork":forkSession(c.args);break;case"rename":if(c.args.isEmpty())toast("Use /rename title");else rename(c.args);break;case"delete":deleteSession();break;case"skills":loadCatalog(true);break;case"tools":loadCatalog(false);break;case"server":sendText("Audit the homelab critical services now. Failures first, then warnings and direct actions.");break;case"home":sendText("Check Home Assistant now. Show important state and anything requiring attention.");break;case"next":sendText("Give me the three highest-value next actions from our current context and offer to execute the first.");break;case"health":network.submit(()->{HermesApi.Result r=api.health();runOnUiThread(()->systemBubble(r.text,r.ok?Ui.GREEN:Ui.RED));});break;case"voice":startVoice();break;case"settings":startActivity(new Intent(this,SettingsActivity.class));break;case"assistant":openAssistantSettings();break;default:toast("Unknown command /"+c.name);}}

    private String lastDraft; private Dialog drawerDialog; private LinearLayout drawerList; private EditText drawerSearch; private final List<HermesApi.SessionInfo> drawerSessions=new ArrayList<>();

    private void showSessionsDrawer(){
        drawerDialog=new Dialog(this); drawerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Ui.BAR);
        LinearLayout hero=new LinearLayout(this); hero.setGravity(Gravity.CENTER_VERTICAL); hero.setPadding(dp(18),dp(22),dp(16),dp(18)); hero.setBackground(Ui.gradient(this,0xff262c34,0xff1a1e24,0));
        hero.addView(Ui.avatar(this,"Hermes",Ui.BLUE,56),new LinearLayout.LayoutParams(dp(56),dp(56)));
        LinearLayout identity=new LinearLayout(this); identity.setOrientation(LinearLayout.VERTICAL); identity.setPadding(dp(14),0,0,0); identity.addView(Ui.text(this,"Hermes",20,Ui.TEXT,true));
        TextView conn=Ui.text(this,host(store.endpoint()),12,Ui.SUB,false); identity.addView(conn); hero.addView(identity,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(hero,match(-2));
        View fresh=drawerRow(R.drawable.ic_new,Ui.BLUE,"New conversation","Start with a clean context"); fresh.setOnClickListener(v->{drawerDialog.dismiss();createSession("New conversation");}); root.addView(fresh,match(58));
        View capture=drawerRow(R.drawable.ic_compose,0xff318f88,"Capture","Voice, photo or text into the inbox"); capture.setOnClickListener(v->{drawerDialog.dismiss();openCaptureLane();}); root.addView(capture,match(58));
        View settings=drawerRow(R.drawable.ic_settings,0xff7658b6,"Settings","Connection, voice and appearance"); settings.setOnClickListener(v->{drawerDialog.dismiss();startActivity(new Intent(this,SettingsActivity.class));}); root.addView(settings,match(58));
        drawerSearch=new EditText(this); drawerSearch.setTextColor(Ui.TEXT); drawerSearch.setHintTextColor(Ui.FAINT); drawerSearch.setHint("Search conversations"); drawerSearch.setTextSize(14); drawerSearch.setSingleLine(true); drawerSearch.setPadding(dp(14),0,dp(14),0); drawerSearch.setBackground(Ui.stroke(this,Ui.RAISED,Ui.LINE,12));
        drawerSearch.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search,0,0,0); drawerSearch.setCompoundDrawablePadding(dp(10));
        drawerSearch.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int b,int c){} public void onTextChanged(CharSequence s,int a,int b,int c){renderDrawerList(s.toString());} public void afterTextChanged(Editable e){}});
        FrameLayout searchWrap=new FrameLayout(this); searchWrap.setPadding(dp(16),dp(8),dp(16),dp(4)); searchWrap.addView(drawerSearch,new FrameLayout.LayoutParams(-1,dp(42))); root.addView(searchWrap,match(-2));
        // No static section label here: renderDrawerList owns the headers (PINNED/RECENT/CONVERSATIONS)
        // and a second one printed the word twice.
        ScrollView scroll=new ScrollView(this); drawerList=new LinearLayout(this); drawerList.setOrientation(LinearLayout.VERTICAL);
        TextView loading=Ui.text(this,"Loading sessions…",13,Ui.SUB,false); loading.setPadding(dp(18),dp(18),0,0); drawerList.addView(loading); scroll.addView(drawerList); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        drawerDialog.setContentView(root); drawerDialog.show(); Window w=drawerDialog.getWindow(); if(w!=null){w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setGravity(Gravity.START);WindowManager.LayoutParams a=w.getAttributes();a.width=(int)(getResources().getDisplayMetrics().widthPixels*.9f);a.height=-1;a.dimAmount=.6f;w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);w.setAttributes(a);}
        loadDrawerSessions();
    }
    private void loadDrawerSessions(){network.submit(()->{try{List<HermesApi.SessionInfo> all=api.listSessions();runOnUiThread(()->{drawerSessions.clear();drawerSessions.addAll(all);renderDrawerList(drawerSearch==null?"":drawerSearch.getText().toString());});}catch(Exception e){runOnUiThread(()->{drawerList.removeAllViews();TextView err=Ui.text(this,"Could not load sessions · tap to retry",13,Ui.RED,false);err.setPadding(dp(18),dp(18),0,0);err.setClickable(true);err.setOnClickListener(v->{drawerList.removeAllViews();TextView l=Ui.text(this,"Loading sessions…",13,Ui.SUB,false);l.setPadding(dp(18),dp(18),0,0);drawerList.addView(l);loadDrawerSessions();});drawerList.addView(err);});}});}
    private void renderDrawerList(String query){if(drawerList==null)return;drawerList.removeAllViews();String q=query==null?null:query.trim().toLowerCase(Locale.ROOT);if(drawerSessions.isEmpty()){TextView t=Ui.text(this,"No conversations yet — start one above",13,Ui.SUB,false);t.setPadding(dp(18),dp(20),0,0);drawerList.addView(t);return;}java.util.List<HermesApi.SessionInfo> inbox=new java.util.ArrayList<>(),pinned=new java.util.ArrayList<>(),recent=new java.util.ArrayList<>();for(HermesApi.SessionInfo si:drawerSessions){if(q!=null&&!q.isEmpty()&&!si.displayTitle().toLowerCase(Locale.ROOT).contains(q)&&!n(si.preview,"").toLowerCase(Locale.ROOT).contains(q))continue;if(isInboxSession(si))inbox.add(si);else(si.pinned?pinned:recent).add(si);}if(!inbox.isEmpty()){drawerHeader("ESSENTIALS");for(HermesApi.SessionInfo si:inbox)drawerList.addView(sessionRow(si),match(72));}if(!pinned.isEmpty()){drawerHeader("PINNED");for(HermesApi.SessionInfo si:pinned)drawerList.addView(sessionRow(si),match(72));}if(!recent.isEmpty()){drawerHeader(pinned.isEmpty()&&inbox.isEmpty()?"CONVERSATIONS":"RECENT");for(HermesApi.SessionInfo si:recent)drawerList.addView(sessionRow(si),match(72));}if(inbox.isEmpty()&&pinned.isEmpty()&&recent.isEmpty()){TextView t=Ui.text(this,q==null||q.isEmpty()?"No conversations yet — start one above":"No matches in recent conversations",13,Ui.SUB,false);t.setPadding(dp(18),dp(20),0,0);drawerList.addView(t);}}
    private void drawerHeader(String t){TextView h=Ui.text(this,t,11,Ui.FAINT,true);h.setLetterSpacing(.09f);h.setPadding(dp(18),dp(12),0,dp(2));drawerList.addView(h,match(-2));}
    private View sessionRow(HermesApi.SessionInfo si){LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(14),dp(4),dp(12),dp(4));boolean active=si.id.equals(sessionId);row.setBackground(active?Ui.stroke(this,0x1f5a9cf4,0x335a9cf4,0):Ui.ripple(this,Color.TRANSPARENT,0));row.setClickable(true);row.setOnLongClickListener(v->{v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);showSessionActions(si);return true;});row.setOnClickListener(v->{drawerDialog.dismiss();if(busy&&activeRunId!=null){String id=activeRunId;Sheets.confirm(this,"Switch while running?","A response is still running. Stop it and open \""+si.displayTitle()+"\"?","Stop & switch",false,()->network.submit(()->{api.stopRun(id);runOnUiThread(()->{setBusy(false);switchSession(si);});}));}else switchSession(si);});TextView av=Ui.text(this,init(si.displayTitle()),15,Color.WHITE,true);av.setGravity(Gravity.CENTER);av.setBackground(active?Ui.gradient(this,0xff3a63b8,0xff4e7ff1,24):Ui.circle(isInboxSession(si)?0xff318f88:Ui.avatarColor(si.id)));row.addView(av,new LinearLayout.LayoutParams(dp(46),dp(46)));LinearLayout mid=new LinearLayout(this);mid.setOrientation(LinearLayout.VERTICAL);mid.setPadding(dp(12),0,dp(8),0);TextView name=Ui.text(this,si.displayTitle(),15,active?Ui.TEXT:0xffd6dce4,active);name.setSingleLine(true);mid.addView(name);TextView prev=Ui.text(this,previewOf(si),13,Ui.SUB,false);prev.setSingleLine(true);mid.addView(prev);row.addView(mid,new LinearLayout.LayoutParams(0,-2,1));LinearLayout right=new LinearLayout(this);right.setOrientation(LinearLayout.VERTICAL);right.setGravity(Gravity.END);right.setPadding(dp(4),dp(2),0,0);TextView when=Ui.text(this,relTime(si.lastActive),11,Ui.FAINT,false);when.setGravity(Gravity.END);right.addView(when);if(si.pinned){TextView pin=Ui.text(this,"PIN",9,Ui.FAINT,true);pin.setLetterSpacing(.08f);pin.setGravity(Gravity.END);pin.setPadding(dp(2),dp(6),0,0);right.addView(pin);}row.addView(right,new LinearLayout.LayoutParams(-2,-2));return row;}
    private static String init(String title){String clean=title==null?"":title.trim();return clean.isEmpty()?"?":clean.substring(0,1).toUpperCase(Locale.ROOT);}
    /** Sessions the Essentials inbox owns: follow-ups on captures, not Adrian's own conversations. */
    private static boolean isInboxSession(HermesApi.SessionInfo si){
        if(si==null)return false;
        String label=n(si.displayTitle(),"").trim().toLowerCase(Locale.ROOT);
        return label.startsWith("essentials");
    }
    private static String previewOf(HermesApi.SessionInfo si){String p=n(si.preview,"").trim();if(!p.isEmpty())return p;String m=n(si.model,"").trim();return m.isEmpty()?"No messages yet":"Model · "+m;}
    private static String relTime(double ts){if(ts<=0)return "";long t=(long)(ts*1000),diff=System.currentTimeMillis()-t;if(diff<60_000)return "now";if(diff<3_600_000)return (diff/60_000)+"m";if(diff<86_400_000)return (diff/3_600_000)+"h";java.util.Calendar a=java.util.Calendar.getInstance(),b=java.util.Calendar.getInstance();b.setTimeInMillis(t);if(a.get(java.util.Calendar.DAY_OF_YEAR)==b.get(java.util.Calendar.DAY_OF_YEAR)&&a.get(java.util.Calendar.YEAR)==b.get(java.util.Calendar.YEAR))return "now";a.add(java.util.Calendar.DAY_OF_YEAR,-1);if(a.get(java.util.Calendar.DAY_OF_YEAR)==b.get(java.util.Calendar.DAY_OF_YEAR)&&a.get(java.util.Calendar.YEAR)==b.get(java.util.Calendar.YEAR))return "yesterday";return new SimpleDateFormat("d MMM",Locale.getDefault()).format(b.getTime());}
    private View drawerRow(int icon,int color,String title,String subtitle){LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(16),dp(4),dp(12),dp(4));row.setBackground(Ui.ripple(this,Color.TRANSPARENT,0));android.widget.ImageView image=new android.widget.ImageView(this);image.setImageResource(icon);image.setImageTintList(ColorStateList.valueOf(Color.WHITE));image.setPadding(dp(9),dp(9),dp(9),dp(9));image.setBackground(Ui.gradient(this,color+0x00181818,color,11));row.addView(image,new LinearLayout.LayoutParams(dp(38),dp(38)));LinearLayout copy=new LinearLayout(this);copy.setOrientation(LinearLayout.VERTICAL);copy.setPadding(dp(14),0,0,0);TextView name=Ui.text(this,title,15,Ui.TEXT,false);name.setSingleLine(true);copy.addView(name);TextView sub=Ui.text(this,subtitle,12,Ui.SUB,false);sub.setSingleLine(true);copy.addView(sub);row.addView(copy,new LinearLayout.LayoutParams(0,-2,1));return row;}

    private void switchSession(HermesApi.SessionInfo s){setBusy(false);pending=null;sessionId=s.id;title=s.displayTitle();model=s.model;store.sessionId(s.id);titleView.setText(title);subView.setText(model.isEmpty()?"Hermes Agent":model);api=client();loadMessages();}
    private void createSession(String name){network.submit(()->{try{HermesApi.SessionInfo s=api.createSession(name);runOnUiThread(()->switchSession(s));}catch(Exception e){runOnUiThread(()->toast(e.getMessage()));}});}
    private void forkSession(String name){network.submit(()->{try{HermesApi.SessionInfo s=api.forkSession(sessionId,name.isEmpty()?title+" fork":name);runOnUiThread(()->switchSession(s));}catch(Exception e){runOnUiThread(()->toast(e.getMessage()));}});}
    private void rename(String name){network.submit(()->{HermesApi.Result r=api.renameSession(sessionId,name);runOnUiThread(()->{if(r.ok){title=name;titleView.setText(name);}toast(r.text);});});}
    private void deleteSession(){Sheets.confirm(this,"Delete conversation?","This permanently removes the server-side session and transcript.","Delete",true,()->network.submit(()->{HermesApi.Result r=api.deleteSession(sessionId);runOnUiThread(()->{toast(r.text);if(r.ok){startActivity(new Intent(this,MainActivity.class));finish();}});}));}

    private void showMessageActions(HermesApi.Message m,android.widget.TextView body){boolean mine="user".equals(m.role);Sheets.actions(this,mine?"Your message":"Hermes","Choose an action",
        Sheets.Item.of(R.drawable.ic_reply,Ui.BLUE,"Reply","Quote this message",()->beginReply(m)),
        Sheets.Item.of(R.drawable.ic_copy,0xff4d675f,"Copy","Copy the whole message",()->copy(m.content)),
        Sheets.Item.of(R.drawable.ic_edit,0xff916239,"Select text","Pick out part of it",()->enableSelection(body)),
        Sheets.Item.of(R.drawable.ic_send,0xff3f82d0,mine?"Edit & resend":"Use as draft","Load it back into the composer",()->loadIntoComposer(m.content)),
        Sheets.Item.of(R.drawable.ic_voice,0xff7658b6,"Read aloud","Speak this message",()->speak(m.content)),
        Sheets.Item.of(R.drawable.ic_share,0xff318f88,"Share","Send to another app",()->shareText(m.content)));}

    /**
     * Turn a bubble back into real selectable text.
     *
     * Bubbles are deliberately not selectable by default: a selectable TextView swallows the
     * long-press to start its own selection, which is what silently killed the action menu. So
     * selection is opt-in per message, and the framework's own copy/share toolbar takes over from
     * there.
     */
    private void enableSelection(final android.widget.TextView body){
        if(body==null){toast("This message cannot be selected");return;}
        body.setTextIsSelectable(true);
        body.setFocusableInTouchMode(true);
        body.setFocusable(true);
        body.requestFocus();
        // Dispatch a genuine press-and-hold: the framework only enters selection mode from its own
        // long-press runnable, so the down event has to be held for real time (a synthetic
        // down/up pair sent back to back is ignored).
        body.postDelayed(()->{
            try{
                final float x=body.getWidth()/2f, y=Math.max(10f,body.getHeight()/2f);
                final long t=android.os.SystemClock.uptimeMillis();
                final android.view.MotionEvent down=android.view.MotionEvent.obtain(t,t,android.view.MotionEvent.ACTION_DOWN,x,y,0);
                down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                body.dispatchTouchEvent(down);
                body.postDelayed(()->{
                    try{
                        long n=android.os.SystemClock.uptimeMillis();
                        android.view.MotionEvent up=android.view.MotionEvent.obtain(n,n,android.view.MotionEvent.ACTION_UP,x,y,0);
                        up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                        body.dispatchTouchEvent(up);
                        up.recycle();
                    }catch(Throwable ignored){}finally{down.recycle();}
                },900);
            }catch(Throwable ignored){}
        },400);
    }
    private void loadIntoComposer(String text){composer.setText(text);composer.setSelection(composer.getText().length());composer.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(composer,InputMethodManager.SHOW_IMPLICIT);}
    private void speak(String text){try{if(tts!=null)tts.speak(text,TextToSpeech.QUEUE_FLUSH,null,null);else toast("Voice not ready yet");}catch(Throwable t){toast("Cannot read this aloud");}}
    private void shareText(String text){try{startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),"Share"));}catch(Throwable t){toast("Nothing to share to");}}
    private void beginReply(HermesApi.Message m){replyTarget=m;String value=m.content.length()>120?m.content.substring(0,120)+"…":m.content;replyText.setText(value);replyBar.setVisibility(View.VISIBLE);composer.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(composer,InputMethodManager.SHOW_IMPLICIT);}
    private void clearReply(){replyTarget=null;replyBar.setVisibility(View.GONE);}

    // ── attachments ──────────────────────────────────────────────────────────────────────────────
    // A photo is sent inline as a vision part, so it needs no upload hop; anything else is uploaded
    // as an artifact and referenced by id, which is the only path the gateway accepts for files.

    private void showAttachSheet(){Sheets.actions(this,"Attach","A photo goes straight to Hermes as an image",
        Sheets.Item.of(R.drawable.ic_attach,Ui.BLUE,"Take photo","Use the camera",this::takePhoto),
        Sheets.Item.of(R.drawable.ic_attach,0xff4d675f,"Choose photo","Pick from the gallery",this::pickPhoto),
        Sheets.Item.of(R.drawable.ic_share,0xff916239,"Choose file","Any document",this::pickFile));}

    private void takePhoto(){
        try{
            android.content.ContentValues v=new android.content.ContentValues();
            v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,"hermes-"+System.currentTimeMillis()+".jpg");
            v.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
            pendingCameraUri=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
            startActivityForResult(new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT,pendingCameraUri),CAMERA_REQ);
        }catch(Throwable t){toast("No camera app available");}
    }
    private void pickPhoto(){try{startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"),GALLERY_REQ);}catch(Throwable t){toast("No gallery available");}}
    private void pickFile(){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),FILE_REQ);}catch(Throwable t){toast("No file picker available");}}

    /** A photo rides as a vision part next to the text; without one the payload stays a plain string. */
    private Object buildSendPayload(String text,String imageDataUrl){
        return payload(text, imageDataUrl==null?null:java.util.Collections.singletonList(imageDataUrl));
    }

    /** Builds a chat payload: plain text, or (with images) the multi-part vision-message shape the gateway expects. */
    public static Object payload(String text, List<String> imageDataUrls){
        if(imageDataUrls==null||imageDataUrls.isEmpty())return text;
        try{
            org.json.JSONArray parts=new org.json.JSONArray();
            parts.put(new org.json.JSONObject().put("type","text").put("text",text));
            for(String url:imageDataUrls) parts.put(new org.json.JSONObject().put("type","image_url").put("image_url",new org.json.JSONObject().put("url",url)));
            return parts;
        }catch(Exception e){return text;}
    }

    private void handleAttachmentResult(int req,int res,Intent data){
        // Voice results arrive through the same hook; only our own request codes matter here.
        if(req!=CAMERA_REQ&&req!=GALLERY_REQ&&req!=FILE_REQ)return;
        if(res!=RESULT_OK)return;
        try{
            if(req==CAMERA_REQ){if(pendingCameraUri!=null)stageImage(pendingCameraUri,"photo",null);}
            else{
                android.net.Uri uri=data==null?null:data.getData();
                if(uri==null){toast("Nothing selected");return;}
                String type=getContentResolver().getType(uri);
                if(req==GALLERY_REQ||(type!=null&&type.startsWith("image/")))stageImage(uri,"photo",null);
                else stageFile(uri);
            }
        }catch(Throwable t){CrashReporter.show(this,t);}
    }

    /** Downscale first: a 12 MP photo would otherwise be a multi-megabyte request body. onReady (if given) fires on the UI thread once staged. */
    private void stageImage(final android.net.Uri uri,final String label,final Runnable onReady){
        network.submit(()->{
            try{
                android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds=true;
                java.io.InputStream b=getContentResolver().openInputStream(uri);
                android.graphics.BitmapFactory.decodeStream(b,null,bounds);if(b!=null)b.close();
                int sample=1;
                while(bounds.outWidth/sample>1600||bounds.outHeight/sample>1600)sample*=2;
                android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();
                opts.inSampleSize=sample;
                java.io.InputStream in=getContentResolver().openInputStream(uri);
                android.graphics.Bitmap bmp=android.graphics.BitmapFactory.decodeStream(in,null,opts);if(in!=null)in.close();
                if(bmp==null){runOnUiThread(()->toast("Could not read that image"));return;}
                int w=bmp.getWidth(),h=bmp.getHeight();
                java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG,80,out);
                bmp.recycle();
                final String url="data:image/jpeg;base64,"+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
                runOnUiThread(()->{setAttachment(label,url,w+"×"+h);if(onReady!=null)onReady.run();});
            }catch(Throwable t){runOnUiThread(()->toast("Could not read that image"));}
        });
    }

    private void stageFile(final android.net.Uri uri){
        network.submit(()->{
            try{
                java.io.InputStream in=getContentResolver().openInputStream(uri);
                java.io.ByteArrayOutputStream buf=new java.io.ByteArrayOutputStream();
                byte[] chunk=new byte[65536];int n;long total=0;
                while((n=in.read(chunk))>0){total+=n;if(total>20L*1024*1024)break;buf.write(chunk,0,n);}
                in.close();
                final String name=queryName(uri);
                final String id=api.uploadArtifact(name,getContentResolver().getType(uri),buf.toByteArray());
                runOnUiThread(()->sendText("Attached file: "+name+(id==null||id.isEmpty()?"":" (artifact "+id+")")+". Read it and summarise what matters."));
            }catch(Throwable t){runOnUiThread(()->toast("Upload failed: "+t.getMessage()));}
        });
    }

    private String queryName(android.net.Uri uri){
        android.database.Cursor c=null;
        try{
            c=getContentResolver().query(uri,null,null,null,null);
            if(c!=null&&c.moveToFirst()){int i=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);if(i>=0&&c.getString(i)!=null)return c.getString(i);}
        }catch(Throwable ignored){}finally{if(c!=null)c.close();}
        return "file";
    }

    private void setAttachment(String name,String dataUrl,String size){
        pendingImageData=dataUrl;pendingImageName=name;
        attachLabel.setText(name+(size==null||size.isEmpty()?"":" · "+size)+"  ·  sends with your next message");
        attachBar.setVisibility(View.VISIBLE);
    }
    private void clearAttachment(){
        pendingImageData=null;pendingImageName=null;
        if(attachBar!=null)attachBar.setVisibility(View.GONE);
    }

    /** Both lanes are siblings: from any conversation you can always reach the capture inbox. */
    private void openCaptureLane(){
        if(!store.essentialsReady()){toast("Set the capture URL and token in Settings first");return;}
        startActivity(new Intent(this,EssentialsActivity.class)
                .putExtra(EssentialsActivity.EXTRA_BASE,store.essentialsBase())
                .putExtra(EssentialsActivity.EXTRA_TOKEN,store.essentialsToken()));
    }
    private void showMore(){Sheets.actions(this,"Conversation",title,
        Sheets.Item.of(R.drawable.ic_assistant,0xff3f82d0,"Change model","Pick the model for this conversation",this::showModelPicker),
        Sheets.Item.of(R.drawable.ic_info,0xff4d675f,"Session info",model,this::showSessionInfo),
        Sheets.Item.of(R.drawable.ic_compose,0xff318f88,"Capture inbox","The dump inbox: voice, photo, text",this::openCaptureLane),
        Sheets.Item.of(R.drawable.ic_edit,0xff3f82d0,"Rename","Change the conversation title",()->prompt("Rename conversation",title,this::rename)),
        Sheets.Item.of(R.drawable.ic_fork,0xff7658b6,"Fork","Branch from this context",()->prompt("Fork conversation",title+" fork",this::forkSession)),
        Sheets.Item.of(R.drawable.ic_skills,0xff916239,"Installed skills","Browse assistant capabilities",()->loadCatalog(true)),
        Sheets.Item.of(R.drawable.ic_tools,0xff4d675f,"Available tools","Inspect connected toolsets",()->loadCatalog(false)),
        Sheets.Item.of(R.drawable.ic_share,0xff3f82d0,"Export chat","Share the loaded messages as text",this::shareTranscript),
        Sheets.Item.of(R.drawable.ic_settings,0xff7658b6,"Settings","Connection, voice and appearance",()->startActivity(new Intent(this,SettingsActivity.class))),
        Sheets.Item.danger(R.drawable.ic_delete,"Delete conversation","Remove session and transcript",this::deleteSession));}
    private void showSessionInfo(){Sheets.info(this,title,"Current Hermes conversation",new String[][]{{"Session",sessionId},{"Model",n(model,"Default provider model")},{"Endpoint",store.endpoint()}});}

    /** The header's model line. Tapping it switches model, so it reads as interactive. */
    private String modelLine(){return (model==null||model.isEmpty()||"null".equalsIgnoreCase(model)?"Default model":model)+"  ▾";}

    /** Model picker: the gateway's catalog, filtered as he types, applied server-side. */
    private void showModelPicker(){
        final String sid=sessionId;
        network.submit(()->{
            try{
                final List<HermesApi.ModelOption> options=api.modelOptions();
                final List<Sheets.Choice> choices=new ArrayList<>();
                for(HermesApi.ModelOption o:options)choices.add(new Sheets.Choice(o.id,o.current?o.provider+" · current":o.provider,o.current));
                // 291 models are unusable as a flat list: put the active one first, keep the rest grouped.
                java.util.Collections.sort(choices,new java.util.Comparator<Sheets.Choice>(){public int compare(Sheets.Choice x,Sheets.Choice y){return (y.selected?1:0)-(x.selected?1:0);}});
                runOnUiThread(()->{
                    if(choices.isEmpty()){toast("The gateway reported no usable models");return;}
                    Sheets.picker(this,"Model","Now: "+(model.isEmpty()?"default provider model":model)+" · "+choices.size()+" available",choices,choice->{
                        HermesApi.ModelOption pick=null;
                        for(HermesApi.ModelOption o:options)if(o.id.equals(choice.title)&&(choice.subtitle==null||choice.subtitle.startsWith(o.provider))){pick=o;break;}
                        final String provider=pick==null?"":pick.provider;
                        network.submit(()->{
                            HermesApi.Result r=api.setSessionModel(sid,provider,choice.title);
                            runOnUiThread(()->{toast(r.text);if(r.ok){model=choice.title;if(subView!=null)subView.setText(modelLine());}});
                        });
                    });
                });
            }catch(Exception e){runOnUiThread(()->toast("Could not load models: "+e.getMessage()));}
        });
    }

    /** Long-press on a conversation in the drawer. */
    private void showSessionActions(final HermesApi.SessionInfo si){
        Sheets.actions(this,si.displayTitle(),si.pinned?"Pinned conversation":"Conversation actions",
            Sheets.Item.of(R.drawable.ic_edit,0xff3f82d0,"Rename","Change the title",()->prompt("Rename conversation",si.displayTitle(),value->network.submit(()->{HermesApi.Result r=api.renameSession(si.id,value);runOnUiThread(()->{toast(r.text);loadDrawerSessions();});}))),
            Sheets.Item.of(R.drawable.ic_session,0xff7658b6,si.pinned?"Unpin":"Pin",si.pinned?"Move out of the pinned group":"Keep this at the top of the drawer",()->network.submit(()->{HermesApi.Result r=api.pinSession(si.id,!si.pinned);runOnUiThread(()->{toast(r.text);loadDrawerSessions();});})),
            Sheets.Item.of(R.drawable.ic_fork,0xff916239,"Fork","Branch a copy of this context",()->prompt("Fork conversation",si.displayTitle()+" fork",value->network.submit(()->{try{api.forkSession(si.id,value);runOnUiThread(()->{toast("Forked");loadDrawerSessions();});}catch(Exception e){runOnUiThread(()->toast("Fork failed: "+e.getMessage()));}}))),
            Sheets.Item.of(R.drawable.ic_info,0xff4d675f,"Session info",n(si.model,""),()->Sheets.info(this,si.displayTitle(),"Conversation",new String[][]{{"Session",si.id},{"Model",n(si.model,"Default provider model")},{"Messages",String.valueOf(si.messageCount)}})),
            Sheets.Item.danger(R.drawable.ic_delete,"Delete","Remove the session and its transcript",()->Sheets.confirm(this,"Delete conversation?","This permanently removes the server-side session and transcript.","Delete",true,()->network.submit(()->{
                HermesApi.Result r=api.deleteSession(si.id);
                runOnUiThread(()->{
                    toast(r.text);
                    if(si.id.equals(sessionId)){startActivity(new Intent(this,MainActivity.class));finish();}
                    else loadDrawerSessions();
                });
            }))));
    }
    private void prompt(String title,String value,java.util.function.Consumer<String> done){Sheets.input(this,title,"Changes apply to the current server-side session.",value,"Enter a title",done);}

    private void showActionSheet(){Sheets.actions(this,"Hermes actions","Fast paths into real assistant work",
        Sheets.Item.of(R.drawable.ic_server,0xff4d675f,"Audit server","Check critical homelab services",()->sendText("Audit the homelab critical services now. Failures first.")),
        Sheets.Item.of(R.drawable.ic_home,0xff318f88,"Home Assistant","Show anything requiring attention",()->sendText("Check Home Assistant now and show anything requiring attention.")),
        Sheets.Item.of(R.drawable.ic_next,0xff3f82d0,"Next actions","Prioritize the current context",()->sendText("Give me the three highest-value next actions from our current context and offer to execute the first.")),
        Sheets.Item.of(R.drawable.ic_skills,0xff916239,"Skills","Browse installed capabilities",()->loadCatalog(true)),
        Sheets.Item.of(R.drawable.ic_tools,0xff4d675f,"Tools","Browse connected toolsets",()->loadCatalog(false)),
        Sheets.Item.of(R.drawable.ic_new,Ui.BLUE,"New conversation","Start with clean context",()->createSession("New conversation")));}

    private void loadCatalog(boolean skills){network.submit(()->{try{List<String> items=skills?api.skills():api.toolsets();runOnUiThread(()->showCatalog(skills?"Installed skills":"Available tools",items));}catch(Exception e){runOnUiThread(()->toast(e.getMessage()));}});}
    private void showCatalog(String title,List<String> items){Sheets.list(this,title,items.size()+" available",items);}

    private void startVoice(){if(Build.VERSION.SDK_INT>=23&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_REQ);return;}try{Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PROMPT,"Speak to Hermes").putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3);voiceAutoSend=true;startActivityForResult(i,VOICE_REQ);}catch(Exception e){toast("No speech recognizer installed");}}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);handleAttachmentResult(request,result,data);if(request==VOICE_REQ&&result==RESULT_OK&&data!=null){ArrayList<String> r=data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);if(r!=null&&!r.isEmpty()){composer.setText(r.get(0));composer.setSelection(composer.length());if(voiceAutoSend){voiceAutoSend=false;sendComposer();}}}}
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] g){super.onRequestPermissionsResult(request,p,g);if(request==MIC_REQ&&g.length>0&&g[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)startVoice();}
    private void openAssistantSettings(){try{startActivity(new Intent("android.settings.VOICE_INPUT_SETTINGS"));}catch(Exception e){startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));}}
    private void initTts(){tts=new TextToSpeech(this,status->{if(status==TextToSpeech.SUCCESS)tts.setLanguage(Locale.getDefault());});}

    private void systemBubble(String text,int color){TextView v=Ui.text(this,text,12,color,true);v.setGravity(Gravity.CENTER);v.setPadding(dp(12),dp(7),dp(12),dp(7));v.setBackground(Ui.round(this,0xcc1c2535,99));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.gravity=Gravity.CENTER_HORIZONTAL;p.setMargins(0,dp(6),0,dp(6));messages.addView(v,p);scrollBottom();}
    private void datePill(String day){TextView v=Ui.text(this,day.toUpperCase(Locale.ROOT),10,Ui.SUB,true);v.setLetterSpacing(.06f);v.setGravity(Gravity.CENTER);v.setPadding(dp(12),dp(5),dp(12),dp(5));v.setBackground(Ui.round(this,0xcc2a303a,99));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.gravity=Gravity.CENTER_HORIZONTAL;p.setMargins(0,dp(8),0,dp(6));messages.addView(v,p);}
    private void scrollBottom(){scroller.post(()->scroller.fullScroll(View.FOCUS_DOWN));}
    private void toast(String s){Toast.makeText(this,s==null?"Done":s,Toast.LENGTH_SHORT).show();}
    private void copy(String s){((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Hermes",s));toast("Copied");}
    private static String n(String s,String f){return s==null||s.isEmpty()?f:s;}
    private static String time(double ts){return ts<=0?new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date()):new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date((long)(ts*1000)));}
    private static String day(double ts){if(ts<=0)return "Today";java.util.Calendar a=java.util.Calendar.getInstance(),b=java.util.Calendar.getInstance();b.setTimeInMillis((long)(ts*1000));if(a.get(java.util.Calendar.YEAR)==b.get(java.util.Calendar.YEAR)&&a.get(java.util.Calendar.DAY_OF_YEAR)==b.get(java.util.Calendar.DAY_OF_YEAR))return "Today";a.add(java.util.Calendar.DAY_OF_YEAR,-1);if(a.get(java.util.Calendar.YEAR)==b.get(java.util.Calendar.YEAR)&&a.get(java.util.Calendar.DAY_OF_YEAR)==b.get(java.util.Calendar.DAY_OF_YEAR))return "Yesterday";return new SimpleDateFormat("d MMMM",Locale.getDefault()).format(b.getTime());}
    private static String host(String endpoint){try{java.net.URL u=new java.net.URL(endpoint);return u.getHost();}catch(Exception e){return endpoint;}}
    private static String toolLabel(String name){if(name==null)return "Tool";String x=name.replace('_',' ');return Character.toUpperCase(x.charAt(0))+x.substring(1);}
    private static String toolGlyph(String n){if("terminal".equals(n))return ">_";if(n!=null&&n.startsWith("web"))return "W";if(n!=null&&n.contains("file"))return "F";if(n!=null&&n.contains("browser"))return "B";return "T";}
    private static int toolColor(String n){if("terminal".equals(n))return 0xff4f635f;if(n!=null&&n.startsWith("web"))return 0xff4f86c6;if(n!=null&&n.contains("file"))return 0xffb07a47;return 0xff6f64c2;}

    private final class ChatCanvasView extends View {private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);ChatCanvasView(){super(ChatActivity.this);p.setStrokeWidth(dp(1));}protected void onDraw(Canvas c){c.drawColor(Ui.BG);p.setColor(0x0d94a1b3);for(int y=dp(28);y<getHeight();y+=dp(62))for(int x=((y/dp(62))%2)*dp(32);x<getWidth();x+=dp(64)){c.drawCircle(x,y,dp(1),p);c.drawLine(x,y,x+dp(18),y+dp(18),p);}}}
    private void shareTranscript(){StringBuilder sb=new StringBuilder();sb.append(title==null?"Hermes":title).append(" · Hermes session\n\n");for(HermesApi.Message m:history){if("tool".equals(m.role))continue;String body=(m.content==null?"":m.content.trim());if(m.toolName!=null&&!m.toolName.isEmpty()){sb.append("• tool: ").append(m.toolName).append("\n");continue;}if(body.isEmpty())continue;sb.append("user".equals(m.role)?"You: ":"Hermes: ").append(body).append("\n\n");}Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_SUBJECT,title+" · Hermes transcript");i.putExtra(Intent.EXTRA_TEXT,sb.toString().trim());try{startActivity(Intent.createChooser(i,"Export conversation"));}catch(Exception e){toast("Nothing to share yet");}}
    @Override public void onBackPressed(){
        if(drawerDialog!=null&&drawerDialog.isShowing()){drawerDialog.dismiss();return;}
        if(replyBar.getVisibility()==View.VISIBLE){clearReply();return;}
        if(commandPanel.getVisibility()==View.VISIBLE){commandPanel.setVisibility(View.GONE);return;}
        moveTaskToBack(true);
    }
    @Override protected void onDestroy(){super.onDestroy();network.shutdownNow();if(tts!=null)tts.shutdown();}
}
