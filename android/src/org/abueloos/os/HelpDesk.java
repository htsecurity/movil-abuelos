package org.abueloos.os;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import static org.abueloos.os.Lines.*;

/** Short-lived, memory-only delivery. Acknowledgement comes from the paired handset. */
final class HelpDesk {
    static final Map<String,HelpDesk> requests=new HashMap<>();
    static final long LIFE=10*60*1000;
    final String id;
    final Bitmap photo;
    final long until;
    HelpDesk(String id,Bitmap photo,long until){this.id=id;this.photo=photo;this.until=until;}
    static void clear(Context c,String key){
        requests.remove(key);c.getSystemService(NotificationManager.class).cancel(key,718);
    }
    static void inbox(Activity a,LinearLayout box,Line l){
        HelpDesk h=requests.get(l.id);
        if(h==null||h.until<=SystemClock.elapsedRealtime())return;
        TextView view=button(a,AppText.get(R.string.assist_view),0xff9a3420,()->{
            if(h.until<=SystemClock.elapsedRealtime()||find(a,l.id)==null||a.getSystemService(KeyguardManager.class).isKeyguardLocked())return;
            ImageView image=new ImageView(a);image.setAdjustViewBounds(true);image.setImageBitmap(h.photo);
            LinearLayout body=layout(a,AppText.get(R.string.assist_title));
            if(h.photo!=null){
                image.setMaxHeight(a.getResources().getDisplayMetrics().heightPixels/3);image.setContentDescription(AppText.get(R.string.assist_card));
                body.addView(image,new LinearLayout.LayoutParams(-1,-2));
            }
            AlertDialog dialog=dialog(a,body);
            body.addView(button(a,AppText.get(R.string.video_action),0xff006557,()->{dialog.dismiss();l.call(a);}));
            body.addView(button(a,AppText.get(R.string.close_action),0xff174776,dialog::dismiss));
            body.addView(button(a,AppText.get(R.string.delete_notice),0xff843041,()->{dialog.dismiss();clear(a,l.id);a.recreate();}));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();CallBell.ui.postDelayed(dialog::dismiss,h.until-SystemClock.elapsedRealtime());
        });
        box.addView(view);view.postDelayed(()->view.setVisibility(View.GONE),Math.max(1,h.until-SystemClock.elapsedRealtime()));
    }
    static void receive(Context c,Line l,JSONObject p)throws Exception{
        String id=p.getString("id");
        if(ELDER){
            if("received".equals(p.getString("kind"))&&id.equals(waiting)&&l.id.equals(target)){
                waiting="";report(c,AppText.get(R.string.assist_received)+l.name+".");
            }
            return;
        }
        if(!"assist".equals(p.getString("kind"))||!id.matches("[A-Za-z0-9-]{36}"))return;
        HelpDesk old=requests.get(l.id);
        if(old!=null&&old.id.equals(id)){CallBell.send(l.id,"received",id,"","");return;}
        String encoded=p.optString("data","");
        Bitmap bitmap=null;
        if(!encoded.isEmpty()){
            if(encoded.length()>50000)return;
            byte[] bytes=android.util.Base64.decode(encoded,0);
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
            if(opts.outWidth<1||opts.outHeight<1||opts.outWidth>900||opts.outHeight>900)return;
            bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length);if(bitmap==null)return;
        }
        NotificationManager m=c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("support-v2",AppText.get(R.string.assist_requests),4));
        if(!m.areNotificationsEnabled()||m.getNotificationChannel("support-v2").getImportance()==0)return;
        HelpDesk h=new HelpDesk(id,bitmap,SystemClock.elapsedRealtime()+LIFE);requests.put(l.id,h);
        Context app=c.getApplicationContext();
        CallBell.ui.postDelayed(()->{if(requests.get(l.id)==h)clear(app,l.id);},LIFE);
        Intent open=new Intent(c,LinesActivity.class).putExtra("owner",l.owner);
        m.notify(l.id,718,new Notification.Builder(c,"support-v2").setContentTitle(AppText.get(R.string.assist_family))
            .setContentText(AppText.get(R.string.assist_open)).setVisibility(Notification.VISIBILITY_SECRET)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setTimeoutAfter(LIFE)
            .setContentIntent(PendingIntent.getActivity(c,l.id.hashCode(),open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT)).build());
        CallBell.send(l.id,"received",id,"","");
    }
    static String waiting="",target="";
    static java.lang.ref.WeakReference<TextView> result=new java.lang.ref.WeakReference<>(null);
    static void report(Context c,String status){
        TextView view=result.get();
        if(view!=null&&view.isAttachedToWindow())view.setText(status);
        else Toast.makeText(c,status,1).show();
    }
    static void offer(Activity a,View panel){
        List<Line> lines=all(a);
        if(locked(a))return;
        String[] names=new String[lines.size()];
        for(int i=0;i<names.length;i++)names[i]=lines.get(i).name;
        LinearLayout box=layout(a,lines.isEmpty()?AppText.get(R.string.assist_action):AppText.get(R.string.assist_who));
        AlertDialog dialog=dialog(a,box);
        box.addView(button(a,AppText.get(R.string.phone_action),0xff006557,()->{dialog.dismiss();a.startActivity(new Intent(a,DialerActivity.class));}));
        if(lines.isEmpty())box.addView(text(a,AppText.get(R.string.assist_needs_link),19,0xff123247));
        for(Line l:lines)box.addView(button(a,l.name,0xff006557,()->{dialog.dismiss();preview(a,panel,l);}));
        box.addView(button(a,AppText.get(R.string.cancel_action),0xff184b73,dialog::dismiss));dialog.show();
    }
    static LinearLayout layout(Activity a,String label){
        LinearLayout body=new LinearLayout(a);body.setOrientation(1);int pad=dp(a,14);body.setPadding(pad,pad,pad,pad);
        body.setBackgroundColor(0xfff1f6fa);body.addView(text(a,label,23,0xff10263e));return body;
    }
    static AlertDialog dialog(Activity a,LinearLayout body){
        ScrollView scroll=new ScrollView(a);scroll.addView(body);
        AlertDialog dialog=new GuardedDialog(a).setView(scroll).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);return dialog;
    }
    static boolean safe(View v){
        if(v.getVisibility()!=View.VISIBLE)return true;
        if(v instanceof EditText||v instanceof android.webkit.WebView||v instanceof SurfaceView)return false;
        if(v instanceof TextView){
            String s=((TextView)v).getText().toString().toLowerCase(Locale.ROOT);
            if(s.matches("(?s).*(banc|tarjeta|dinero|cuenta|contrase|clave|código|codigo|password|pin|pago|pagar|transfer|bizum|saldo|médic|medic|pastilla|salud|receta|soldi|denaro|conto|codice|carta|chiave|paga|bonifico|salute|farmac|pillol|ricetta|@|https?:|[0-9]).*"))return false;
        }
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(!safe(g.getChildAt(i)))return false;}
        return true;
    }
    static boolean locked(Activity a){return a.getSystemService(KeyguardManager.class).isKeyguardLocked();}
    static void preview(Activity a,View v,Line l){
        if(locked(a))return;
        String bytes="";
        // Render only an explicitly provided in-app assistance panel. Never read a display or another app.
        if(v!=null&&v.getContext()==a&&v.isAttachedToWindow()&&v.getWidth()>0&&v.getHeight()>0&&safe(v)
            &&(a.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)==0){
            float scale=Math.min(1f,760f/Math.max(v.getWidth(),v.getHeight()));
            Bitmap b=Bitmap.createBitmap(Math.max(1,(int)(v.getWidth()*scale)),Math.max(1,(int)(v.getHeight()*scale)),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(b);canvas.drawColor(Color.WHITE);canvas.scale(scale,scale);v.draw(canvas);
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,68,out);
            if(out.size()<36000)bytes=android.util.Base64.encodeToString(out.toByteArray(),2);
        }
        final String photo=bytes;
        ImageView image=new ImageView(a);image.setAdjustViewBounds(true);image.setMaxHeight(a.getResources().getDisplayMetrics().heightPixels/3);
        if(!photo.isEmpty()){byte[] raw=android.util.Base64.decode(photo,0);image.setImageBitmap(BitmapFactory.decodeByteArray(raw,0,raw.length));}
        LinearLayout box=layout(a,AppText.get(R.string.assist_to)+l.name);
        box.addView(text(a,AppText.get(R.string.assist_summary)+(photo.isEmpty()?AppText.get(R.string.assist_no_image):AppText.get(R.string.assist_preview)),19,0xff10263e));
        AlertDialog dialog=dialog(a,box);
        if(!photo.isEmpty()){
            box.addView(image,new LinearLayout.LayoutParams(-1,-2));image.setContentDescription(AppText.get(R.string.assist_photo));
            box.addView(button(a,AppText.get(R.string.assist_send_photo),0xff006557,()->{dialog.dismiss();send(a,l,photo);}));
        }
        box.addView(button(a,AppText.get(R.string.assist_send_text),0xff184b73,()->{dialog.dismiss();send(a,l,"");}));
        box.addView(button(a,AppText.get(R.string.video_to)+l.name,0xff006557,()->{dialog.dismiss();l.call(a);}));
        box.addView(button(a,AppText.get(R.string.cancel_action),0xff843041,dialog::dismiss));dialog.show();
    }
    static void send(Activity a,Line l,String photo){
        if(locked(a))return;
        if(!waiting.isEmpty()){Toast.makeText(a,AppText.get(R.string.assist_pending),1).show();return;}
        LinearLayout box=layout(a,AppText.get(R.string.assist_request));
        TextView status=text(a,AppText.get(R.string.assist_wait),22,0xff10263e);
        status.setAccessibilityLiveRegion(1);result=new java.lang.ref.WeakReference<>(status);box.addView(status);
        AlertDialog dialog=dialog(a,box);
        box.addView(button(a,AppText.get(R.string.back_action),0xff184b73,dialog::dismiss));dialog.show();
        String id=UUID.randomUUID().toString();
        if(!CallBell.send(l.id,"assist",id,"",photo)){report(a,AppText.get(R.string.assist_offline));return;}
        waiting=id;target=l.id;
        Context c=a.getApplicationContext();
        CallBell.ui.postDelayed(()->{if(id.equals(waiting)){waiting="";report(c,AppText.get(R.string.assist_unconfirmed));}},12000);
    }
}
