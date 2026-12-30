package com.mashrafe.stepcounter;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Water intake, sleep log and Bangladeshi food calories
 * (user-selected 2026-12-30). All offline, stored in Db, included in
 * backup. Screens reuse MainActivity's theme helpers so every Appearance
 * looks right; nothing here is pre-filled personal data — the water goal
 * is only a suggestion until the user saves their own.
 */
public class HealthFeatures {

    // ---------- shared bits ----------
    static String num(MainActivity a,long n){ return a.bnNum(a.fmtInt(n)); }
    static String num(MainActivity a,String s){ return a.bnNum(s); }

    static void sectionTitle(MainActivity a,LinearLayout c,String s){
        c.addView(a.tv(s,16.5f,true,a.TEXT));
        a.gap(c,6);
    }
    static LinearLayout btnRow(MainActivity a,LinearLayout parent){
        LinearLayout r=a.row();
        LinearLayout.LayoutParams p=a.lpW(); p.topMargin=a.dp(4);
        parent.addView(r,p);
        return r;
    }
    static Button addBtn(MainActivity a,LinearLayout row,String label,boolean primary,
                         boolean first,Runnable onClick){
        Button b=a.btn(label,primary);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1f);
        if(!first) p.leftMargin=a.dp(8);
        b.setLayoutParams(p);
        b.setOnClickListener(v->onClick.run());
        row.addView(b);
        return b;
    }
    /** Simple 7-day bar row using the app's BarChart. */
    static void weekChart(MainActivity a,LinearLayout c,int[] vals){
        String[] labels=new String[7];
        String[] wdBn={"রবি","সোম","মঙ্গল","বুধ","বৃহঃ","শুক্র","শনি"};
        String[] wdEn={"Sun","Mon","Tue","Wed","Thu","Fri","Sat"};
        for(int i=0;i<7;i++){
            Calendar cal=Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR,i-6);
            labels[i]=a.bn()?wdBn[cal.get(Calendar.DAY_OF_WEEK)-1]
                            :wdEn[cal.get(Calendar.DAY_OF_WEEK)-1];
        }
        MainActivity.BarChart chart=a.new BarChart(vals,labels);
        chart.highlight=6;
        c.addView(chart);
    }
    static void confirm(MainActivity a,String title,String msg,Runnable yes){
        new AlertDialog.Builder(a,a.dialogStyle())
            .setTitle(title).setMessage(msg)
            .setPositiveButton(a.t("হ্যাঁ","Yes"),(d,w)->yes.run())
            .setNegativeButton(a.t("না","Cancel"),null).show();
    }

    // ================= WATER =================
    public static final int WATER_SUGGESTED_ML=2000;
    public static final int GLASS_ML=250;
    public static int waterGoalMl(android.content.Context c){
        int g=Prefs.sp(c).getInt("water_goal_ml",0);
        return g>0?g:WATER_SUGGESTED_ML;
    }
    public static boolean waterGoalIsSet(android.content.Context c){
        return Prefs.sp(c).getInt("water_goal_ml",0)>0;
    }

    static void screenWater(MainActivity a,LinearLayout root){
        Db db=Db.get(a);
        String today=Db.today();
        int ml=db.waterMlOn(today);
        int goal=waterGoalMl(a);
        LinearLayout c=a.card(root);
        sectionTitle(a,c,a.t("💧 আজকের পানি","💧 Today's Water"));
        LinearLayout big=a.row();
        big.addView(a.tv(num(a,ml),30,true,a.ACCENT2));
        a.gapH(big,6);
        big.addView(a.tv("ml  /  "+num(a,goal)+" ml",15,false,a.MUTED));
        c.addView(big);
        a.gap(c,4);
        int glasses=(int)Math.round(ml/(double)GLASS_ML);
        int goalGlasses=(int)Math.round(goal/(double)GLASS_ML);
        c.addView(a.tv("🥛 "+num(a,glasses)+" / "+num(a,goalGlasses)
            +a.t(" গ্লাস (১ গ্লাস ≈ ২৫০ ml)"," glasses (1 glass ≈ 250 ml)"),13.5f,false,a.TEXT));
        // progress bar
        a.gap(c,8);
        LinearLayout track=a.row();
        track.setBackground(a.roundBg(a.BORDER,0,999));
        track.setLayoutParams(new LinearLayout.LayoutParams(-1,a.dp(12)));
        View fill=new View(a);
        float frac=goal>0?Math.min(1f,ml/(float)goal):0f;
        fill.setBackground(a.roundBg(a.ACCENT,0,999));
        fill.setLayoutParams(new LinearLayout.LayoutParams(0,-1,Math.max(0.001f,frac)));
        track.addView(fill);
        View rest=new View(a);
        rest.setLayoutParams(new LinearLayout.LayoutParams(0,-1,Math.max(0.001f,1f-frac)));
        track.addView(rest);
        c.addView(track);
        a.gap(c,6);
        if(ml>=goal)
            c.addView(a.tv(a.t("🎉 আজকের পানির Goal পূরণ হয়েছে, আলহামদুলিল্লাহ!",
                "🎉 Today's water goal is complete!"),13.5f,true,a.ACCENT2));
        else
            c.addView(a.tv(a.t("আর ","")+num(a,goal-ml)
                +a.t(" ml বাকি"," ml to go"),13,false,a.MUTED));
        if(!waterGoalIsSet(a))
            c.addView(a.tv(a.t("Goal-টা শুধু পরামর্শ (২,০০০ ml) — নিজের মতো বদলে নিন।",
                "The goal is only a suggestion (2,000 ml) — change it to yours."),
                12,false,a.MUTED));

        LinearLayout r1=btnRow(a,c);
        addBtn(a,r1,a.t("➕ ১ গ্লাস (২৫০ ml)","➕ 1 Glass (250 ml)"),true,true,()->{
            db.addWater(GLASS_ML); a.render();
        });
        addBtn(a,r1,a.t("↩️ Undo","↩️ Undo"),false,false,()->{
            int removed=db.undoLastWaterToday();
            Toast.makeText(a,removed>0
                ?a.t("শেষ পানিটা বাদ দেওয়া হয়েছে।","Last entry removed.")
                :a.t("আজ এখনো পানি যোগ হয়নি।","No water logged today yet."),
                Toast.LENGTH_SHORT).show();
            a.render();
        });
        LinearLayout r2=btnRow(a,c);
        addBtn(a,r2,a.t("➕ অন্য পরিমাণ (ml)","➕ Other amount (ml)"),false,true,()->
            a.inputDialog(a.t("কত ml পানি খেলেন?","How many ml did you drink?"),"",true,v->{
                try{
                    int amount=Integer.parseInt(v.trim());
                    if(amount<=0||amount>5000) throw new NumberFormatException();
                    db.addWater(amount); a.render();
                }catch(Exception e){
                    a.badInput(a.t("ঠিক সংখ্যা লিখুন (১–৫০০০ ml)।",
                        "Enter a valid amount (1–5000 ml)."));
                }
            }));
        addBtn(a,r2,a.t("🎯 Goal বদলান","🎯 Change Goal"),false,false,()->
            a.inputDialog(a.t("প্রতিদিনের পানির Goal (ml)","Daily water goal (ml)"),
                String.valueOf(goal),true,v->{
                try{
                    int g=Integer.parseInt(v.trim());
                    if(g<250||g>10000) throw new NumberFormatException();
                    a.sp().edit().putInt("water_goal_ml",g).apply();
                    a.render();
                }catch(Exception e){
                    a.badInput(a.t("Goal ২৫০–১০,০০০ ml-এর মধ্যে লিখুন।",
                        "Goal must be between 250 and 10,000 ml."));
                }
            }));

        // reminder toggle (contextual notification permission)
        LinearLayout rc=a.card(root);
        boolean remOn=a.sp().getBoolean("water_reminder_on",false);
        a.toggleRow(rc,"💧",a.t("পানি খাওয়ার Reminder","Water Reminder"),
            a.t("দিনে মাঝে মাঝে মনে করিয়ে দেবে (সকাল ৮টা–রাত ১০টা)",
                "Reminds you during the day (8:00 am–10:00 pm)"),
            remOn,()->{
                boolean now=!a.sp().getBoolean("water_reminder_on",false);
                a.sp().edit().putBoolean("water_reminder_on",now).apply();
                Reminders.scheduleWater(a);
                if(now&&!a.notifPermOk()) a.enableNotifications();
                a.render();
            });
        if(remOn&&!Reminders.canDeliver(a))
            rc.addView(a.tv(Reminders.deliveryWarning(a),12.5f,false,a.TEXT));

        // history graph + today's entries
        LinearLayout hc=a.card(root);
        sectionTitle(a,hc,a.t("📊 গত ৭ দিন (ml)","📊 Last 7 Days (ml)"));
        int[] vals=new int[7];
        for(int i=0;i<7;i++) vals[i]=db.waterMlOn(Db.offsetDay(i-6));
        weekChart(a,hc,vals);
        List<Db.WaterEntry> todayEntries=new ArrayList<>();
        for(Db.WaterEntry w:db.waterEntries())
            if(Db.fmt(new java.util.Date(w.ts)).equals(today)) todayEntries.add(w);
        if(!todayEntries.isEmpty()){
            a.gap(hc,8);
            hc.addView(a.tv(a.t("আজকের তালিকা","Today's entries"),14,true,a.TEXT));
            for(int i=todayEntries.size()-1;i>=0;i--){
                Db.WaterEntry w=todayEntries.get(i);
                Calendar cal=Calendar.getInstance(); cal.setTimeInMillis(w.ts);
                String when=a.timeLabel(cal.get(Calendar.HOUR_OF_DAY),cal.get(Calendar.MINUTE));
                final long id=w.id;
                a.settingRow(hc,"💧",num(a,w.ml)+" ml",when,"🗑️",()->
                    confirm(a,a.t("বাদ দেবেন?","Remove this entry?"),
                        num(a,w.ml)+" ml • "+when,()->{ db.deleteWater(id); a.render(); }));
            }
        }
    }

    // ================= SLEEP =================
    static String durLabel(MainActivity a,int minutes){
        int h=minutes/60,m=minutes%60;
        if(a.bn()) return num(a,h)+" ঘণ্টা "+num(a,m)+" মিনিট";
        return h+" h "+m+" min";
    }
    static long timeOnDate(String date,int h,int m){
        try{
            java.util.Date d=new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(date);
            Calendar cal=Calendar.getInstance(); cal.setTime(d);
            cal.set(Calendar.HOUR_OF_DAY,h); cal.set(Calendar.MINUTE,m);
            cal.set(Calendar.SECOND,0); cal.set(Calendar.MILLISECOND,0);
            return cal.getTimeInMillis();
        }catch(Exception e){ return System.currentTimeMillis(); }
    }

    static void screenSleep(MainActivity a,LinearLayout root){
        Db db=Db.get(a);
        Db.SleepEntry last=null;
        List<Db.SleepEntry> all=db.sleepEntries();
        if(!all.isEmpty()) last=all.get(all.size()-1);
        LinearLayout c=a.card(root);
        sectionTitle(a,c,a.t("😴 ঘুমের হিসাব","😴 Sleep Log"));
        c.addView(a.tv(a.t("ঘুম নিজে নিজে মাপা হয় না — কখন ঘুমিয়েছেন আর কখন উঠেছেন, নিজে বসিয়ে দিন।",
            "Sleep is not auto-detected — enter when you went to bed and woke up."),
            12.5f,false,a.MUTED));
        a.gap(c,6);
        if(last!=null){
            c.addView(a.tv(a.t("শেষ ঘুম: ","Last sleep: ")+durLabel(a,last.minutes())
                +"  ("+a.dateShort(last.date)+")",16,true,a.ACCENT2));
            Calendar b=Calendar.getInstance(); b.setTimeInMillis(last.bedTs);
            Calendar w=Calendar.getInstance(); w.setTimeInMillis(last.wakeTs);
            c.addView(a.tv(a.t("ঘুম: ","Bed: ")
                +a.timeLabel(b.get(Calendar.HOUR_OF_DAY),b.get(Calendar.MINUTE))
                +"  →  "+a.t("ওঠা: ","Wake: ")
                +a.timeLabel(w.get(Calendar.HOUR_OF_DAY),w.get(Calendar.MINUTE)),
                13,false,a.TEXT));
        }else{
            c.addView(a.tv(a.t("এখনো কোনো ঘুমের হিসাব নেই।","No sleep logged yet."),
                14,false,a.TEXT));
        }
        LinearLayout r=btnRow(a,c);
        addBtn(a,r,a.t("➕ ঘুম যোগ করুন","➕ Log Sleep"),true,true,()->sleepDialog(a,Db.today()));
        addBtn(a,r,a.t("📅 আগের দিনের","📅 Past Day"),false,false,()->{
            String[] days=new String[7];
            for(int i=0;i<7;i++) days[i]=a.dateLabel(Db.offsetDay(-i));
            a.showPicker(a.t("কোন দিনের ঘুম?","Which day?"),days,0,idx->
                sleepDialog(a,Db.offsetDay(-idx)));
        });

        if(!all.isEmpty()){
            int sum=0,n=0;
            for(Db.SleepEntry e:all){
                // average over the last 7 recorded nights
                if(e.date.compareTo(Db.offsetDay(-6))>=0){ sum+=e.minutes(); n++; }
            }
            LinearLayout hc=a.card(root);
            sectionTitle(a,hc,a.t("📊 গত ৭ দিনের ঘুম","📊 Last 7 Days of Sleep"));
            int[] vals=new int[7];
            for(int i=0;i<7;i++){
                Db.SleepEntry e=db.sleepOn(Db.offsetDay(i-6));
                vals[i]=e==null?0:e.minutes();
            }
            weekChart(a,hc,vals);
            if(n>0){
                a.gap(hc,4);
                hc.addView(a.tv(a.t("গড় ঘুম: ","Average sleep: ")
                    +durLabel(a,sum/n)+a.t(" (শেষ "," (last ")+num(a,n)
                    +a.t(" রাত)"," nights)"),14,true,a.TEXT));
            }
            a.gap(hc,8);
            hc.addView(a.tv(a.t("সব হিসাব","All entries"),14,true,a.TEXT));
            for(int i=all.size()-1;i>=0&&i>=all.size()-14;i--){
                Db.SleepEntry e=all.get(i);
                final String date=e.date;
                a.settingRow(hc,"😴",a.dateShort(e.date),durLabel(a,e.minutes()),"🗑️",()->
                    confirm(a,a.t("বাদ দেবেন?","Delete this sleep entry?"),
                        a.dateLabel(date)+" • "+durLabel(a,e.minutes()),
                        ()->{ db.deleteSleep(date); a.render(); }));
            }
        }
    }
    static void sleepDialog(MainActivity a,String wakeDate){
        Db db=Db.get(a);
        Db.SleepEntry existing=db.sleepOn(wakeDate);
        int bedH=23,bedM=0,wakeH=6,wakeM=0;
        if(existing!=null){
            Calendar b=Calendar.getInstance(); b.setTimeInMillis(existing.bedTs);
            Calendar w=Calendar.getInstance(); w.setTimeInMillis(existing.wakeTs);
            bedH=b.get(Calendar.HOUR_OF_DAY); bedM=b.get(Calendar.MINUTE);
            wakeH=w.get(Calendar.HOUR_OF_DAY); wakeM=w.get(Calendar.MINUTE);
        }
        final int[] bed={bedH,bedM}, wake={wakeH,wakeM};
        LinearLayout wrap=a.col(); a.pad(wrap,20,8,20,4);
        TextView bedTv=a.tv("",15,true,a.TEXT);
        TextView wakeTv=a.tv("",15,true,a.TEXT);
        Runnable refresh=()->{
            bedTv.setText(a.t("🌙 ঘুমিয়েছেন: ","🌙 Went to bed: ")+a.timeLabel(bed[0],bed[1]));
            wakeTv.setText(a.t("☀️ উঠেছেন: ","☀️ Woke up: ")+a.timeLabel(wake[0],wake[1]));
        };
        refresh.run();
        wrap.addView(bedTv);
        Button bedBtn=a.btn(a.t("ঘুমের সময় বেছে নিন","Pick bedtime"),false);
        bedBtn.setOnClickListener(v->a.pickTime(a.t("কখন ঘুমিয়েছেন?","Bedtime"),
            bed[0],bed[1],(h,m)->{ bed[0]=h; bed[1]=m; refresh.run(); }));
        wrap.addView(bedBtn);
        a.gap(wrap,10);
        wrap.addView(wakeTv);
        Button wakeBtn=a.btn(a.t("ওঠার সময় বেছে নিন","Pick wake time"),false);
        wakeBtn.setOnClickListener(v->a.pickTime(a.t("কখন উঠেছেন?","Wake time"),
            wake[0],wake[1],(h,m)->{ wake[0]=h; wake[1]=m; refresh.run(); }));
        wrap.addView(wakeBtn);
        a.gap(wrap,8);
        wrap.addView(a.tv(a.t("ঘুমের সময় ওঠার সময়ের পরে হলে আগের রাত ধরা হবে।",
            "If bedtime is after wake time, it counts as the previous night."),
            12,false,a.MUTED));
        new AlertDialog.Builder(a,a.dialogStyle())
            .setTitle(a.t("ঘুমের হিসাব — ","Sleep — ")+a.dateShort(wakeDate))
            .setView(wrap)
            .setPositiveButton(a.t("সেভ করুন","Save"),(d,w)->{
                long wakeTs=timeOnDate(wakeDate,wake[0],wake[1]);
                long bedTs=timeOnDate(wakeDate,bed[0],bed[1]);
                if(bedTs>=wakeTs) bedTs-=24L*3600*1000;
                long durMs=wakeTs-bedTs;
                if(wakeTs>System.currentTimeMillis()+5*60*1000L
                        ||durMs<30*60*1000L||durMs>16L*3600*1000){
                    a.badInput(a.t("ঘুমের সময় ঠিকমতো বসান — ভবিষ্যতের সময় বা ১৬ ঘণ্টার বেশি ঘুম সেভ হবে না।",
                        "Set valid sleep times — future times or over 16 hours cannot be saved."));
                    return;
                }
                if(db.saveSleep(wakeDate,bedTs,wakeTs)){
                    Toast.makeText(a,a.t("✅ ঘুমের হিসাব সেভ হয়েছে।","✅ Sleep saved."),
                        Toast.LENGTH_SHORT).show();
                }else{
                    a.badInput(a.t("সময়টা ঠিকমতো বসান।","Please set valid times."));
                }
                a.render();
            })
            .setNegativeButton(a.t("বাতিল","Cancel"),null).show();
    }

    // ================= FOOD CALORIES (Bangladeshi foods) =================
    // {nameBn, nameEn, servingBn, servingEn, kcalPerServing}
    // Typical values from standard nutrition references (USDA FoodData
    // Central / common South-Asian food tables); labelled approximate in
    // the UI because home cooking varies.
    static final String[][] FOODS={
        {"ভাত","Rice (cooked)","১ প্লেট (প্রায় ২০০ গ্রাম)","1 plate (~200 g)","260"},
        {"রুটি","Roti / Chapati","১টা","1 piece","80"},
        {"পরোটা","Paratha","১টা","1 piece","260"},
        {"লুচি","Luchi","১টা","1 piece","110"},
        {"পাউরুটি","Bread","১ স্লাইস","1 slice","75"},
        {"খিচুড়ি","Khichuri","১ প্লেট","1 plate","380"},
        {"বিরিয়ানি (মুরগি)","Chicken Biryani","১ প্লেট","1 plate","550"},
        {"বিরিয়ানি (গরু)","Beef Biryani","১ প্লেট","1 plate","620"},
        {"তেহারি","Tehari","১ প্লেট","1 plate","520"},
        {"পোলাও","Polao / Pilaf","১ প্লেট","1 plate","420"},
        {"ফ্রাইড রাইস","Fried Rice","১ প্লেট","1 plate","450"},
        {"নুডলস","Noodles","১ প্যাকেট রান্না করা","1 pack, cooked","380"},
        {"ডাল","Dal (lentils)","১ বাটি","1 bowl","170"},
        {"ছোলা","Chickpeas (cooked)","১ বাটি","1 bowl","270"},
        {"মাছ ভাজি","Fried Fish","১ টুকরো","1 piece","180"},
        {"মাছের তরকারি","Fish Curry","১ টুকরো ঝোলসহ","1 piece with gravy","200"},
        {"ইলিশ মাছ","Hilsa Fish","১ টুকরো","1 piece","280"},
        {"চিংড়ি","Prawn / Shrimp","১ বাটি","1 bowl","150"},
        {"মুরগির মাংস","Chicken Curry","১ টুকরো ঝোলসহ","1 piece with gravy","240"},
        {"মুরগি ভাজি/রোস্ট","Roast Chicken","১ টুকরো","1 piece","280"},
        {"গরুর মাংস","Beef Curry","১ বাটি","1 bowl","350"},
        {"খাসির মাংস","Mutton Curry","১ বাটি","1 bowl","380"},
        {"ডিম ভাজি","Fried Egg","১টা","1 egg","90"},
        {"ডিম সিদ্ধ","Boiled Egg","১টা","1 egg","78"},
        {"ডিমের তরকারি","Egg Curry","১টা ঝোলসহ","1 egg with gravy","160"},
        {"আলু ভর্তা","Alu Bhorta (mashed potato)","১ বাটি ছোট","1 small bowl","150"},
        {"বেগুন ভর্তা","Begun Bhorta","১ বাটি ছোট","1 small bowl","110"},
        {"শাক ভাজি","Fried Leafy Greens","১ বাটি","1 bowl","90"},
        {"সবজি তরকারি","Mixed Vegetables","১ বাটি","1 bowl","130"},
        {"আলুর তরকারি","Potato Curry","১ বাটি","1 bowl","190"},
        {"ফুচকা","Fuchka","১ প্লেট (৮টা)","1 plate (8 pcs)","280"},
        {"চটপটি","Chotpoti","১ বাটি","1 bowl","250"},
        {"সিঙ্গাড়া","Singara / Samosa","১টা","1 piece","150"},
        {"সমুচা","Somucha","১টা","1 piece","130"},
        {"পেঁয়াজু","Peyaju (onion fritter)","১টা","1 piece","80"},
        {"আলুর চপ","Alur Chop","১টা","1 piece","140"},
        {"বেগুনি","Beguni","১টা","1 piece","90"},
        {"ঝালমুড়ি","Jhalmuri","১ ঠোঙা","1 cone","180"},
        {"চা (চিনিসহ)","Tea with Sugar","১ কাপ","1 cup","45"},
        {"চা (চিনি ছাড়া)","Tea without Sugar","১ কাপ","1 cup","2"},
        {"কফি (দুধ-চিনিসহ)","Coffee with Milk & Sugar","১ কাপ","1 cup","80"},
        {"দুধ","Milk","১ গ্লাস (২৫০ ml)","1 glass (250 ml)","150"},
        {"দই (মিষ্টি)","Sweet Yogurt","১ বাটি ছোট","1 small bowl","140"},
        {"টক দই","Plain Yogurt","১ বাটি ছোট","1 small bowl","90"},
        {"কলা","Banana","১টা","1 piece","105"},
        {"আম","Mango","১টা মাঝারি","1 medium","150"},
        {"আপেল","Apple","১টা","1 piece","95"},
        {"পেয়ারা","Guava","১টা","1 piece","70"},
        {"কমলা","Orange","১টা","1 piece","62"},
        {"তরমুজ","Watermelon","১ টুকরো বড়","1 large slice","85"},
        {"খেজুর","Dates","৩টা","3 pieces","70"},
        {"মিষ্টি (সাধারণ)","Sweets","১টা","1 piece","150"},
        {"রসগোল্লা","Rosogolla","১টা","1 piece","130"},
        {"জিলাপি","Jilapi / Jalebi","১০০ গ্রাম","100 g","400"},
        {"গুলাব জামুন","Gulab Jamun","১টা","1 piece","150"},
        {"বিস্কুট","Biscuits","২টা","2 pieces","90"},
        {"কেক","Cake","১ টুকরো","1 slice","280"},
        {"চকলেট","Chocolate","১টা ছোট বার","1 small bar","210"},
        {"আইসক্রিম","Ice Cream","১ স্কুপ","1 scoop","140"},
        {"সফট ড্রিংক","Soft Drink","১ গ্লাস (২৫০ ml)","1 glass (250 ml)","105"},
        {"ফলের জুস","Fruit Juice","১ গ্লাস (২৫০ ml)","1 glass (250 ml)","110"},
        {"ডাবের পানি","Coconut Water","১ গ্লাস","1 glass","45"},
        {"বাদাম","Peanuts","১ মুঠো (৩০ গ্রাম)","1 handful (30 g)","170"},
        {"মুড়ি","Muri (puffed rice)","১ বাটি","1 bowl","110"},
        {"চিড়া","Chira (flattened rice)","১ বাটি","1 bowl","180"},
        {"সুজি/হালুয়া","Halwa","১ বাটি ছোট","1 small bowl","220"},
        {"পায়েস","Payesh (rice pudding)","১ বাটি ছোট","1 small bowl","200"},
        {"বার্গার","Burger","১টা","1 piece","450"},
        {"পিৎজা","Pizza","১ টুকরো","1 slice","280"},
        {"ফ্রেঞ্চ ফ্রাই","French Fries","১ প্যাকেট ছোট","1 small pack","320"},
    };
    static String foodName(MainActivity a,String[] f){ return a.bn()?f[0]:f[1]; }
    static String foodServing(MainActivity a,String[] f){ return a.bn()?f[2]:f[3]; }

    static double bmr(MainActivity a){
        if(!Prefs.isHeightSet(a)||!Prefs.isWeightSet(a)) return 0;
        int age=a.sp().getInt("age",0);
        String sex=a.sp().getString("sex","");
        if(age<=0||sex.isEmpty()) return 0;
        return 10*Prefs.weightKg(a)+6.25*Prefs.heightCm(a)-5*age
            +(sex.equals("male")?5:-161);
    }

    // Scientific-name lookup cached once (was a 1,259-row scan per food
    // per keystroke).
    private static java.util.Map<String,String> sciCache=null;
    static String sciName(String bn,String en){
        if(sciCache==null){
            sciCache=new java.util.HashMap<>();
            for(String[] d:FoodData.ITEMS){
                sciCache.put(d[1],d[3]); sciCache.put(d[2],d[3]);
            }
        }
        String v=sciCache.get(bn);
        if(v==null) v=sciCache.get(en);
        return v==null?"":v;
    }
    static void screenFood(MainActivity a,LinearLayout root){
        Db db=Db.get(a);
        double eaten=db.foodKcalOn(Db.today());
        double burned=Prefs.hasCaloriesEstimate(a)
            ?Prefs.calories(a,db.day(Db.today()).steps):-1;
        LinearLayout c=a.card(root);
        sectionTitle(a,c,a.t("🍽️ আজকের খাবার","🍽️ Today's Food"));
        LinearLayout big=a.row();
        big.addView(a.tv(num(a,String.valueOf(Math.round(eaten))),30,true,a.ACCENT2));
        a.gapH(big,6);
        big.addView(a.tv(a.t("kcal খেয়েছেন","kcal eaten"),15,false,a.MUTED));
        c.addView(big);
        a.gap(c,4);
        double b=bmr(a);
        if(b>0){
            c.addView(a.tv("BMR: "+num(a,String.valueOf(Math.round(b)))+" kcal/"
                +a.t("দিন","day")+"  •  TDEE ("+a.t("হালকা কাজ","light activity")+"): "
                +num(a,String.valueOf(Math.round(b*1.375)))+" kcal",13,false,a.TEXT));
            double diff=b*1.375-eaten;
            c.addView(a.tv(diff>=0
                ?a.t("আর প্রায় ","About ")+num(a,String.valueOf(Math.round(diff)))
                    +a.t(" kcal খেলেও আজকের দরকারের মধ্যে থাকবে।",
                         " kcal more stays within today's need.")
                :a.t("আজকের দরকারের চেয়ে প্রায় ","About ")
                    +num(a,String.valueOf(Math.round(-diff)))
                    +a.t(" kcal বেশি খাওয়া হয়েছে।"," kcal over today's need."),
                13,true,diff>=0?a.ACCENT2:a.TEXT));
        }else{
            c.addView(a.tv(a.t("BMR/TDEE-এর সঙ্গে মিলিয়ে দেখতে Profile-এ Height, Weight, বয়স ও লিঙ্গ বসান।",
                "Set height, weight, age and sex in Profile to compare with BMR/TDEE."),
                12.5f,false,a.MUTED));
        }
        if(burned>=0)
            c.addView(a.tv(a.t("হেঁটে আজ খরচ: প্রায় ","Burned by walking today: about ")
                +num(a,String.valueOf(Math.round(burned)))+" kcal",13,false,a.TEXT));
        a.gap(c,6);
        c.addView(a.tv(a.t("খাবারের ক্যালোরি আনুমানিক — রান্না অনুযায়ী কম-বেশি হতে পারে।",
            "Food calories are approximate — home cooking varies."),
            11.5f,false,a.MUTED));
        a.sourceLine(c,"USDA FoodData Central ও সাধারণ পুষ্টি তালিকা");

        // today's log
        List<Db.FoodEntry> log=db.foodOn(Db.today());
        if(!log.isEmpty()){
            LinearLayout lc=a.card(root);
            sectionTitle(a,lc,a.t("🧾 আজ যা খেয়েছেন","🧾 Eaten Today"));
            for(Db.FoodEntry f:log){
                final long id=f.id;
                String name=a.bn()?(f.nameBn.isEmpty()?f.nameEn:f.nameBn)
                                 :(f.nameEn.isEmpty()?f.nameBn:f.nameEn);
                String qty=a.trimDecimal((float)f.qty);
                a.settingRow(lc,"🍽️",name,
                    num(a,qty)+" × "+f.serving,
                    num(a,String.valueOf(Math.round(f.kcal())))+" kcal",
                    ()->foodEntryDialog(a,f,name));
            }
        }

        // search + add
        LinearLayout sc=a.card(root);
        sectionTitle(a,sc,a.t("➕ খাবার যোগ করুন","➕ Add Food"));
        Button listBtn=a.btn(a.t("🍽️ সব খাবারের তালিকা দেখুন","🍽️ Browse All Foods"),false);
        listBtn.setOnClickListener(v->a.go("foodlist"));
        sc.addView(listBtn,a.lpW());
        a.gap(sc,8);
        EditText search=new EditText(a);
        search.setHint(a.t("খাবারের নাম খুঁজুন… প্রথম ২-৩ অক্ষর লিখলেই দেখাবে",
            "Search food… type the first 2-3 letters"));
        search.setTextColor(a.TEXT); search.setHintTextColor(a.MUTED);
        search.setTextSize(a.ts(15));
        search.setBackground(a.roundBg(a.BG,a.BORDER,12));
        search.setSingleLine(true);
        a.pad(search,12,10,12,10);
        sc.addView(search,a.lpW());
        LinearLayout results=a.col();
        sc.addView(results);
        Runnable renderResults=()->{
            results.removeAllViews();
            String q=search.getText().toString().trim();
            // Live partial search (see FoodSearch): prefix first, then
            // contains, small spelling differences tolerated. Built-in
            // foods also match their scientific name from FoodData.
            List<Object[]> hits=new ArrayList<>(); // {rank, order, foodOrCustom}
            FoodSearch.Prepared pq=FoodSearch.prepare(q);
            int order=0;
            for(String[] f:FOODS){
                order++;
                if(q.isEmpty()){
                    if(hits.size()<25) hits.add(new Object[]{0,order,f});
                    continue;
                }
                String sci=sciName(f[0],f[1]);
                int r=FoodSearch.rank(pq,f[0],f[1],sci);
                if(r!=FoodSearch.NO_MATCH) hits.add(new Object[]{r,order,f});
            }
            for(Db.CustomFood cf:db.customFoods()){
                order++;
                if(q.isEmpty()){ hits.add(new Object[]{0,order,cf}); continue; }
                int r=FoodSearch.rank(pq,cf.name);
                if(r!=FoodSearch.NO_MATCH) hits.add(new Object[]{r,order,cf});
            }
            if(!q.isEmpty())
                hits.sort((x,y)->!x[0].equals(y[0])
                    ?Integer.compare((Integer)x[0],(Integer)y[0])
                    :Integer.compare((Integer)x[1],(Integer)y[1]));
            int total=hits.size();
            int shown=0;
            for(Object[] h:hits){
                if(shown>=25) break;
                shown++;
                if(h[2] instanceof String[]){
                    final String[] food=(String[])h[2];
                    a.settingRow(results,"🍽️",foodName(a,food),foodServing(a,food),
                        num(a,food[4])+" kcal",()->qtyDialog(a,foodName(a,food),
                            a.bn()?food[0]:food[1],foodServing(a,food),
                            Double.parseDouble(food[4])));
                }else{
                    final Db.CustomFood cf=(Db.CustomFood)h[2];
                    a.settingRow(results,"⭐",cf.name,
                        (cf.serving.isEmpty()?a.t("নিজের খাবার","Custom food"):cf.serving),
                        num(a,String.valueOf(Math.round(cf.kcal)))+" kcal",
                        ()->qtyDialog(a,cf.name,cf.name,
                            cf.serving.isEmpty()?a.t("১ পরিবেশন","1 serving"):cf.serving,
                            cf.kcal));
                }
            }
            if(total>shown)
                results.addView(a.tv(a.t("আরও ","")+num(a,total-shown)
                    +a.t("টি মিল আছে — আরেকটু লিখুন।",
                         " more matches — keep typing."),12.5f,false,a.MUTED));
            if(total==0)
                results.addView(a.tv(a.t("কিছু পাওয়া যায়নি — নিজের খাবার যোগ করুন।",
                    "Nothing found — add a custom food."),13,false,a.MUTED));
        };
        renderResults.run();
        final android.os.Handler sh=new android.os.Handler(android.os.Looper.getMainLooper());
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c2,int af){}
            public void onTextChanged(CharSequence s,int st,int b,int c2){}
            public void afterTextChanged(Editable e){
                sh.removeCallbacks(renderResults);
                sh.postDelayed(renderResults,150);
            }
        });
        a.gap(sc,8);
        Button custom=a.btn(a.t("⭐ নিজের খাবার যোগ করুন","⭐ Add Custom Food"),false);
        custom.setOnClickListener(v->customFoodDialog(a));
        sc.addView(custom,a.lpW());
        if(!db.customFoods().isEmpty()){
            a.gap(sc,8);
            sc.addView(a.tv(a.t("আমার খাবার (মুছতে চাপুন)","My foods (tap to delete)"),
                13,true,a.TEXT));
            for(Db.CustomFood cf:db.customFoods()){
                final long id=cf.id;
                a.settingRow(sc,"⭐",cf.name,cf.serving,
                    num(a,String.valueOf(Math.round(cf.kcal)))+" kcal",()->
                    confirm(a,a.t("মুছে দেবেন?","Delete this custom food?"),cf.name,
                        ()->{ db.deleteCustomFood(id); a.render(); }));
            }
        }
    }
    static void qtyDialog(MainActivity a,String displayName,String storeName,
                          String serving,double kcalPer){
        Db db=Db.get(a);
        String[] labels={"½","1","1½","2","3","4"};
        double[] qtys={0.5,1,1.5,2,3,4};
        String[] items=new String[labels.length];
        for(int i=0;i<labels.length;i++)
            items[i]=num(a,labels[i])+" × "+serving+"  =  "
                +num(a,String.valueOf(Math.round(kcalPer*qtys[i])))+" kcal";
        a.showPicker(displayName+" — "+a.t("কতটা খেয়েছেন?","How much?"),items,1,idx->{
            // store both language names when it is a built-in food
            String bn=storeName,en=storeName;
            for(String[] f:FOODS)
                if(f[0].equals(storeName)||f[1].equals(storeName)){ bn=f[0]; en=f[1]; break; }
            if(bn.equals(en)){
                String[] fd=FoodData.byBn(storeName);
                if(fd!=null){ bn=fd[1]; en=fd[2]; }
            }
            db.addFoodAt(System.currentTimeMillis(),bn,en,serving,qtys[idx],kcalPer);
            Toast.makeText(a,a.t("✅ যোগ হয়েছে: ","✅ Added: ")+displayName,
                Toast.LENGTH_SHORT).show();
            a.render();
        });
    }
    static void foodEntryDialog(MainActivity a,Db.FoodEntry f,String name){
        Db db=Db.get(a);
        String[] items={a.t("পরিমাণ বদলান","Change quantity"),
                        a.t("🗑️ বাদ দিন","🗑️ Remove")};
        a.showPicker(name,items,0,idx->{
            if(idx==1){
                confirm(a,a.t("বাদ দেবেন?","Remove this entry?"),name,
                    ()->{ db.deleteFood(f.id); a.render(); });
            }else{
                String[] labels={"½","1","1½","2","3","4"};
                double[] qtys={0.5,1,1.5,2,3,4};
                String[] qItems=new String[labels.length];
                for(int i=0;i<labels.length;i++)
                    qItems[i]=num(a,labels[i])+" × "+f.serving+"  =  "
                        +num(a,String.valueOf(Math.round(f.kcalPer*qtys[i])))+" kcal";
                a.showPicker(name+" — "+a.t("কতটা?","How much?"),qItems,1,qi->{
                    db.updateFoodQty(f.id,qtys[qi]); a.render();
                });
            }
        });
    }
    static void customFoodDialog(MainActivity a){
        Db db=Db.get(a);
        LinearLayout wrap=a.col(); a.pad(wrap,20,8,20,4);
        EditText name=field(a,a.t("খাবারের নাম","Food name"),false);
        EditText serving=field(a,a.t("পরিমাণ (যেমন ১ বাটি)","Serving (e.g. 1 bowl)"),false);
        EditText kcal=field(a,a.t("ক্যালোরি (kcal)","Calories (kcal)"),true);
        wrap.addView(name,a.lpW()); a.gap(wrap,8);
        wrap.addView(serving,a.lpW()); a.gap(wrap,8);
        wrap.addView(kcal,a.lpW());
        new AlertDialog.Builder(a,a.dialogStyle())
            .setTitle(a.t("⭐ নিজের খাবার","⭐ Custom Food"))
            .setView(wrap)
            .setPositiveButton(a.t("সেভ করুন","Save"),(d,w)->{
                try{
                    double k=Double.parseDouble(kcal.getText().toString().trim());
                    long id=db.addCustomFood(name.getText().toString(),
                        serving.getText().toString(),k);
                    if(id<=0) throw new NumberFormatException();
                    Toast.makeText(a,a.t("✅ খাবার সেভ হয়েছে।","✅ Food saved."),
                        Toast.LENGTH_SHORT).show();
                    a.render();
                }catch(Exception e){
                    a.badInput(a.t("নাম আর ঠিক ক্যালোরি লিখুন।",
                        "Enter a name and valid calories."));
                }
            })
            .setNegativeButton(a.t("বাতিল","Cancel"),null).show();
    }
    static EditText field(MainActivity a,String hint,boolean numeric){
        EditText et=new EditText(a);
        et.setHint(hint);
        et.setTextColor(a.TEXT); et.setHintTextColor(a.MUTED);
        et.setTextSize(a.ts(15));
        et.setBackground(a.roundBg(a.BG,a.BORDER,12));
        et.setSingleLine(true);
        if(numeric) et.setInputType(InputType.TYPE_CLASS_NUMBER
            |InputType.TYPE_NUMBER_FLAG_DECIMAL);
        a.pad(et,12,10,12,10);
        return et;
    }

    // ---------- Home summary card ----------
    static void homeCard(MainActivity a,LinearLayout root){
        Db db=Db.get(a);
        LinearLayout c=a.card(root);
        c.addView(a.tv(a.t("❤️ আজকের স্বাস্থ্য","❤️ Today's Health"),15.5f,true,a.TEXT));
        a.gap(c,8);
        int ml=db.waterMlOn(Db.today());
        Db.SleepEntry sleep=db.sleepOn(Db.today());
        double kcal=db.foodKcalOn(Db.today());
        String[][] tiles={
            {"💧",a.t("পানি","Water"),num(a,ml)+" ml","water"},
            {"😴",a.t("ঘুম","Sleep"),sleep==null?"—":durLabel(a,sleep.minutes()),"sleep"},
            {"🍽️",a.t("খাবার","Food"),num(a,String.valueOf(Math.round(kcal)))+" kcal","food"},
        };
        for(int i=0;i<tiles.length;i+=2){
            LinearLayout r=a.row();
            for(int j=i;j<Math.min(i+2,tiles.length);j++){
                LinearLayout m=a.col();
                m.setBackground(a.roundBg(a.BG,a.BORDER,14));
                a.pad(m,11,9,11,9);
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1f);
                if(j==i) p.rightMargin=a.dp(5); else p.leftMargin=a.dp(5);
                m.setLayoutParams(p);
                m.addView(a.tv(tiles[j][0]+" "+tiles[j][1],13,false,a.MUTED));
                m.addView(a.tv(tiles[j][2],16,true,a.TEXT));
                final String dest=tiles[j][3];
                m.setOnClickListener(v->a.go(dest));
                r.addView(m);
            }
            LinearLayout.LayoutParams rp=a.lpW();
            if(i==0) rp.bottomMargin=a.dp(9);
            c.addView(r,rp);
        }
    }
}
