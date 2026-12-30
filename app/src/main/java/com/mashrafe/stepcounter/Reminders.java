package com.mashrafe.stepcounter;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Calendar;

/**
 * Local walk/goal/run reminders via daily alarms. Fully offline.
 *
 * The Goal reminder is ON by default (20:00), but on Android 13+ a
 * notification also needs the POST_NOTIFICATIONS permission, which the
 * app only asks for contextually. Without it the alarm still fires but
 * the system silently drops the notification — the user sees a toggle
 * that is ON and a reminder that never arrives. So: alarms are always
 * scheduled as configured (granting permission later needs no
 * re-toggle), and deliveryState()/needsPermissionPrompt()/
 * deliveryWarning() let the UI explain the blocked state and offer to
 * enable notifications instead of failing silently. A blocked firing
 * is also recorded (rem_blocked_ts/rem_blocked_kind) and still saved
 * to the in-app notification list.
 */
public class Reminders extends BroadcastReceiver {
    public static final String EXTRA_KIND="kind";

    // Defaults live here only — UI must read them via isOn()/hour()/
    // minute() (or these constants) so screen and scheduler can never
    // disagree about e.g. the Goal reminder being on by default.
    public static final boolean WALK_DEFAULT_ON=false;
    public static final boolean GOAL_DEFAULT_ON=true;
    public static final boolean RUN_DEFAULT_ON=false;

    /** Whether a fired reminder can actually be shown to the user. */
    public enum DeliveryState{
        READY,                 // will be shown
        PERMISSION_DENIED,     // Android 13+ POST_NOTIFICATIONS not granted
        NOTIFICATIONS_DISABLED,// notifications turned off for the app
        CHANNEL_BLOCKED        // user set the alerts channel to "none"
    }

    // Safe reads: a backup restore with wrong-typed values must not
    // crash scheduling (ClassCastException from SharedPreferences).
    private static boolean sBool(Context c,String k,boolean def){
        try{ return Prefs.sp(c).getBoolean(k,def); }
        catch(Exception e){ return def; }
    }
    private static int sInt(Context c,String k,int def){
        try{ return Prefs.sp(c).getInt(k,def); }
        catch(Exception e){ return def; }
    }
    public static boolean isOn(Context c,String kind){
        if("goal".equals(kind))
            return sBool(c,"rem_goal_on",GOAL_DEFAULT_ON);
        if("run".equals(kind))
            return sBool(c,"rem_run_on",RUN_DEFAULT_ON);
        return sBool(c,"rem_walk_on",WALK_DEFAULT_ON);
    }
    public static int hour(Context c,String kind){
        if("goal".equals(kind)) return sInt(c,"rem_goal_h",20);
        if("run".equals(kind)) return sInt(c,"rem_run_h",6);
        return sInt(c,"rem_walk_h",7);
    }
    public static int minute(Context c,String kind){
        if("goal".equals(kind)) return sInt(c,"rem_goal_m",0);
        if("run".equals(kind)) return sInt(c,"rem_run_m",30);
        return sInt(c,"rem_walk_m",0);
    }
    public static boolean anyOn(Context c){
        return isOn(c,"walk")||isOn(c,"goal")||isOn(c,"run")
            ||sBool(c,"water_reminder_on",false);
    }
    /** Water reminder: re-armed every ~2 hours inside 8:00 am–10:00 pm
     *  while the toggle is on; onReceive skips it once today's goal is
     *  met. One-shot alarms only (no repeating drift). */
    public static void scheduleWater(Context c){
        try{
            AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            Intent i=new Intent(c,Reminders.class);
            i.putExtra(EXTRA_KIND,"water");
            PendingIntent pi=PendingIntent.getBroadcast(c,104,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            if(!sBool(c,"water_reminder_on",false)){ am.cancel(pi); return; }
            // Persist next-fire so reopening the app does not keep
            // postponing the reminder forever.
            long savedNext=Prefs.sp(c).getLong("water_next_at",0);
            if(savedNext>System.currentTimeMillis()){
                try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,savedNext,pi); }
                catch(Exception ignored){}
                return;
            }
            Calendar cal=Calendar.getInstance();
            cal.add(Calendar.HOUR_OF_DAY,2);
            int h=cal.get(Calendar.HOUR_OF_DAY);
            if(h>=22||h<8){
                cal.add(Calendar.DAY_OF_YEAR,h>=22?1:0);
                cal.set(Calendar.HOUR_OF_DAY,8);
                cal.set(Calendar.MINUTE,0);
            }
            cal.set(Calendar.SECOND,0); cal.set(Calendar.MILLISECOND,0);
            Prefs.sp(c).edit().putLong("water_next_at",cal.getTimeInMillis()).apply();
            try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,cal.getTimeInMillis(),pi); }
            catch(Exception e){
                try{ am.setInexactRepeating(AlarmManager.RTC_WAKEUP,cal.getTimeInMillis(),
                        2*AlarmManager.INTERVAL_HOUR,pi); }catch(Exception ignored){}
            }
        }catch(Exception ignored){}
    }

    public static DeliveryState deliveryState(Context c){
        if(Build.VERSION.SDK_INT>=33
                &&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        !=PackageManager.PERMISSION_GRANTED)
            return DeliveryState.PERMISSION_DENIED;
        NotificationManager nm=(NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null) return DeliveryState.NOTIFICATIONS_DISABLED;
        if(!nm.areNotificationsEnabled())
            return DeliveryState.NOTIFICATIONS_DISABLED;
        NotificationChannel ch=nm.getNotificationChannel(StepService.CH_ALERT);
        if(ch!=null&&ch.getImportance()==NotificationManager.IMPORTANCE_NONE)
            return DeliveryState.CHANNEL_BLOCKED;
        return DeliveryState.READY;
    }
    public static boolean canDeliver(Context c){
        return deliveryState(c)==DeliveryState.READY;
    }
    /**
     * True when at least one reminder is on (the Goal reminder is, by
     * default) but it cannot be shown. The UI should surface this —
     * e.g. a warning row on the Reminders screen / Home that explains
     * and starts the contextual permission request — rather than
     * leaving the default-on reminder silently undeliverable.
     */
    public static boolean needsPermissionPrompt(Context c){
        return anyOn(c)&&!canDeliver(c);
    }
    /** User-facing explanation of a blocked state, or null if READY.
     *  Bangla/English follows the app language setting. */
    public static String deliveryWarning(Context c){
        boolean bn=Prefs.bn(c);
        switch(deliveryState(c)){
            case PERMISSION_DENIED:
                return bn?"⚠️ Reminder চালু আছে, কিন্তু Notification permission বন্ধ — "
                        +"Reminder ফোনে দেখা যাবে না। চালু করতে এখানে চাপুন।"
                        :"⚠️ Reminders are on, but the Notification permission is off — "
                        +"they cannot appear on your phone. Tap to enable.";
            case NOTIFICATIONS_DISABLED:
                return bn?"⚠️ এই অ্যাপের Notification বন্ধ আছে — Reminder দেখা যাবে না। "
                        +"Settings থেকে Notification চালু করুন।"
                        :"⚠️ Notifications are turned off for this app — reminders "
                        +"cannot appear. Turn them on in Settings.";
            case CHANNEL_BLOCKED:
                return bn?"⚠️ \"Goal & Badges\" Notification channel বন্ধ আছে — "
                        +"Reminder দেখা যাবে না। Settings থেকে চালু করুন।"
                        :"⚠️ The \"Goal & Badges\" notification channel is blocked — "
                        +"reminders cannot appear. Enable it in Settings.";
            default:
                return null;
        }
    }
    /** When the last reminder fired but could not be shown (0 = never),
     *  and which kind it was. Lets the UI say "last reminder was
     *  blocked" instead of the user guessing. */
    public static long lastBlockedAt(Context c){
        return Prefs.sp(c).getLong("rem_blocked_ts",0);
    }
    public static String lastBlockedKind(Context c){
        return Prefs.sp(c).getString("rem_blocked_kind","");
    }

    /** (Re)arm all reminders at their local wall-clock times. Called
     *  on boot, app update, timezone/clock change and app open, so a
     *  reminder always fires at the chosen local time. One kind
     *  failing must not block the others. */
    public static void scheduleAll(Context c){
        try{ schedule(c,"walk",101); }catch(Exception ignored){}
        try{ schedule(c,"goal",102); }catch(Exception ignored){}
        try{ schedule(c,"run",103); }catch(Exception ignored){}
        scheduleWater(c);
    }
    /** Next firing time (epoch ms) for a kind, or -1 if it is off.
     *  For showing "next reminder at 8:00 pm" in the UI. */
    public static long nextTriggerMillis(Context c,String kind){
        if(!isOn(c,kind)) return -1;
        return nextTrigger(hour(c,kind),minute(c,kind));
    }
    private static long nextTrigger(int hour,int minute){
        Calendar cal=Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY,Math.max(0,Math.min(23,hour)));
        cal.set(Calendar.MINUTE,Math.max(0,Math.min(59,minute)));
        cal.set(Calendar.SECOND,0);
        cal.set(Calendar.MILLISECOND,0);
        if(cal.getTimeInMillis()<=System.currentTimeMillis())
            cal.add(Calendar.DAY_OF_YEAR,1);
        return cal.getTimeInMillis();
    }
    private static void schedule(Context c,String kind,int req){
        AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
        if(am==null) return;
        Intent i=new Intent(c,Reminders.class);
        i.putExtra(EXTRA_KIND,kind);
        PendingIntent pi=PendingIntent.getBroadcast(c,req,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        if(!isOn(c,kind)){ am.cancel(pi); return; }
        // One-shot alarm for the next wall-clock time, re-armed for the
        // following day in onReceive. (A fixed 24h repeating interval
        // drifts off the chosen local time across DST/timezone changes.)
        // Scheduled even when notifications are blocked, so granting
        // permission later makes reminders work with no re-toggle.
        long trigger=nextTrigger(hour(c,kind),minute(c,kind));
        try{
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,trigger,pi);
        }catch(Exception e){
            try{
                am.setInexactRepeating(AlarmManager.RTC_WAKEUP,trigger,
                        AlarmManager.INTERVAL_DAY,pi);
            }catch(Exception ignored){}
        }
    }

    @Override public void onReceive(Context c,Intent i){
        String kind=i==null?null:i.getStringExtra(EXTRA_KIND);
        if(kind==null) kind="walk";
        // Re-arm tomorrow first, whatever happens below (goal already
        // met, notifications blocked, ...). No-op cancel if turned off.
        scheduleAll(c);
        if("water".equals(kind)){
            if(!sBool(c,"water_reminder_on",false)) return;
            boolean bnW=Prefs.bn(c);
            int ml=Db.get(c).waterMlOn(Db.today());
            int goal=HealthFeatures.waterGoalMl(c);
            if(ml>=goal) return; // goal done — no nagging
            String titleW=bnW?"💧 পানি খাওয়ার সময়":"💧 Time for water";
            String bodyW=bnW?("আজ "+ml+" ml পানি খেয়েছেন, Goal "+goal+" ml। এক গ্লাস পানি খেয়ে নিন।")
                             :("You have had "+ml+" ml of "+goal+" ml today. Have a glass of water.");
            Db.get(c).addNotif(titleW,bodyW);
            NotificationManager nmW=(NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nmW==null||!canDeliver(c)){
                Prefs.sp(c).edit()
                        .putLong("rem_blocked_ts",System.currentTimeMillis())
                        .putString("rem_blocked_kind",kind).apply();
                return;
            }
            nmW.createNotificationChannel(new NotificationChannel(
                    StepService.CH_ALERT,"Goal & Badges",
                    NotificationManager.IMPORTANCE_DEFAULT));
            Intent openW=new Intent(c,MainActivity.class);
            openW.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent piW=PendingIntent.getActivity(c,3,openW,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification nW=new Notification.Builder(c,StepService.CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_steps)
                    .setContentTitle(titleW).setContentText(bodyW)
                    .setStyle(new Notification.BigTextStyle().bigText(bodyW))
                    .setContentIntent(piW).setAutoCancel(true).build();
            try{ nmW.notify(14,nW); }catch(SecurityException e){
                Prefs.sp(c).edit()
                        .putLong("rem_blocked_ts",System.currentTimeMillis())
                        .putString("rem_blocked_kind",kind).apply();
            }
            return;
        }
        if(!isOn(c,kind)) return;
        // Clock/timezone moved backwards can re-fire today's alarm;
        // each kind fires at most once per local date.
        String firedKey="rem_fired_"+kind+"_date";
        String today=Db.today();
        try{
            if(today.equals(Prefs.sp(c).getString(firedKey,""))) return;
            Prefs.sp(c).edit().putString(firedKey,today).apply();
        }catch(Exception ignored){}
        boolean bn=Prefs.bn(c);
        int steps=Db.get(c).day(Db.today()).steps;
        int goal=Prefs.goal(c);
        String title,body;
        if("goal".equals(kind)){
            if(goal<=0||steps>=goal) return; // no goal set / already done
            title=bn?"🎯 Goal থেকে আর একটু বাকি":"🎯 Almost at your goal";
            body=bn?("আজ "+steps+" Steps হয়েছে, Goal "+goal+"। আর "+(goal-steps)+" Steps হাঁটলেই পূরণ হবে ইনশাআল্লাহ।")
                   :("You have "+steps+" of "+goal+" steps. Only "+(goal-steps)+" to go.");
        }else if("run".equals(kind)){
            title=bn?"🏃 দৌড়ের সময় হয়েছে":"🏃 Time for your run";
            body=bn?"আজকের Run শুরু করুন — আস্তে আস্তে Warm Up করে নিন।"
                   :"Start today's run — warm up gently first.";
        }else{
            title=bn?"👣 হাঁটার সময় হয়েছে":"👣 Time for a walk";
            body=bn?"একটু হেঁটে আসুন, শরীর ও মন দুটোই ভালো থাকবে।"
                   :"Take a short walk — good for body and mind.";
        }
        // Always keep the in-app record, even if the system
        // notification cannot be shown.
        Db.get(c).addNotif(title,body);
        NotificationManager nm=(NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null||!canDeliver(c)){
            Prefs.sp(c).edit()
                    .putLong("rem_blocked_ts",System.currentTimeMillis())
                    .putString("rem_blocked_kind",kind).apply();
            return;
        }
        nm.createNotificationChannel(new NotificationChannel(
                StepService.CH_ALERT,"Goal & Badges",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open=new Intent(c,MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(c,3,open,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(c,StepService.CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_steps)
                .setContentTitle(title).setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi).setAutoCancel(true).build();
        try{
            nm.notify("goal".equals(kind)?12:"run".equals(kind)?13:11,n);
        }catch(SecurityException e){
            Prefs.sp(c).edit()
                    .putLong("rem_blocked_ts",System.currentTimeMillis())
                    .putString("rem_blocked_kind",kind).apply();
        }
    }
}
