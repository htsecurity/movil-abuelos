package org.abueloos.os;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import static org.abueloos.os.Lines.*;

/** Only the two call actions are available above a lock screen. */
public final class RingScreen extends Activity {
    private boolean sample,accepted;
    private Ringtone tone;
    private String id;
    private long end;
    private final Runnable check=new Runnable(){
        public void run(){
            if(isFinishing())return;
            if(!live()){finish();return;}
            CallBell.ui.postDelayed(this,350);
        }
    };
    boolean live(){return sample?SystemClock.elapsedRealtime()<end:CallBell.instance!=null&&CallBell.instance.isCurrent(id);}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().getDecorView().setSystemUiVisibility(8192);
        sample=getIntent().getBooleanExtra("sample",false);id=getIntent().getStringExtra("ring");
        end=SystemClock.elapsedRealtime()+15000;
        if(!live()){finish();return;}
        VoiceSpeaker.stop();
        if(Build.VERSION.SDK_INT>=27){setShowWhenLocked(true);setTurnScreenOn(true);}
        else getWindow().addFlags(0x00280000);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setGravity(Gravity.CENTER);
        int p=dp(this,18);box.setPadding(p,p*2,p,p*2);box.setBackgroundColor(0xff10263e);
        String who=AppText.get(R.string.your_family);
        if(!sample&&!getSystemService(KeyguardManager.class).isKeyguardLocked()&&!getSystemService(KeyguardManager.class).isDeviceSecure()){
            Line caller=find(this,CallBell.instance.line);if(caller!=null)who=caller.name;
        }
        box.addView(text(this,sample?AppText.get(R.string.ring_test):who,30,0xffffffff));
        box.addView(text(this,sample?AppText.get(R.string.ring_no_call):AppText.get(R.string.incoming_video),22,0xffd0efe8));
        box.addView(button(this,AppText.get(R.string.answer),0xff007354,this::answer));
        box.addView(button(this,AppText.get(R.string.reject),0xffb62840,this::reject));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(box);
        GuardedRoot root=new GuardedRoot(this);root.addView(scroll);setContentView(root);
        root.lockFor(Ui.LOCK_AFTER_REBUILD_MS); // it opens by itself, maybe under a finger
        if(sample||getIntent().getBooleanExtra("local",false)){
            tone=RingtoneManager.getRingtone(this,RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if(tone!=null)try{if(Build.VERSION.SDK_INT>=28)tone.setLooping(true);tone.play();}catch(RuntimeException ignored){}
        }
        CallBell.ui.post(check);
    }
    void answer(){
        if(accepted||!live()||sample){finish();return;}
        CallBell s=CallBell.instance;
        Line l=find(this,s.line);
        if(l!=null&&!CallBell.busy()){
            accepted=true;
            startActivity(l.intent(this).putExtra("ring",id).putExtra("answer",true));
        }
        finish();
    }
    void reject(){if(!sample&&live())CallBell.instance.clear(true);finish();}
    @Override public void onBackPressed(){reject();}
    @Override public boolean onKeyDown(int code,KeyEvent e){
        if(code==KeyEvent.KEYCODE_CALL){answer();return true;}
        if(code==KeyEvent.KEYCODE_ENDCALL){reject();return true;}
        return super.onKeyDown(code,e);
    }
    @Override protected void onDestroy(){
        CallBell.ui.removeCallbacks(check);
        if(tone!=null)tone.stop();
        if(!sample&&!accepted&&isFinishing()&&live()&&!CallBell.active)CallBell.instance.clear(true);
        super.onDestroy();
    }
}
