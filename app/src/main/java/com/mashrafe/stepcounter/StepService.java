package com.mashrafe.stepcounter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.ArrayDeque;
import java.util.Calendar;

public class StepService extends Service implements SensorEventListener {
    public static final String CH_LIVE="live_steps";
    public static final String CH_ALERT="alerts";
    private SensorManager sm;
    private boolean usingHardware=false;
    private final ArrayDeque<long[]> window=new ArrayDeque<>(); // [timeMs, steps]
    private long lastNotifAt=0; private int lastNotifSteps=-1;
    private int lastActiveMinute=-1;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String currentDate=Db.today();

    public static void start(Context c){
        Intent i=new Intent(c,StepService.class);
        if(Build.VERSION.SDK_INT>=26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public void onCreate(){
        super.onCreate();
        createChannels();
        startForeground(1,buildLiveNotification());
        sm=(SensorManager)getSystemService(SENSOR_SERVICE);
        Sensor step=sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        SharedPreferences sp=Prefs.sp(this);
        if(step!=null){
            usingHardware=true;
            // batching up to 60s latency saves battery; sensor keeps counting in hardware
            sm.registerListener(this,step,SensorManager.SENSOR_DELAY_NORMAL,60_000_000);
        }else{
            Sensor acc=sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if(acc!=null) sm.registerListener(this,acc,SensorManager.SENSOR_DELAY_GAME);
        }
        sp.edit().putBoolean("sensor_hardware",usingHardware)
                .putString("sensor_name", step!=null?step.getName():"Accelerometer (fallback)").apply();
        scheduleMidnightCheck();
    }

    @Override public int onStartCommand(Intent i,int flags,int startId){
        updateLiveNotification(true);
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent i){ return null; }
    @Override public void onDestroy(){
        if(sm!=null) sm.unregisterListener(this);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void scheduleMidnightCheck(){
        handler.postDelayed(new Runnable(){
            @Override public void run(){
                String t=Db.today();
                if(!t.equals(currentDate)){
                    currentDate=t; lastActiveMinute=-1;
                    updateLiveNotification(true);
                    StepWidget.updateAll(StepService.this);
                }
                scheduleMidnightCheck();
            }
        },60_000);
    }

    // ---------- sensor ----------
    private float lastMag=0; private long lastAccelStepAt=0;
    @Override public void onSensorChanged(SensorEvent e){
        if(e.sensor.getType()==Sensor.TYPE_STEP_COUNTER){
            long raw=(long)e.values[0];
            SharedPreferences sp=Prefs.sp(this);
            long lastRaw=sp.getLong("last_raw",-1);
            sp.edit().putLong("last_raw",raw).apply();
            if(lastRaw<0) return; // first baseline
            long delta = raw>=lastRaw ? raw-lastRaw : raw; // reboot: counter resets
            if(delta>0 && delta<100000) onSteps((int)delta);
        }else if(e.sensor.getType()==Sensor.TYPE_ACCELEROMETER){
            float x=e.values[0],y=e.values[1],z=e.values[2];
            float mag=(float)Math.sqrt(x*x+y*y+z*z);
            long now=System.currentTimeMillis();
            // simple peak detection over gravity
            if(mag>13.5f && lastMag<=13.5f && now-lastAccelStepAt>280){
                lastAccelStepAt=now; onSteps(1);
            }
            lastMag=mag;
        }
    }
    @Override public void onAccuracyChanged(Sensor s,int a){}

    private void onSteps(int delta){
        if(Prefs.paused(this)) return;
        long now=System.currentTimeMillis();
        // cadence over last 60s
        window.addLast(new long[]{now,delta});
        while(!window.isEmpty() && now-window.peekFirst()[0]>60_000) window.pollFirst();
        long sum=0; for(long[] w:window) sum+=w[1];
        long spanMs = window.isEmpty()?0:now-window.peekFirst()[0];
        double cadence = spanMs>3000 ? sum*60000.0/spanMs : sum; // steps/min approx
        if(cadence>220 && spanMs>10000){
            // implausible sustained cadence: vehicle vibration, ignore
            return;
        }
        boolean running = cadence>=130;
        String date=Db.today();
        if(!date.equals(currentDate)){ currentDate=date; lastActiveMinute=-1; }
        Calendar cal=Calendar.getInstance();
        int hour=cal.get(Calendar.HOUR_OF_DAY);
        int minuteOfDay=hour*60+cal.get(Calendar.MINUTE);
        boolean newMinute = minuteOfDay!=lastActiveMinute;
        if(newMinute) lastActiveMinute=minuteOfDay;
        int total=Db.get(this).addSteps(date,delta,running,hour,newMinute);
        Prefs.sp(this).edit().putFloat("last_cadence",(float)cadence).apply();
        checkGoal(date,total);
        updateLiveNotification(false);
        if(now-lastNotifAt>30_000) StepWidget.updateAll(this);
    }

    private void checkGoal(String date,int total){
        SharedPreferences sp=Prefs.sp(this);
        int goal=Prefs.goal(this);
        if(total>=goal && !date.equals(sp.getString("goal_done_date",""))){
            sp.edit().putString("goal_done_date",date).apply();
            boolean bn=Prefs.bn(this);
            String title=bn?"🎉 Goal পূরণ হয়েছে!":"🎉 Goal reached!";
            String body=bn?("আজ "+total+" Steps হয়ে গেছে। আলহামদুলিল্লাহ!"):("You reached "+total+" steps today.");
            Db.get(this).addNotif(title,body);
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            Notification n=new Notification.Builder(this,CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_steps)
                    .setContentTitle(title).setContentText(body)
                    .setContentIntent(openAppIntent())
                    .setAutoCancel(true).build();
            nm.notify(2,n);
            Vibrator v=(Vibrator)getSystemService(VIBRATOR_SERVICE);
            if(v!=null){
                if(Build.VERSION.SDK_INT>=26)
                    v.vibrate(VibrationEffect.createWaveform(new long[]{0,250,120,250},-1));
                else v.vibrate(400);
            }
        }
    }

    // ---------- notifications ----------
    private void createChannels(){
        NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel live=new NotificationChannel(CH_LIVE,"Live Steps",NotificationManager.IMPORTANCE_LOW);
        live.setShowBadge(false);
        nm.createNotificationChannel(live);
        NotificationChannel alert=new NotificationChannel(CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(alert);
    }
    private PendingIntent openAppIntent(){
        Intent i=new Intent(this,MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this,0,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification buildLiveNotification(){
        int steps=Db.get(this).day(Db.today()).steps;
        int goal=Prefs.goal(this);
        boolean bn=Prefs.bn(this);
        String text=steps+" / "+goal+" Steps"+(Prefs.paused(this)?(bn?" • বন্ধ আছে":" • Paused"):"");
        return new Notification.Builder(this,CH_LIVE)
                .setSmallIcon(R.drawable.ic_stat_steps)
                .setContentTitle("My Step Counter")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent())
                .build();
    }
    private void updateLiveNotification(boolean force){
        if(!Prefs.liveNotif(this)){
            // foreground service still needs a notification; keep it minimal via startForeground one
            if(force) startForeground(1,buildLiveNotification());
            return;
        }
        long now=System.currentTimeMillis();
        int steps=Db.get(this).day(Db.today()).steps;
        if(!force && now-lastNotifAt<15_000 && Math.abs(steps-lastNotifSteps)<50) return;
        lastNotifAt=now; lastNotifSteps=steps;
        NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        nm.notify(1,buildLiveNotification());
    }
}
