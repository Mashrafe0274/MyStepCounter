package com.mashrafe.stepcounter;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.Calendar;

/** Local walk/goal reminders via inexact daily alarms. Fully offline. */
public class Reminders extends BroadcastReceiver {
    public static final String EXTRA_KIND="kind";

    public static void scheduleAll(Context c){
        schedule(c,"walk",Prefs.sp(c).getBoolean("rem_walk_on",false),
                Prefs.sp(c).getInt("rem_walk_h",7),Prefs.sp(c).getInt("rem_walk_m",0),101);
        schedule(c,"goal",Prefs.sp(c).getBoolean("rem_goal_on",true),
                Prefs.sp(c).getInt("rem_goal_h",20),Prefs.sp(c).getInt("rem_goal_m",0),102);
        schedule(c,"run",Prefs.sp(c).getBoolean("rem_run_on",false),
                Prefs.sp(c).getInt("rem_run_h",6),Prefs.sp(c).getInt("rem_run_m",30),103);
    }
    private static void schedule(Context c,String kind,boolean on,int hour,int minute,int req){
        AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
        Intent i=new Intent(c,Reminders.class);
        i.putExtra(EXTRA_KIND,kind);
        PendingIntent pi=PendingIntent.getBroadcast(c,req,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        if(am==null) return;
        if(!on){ am.cancel(pi); return; }
        Calendar cal=Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY,hour);
        cal.set(Calendar.MINUTE,minute);
        cal.set(Calendar.SECOND,0);
        if(cal.getTimeInMillis()<=System.currentTimeMillis())
            cal.add(Calendar.DAY_OF_YEAR,1);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP,cal.getTimeInMillis(),
                AlarmManager.INTERVAL_DAY,pi);
    }

    @Override public void onReceive(Context c,Intent i){
        String kind=i.getStringExtra(EXTRA_KIND);
        boolean bn=Prefs.bn(c);
        int steps=Db.get(c).day(Db.today()).steps;
        int goal=Prefs.goal(c);
        String title,body;
        if("goal".equals(kind)){
            if(steps>=goal) return; // already done, don't nag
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
        NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(
                StepService.CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT));
        Intent open=new Intent(c,MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(c,3,open,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification n=new Notification.Builder(c,StepService.CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_steps)
                .setContentTitle(title).setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi).setAutoCancel(true).build();
        nm.notify("goal".equals(kind)?12:"run".equals(kind)?13:11,n);
        Db.get(c).addNotif(title,body);
    }
}
