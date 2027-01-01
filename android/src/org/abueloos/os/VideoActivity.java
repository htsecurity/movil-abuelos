package org.abueloos.os;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/** A single foreground call. No exported entry, room link, saved media or incoming auto-answer. */
public final class VideoActivity extends Activity {
    private static final String ORIGIN = "https://family-video.invalid";
    private WebView web;
    private PermissionRequest pending;
    private boolean started,owned,ended;
    LinearLayout root;
    TextView stop;
    @Override public boolean onKeyDown(int code,android.view.KeyEvent e){
        if(code==android.view.KeyEvent.KEYCODE_ENDCALL&&stop!=null&&!ended){endCall();return true;}
        return super.onKeyDown(code,e);
    }
    /** Also from the phone's own end key, which no lock of the screen may lose. */
    private void endCall(){
        if(web==null||ended||!stop.isEnabled())return;
        stop.setEnabled(false);
        web.evaluateJavascript("end(finishedText)",null);
        stop.postDelayed(()->finished(AppText.get(R.string.call_ended)),950);
    }
    void finished(String text){
        if(ended||isFinishing())return;
        GuardedRoot.lock(this,Ui.LOCK_AFTER_CALL_STATE_MS);
        ended=true;stopRing(false);
        if(web!=null)web.setVisibility(android.view.View.GONE);
        stop.setVisibility(android.view.View.GONE);
        root.addView(Lines.text(this,text,24,0xffffffff),new LinearLayout.LayoutParams(-1,0,1));
        TextView back=Lines.button(this,AppText.get(R.string.back_action),0xff16506a,this::leaveScreen);
        root.addView(back);back.setEnabled(false);back.postDelayed(()->back.setEnabled(true),1300);
    }
    private String watching;
    private final Runnable guard=new Runnable(){
        public void run(){
            if(watching==null||isFinishing())return;
            if(CallBell.instance==null||!CallBell.instance.isCurrent(watching)){finish();return;}
            CallBell.ui.postDelayed(this,300);
        }
    };
    void stopRing(boolean decline){
        if(watching!=null&&CallBell.instance!=null&&watching.equals(CallBell.instance.ring))CallBell.instance.clear(decline);
        watching=null;CallBell.ui.removeCallbacks(guard);
    }
    private static final String[] PERMS = {android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO};

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);getWindow().getDecorView().setSystemUiVisibility(8192);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE
                | android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        GuardedRoot guarded=new GuardedRoot(this);guarded.addView(root);setContentView(guarded);
        guarded.lockFor(Ui.LOCK_AFTER_REBUILD_MS);
        String id=getIntent().getStringExtra("line");
        Lines.Line line=Lines.find(this,id);
        if(line==null||CallBell.busy()){finish();return;}
        CallBell.active=true;owned=true;
        try {
            JSONObject cfg=line.config(this);
            String ring=getIntent().getStringExtra("ring");
            if(ring!=null){
                CallBell service=CallBell.instance;
                if(service==null||!service.isCurrent(ring)||!id.equals(service.line)){finish();return;}
                if(android.os.Build.VERSION.SDK_INT>=27){setShowWhenLocked(true);setTurnScreenOn(true);}else getWindow().addFlags(0x00280000);
                if(getSystemService(android.app.KeyguardManager.class).isKeyguardLocked())cfg.put("name",AppText.get(R.string.your_family));
                cfg.put("ticket",new JSONObject().put("id",ring).put("from",service.from).put("left",service.expires-android.os.SystemClock.elapsedRealtime()));
                cfg.put("answer",getIntent().getBooleanExtra("answer",false));
                watching=ring;CallBell.ui.postDelayed(guard,300);
            }else if(state==null&&getIntent().getBooleanExtra("dial",false)){
                cfg.put("dial",true);getIntent().removeExtra("dial");
            }
            String html=page(this);
            web=new WebView(this);
            root.setBackgroundColor(0xff101b32);
            web.setContentDescription(AppText.get(R.string.video_with)+cfg.optString("name",AppText.get(R.string.family_lower)));
            root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
            stop=Lines.button(this,AppText.get(R.string.end_call),0xffb71632,this::endCall);
            root.addView(stop);cfg.put("nativeButtons",true);
            WebSettings settings=web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
            settings.setMediaPlaybackRequiresUserGesture(false);
            web.addJavascriptInterface(new Host(),"VideoHost");
            web.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
                @Override public void onPageFinished(WebView w,String url){
                    if(!started && web==w && ORIGIN.equals(url.replaceAll("/+$",""))){
                        started=true;
                        w.evaluateJavascript("connect("+cfg+").catch(()=>VideoHost.failed())",null);
                    }
                }
            });
            web.setWebChromeClient(new WebChromeClient(){
                @Override public void onPermissionRequest(PermissionRequest r){
                    if(web==null||isFinishing()||pending!=null||!ORIGIN.equals(r.getOrigin().toString().replaceAll("/+$",""))){
                        r.deny();return;
                    }
                    for(String kind:r.getResources())if(!kind.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                            && !kind.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)){r.deny();return;}
                    if(granted()) r.grant(r.getResources());
                    else {pending=r;requestPermissions(PERMS,42);}
                }
                @Override public void onPermissionRequestCanceled(PermissionRequest r){if(pending==r)pending=null;}
            });
            web.loadDataWithBaseURL(ORIGIN+"/",html,"text/html","UTF-8",null);
        } catch(Exception e){failure();}
    }
    private static String derive(String code,String purpose) throws Exception {
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(code.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return Base64.encodeToString(mac.doFinal(("family-video-v1/"+purpose).getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
    }
    private boolean granted(){
        for(String p:PERMS)if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)return false;
        return true;
    }
    @Override public void onRequestPermissionsResult(int request,String[] perms,int[] result){
        super.onRequestPermissionsResult(request,perms,result);
        if(request==42 && pending!=null){
            PermissionRequest r=pending;pending=null;
            if(granted()&&!isFinishing())r.grant(r.getResources());else r.deny();
        }
    }
    private void failure(){Toast.makeText(this,AppText.get(R.string.video_open_error),Toast.LENGTH_LONG).show();finish();}
    private void leaveScreen(){ if(getIntent().hasExtra("ring")){finish();return;} startActivity(new Intent(this,HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)); finish(); }
    public final class Host {
        @JavascriptInterface public void picked(){runOnUiThread(()->stopRing(false));}
        @JavascriptInterface public void done(String text){runOnUiThread(()->finished(text));}
        @JavascriptInterface public void leave(){runOnUiThread(VideoActivity.this::leaveScreen);}
        @JavascriptInterface public void retry(){runOnUiThread(VideoActivity.this::recreate);}
        @JavascriptInterface public void failed(){runOnUiThread(VideoActivity.this::failure);}
    }
    @Override public void onBackPressed(){if(ended){leaveScreen();return;}if(web!=null)web.evaluateJavascript("document.getElementById('back').click()",null);else leaveScreen();}
    @Override protected void onStop(){
        super.onStop();
        if(pending!=null||watching!=null)return;
        if(web!=null)web.evaluateJavascript("end(finishedText)",null);
        if(!isChangingConfigurations())finish();
    }
    @Override protected void onDestroy(){
        if(web!=null){
            web.removeJavascriptInterface("VideoHost");
            web.removeJavascriptInterface("CallIce");
            if(web.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup)web.getParent()).removeView(web);
            web.destroy();web=null;
        }
        stopRing(true);if(owned)CallBell.active=false;super.onDestroy();
    }

    static JSONObject options(String code,String base,String anon,String role,String name) throws Exception {
        return new JSONObject().put("role",role).put("name",name)
                .put("key",derive(code,"key")).put("channel",derive(code,"channel"))
                .put("url","wss"+base.substring(5).replaceAll("/+$","")+
                        "/realtime/v1/websocket?apikey="+Uri.encode(anon)+"&vsn=1.0.0");
    }
    private static String page(Activity a) throws Exception {
            String html;
            try(java.io.InputStream in=a.getResources().openRawResource(R.raw.family_video);
                java.util.Scanner scanner=new java.util.Scanner(in,"UTF-8")) {
                html=scanner.useDelimiter("\\A").next();
            }
            return Language.italian() ? html.replace("lang=\"es\"", "lang=\"it\"") : html;
    }

}
