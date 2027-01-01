package org.abueloos.os;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** One separate capability per photo. The family code alone cannot enter any channel. */
final class Lines {
    static final boolean ELDER = true;
    static String base(Context c){ return AbueloStore.supabaseUrl(c); }
    static String anon(Context c){ return AbueloStore.supabaseAnonKey(c); }
    static String owner(Context c){ return AbueloStore.elderId(c); }
    static String pairing(Context c,String owner){ return RemoteStore.pairingCode(c); }
    static String hash(String secret,String purpose){
        try {
            Mac m=Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return android.util.Base64.encodeToString(m.doFinal(purpose.getBytes(StandardCharsets.UTF_8)),11);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    static String scope(Context c,String owner){
        if(owner==null||owner.isEmpty())return "";
        String pair=pairing(c,owner);
        return pair==null||pair.length()!=16||!base(c).startsWith("https://")||anon(c).isEmpty()
            ? "" : hash(pair,"line-v2/"+base(c).replaceAll("/+$","")+"/"+owner);
    }
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("lines-v2",0);}
    static List<Line> all(Context c){
        List<Line> out=new ArrayList<>();
        if(!c.getSystemService(UserManager.class).isUserUnlocked())return out;
        for(Map.Entry<String,?> entry:prefs(c).getAll().entrySet()){
            if(!entry.getKey().startsWith("line."))continue;
            try{
                JSONObject o=new JSONObject((String)entry.getValue());
                String owner=o.getString("owner"),scope=scope(c,owner);
                if(scope.isEmpty()||!scope.equals(o.getString("scope"))||!valid(c,owner))continue;
                out.add(new Line(o));
            }catch(Exception ignored){}
        }
        Collections.sort(out,(x,y)->x.name.compareToIgnoreCase(y.name));
        return out;
    }
    static boolean valid(Context c,String owner){ return owner.equals(owner(c)); }
    static Line find(Context c,String id){for(Line l:all(c))if(l.id.equals(id))return l;return null;}
    static final class Line {
        final String id,name,owner,secret;
        final String contact;
        boolean matches(AbueloStore.ContactItem c){return !contact.isEmpty()&&contact.equals(hash(secret,"contact/"+c.id+"/"+c.phone));}
        Line(JSONObject o)throws Exception {
            owner=o.getString("owner"); name=o.getString("name");
            secret=hash(o.getString("token"),o.getString("scope"));
            id=hash(secret,"id");contact=o.optString("contact");
        }
        JSONObject config(Context c)throws Exception {
            return VideoActivity.options(secret,base(c),anon(c),ELDER?"elder":"family",name).put("line",id);
        }
        Intent intent(Context c){return new Intent(c,VideoActivity.class).putExtra("line",id);}
        void call(Activity a){
            if(CallBell.busy()||find(a,id)==null||a.getSystemService(KeyguardManager.class).isKeyguardLocked()){Toast.makeText(a,AppText.get(R.string.line_busy),1).show();return;}
            a.startActivity(intent(a).putExtra("dial",true));
        }
    }
    static String token(){
        byte[] raw=new byte[24];new java.security.SecureRandom().nextBytes(raw);
        StringBuilder s=new StringBuilder();
        for(byte b:raw)s.append("ABCDEFGHJKLMNPQRSTUVWXYZ23456789".charAt(b&31));
        return s.toString();
    }
    static boolean save(Context c,String owner,String name,String token){
        try{
            String scope=scope(c,owner);
            if(scope.isEmpty()||!token.matches("[A-HJ-NP-Z2-9]{24}")||name.trim().isEmpty())return false;
            JSONObject o=new JSONObject().put("name",name.trim()).put("token",token).put("scope",scope).put("owner",owner);
            Line l=new Line(o);
            for(Line old:all(c))if(old.id.equals(l.id)||old.name.equalsIgnoreCase(l.name)&&old.owner.equals(owner))return false;
            return prefs(c).edit().putString("line."+l.id,o.toString()).commit();
        }catch(Exception e){return false;}
    }
    static int dp(Context c,int p){return Math.round(p*c.getResources().getDisplayMetrics().density);}
    static TextView text(Context c,String label,int size,int ink){
        TextView t=new TextView(c);t.setText(label);t.setTextSize(size);t.setTextColor(ink);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(c,6),dp(c,8),dp(c,6),dp(c,8));return t;
    }
    static TextView button(Context c,String label,int color,Runnable tap){
        TextView t=new Button(c,null,android.R.attr.borderlessButtonStyle);
        ((Button)t).setAllCaps(false);t.setText(label);t.setTextSize(21);t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(c,10),dp(c,8),dp(c,10),dp(c,8));t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setMinHeight(Ui.navKeyPx(c)); t.setFocusable(true);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(color);bg.setCornerRadius(dp(c,18));
        t.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x66ffffff),bg,null));
        Ui.onRakuTap(t,tap);t.setOnFocusChangeListener((v,f)->bg.setStroke(dp(c,f?5:0),0xffffc947));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(c,9);t.setLayoutParams(lp);
        return t;
    }
    static android.graphics.drawable.Drawable avatar(Context c,Line l){
        String symbol=prefs(c).getString("symbol."+l.id,"");
        if(!symbol.isEmpty())return Ui.avatarDrawableForName(c,symbol,"","",0xff163249,76);
        java.io.File file=new java.io.File(c.getFilesDir(),l.id+".jpg");
        Bitmap b=file.isFile()?BitmapFactory.decodeFile(file.getPath()):null;
        if(b==null&&!l.contact.isEmpty())for(AbueloStore.ContactItem item:AbueloStore.contacts(c))
            if(l.matches(item))return Ui.avatarDrawableForName(c,item.name,item.photoPath,item.initials(),item.colorHex,76);
        int n=dp(c,76);
        Bitmap face=Bitmap.createBitmap(n,n,Bitmap.Config.ARGB_8888);
        Canvas cv=new Canvas(face);Paint p=new Paint(3);p.setColor(0xffccf4e3);
        cv.drawCircle(n/2f,n/2f,n/2f,p);
        if(b!=null){
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            int a=Math.min(b.getWidth(),b.getHeight()),x=(b.getWidth()-a)/2,y=(b.getHeight()-a)/2;
            cv.drawBitmap(b,new Rect(x,y,x+a,y+a),new Rect(0,0,n,n),p);
        }else{
            p.setColor(0xff103547);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(n*.48f);
            cv.drawText(l.name.substring(0,l.name.offsetByCodePoints(0,1)).toUpperCase(Locale.ROOT),n/2f,n*.67f,p);
        }
        android.graphics.drawable.BitmapDrawable d=new android.graphics.drawable.BitmapDrawable(c.getResources(),face);
        d.setBounds(0,0,n,n);return d;
    }
    static TextView face(Activity a,Line l){
        TextView v=button(a,l.name,0xff006557,()->l.call(a));
        v.setCompoundDrawables(avatar(a,l),null,null,null);v.setContentDescription(AppText.get(R.string.video_to)+l.name);return v;
    }
    static void open(Activity a){a.startActivity(new Intent(a,LinesActivity.class));}
}
