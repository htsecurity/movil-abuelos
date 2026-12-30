package org.abueloos.os;

import android.app.*;
import android.content.*;
import android.os.*;
import android.webkit.*;
import android.media.*;
import org.json.*;
import java.util.*;

public final class CallBell extends Service {
    static final String RING="family-ring-v2", STATUS="family-ready-v2";
    static final int NOTICE=47215,INCOMING=47216;
    static final Handler ui=new Handler(Looper.getMainLooper());
    static CallBell instance;
    static boolean active;
    static boolean busy(){return active||AbueloInCallService.currentCall()!=null;}
    static boolean allowed(Context c){
        return !Lines.prefs(c).getBoolean("paused",false)&&c.getSystemService(NotificationManager.class).areNotificationsEnabled()
            &&!Lines.all(c).isEmpty();
    }
    static void ensure(Context c){
        Intent i=new Intent(c,CallBell.class);
        try{
            if(!allowed(c)){if(instance!=null)c.stopService(i);return;}
            if(instance==null)c.startForegroundService(i);else instance.refresh();
        }catch(RuntimeException ignored){}
    }
    public static final class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent i){
            // Same deadline as AbueloCoreService: at boot her home screen may be opening on this thread.
            Context app=c.getApplicationContext();PendingResult done=goAsync();
            AbueloCoreService.whenMainThreadFree(()->{ensure(app);done.finish();});
        }
    }
    public static final class Decline extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent i){
            if(instance!=null&&instance.isCurrent(i.getStringExtra("ring")))instance.clear(true);
        }
    }
    NotificationManager nm;
    WebView web;
    String identity="",ring="",line="",from="";
    long expires;
    boolean ready;
    Runnable timeout=()->clear(true);
    final Runnable monitor=new Runnable(){public void run(){
        if(instance!=CallBell.this)return;
        refresh();
        if(web!=null)web.evaluateJavascript("typeof wake==='function'&&wake()",null);
        ui.postDelayed(this,45000);
    }};
    final BroadcastReceiver wake=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
        if(!ring.isEmpty()&&!isCurrent(ring))clear(false);
        if(web!=null)web.evaluateJavascript("typeof wake==='function'&&wake()",null);
    }};
    @Override public void onCreate(){
        super.onCreate();instance=this;
        nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(STATUS,AppText.get(R.string.video_available_channel),2));
        NotificationChannel calls=new NotificationChannel(RING,AppText.get(R.string.video_calls),4);
        calls.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build());
        calls.enableVibration(true);calls.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);nm.createNotificationChannel(calls);
        startForeground(NOTICE,status());
        registerReceiver(wake,new IntentFilter(Intent.ACTION_SCREEN_ON));
        ui.postDelayed(monitor,45000);
    }
    Notification status(){
        return new Notification.Builder(this,STATUS).setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(ready?AppText.get(R.string.video_ready):AppText.get(R.string.video_connecting)).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this,91,new Intent(this,LinesActivity.class),PendingIntent.FLAG_IMMUTABLE)).build();
    }
    @Override public int onStartCommand(Intent i,int flags,int startId){refresh();return START_STICKY;}
    @Override public IBinder onBind(Intent i){return null;}
    void refresh(){
        if(!allowed(this)){stopSelf();return;}
        try{
            JSONArray cfg=new JSONArray();
            for(Lines.Line l:Lines.all(this))cfg.put(l.config(this));
            String key=cfg.toString();if(identity.equals(key)&&web!=null)return;
            close();identity=key;
            String html;
            try(java.io.InputStream in=getResources().openRawResource(R.raw.bell);java.util.Scanner sc=new java.util.Scanner(in,"UTF-8")){html=sc.useDelimiter("\\A").next();}
            WebView w=web=new WebView(this);
            w.getSettings().setJavaScriptEnabled(true);w.getSettings().setAllowFileAccess(false);w.getSettings().setAllowContentAccess(false);
            w.addJavascriptInterface(new Object(){
                @JavascriptInterface public void event(String id,String data){ui.post(()->{if(web==w)handle(id,data);});}
                @JavascriptInterface public void status(boolean ok){ui.post(()->{
                    if(web!=w)return;
                    ready=ok;nm.notify(NOTICE,CallBell.this.status());
                });}
            },"Bell");
            w.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
                @Override public void onPageFinished(WebView v,String url){
                    if(web==v&&url.equals("https://bell.invalid/"))v.evaluateJavascript("start("+key+")",null);
                }
                @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail reason){
                    if(v==web){close();ui.postDelayed(()->{if(instance==CallBell.this)refresh();},5000);}return true;
                }
            });
            w.loadDataWithBaseURL("https://bell.invalid/",html,"text/html","UTF-8",null);
        }catch(Exception e){close();}
    }
    static boolean send(String line,String kind,String id,String to,String payload){
        CallBell s=instance;if(s==null||!s.ready||s.web==null||Lines.find(s,line)==null)return false;
        s.web.evaluateJavascript("post("+JSONObject.quote(line)+","+JSONObject.quote(kind)+","+JSONObject.quote(id)+","+JSONObject.quote(to)+","+JSONObject.quote(payload)+")",null);return true;
    }
    boolean isCurrent(String id){return id!=null&&!id.isEmpty()&&id.equals(ring)&&SystemClock.elapsedRealtime()<expires&&Lines.find(this,line)!=null;}
    void handle(String key,String data){
        try{
            Lines.Line contact=Lines.find(this,key);if(contact==null||!allowed(this))return;
            JSONObject p=new JSONObject(data);
            String kind=p.getString("kind"),id=p.getString("id"),sender=p.getString("from");
            if(id.length()>64||sender.length()>64)return;
            if(kind.equals("assist")||kind.equals("received")){HelpDesk.receive(this,contact,p);return;}
            if(kind.equals("bye")){if(id.equals(ring)&&key.equals(line)&&from.equals(sender))clear(false);return;}
            if(!kind.equals("invite")||busy()||StatusCenter.callStarting()||!ring.isEmpty())return;
            long left=30000-Math.abs(System.currentTimeMillis()-p.getLong("at"));
            if(left<2500)return;
            SharedPreferences hist=getSharedPreferences("ring-history",0);
            long now=System.currentTimeMillis();
            if(hist.contains(id))return;
            SharedPreferences.Editor edit=hist.edit();
            for(String old:hist.getAll().keySet())if(hist.getLong(old,0)<now-95000)edit.remove(old);
            edit.putLong(id,now).apply();
            ring=id;line=key;from=sender;expires=SystemClock.elapsedRealtime()+left;
            VoiceSpeaker.stop();
            int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
            boolean managed=Lines.ELDER&&getSystemService(android.app.admin.DevicePolicyManager.class).isDeviceOwnerApp(getPackageName())
                &&getSystemService(ActivityManager.class).getLockTaskModeState()==ActivityManager.LOCK_TASK_MODE_LOCKED;
            Intent open=new Intent(this,RingScreen.class).putExtra("local",managed).putExtra("ring",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_NO_USER_ACTION);
            int req=id.hashCode();
            PendingIntent show=PendingIntent.getActivity(this,req,open,flags);
            PendingIntent answer=PendingIntent.getActivity(this,req+1,contact.intent(this).putExtra("ring",id).putExtra("answer",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),flags);
            PendingIntent no=PendingIntent.getBroadcast(this,req,new Intent(this,Decline.class).putExtra("ring",id),flags);
            Notification.Builder n=new Notification.Builder(this,RING).setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(AppText.get(R.string.video_incoming)).setContentText(AppText.get(R.string.video_family_call)).setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setTimeoutAfter(left).setContentIntent(show).setDeleteIntent(no);
            boolean full=Build.VERSION.SDK_INT<34||nm.canUseFullScreenIntent();
            if(full)n.setFullScreenIntent(show,true);
            if(full&&Build.VERSION.SDK_INT>=31)n.setStyle(Notification.CallStyle.forIncomingCall(new Person.Builder().setName(AppText.get(R.string.your_family)).setImportant(true).build(),no,answer).setIsVideo(true));
            else n.addAction(0,AppText.get(R.string.reject),no).addAction(0,AppText.get(R.string.answer),answer);
            Notification notification=n.build();notification.flags|=Notification.FLAG_INSISTENT;
            ui.postDelayed(timeout,left);
            if(managed){try{startActivity(open);return;}catch(RuntimeException ignored){}}
            nm.notify(INCOMING,notification);
            Activity a=front.get();
            if(a!=null&&a.hasWindowFocus()&&!a.isFinishing()&&!getSystemService(KeyguardManager.class).isKeyguardLocked())a.startActivity(open);
        }catch(Exception e){android.util.Log.w("FamilyBell",e.getClass().getSimpleName());clear(false);}
    }
    static java.lang.ref.WeakReference<Activity> front=new java.lang.ref.WeakReference<>(null);
    void clear(boolean decline){
        if(decline&&!ring.isEmpty())send(line,"bye",ring,from,"");
        ring="";line="";from="";ui.removeCallbacks(timeout);nm.cancel(INCOMING);
    }
    void close(){
        clear(false);ready=false;identity="";
        if(web!=null){WebView old=web;web=null;old.removeJavascriptInterface("Bell");old.destroy();}
    }
    @Override public void onDestroy(){
        ui.removeCallbacks(monitor);unregisterReceiver(wake);close();instance=null;super.onDestroy();
    }
}
