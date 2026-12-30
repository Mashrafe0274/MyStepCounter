package com.mashrafe.stepcounter;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    // theme colours (set in render)
    int BG,CARD,BORDER,TEXT,MUTED,ACCENT,ACCENT2,ONACCENT;
    String screen="home", param="";
    final ArrayList<String[]> stack=new ArrayList<>();
    String histTab="7";
    boolean expandPrivacy=false, expandAbout=false, expandDesign=false, drawerOpen=false;
    String searchQuery="";
    final Handler handler=new Handler(Looper.getMainLooper());
    boolean resumed=false;

    SharedPreferences sp(){ return Prefs.sp(this); }
    boolean bn(){ return Prefs.bn(this); }
    String t(String bn,String en){ return bn()?bn:en; }
    int dp(float v){ return Math.round(v*getResources().getDisplayMetrics().density); }
    float ts(float v){ return v*Prefs.textScale(this); }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        requestPerms();
        try{ StepService.start(this); }catch(Exception ignored){}
        Reminders.scheduleAll(this);
        maybeAutoUpdateCheck();
        render();
    }
    @Override protected void onResume(){
        super.onResume(); resumed=true;
        try{ StepService.start(this); }catch(Exception ignored){}
        scheduleRefresh();
    }
    @Override protected void onPause(){ super.onPause(); resumed=false; }
    private void scheduleRefresh(){
        handler.postDelayed(()->{
            if(resumed && (screen.equals("home")||screen.equals("quick")||screen.equals("running")||screen.equals("walking"))) render();
            if(resumed) scheduleRefresh();
        },1000);
    }
    private void requestPerms(){
        List<String> need=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!need.isEmpty()) requestPermissions(need.toArray(new String[0]),7);
    }
    @Override public void onRequestPermissionsResult(int rc,String[] p,int[] g){
        super.onRequestPermissionsResult(rc,p,g);
        try{ StepService.start(this); }catch(Exception ignored){}
        render();
    }
    private void maybeAutoUpdateCheck(){
        if(!sp().getBoolean("auto_update",true)) return;
        if(sp().getBoolean("stay_current",false)) return;
        if(!UpdateChecker.configured()) return;
        long last=sp().getLong("update_last_check",0);
        if(System.currentTimeMillis()-last<12*3600_000L) return;
        UpdateChecker.check(this,(ok,tag,url,err)->{
            if(ok && UpdateChecker.isNewer(tag)){
                Db.get(this).addNotif(t("🔄 নতুন Update আছে","🔄 Update available"),
                        t("Version "+tag+" এসেছে। Settings থেকে দেখুন।","Version "+tag+" is available. See Settings."));
                handler.post(this::render);
            }
        });
    }

    void go(String s){ go(s,""); }
    void go(String s,String p){
        if(screen.equals(s)&&param.equals(p)) { render(); return; }
        stack.add(new String[]{screen,param});
        screen=s; param=p; render();
    }
    void goRoot(String s){ stack.clear(); screen=s; param=""; render(); }
    @Override public void onBackPressed(){
        if(drawerOpen){ drawerOpen=false; render(); return; }
        if(!stack.isEmpty()){
            String[] prev=stack.remove(stack.size()-1);
            screen=prev[0]; param=prev[1]; render();
        }else super.onBackPressed();
    }

    // ---------- UI helpers ----------
    GradientDrawable roundBg(int fill,int stroke,float radius){
        GradientDrawable g=new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(radius));
        if(stroke!=0) g.setStroke(dp(1.2f),stroke);
        return g;
    }
    TextView tv(String s,float size,boolean bold,int color){
        TextView v=new TextView(this);
        v.setText(s); v.setTextSize(ts(size)); v.setTextColor(color);
        String fam=sp().getString("font","sans");
        String family=fam.equals("serif")?"serif":fam.equals("rounded")?"sans-serif-rounded":"sans-serif";
        v.setTypeface(Typeface.create(family,bold?Typeface.BOLD:Typeface.NORMAL));
        v.setLineSpacing(0,1.12f);
        return v;
    }
    LinearLayout col(){ LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row(){ LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    void pad(View v,int l,int t,int r,int b){ v.setPadding(dp(l),dp(t),dp(r),dp(b)); }
    LinearLayout.LayoutParams lp(int w,int h){ return new LinearLayout.LayoutParams(w,h); }
    LinearLayout.LayoutParams lpW(){ return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT); }
    void gap(LinearLayout parent,int h){ View v=new View(this); v.setLayoutParams(lp(1,dp(h))); parent.addView(v); }

    LinearLayout card(LinearLayout parent){
        LinearLayout c=col();
        c.setBackground(roundBg(CARD,BORDER,20));
        pad(c,15,14,15,14);
        LinearLayout.LayoutParams p=lpW(); p.bottomMargin=dp(11);
        parent.addView(c,p);
        return c;
    }
    TextView pill(String s){
        TextView v=tv(s,11,true,ACCENT2);
        v.setBackground(roundBg(Color.TRANSPARENT,ACCENT,999));
        pad(v,9,4,9,4);
        return v;
    }
    Button btn(String s,boolean primary){
        Button b=new Button(this);
        b.setText(s); b.setTextSize(ts(15)); b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary?Color.parseColor("#052E16"):TEXT);
        b.setBackground(roundBg(primary?ACCENT:CARD,primary?ACCENT:BORDER,14));
        b.setAllCaps(false);
        pad(b,14,8,14,8);
        return b;
    }
    View avatarView(int sizeDp){
        if(sp().getBoolean("avatar_photo",true)){
            try{
                ImageView iv=new ImageView(this);
                iv.setImageBitmap(BitmapFactory.decodeResource(getResources(),R.drawable.profile));
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setLayoutParams(lp(dp(sizeDp),dp(sizeDp)));
                iv.setClipToOutline(true);
                iv.setOutlineProvider(new ViewOutlineProvider(){
                    @Override public void getOutline(View view,Outline o){
                        o.setOval(0,0,view.getWidth(),view.getHeight());
                    }
                });
                FrameLayout f=new FrameLayout(this);
                f.setLayoutParams(lp(dp(sizeDp),dp(sizeDp)));
                f.setBackground(roundBg(Color.TRANSPARENT,ACCENT,999));
                f.addView(iv);
                return f;
            }catch(Exception ignored){}
        }
        TextView v=tv(initials(),sizeDp*0.36f,true,Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setLayoutParams(lp(dp(sizeDp),dp(sizeDp)));
        v.setBackground(roundBg(Color.parseColor("#4C1D95"),ACCENT,999));
        return v;
    }
    String initials(){
        String n=Prefs.name(this).trim();
        if(n.isEmpty()) return "M";
        String[] parts=n.split("\\s+");
        String s=parts[0].substring(0,1).toUpperCase(Locale.US);
        if(parts.length>1) s+=parts[parts.length-1].substring(0,1).toUpperCase(Locale.US);
        return s;
    }
    View iconBtn(String emoji,int badge,Runnable onClick){
        FrameLayout f=new FrameLayout(this);
        f.setLayoutParams(lp(dp(36),dp(36)));
        TextView v=tv(emoji,15,false,TEXT);
        v.setGravity(Gravity.CENTER);
        v.setBackground(roundBg(CARD,BORDER,999));
        f.addView(v,new FrameLayout.LayoutParams(-1,-1));
        if(badge>0){
            TextView b=tv(String.valueOf(badge),9,true,Color.WHITE);
            b.setGravity(Gravity.CENTER);
            b.setBackground(roundBg(Color.parseColor("#EF4444"),0,999));
            FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(16),dp(16),Gravity.TOP|Gravity.END);
            f.addView(b,p);
        }
        f.setOnClickListener(x->onClick.run());
        return f;
    }

    String bnNum(String s){
        if(!bn()) return s;
        String digits="০১২৩৪৫৬৭৮৯";
        StringBuilder sb=new StringBuilder();
        for(char c:s.toCharArray()) sb.append(c>='0'&&c<='9'?digits.charAt(c-'0'):c);
        return sb.toString();
    }
    String dateLabel(String iso){
        try{
            Date d=new SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(iso);
            if(bn()){
                String[] wd={"রবিবার","সোমবার","মঙ্গলবার","বুধবার","বৃহস্পতিবার","শুক্রবার","শনিবার"};
                String[] mo={"জানুয়ারি","ফেব্রুয়ারি","মার্চ","এপ্রিল","মে","জুন","জুলাই","আগস্ট","সেপ্টেম্বর","অক্টোবর","নভেম্বর","ডিসেম্বর"};
                Calendar c=Calendar.getInstance(); c.setTime(d);
                return wd[c.get(Calendar.DAY_OF_WEEK)-1]+", "+bnNum(String.valueOf(c.get(Calendar.DAY_OF_MONTH)))+" "+mo[c.get(Calendar.MONTH)]+" "+bnNum(String.valueOf(c.get(Calendar.YEAR)));
            }
            return new SimpleDateFormat("EEEE, d MMMM yyyy",Locale.ENGLISH).format(d);
        }catch(Exception e){ return iso; }
    }
    String dateShort(String iso){
        try{
            Date d=new SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(iso);
            if(bn()){
                String[] wd={"রবি","সোম","মঙ্গল","বুধ","বৃহঃ","শুক্র","শনি"};
                String[] mo={"জানু","ফেব্রু","মার্চ","এপ্রিল","মে","জুন","জুলাই","আগস্ট","সেপ্টে","অক্টো","নভে","ডিসে"};
                Calendar c=Calendar.getInstance(); c.setTime(d);
                return wd[c.get(Calendar.DAY_OF_WEEK)-1]+", "+mo[c.get(Calendar.MONTH)]+" "+bnNum(String.valueOf(c.get(Calendar.DAY_OF_MONTH)));
            }
            return new SimpleDateFormat("EEE, MMM d",Locale.ENGLISH).format(d);
        }catch(Exception e){ return iso; }
    }
    String fmtInt(long n){ return String.format(Locale.US,"%,d",n); }

    // ---------- charts ----------
    class BarChart extends View {
        int[] vals; String[] labels; int highlight=-1; java.util.function.IntConsumer onTap;
        BarChart(int[] v,String[] l){ super(MainActivity.this); vals=v; labels=l;
            setLayoutParams(lp(ViewGroup.LayoutParams.MATCH_PARENT,dp(110))); }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            if(vals==null||vals.length==0) return;
            int max=1; for(int v:vals) max=Math.max(max,v);
            float w=getWidth(), h=getHeight()-dp(20);
            float slot=w/vals.length, bw=Math.min(dp(26),slot*0.62f);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            Paint tp=new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(MUTED); tp.setTextSize(ts(10)*getResources().getDisplayMetrics().density/1.6f);
            tp.setTextAlign(Paint.Align.CENTER);
            for(int i=0;i<vals.length;i++){
                float bh=Math.max(dp(4),h*vals[i]/max);
                float x=slot*i+(slot-bw)/2;
                p.setColor(i==highlight?ACCENT2:(vals[i]>0?ACCENT:BORDER));
                c.drawRoundRect(new RectF(x,h-bh,x+bw,h),dp(5),dp(5),p);
                if(labels!=null&&i<labels.length&&labels[i]!=null&&!labels[i].isEmpty())
                    c.drawText(labels[i],slot*i+slot/2,getHeight()-dp(4),tp);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(e.getAction()==MotionEvent.ACTION_UP&&onTap!=null&&vals!=null&&vals.length>0){
                int idx=(int)(e.getX()/(getWidth()/(float)vals.length));
                if(idx>=0&&idx<vals.length) onTap.accept(idx);
                return true;
            }
            return true;
        }
    }
    class Ring extends View {
        float pct; String center, sub;
        Ring(float pct,String center,String sub){ super(MainActivity.this);
            this.pct=pct; this.center=center; this.sub=sub;
            setLayoutParams(lp(dp(108),dp(108))); }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float size=Math.min(getWidth(),getHeight());
            float stroke=dp(11);
            RectF r=new RectF(stroke/2+dp(2),stroke/2+dp(2),size-stroke/2-dp(2),size-stroke/2-dp(2));
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(stroke); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(BORDER); c.drawArc(r,0,360,false,p);
            p.setColor(ACCENT); c.drawArc(r,-90,360*Math.min(1f,pct),false,p);
            Paint tp=new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(TEXT); tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            tp.setTextSize(dp(21));
            c.drawText(center,size/2,size/2+dp(2),tp);
            tp.setColor(MUTED); tp.setTypeface(Typeface.DEFAULT);
            tp.setTextSize(dp(9.5f));
            String[] lines=sub.split("\n");
            for(int i=0;i<lines.length;i++)
                c.drawText(lines[i],size/2,size/2+dp(16+i*12),tp);
        }
    }

    // ---------- render root ----------
    void render(){
        String appearance=sp().getString("appearance","dark");
        boolean systemDark=(getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        String theme=appearance.equals("system")?(systemDark?"dark":"light"):appearance;
        boolean dark=!theme.equals("light");
        if(theme.equals("mid")){
            BG=Color.parseColor("#12241B"); CARD=Color.parseColor("#1B3126");
            BORDER=Color.parseColor("#2E5C43"); TEXT=Color.parseColor("#EAF5EE");
            MUTED=Color.parseColor("#A9C4B2");
        }else if(dark){
            BG=Color.parseColor("#03130B"); CARD=Color.parseColor("#062015");
            BORDER=Color.parseColor("#166534"); TEXT=Color.parseColor("#EAFFF2");
            MUTED=Color.parseColor("#B7D8C2");
        }else{
            BG=Color.parseColor("#F2FBF4"); CARD=Color.parseColor("#FFFFFF");
            BORDER=Color.parseColor("#B9E4C6"); TEXT=Color.parseColor("#0B2E1A");
            MUTED=Color.parseColor("#4A6B57");
        }
        String accentName=sp().getString("accent","green");
        switch(accentName){
            case "blue": ACCENT=Color.parseColor("#0EA5E9"); ACCENT2=Color.parseColor("#38BDF8"); break;
            case "purple": ACCENT=Color.parseColor("#8B5CF6"); ACCENT2=Color.parseColor("#A78BFA"); break;
            case "orange": ACCENT=Color.parseColor("#F97316"); ACCENT2=Color.parseColor("#FB923C"); break;
            case "pink": ACCENT=Color.parseColor("#EC4899"); ACCENT2=Color.parseColor("#F472B6"); break;
            default: ACCENT=Color.parseColor("#22C55E"); ACCENT2=Color.parseColor(dark?"#4ADE80":"#16A34A");
        }
        ONACCENT=Color.parseColor("#FFFFFF");
        if(sp().getString("bgdesign","classic").equals("plain")) BORDER=CARD;

        LinearLayout root=col();
        // sticky layout: top bar pinned, only middle ScrollView scrolls, bottom nav pinned
        if(sp().getString("bgdesign","classic").equals("gradient")){
            GradientDrawable gd=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{BG,CARD,BG});
            root.setBackground(gd);
        }else root.setBackgroundColor(BG);
        root.addView(topBar());
        View topDivider=new View(this);
        topDivider.setLayoutParams(lp(-1,dp(1)));
        topDivider.setBackgroundColor(BORDER);
        root.addView(topDivider);
        ScrollView sv=new ScrollView(this);
        LinearLayout content=col();
        pad(content,13,10,13,16);
        sv.addView(content);
        root.addView(sv,new LinearLayout.LayoutParams(-1,0,1f));
        View navDivider=new View(this);
        navDivider.setLayoutParams(lp(-1,dp(1)));
        navDivider.setBackgroundColor(BORDER);
        root.addView(navDivider);
        root.addView(bottomNav());
        switch(screen){
            case "history": screenHistory(content); break;
            case "records": screenRecords(content); break;
            case "highlights": screenHighlights(content); break;
            case "running": screenSession(content,"run"); break;
            case "walking": screenSession(content,"walk"); break;
            case "profile": screenProfile(content); break;
            case "settings": screenSettings(content); break;
            case "search": screenSearch(content); break;
            case "notifs": screenNotifs(content); break;
            case "quick": screenQuick(content); break;
            case "day": screenDay(content,param.isEmpty()?Db.today():param); break;
            case "hourly": screenHourly(content,param.isEmpty()?Db.today():param); break;
            case "metric": screenMetric(content,param); break;
            case "badge": screenBadge(content,param); break;
            case "sensor": screenSensor(content); break;
            case "privacy": screenPrivacy(content); break;
            case "developer": screenDeveloper(content); break;
            case "about": screenAbout(content); break;
            case "daycount": screenDayCount(content); break;
            case "reminders": screenReminders(content); break;
            case "permissions": screenPermissions(content); break;
            case "help": screenHelp(content); break;
            default: screenHome(content);
        }
        if(drawerOpen){
            FrameLayout frame=new FrameLayout(this);
            frame.addView(root);
            View dim=new View(this);
            dim.setBackgroundColor(Color.parseColor("#99000000"));
            dim.setOnClickListener(v->{ drawerOpen=false; render(); });
            frame.addView(dim,new FrameLayout.LayoutParams(-1,-1));
            frame.addView(drawerPanel());
            setContentView(frame);
        }else setContentView(root);
    }

    View topBar(){
        LinearLayout bar=row();
        pad(bar,12,10,12,6);
        boolean isSettings=screen.equals("settings")||screen.equals("developer")||screen.equals("privacy");
        boolean isHome=screen.equals("home");
        if(isHome){
            bar.addView(iconBtn("☰",0,()->{ drawerOpen=true; render(); }));
            gapH(bar,6);
            ImageView logo=new ImageView(this);
            logo.setImageResource(R.drawable.ic_logo);
            logo.setLayoutParams(lp(dp(40),dp(40)));
            logo.setBackground(roundBg(CARD,BORDER,14));
            pad(logo,4,4,4,4);
            logo.setOnClickListener(v->go("about"));
            bar.addView(logo);
            LinearLayout names=col();
            LinearLayout.LayoutParams np=lp(0,-2); np.weight=1; np.leftMargin=dp(8);
            TextView name=tv("My Step Counter",16,true,TEXT);
            name.setSingleLine(true);
            TextView tag=tv(t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy"),11,false,MUTED);
            tag.setSingleLine(true);
            names.addView(name); names.addView(tag);
            names.setOnClickListener(v->go("about"));
            bar.addView(names,np);
            bar.addView(iconBtn("🔍",0,()->go("search")));
            gapH(bar,6);
            bar.addView(iconBtn("🔔",Db.get(this).unseenCount(),()->go("notifs")));
            gapH(bar,6);
            View av=avatarView(40);
            av.setOnClickListener(v->go("profile"));
            bar.addView(av);
        }else{
            bar.addView(iconBtn("☰",0,()->{ drawerOpen=true; render(); }));
            gapH(bar,6);
            if(!stack.isEmpty()){
                bar.addView(iconBtn("←",0,this::onBackPressed));
                gapH(bar,6);
            }
            LinearLayout names=col();
            LinearLayout.LayoutParams np=lp(0,-2); np.weight=1;
            names.addView(tv(screenTitle(),20,true,TEXT));
            names.addView(tv(screenSubtitle(),13,false,MUTED));
            bar.addView(names,np);
            bar.addView(iconBtn("👑",0,()->go("records")));
            gapH(bar,6);
            View av=avatarView(40);
            av.setOnClickListener(v->go("profile"));
            bar.addView(av);
        }
        return bar;
    }
    void gapH(LinearLayout parent,int w){ View v=new View(this); v.setLayoutParams(lp(dp(w),1)); parent.addView(v); }
    String screenTitle(){
        switch(screen){
            case "history": return "History";
            case "records": return t("আমার অর্জন","My Achievements");
            case "highlights": return "Highlights";
            case "running": return "Running";
            case "walking": return "Walking";
            case "profile": return "Profile";
            case "settings": return "Settings";
            case "search": return t("খুঁজুন","Search");
            case "notifs": return t("নোটিফিকেশন","Notifications");
            case "quick": return t("দ্রুত কাজ","Quick Actions");
            case "day": return t("দিনের হিসাব","Day Details");
            case "hourly": return t("ঘণ্টা অনুযায়ী","Hourly Steps");
            case "metric": return metricTitle(param);
            case "badge": return "Badge";
            case "sensor": return "Sensor";
            case "privacy": return "Privacy Policy";
            case "developer": return "Developer Info";
            case "about": return "About";
            case "daycount": return "My Step Day Count";
            case "reminders": return "Reminders";
            case "permissions": return "Permissions";
            case "help": return "Help";
            default: return "My Step Counter";
        }
    }
    String screenSubtitle(){
        switch(screen){
            case "settings": return t("ভাষা, থিম ও সব অপশন এক জায়গায়","Language, theme and all options");
            case "developer": return t("কার তৈরি এই অ্যাপ","Who built this app");
            case "history": return t("আগের দিনের Step হিসাব","Your past steps");
            case "records": return t("Badge আর অর্জনের তালিকা","Your badges and achievements");
            case "highlights": return t("সেরা দিন, Streak ও মোট হিসাব","Best day, streak & totals");
            case "running": return t("দৌড়ের সময় ও দূরত্ব","Run time & distance");
            case "walking": return t("হাঁটার সময় ও দূরত্ব","Walk time & distance");
            case "profile": return t("আপনার তথ্য","Your details");
            case "privacy": return t("তথ্য থাকে শুধু আপনার ফোনে","Your data stays on your phone");
            case "daycount": return t("মোট সক্রিয় দিন ও Streak","Total active days & streak");
            case "reminders": return t("হাঁটা ও Goal-এর Reminder","Walk & goal reminders");
            case "permissions": return t("কোন অনুমতি কেন লাগে","Why each permission is needed");
            case "help": return t("কীভাবে কাজ করে, সাধারণ প্রশ্ন","How it works, FAQ");
            default: return t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy");
        }
    }
    void showMenu(){
        String[] items={"🏠 Home","📅 History","🏆 Records","👤 Profile","⚙️ Settings",
                "🔍 "+t("খুঁজুন","Search"),"🔔 "+t("নোটিফিকেশন","Notifications"),
                "📊 "+t("ঘণ্টা অনুযায়ী","Hourly"),"ℹ️ About","👨‍💻 Developer Info"};
        String[] dest={"home","history","records","profile","settings","search","notifs","hourly","about","developer"};
        new AlertDialog.Builder(this).setTitle("My Step Counter")
                .setItems(items,(d,w)->{
                    if(dest[w].equals("home")||dest[w].equals("history")||dest[w].equals("records")
                            ||dest[w].equals("profile")||dest[w].equals("settings")) goRoot(dest[w]);
                    else go(dest[w]);
                }).show();
    }

    View bottomNav(){
        LinearLayout outer=col();
        pad(outer,10,4,10,10);
        LinearLayout nav=row();
        nav.setBackground(roundBg(CARD,BORDER,999));
        pad(nav,6,6,6,6);
        nav.addView(navItem("🏠","Home",screen.equals("home"),()->goRoot("home")));
        nav.addView(navItem("📅","History",screen.equals("history"),()->goRoot("history")));
        // centre raised footprints button
        TextView centre=tv("👣",23,false,ONACCENT);
        centre.setGravity(Gravity.CENTER);
        centre.setBackground(roundBg(ACCENT,ACCENT,999));
        LinearLayout.LayoutParams cp=lp(dp(54),dp(54));
        cp.topMargin=dp(-16);
        centre.setLayoutParams(cp);
        centre.setOnClickListener(v->go("quick"));
        nav.addView(centre);
        nav.addView(navItem("👤","Profile",screen.equals("profile"),()->goRoot("profile")));
        nav.addView(navItem("⚙️","Settings",screen.equals("settings"),()->goRoot("settings")));
        outer.addView(nav);
        return outer;
    }
    View navItem(String icon,String label,boolean active,Runnable onClick){
        LinearLayout l=col();
        l.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams p=lp(0,-2); p.weight=1;
        l.setLayoutParams(p);
        TextView i=tv(icon,20,false,active?ACCENT2:MUTED); i.setGravity(Gravity.CENTER);
        TextView t=tv(label,12,active,active?ACCENT2:MUTED); t.setGravity(Gravity.CENTER);
        l.addView(i); l.addView(t);
        if(active) l.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),0,999));
        pad(l,2,4,2,4);
        l.setOnClickListener(v->onClick.run());
        return l;
    }

    // ---------- HOME ----------
    String greeting(){
        int h=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if(bn()){
            String g=h<5?"শুভ রাত":h<12?"শুভ সকাল":h<16?"শুভ দুপুর":h<19?"শুভ বিকাল":"শুভ সন্ধ্যা";
            return g+", "+Prefs.name(this)+" 👋";
        }
        String g=h<12?"Good morning":h<17?"Good afternoon":"Good evening";
        return g+", "+Prefs.name(this)+" 👋";
    }
    void screenHome(LinearLayout root){
        Db db=Db.get(this);
        Db.Day today=db.day(Db.today());
        int goal=Prefs.goal(this);
        int pct=goal>0?Math.min(100,today.steps*100/goal):0;

        root.addView(tv(greeting(),22,true,TEXT));
        root.addView(tv(t("আজকের Step, Goal আর সব হিসাব এক জায়গায়","Today's steps, goal and stats in one place"),13.5f,false,MUTED));
        gap(root,12);

        LinearLayout c=card(root);
        LinearLayout head=row();
        TextView ht=tv(t("আজকের অগ্রগতি","Today's Progress"),17f,true,TEXT);
        head.addView(ht,new LinearLayout.LayoutParams(0,-2,1f));
        TextView datePill=pill("📅 "+dateShort(Db.today()));
        datePill.setOnClickListener(v->goRoot("history"));
        head.addView(datePill);
        c.addView(head);
        gap(c,10);
        LinearLayout main=row();
        Ring ring=new Ring(goal>0?(float)today.steps/goal:0,pct+"%","Goal\n"+fmtInt(goal)+" Steps");
        ring.setOnClickListener(v->go("hourly",Db.today()));
        main.addView(ring);
        gapH(main,14);
        LinearLayout right=col();
        TextView big=tv(fmtInt(today.steps),30,true,TEXT);
        big.setOnClickListener(v->go("hourly",Db.today()));
        right.addView(big);
        right.addView(tv(t("Steps হয়ে গেছে","Steps done"),12.5f,false,MUTED));
        // progress bar
        FrameLayout barWrap=new FrameLayout(this);
        LinearLayout.LayoutParams bwp=lpW(); bwp.topMargin=dp(9); bwp.height=dp(9);
        barWrap.setLayoutParams(bwp);
        barWrap.setBackground(roundBg(BORDER,0,999));
        View fill=new View(this);
        fill.setBackground(roundBg(ACCENT,0,999));
        barWrap.addView(fill,new FrameLayout.LayoutParams(0,-1));
        barWrap.post(()->{
            ViewGroup.LayoutParams fp=fill.getLayoutParams();
            fp.width=(int)(barWrap.getWidth()*Math.min(1f,goal>0?(float)today.steps/goal:0));
            fill.setLayoutParams(fp);
        });
        right.addView(barWrap);
        LinearLayout meta=row();
        LinearLayout.LayoutParams mp=lpW(); mp.topMargin=dp(8);
        meta.setLayoutParams(mp);
        TextView streak=tv("🔥 Streak: "+bnNum(String.valueOf(db.streak(goal)))+t(" দিন"," days"),12.5f,true,ACCENT2);
        streak.setOnClickListener(v->go("records"));
        meta.addView(streak);
        gapH(meta,10);
        TextView off=tv(Prefs.paused(this)?t("⏸️ বন্ধ আছে","⏸️ Paused"):"● Offline",12.5f,true,ACCENT2);
        off.setOnClickListener(v->go("sensor"));
        meta.addView(off);
        right.addView(meta);
        main.addView(right,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(main);
        // week bars
        List<Db.Day> week=db.lastDays(7);
        int[] vals=new int[7]; String[] labs=new String[7];
        String[] bnDays={"র","সো","ম","বু","বৃ","শু","শ"};
        String[] enDays={"Su","Mo","Tu","We","Th","Fr","Sa"};
        for(int i=0;i<7;i++){
            vals[i]=week.get(i).steps;
            try{
                Date d=new SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(week.get(i).date);
                Calendar cal=Calendar.getInstance(); cal.setTime(d);
                labs[i]=bn()?bnDays[cal.get(Calendar.DAY_OF_WEEK)-1]:enDays[cal.get(Calendar.DAY_OF_WEEK)-1];
            }catch(Exception e){ labs[i]=""; }
        }
        BarChart chart=new BarChart(vals,labs);
        chart.highlight=6;
        chart.onTap=idx->go("day",week.get(idx).date);
        gap(c,6);
        c.addView(chart);

        // Daily Quote card
        String[] dq=Quotes.forToday();
        String quoteText=bn()?dq[0]:dq[1];
        LinearLayout qc=card(root);
        LinearLayout qh=row();
        qh.addView(tv("💬 "+t("আজকের Quote","Daily Quote"),13,true,ACCENT2),
                new LinearLayout.LayoutParams(0,-2,1f));
        qh.addView(tv("⧉",14,false,MUTED));
        qc.addView(qh);
        gap(qc,5);
        TextView qv=tv(quoteText,14.5f,false,TEXT);
        qv.setTypeface(Typeface.create("serif",Typeface.ITALIC));
        qc.addView(qv);
        gap(qc,4);
        qc.addView(tv(t("চাপ দিলে Copy হবে","Tap to copy"),10.5f,false,MUTED));
        qc.setOnClickListener(v->{
            android.content.ClipboardManager cm=(android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Daily Quote",quoteText));
            Toast.makeText(this,t("✅ Quote Copy হয়েছে।","✅ Quote copied."),Toast.LENGTH_SHORT).show();
        });
        qc.setOnLongClickListener(v->{
            Intent share=new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT,quoteText+" — My Step Counter");
            startActivity(Intent.createChooser(share,t("Quote শেয়ার করুন","Share quote")));
            return true;
        });

        // metric grid
        double dist=Prefs.distanceKm(this,today.steps);
        double cal=Prefs.calories(this,today.steps);
        float cadence=sp().getFloat("last_cadence",0);
        double speedKmh=cadence>0?cadence*Prefs.strideM(this)*60/1000.0
                :(today.activeMin>0?dist/(today.activeMin/60.0):0);
        double speed=Prefs.mile(this)?speedKmh/1.609344:speedKmh;
        String[][] metrics={
            {"distance","📍 Distance",Prefs.formatDistance(this,today.steps),""},
            {"calories","🔥 Calories",String.format(Locale.US,"%.0f",cal),"kcal"},
            {"active","⏱️ Active Time",String.valueOf(today.activeMin),"min"},
            {"speed","⚡ Speed",String.format(Locale.US,"%.1f",speed),Prefs.mile(this)?"mile/h":"km/h"},
            {"walking","🚶 Walking",fmtInt(today.walk),"Steps"},
            {"running","🏃 Running",fmtInt(today.run),"Steps"},
        };
        for(int i=0;i<metrics.length;i+=2){
            LinearLayout r=row();
            for(int j=i;j<i+2;j++){
                LinearLayout m=col();
                m.setBackground(roundBg(CARD,BORDER,16));
                pad(m,11,10,11,10);
                LinearLayout.LayoutParams p=lp(0,-2); p.weight=1;
                if(j==i) p.rightMargin=dp(5); else p.leftMargin=dp(5);
                m.setLayoutParams(p);
                m.addView(tv(metrics[j][1],13,false,MUTED));
                LinearLayout vr=row();
                vr.addView(tv(metrics[j][2],21,true,TEXT));
                gapH(vr,4);
                vr.addView(tv(metrics[j][3],11,false,MUTED));
                m.addView(vr);
                final String key=metrics[j][0];
                m.setOnClickListener(v->{
                    if(key.equals("running")) go("running");
                    else if(key.equals("walking")) go("walking");
                    else go("metric",key);
                });
                r.addView(m);
            }
            LinearLayout.LayoutParams rp=lpW(); rp.bottomMargin=dp(9);
            root.addView(r,rp);
        }
        if(Prefs.paused(this)){
            LinearLayout pc=card(root);
            pc.addView(tv(t("⏸️ Step গোনা বন্ধ আছে","⏸️ Counting is paused"),14,true,TEXT));
            gap(pc,8);
            Button resume=btn(t("আবার চালু করুন","Resume counting"),true);
            resume.setOnClickListener(v->{ sp().edit().putBoolean("paused",false).apply(); render(); });
            pc.addView(resume);
        }
    }

    // ---------- HISTORY / DAY / HOURLY ----------
    void screenHistory(LinearLayout root){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        LinearLayout tabs=row();
        String[][] tabDefs={{"7",t("৭ দিন","7 Days")},{"30",t("৩০ দিন","30 Days")},{"hourly",t("ঘণ্টা অনুযায়ী","Hourly")}};
        for(String[] td:tabDefs){
            Button b=btn(td[1],histTab.equals(td[0]));
            LinearLayout.LayoutParams p=lp(0,-2); p.weight=1; p.rightMargin=dp(6);
            b.setLayoutParams(p);
            b.setOnClickListener(v->{ histTab=td[0]; render(); });
            tabs.addView(b);
        }
        root.addView(tabs);
        gap(root,11);
        if(histTab.equals("hourly")){
            hourlyContent(root,Db.today());
            return;
        }
        int n=histTab.equals("30")?30:7;
        List<Db.Day> days=db.lastDays(n);
        LinearLayout c=card(root);
        c.addView(tv(n==7?t("গত ৭ দিন","Last 7 days"):t("গত ৩০ দিন","Last 30 days"),15,true,TEXT));
        gap(c,8);
        int[] vals=new int[n]; String[] labs=new String[n];
        for(int i=0;i<n;i++){
            vals[i]=days.get(i).steps;
            labs[i]=(n==7||i%5==0)?days.get(i).date.substring(8):"";
        }
        BarChart chart=new BarChart(vals,labs);
        chart.highlight=n-1;
        chart.onTap=idx->go("day",days.get(idx).date);
        c.addView(chart);
        long sum=0; for(Db.Day d:days) sum+=d.steps;
        c.addView(tv(t("মোট: ","Total: ")+fmtInt(sum)+" Steps • "+t("গড়: ","Average: ")+fmtInt(sum/n)+" Steps",12.5f,false,MUTED));
        // list newest first
        for(int i=n-1;i>=0;i--){
            Db.Day d=days.get(i);
            LinearLayout r=card(root);
            LinearLayout line=row();
            LinearLayout left=col();
            left.addView(tv(dateLabel(d.date),13.5f,true,TEXT));
            left.addView(tv(Prefs.formatDistance(this,d.steps)
                    +" • "+d.activeMin+" min"+(d.steps>=goal?t(" • ✅ Goal পূরণ"," • ✅ Goal met"):""),11.5f,false,MUTED));
            line.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(fmtInt(d.steps)+" Steps",15,true,d.steps>=goal?ACCENT2:TEXT));
            r.addView(line);
            r.setOnClickListener(v->go("day",d.date));
        }
    }
    void hourlyContent(LinearLayout root,String date){
        int[] hours=Db.get(this).hourly(date);
        LinearLayout c=card(root);
        c.addView(tv(dateLabel(date),15,true,TEXT));
        gap(c,8);
        String[] labs=new String[24];
        for(int h=0;h<24;h++) labs[h]=h%3==0?String.valueOf(h):"";
        BarChart chart=new BarChart(hours,labs);
        chart.setLayoutParams(lp(-1,dp(140)));
        c.addView(chart);
        int total=0,bestHour=0;
        for(int h=0;h<24;h++){ total+=hours[h]; if(hours[h]>hours[bestHour]) bestHour=h; }
        c.addView(tv(t("মোট: ","Total: ")+fmtInt(total)+" Steps",13,true,TEXT));
        if(total>0) c.addView(tv(t("সবচেয়ে বেশি হেঁটেছেন ","Most active at ")
                +hourLabel(bestHour)+t("টায় ("," (")+fmtInt(hours[bestHour])+" Steps)",12.5f,false,MUTED));
        // hour rows with steps
        for(int h=0;h<24;h++){
            if(hours[h]==0) continue;
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv(hourLabel(h),13,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(fmtInt(hours[h])+" Steps",13,true,TEXT));
            c.addView(line);
        }
        if(total==0) c.addView(tv(t("এই দিনে এখনো Step রেকর্ড হয়নি।","No steps recorded this day yet."),12.5f,false,MUTED));
    }
    String hourLabel(int h){
        if(bn()){
            String ap=h<12?"সকাল":h<16?"দুপুর":h<19?"বিকাল":"রাত";
            int hh=h%12; if(hh==0) hh=12;
            return ap+" "+bnNum(String.valueOf(hh));
        }
        int hh=h%12; if(hh==0) hh=12;
        return hh+(h<12?" AM":" PM");
    }
    void screenHourly(LinearLayout root,String date){ hourlyContent(root,date); }

    void screenDay(LinearLayout root,String date){
        Db.Day d=Db.get(this).day(date);
        int goal=Prefs.goal(this);
        LinearLayout c=card(root);
        c.addView(tv(dateLabel(date),16,true,TEXT));
        gap(c,8);
        LinearLayout main=row();
        main.addView(new Ring(goal>0?(float)d.steps/goal:0,
                (goal>0?Math.min(100,d.steps*100/goal):0)+"%","Goal\n"+fmtInt(goal)));
        gapH(main,14);
        LinearLayout right=col();
        right.addView(tv(fmtInt(d.steps),28,true,TEXT));
        right.addView(tv("Steps",12.5f,false,MUTED));
        right.addView(tv(d.steps>=goal?t("✅ Goal পূরণ হয়েছে","✅ Goal met")
                :t("Goal থেকে বাকি ","")+fmtInt(Math.max(0,goal-d.steps))+" Steps",12.5f,true,ACCENT2));
        main.addView(right,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(main);
        String[][] rows={
            {"📍 Distance",Prefs.formatDistance(this,d.steps)},
            {"🔥 Calories",String.format(Locale.US,"%.0f kcal",Prefs.calories(this,d.steps))},
            {"⏱️ Active Time",d.activeMin+" min"},
            {"🚶 Walking",fmtInt(d.walk)+" Steps"},
            {"🏃 Running",fmtInt(d.run)+" Steps"},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(9);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],14,true,TEXT));
            c.addView(line);
        }
        gap(root,2);
        hourlyContent(root,date);
    }

    // ---------- METRIC DETAIL ----------
    String metricTitle(String key){
        switch(key){
            case "distance": return "Distance";
            case "calories": return "Calories";
            case "active": return "Active Time";
            case "speed": return "Speed";
            case "walking": return "Walking";
            case "running": return "Running";
            default: return "Details";
        }
    }
    double metricValue(Db.Day d,String key){
        switch(key){
            case "distance": return Prefs.distanceKm(this,d.steps);
            case "calories": return Prefs.calories(this,d.steps);
            case "active": return d.activeMin;
            case "speed": return d.activeMin>0?Prefs.distanceKm(this,d.steps)/(d.activeMin/60.0):0;
            case "walking": return d.walk;
            case "running": return d.run;
            default: return d.steps;
        }
    }
    String metricUnit(String key){
        switch(key){
            case "distance": return "km";
            case "calories": return "kcal";
            case "active": return "min";
            case "speed": return "km/h";
            default: return "Steps";
        }
    }
    String metricExplain(String key){
        switch(key){
            case "distance": return t("আপনার Height থেকে এক Step-এর দৈর্ঘ্য ধরে হিসাব করা হয়। Height ঠিক থাকলে Distance আরও সঠিক হবে। Profile থেকে Height বদলাতে পারবেন।",
                    "Calculated from your stride length, estimated from your height. Set your correct height in Profile for better accuracy.");
            case "calories": return t("Distance আর আপনার Weight দিয়ে আনুমানিক হিসাব। আসল ক্যালোরি শরীরভেদে কিছুটা কম-বেশি হতে পারে।",
                    "An estimate from distance and your weight. Real burn varies by body.");
            case "active": return t("যেসব মিনিটে Step হয়েছে, সেগুলো যোগ করে Active Time ধরা হয়।",
                    "Minutes in which you took at least one step.");
            case "speed": return t("হাঁটার গতি থেকে হিসাব করা আনুমানিক Speed। দ্রুত হাঁটলে বা দৌড়ালে Speed বাড়বে।",
                    "Estimated from your walking pace. Faster walking or running raises it.");
            case "walking": return t("মিনিটে ১৩০ Step-এর কম গতির Stepগুলো Walking হিসেবে ধরা হয়।",
                    "Steps below 130 steps/minute count as Walking.");
            case "running": return t("মিনিটে ১৩০ বা তার বেশি Step গতির Stepগুলো Running হিসেবে ধরা হয়।",
                    "Steps at 130+ steps/minute count as Running.");
            default: return "";
        }
    }
    void screenMetric(LinearLayout root,String key){
        Db db=Db.get(this);
        Db.Day today=db.day(Db.today());
        LinearLayout c=card(root);
        c.addView(tv(metricTitle(key),15,true,TEXT));
        gap(c,6);
        LinearLayout vr=row();
        if(key.equals("distance")){
            vr.addView(tv(Prefs.formatDistance(this,today.steps),32,true,TEXT));
        }else{
            vr.addView(tv(String.format(Locale.US,key.equals("walking")||key.equals("running")||key.equals("active")?"%.0f":"%.1f",metricValue(today,key)),32,true,TEXT));
            gapH(vr,5);
            vr.addView(tv(metricUnit(key),13,false,MUTED));
        }
        c.addView(vr);
        c.addView(tv(t("আজকের হিসাব","Today"),12,false,MUTED));
        gap(c,12);
        c.addView(tv(t("গত ৭ দিন","Last 7 days"),13.5f,true,TEXT));
        gap(c,6);
        List<Db.Day> week=db.lastDays(7);
        int[] vals=new int[7]; String[] labs=new String[7];
        for(int i=0;i<7;i++){ vals[i]=(int)Math.round(metricValue(week.get(i),key)*10); labs[i]=week.get(i).date.substring(8); }
        BarChart chart=new BarChart(vals,labs);
        chart.highlight=6;
        chart.onTap=idx->go("day",week.get(idx).date);
        c.addView(chart);
        gap(c,8);
        c.addView(tv(metricExplain(key),12.5f,false,MUTED));
    }


    // ---------- HIGHLIGHTS ----------
    void screenHighlights(LinearLayout root){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        Db.Day best=db.bestDay();
        List<Db.Day> week=db.lastDays(7);
        List<Db.Day> month=db.lastDays(30);
        long weekTotal=0, monthTotal=0;
        for(Db.Day d:week) weekTotal+=d.steps;
        for(Db.Day d:month) monthTotal+=d.steps;
        if(best!=null&&best.steps>0){
            LinearLayout bc=card(root);
            bc.addView(tv(t("🏅 সেরা দিন","🏅 Best Day"),17,true,TEXT));
            gap(bc,5);
            bc.addView(tv(dateLabel(best.date),13,false,MUTED));
            bc.addView(tv(fmtInt(best.steps)+" Steps",26,true,ACCENT2));
            bc.addView(tv(String.format(Locale.US,"📍 %s   🔥 %.0f kcal",
                    Prefs.formatDistance(this,best.steps),Prefs.calories(this,best.steps)),12.5f,false,MUTED));
            bc.setOnClickListener(v->go("day",best.date));
        }
        LinearLayout c=card(root);
        c.addView(tv("Highlights",17.5f,true,TEXT));
        gap(c,6);
        String[][] rows={
            {"🔥 "+t("বর্তমান Streak","Current Streak"),bnNum(String.valueOf(db.streak(goal)))+t(" দিন"," days")},
            {"📅 "+t("সেরা Streak","Best Streak"),bnNum(String.valueOf(db.bestStreak(goal)))+t(" দিন"," days")},
            {"🗓️ "+t("এই সপ্তাহে মোট","This week total"),fmtInt(weekTotal)+" Steps"},
            {"📊 "+t("সপ্তাহের দৈনিক গড়","Week daily average"),fmtInt(weekTotal/7)+" Steps"},
            {"🗓️ "+t("গত ৩০ দিনে মোট","Last 30 days total"),fmtInt(monthTotal)+" Steps"},
            {"👣 "+t("সব মিলিয়ে মোট","All-time total"),fmtInt(db.totalSteps())+" Steps"},
            {"📍 "+t("মোট Distance","Total Distance"),
                Prefs.formatDistance(this,db.totalSteps())},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(9);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],14.5f,true,TEXT));
            c.addView(line);
        }
        LinearLayout wc=card(root);
        wc.addView(tv(t("গত ৭ দিন","Last 7 days"),15.5f,true,TEXT));
        gap(wc,8);
        int[] vals=new int[7]; String[] labs=new String[7];
        for(int i=0;i<7;i++){ vals[i]=week.get(i).steps; labs[i]=week.get(i).date.substring(8); }
        BarChart chart=new BarChart(vals,labs);
        chart.highlight=6;
        chart.onTap=idx->go("day",week.get(idx).date);
        wc.addView(chart);
        Button ach=btn(t("👑 আমার অর্জন দেখুন","👑 View My Achievements"),false);
        ach.setOnClickListener(v->go("records"));
        root.addView(ach,lpW());
    }

    // ---------- RECORDS / BADGES (আমার অর্জন) ----------
    static class Badge{
        String id,icon,titleBn,titleEn,descBn,descEn; long target,current;
        Badge(String id,String icon,String tb,String te,String db,String de,long target,long current){
            this.id=id;this.icon=icon;titleBn=tb;titleEn=te;descBn=db;descEn=de;this.target=target;this.current=current;
        }
        boolean earned(){ return current>=target; }
    }
    List<Badge> badges(){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        long total=db.totalSteps();
        Db.Day best=db.bestDay();
        int bestSteps=best==null?0:best.steps;
        int streak=db.streak(goal), bestStreak=db.bestStreak(goal);
        List<Badge> out=new ArrayList<>();
        out.add(new Badge("first_goal","🎯","প্রথম Goal পূরণ","First Goal",
                "একদিনে Daily Goal পূরণ করুন।","Reach your daily goal once.",goal,bestSteps));
        out.add(new Badge("day_20k","🔥","একদিনে ২০,০০০ Steps","20,000 Steps in a Day",
                "একদিনে ২০,০০০ Steps হাঁটুন।","Walk 20,000 steps in one day.",20000,bestSteps));
        out.add(new Badge("total_100k","👣","মোট ১,০০,০০০ Steps","100,000 Total Steps",
                "সব মিলিয়ে ১ লক্ষ Steps পূরণ করুন।","Reach 100,000 steps in total.",100000,total));
        out.add(new Badge("total_1m","🏆","মোট ১০,০০,০০০ Steps","1,000,000 Total Steps",
                "সব মিলিয়ে ১০ লক্ষ Steps পূরণ করুন।","Reach 1,000,000 steps in total.",1000000,total));
        out.add(new Badge("streak_7","📅","৭ দিনের Streak","7-Day Streak",
                "টানা ৭ দিন Goal পূরণ করুন।","Meet your goal 7 days in a row.",7,Math.max(streak,bestStreak)));
        out.add(new Badge("streak_30","👑","৩০ দিনের Streak","30-Day Streak",
                "টানা ৩০ দিন Goal পূরণ করুন।","Meet your goal 30 days in a row.",30,Math.max(streak,bestStreak)));
        return out;
    }
    void screenRecords(LinearLayout root){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        Db.Day best=db.bestDay();
        LinearLayout c=card(root);
        c.addView(tv(t("আমার অর্জন","My Achievements"),17.5f,true,TEXT));
        int earnedCount=0; for(Badge bb:badges()) if(bb.earned()) earnedCount++;
        gap(c,4);
        c.addView(tv("👑 "+bnNum(String.valueOf(earnedCount))+" / "+bnNum(String.valueOf(badges().size()))
                +t("টি Badge অর্জন হয়েছে"," badges earned"),13,true,ACCENT2));
        gap(c,8);
        String[][] rows={
            {"🔥 Streak",bnNum(String.valueOf(db.streak(goal)))+t(" দিন"," days")},
            {"📅 "+t("সেরা Streak","Best Streak"),bnNum(String.valueOf(db.bestStreak(goal)))+t(" দিন"," days")},
            {"👣 "+t("সব মিলিয়ে মোট","All-time total"),fmtInt(db.totalSteps())+" Steps"},
            {"📍 "+t("মোট Distance","Total Distance"),Prefs.formatDistance(this,db.totalSteps())},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],14,true,TEXT));
            c.addView(line);
        }
        if(best!=null&&best.steps>0){
            LinearLayout bc=card(root);
            bc.addView(tv(t("🏅 সেরা দিন","🏅 Best Day"),14,true,TEXT));
            gap(bc,4);
            bc.addView(tv(dateLabel(best.date),13,false,MUTED));
            bc.addView(tv(fmtInt(best.steps)+" Steps",22,true,ACCENT2));
            bc.setOnClickListener(v->go("day",best.date));
        }
        root.addView(tv("Badges",16,true,TEXT));
        gap(root,8);
        for(Badge b:badges()){
            LinearLayout bc=card(root);
            LinearLayout line=row();
            TextView ic=tv(b.icon,24,false,TEXT);
            ic.setGravity(Gravity.CENTER);
            ic.setLayoutParams(lp(dp(46),dp(46)));
            ic.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),BORDER,999));
            if(!b.earned()) ic.setAlpha(0.45f);
            line.addView(ic);
            gapH(line,11);
            LinearLayout mid=col();
            mid.addView(tv(bn()?b.titleBn:b.titleEn,15.5f,true,b.earned()?TEXT:MUTED));
            mid.addView(tv(b.earned()?t("✅ অর্জন হয়েছে","✅ Earned")
                    :fmtInt(Math.min(b.current,b.target))+" / "+fmtInt(b.target),11.5f,false,MUTED));
            line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv("›",20,false,MUTED));
            bc.addView(line);
            bc.setOnClickListener(v->go("badge",b.id));
        }
    }
    void screenBadge(LinearLayout root,String id){
        Badge found=null;
        for(Badge b:badges()) if(b.id.equals(id)) found=b;
        if(found==null){ root.addView(tv(t("Badge পাওয়া যায়নি।","Badge not found."),14,false,TEXT)); return; }
        LinearLayout c=card(root);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView ic=tv(found.icon,44,false,TEXT);
        ic.setGravity(Gravity.CENTER);
        ic.setLayoutParams(lp(dp(92),dp(92)));
        ic.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),ACCENT,999));
        if(!found.earned()) ic.setAlpha(0.5f);
        c.addView(ic);
        gap(c,10);
        TextView title=tv(bn()?found.titleBn:found.titleEn,18,true,TEXT);
        title.setGravity(Gravity.CENTER);
        c.addView(title);
        TextView desc=tv(bn()?found.descBn:found.descEn,13,false,MUTED);
        desc.setGravity(Gravity.CENTER);
        c.addView(desc);
        gap(c,12);
        int pct=found.target>0?(int)Math.min(100,found.current*100/found.target):0;
        c.addView(tv(fmtInt(Math.min(found.current,found.target))+" / "+fmtInt(found.target)+" ("+pct+"%)",15,true,ACCENT2));
        gap(c,8);
        c.addView(tv(found.earned()?t("✅ এই Badge অর্জন হয়ে গেছে। আলহামদুলিল্লাহ!","✅ Badge earned. Well done!")
                :t("আরও "+fmtInt(found.target-found.current)+" বাকি আছে।","Only "+fmtInt(found.target-found.current)+" to go."),13,false,MUTED));
    }

    // ---------- dialogs ----------
    interface InputCb{ void done(String v); }
    void inputDialog(String title,String initial,boolean numeric,InputCb cb){
        EditText et=new EditText(this);
        et.setText(initial);
        et.setSelection(et.getText().length());
        if(numeric) et.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        int p=dp(20); et.setPadding(p,dp(10),p,dp(10));
        new AlertDialog.Builder(this).setTitle(title).setView(et)
                .setPositiveButton(t("সেভ করুন","Save"),(d,w)->cb.done(et.getText().toString().trim()))
                .setNegativeButton(t("বাতিল","Cancel"),null).show();
    }
    void infoDialog(String title,String body){
        new AlertDialog.Builder(this).setTitle(title).setMessage(body)
                .setPositiveButton(t("ঠিক আছে","OK"),null).show();
    }
    LinearLayout settingRow(LinearLayout parent,String icon,String title,String subtitle,String value,Runnable onClick){
        LinearLayout line=row();
        LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(4); p.bottomMargin=dp(4);
        line.setLayoutParams(p);
        TextView iconBox=tv(icon,20,false,TEXT);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setLayoutParams(lp(dp(44),dp(44)));
        iconBox.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),0,13));
        line.addView(iconBox);
        gapH(line,10);
        LinearLayout mid=col();
        mid.addView(tv(title,15.5f,true,TEXT));
        if(subtitle!=null&&!subtitle.isEmpty()) mid.addView(tv(subtitle,12.5f,false,MUTED));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        if(value!=null&&!value.isEmpty()){
            TextView valuePill=pill(value);
            line.addView(valuePill);
        }
        line.addView(tv("  ›",17,false,MUTED));
        pad(line,2,7,2,7);
        if(onClick!=null) line.setOnClickListener(v->onClick.run());
        parent.addView(line);
        return line;
    }
    View toggleView(boolean on,Runnable onClick){
        TextView v=tv(on?"☑":"☐",22,true,on?ACCENT2:MUTED);
        v.setGravity(Gravity.CENTER);
        v.setLayoutParams(lp(dp(40),dp(40)));
        v.setOnClickListener(x->onClick.run());
        return v;
    }
    LinearLayout toggleRow(LinearLayout parent,String icon,String title,String subtitle,boolean on,Runnable onClick){
        LinearLayout line=row();
        LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(4); p.bottomMargin=dp(4);
        line.setLayoutParams(p);
        TextView tIcon=tv(icon,20,false,TEXT);
        tIcon.setGravity(Gravity.CENTER);
        tIcon.setLayoutParams(lp(dp(44),dp(44)));
        tIcon.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),0,13));
        line.addView(tIcon);
        gapH(line,10);
        LinearLayout mid=col();
        mid.addView(tv(title,15.5f,true,TEXT));
        if(subtitle!=null&&!subtitle.isEmpty()) mid.addView(tv(subtitle,12.5f,false,MUTED));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        line.addView(toggleView(on,onClick));
        pad(line,2,5,2,5);
        line.setOnClickListener(v->onClick.run());
        parent.addView(line);
        return line;
    }

    // ---------- PROFILE ----------
    void screenProfile(LinearLayout root){
        LinearLayout c=card(root);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        View av=avatarView(92);
        c.addView(av);
        gap(c,9);
        TextView nm=tv(Prefs.name(this),19,true,TEXT); nm.setGravity(Gravity.CENTER);
        c.addView(nm);
        TextView sub=tv(t("👣 My Step Counter ব্যবহারকারী","👣 My Step Counter user"),12,false,MUTED);
        sub.setGravity(Gravity.CENTER);
        c.addView(sub);
        gap(c,8);
        Db db=Db.get(this);
        TextView stats=tv(fmtInt(db.totalSteps())+" Steps • 🔥 "+db.streak(Prefs.goal(this))+t(" দিনের Streak","-day Streak"),12.5f,true,ACCENT2);
        stats.setGravity(Gravity.CENTER);
        c.addView(stats);

        LinearLayout e=card(root);
        e.addView(tv(t("তথ্য বদলান","Edit Details"),17,true,TEXT));
        settingRow(e,"👤",t("নাম","Name"),"",Prefs.name(this),()->
            inputDialog(t("নাম","Name"),Prefs.name(this),false,v->{
                if(!v.isEmpty()){ sp().edit().putString("name",v).apply(); render(); }
            }));
        settingRow(e,"📏","Height",t("Distance হিসাবের জন্য","For distance calculation"),
            String.format(Locale.US,"%.0f cm",Prefs.heightCm(this)),()->
            inputDialog("Height (cm)",String.valueOf((int)Prefs.heightCm(this)),true,v->{
                try{ float h=Float.parseFloat(v); if(h>80&&h<250){ sp().edit().putFloat("height",h).apply(); render(); } }catch(Exception ignored){}
            }));
        settingRow(e,"⚖️","Weight",t("Calories হিসাবের জন্য","For calories calculation"),
            String.format(Locale.US,"%.0f kg",Prefs.weightKg(this)),()->
            inputDialog("Weight (kg)",String.valueOf((int)Prefs.weightKg(this)),true,v->{
                try{ float w=Float.parseFloat(v); if(w>20&&w<300){ sp().edit().putFloat("weight",w).apply(); render(); } }catch(Exception ignored){}
            }));
        settingRow(e,"🎯","Daily Goal","",fmtInt(Prefs.goal(this))+" Steps",()->
            inputDialog("Daily Goal (Steps)",String.valueOf(Prefs.goal(this)),true,v->{
                try{ int g=Integer.parseInt(v); if(g>=100&&g<=100000){ sp().edit().putInt("goal",g).apply(); StepWidget.updateAll(this); render(); } }catch(Exception ignored){}
            }));
        toggleRow(e,"🖼️",t("Profile ছবি","Profile Photo"),
            t("বন্ধ করলে নামের অক্ষর দেখাবে","Off shows your initials"),
            sp().getBoolean("avatar_photo",true),()->{
                sp().edit().putBoolean("avatar_photo",!sp().getBoolean("avatar_photo",true)).apply(); render();
            });
    }

    // ---------- SEARCH ----------
    // ---------- SEARCH (full in-app) ----------
    static class SearchItem{
        String group,icon,title,sub,keywords,dest,param;
        SearchItem(String g,String i,String ti,String su,String kw,String d,String pa){
            group=g;icon=i;title=ti;sub=su;keywords=kw;dest=d;param=pa;
        }
    }
    String normSearch(String s){
        if(s==null) return "";
        String digits="০১২৩৪৫৬৭৮৯";
        StringBuilder sb=new StringBuilder();
        for(char c:s.toLowerCase(Locale.US).toCharArray()){
            int idx=digits.indexOf(c);
            sb.append(idx>=0?(char)('0'+idx):c);
        }
        return sb.toString().replace(",","").trim();
    }
    List<SearchItem> searchIndex(){
        List<SearchItem> out=new ArrayList<>();
        Db db=Db.get(this); int goal=Prefs.goal(this);
        Db.Day today=db.day(Db.today());
        // screens & settings & metrics (Bangla + English + synonyms)
        String[][] entries={
            {"screen","🏠","Home",t("আজকের Steps ও Goal","Today's steps and goal"),
             "home আজকের steps goal হোম মূল today","home",""},
            {"screen","📅","History",t("আগের দিনের হিসাব","Past days"),
             "history ইতিহাস আগের দিন past days graph গ্রাফ","history",""},
            {"screen","⭐","Highlights",t("সেরা দিন, Streak, সপ্তাহ/মাসের মোট","Best day, streak, week/month totals"),
             "highlights হাইলাইটস সেরা best streak সপ্তাহ মাস মোট total records রেকর্ড","highlights",""},
            {"screen","👑",t("আমার অর্জন","My Achievements"),t("Badge আর অর্জনের তালিকা","Badges and achievements"),
             "অর্জন achievements badge ব্যাজ crown মুকুট","records",""},
            {"screen","👤","Profile",t("নাম, Height, Weight, Goal","Name, height, weight, goal"),
             "profile প্রোফাইল নাম name height উচ্চতা weight ওজন goal লক্ষ্য","profile",""},
            {"screen","⚙️","Settings",t("সব অপশন","All options"),
             "settings সেটিংস অপশন options","settings",""},
            {"screen","👨‍💻","Developer Info",t("অ্যাপটি কে বানিয়েছে","Who made this app"),
             "developer ডেভেলপার mashrafe মাশরাফে বানিয়েছে about","developer",""},
            {"screen","🔒","Privacy Policy",t("আপনার তথ্য কোথায় থাকে","Where your data stays"),
             "privacy প্রাইভেসি তথ্য data permission অনুমতি","privacy",""},
            {"screen","ℹ️","About",t("অ্যাপ সম্পর্কে","About the app"),
             "about সম্পর্কে version সংস্করণ","about",""},
            {"screen","🔔",t("নোটিফিকেশন","Notifications"),t("Goal, Badge, Update-এর খবর","Goal, badge and update alerts"),
             "notification নোটিফিকেশন খবর alert","notifs",""},
            {"screen","📊",t("ঘণ্টা অনুযায়ী Steps","Hourly Steps"),t("আজ কোন ঘণ্টায় কত Steps","Steps by hour today"),
             "hourly ঘণ্টা hour আজকের","hourly",Db.today()},
            {"screen","👣","My Step Day Count",t("মোট সক্রিয় দিন","Total active days"),
             "day count মোট সক্রিয় দিন active days journey যাত্রা","daycount",""},
            {"screen","⏰","Reminders",t("হাঁটা ও Goal Reminder","Walk & goal reminders"),
             "reminder রিমাইন্ডার মনে করিয়ে alarm সময়","reminders",""},
            {"screen","🔐","Permissions",t("অনুমতির অবস্থা","Permission status"),
             "permission অনুমতি battery ব্যাটারি autostart","permissions",""},
            {"screen","❓","Help",t("কীভাবে কাজ করে","How it works"),
             "help সাহায্য faq প্রশ্ন how কাজ","help",""},
            {"settings","🌐","Language",t("ভাষা বেছে নিন","Choose language"),
             "language ভাষা বাংলা bangla english ইংরেজি","settings",""},
            {"settings","🎨","Appearance",t("Dark / Mid / Light / System","Dark / Mid / Light / System"),
             "appearance theme থিম dark light mid রং color mode","settings",""},
            {"settings","✨","Design",t("Background, Accent, Icon, Font","Background, accent, icon, font"),
             "design ডিজাইন background accent icon font text size লেখা","settings-design",""},
            {"settings","🔄","App Update",t("নতুন version চেক করুন","Check for a new version"),
             "update আপডেট version নতুন github","settings",""},
            {"settings","💾","Backup",t("Backup বের করুন / ফিরিয়ে আনুন","Export / import backup"),
             "backup ব্যাকআপ export import ফাইল save","settings",""},
            {"settings","📡","Sensor",t("কোন sensor দিয়ে গোনা হচ্ছে","Which sensor counts steps"),
             "sensor সেন্সর offline অফলাইন accuracy সঠিক","sensor",""},
            {"settings","🎯","Daily Goal",fmtInt(goal)+" Steps",
             "goal লক্ষ্য daily target টার্গেট","profile",""},
            {"settings","⏸️",t("Step গোনা বন্ধ/চালু","Pause / Resume counting"),"",
             "pause resume বন্ধ চালু counting গোনা","quick",""},
            {"settings","🔔","Live Notification",t("Notification bar-এ Steps","Steps in notification bar"),
             "live notification নোটিফিকেশন bar","settings",""},
            {"metric","📍","Distance",String.format(Locale.US,"%.1f km",Prefs.distanceKm(this,today.steps)),
             "distance দূরত্ব km কিলোমিটার","metric","distance"},
            {"metric","🔥","Calories",String.format(Locale.US,"%.0f kcal",Prefs.calories(this,today.steps)),
             "calories ক্যালোরি kcal burn","metric","calories"},
            {"metric","⏱️","Active Time",today.activeMin+" min",
             "active time সক্রিয় সময় মিনিট minute","metric","active"},
            {"metric","⚡","Speed","","speed গতি km/h pace","metric","speed"},
            {"metric","🚶","Walking",fmtInt(today.walk)+" Steps • "+Prefs.formatDistance(this,today.walk),
             "walking হাঁটা walk সময় দূরত্ব","walking",""},
            {"metric","🏃","Running",fmtInt(today.run)+" Steps • "+Prefs.formatDistance(this,today.run),
             "running দৌড় run সময় দূরত্ব pace","running",""},
            {"settings","📏","Distance Unit",Prefs.mile(this)?"Mile":"Km",
             "distance unit একক km mile মাইল কিমি মিটার meter","settings",""},
            {"metric","🔥","Streak",db.streak(goal)+t(" দিন"," days"),
             "streak টানা দিন ধারাবাহিক","records",""},
        };
        for(String[] e:entries) out.add(new SearchItem(e[0],e[1],e[2],e[3],e[4]+" "+e[2],e[5],e[6]));
        // badges
        for(Badge b:badges())
            out.add(new SearchItem("badge",b.icon,bn()?b.titleBn:b.titleEn,
                    b.earned()?t("✅ অর্জন হয়েছে","✅ Earned"):fmtInt(Math.min(b.current,b.target))+" / "+fmtInt(b.target),
                    "badge ব্যাজ "+b.titleBn+" "+b.titleEn,"badge",b.id));
        // history days
        for(Db.Day d:db.allDaysDesc()){
            String kw="day দিন history steps "+d.date+" "+d.steps+" "+dateLabel(d.date);
            if(d.date.equals(Db.today())) kw+=" আজকের today আজ";
            out.add(new SearchItem("day","📅",dateLabel(d.date),
                    fmtInt(d.steps)+" Steps • "+Prefs.formatDistance(this,d.steps),
                    kw,"day",d.date));
        }
        // daily quotes
        for(int i=0;i<Quotes.QUOTES.length;i++){
            String[] q=Quotes.QUOTES[i];
            out.add(new SearchItem("quote","💬",bn()?q[0]:q[1],t("Daily Quote — চাপ দিলে দেখুন","Daily Quote — tap to view"),
                    "quote উক্তি অনুপ্রেরণা motivational "+q[0]+" "+q[1],"quote",String.valueOf(i)));
        }
        return out;
    }
    List<String> recentSearches(){
        List<String> out=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(sp().getString("recent_searches","[]"));
            for(int i=0;i<a.length();i++) out.add(a.getString(i));
        }catch(Exception ignored){}
        return out;
    }
    void saveRecentSearch(String q){
        if(q==null||q.trim().isEmpty()) return;
        List<String> list=recentSearches();
        list.remove(q.trim());
        list.add(0,q.trim());
        while(list.size()>8) list.remove(list.size()-1);
        JSONArray a=new JSONArray();
        for(String s:list) a.put(s);
        sp().edit().putString("recent_searches",a.toString()).apply();
    }
    View searchChips(String[] chips){
        LinearLayout wrap=col();
        LinearLayout line=row();
        int count=0;
        for(String chip:chips){
            TextView c=pill(chip);
            LinearLayout.LayoutParams p=lp(-2,-2); p.rightMargin=dp(7); p.bottomMargin=dp(7);
            c.setLayoutParams(p);
            c.setOnClickListener(v->{ searchQuery=chip; saveRecentSearch(chip); render(); });
            line.addView(c);
            if(++count%3==0){ wrap.addView(line); line=row(); }
        }
        if(line.getChildCount()>0) wrap.addView(line);
        return wrap;
    }
    void screenSearch(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("অ্যাপের সবকিছু খুঁজুন","Search everything in the app"),14,true,TEXT));
        gap(c,4);
        c.addView(tv(t("তারিখ, Steps, Settings, Badge, Quote — বাংলা বা English-এ লিখলেই হবে।",
                "Dates, steps, settings, badges, quotes — Bangla or English."),11.5f,false,MUTED));
        gap(c,8);
        EditText et=new EditText(this);
        et.setHint(t("যেমন: ওজন, update, 2026-12-30, 8000","e.g. weight, আপডেট, 2026-12-30, 8000"));
        et.setText(searchQuery);
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(15));
        et.setBackground(roundBg(BG,BORDER,12));
        pad(et,12,10,12,10);
        c.addView(et,lpW());
        gap(c,9);
        Button b=btn(t("🔍 খুঁজুন","🔍 Search"),true);
        b.setOnClickListener(v->{
            searchQuery=et.getText().toString().trim();
            saveRecentSearch(searchQuery);
            render();
        });
        c.addView(b,lpW());

        String[] popular={t("আজকের Steps","Today's Steps"),"History",t("আমার অর্জন","My Achievements"),"Language","Update","Backup"};
        String q=normSearch(searchQuery);
        if(q.isEmpty()){
            List<String> recent=recentSearches();
            if(!recent.isEmpty()){
                LinearLayout rc=card(root);
                LinearLayout head=row();
                head.addView(tv(t("🕐 সাম্প্রতিক খোঁজ","🕐 Recent searches"),13.5f,true,TEXT),
                        new LinearLayout.LayoutParams(0,-2,1f));
                TextView clear=tv(t("মুছে ফেলুন","Clear"),12,true,ACCENT2);
                clear.setOnClickListener(v->{
                    sp().edit().putString("recent_searches","[]").apply(); render();
                });
                head.addView(clear);
                rc.addView(head);
                gap(rc,8);
                rc.addView(searchChips(recent.toArray(new String[0])));
            }
            LinearLayout pc=card(root);
            pc.addView(tv(t("⭐ জনপ্রিয় খোঁজ","⭐ Popular searches"),13.5f,true,TEXT));
            gap(pc,8);
            pc.addView(searchChips(popular));
            return;
        }

        // match: every word must appear in title/sub/keywords (normalized)
        String[] words=q.split("\\s+");
        List<SearchItem> results=new ArrayList<>();
        for(SearchItem item:searchIndex()){
            String hay=normSearch(item.title+" "+item.sub+" "+item.keywords);
            boolean ok=true;
            for(String w:words) if(!hay.contains(w)){ ok=false; break; }
            if(ok) results.add(item);
        }
        if(results.isEmpty()){
            LinearLayout ec=card(root);
            ec.setGravity(Gravity.CENTER_HORIZONTAL);
            gap(ec,8);
            TextView big=tv("🔍",34,false,TEXT); big.setGravity(Gravity.CENTER);
            ec.addView(big);
            gap(ec,6);
            TextView msg=tv(t("কিছু পাওয়া যায়নি","Nothing found"),17,true,TEXT);
            msg.setGravity(Gravity.CENTER);
            ec.addView(msg);
            gap(ec,4);
            TextView sub=tv(t("\""+searchQuery+"\" দিয়ে অ্যাপে কিছু মেলেনি। বানান ঠিক করে আবার চেষ্টা করুন, অথবা নিচেরগুলো থেকে বেছে নিন।",
                    "Nothing in the app matches \""+searchQuery+"\". Check the spelling or pick one below."),12.5f,false,MUTED);
            sub.setGravity(Gravity.CENTER);
            ec.addView(sub);
            gap(ec,12);
            ec.addView(searchChips(popular));
            gap(ec,4);
            return;
        }
        root.addView(tv(t("ফলাফল: ","Results: ")+bnNum(String.valueOf(results.size())),13,true,MUTED));
        gap(root,8);
        String[][] groups={
            {"screen",t("📱 স্ক্রিন","📱 Screens")},
            {"settings",t("⚙️ Settings","⚙️ Settings")},
            {"metric",t("📊 হিসাব","📊 Metrics")},
            {"badge","🏆 Badges"},
            {"day",t("📅 দিনের হিসাব","📅 Days")},
            {"quote","💬 Daily Quotes"},
        };
        for(String[] g:groups){
            List<SearchItem> inGroup=new ArrayList<>();
            for(SearchItem item:results) if(item.group.equals(g[0])) inGroup.add(item);
            if(inGroup.isEmpty()) continue;
            root.addView(tv(g[1],13.5f,true,ACCENT2));
            gap(root,6);
            int shown=0;
            for(SearchItem item:inGroup){
                if(++shown>25) break;
                LinearLayout r=card(root);
                LinearLayout line=row();
                TextView ic=tv(item.icon,18,false,TEXT);
                ic.setGravity(Gravity.CENTER);
                ic.setLayoutParams(lp(dp(46),dp(46)));
                ic.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),BORDER,999));
                line.addView(ic);
                gapH(line,11);
                LinearLayout mid=col();
                mid.addView(tv(item.title,15,true,TEXT));
                if(item.sub!=null&&!item.sub.isEmpty()) mid.addView(tv(item.sub,11.5f,false,MUTED));
                line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
                line.addView(tv("›",19,false,MUTED));
                r.addView(line);
                final SearchItem fi=item;
                r.setOnClickListener(v->{
                    saveRecentSearch(searchQuery);
                    if(fi.dest.equals("quote")){
                        String[] qq=Quotes.QUOTES[Integer.parseInt(fi.param)];
                        String text=bn()?qq[0]:qq[1];
                        new AlertDialog.Builder(this).setTitle("💬 Daily Quote")
                            .setMessage(text)
                            .setPositiveButton(t("Copy করুন","Copy"),(d,w)->{
                                android.content.ClipboardManager cm=(android.content.ClipboardManager)
                                        getSystemService(CLIPBOARD_SERVICE);
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("Daily Quote",text));
                                Toast.makeText(this,t("✅ Quote Copy হয়েছে।","✅ Quote copied."),Toast.LENGTH_SHORT).show();
                            })
                            .setNegativeButton(t("বন্ধ করুন","Close"),null).show();
                    }else if(fi.dest.equals("settings-design")){
                        expandDesign=true; go("settings");
                    }else if(fi.dest.equals("home")||fi.dest.equals("history")||fi.dest.equals("records")
                            ||fi.dest.equals("profile")||fi.dest.equals("settings")){
                        goRoot(fi.dest);
                    }else{
                        go(fi.dest,fi.param);
                    }
                });
            }
        }
    }

    // ---------- NOTIFICATIONS ----------
    void screenNotifs(LinearLayout root){
        List<Db.Notif> list=Db.get(this).notifs();
        if(list.isEmpty()){
            LinearLayout c=card(root);
            c.addView(tv(t("🔔 এখনো কোনো নোটিফিকেশন নেই।","🔔 No notifications yet."),14,true,TEXT));
            gap(c,5);
            c.addView(tv(t("Goal পূরণ হলে, Badge পেলে বা নতুন Update এলে এখানে দেখাবে।",
                    "Goal, badge and update alerts will appear here."),12.5f,false,MUTED));
        }
        for(Db.Notif n:list){
            LinearLayout c=card(root);
            LinearLayout line=row();
            LinearLayout left=col();
            left.addView(tv(n.title,14,true,n.seen?MUTED:TEXT));
            left.addView(tv(n.body,12.5f,false,MUTED));
            left.addView(tv(new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(n.ts)),11,false,MUTED));
            line.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
            if(!n.seen) line.addView(tv("●",13,true,ACCENT2));
            c.addView(line);
            c.setOnClickListener(v->{
                if(n.title.contains("Update")) go("settings");
                else go("records");
            });
        }
        Db.get(this).markAllSeen();
    }

    // ---------- QUICK ACTIONS (centre button) ----------
    void screenQuick(LinearLayout root){
        Db.Day today=Db.get(this).day(Db.today());
        int goal=Prefs.goal(this);
        LinearLayout c=card(root);
        c.addView(tv(t("আজকের সারাংশ","Today's Summary"),17.5f,true,TEXT));
        gap(c,7);
        c.addView(tv(fmtInt(today.steps)+" / "+fmtInt(goal)+" Steps ("+(goal>0?Math.min(100,today.steps*100/goal):0)+"%)",17,true,ACCENT2));
        c.addView(tv(String.format(Locale.US,"📍 %s   🔥 %.0f kcal   ⏱️ %d min",
                Prefs.formatDistance(this,today.steps),Prefs.calories(this,today.steps),today.activeMin),12.5f,false,MUTED));
        gap(c,11);
        boolean paused=Prefs.paused(this);
        Button pauseBtn=btn(paused?t("▶️ Step গোনা আবার চালু করুন","▶️ Resume counting")
                :t("⏸️ Step গোনা সাময়িক বন্ধ করুন","⏸️ Pause counting"),!paused);
        pauseBtn.setOnClickListener(v->{
            sp().edit().putBoolean("paused",!paused).apply();
            Toast.makeText(this,!paused?t("Step গোনা বন্ধ করা হয়েছে","Counting paused")
                    :t("Step গোনা চালু হয়েছে","Counting resumed"),Toast.LENGTH_SHORT).show();
            render();
        });
        c.addView(pauseBtn,lpW());
        gap(c,9);
        LinearLayout runRow=row();
        Button startRun=btn(t("🏃 Running শুরু করুন","🏃 Start a Run"),true);
        startRun.setOnClickListener(v->go("running"));
        runRow.addView(startRun,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(runRow,8);
        Button startWalk=btn(t("🚶 Walking শুরু করুন","🚶 Start a Walk"),false);
        startWalk.setOnClickListener(v->go("walking"));
        runRow.addView(startWalk,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(runRow,lpW());
        gap(c,9);
        Button hourly=btn(t("📊 ঘণ্টা অনুযায়ী হিসাব দেখুন","📊 View hourly steps"),false);
        hourly.setOnClickListener(v->go("hourly",Db.today()));
        c.addView(hourly,lpW());

        LinearLayout w=card(root);
        w.addView(tv(t("🏠 Home Screen Widget","🏠 Home Screen Widget"),17,true,TEXT));
        gap(w,6);
        w.addView(tv(t("Home screen-এ খালি জায়গায় চেপে ধরে Widgets বেছে নিন, তারপর \"My Step Counter\" Widget যোগ করুন। অ্যাপ না খুলেই আজকের Steps দেখা যাবে।",
                "Long-press your home screen, choose Widgets, then add the \"My Step Counter\" widget to see today's steps without opening the app."),12.5f,false,MUTED));

        LinearLayout b=card(root);
        b.addView(tv(t("🔋 Background-এ গোনা নিশ্চিত করুন","🔋 Keep counting in background"),17,true,TEXT));
        gap(b,6);
        b.addView(tv(t("কিছু ফোন ব্যাটারি বাঁচাতে অ্যাপ বন্ধ করে দেয়, তাতে Step মিস হতে পারে। এই অ্যাপের জন্য Battery restriction বন্ধ রাখুন এবং Autostart চালু রাখুন।",
                "Some phones kill apps to save battery, which can miss steps. Allow this app to run in the background and enable Autostart for it."),12.5f,false,MUTED));
        gap(b,9);
        Button batt=btn(t("Battery Settings খুলুন","Open Battery Settings"),false);
        batt.setOnClickListener(v->{
            try{
                Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){
                try{ startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                catch(Exception ignored){}
            }
        });
        b.addView(batt,lpW());
    }

    // ---------- SENSOR / OFFLINE INFO ----------
    void screenSensor(LinearLayout root){
        boolean hw=sp().getBoolean("sensor_hardware",true);
        String name=sp().getString("sensor_name","—");
        LinearLayout c=card(root);
        c.addView(tv("Sensor",17.5f,true,TEXT));
        gap(c,7);
        c.addView(tv(hw?t("✅ Hardware Step Sensor ব্যবহার হচ্ছে","✅ Hardware step sensor in use")
                :t("⚠️ Accelerometer দিয়ে গোনা হচ্ছে (এই ফোনে Hardware Step Sensor নেই)",
                    "⚠️ Using accelerometer (no hardware step sensor on this phone)"),14,true,ACCENT2));
        gap(c,5);
        c.addView(tv("Sensor: "+name,12.5f,false,MUTED));
        gap(c,9);
        c.addView(tv(t("ফোনের নিজের sensor সবচেয়ে সঠিক হিসাব দেয় এবং ব্যাটারিও খুব কম খরচ করে। অ্যাপ বন্ধ থাকলেও, ফোন restart হলেও গোনা চলতে থাকে।",
                "The phone's own sensor is the most accurate and uses very little battery. Counting continues with the app closed and after restart."),12.5f,false,MUTED));
        gap(c,9);
        c.addView(tv(t("সত্যি কথা: কোনো অ্যাপই ১০০% নিখুঁত গ্যারান্টি দিতে পারে না। ফোন পকেটে রাখলে হিসাব সবচেয়ে ভালো হয়; হাতে ধরে হাঁটলে বা গাড়ির ঝাঁকুনিতে কিছুটা কম-বেশি হতে পারে। গাড়িতে থাকলে Pause করে রাখতে পারেন।",
                "Honestly, no app can guarantee 100% accuracy. Pocket carry works best; hand carry or vehicle vibration can cause small differences. You can Pause while travelling."),12.5f,false,MUTED));

        LinearLayout o=card(root);
        o.addView(tv("● Offline",17.5f,true,TEXT));
        gap(o,6);
        o.addView(tv(t("Step গোনা আর আপনার সব তথ্য সম্পূর্ণ offline — ফোনেই থাকে, কোথাও পাঠানো হয় না। Internet শুধু Settings থেকে Update চেক করার সময় ব্যবহার হয়, তাও আপনি চাইলে।",
                "Step counting and all your data are fully offline on this phone, never sent anywhere. Internet is used only when you check for updates in Settings."),12.5f,false,MUTED));
        gap(o,9);
        Button pauseBtn=btn(Prefs.paused(this)?t("▶️ Step গোনা চালু করুন","▶️ Resume counting")
                :t("⏸️ Step গোনা বন্ধ করুন","⏸️ Pause counting"),false);
        pauseBtn.setOnClickListener(v->{
            sp().edit().putBoolean("paused",!Prefs.paused(this)).apply(); render();
        });
        o.addView(pauseBtn,lpW());
    }

    // ---------- ABOUT / PRIVACY / DEVELOPER ----------
    void screenAbout(LinearLayout root){
        LinearLayout c=card(root);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo=new ImageView(this);
        logo.setImageResource(R.drawable.ic_logo);
        logo.setLayoutParams(lp(dp(84),dp(84)));
        logo.setBackground(roundBg(CARD,BORDER,22));
        pad(logo,8,8,8,8);
        c.addView(logo);
        gap(c,9);
        TextView nm=tv("My Step Counter",19,true,TEXT); nm.setGravity(Gravity.CENTER);
        c.addView(nm);
        TextView tag=tv(t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy"),12.5f,false,MUTED);
        tag.setGravity(Gravity.CENTER);
        c.addView(tag);
        gap(c,7);
        c.addView(pill("Version 1.0 (Build 1)"));
        LinearLayout d=card(root);
        d.addView(tv(t("এই অ্যাপ কী করে","What this app does"),17,true,TEXT));
        gap(d,6);
        d.addView(tv(t("প্রতিদিনের হাঁটা-দৌড়ের Step, Distance, Calories, Active Time আর Speed হিসাব করে। Daily Goal, Streak, Records, Badge, History গ্রাফ, Home Screen Widget — সবই আছে। সম্পূর্ণ offline, কোনো account লাগে না।",
                "Counts your daily walking and running steps, distance, calories, active time and speed. Daily goal, streak, records, badges, history graphs and a home-screen widget — fully offline, no account needed."),12.5f,false,MUTED));
        gap(d,9);
        Button dev=btn("👨‍💻 Developer Info",false);
        dev.setOnClickListener(v->go("developer"));
        d.addView(dev,lpW());
        gap(d,8);
        Button priv=btn("🔒 Privacy Policy",false);
        priv.setOnClickListener(v->go("privacy"));
        d.addView(priv,lpW());
    }
    void screenPrivacy(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv("Privacy Policy",16,true,TEXT));
        gap(c,8);
        String[][] secs={
            {t("আপনার তথ্য কোথায় থাকে","Where your data stays"),
             t("আপনার Steps, History, Profile (নাম, Height, Weight) — সব তথ্য শুধু আপনার ফোনেই থাকে। কোনো server-এ পাঠানো হয় না, কোনো account নেই, কোনো বিজ্ঞাপন বা tracking নেই। অ্যাপ মুছে ফেললে তথ্যও মুছে যাবে, তাই চাইলে Settings থেকে Backup নিয়ে রাখুন।",
               "Your steps, history and profile (name, height, weight) stay only on your phone. Nothing is sent to any server, there is no account, no ads and no tracking. Uninstalling deletes the data, so take a Backup from Settings if you want to keep it.")},
            {t("Internet কখন ব্যবহার হয়","When internet is used"),
             t("শুধু Settings-এ \"Check For Updates\" চাপলে, অথবা Auto-check চালু থাকলে অ্যাপ খোলার সময় GitHub থেকে নতুন version আছে কিনা দেখতে। Step গোনা আর আপনার তথ্যের জন্য কখনোই internet লাগে না।",
               "Only when you tap \"Check For Updates\" in Settings, or on app open if auto-check is on, to ask GitHub whether a newer version exists. Counting and your data never need internet.")},
            {t("Permissionগুলো কেন লাগে","Why each permission is needed"),
             t("• Physical Activity: Step গোনার জন্য।\n• Notifications: Goal পূরণের খবর আর Live Steps দেখানোর জন্য।\n• Foreground Service: অ্যাপ বন্ধ থাকলেও গোনা চালু রাখতে।\n• Boot Completed: ফোন restart-এর পর গোনা আবার শুরু করতে।\n• Vibration: Goal পূরণ হলে জানাতে।\n• Battery Optimization ছাড়: কিছু ফোন যাতে অ্যাপ বন্ধ করে Step মিস না করে।\n• Internet: শুধু Update চেকের জন্য।",
               "• Physical Activity: to count steps.\n• Notifications: goal alerts and live steps.\n• Foreground Service: keep counting with the app closed.\n• Boot Completed: restart counting after reboot.\n• Vibration: goal-reached alert.\n• Battery exemption: stop some phones killing counting.\n• Internet: update check only.")},
            {t("যোগাযোগ","Contact"),
             t("কোনো প্রশ্ন থাকলে Developer Info স্ক্রিন দেখুন।","See the Developer Info screen for contact details.")},
        };
        for(String[] s:secs){
            c.addView(tv(s[0],14,true,ACCENT2));
            gap(c,3);
            c.addView(tv(s[1],12.5f,false,MUTED));
            gap(c,12);
        }
    }
    void screenDeveloper(LinearLayout root){
        LinearLayout c=card(root);
        LinearLayout head=row();
        head.addView(avatarView(84));
        gapH(head,14);
        LinearLayout names=col();
        names.addView(tv(t("তৈরি করেছেন","Built by"),11,true,MUTED));
        TextView name=tv("Md. Mashrafe Fardoush",19,true,TEXT);
        name.setTypeface(Typeface.SERIF,Typeface.BOLD);
        names.addView(name);
        gap(names,5);
        names.addView(pill("👣 My Step Counter • v1.0"));
        head.addView(names,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(head);
        gap(c,11);
        c.addView(tv(t("প্রতিদিনের হাঁটার সঙ্গী হিসেবে বানানো — যাতে সুস্থ থাকা সহজ হয়, ইনশাআল্লাহ।",
                "Built as a daily walking companion, to make staying healthy easier, InshaAllah."),12.5f,false,MUTED));
        LinearLayout info=card(root);
        String[][] rows={{"📱 Platform","Android"},{"🔨 Build","1"},{"📦 Package","com.mashrafe.stepcounter"},
                {"🌐 Language",t("বাংলা + English","Bangla + English")}};
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(6); p.bottomMargin=dp(6);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],13.5f,true,TEXT));
            info.addView(line);
        }
        Button aboutBtn=btn(t("ℹ️ অ্যাপ সম্পর্কে জানুন","ℹ️ About this app"),false);
        aboutBtn.setOnClickListener(v->go("about"));
        root.addView(aboutBtn,lpW());
        gap(root,12);
        TextView foot=tv("© 2026 My Step Counter",12,false,MUTED);
        foot.setGravity(Gravity.CENTER);
        root.addView(foot);
        gap(root,4);
        TextView heart=tv(t("❤️ যত্ন করে বানানো","❤️ Made with care"),12,false,MUTED);
        heart.setGravity(Gravity.CENTER);
        root.addView(heart);
    }

    // ---------- picker dialog (screenshot style) ----------
    interface PickCb{ void picked(int idx); }
    void showPicker(String title,String[] labels,int selected,PickCb cb){
        LinearLayout list=col();
        list.setBackground(roundBg(CARD,BORDER,20));
        pad(list,16,14,16,10);
        list.addView(tv(title,18,true,TEXT));
        gap(list,10);
        AlertDialog dlg=new AlertDialog.Builder(this).setView(list).create();
        for(int i=0;i<labels.length;i++){
            LinearLayout line=row();
            LinearLayout.LayoutParams lp2=lpW(); lp2.bottomMargin=dp(6);
            line.setLayoutParams(lp2);
            line.setBackground(roundBg(BG,BORDER,14));
            pad(line,12,10,12,10);
            TextView dot=tv(i==selected?"✓":"○",14,true,i==selected?Color.WHITE:MUTED);
            dot.setGravity(Gravity.CENTER);
            dot.setLayoutParams(lp(dp(28),dp(28)));
            dot.setBackground(roundBg(i==selected?ACCENT:Color.TRANSPARENT,i==selected?ACCENT:BORDER,999));
            line.addView(dot);
            gapH(line,11);
            line.addView(tv(labels[i],16,i==selected,TEXT),new LinearLayout.LayoutParams(0,-2,1f));
            final int idx=i;
            line.setOnClickListener(v->{ dlg.dismiss(); cb.picked(idx); });
            list.addView(line);
        }
        Button cancel=btn("CANCEL",false);
        cancel.setOnClickListener(v->dlg.dismiss());
        list.addView(cancel,lpW());
        dlg.show();
        if(dlg.getWindow()!=null) dlg.getWindow().setBackgroundDrawable(roundBg(CARD,BORDER,20));
    }
    void switchAppIcon(String which){
        String[] aliases={".IconGreen",".IconDark",".IconLight"};
        String[] keys={"green","dark","light"};
        try{
            for(int i=0;i<aliases.length;i++){
                getPackageManager().setComponentEnabledSetting(
                    new android.content.ComponentName(getPackageName(),getPackageName()+aliases[i]),
                    keys[i].equals(which)?PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                        :PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
            }
            sp().edit().putString("appicon",which).apply();
            Toast.makeText(this,t("App Icon বদলে গেছে। Home screen-এ দেখুন।","App icon changed. Check your home screen."),Toast.LENGTH_LONG).show();
        }catch(Exception e){
            Toast.makeText(this,t("App Icon বদলানো যায়নি।","Could not change app icon."),Toast.LENGTH_SHORT).show();
        }
        render();
    }

    // ---------- SETTINGS ----------
    void screenSettings(LinearLayout root){
        // Counting status card
        LinearLayout st=card(root);
        boolean pausedNow=Prefs.paused(this);
        LinearLayout stLine=row();
        TextView stIcon=tv(pausedNow?"⏸️":"👣",20,false,TEXT);
        stIcon.setGravity(Gravity.CENTER);
        stIcon.setLayoutParams(lp(dp(46),dp(46)));
        stIcon.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),BORDER,999));
        stLine.addView(stIcon);
        gapH(stLine,11);
        LinearLayout stMid=col();
        stMid.addView(tv(pausedNow?t("Step গোনা বন্ধ আছে","Counting is paused")
                :t("Step গোনা চলছে","Counting is on"),15,true,pausedNow?TEXT:ACCENT2));
        stMid.addView(tv(t("আজ ","Today ")+fmtInt(Db.get(this).day(Db.today()).steps)+" Steps • "
                +(sp().getBoolean("sensor_hardware",true)?"Hardware Sensor":"Accelerometer")
                +" • Offline",11.5f,false,MUTED));
        stLine.addView(stMid,new LinearLayout.LayoutParams(0,-2,1f));
        stLine.addView(tv("›",20,false,MUTED));
        st.addView(stLine);
        st.setOnClickListener(v->go("quick"));
        // General: Language + Appearance (pill values, picker dialogs)
        LinearLayout g=card(root);
        g.addView(tv(t("সাধারণ","General"),17,true,TEXT));
        settingRow(g,"🌐","Language",t("অ্যাপের ভাষা বেছে নিন","Choose app language"),
            bn()?"বাংলা":"English",()->
            showPicker("Language",new String[]{"বাংলা","English"},bn()?0:1,idx->{
                sp().edit().putString("lang",idx==0?"bn":"en").apply(); render();
            }));
        String appearance=sp().getString("appearance","dark");
        final String[] appKeys={"dark","mid","light","system"};
        final String[] appLabels={"🌙 Dark","🌗 Mid Theme","☀️ Light","📱 System"};
        int appSel=0; for(int i=0;i<appKeys.length;i++) if(appKeys[i].equals(appearance)) appSel=i; final int appSelF=appSel;
        settingRow(g,"🎨","Appearance",t("থিম বেছে নিন","Choose theme"),
            appLabels[appSel].substring(2),()->
            showPicker("Appearance",appLabels,appSelF,idx->{
                sp().edit().putString("appearance",appKeys[idx])
                        .putBoolean("dark",!appKeys[idx].equals("light")).apply(); render();
            }));

        settingRow(g,"📏","Distance Unit",t("Distance কোন এককে দেখাবে","Unit for distance"),
            Prefs.mile(this)?"Mile":"Km",()->
            showPicker("Distance Unit",new String[]{"Km","Mile"},Prefs.mile(this)?1:0,idx->{
                sp().edit().putString("distunit",idx==1?"mile":"km").apply();
                StepWidget.updateAll(this); render();
            }));

        // Design expandable
        LinearLayout ds=card(root);
        settingRow(ds,"✨","Design",t("রং, Font, Icon নিজের মতো সাজান","Colours, font and icon, your way"),
            expandDesign?"▾":"▸",()->{ expandDesign=!expandDesign; render(); });
        if(expandDesign){
            String bgd=sp().getString("bgdesign","classic");
            final String[] bgKeys={"classic","gradient","plain"};
            final String[] bgLabels={"Classic","Gradient","Plain"};
            int bgSel=0; for(int i=0;i<bgKeys.length;i++) if(bgKeys[i].equals(bgd)) bgSel=i; final int bgSelF=bgSel;
            settingRow(ds,"🖼️","Background Design","",bgLabels[bgSel],()->
                showPicker("Background Design",bgLabels,bgSelF,idx->{
                    sp().edit().putString("bgdesign",bgKeys[idx]).apply(); render();
                }));
            String acc=sp().getString("accent","green");
            final String[] accKeys={"green","blue","purple","orange","pink"};
            final String[] accLabels={t("🟢 সবুজ","🟢 Green"),t("🔵 নীল","🔵 Blue"),t("🟣 বেগুনি","🟣 Purple"),
                    t("🟠 কমলা","🟠 Orange"),t("🩷 গোলাপি","🩷 Pink")};
            int accSel=0; for(int i=0;i<accKeys.length;i++) if(accKeys[i].equals(acc)) accSel=i; final int accSelF=accSel;
            settingRow(ds,"🎨","Accent Color","",accLabels[accSel],()->
                showPicker("Accent Color",accLabels,accSelF,idx->{
                    sp().edit().putString("accent",accKeys[idx]).apply(); render();
                }));
            String icon=sp().getString("appicon","green");
            final String[] iconKeys={"green","dark","light"};
            final String[] iconLabels={t("🛡️ সবুজ Shield","🛡️ Green Shield"),t("🌑 Dark","🌑 Dark"),t("☀️ Light","☀️ Light")};
            int iconSel=0; for(int i=0;i<iconKeys.length;i++) if(iconKeys[i].equals(icon)) iconSel=i; final int iconSelF=iconSel;
            settingRow(ds,"📱","App Icon",t("Home screen-এর icon বদলান","Change home-screen icon"),
                iconLabels[iconSel],()->
                showPicker("App Icon",iconLabels,iconSelF,idx->switchAppIcon(iconKeys[idx])));
            String tsName=sp().getString("textsize","normal");
            final String[] tsKeys={"small","normal","large","xlarge"};
            final String[] tsLabels={t("ছোট","Small"),t("সাধারণ","Normal"),t("বড়","Large"),t("আরও বড়","Extra Large")};
            int tsSel=1; for(int i=0;i<tsKeys.length;i++) if(tsKeys[i].equals(tsName)) tsSel=i; final int tsSelF=tsSel;
            settingRow(ds,"🔤","Text Size","",tsLabels[tsSel],()->
                showPicker("Text Size",tsLabels,tsSelF,idx->{
                    sp().edit().putString("textsize",tsKeys[idx]).apply(); render();
                }));
            String font=sp().getString("font","sans");
            final String[] fontKeys={"serif","sans","rounded"};
            final String[] fontLabels={"Serif","Sans","Rounded"};
            int fontSel=1; for(int i=0;i<fontKeys.length;i++) if(fontKeys[i].equals(font)) fontSel=i; final int fontSelF=fontSel;
            settingRow(ds,"✒️","Font","",fontLabels[fontSel],()->
                showPicker("Font",fontLabels,fontSelF,idx->{
                    sp().edit().putString("font",fontKeys[idx]).apply(); render();
                }));
        }

        // Counting
        LinearLayout cn=card(root);
        cn.addView(tv(t("Step গোনা","Counting"),17,true,TEXT));
        settingRow(cn,"🎯","Daily Goal","",fmtInt(Prefs.goal(this))+" Steps",()->
            inputDialog("Daily Goal (Steps)",String.valueOf(Prefs.goal(this)),true,v->{
                try{ int gv=Integer.parseInt(v); if(gv>=100&&gv<=100000){
                    sp().edit().putInt("goal",gv).apply(); StepWidget.updateAll(this); render(); } }catch(Exception ignored){}
            }));
        toggleRow(cn,"⏸️",t("Step গোনা বন্ধ রাখুন","Pause counting"),
            t("গাড়িতে থাকলে বন্ধ রাখলে ভুল Step হবে না।","Pause while travelling to avoid false steps."),
            Prefs.paused(this),()->{
                sp().edit().putBoolean("paused",!Prefs.paused(this)).apply(); render();
            });
        toggleRow(cn,"🔔","Live Notification",
            t("Notification bar-এ আজকের Steps দেখাবে।","Shows today's steps in the notification bar."),
            Prefs.liveNotif(this),()->{
                sp().edit().putBoolean("livenotif",!Prefs.liveNotif(this)).apply();
                try{ StepService.start(this); }catch(Exception ignored){}
                render();
            });
        settingRow(cn,"📡","Sensor",
            sp().getBoolean("sensor_hardware",true)?t("Hardware Step Sensor চলছে","Hardware step sensor active")
                    :t("Accelerometer দিয়ে গোনা হচ্ছে","Accelerometer fallback"),
            "",()->go("sensor"));

        // Data
        LinearLayout da=card(root);
        da.addView(tv(t("তথ্য (Backup)","Data (Backup)"),17,true,TEXT));
        settingRow(da,"💾",t("Backup বের করুন","Export Backup"),
            t("সব দিনের হিসাব ফাইলে সেভ করুন।","Save all your history to a file."),"",this::exportBackup);
        settingRow(da,"📂",t("Backup ফিরিয়ে আনুন","Import Backup"),
            t("আগের Backup ফাইল থেকে হিসাব ফেরত আনুন।","Restore history from a backup file."),"",this::importBackup);

        // App Update card (like My Strength Builder)
        LinearLayout u=card(root);
        LinearLayout uh=row();
        uh.addView(tv("🔄",17,false,TEXT));
        gapH(uh,9);
        LinearLayout um=col();
        um.addView(tv("App Update",17,true,TEXT));
        um.addView(tv(t("নতুন version এলে এখান থেকে জানা যাবে। Step গোনা সবসময় offline, internet শুধু এই চেকের জন্য।",
                "Internet is only for checking and downloading updates. Counting and data stay fully offline."),11.5f,false,MUTED));
        uh.addView(um,new LinearLayout.LayoutParams(0,-2,1f));
        u.addView(uh);
        gap(u,9);
        long lastCheck=sp().getLong("update_last_check",0);
        String latest=sp().getString("update_latest","");
        String status;
        if(!UpdateChecker.configured())
            status=t("Update-এর ঠিকানা এখনো বসানো হয়নি (GitHub repo যোগ হলে চালু হবে)।",
                    "Update source not set up yet (needs the GitHub repo).");
        else if(lastCheck==0)
            status=t("এখনো Update চেক করা হয়নি।","Not checked yet.");
        else
            status=t("শেষ চেক: ","Last checked: ")
                +new SimpleDateFormat("d MMM, h:mm a",Locale.ENGLISH).format(new Date(lastCheck))
                +(latest.isEmpty()?"":" • Latest: "+latest)
                +(UpdateChecker.isNewer(latest)?t(" • নতুন Update আছে!"," • Update available!")
                        :t(" • আপনি সর্বশেষ version-এ আছেন।"," • You are on the latest version."));
        u.addView(tv(t("বর্তমান Version: ","Current version: ")+UpdateChecker.CURRENT_VERSION,12.5f,true,TEXT));
        gap(u,3);
        u.addView(tv(status,12,false,MUTED));
        gap(u,10);
        Button check=btn(t("🔄 নতুন Version আছে কিনা দেখুন","🔄 Check for a new version"),true);
        check.setOnClickListener(v->doUpdateCheck());
        u.addView(check,lpW());
        gap(u,6);
        toggleRow(u,"⏰",t("খুললেই নিজে থেকে খুঁজবে","Look automatically on open"),
            t("চালু থাকলে অ্যাপ খোলার সময় নিজে থেকে নতুন version খুঁজবে।",
              "When on, the app looks for a new version when opened."),
            sp().getBoolean("auto_update",true),()->{
                sp().edit().putBoolean("auto_update",!sp().getBoolean("auto_update",true)).apply(); render();
            });
        settingRow(u,"✋",t("এই Version-এই থাকুন","Stay on this version"),
            sp().getBoolean("stay_current",false)
                ?t("বর্তমান version-এই থাকবেন, Update-এর খবর দেখাবে না।","Staying on current version; update alerts off.")
                :t("Update এলে কী করবেন, বেছে নিন।","Choose what happens when an update arrives."),
            sp().getBoolean("stay_current",false)?"ON":"OFF",this::stayDialog);

        // Privacy / About expandables + rows (like My Strength Builder)
        LinearLayout pa=card(root);
        settingRow(pa,"🔒","Privacy",t("তথ্য থাকে শুধু আপনার ফোনে","Data stays only on your phone"),
            expandPrivacy?"▾":"▸",()->{ expandPrivacy=!expandPrivacy; render(); });
        if(expandPrivacy){
            pa.addView(tv(t("আপনার Steps, History আর Profile শুধু এই ফোনেই থাকে। কোনো server-এ যায় না, account লাগে না, বিজ্ঞাপন বা tracking নেই। Internet শুধু Update চেকের জন্য।",
                    "Your steps, history and profile stay only on this phone. No server, no account, no ads, no tracking. Internet is only for update checks."),12.5f,false,MUTED));
            gap(pa,6);
        }
        settingRow(pa,"ℹ️","About",t("অ্যাপটা কী কাজে লাগে","What this app is for"),
            expandAbout?"▾":"▸",()->{ expandAbout=!expandAbout; render(); });
        if(expandAbout){
            pa.addView(tv(t("My Step Counter Version 1.0 — প্রতিদিনের Steps, Distance, Calories, Goal, Streak আর Records হিসাব করে, সম্পূর্ণ offline।",
                    "My Step Counter Version 1.0 — daily steps, distance, calories, goal, streak and records, fully offline."),12.5f,false,MUTED));
            gap(pa,6);
        }
        settingRow(pa,"📄",t("Privacy Policy (পুরোটা পড়ুন)","Privacy Policy (read in full)"),"","",()->go("privacy"));
        settingRow(pa,"👨‍💻","Developer Info",t("কার তৈরি এই অ্যাপ","Who built this app"),"",()->go("developer"));
    }
    void stayDialog(){
        boolean stay=sp().getBoolean("stay_current",false);
        new AlertDialog.Builder(this).setTitle("Stay")
            .setMessage(t("বর্তমান version-এই থাকতে চাইলে Update-এর খবর আর দেখাবে না। পরে যেকোনো সময় \"Check For Updates\" চেপে নিজে চেক করতে পারবেন।",
                    "Staying on the current version turns off update alerts. You can still check manually any time."))
            .setPositiveButton(stay?t("Update-এর খবর চালু করুন","Turn update alerts on")
                    :t("বর্তমান version-এই থাকুন","Stay on current version"),
                (d,w)->{ sp().edit().putBoolean("stay_current",!stay).apply(); render(); })
            .setNegativeButton(t("বাতিল","Cancel"),null).show();
    }
    void doUpdateCheck(){
        if(!UpdateChecker.configured()){
            infoDialog("App Update",t(
                "Update-এর ঠিকানা এখনো বসানো হয়নি। GitHub repo তৈরি করে অ্যাপে তার ঠিকানা বসালেই এখান থেকে নতুন version চেক করা যাবে। এখন আপনি Version 1.0 ব্যবহার করছেন।",
                "The update source is not set up yet. Once the GitHub repo is created and its address is added to the app, updates can be checked here. You are on Version 1.0."));
            return;
        }
        Toast.makeText(this,t("Update চেক করা হচ্ছে…","Checking for updates…"),Toast.LENGTH_SHORT).show();
        UpdateChecker.check(this,(ok,tag,url,err)->handler.post(()->{
            if(!ok){
                infoDialog("App Update",t("Update চেক করা যায়নি। Internet চালু আছে কিনা দেখে আবার চেষ্টা করুন।",
                        "Could not check for updates. Check your internet and try again."));
            }else if(UpdateChecker.isNewer(tag)){
                Db.get(this).addNotif(t("🔄 নতুন Update আছে","🔄 Update available"),
                        t("Version "+tag+" এসেছে।","Version "+tag+" is available."));
                new AlertDialog.Builder(this).setTitle(t("নতুন Update আছে!","Update available!"))
                    .setMessage(t("Version "+tag+" এসেছে। এখন ডাউনলোড করবেন?","Version "+tag+" is available. Download now?"))
                    .setPositiveButton(t("ডাউনলোড করুন","Download"),(d,w)->{
                        try{ startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))); }catch(Exception ignored){}
                    })
                    .setNegativeButton(t("পরে","Later"),null).show();
            }else{
                infoDialog("App Update",t("আপনি সর্বশেষ version-এই আছেন (Version 1.0)।",
                        "You are already on the latest version (1.0)."));
            }
            render();
        }));
    }

    // ---------- BACKUP ----------
    static final int REQ_EXPORT=41, REQ_IMPORT=42;
    void exportBackup(){
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE,"my-step-counter-backup.json");
        try{ startActivityForResult(i,REQ_EXPORT); }
        catch(Exception e){ Toast.makeText(this,t("ফাইল সেভ করা যাচ্ছে না।","Cannot save file."),Toast.LENGTH_SHORT).show(); }
    }
    void importBackup(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try{ startActivityForResult(i,REQ_IMPORT); }
        catch(Exception e){ Toast.makeText(this,t("ফাইল খোলা যাচ্ছে না।","Cannot open file."),Toast.LENGTH_SHORT).show(); }
    }
    String backupJson(){
        try{
            JSONObject root=new JSONObject();
            root.put("app","MyStepCounter"); root.put("version",1);
            JSONArray days=new JSONArray();
            for(Db.Day d:Db.get(this).allDaysDesc()){
                JSONObject o=new JSONObject();
                o.put("date",d.date); o.put("steps",d.steps); o.put("walk",d.walk);
                o.put("run",d.run); o.put("active",d.activeMin);
                JSONArray hours=new JSONArray();
                for(int h:Db.get(this).hourly(d.date)) hours.put(h);
                o.put("hours",hours);
                days.put(o);
            }
            root.put("days",days);
            return root.toString(2);
        }catch(Exception e){ return "{}"; }
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null||data.getData()==null) return;
        Uri uri=data.getData();
        if(req==REQ_EXPORT){
            try(OutputStream os=getContentResolver().openOutputStream(uri)){
                os.write(backupJson().getBytes("UTF-8"));
                Toast.makeText(this,t("✅ Backup সেভ হয়েছে।","✅ Backup saved."),Toast.LENGTH_SHORT).show();
            }catch(Exception e){
                Toast.makeText(this,t("Backup সেভ হয়নি।","Backup failed."),Toast.LENGTH_SHORT).show();
            }
        }else if(req==REQ_IMPORT){
            try(InputStream is=getContentResolver().openInputStream(uri);
                BufferedReader br=new BufferedReader(new InputStreamReader(is,"UTF-8"))){
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
                JSONObject root=new JSONObject(sb.toString());
                JSONArray days=root.getJSONArray("days");
                int count=0;
                for(int i=0;i<days.length();i++){
                    JSONObject o=days.getJSONObject(i);
                    Db.Day d=new Db.Day(o.getString("date"),o.optInt("steps"),o.optInt("walk"),
                            o.optInt("run"),o.optInt("active"));
                    int[] hours=null;
                    if(o.has("hours")){
                        JSONArray ha=o.getJSONArray("hours");
                        hours=new int[24];
                        for(int h=0;h<Math.min(24,ha.length());h++) hours[h]=ha.optInt(h);
                    }
                    Db.get(this).putDay(d,hours); count++;
                }
                StepWidget.updateAll(this);
                Toast.makeText(this,t("✅ "+count+" দিনের হিসাব ফিরিয়ে আনা হয়েছে।",
                        "✅ Restored "+count+" days."),Toast.LENGTH_LONG).show();
                render();
            }catch(Exception e){
                Toast.makeText(this,t("এই ফাইল থেকে Backup আনা যায়নি।","Could not import this file."),Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- MENU DRAWER ----------
    View drawerPanel(){
        int width=(int)(getResources().getDisplayMetrics().widthPixels*0.84f);
        LinearLayout outer=col();
        FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(width,-1,Gravity.START);
        outer.setLayoutParams(fp);
        outer.setBackgroundColor(BG);

        // pinned drawer header
        LinearLayout header=col();
        pad(header,16,16,16,10);
        LinearLayout head=row();
        head.addView(iconBtn("←",0,()->{ drawerOpen=false; render(); }));
        gapH(head,10);
        LinearLayout titles=col();
        titles.addView(tv(t("সব মেনু","All Menu"),21,true,TEXT));
        titles.addView(tv(t("যেখানে যেতে চান বেছে নিন","Pick where you want to go"),12,false,MUTED));
        titles.addView(tv("👣 "+fmtInt(Db.get(this).day(Db.today()).steps)+" Steps • 🔥 "
                +Db.get(this).streak(Prefs.goal(this))+t(" দিনের Streak","-day Streak"),12,true,ACCENT2));
        head.addView(titles,new LinearLayout.LayoutParams(0,-2,1f));
        View drawerAvatar=avatarView(50);
        drawerAvatar.setOnClickListener(v->{ drawerOpen=false; go("profile"); });
        head.addView(drawerAvatar);
        header.addView(head);
        gap(header,14);
        LinearLayout searchRow=row();
        EditText et=new EditText(this);
        et.setHint(t("কী খুঁজছেন? যেমন: Backup","What are you looking for? e.g. Backup"));
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(15));
        et.setBackground(roundBg(CARD,BORDER,999));
        pad(et,14,9,14,9);
        et.setSingleLine(true);
        searchRow.addView(et,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(searchRow,8);
        Button goBtn=btn("🔍",true);
        goBtn.setOnClickListener(v->{
            searchQuery=et.getText().toString().trim();
            saveRecentSearch(searchQuery);
            drawerOpen=false;
            go("search");
        });
        searchRow.addView(goBtn);
        header.addView(searchRow);
        outer.addView(header);
        View divider=new View(this);
        divider.setLayoutParams(lp(-1,dp(1)));
        divider.setBackgroundColor(BORDER);
        outer.addView(divider);

        // scrolling menu rows
        ScrollView sv=new ScrollView(this);
        LinearLayout panel=col();
        pad(panel,16,12,16,20);
        sv.addView(panel);
        outer.addView(sv,new LinearLayout.LayoutParams(-1,0,1f));

        String[][] items={
            {"🏠","Home",t("আজ কত হাঁটলেন","How much you walked today"),"home","#22C55E"},
            {"📅","History",t("আগের দিনগুলো দেখুন","Look back at past days"),"history","#0EA5E9"},
            {"⭐","Highlights",t("সেরা দিন ও মোট হিসাব","Best day & totals"),"highlights","#F59E0B"},
            {"👑",t("আমার অর্জন","My Achievements"),t("Badge আর অর্জন","Badges & achievements"),"records","#EAB308"},
            {"👣","My Step Day Count",t("কত দিন ধরে হাঁটছেন","How many active days"),"daycount","#14B8A6"},
            {"⏰","Reminders",t("সময়মতো মনে করিয়ে দেবে","Timely nudges to walk"),"reminders","#F97316"},
            {"👤","Profile",t("নাম, Height, Weight","Name, height, weight"),"profile","#8B5CF6"},
            {"🔐","Permissions",t("কী কী অনুমতি চালু আছে","Which permissions are on"),"permissions","#EC4899"},
            {"❓","Help",t("প্রশ্নের উত্তর এখানে","Answers to common questions"),"help","#06B6D4"},
            {"⚙️","Settings",t("ভাষা, থিম, Design","Language, theme, design"),"settings","#64748B"},
        };
        for(String[] it:items){
            LinearLayout line=row();
            LinearLayout.LayoutParams lp2=lpW(); lp2.bottomMargin=dp(8);
            line.setLayoutParams(lp2);
            line.setBackground(roundBg(CARD,BORDER,16));
            pad(line,12,10,12,10);
            TextView ic=tv(it[0],20,false,TEXT);
            ic.setGravity(Gravity.CENTER);
            ic.setLayoutParams(lp(dp(46),dp(46)));
            ic.setBackground(roundBg(Color.parseColor(it[4]),0,999));
            line.addView(ic);
            gapH(line,12);
            LinearLayout mid=col();
            mid.addView(tv(it[1],16,true,TEXT));
            mid.addView(tv(it[2],12.5f,false,MUTED));
            line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
            final String dest=it[3];
            line.setOnClickListener(v->{
                drawerOpen=false;
                if(dest.equals("home")||dest.equals("history")||dest.equals("records")
                        ||dest.equals("profile")||dest.equals("settings")) goRoot(dest);
                else go(dest);
            });
            panel.addView(line);
        }
        gap(panel,8);
        TextView foot=tv("My Step Counter v1.0 • "+t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy"),11,false,MUTED);
        foot.setGravity(Gravity.CENTER);
        panel.addView(foot);
        return outer;
    }

    // ---------- MY STEP DAY COUNT ----------
    void screenDayCount(LinearLayout root){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        List<Db.Day> all=db.allDaysDesc();
        int activeDays=0, goalDays=0;
        String firstDay=null;
        for(Db.Day d:all){
            if(d.steps>0){ activeDays++; firstDay=d.date; }
            if(d.steps>=goal) goalDays++;
        }
        LinearLayout c=card(root);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        gap(c,6);
        TextView big=tv(bnNum(String.valueOf(activeDays)),44,true,ACCENT2);
        big.setGravity(Gravity.CENTER);
        c.addView(big);
        TextView lab=tv(t("মোট সক্রিয় দিন","Total active days"),14,true,TEXT);
        lab.setGravity(Gravity.CENTER);
        c.addView(lab);
        gap(c,6);
        String[][] rows={
            {"🔥 "+t("বর্তমান Streak","Current Streak"),bnNum(String.valueOf(db.streak(goal)))+t(" দিন"," days")},
            {"📅 "+t("সেরা Streak","Best Streak"),bnNum(String.valueOf(db.bestStreak(goal)))+t(" দিন"," days")},
            {"🎯 "+t("Goal পূরণের দিন","Goal days"),bnNum(String.valueOf(goalDays))+t(" দিন"," days")},
            {"👣 "+t("সব মিলিয়ে মোট Steps","All-time steps"),fmtInt(db.totalSteps())},
            {"📊 "+t("প্রতিদিনের গড়","Daily average"),
                activeDays>0?fmtInt(db.totalSteps()/activeDays)+" Steps":"—"},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(9);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],14,true,TEXT));
            c.addView(line);
        }
        if(firstDay!=null){
            gap(c,10);
            c.addView(tv(t("যাত্রা শুরু: ","Journey started: ")+dateLabel(firstDay),12.5f,false,MUTED));
        }
        Button rec=btn(t("👑 আমার অর্জন দেখুন","👑 View My Achievements"),false);
        rec.setOnClickListener(v->go("records"));
        root.addView(rec,lpW());
    }

    // ---------- REMINDERS ----------
    String timeLabel(int h,int m){
        int hh=h%12; if(hh==0) hh=12;
        String s=String.format(Locale.US,"%d:%02d %s",hh,m,h<12?"AM":"PM");
        return bn()?bnNum(s):s;
    }
    void pickTime(String title,int curH,int curM,java.util.function.BiConsumer<Integer,Integer> cb){
        new android.app.TimePickerDialog(this,(view,h,m)->cb.accept(h,m),curH,curM,false).show();
    }
    void screenReminders(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv("Reminders",17.5f,true,TEXT));
        gap(c,4);
        c.addView(tv(t("Reminder ফোনেই আসবে, internet লাগবে না।","Reminders arrive on your phone, no internet needed."),12,false,MUTED));
        boolean walkOn=sp().getBoolean("rem_walk_on",false);
        int wh=sp().getInt("rem_walk_h",7), wm=sp().getInt("rem_walk_m",0);
        toggleRow(c,"👣",t("হাঁটার Reminder","Walk Reminder"),
            t("প্রতিদিন নির্দিষ্ট সময়ে হাঁটতে মনে করিয়ে দেবে।","A daily nudge to go for a walk."),
            walkOn,()->{
                sp().edit().putBoolean("rem_walk_on",!walkOn).apply();
                Reminders.scheduleAll(this); render();
            });
        settingRow(c,"🕐",t("হাঁটার সময়","Walk time"),"",timeLabel(wh,wm),()->
            pickTime("Walk",wh,wm,(h,m)->{
                sp().edit().putInt("rem_walk_h",h).putInt("rem_walk_m",m)
                        .putBoolean("rem_walk_on",true).apply();
                Reminders.scheduleAll(this); render();
            }));
        boolean goalOn=sp().getBoolean("rem_goal_on",true);
        int gh=sp().getInt("rem_goal_h",20), gm=sp().getInt("rem_goal_m",0);
        toggleRow(c,"🎯",t("Goal Reminder","Goal Reminder"),
            t("Goal বাকি থাকলে সন্ধ্যায় মনে করিয়ে দেবে। পূরণ হয়ে গেলে আসবে না।",
              "An evening nudge if your goal is not met yet. Silent if already done."),
            goalOn,()->{
                sp().edit().putBoolean("rem_goal_on",!goalOn).apply();
                Reminders.scheduleAll(this); render();
            });
        settingRow(c,"🕐",t("Goal Reminder-এর সময়","Goal reminder time"),"",timeLabel(gh,gm),()->
            pickTime("Goal",gh,gm,(h,m)->{
                sp().edit().putInt("rem_goal_h",h).putInt("rem_goal_m",m)
                        .putBoolean("rem_goal_on",true).apply();
                Reminders.scheduleAll(this); render();
            }));
        LinearLayout note=card(root);
        note.addView(tv(t("ℹ️ কিছু ফোনে Reminder ঠিক সময়ে আসতে Battery restriction বন্ধ রাখা লাগতে পারে।",
                "ℹ️ On some phones, reminders need battery restriction off to arrive on time."),12,false,MUTED));
        gap(note,8);
        Button batt=btn(t("Battery Settings খুলুন","Open Battery Settings"),false);
        batt.setOnClickListener(v->{
            try{
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:"+getPackageName())));
            }catch(Exception e){
                try{ startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                catch(Exception ignored){}
            }
        });
        note.addView(batt,lpW());
    }

    // ---------- PERMISSIONS ----------
    void screenPermissions(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv("Permissions",17.5f,true,TEXT));
        gap(c,6);
        boolean actOk=Build.VERSION.SDK_INT<29
                ||checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)==PackageManager.PERMISSION_GRANTED;
        boolean notifOk=Build.VERSION.SDK_INT<33
                ||checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED;
        android.os.PowerManager pm=(android.os.PowerManager)getSystemService(POWER_SERVICE);
        boolean battOk=pm!=null&&pm.isIgnoringBatteryOptimizations(getPackageName());
        permRow(c,"👣","Physical Activity",
            t("Step গোনার জন্য জরুরি।","Essential for counting steps."),actOk,()->
            requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION},7));
        permRow(c,"🔔","Notifications",
            t("Goal, Reminder আর Live Steps-এর জন্য।","For goal, reminders and live steps."),notifOk,()->
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7));
        permRow(c,"🔋",t("Battery Restriction বন্ধ","Battery Restriction Off"),
            t("ফোন যাতে background-এ গোনা বন্ধ না করে।","Stops the phone killing background counting."),battOk,()->{
                try{
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:"+getPackageName())));
                }catch(Exception ignored){}
            });
        permRow(c,"🌐","Internet",
            t("শুধু Update চেকের জন্য। Step গোনায় লাগে না।","Update check only. Not needed for counting."),true,null);
        gap(c,8);
        Button appSettings=btn(t("⚙️ System App Settings খুলুন","⚙️ Open System App Settings"),false);
        appSettings.setOnClickListener(v->{
            try{
                Intent i=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception ignored){}
        });
        c.addView(appSettings,lpW());
    }
    void permRow(LinearLayout parent,String icon,String title,String sub,boolean ok,Runnable fix){
        LinearLayout line=row();
        LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(6); p.bottomMargin=dp(6);
        line.setLayoutParams(p);
        TextView tIcon=tv(icon,20,false,TEXT);
        tIcon.setGravity(Gravity.CENTER);
        tIcon.setLayoutParams(lp(dp(44),dp(44)));
        tIcon.setBackground(roundBg(Color.parseColor(Prefs.dark(this)?"#0A3D24":"#DCFCE7"),0,13));
        line.addView(tIcon);
        gapH(line,10);
        LinearLayout mid=col();
        mid.addView(tv(title,15.5f,true,TEXT));
        mid.addView(tv(sub,11.5f,false,MUTED));
        mid.addView(tv(ok?t("✅ চালু আছে","✅ Granted"):t("❌ বন্ধ আছে","❌ Not granted"),
                11.5f,true,ok?ACCENT2:Color.parseColor("#F87171")));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        if(!ok&&fix!=null){
            Button b=btn(t("চালু করুন","Allow"),true);
            b.setOnClickListener(v->fix.run());
            line.addView(b);
        }
        parent.addView(line);
    }

    // ---------- HELP ----------
    void screenHelp(LinearLayout root){
        String[][] faqs={
            {t("Step কীভাবে গোনা হয়?","How are steps counted?"),
             t("ফোনের নিজের Hardware Step Sensor দিয়ে — এটাই সবচেয়ে সঠিক ও ব্যাটারি-সাশ্রয়ী উপায়। অ্যাপ বন্ধ থাকলেও, ফোন restart হলেও গোনা চলতে থাকে। ফোনে এই sensor না থাকলে Accelerometer দিয়ে গোনা হয়। কোনটা চলছে Settings > Sensor-এ দেখা যাবে।",
               "With the phone's own hardware step sensor — the most accurate, battery-friendly way. Counting continues with the app closed and after restart. Without that sensor, the accelerometer is used. See Settings > Sensor.")},
            {t("Step কম-বেশি হলে কী করব?","What if steps look wrong?"),
             t("কোনো অ্যাপই ১০০% নিখুঁত নয়। ফোন পকেটে রাখলে হিসাব সবচেয়ে ভালো হয়। গাড়ি/রিকশায় থাকলে Pause করে রাখুন। Height ঠিক থাকলে Distance আরও সঠিক হবে।",
               "No app is 100% exact. Pocket carry works best. Pause while travelling. Correct height improves distance.")},
            {t("অ্যাপ বন্ধ থাকলে কি গোনা বন্ধ হয়ে যাবে?","Does counting stop when the app is closed?"),
             t("না, background-এ গোনা চলতে থাকে। তবে কিছু ফোন battery বাঁচাতে অ্যাপ বন্ধ করে দেয়। সেক্ষেত্রে এই অ্যাপের Battery restriction বন্ধ রাখুন ও Autostart চালু রাখুন (Menu > Reminders বা Permissions থেকে Settings খুলতে পারবেন)।",
               "No, counting runs in the background. Some phones kill apps to save battery — allow background running and Autostart for this app (see Menu > Permissions).")},
            {t("আমার তথ্য কোথায় থাকে?","Where is my data?"),
             t("সব তথ্য শুধু আপনার ফোনেই থাকে। কোনো account, বিজ্ঞাপন বা tracking নেই। Internet শুধু Update চেকের জন্য। ফোন বদলানোর আগে Settings থেকে Backup নিয়ে রাখুন।",
               "All data stays only on your phone. No account, ads or tracking. Internet is only for update checks. Take a Backup before changing phones.")},
            {t("Widget কীভাবে যোগ করব?","How do I add the widget?"),
             t("Home screen-এ খালি জায়গায় চেপে ধরে Widgets বেছে নিন, তারপর \"My Step Counter\" Widget যোগ করুন।",
               "Long-press the home screen, choose Widgets, then add the \"My Step Counter\" widget.")},
            {t("Running-এর Distance কীভাবে হিসাব হয়?","How is running distance calculated?"),
             t("GPS ছাড়া, Steps × আপনার Height থেকে ধরা এক Step-এর দৈর্ঘ্য দিয়ে আনুমানিক হিসাব করা হয় — তাই সম্পূর্ণ offline থাকে, কিন্তু GPS-এর মতো হুবহু নাও হতে পারে। Height ঠিক থাকলে হিসাব ভালো হবে। Distance Km বা Mile-এ দেখতে Settings > Distance Unit বদলান।",
               "Without GPS: steps × stride length estimated from your height. Fully offline, so not GPS-exact. Correct height improves it. Change Km/Mile in Settings > Distance Unit.")},
            {t("Goal, Reminder, ভাষা কীভাবে বদলাব?","How do I change goal, reminders, language?"),
             t("Daily Goal: Profile বা Settings থেকে। Reminder: Menu > Reminders। ভাষা ও Theme: Settings > Language / Appearance।",
               "Daily Goal: Profile or Settings. Reminders: Menu > Reminders. Language and theme: Settings.")},
        };
        for(String[] f:faqs){
            LinearLayout c=card(root);
            c.addView(tv("❓ "+f[0],14,true,TEXT));
            gap(c,5);
            c.addView(tv(f[1],12.5f,false,MUTED));
        }
        Button dev=btn("👨‍💻 Developer Info",false);
        dev.setOnClickListener(v->go("developer"));
        root.addView(dev,lpW());
    }


    // ---------- RUNNING / WALKING SESSION ----------
    String fmtDuration(long sec){
        long h=sec/3600, m=(sec%3600)/60, ss=sec%60;
        String out=h>0?String.format(Locale.US,"%d:%02d:%02d",h,m,ss)
                :String.format(Locale.US,"%d:%02d",m,ss);
        return bn()?bnNum(out):out;
    }
    String fmtPace(double distanceM,long durationSec){
        if(distanceM<10||durationSec<=0) return "—";
        double unitM=Prefs.mile(this)?1609.344:1000.0;
        double paceSec=durationSec/(distanceM/unitM);
        long m=(long)(paceSec/60), ss=Math.round(paceSec%60);
        if(ss==60){ m++; ss=0; }
        String out=String.format(Locale.US,"%d:%02d /%s",m,ss,Prefs.mile(this)?"mile":"km");
        return bn()?bnNum(out):out;
    }
    void screenSession(LinearLayout root,String kind){
        boolean isRun=kind.equals("run");
        Db db=Db.get(this);
        Db.Day today=db.day(Db.today());
        int todaySteps=isRun?today.run:today.walk;
        double todayDistM=Prefs.distanceM(this,todaySteps);
        // today's time estimate: steps / typical cadence (run 160/min, walk 100/min)
        long todaySec=Math.round(todaySteps/(isRun?160.0:100.0)*60);

        LinearLayout c=card(root);
        c.addView(tv(isRun?"🏃 Running":"🚶 Walking",17.5f,true,TEXT));
        gap(c,8);
        String[][] todayRows={
            {t("আজকের সময় (আনুমানিক)","Time today (approx.)"),fmtDuration(todaySec)},
            {t("আজকের দূরত্ব","Distance today"),Prefs.formatDistanceM(this,todayDistM)},
            {"Steps",fmtInt(todaySteps)},
            {"Pace",fmtPace(todayDistM,todaySec)},
        };
        for(String[] r:todayRows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],15,true,TEXT));
            c.addView(line);
        }
        gap(c,6);
        c.addView(tv(t("Distance Steps × Height থেকে ধরা দৈর্ঘ্য দিয়ে হিসাব করা, GPS ছাড়া — সম্পূর্ণ offline।",
                "Distance is steps × stride from your height, no GPS — fully offline."),11.5f,false,MUTED));

        // live session
        long startTs=sp().getLong(kind+"_start_ts",0);
        boolean active=startTs>0;
        LinearLayout sc=card(root);
        sc.addView(tv(active?t("⏱️ চলছে…","⏱️ In progress…")
                :t(isRun?"নতুন Run শুরু করুন":"নতুন Walk শুরু করুন",
                    isRun?"Start a new run":"Start a new walk"),16,true,TEXT));
        if(active){
            long elapsedSec=Math.max(0,(System.currentTimeMillis()-startTs)/1000);
            int startSteps=sp().getInt(kind+"_start_steps",0);
            int sessionSteps=Math.max(0,today.steps-startSteps);
            double sessionDistM=Prefs.distanceM(this,sessionSteps);
            double speedMs=elapsedSec>0?sessionDistM/elapsedSec:0;
            double speed=Prefs.mile(this)?speedMs*2.23694:speedMs*3.6;
            gap(sc,8);
            TextView timer=tv(fmtDuration(elapsedSec),36,true,ACCENT2);
            timer.setGravity(Gravity.CENTER);
            sc.addView(timer);
            gap(sc,8);
            String[][] liveRows={
                {t("দূরত্ব","Distance"),Prefs.formatDistanceM(this,sessionDistM)},
                {"Steps",fmtInt(sessionSteps)},
                {"Speed",String.format(Locale.US,"%.1f %s",speed,Prefs.mile(this)?"mile/h":"km/h")},
                {"Pace",fmtPace(sessionDistM,elapsedSec)},
            };
            for(String[] r:liveRows){
                LinearLayout line=row();
                LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
                line.setLayoutParams(p);
                line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
                line.addView(tv(r[1],15,true,TEXT));
                sc.addView(line);
            }
            gap(sc,12);
            Button stop=btn(t("⏹️ শেষ করুন ও সেভ করুন","⏹️ Stop & Save"),true);
            stop.setOnClickListener(v->{
                long dur=Math.max(0,(System.currentTimeMillis()-startTs)/1000);
                int st=Math.max(0,Db.get(this).day(Db.today()).steps-startSteps);
                Db.get(this).addSession(kind,startTs,(int)dur,st,Prefs.distanceM(this,st));
                sp().edit().remove(kind+"_start_ts").remove(kind+"_start_steps").apply();
                Toast.makeText(this,t("✅ সেভ হয়েছে: ","✅ Saved: ")+fmtDuration(dur)+" • "
                        +Prefs.formatDistance(this,st),Toast.LENGTH_LONG).show();
                render();
            });
            sc.addView(stop,lpW());
            gap(sc,8);
            Button cancel=btn(t("বাতিল করুন (সেভ হবে না)","Cancel (don't save)"),false);
            cancel.setOnClickListener(v->{
                sp().edit().remove(kind+"_start_ts").remove(kind+"_start_steps").apply();
                render();
            });
            sc.addView(cancel,lpW());
        }else{
            gap(sc,6);
            sc.addView(tv(t("Start চাপলে Timer, Distance, Speed আর Pace সরাসরি দেখাবে। শেষ হলে Stop চাপলেই সেভ হয়ে যাবে।",
                    "Tap Start for a live timer, distance, speed and pace. Tap Stop to save."),12.5f,false,MUTED));
            gap(sc,11);
            Button start=btn(isRun?t("▶️ Run শুরু করুন","▶️ Start Run"):t("▶️ Walk শুরু করুন","▶️ Start Walk"),true);
            start.setOnClickListener(v->{
                sp().edit().putLong(kind+"_start_ts",System.currentTimeMillis())
                        .putInt(kind+"_start_steps",Db.get(this).day(Db.today()).steps).apply();
                render();
            });
            sc.addView(start,lpW());
        }

        // saved history
        List<Db.Session> sessions=db.sessions(kind);
        root.addView(tv(t(isRun?"আগের Runগুলো":"আগের Walkগুলো",
                isRun?"Past runs":"Past walks"),16,true,TEXT));
        gap(root,8);
        if(sessions.isEmpty()){
            LinearLayout ec=card(root);
            ec.addView(tv(t("এখনো কোনো সেভ করা "+(isRun?"Run":"Walk")+" নেই। উপরে Start চেপে প্রথমটা শুরু করুন।",
                    "No saved "+(isRun?"runs":"walks")+" yet. Tap Start above for your first one."),13,false,MUTED));
        }
        for(Db.Session ss:sessions){
            LinearLayout r=card(root);
            LinearLayout line=row();
            LinearLayout mid=col();
            mid.addView(tv(new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH)
                    .format(new Date(ss.ts)),13.5f,true,TEXT));
            mid.addView(tv("⏱️ "+fmtDuration(ss.durationSec)+" • 👣 "+fmtInt(ss.steps)+" Steps • Pace "
                    +fmtPace(ss.distanceM,ss.durationSec),12,false,MUTED));
            line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(Prefs.formatDistanceM(this,ss.distanceM),15,true,ACCENT2));
            r.addView(line);
        }
    }

}
