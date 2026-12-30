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
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.Manifest;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

public class StepService extends Service implements SensorEventListener {
    public static final String CH_LIVE="live_steps";
    public static final String CH_ALERT="alerts";
    private SensorManager sm;
    private boolean usingHardware=false;
    private long lastNotifAt=0; private int lastNotifSteps=-1;
    private long lastWidgetAt=0;
    private long lastBadgeCheckAt=0;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String currentDate=Db.today();
    private static volatile boolean running=false;

    // Cadence estimation state (event-time based, see onSteps).
    private double emaCadence=0;          // smoothed steps/min, 0 = unknown
    private boolean runningState=false;   // hysteresis walk/run classification
    private long prevStepEventMs=0;       // wall time of previous step event

    // ---------- enable / permission gate ----------
    /** Counting runs ONLY when the user explicitly enabled it AND the
     *  ACTIVITY_RECOGNITION permission (API 29+) is granted. */
    public static boolean isEnabled(Context c){ return Prefs.isCountingEnabled(c); }
    public static boolean hasPermission(Context c){ return Prefs.hasActivityPermission(c); }
    public static boolean canCount(Context c){ return isEnabled(c) && hasPermission(c); }
    public static boolean isRunning(){ return running; }

    /** Turn counting on/off. MainActivity.enableCounting() must call
     *  setEnabled(this,true) once permission is granted (and after the
     *  permission result), and any "turn counting off" UI must call
     *  setEnabled(this,false) instead of only flipping "paused".
     *  Enabling after being off re-baselines the hardware counter so steps
     *  taken while counting was off are NOT suddenly added. */
    public static void setEnabled(Context c,boolean on){
        boolean was=Prefs.isCountingEnabled(c);
        Prefs.setCountingEnabled(c,on);
        if(on){
            if(!was) Prefs.sp(c).edit().putBoolean("baseline_pending",true).apply();
            startIfEnabled(c);
        }else{
            Prefs.clearCadence(c);
            try{ c.stopService(new Intent(c,StepService.class)); }catch(Exception ignored){}
        }
    }

    /** Start the service only if enabled + permitted. Returns whether a
     *  start was issued. Safe to call from onCreate/onResume/boot: it is a
     *  no-op (no counting, no live notification) while counting is off. */
    public static boolean startIfEnabled(Context c){
        if(!Prefs.isCountingEnabled(c)) return false;
        if(!Prefs.hasActivityPermission(c)){
            // Remember the permission was missing so that when it is granted
            // again we re-baseline instead of counting the revoked period.
            Prefs.sp(c).edit().putBoolean("perm_missing_seen",true).apply();
            return false;
        }
        SharedPreferences sp=Prefs.sp(c);
        if(sp.getBoolean("perm_missing_seen",false)){
            sp.edit().putBoolean("perm_missing_seen",false)
                     .putBoolean("baseline_pending",true).apply();
        }
        try{
            Intent i=new Intent(c,StepService.class);
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(i); else c.startService(i);
            return true;
        }catch(Exception e){ return false; }
    }

    /** Kept for existing callers; now gated by enabled + permission. */
    public static void start(Context c){ startIfEnabled(c); }

    public static void refreshNotification(Context c){
        if(!canCount(c)) return; // never resurrect the service/notification
        try{
            Intent i=new Intent(c,StepService.class);
            i.putExtra("refresh",true);
            if(android.os.Build.VERSION.SDK_INT>=26) c.startForegroundService(i);
            else c.startService(i);
        }catch(Exception ignored){}
    }

    @Override public void onCreate(){
        super.onCreate();
        running=true;
        createChannels();
        if(!canCount(this)){ guardStop(); return; }
        startForeground(1,buildLiveNotification());
        sm=(SensorManager)getSystemService(SENSOR_SERVICE);
        Sensor step=sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        SharedPreferences sp=Prefs.sp(this);
        if(step!=null){
            usingHardware=true;
            // Batching up to 60s latency saves battery; the hardware counter
            // keeps counting. Events keep their original timestamps, and
            // onSteps() uses event time (not delivery time) for cadence,
            // date/hour attribution and active-time estimation.
            sm.registerListener(this,step,SensorManager.SENSOR_DELAY_NORMAL,60_000_000);
        }else{
            Sensor acc=sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if(acc!=null) sm.registerListener(this,acc,SensorManager.SENSOR_DELAY_GAME);
        }
        startGpsIfEnabled();
        Sensor pressure=sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
        if(pressure!=null) sm.registerListener(this,pressure,SensorManager.SENSOR_DELAY_NORMAL);
        sp.edit().putBoolean("has_barometer",pressure!=null)
                .putBoolean("sensor_hardware",usingHardware)
                .putString("sensor_name", step!=null?step.getName():"Accelerometer (fallback)").apply();
        scheduleTick();
    }

    /** Started while disabled/unpermitted (race with a toggle or a revoked
     *  permission). A foreground service must call startForeground() promptly
     *  or the system crashes the app, so post the minimal notification and
     *  remove it + stop immediately: no counting, no lingering notification. */
    private void guardStop(){
        try{ startForeground(1,buildLiveNotification()); }catch(Exception ignored){}
        try{ stopForeground(true); }catch(Exception ignored){}
        if(Prefs.isCountingEnabled(this)&&!Prefs.hasActivityPermission(this))
            Prefs.sp(this).edit().putBoolean("perm_missing_seen",true).apply();
        Prefs.clearCadence(this);
        running=false;
        stopSelf();
    }

    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(!canCount(this)){ guardStop(); return START_NOT_STICKY; }
        startGpsIfEnabled();
        startForeground(1,buildLiveNotification());
        updateLiveNotification(true);
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent i){ return null; }
    @Override public void onDestroy(){
        running=false;
        if(sm!=null) sm.unregisterListener(this);
        if(lm!=null){ try{ lm.removeUpdates(gpsListener); }catch(Exception ignored){} }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 30 s housekeeping: midnight rollover, cadence expiry, and stopping
     *  if counting was disabled or the permission was revoked mid-run. */
    private void scheduleTick(){
        handler.postDelayed(new Runnable(){
            @Override public void run(){
                if(!canCount(StepService.this)){ guardStop(); return; }
                String t=Db.today();
                if(!t.equals(currentDate)){
                    currentDate=t;
                    updateLiveNotification(true);
                    StepWidget.updateAll(StepService.this);
                }
                // Speed/cadence must expire when the user stops walking,
                // even if no new sensor event ever arrives.
                SharedPreferences sp=Prefs.sp(StepService.this);
                long cadAt=sp.getLong("last_cadence_at",0);
                if(Prefs.paused(StepService.this)){
                    // If the service is killed while paused, the next start
                    // must re-baseline so paused-period steps are not added
                    // when the user resumes.
                    sp.edit().putBoolean("baseline_pending",true).apply();
                    Prefs.clearCadence(StepService.this);
                    emaCadence=0; runningState=false;
                }else if(cadAt>0 && System.currentTimeMillis()-cadAt>Prefs.CADENCE_TTL_MS
                            && sp.getFloat("last_cadence",0f)>0){
                    Prefs.clearCadence(StepService.this);
                    emaCadence=0; runningState=false;
                }
                scheduleTick();
            }
        },30_000);
    }

    // ---------- sensor ----------
    private float lastMag=0; private long lastAccelStepAt=0;
    private float lastAltitude=Float.NaN;

    /** SensorEvent.timestamp is nanoseconds since boot; convert to wall time
     *  so batched events are judged by when the steps happened, not by when
     *  the batch was delivered. */
    private static long eventWallMs(SensorEvent e){
        long now=System.currentTimeMillis();
        if(e.timestamp<=0) return now;
        long ageMs=(SystemClock.elapsedRealtimeNanos()-e.timestamp)/1_000_000L;
        if(ageMs<0) return now;
        if(ageMs>7L*24*3600*1000) return now; // implausible clock, don't back-date
        return now-ageMs;
    }

    @Override public void onSensorChanged(SensorEvent e){
        if(e.sensor.getType()==Sensor.TYPE_PRESSURE){
            float alt=SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE,e.values[0]);
            SharedPreferences sp=Prefs.sp(this);
            if(sessionActive()&&!Float.isNaN(lastAltitude)){
                float gain=alt-lastAltitude;
                if(gain>0.5f&&gain<20f)
                    sp.edit().putFloat("session_elev_gain",
                            sp.getFloat("session_elev_gain",0)+gain).apply();
            }
            lastAltitude=alt;
            return;
        }
        long eventMs=eventWallMs(e);
        if(e.sensor.getType()==Sensor.TYPE_STEP_COUNTER){
            long raw=(long)e.values[0];
            SharedPreferences sp=Prefs.sp(this);
            long lastRaw=sp.getLong("last_raw",-1);
            boolean baseline=sp.getBoolean("baseline_pending",false);
            sp.edit().putLong("last_raw",raw)
                     .putBoolean("baseline_pending",false).apply();
            if(lastRaw<0||baseline){
                // First reading / just (re-)enabled: baseline only, so steps
                // from before counting was on are never added.
                prevStepEventMs=eventMs;
                return;
            }
            boolean rebooted=raw<lastRaw;
            long delta = rebooted ? raw : raw-lastRaw; // counter resets on reboot
            if(rebooted) prevStepEventMs=0; // span across reboot is meaningless
            if(delta>0 && delta<100000) onSteps((int)delta,eventMs);
            else if(delta>=100000) prevStepEventMs=eventMs; // glitch: re-baseline span
        }else if(e.sensor.getType()==Sensor.TYPE_ACCELEROMETER){
            float x=e.values[0],y=e.values[1],z=e.values[2];
            float mag=(float)Math.sqrt(x*x+y*y+z*z);
            if(mag>13.5f && lastMag<=13.5f && eventMs-lastAccelStepAt>280){
                lastAccelStepAt=eventMs; onSteps(1,eventMs);
            }
            lastMag=mag;
        }
    }
    @Override public void onAccuracyChanged(Sensor s,int a){}

    /** Cadence/active-time estimation from event time.
     *
     *  A batched delivery can carry many steps at once; that must not look
     *  like vehicle shake. What matters is the per-step interval over the
     *  span since the previous step event:
     *   - interval 240 ms..2 s/step (30..250 spm): plausible, measured
     *     cadence = steps/span, all steps accepted.
     *   - interval < 240 ms sustained over >=10 s: faster than a human can
     *     sustain; accept only the physically possible number of steps
     *     (span/240 ms) instead of discarding the whole batch.
     *   - interval < 240 ms in a short burst: timestamp coalescing/jitter;
     *     accept all steps, cap cadence at 220 spm for classification.
     *   - interval > 2 s/step: a new bout after idle; cadence unknown, so
     *     fall back toward walking instead of dragging cadence to ~0.
     *  Cadence is EMA-smoothed (weight grows with batch size) and walk/run
     *  uses hysteresis (enter run >=135 spm, leave <125 spm) so a borderline
     *  pace does not flip-flop between walk/run every event.
     *  Active seconds are estimated as steps*60/cadence (capped by the span),
     *  so 1 step is ~0.6 s, not a full minute. */
    private void onSteps(int delta,long eventMs){
        if(delta<=0) return;
        if(Prefs.paused(this)||!canCount(this)){
            // Paused/disabled steps are discarded (last_raw already advanced
            // for the hardware counter), and cadence must not linger.
            prevStepEventMs=eventMs;
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false;
            return;
        }
        long spanMs=prevStepEventMs>0?eventMs-prevStepEventMs:-1;
        int accepted=delta;
        boolean measuredValid=false;
        double measured=0;
        if(spanMs>0){
            double intervalPerStep=spanMs/(double)delta;
            if(intervalPerStep>=240 && intervalPerStep<=2000){
                measured=60000.0/intervalPerStep;
                measuredValid=true;
            }else if(intervalPerStep<240){
                if(spanMs>=10_000 && delta>=20){
                    accepted=Math.max(1,(int)(spanMs/240));
                    measured=220; measuredValid=true;
                }else{
                    measured=220; measuredValid=delta>=3;
                }
            }
            // intervalPerStep>2000: new bout, no cadence measurement.
        }
        if(measuredValid){
            if(emaCadence<=0||spanMs>120_000) emaCadence=measured;
            else{
                double alpha=Math.min(0.8,delta/(delta+5.0));
                emaCadence+=alpha*(measured-emaCadence);
            }
        }else if(spanMs>30_000||emaCadence<=0){
            // Resuming after a stop: don't keep classifying by the old pace.
            emaCadence=emaCadence>0?Math.min(emaCadence,110):100;
        }
        double cadence=Math.max(30,Math.min(220,emaCadence));
        if(runningState&&cadence<125) runningState=false;
        else if(!runningState&&cadence>=135) runningState=true;

        double activeSec=accepted*60.0/cadence;
        if(measuredValid&&spanMs>0) activeSec=Math.min(activeSec,spanMs/1000.0);
        activeSec=Math.min(activeSec,accepted*2.0);

        int goal=Prefs.goal(this);
        Db db=Db.get(this);
        if(measuredValid&&spanMs>0&&delta>1&&accepted>1){
            // Split a batch that spans hour/midnight boundaries across the
            // hours/days the steps actually happened in, proportional to time.
            long segStart=prevStepEventMs;
            int assigned=0; double assignedSec=0;
            while(segStart<eventMs){
                Calendar c=Calendar.getInstance(); c.setTimeInMillis(segStart);
                c.set(Calendar.MINUTE,0); c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0);
                long nextHour=c.getTimeInMillis()+3600_000L;
                long segEnd=Math.min(nextHour,eventMs);
                boolean last=segEnd>=eventMs;
                int segSteps=last?accepted-assigned
                        :(int)Math.round(accepted*(segEnd-segStart)/(double)spanMs);
                segSteps=Math.max(0,Math.min(segSteps,accepted-assigned));
                double segSec=last?activeSec-assignedSec
                        :activeSec*(segEnd-segStart)/(double)spanMs;
                if(segSteps>0){
                    Calendar sc=Calendar.getInstance();
                    sc.setTimeInMillis(segStart+1);
                    String date=Db.fmt(sc.getTime());
                    int total=db.addSteps(date,segSteps,runningState,
                            sc.get(Calendar.HOUR_OF_DAY),segSec,goal);
                    checkGoal(date,total);
                }
                assigned+=segSteps; assignedSec+=segSec;
                segStart=segEnd;
            }
        }else{
            Calendar sc=Calendar.getInstance(); sc.setTimeInMillis(eventMs);
            String date=Db.fmt(sc.getTime());
            int total=db.addSteps(date,accepted,runningState,
                    sc.get(Calendar.HOUR_OF_DAY),activeSec,goal);
            checkGoal(date,total);
        }
        prevStepEventMs=eventMs;
        currentDate=Db.today();
        // Timestamped cadence: Prefs.currentCadence() expires it, and the
        // tick clears it, so Speed never shows a finished walk forever.
        Prefs.sp(this).edit().putFloat("last_cadence",(float)cadence)
                .putLong("last_cadence_at",eventMs).apply();
        long now=System.currentTimeMillis();
        if(now-lastBadgeCheckAt>60_000){ lastBadgeCheckAt=now; checkBadges(this); }
        updateLiveNotification(false);
        StepWidget.updateAll(this); // widget throttles itself (15s + trailing)
    }

    private void checkGoal(String date,int total){
        SharedPreferences sp=Prefs.sp(this);
        Db db=Db.get(this);
        int goal=db.goalForDay(date,Prefs.goal(this));
        if(goal>0&&total>=goal&&!date.equals(sp.getString("goal_done_date",""))){
            sp.edit().putString("goal_done_date",date).apply();
            checkBadges(this);
            // A batched event can complete yesterday's goal after midnight;
            // latch it in Db (addSteps already did) but don't announce
            // "today's goal" for a past day.
            if(!date.equals(Db.today())) return;
            boolean bn=Prefs.bn(this);
            String title=bn?"🎉 Goal পূরণ হয়েছে!":"🎉 Goal reached!";
            String body=bn?("আজ "+total+" Steps হয়ে গেছে। আলহামদুলিল্লাহ!"):("You reached "+total+" steps today.");
            db.addNotif(title,body);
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

    // ---------- badge earned notification ----------
    // Badge definitions live in Db.earnedBadgeIds(); MainActivity.badges()
    // only renders them. This diffs earned vs already-notified so a badge
    // earned while the app is closed still notifies. The first ever check
    // seeds the notified set silently (no spam for badges earned long ago).
    // MainActivity may also call this after a backup restore.
    public static void checkBadges(Context c){
        try{
            SharedPreferences sp=Prefs.sp(c);
            Set<String> earned=Db.get(c).earnedBadgeIds(Prefs.goal(c));
            if(!sp.contains("badges_notified")){
                sp.edit().putString("badges_notified",String.join(",",earned)).apply();
                return;
            }
            Set<String> notified=new HashSet<>();
            String saved=sp.getString("badges_notified","");
            if(saved!=null&&!saved.isEmpty())
                for(String s:saved.split(",")) notified.add(s);
            boolean bn=Prefs.bn(c);
            for(String id:earned){
                if(notified.contains(id)) continue;
                notified.add(id);
                String name=badgeName(id,bn);
                String title=bn?"🏅 নতুন Badge অর্জন হয়েছে!":"🏅 New badge earned!";
                String body=bn?(name+" — আলহামদুলিল্লাহ!"):(name+" — well done!");
                Db.get(c).addNotif(title,body);
                NotificationManager nm=(NotificationManager)c.getSystemService(NOTIFICATION_SERVICE);
                if(nm!=null){
                    nm.createNotificationChannel(new NotificationChannel(
                            CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT));
                    Intent i=new Intent(c,MainActivity.class);
                    i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    PendingIntent pi=PendingIntent.getActivity(c,3,i,
                            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                    nm.notify(100+Math.abs(id.hashCode()%50),
                            new Notification.Builder(c,CH_ALERT)
                                    .setSmallIcon(R.drawable.ic_stat_steps)
                                    .setContentTitle(title).setContentText(body)
                                    .setContentIntent(pi).setAutoCancel(true).build());
                }
            }
            sp.edit().putString("badges_notified",String.join(",",notified)).apply();
        }catch(Exception ignored){}
    }
    private static String badgeName(String id,boolean bn){
        switch(id){
            case Db.BADGE_FIRST_GOAL: return bn?"🎯 প্রথম Goal পূরণ":"🎯 First Goal";
            case Db.BADGE_DAY_20K: return bn?"🔥 একদিনে ২০,০০০ Steps":"🔥 20,000 Steps in a Day";
            case Db.BADGE_TOTAL_100K: return bn?"👣 মোট ১,০০,০০০ Steps":"👣 100,000 Total Steps";
            case Db.BADGE_TOTAL_1M: return bn?"🏆 মোট ১০,০০,০০০ Steps":"🏆 1,000,000 Total Steps";
            case Db.BADGE_STREAK_7: return bn?"📅 ৭ দিনের Streak":"📅 7-Day Streak";
            case Db.BADGE_STREAK_30: return bn?"👑 ৩০ দিনের Streak":"👑 30-Day Streak";
            default: return id;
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
        boolean bn=Prefs.bn(this);
        Notification.Builder b=new Notification.Builder(this,CH_LIVE)
                .setSmallIcon(R.drawable.ic_stat_steps)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent());
        if(!Prefs.liveNotif(this)||!canCount(this)){
            // Foreground service must show something; with the live
            // notification off (or in the guard-stop race) keep it minimal:
            // no steps, no distance.
            b.setContentTitle("My Step Counter");
            b.setContentText(Prefs.paused(this)
                    ?(bn?"Step গোনা বন্ধ আছে":"Counting paused")
                    :(bn?"Step গোনা চলছে":"Counting steps"));
            return b.build();
        }
        int steps=Db.get(this).day(Db.today()).steps;
        int goal=Prefs.goal(this);
        SharedPreferences sp=Prefs.sp(this);
        String activeKind=sp.getLong("run_start_ts",0)>0?"run"
                :(sp.getLong("walk_start_ts",0)>0?"walk":null);
        // Distance is omitted entirely while height is unset (no fake value).
        String distSuffix=Prefs.hasDistanceEstimate(this)
                ?" • "+Prefs.formatDistance(this,activeKind!=null
                    ?Math.max(0,steps-sp.getInt(activeKind+"_start_steps",0)):steps):"";
        if(activeKind!=null){
            boolean paused=sp.getLong(activeKind+"_pause_start",0)>0;
            int sessionSteps=Math.max(0,steps-sp.getInt(activeKind+"_start_steps",0));
            b.setContentTitle(activeKind.equals("run")?"🏃 Running":"🚶 Walking");
            b.setContentText(sessionSteps+" Steps"+distSuffix
                    +(paused?(bn?" • বিরতি":" • Paused"):""));
            Intent act=new Intent(this,RunActionReceiver.class);
            act.setAction(paused?"com.mashrafe.stepcounter.RESUME_SESSION"
                    :"com.mashrafe.stepcounter.PAUSE_SESSION");
            PendingIntent pi=PendingIntent.getBroadcast(this,paused?22:21,act,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null,
                    paused?(bn?"▶️ আবার শুরু":"▶️ Resume"):(bn?"⏸️ বিরতি":"⏸️ Pause"),pi).build());
        }else{
            b.setContentTitle("My Step Counter");
            b.setContentText((goal>0?steps+" / "+goal+" Steps":steps+" Steps")+distSuffix
                    +(Prefs.paused(this)?(bn?" • বন্ধ আছে":" • Paused"):""));
        }
        return b.build();
    }
    private void updateLiveNotification(boolean force){
        if(!canCount(this)) return;
        if(!Prefs.liveNotif(this)){
            // Keep only the minimal foreground notification; refresh it on
            // force (start/pause/midnight) but never push live step updates.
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

    // ---------- GPS route (opt-in, off by default) ----------
    private LocationManager lm;
    private Location lastGpsLoc;
    boolean sessionActive(){
        SharedPreferences sp=Prefs.sp(this);
        return sp.getLong("run_start_ts",0)>0||sp.getLong("walk_start_ts",0)>0;
    }
    private void startGpsIfEnabled(){
        if(!canCount(this)) return;
        SharedPreferences sp=Prefs.sp(this);
        if(!sp.getBoolean("gps_enabled",false)) return;
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                !=PackageManager.PERMISSION_GRANTED) return;
        try{
            lm=(LocationManager)getSystemService(LOCATION_SERVICE);
            if(lm!=null&&lm.isProviderEnabled(LocationManager.GPS_PROVIDER)){
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,5000,5f,gpsListener);
            }
        }catch(Exception ignored){}
    }
    private final LocationListener gpsListener=new LocationListener(){
        @Override public void onLocationChanged(Location loc){
            SharedPreferences sp=Prefs.sp(StepService.this);
            sp.edit().putFloat("wx_lat",(float)loc.getLatitude())
                    .putFloat("wx_lon",(float)loc.getLongitude()).apply();
            if(!sessionActive()){ lastGpsLoc=loc; return; }
            if(lastGpsLoc!=null){
                float d=lastGpsLoc.distanceTo(loc);
                if(d>=3&&d<200){
                    sp.edit().putFloat("session_gps_m",sp.getFloat("session_gps_m",0)+d).apply();
                }
            }
            lastGpsLoc=loc;
            String route=sp.getString("session_route","");
            String point=loc.getLatitude()+","+loc.getLongitude()+","+System.currentTimeMillis();
            route=route.isEmpty()?point:route+";"+point;
            if(route.length()>200000) route=route.substring(route.length()-200000);
            sp.edit().putString("session_route",route).apply();
        }
        @Override public void onStatusChanged(String p,int st,Bundle b){}
        @Override public void onProviderEnabled(String p){}
        @Override public void onProviderDisabled(String p){}
    };
}
