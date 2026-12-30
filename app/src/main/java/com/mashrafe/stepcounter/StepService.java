package com.mashrafe.stepcounter;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.Manifest;
import android.speech.tts.TextToSpeech;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Step counting foreground service.
 *
 * GPS RULE (strict): location updates are requested ONLY while all of
 * these hold — gps_enabled is on, a run/walk session is active, that
 * session is not paused, counting is not globally paused, and location
 * permission is granted. Turning GPS off, pausing, or ending the
 * session removes updates immediately (see syncGps(); the 1 s/5 s tick
 * re-checks as a safety net, and the location callback itself refuses
 * to accrue distance/route outside an unpaused session).
 *
 * MainActivity hooks (exact calls are documented in the change report):
 *   StepService.onGpsSettingChanged(this)   after toggling gps_enabled
 *   StepService.onSessionChanged(this)      after start/stop/pause/resume
 *   StepService.scheduleCountdownStart(this, kind, 3)
 *   StepService.cancelCountdown(this)
 *   StepService.pauseSession(this, kind) / resumeSession(this, kind)
 * The existing refreshNotification() calls also re-sync GPS/session
 * state via onStartCommand, so behaviour is correct even before
 * MainActivity adopts the new hooks.
 */
public class StepService extends Service implements SensorEventListener {
    public static final String CH_LIVE="live_steps";
    public static final String CH_ALERT="alerts";
    public static final String ACTION_SYNC_GPS=
            "com.mashrafe.stepcounter.SYNC_GPS";
    public static final String ACTION_SESSION_CHANGED=
            "com.mashrafe.stepcounter.SESSION_CHANGED";
    public static final String ACTION_COUNTDOWN=
            "com.mashrafe.stepcounter.COUNTDOWN";
    public static final String ACTION_SESSION_WAKE=
            "com.mashrafe.stepcounter.SESSION_WAKE";

    private SensorManager sm;
    private boolean usingHardware=false;
    // Instant counting: TYPE_STEP_DETECTOR fires per footstep with low
    // latency; TYPE_STEP_COUNTER is the authoritative total. Detector
    // steps are counted immediately and remembered in pendingDetector
    // (persisted, so a service kill cannot double-count them); when a
    // counter event arrives, its delta first "pays back" pendingDetector
    // and only the excess (steps the detector missed) is added.
    private long pendingDetector=0;
    private long lastCounterElapsedMs=0;
    // v2.1 accuracy fix: detector steps are PROVISIONAL. Google's docs:
    // TYPE_STEP_DETECTOR has lower accuracy / more false positives than
    // TYPE_STEP_COUNTER, which does extra processing to eliminate them.
    // v2.0 only prevented double-counting, so every detector false
    // positive stayed in the total forever (user: few steps walked,
    // count much higher). Now each provisional step is queued with its
    // time; a counter delta confirms the oldest ones, and any step the
    // counter has not confirmed within CONFIRM_WINDOW_MS is subtracted
    // back out. The counter is the source of truth; the detector only
    // makes the display instant. Pending is also capped and debounced,
    // so the displayed total can run ahead of the truth by at most
    // MAX_PENDING steps, and only briefly.
    private static final long CONFIRM_WINDOW_MS=15_000;
    private static final int MAX_PENDING=8;
    private static final long DETECTOR_MIN_INTERVAL_MS=280; // <=214/min
    private final ArrayDeque<long[]> pendingQueue=new ArrayDeque<>(); // {eventMs,hour,running}
    private long lastDetectorElapsedMs=0;

    private void persistPending(SharedPreferences.Editor ed){
        StringBuilder sb=new StringBuilder();
        for(long[] q:pendingQueue){
            if(sb.length()>0) sb.append(';');
            sb.append(q[0]).append(':').append(q[1]).append(':').append(q[2]);
        }
        ed.putLong("pending_detector",pendingQueue.size())
          .putString("pending_queue",sb.toString());
        pendingDetector=pendingQueue.size();
    }
    /** Remove provisional steps the counter never confirmed. */
    private void expirePending(long nowMs){
        boolean changed=false;
        while(!pendingQueue.isEmpty()
                && nowMs-pendingQueue.peekFirst()[0]>CONFIRM_WINDOW_MS){
            long[] q=pendingQueue.pollFirst();
            Calendar c=Calendar.getInstance(); c.setTimeInMillis(q[0]);
            Db.get(this).removeSteps(Db.fmt(c.getTime()),1,q[2]==1,(int)q[1]);
            changed=true;
        }
        if(changed){
            SharedPreferences.Editor ed=Prefs.sp(this).edit();
            persistPending(ed); ed.apply();
            updateLiveNotification(true); StepWidget.updateAll(this);
            notifyStepListener();
        }
    }
    /** Drop all provisional steps (pause/baseline/reboot: no counter
     *  delta will ever confirm them, so they must not stay). */
    private void discardPending(){
        if(pendingQueue.isEmpty()){ pendingDetector=0; return; }
        for(long[] q:pendingQueue){
            Calendar c=Calendar.getInstance(); c.setTimeInMillis(q[0]);
            Db.get(this).removeSteps(Db.fmt(c.getTime()),1,q[2]==1,(int)q[1]);
        }
        pendingQueue.clear(); pendingDetector=0;
        SharedPreferences.Editor ed=Prefs.sp(this).edit();
        persistPending(ed); ed.apply();
        updateLiveNotification(true); StepWidget.updateAll(this);
        notifyStepListener();
    }
    /** UI hook: called (main thread) right after steps are written. */
    public static volatile Runnable stepListener=null;
    private long lastNotifAt=0; private int lastNotifSteps=-1;
    private long lastSessionNotifAt=0;
    private long lastBadgeCheckAt=0;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String currentDate=Db.today();
    private static volatile boolean running=false;
    private int currentFgsType=-1;
    private boolean lastGlobalPaused=false;
    private int lastWidgetSteps=-1;
    private String lastWidgetDate="";
    private final long[] lastObservedPauseStart={-1,-1}; // run, walk

    // Cadence estimation state (event-time based, see onSteps).
    private double emaCadence=0;          // smoothed steps/min, 0 = unknown
    private boolean runningState=false;   // hysteresis walk/run classification
    private long prevStepEventMs=0;       // wall time of previous step event
    private float lastCadenceBase=0;      // cadence at last step event (pre-decay)
    private long lastCadenceEventMs=0;

    // ---------- enable / permission gate ----------
    /** Counting is AUTOMATIC (no enable button): it runs whenever the
     *  ACTIVITY_RECOGNITION permission (API 29+) is granted. */
    public static boolean isEnabled(Context c){ return Prefs.isCountingEnabled(c); }
    public static boolean hasPermission(Context c){ return Prefs.hasActivityPermission(c); }
    public static boolean canCount(Context c){ return isEnabled(c) && hasPermission(c); }
    public static boolean isRunning(){ return running; }
    public static boolean hasLocationPermission(Context c){
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                ==PackageManager.PERMISSION_GRANTED
            || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                ==PackageManager.PERMISSION_GRANTED;
    }
    private boolean hasFineLocation(){
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                ==PackageManager.PERMISSION_GRANTED;
    }

    /** Mark counting enabled and start it. Called automatically by
     *  MainActivity whenever permission is present/granted — the user
     *  never clicks a button to start walking/counting. Re-enabling
     *  after being off re-baselines the hardware counter so steps taken
     *  while counting was off are NOT suddenly added. */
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

    /** Start the service if permitted (counting is automatic). Returns
     *  whether a start was issued. Safe from onCreate/onResume/boot/
     *  package-replaced: without permission it is a no-op. */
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

    private static void sendAction(Context c,String action){
        if(!canCount(c)){
            // Service must not be running at all in this state; stopping
            // it also guarantees any GPS updates are removed.
            try{ c.stopService(new Intent(c,StepService.class)); }catch(Exception ignored){}
            return;
        }
        try{
            Intent i=new Intent(c,StepService.class);
            i.setAction(action);
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(i);
            else c.startService(i);
        }catch(Exception ignored){}
    }
    /** Call immediately after writing gps_enabled. Turning GPS off
     *  removes location updates in the running service at once; turning
     *  it on only starts updates if a session is active and unpaused. */
    public static void onGpsSettingChanged(Context c){ sendAction(c,ACTION_SYNC_GPS); }
    /** Call after session start/stop/pause/resume (refreshNotification
     *  does the same re-sync; this name just makes the intent clear). */
    public static void onSessionChanged(Context c){
        sendAction(c,ACTION_SESSION_CHANGED);
        scheduleSessionWake(c);
    }
    public static void refreshNotification(Context c){
        if(!canCount(c)) return; // never resurrect the service/notification
        try{
            Intent i=new Intent(c,StepService.class);
            i.putExtra("refresh",true);
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(i);
            else c.startService(i);
        }catch(Exception ignored){}
    }

    // ---------- safe preference reads (backup restore / type corruption) ----------
    static long sLong(SharedPreferences sp,String k,long def){
        try{ return sp.getLong(k,def); }catch(Exception e){ return def; }
    }
    static int sInt(SharedPreferences sp,String k,int def){
        try{ return sp.getInt(k,def); }catch(Exception e){ return def; }
    }
    static boolean sBool(SharedPreferences sp,String k,boolean def){
        try{ return sp.getBoolean(k,def); }catch(Exception e){ return def; }
    }
    static float sFloat(SharedPreferences sp,String k,float def){
        try{ return sp.getFloat(k,def); }catch(Exception e){ return def; }
    }
    static String sStr(SharedPreferences sp,String k,String def){
        try{ String v=sp.getString(k,def); return v==null?def:v; }
        catch(Exception e){ return def; }
    }

    // ---------- session accounting (single source of truth) ----------
    // MainActivity's in-app pause/resume and the notification actions
    // must produce identical _pause_cum/_paused_steps/_paused_ms state.
    // These helpers are that shared implementation; RunActionReceiver
    // and the service auto-pause use them, and MainActivity should too.
    public static long cumulativeSteps(Context c){
        try{ return Db.get(c).totalSteps(); }catch(Exception e){ return 0; }
    }
    /** Session steps: cumulative counter (midnight-safe), pause excluded.
     *  Mirrors MainActivity.sessionSteps() exactly, incl. legacy sessions. */
    public static int sessionSteps(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        long startCum=sLong(sp,kind+"_start_cum",-1);
        if(startCum<0){
            return Math.max(0,Db.get(c).day(Db.today()).steps
                    -sInt(sp,kind+"_start_steps",0));
        }
        long cum=cumulativeSteps(c);
        long excluded=sLong(sp,kind+"_paused_steps",0);
        long pauseCum=sLong(sp,kind+"_pause_cum",-1);
        if(pauseCum>=0) excluded+=Math.max(0,cum-pauseCum);
        return (int)Math.max(0,cum-startCum-excluded);
    }
    public static long sessionElapsedSec(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        long start=sLong(sp,kind+"_start_ts",0);
        if(start<=0) return 0;
        long pausedMs=Math.max(0,sLong(sp,kind+"_paused_ms",0));
        long pauseStart=sLong(sp,kind+"_pause_start",0);
        long now=pauseStart>0?pauseStart:System.currentTimeMillis();
        if(now<start) now=start; // clock moved backwards
        return Math.max(0,(now-start-pausedMs)/1000);
    }
    public static boolean sessionPaused(Context c,String kind){
        return sLong(Prefs.sp(c),kind+"_pause_start",0)>0;
    }
    public static String activeSessionKind(Context c){
        SharedPreferences sp=Prefs.sp(c);
        if(sLong(sp,"run_start_ts",0)>0) return "run";
        if(sLong(sp,"walk_start_ts",0)>0) return "walk";
        return null;
    }
    /** Pause accounting only (no UI). auto=true marks an auto-pause so
     *  walking again may auto-resume; a manual pause clears that mark. */
    public static boolean pauseSessionAccounting(Context c,String kind,boolean auto){
        SharedPreferences sp=Prefs.sp(c);
        if(sLong(sp,kind+"_start_ts",0)<=0) return false;
        if(sLong(sp,kind+"_pause_start",0)>0) return false; // already paused
        sp.edit().putLong(kind+"_pause_start",System.currentTimeMillis())
                .putLong(kind+"_pause_cum",cumulativeSteps(c))
                .putBoolean(kind+"_auto_paused",auto)
                .putBoolean(kind+"_svc_auto_pause",auto)
                .apply();
        return true;
    }
    /** Resume accounting only: folds the paused span into _paused_ms
     *  and the steps taken while paused into _paused_steps, exactly as
     *  MainActivity.resumeSession() does. */
    public static boolean resumeSessionAccounting(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        long ps=sLong(sp,kind+"_pause_start",0);
        if(ps<=0) return false;
        long pauseCum=sLong(sp,kind+"_pause_cum",-1);
        long excluded=sLong(sp,kind+"_paused_steps",0);
        if(pauseCum>=0) excluded+=Math.max(0,cumulativeSteps(c)-pauseCum);
        sp.edit().putLong(kind+"_paused_ms",
                        Math.max(0,sLong(sp,kind+"_paused_ms",0))
                        +Math.max(0,System.currentTimeMillis()-ps))
                .putLong(kind+"_paused_steps",excluded)
                .remove(kind+"_pause_start").remove(kind+"_pause_cum")
                .putBoolean(kind+"_auto_paused",false)
                .putBoolean(kind+"_svc_auto_pause",false)
                .apply();
        return true;
    }
    /** Manual pause (in-app button should call this). */
    public static void pauseSession(Context c,String kind){
        pauseSessionAccounting(c,kind,false);
        onSessionChanged(c);
    }
    /** Auto-pause (no movement): marks auto so auto-resume can fire. */
    public static void autoPauseSession(Context c,String kind){
        pauseSessionAccounting(c,kind,true);
        onSessionChanged(c);
    }
    /** Manual resume (in-app button should call this). */
    public static void resumeSession(Context c,String kind){
        resumeSessionAccounting(c,kind);
        onSessionChanged(c);
    }
    /** Start-session state, identical to MainActivity.startSession()
     *  plus resetting alert/auto-pause latches it forgot. Returns false
     *  if the other session is already active. */
    public static boolean startSessionAccounting(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        String other=kind.equals("run")?"walk":"run";
        if(sLong(sp,other+"_start_ts",0)>0) return false;
        sp.edit()
            .putLong(kind+"_start_ts",System.currentTimeMillis())
            .putLong(kind+"_start_cum",cumulativeSteps(c))
            .putLong(kind+"_paused_steps",0)
            .remove(kind+"_pause_cum")
            .putInt(kind+"_start_steps",Db.get(c).day(Db.today()).steps)
            .putLong(kind+"_paused_ms",0)
            .remove(kind+"_pause_start")
            .putBoolean(kind+"_auto_paused",false)
            .putBoolean(kind+"_svc_auto_pause",false)
            .putInt(kind+"_last_unit",0).putString(kind+"_splits","")
            .putInt(kind+"_last_alert",0).putBoolean(kind+"_target_done",false)
            .putString(kind+"_speed_samples","")
            .remove(kind+"_last_hyd").remove(kind+"_pace_alert_at")
            .remove(kind+"_last_sample")
            .remove(kind+"_svc_ap_cum").remove(kind+"_svc_ap_at")
            .remove(kind+"_svc_ap_seen")
            .putString("session_route","").putFloat("session_gps_m",0)
            .putFloat("session_elev_gain",0)
            .apply();
        return true;
    }

    // ---------- countdown (service-driven, survives lock/background) ----------
    /** Start a session after `seconds`, driven by the service + a wake
     *  alarm, so locking the phone during the countdown still starts
     *  the session on time. MainActivity must NOT also start the
     *  session itself when it uses this. */
    public static boolean scheduleCountdownStart(Context c,String kind,int seconds){
        if(!"run".equals(kind)&&!"walk".equals(kind)) return false;
        String other=kind.equals("run")?"walk":"run";
        if(sLong(Prefs.sp(c),other+"_start_ts",0)>0) return false;
        int secs=Math.max(1,Math.min(30,seconds));
        Prefs.sp(c).edit()
                .putString("countdown_kind",kind)
                .putLong("countdown_end_ts",System.currentTimeMillis()+secs*1000L)
                .putInt("countdown_last_beep",secs+1)
                .apply();
        sendAction(c,ACTION_COUNTDOWN);
        scheduleSessionWake(c);
        return true;
    }
    public static void cancelCountdown(Context c){
        Prefs.sp(c).edit().remove("countdown_kind")
                .remove("countdown_end_ts").remove("countdown_last_beep").apply();
        sendAction(c,ACTION_COUNTDOWN);
        scheduleSessionWake(c);
    }
    public static long countdownEndTs(Context c){
        return sLong(Prefs.sp(c),"countdown_end_ts",0);
    }
    /** Returns true if a session was just started. */
    static boolean checkCountdown(Context c){
        SharedPreferences sp=Prefs.sp(c);
        long end=sLong(sp,"countdown_end_ts",0);
        if(end<=0) return false;
        String kind=sStr(sp,"countdown_kind","");
        long now=System.currentTimeMillis();
        if(now<end){
            int remain=(int)((end-now+999)/1000);
            if(remain!=sInt(sp,"countdown_last_beep",-1)){
                sp.edit().putInt("countdown_last_beep",remain).apply();
                beep(c,120);
                vibrate(c,new long[]{0,60});
            }
            return false;
        }
        sp.edit().remove("countdown_kind").remove("countdown_end_ts")
                .remove("countdown_last_beep").apply();
        // A countdown that expired long ago (reboot/kill) must not
        // suddenly start a session minutes later.
        if(now-end>30_000) return false;
        if(!"run".equals(kind)&&!"walk".equals(kind)) return false;
        if(!startSessionAccounting(c,kind)) return false;
        beep(c,500);
        vibrate(c,new long[]{0,300,120,300});
        if(sBool(sp,"voice_on",false))
            speak(c,Prefs.bn(c)?"শুরু করুন":"Start");
        if(!isAppForeground(c)){
            boolean bn=Prefs.bn(c);
            notifyAlert(c,47,"run".equals(kind)?"🏃 Running":"🚶 Walking",
                    bn?"Session শুরু হয়েছে":"Session started");
        }
        scheduleSessionWake(c);
        return true;
    }

    // ---------- lifecycle ----------
    private final BroadcastReceiver tzReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            // Timezone/clock/date changed while running: reminders are
            // wall-clock based and must be re-armed, the widget/date may
            // have rolled over. Step attribution uses elapsed-time gaps,
            // so last_raw is deliberately untouched here.
            try{ Reminders.scheduleAll(StepService.this); }catch(Exception ignored){}
            currentDate=Db.today();
            StepWidget.updateAllNow(StepService.this);
            updateLiveNotification(true);
            scheduleSessionWake(StepService.this);
        }
    };

    @Override public void onCreate(){
        super.onCreate();
        running=true;
        createChannels();
        try{
            IntentFilter f=new IntentFilter();
            f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            f.addAction(Intent.ACTION_TIME_CHANGED);
            f.addAction(Intent.ACTION_DATE_CHANGED);
            if(Build.VERSION.SDK_INT>=33)
                registerReceiver(tzReceiver,f,Context.RECEIVER_EXPORTED);
            else registerReceiver(tzReceiver,f);
        }catch(Exception ignored){}
        if(!canCount(this)){ guardStop(); return; }
        // Foreground first (promptly, with a permission-matched type),
        // then sensors/GPS.
        startForegroundCompat(buildLiveNotification(),true);
        SharedPreferences sp=Prefs.sp(this);
        lastGlobalPaused=Prefs.paused(this);
        if(lastGlobalPaused){
            // Killed while paused, restarted still paused: the first
            // hardware reading must re-baseline, not add paused steps.
            sp.edit().putBoolean("baseline_pending",true).apply();
            Prefs.clearCadence(this);
        }
        lastCadenceBase=sFloat(sp,"last_cadence",0f);
        lastCadenceEventMs=sLong(sp,"last_cadence_at",0);
        pendingDetector=sLong(sp,"pending_detector",0);
        // Restore provisional queue; a v2.0 pending count with no queue
        // is unconfirmed detector steps already in the total: subtract
        // them now — if they were real, the next counter delta
        // (raw-last_raw) re-adds them, so the total converges to the
        // counter either way.
        try{
            String pq=sStr(sp,"pending_queue","");
            if(!pq.isEmpty()) for(String part:pq.split(";")){
                String[] f=part.split(":");
                if(f.length==3) pendingQueue.addLast(new long[]{
                    Long.parseLong(f[0]),Long.parseLong(f[1]),Long.parseLong(f[2])});
            }
        }catch(Exception ignored){ pendingQueue.clear(); }
        if(pendingQueue.isEmpty()&&pendingDetector>0){
            long legacy=Math.min(pendingDetector,100_000);
            Calendar c=Calendar.getInstance();
            Db.get(this).removeSteps(Db.today(),(int)legacy,false,
                    c.get(Calendar.HOUR_OF_DAY));
        }
        pendingDetector=pendingQueue.size();
        { SharedPreferences.Editor ed=sp.edit(); persistPending(ed); ed.apply(); }
        lastCounterElapsedMs=sLong(sp,"last_counter_elapsed",0);
        sm=(SensorManager)getSystemService(SENSOR_SERVICE);
        Sensor step=sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if(step!=null){
            usingHardware=true;
            // INSTANT delivery (user rule 2026-12-30: each footstep must
            // count the moment it lands). maxReportLatency = 0 — the old
            // 10 s batching was exactly why the count jumped late in
            // chunks. Step sensors are event-driven (one event per step),
            // so FASTEST costs no meaningful battery.
            sm.registerListener(this,step,SensorManager.SENSOR_DELAY_FASTEST,0);
            Sensor detector=sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            if(detector!=null)
                sm.registerListener(this,detector,
                        SensorManager.SENSOR_DELAY_FASTEST,0);
        }
        // Sensor fusion (v2.1): accelerometer + gyroscope run alongside
        // the hardware step sensors. They never add steps on their own
        // when hardware exists — they only veto provisional detector
        // steps that look like shaking/vehicle vibration rather than a
        // footfall (no impact peak, violent rotation). The counter
        // remains the source of truth, so a wrong veto can only delay
        // the instant display, never lose a real step. Without hardware
        // step sensors the accelerometer becomes the counter, with
        // adaptive threshold + gait-rhythm validation (below).
        Sensor acc=sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if(acc!=null) sm.registerListener(this,acc,20_000,0); // 50 Hz
        Sensor gyro=sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if(gyro!=null) sm.registerListener(this,gyro,50_000,0); // 20 Hz
        Sensor pressure=sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
        if(pressure!=null) sm.registerListener(this,pressure,SensorManager.SENSOR_DELAY_NORMAL);
        sp.edit().putBoolean("has_barometer",pressure!=null)
                .putBoolean("sensor_hardware",usingHardware)
                .putString("sensor_name", step!=null?step.getName():"Accelerometer (fallback)").apply();
        syncGps();
        checkCountdown(this);
        scheduleSessionWake(this);
        scheduleTick(1000);
    }

    /** Started while disabled/unpermitted (race with a toggle or a revoked
     *  permission). A foreground service must call startForeground()
     *  promptly or the system crashes the app, so post the minimal
     *  notification with a type whose prerequisites we actually meet,
     *  then remove it and stop: no counting, no GPS, no lingering
     *  notification. */
    private void guardStop(){
        stopGps();
        try{ startForegroundCompat(buildLiveNotification(),true); }
        catch(Exception ignored){}
        try{ stopForeground(true); }catch(Exception ignored){}
        if(Prefs.isCountingEnabled(this)&&!Prefs.hasActivityPermission(this))
            Prefs.sp(this).edit().putBoolean("perm_missing_seen",true).apply();
        Prefs.clearCadence(this);
        running=false;
        stopSelf();
    }

    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(!canCount(this)){ guardStop(); return START_NOT_STICKY; }
        // Any start/refresh re-syncs GPS + session state, so the
        // existing refreshNotification() calls after a GPS toggle or
        // session start/stop/pause/resume take effect immediately.
        syncGps();
        startForegroundCompat(buildLiveNotification(),false);
        checkCountdown(this);
        sessionTickNow();
        updateLiveNotification(true);
        scheduleSessionWake(this);
        scheduleTick(1000);
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent i){ return null; }
    @Override public void onDestroy(){
        running=false;
        if(sm!=null) sm.unregisterListener(this);
        stopGps();
        handler.removeCallbacksAndMessages(null);
        try{ unregisterReceiver(tzReceiver); }catch(Exception ignored){}
        shutdownTts();
        // Session wake alarm intentionally left armed: if a session is
        // active it can still deliver alerts / try to restart us.
        super.onDestroy();
    }

    // ---------- foreground service type (Android 14/15) ----------
    /** Type matching granted permissions and actual work:
     *  health only with ACTIVITY_RECOGNITION, location only while GPS
     *  updates are really requested and location permission is granted.
     *  Declaring health|location in the manifest and starting with the
     *  manifest default crashes on Android 14+ when location permission
     *  is missing, so the type is always passed explicitly (API 29+).
     *  specialUse is only the immediate-stop fallback when neither
     *  health nor location prerequisites are met. */
    private int desiredFgsType(){
        if(Build.VERSION.SDK_INT<34){
            return gpsRequested
                    ?ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION:0;
        }
        int type=0;
        if(hasPermission(this))
            type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH;
        if(gpsRequested&&hasLocationPermission(this))
            type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        if(type==0) type|=ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        return type;
    }
    private void startForegroundCompat(Notification n,boolean force){
        int type=desiredFgsType();
        if(!force&&type==currentFgsType) return;
        try{
            if(Build.VERSION.SDK_INT>=29) startForeground(1,n,type);
            else startForeground(1,n);
            currentFgsType=type;
            return;
        }catch(Exception ignored){}
        // Fallbacks, most-specific first. E.g. location type refused
        // because we were started from the background without
        // background-location permission: keep counting as health-only
        // and let the next user-visible refresh upgrade the type.
        if(Build.VERSION.SDK_INT>=34){
            int[] fallbacks={
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE};
            for(int fb:fallbacks){
                if(fb==type) continue;
                if(fb==ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
                        &&!hasPermission(this)) continue;
                try{
                    startForeground(1,n,fb);
                    currentFgsType=fb;
                    return;
                }catch(Exception ignored){}
            }
        }
        try{ startForeground(1,n); currentFgsType=-2; }
        catch(Exception ignored){ currentFgsType=-1; }
    }

    // ---------- housekeeping / session tick ----------
    private final Runnable tickRunnable=new Runnable(){
        @Override public void run(){
            try{ tick(); }catch(Exception ignored){}
            boolean fast=activeSessionKind(StepService.this)!=null
                    ||countdownEndTs(StepService.this)>0;
            scheduleTick(fast?1000:5000);
        }
    };
    private void scheduleTick(long delayMs){
        handler.removeCallbacks(tickRunnable);
        handler.postDelayed(tickRunnable,delayMs);
    }
    private void tick(){
        expirePending(System.currentTimeMillis());
        if(!canCount(this)){ guardStop(); return; }
        String t=Db.today();
        if(!t.equals(currentDate)){
            currentDate=t;
            updateLiveNotification(true);
            StepWidget.updateAllNow(this);
            try{ Reminders.scheduleAll(this); }catch(Exception ignored){}
        }
        boolean paused=Prefs.paused(this);
        if(paused!=lastGlobalPaused){
            lastGlobalPaused=paused;
            updateLiveNotification(true);
        }
        if(paused){
            // If the service is killed while paused, the next start
            // must re-baseline so paused-period steps are not added.
            Prefs.sp(this).edit().putBoolean("baseline_pending",true).apply();
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false; lastCadenceBase=0;
        }else{
            decayCadence();
        }
        observePauseTransitions();
        if(checkCountdown(this)){ syncGps(); updateLiveNotification(true); }
        sessionTickNow();
        syncGps(); // safety net: permission/pref changes take effect
        // Live notification freshness during a session (elapsed timer),
        // even when no new steps arrive.
        String kind=activeSessionKind(this);
        long now=System.currentTimeMillis();
        if(countdownEndTs(this)>now){
            updateLiveNotification(true); // countdown seconds
        }else if(kind!=null&&now-lastSessionNotifAt>=5000){
            lastSessionNotifAt=now;
            updateLiveNotification(true);
        }
        int steps=Db.get(this).day(Db.today()).steps;
        if(steps!=lastWidgetSteps||!t.equals(lastWidgetDate)){
            lastWidgetSteps=steps; lastWidgetDate=t;
            StepWidget.updateAll(this); // widget throttles + trailing
        }
        scheduleSessionWake(this);
    }
    /** Speed/cadence decay to 0 after stopping, even if no new sensor
     *  event ever arrives: full value for 25 s after the last step
     *  event (covers sensor batching), then linear decay to 0 at 60 s.
     *  last_cadence_at is left untouched so Prefs' own TTL still works. */
    private void decayCadence(){
        if(lastCadenceBase<=0||lastCadenceEventMs<=0) return;
        long age=System.currentTimeMillis()-lastCadenceEventMs;
        if(age<=6_000) return;
        if(age>=15_000){
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false; lastCadenceBase=0;
            return;
        }
        float factor=1f-(age-6_000)/9_000f;
        Prefs.sp(this).edit()
                .putFloat("last_cadence",lastCadenceBase*Math.max(0f,factor))
                .apply();
    }
    /** Clear stale auto-pause marks when a pause ends by any route
     *  (in-app resume does not clear them), so a later manual pause is
     *  never mistaken for an auto-pause and auto-resumed. */
    private void observePauseTransitions(){
        String[] kinds={"run","walk"};
        SharedPreferences sp=Prefs.sp(this);
        for(int i=0;i<kinds.length;i++){
            long ps=sLong(sp,kinds[i]+"_pause_start",0);
            if(lastObservedPauseStart[i]>0&&ps==0){
                sp.edit().putBoolean(kinds[i]+"_auto_paused",false)
                        .putBoolean(kinds[i]+"_svc_auto_pause",false).apply();
            }
            lastObservedPauseStart[i]=ps;
        }
    }
    private void sessionTickNow(){
        String kind=activeSessionKind(this);
        if(kind==null) return;
        boolean changed=autoPauseCheck(this,kind);
        if(!isAppForeground(this)) sessionAlerts(this,kind);
        if(changed){ syncGps(); updateLiveNotification(true); }
    }

    // ---------- session alerts / auto-pause (background-capable) ----------
    static boolean isAppForeground(Context c){
        try{
            ActivityManager am=(ActivityManager)
                    c.getSystemService(Context.ACTIVITY_SERVICE);
            if(am==null) return false;
            List<ActivityManager.RunningAppProcessInfo> procs=
                    am.getRunningAppProcesses();
            if(procs==null) return false;
            int pid=Process.myPid();
            for(ActivityManager.RunningAppProcessInfo p:procs){
                if(p.pid==pid)
                    return p.importance
                            <=ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            }
        }catch(Exception ignored){}
        return false;
    }
    /** Auto-pause after 15 s without a step; auto-resume after 3 steps
     *  while auto-paused. Resume detection uses the cumulative counter
     *  (session steps are frozen while paused, so they can never show
     *  the user walking again). Manual pauses are never auto-resumed.
     *  Returns true if pause state changed. */
    static boolean autoPauseCheck(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        if(sLong(sp,kind+"_start_ts",0)<=0) return false;
        if(!sBool(sp,"auto_pause",false)) return false;
        long now=System.currentTimeMillis();
        long cum=cumulativeSteps(c);
        long pauseStart=sLong(sp,kind+"_pause_start",0);
        if(pauseStart>0){
            boolean auto=sBool(sp,kind+"_svc_auto_pause",false)
                    ||sBool(sp,kind+"_auto_paused",false);
            if(!auto) return false;
            if(sLong(sp,kind+"_svc_ap_seen",0)!=pauseStart){
                // First observation of this pause: freeze the baseline.
                sp.edit().putLong(kind+"_svc_ap_seen",pauseStart)
                        .putLong(kind+"_svc_ap_cum",cum)
                        .putLong(kind+"_svc_ap_at",now).apply();
                return false;
            }
            long base=sLong(sp,kind+"_svc_ap_cum",cum);
            if(cum-base>=3){
                if(!resumeSessionAccounting(c,kind)) return false;
                sp.edit().putLong(kind+"_svc_ap_cum",cum)
                        .putLong(kind+"_svc_ap_at",now)
                        .remove(kind+"_svc_ap_seen").apply();
                vibrate(c,new long[]{0,150});
                if(!isAppForeground(c)){
                    boolean bn=Prefs.bn(c);
                    notifyAlert(c,46,"run".equals(kind)?"🏃 Running":"🚶 Walking",
                            bn?"আবার চলা শুরু — Session চলছে":"Moving again — session resumed");
                }
                return true;
            }
            return false;
        }
        long lastCum=sLong(sp,kind+"_svc_ap_cum",-1);
        long lastChange=sLong(sp,kind+"_svc_ap_at",0);
        if(lastCum<0||cum!=lastCum||lastChange<=0){
            sp.edit().putLong(kind+"_svc_ap_cum",cum)
                    .putLong(kind+"_svc_ap_at",now).apply();
            return false;
        }
        if(now-lastChange>15_000&&sessionElapsedSec(c,kind)>15){
            if(!pauseSessionAccounting(c,kind,true)) return false;
            long ps=sLong(sp,kind+"_pause_start",now);
            sp.edit().putLong(kind+"_svc_ap_seen",ps)
                    .putLong(kind+"_svc_ap_cum",cum)
                    .putLong(kind+"_svc_ap_at",now).apply();
            vibrate(c,new long[]{0,200,100,200});
            if(!isAppForeground(c)){
                boolean bn=Prefs.bn(c);
                notifyAlert(c,46,"run".equals(kind)?"🏃 Running":"🚶 Walking",
                        bn?"থেমে গেছেন — Session বিরতিতে আছে (Auto Pause)"
                          :"Stopped — session auto-paused");
            }
            return true;
        }
        return false;
    }
    /** Splits / distance marks / target / hydration / pace / speed
     *  samples, using the same latch keys as MainActivity.sessionTick()
     *  so foreground and background handling never double-fire. Toasts
     *  are replaced by notifications here (background toasts are
     *  blocked by Android); voice/beep/vibration match the in-app ones. */
    static void sessionAlerts(Context c,String kind){
        SharedPreferences sp=Prefs.sp(c);
        if(sLong(sp,kind+"_start_ts",0)<=0) return;
        if(sessionPaused(c,kind)) return;
        boolean bn=Prefs.bn(c);
        int steps=sessionSteps(c,kind);
        double distM=Prefs.distanceM(c,steps);
        long elapsedSec=sessionElapsedSec(c,kind);
        double unitM=Prefs.mile(c)?1609.344:1000.0;

        int unitsDone=(int)(distM/unitM);
        int lastUnit=sInt(sp,kind+"_last_unit",0);
        if(unitsDone>lastUnit){
            String splits=sStr(sp,kind+"_splits","");
            for(int u=lastUnit+1;u<=unitsDone;u++)
                splits=splits.isEmpty()?String.valueOf(elapsedSec)
                        :splits+","+elapsedSec;
            sp.edit().putInt(kind+"_last_unit",unitsDone)
                    .putString(kind+"_splits",splits).apply();
            vibrate(c,new long[]{0,200,100,200});
            String msg=bn?(unitsDone+" "+(Prefs.mile(c)?"মাইল":"কিলোমিটার")+" শেষ")
                    :(unitsDone+(Prefs.mile(c)?" mile":" kilometer")+" done");
            if(sBool(sp,"voice_on",false)) speak(c,msg); else beep(c,250);
            notifyAlert(c,41,"run".equals(kind)?"🏃 Running":"🚶 Walking",msg);
        }
        int alertEvery=sInt(sp,"dist_alert_m",500);
        if(alertEvery>0){
            int marks=(int)(distM/alertEvery);
            if(marks>sInt(sp,kind+"_last_alert",0)){
                sp.edit().putInt(kind+"_last_alert",marks).apply();
                vibrate(c,new long[]{0,150});
            }
        }
        double targetM=sFloat(sp,"target_dist_km",0)*1000.0;
        long targetSec=sInt(sp,"target_time_min",0)*60L;
        if(!sBool(sp,kind+"_target_done",false)
                &&((targetM>0&&distM>=targetM)
                    ||(targetSec>0&&elapsedSec>=targetSec))){
            sp.edit().putBoolean(kind+"_target_done",true).apply();
            vibrate(c,new long[]{0,300,150,300,150,300});
            beep(c,500);
            String msg=bn?"🎯 লক্ষ্য পূরণ হয়েছে!":"🎯 Target reached!";
            if(sBool(sp,"voice_on",false)) speak(c,msg);
            notifyAlert(c,43,"run".equals(kind)?"🏃 Running":"🚶 Walking",msg,true);
        }
        int hydMin=sInt(sp,"hydration_min",0);
        if(hydMin>0&&elapsedSec>=hydMin*60L){
            long mark=elapsedSec/(hydMin*60L);
            long lastMark=sLong(sp,kind+"_last_hyd",0)/(hydMin*60L);
            if(mark>lastMark){
                // Write the same latch MainActivity uses (elapsed sec).
                sp.edit().putLong(kind+"_last_hyd",elapsedSec).apply();
                vibrate(c,new long[]{0,200,100,200});
                String msg=bn?"💧 পানি পান করুন":"💧 Drink some water";
                if(sBool(sp,"voice_on",false)) speak(c,msg);
                notifyAlert(c,44,"run".equals(kind)?"🏃 Running":"🚶 Walking",msg,true);
            }
        }
        int paceTarget=sInt(sp,"pace_target_sec",0);
        if(paceTarget>0&&distM>200&&elapsedSec>60){
            double pace=elapsedSec/(distM/unitM);
            if(pace>paceTarget+20
                    &&System.currentTimeMillis()
                        -sLong(sp,kind+"_pace_alert_at",0)>60_000){
                sp.edit().putLong(kind+"_pace_alert_at",
                        System.currentTimeMillis()).apply();
                beep(c,200);
                notifyAlert(c,45,"run".equals(kind)?"🏃 Running":"🚶 Walking",
                        bn?"🐢 Pace কমে গেছে":"🐢 Pace is dropping");
            }
        }
        // Speed samples for the graph (~every 10 s of session time).
        // Mark-based so a delayed background tick still samples once
        // instead of missing the exact 10 s boundary forever.
        if(elapsedSec>=10){
            long mark=elapsedSec/10;
            long lastMark=sLong(sp,kind+"_last_sample",0)/10;
            if(mark>lastMark){
                sp.edit().putLong(kind+"_last_sample",elapsedSec).apply();
                float cadence=Prefs.currentCadence(c);
                double kmh=cadence*Prefs.strideM(c)*60/1000.0;
                String samples=sStr(sp,kind+"_speed_samples","");
                samples=samples.isEmpty()?String.valueOf(Math.round(kmh*10))
                        :samples+","+Math.round(kmh*10);
                if(samples.length()>4000)
                    samples=samples.substring(samples.length()-4000);
                sp.edit().putString(kind+"_speed_samples",samples).apply();
            }
        }
    }
    static void notifyAlert(Context c,int id,String title,String body){
        notifyAlert(c,id,title,body,false);
    }
    static void notifyAlert(Context c,int id,String title,String body,
            boolean record){
        try{
            NotificationManager nm=(NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm==null) return;
            nm.createNotificationChannel(new NotificationChannel(
                    CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT));
            Intent i=new Intent(c,MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi=PendingIntent.getActivity(c,3,i,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            nm.notify(id,new Notification.Builder(c,CH_ALERT)
                    .setSmallIcon(R.drawable.ic_stat_steps)
                    .setContentTitle(title).setContentText(body)
                    .setContentIntent(pi).setAutoCancel(true).build());
            if(record) Db.get(c).addNotif(title,body);
        }catch(Exception ignored){}
    }
    static void vibrate(Context c,long[] pattern){
        try{
            Vibrator v=(Vibrator)c.getSystemService(Context.VIBRATOR_SERVICE);
            if(v==null) return;
            if(Build.VERSION.SDK_INT>=26)
                v.vibrate(VibrationEffect.createWaveform(pattern,-1));
            else v.vibrate(pattern,-1);
        }catch(Exception ignored){}
    }
    private static ToneGenerator toneGen;
    static void beep(Context c,int ms){
        try{
            if(toneGen==null)
                toneGen=new ToneGenerator(AudioManager.STREAM_MUSIC,80);
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP,ms);
        }catch(Exception ignored){}
    }
    private static TextToSpeech tts;
    private static boolean ttsReady=false;
    private static final List<String> ttsQueue=new ArrayList<>();
    static void speak(Context c,String text){
        try{
            final Context app=c.getApplicationContext();
            if(tts==null){
                tts=new TextToSpeech(app,status->{
                    if(status==TextToSpeech.SUCCESS&&tts!=null){
                        int r=tts.setLanguage(Prefs.bn(app)
                                ?new Locale("bn","BD"):Locale.ENGLISH);
                        if(r==TextToSpeech.LANG_MISSING_DATA
                                ||r==TextToSpeech.LANG_NOT_SUPPORTED)
                            tts.setLanguage(Locale.ENGLISH);
                        ttsReady=true;
                        synchronized(ttsQueue){
                            for(String q:ttsQueue)
                                tts.speak(q,TextToSpeech.QUEUE_ADD,null,"run");
                            ttsQueue.clear();
                        }
                    }else beep(app,250);
                });
            }
            if(ttsReady) tts.speak(text,TextToSpeech.QUEUE_ADD,null,"run");
            else synchronized(ttsQueue){
                if(ttsQueue.size()<5) ttsQueue.add(text);
            }
        }catch(Exception e){ beep(c,250); }
    }
    private static void shutdownTts(){
        try{ if(tts!=null){ tts.stop(); tts.shutdown(); } }catch(Exception ignored){}
        tts=null; ttsReady=false;
        synchronized(ttsQueue){ ttsQueue.clear(); }
    }

    // ---------- session wake alarm (locked phone / Doze) ----------
    /** Arm a wake alarm for the next time-based session deadline
     *  (countdown end, hydration, time target) and at most 20 s out
     *  while a session is active, so auto-pause/pace still fire when
     *  the CPU sleeps between step batches. Exact alarms need a
     *  user-granted permission on Android 12+; without it this falls
     *  back to an inexact while-idle alarm (step batches also wake
     *  the service while walking). */
    public static void scheduleSessionWake(Context c){
        try{
            SharedPreferences sp=Prefs.sp(c);
            long now=System.currentTimeMillis();
            long next=Long.MAX_VALUE;
            long cd=sLong(sp,"countdown_end_ts",0);
            if(cd>0) next=Math.min(next,Math.max(now+500,cd));
            String kind=activeSessionKind(c);
            if(kind!=null&&!sessionPaused(c,kind)){
                next=Math.min(next,now+20_000);
                long elapsed=sessionElapsedSec(c,kind);
                int hydMin=sInt(sp,"hydration_min",0);
                if(hydMin>0){
                    long markSec=(elapsed/(hydMin*60L)+1)*(hydMin*60L);
                    next=Math.min(next,now+Math.max(1000,(markSec-elapsed)*1000));
                }
                long targetSec=sInt(sp,"target_time_min",0)*60L;
                if(targetSec>0&&elapsed<targetSec
                        &&!sBool(sp,kind+"_target_done",false))
                    next=Math.min(next,now+(targetSec-elapsed)*1000);
            }else if(kind!=null
                    &&(sBool(sp,kind+"_auto_paused",false)
                        ||sBool(sp,kind+"_svc_auto_pause",false))){
                next=Math.min(next,now+30_000);
            }
            AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
            if(am==null) return;
            Intent i=new Intent(c,RunActionReceiver.class);
            i.setAction(ACTION_SESSION_WAKE);
            PendingIntent pi=PendingIntent.getBroadcast(c,31,i,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            if(next==Long.MAX_VALUE){
                am.cancel(pi);
                sp.edit().remove("wake_scheduled_for").apply();
                return;
            }
            long already=sLong(sp,"wake_scheduled_for",0);
            // An alarm already armed at/before the desired time will
            // fire and re-arm; only reschedule to fire sooner (e.g. a
            // countdown deadline before the periodic session wake).
            if(already>now&&already<=next+2000) return;
            sp.edit().putLong("wake_scheduled_for",next).apply();
            try{
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pi);
            }catch(Exception e){
                try{ am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,pi); }
                catch(Exception ignored){}
            }
        }catch(Exception ignored){}
    }
    /** Alarm entry point (RunActionReceiver). Works even if the
     *  service process was killed: alerts/auto-pause/countdown are
     *  preference-based, and restarting the service is attempted. */
    public static void handleSessionWake(Context c){
        Prefs.sp(c).edit().remove("wake_scheduled_for").apply();
        checkCountdown(c);
        String kind=activeSessionKind(c);
        if(kind!=null){
            autoPauseCheck(c,kind);
            if(!isAppForeground(c)) sessionAlerts(c,kind);
        }
        scheduleSessionWake(c);
        refreshNotification(c); // re-sync GPS/notification; may restart us
    }

    // ---------- sensor ----------
    private float lastMag=0; private long lastAccelStepAt=0;
    // Fusion state: recent impact peak (footfall) and violent motion.
    private long lastImpactPeakMs=0; private long violentUntilMs=0;
    private float magMin=9.8f, magMax=9.8f; // adaptive threshold window
    private long lastPeakCandidateMs=0; private int rhythmCount=0;
    private boolean gaitValidated=false;
    private float lastAltitude=Float.NaN;

    /** SensorEvent.timestamp is nanoseconds since boot; convert to wall
     *  time so batched events are judged by when the steps happened,
     *  not by when the batch was delivered. */
    private static long eventWallMs(SensorEvent e){
        long now=System.currentTimeMillis();
        if(e.timestamp<=0) return now;
        long ageMs=(SystemClock.elapsedRealtimeNanos()-e.timestamp)/1_000_000L;
        if(ageMs<0) return now;
        if(ageMs>30L*24*3600*1000) return now; // implausible clock
        return now-ageMs;
    }

    @Override public void onSensorChanged(SensorEvent e){
        try{ onSensorChangedInner(e); }catch(Exception ignored){}
    }
    private void onSensorChangedInner(SensorEvent e){
        if(e.sensor.getType()==Sensor.TYPE_PRESSURE){
            float alt=SensorManager.getAltitude(
                    SensorManager.PRESSURE_STANDARD_ATMOSPHERE,e.values[0]);
            String kind=activeSessionKind(this);
            if(kind!=null&&!sessionPaused(this,kind)&&!Prefs.paused(this)
                    &&!Float.isNaN(lastAltitude)){
                float gain=alt-lastAltitude;
                if(gain>0.5f&&gain<20f){
                    SharedPreferences sp=Prefs.sp(this);
                    sp.edit().putFloat("session_elev_gain",
                            sFloat(sp,"session_elev_gain",0)+gain).apply();
                }
            }
            lastAltitude=alt;
            return;
        }
        long eventMs=eventWallMs(e);
        if(e.sensor.getType()==Sensor.TYPE_STEP_COUNTER){
            onHardwareCounter((long)e.values[0],e,eventMs);
        }else if(e.sensor.getType()==Sensor.TYPE_STEP_DETECTOR){
            long elapsedMs=e.timestamp>0?e.timestamp/1_000_000L
                    :SystemClock.elapsedRealtime();
            onDetectorStep(eventMs,elapsedMs);
        }else if(e.sensor.getType()==Sensor.TYPE_GYROSCOPE){
            float gx=e.values[0],gy=e.values[1],gz=e.values[2];
            float rot=(float)Math.sqrt(gx*gx+gy*gy+gz*gz);
            // >6 rad/s is violent shaking, not walking/running gait.
            if(rot>6f) violentUntilMs=eventMs+600;
        }else if(e.sensor.getType()==Sensor.TYPE_ACCELEROMETER){
            float x=e.values[0],y=e.values[1],z=e.values[2];
            float mag=(float)Math.sqrt(x*x+y*y+z*z);
            if(mag>30f) violentUntilMs=eventMs+600; // drop / hard shake
            // Adaptive threshold: track recent magnitude range, decay it
            // toward gravity so the threshold follows walk vs run.
            magMin=Math.min(mag,magMin+(9.8f-magMin)*0.002f);
            magMax=Math.max(mag,magMax+(9.8f-magMax)*0.002f);
            float thresh=Math.max(11.5f,Math.min(16f,(magMin+magMax)/2f+1.2f));
            boolean peak=mag>thresh&&lastMag<=thresh
                    &&eventMs-lastAccelStepAt>280;
            if(peak){
                lastImpactPeakMs=eventMs;
                if(!usingHardware){
                    // Fallback counting with gait-rhythm validation:
                    // isolated peaks (shake, vehicle bump) never count;
                    // 3 peaks at a walking/running rhythm (300-1100 ms
                    // apart) validate the burst and count retroactively,
                    // then each further rhythmic peak counts at once.
                    long gap=lastPeakCandidateMs>0
                            ?eventMs-lastPeakCandidateMs:-1;
                    if(gap>=300&&gap<=1100){
                        rhythmCount++;
                        if(!gaitValidated&&rhythmCount>=3){
                            gaitValidated=true;
                            lastAccelStepAt=eventMs;
                            onSteps(3,eventMs,gap*2);
                        }else if(gaitValidated){
                            long span=prevStepEventMs>0
                                    ?eventMs-prevStepEventMs:-1;
                            lastAccelStepAt=eventMs;
                            onSteps(1,eventMs,span);
                        }
                    }else{
                        rhythmCount=1; gaitValidated=false;
                    }
                    lastPeakCandidateMs=eventMs;
                }
            }
            lastMag=mag;
        }
    }
    @Override public void onAccuracyChanged(Sensor s,int a){}

    /** One detector event = one footstep, counted NOW. Reconciliation
     *  with the counter happens in onHardwareCounter via pendingDetector,
     *  so this can never double-count. A detector event timestamped at
     *  or before the last counter event was already included in that
     *  counter delta, so it is skipped. */
    private void onDetectorStep(long eventMs,long elapsedMs){
        SharedPreferences sp=Prefs.sp(this);
        if(Prefs.paused(this)||!canCount(this)
                ||sBool(sp,"baseline_pending",false)){
            discardPending();
            return;
        }
        if(elapsedMs<=lastCounterElapsedMs) return;
        // Debounce: two real footfalls cannot be <280 ms apart
        // (>214 steps/min); faster detector events are shake/false.
        if(lastDetectorElapsedMs>0
                && elapsedMs-lastDetectorElapsedMs<DETECTOR_MIN_INTERVAL_MS)
            return;
        // Fusion veto: violent shake/rotation, or no footfall impact
        // peak anywhere near this detector event (phone on a table,
        // vehicle vibration) -> do not show it provisionally. If it
        // was real, the counter delta still adds it moments later.
        if(eventMs<violentUntilMs) return;
        if(lastImpactPeakMs>0
                &&Math.abs(eventMs-lastImpactPeakMs)>900) return;
        expirePending(eventMs);
        // Cap: never run more than MAX_PENDING unconfirmed steps ahead
        // of the authoritative counter.
        if(pendingQueue.size()>=MAX_PENDING) return;
        lastDetectorElapsedMs=elapsedMs;
        Calendar c=Calendar.getInstance(); c.setTimeInMillis(eventMs);
        pendingQueue.addLast(new long[]{eventMs,c.get(Calendar.HOUR_OF_DAY),
                runningState?1:0});
        { SharedPreferences.Editor ed=sp.edit(); persistPending(ed); ed.apply(); }
        long span=prevStepEventMs>0?eventMs-prevStepEventMs:-1;
        onSteps(1,eventMs,span);
    }

    /** Hardware counter handling, including long service-off gaps.
     *
     *  last_raw + last_seen_wall + last_seen_elapsed are persisted on
     *  every event. The elapsed (since-boot) gap is authoritative for
     *  duration, so timezone/clock changes cannot distort it; the
     *  window end is the event's wall time and the start is end-gap.
     *  - Normal short gap: onSteps() cadence path.
     *  - Long gap (service killed / app updated / phone off is the
     *    reboot case below): steps are distributed across the days/
     *    hours they plausibly happened in — never dumped all on today
     *    and never discarded wholesale for exceeding 100k. Only the
     *    physically impossible excess for the window (>220 steps/min
     *    sustained over the whole window) is treated as a glitch.
     *  - Reboot (counter reset / elapsed went backwards): delta is
     *    the counter value itself (steps since boot), window is
     *    boot..now. BootReceiver no longer clears last_raw, so steps
     *    between boot and service start are kept.
     *  - Paused / baseline pending: delta discarded, baseline moves. */
    private void onHardwareCounter(long raw,SensorEvent e,long eventMs){
        if(raw<0) return;
        SharedPreferences sp=Prefs.sp(this);
        long lastRaw=sLong(sp,"last_raw",-1);
        long lastSeenElapsed=sLong(sp,"last_seen_elapsed",0);
        boolean baseline=sBool(sp,"baseline_pending",false);
        long eventElapsedMs=e.timestamp>0?e.timestamp/1_000_000L
                :SystemClock.elapsedRealtime();
        SharedPreferences.Editor ed=sp.edit()
                .putLong("last_raw",raw)
                .putLong("last_seen_wall",eventMs)
                .putLong("last_seen_elapsed",eventElapsedMs)
                .putBoolean("baseline_pending",false);
        if(lastRaw<0||baseline){
            ed.putLong("last_counter_elapsed",eventElapsedMs).apply();
            discardPending();
            prevStepEventMs=eventMs;
            return;
        }
        boolean rebooted=raw<lastRaw
                ||(lastSeenElapsed>0&&eventElapsedMs<lastSeenElapsed);
        long delta=rebooted?raw:raw-lastRaw;
        long gapMs;
        if(rebooted) gapMs=eventElapsedMs; // window: boot .. event
        else if(lastSeenElapsed>0) gapMs=Math.max(0,eventElapsedMs-lastSeenElapsed);
        else gapMs=-1; // legacy install: no timestamp stored yet
        if(Prefs.paused(this)||!canCount(this)){
            ed.putLong("last_counter_elapsed",eventElapsedMs).apply();
            discardPending();
            prevStepEventMs=eventMs;
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false; lastCadenceBase=0;
            return;
        }
        lastCounterElapsedMs=eventElapsedMs;
        ed.putLong("last_counter_elapsed",eventElapsedMs);
        if(rebooted) discardPending(); // new boot counter cannot confirm old
        expirePending(eventMs);
        if(delta<=0){ persistPending(ed); ed.apply(); return; }
        // Steps the detector already counted instantly are inside this
        // delta: pay them back, add only the excess. If the detector
        // counted more than the counter confirms (false positive or
        // steps after this event's timestamp), the remainder stays
        // pending and absorbs future delta — totals stay correct.
        long alreadyCounted=Math.min(pendingQueue.size(),delta);
        for(long i=0;i<alreadyCounted;i++) pendingQueue.pollFirst();
        long effective=delta-alreadyCounted;
        persistPending(ed);
        if(effective<=0){ ed.apply(); return; }
        boolean distribute=gapMs>180_000||effective>3000||gapMs<0;
        if(distribute){
            // Commit the new baseline BEFORE writing distributed steps:
            // a crash mid-distribution then loses at most the remainder
            // instead of double-counting the whole gap on restart.
            ed.commit();
            long windowMs=gapMs>=0?gapMs
                    :Math.min(7L*24*3600*1000,Math.max(60_000,delta*600));
            distributeSteps(effective,eventMs-windowMs,eventMs);
            prevStepEventMs=eventMs;
            currentDate=Db.today();
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false; lastCadenceBase=0;
            checkBadges(this);
            updateLiveNotification(true);
            StepWidget.updateAll(this);
            notifyStepListener();
            return;
        }
        ed.apply();
        // Cadence span scaled to the excess steps actually being added.
        onSteps((int)effective,eventMs,
                delta>0?gapMs*effective/delta:gapMs);
    }

    /** Distribute a long-gap delta across its window. Day weights use
     *  overlap with a night discount; a soft 40k/day cap reshapes the
     *  distribution (excess moves to other days in the window) but if
     *  every day is capped the remainder is still attributed — real
     *  steps are never thrown away for being numerous. */
    private void distributeSteps(long delta,long windowStart,long windowEnd){
        if(delta<=0||windowEnd<=windowStart) return;
        long windowSec=Math.max(60,(windowEnd-windowStart)/1000);
        long maxPlausible=Math.max(2000,windowSec*220/60);
        long accepted=delta;
        if(delta>maxPlausible){
            accepted=maxPlausible;
            Prefs.sp(this).edit()
                    .putLong("last_glitch_discarded",delta-accepted)
                    .putLong("last_glitch_at",System.currentTimeMillis())
                    .apply();
        }
        boolean byHour=windowEnd-windowStart<=72L*3600*1000;
        // Build segments: [startMs, endMs, weight]
        List<long[]> segs=new ArrayList<>();
        List<Double> weights=new ArrayList<>();
        long cur=windowStart;
        while(cur<windowEnd){
            Calendar c=Calendar.getInstance();
            c.setTimeInMillis(cur);
            long segEnd;
            double w;
            if(byHour){
                c.set(Calendar.MINUTE,0); c.set(Calendar.SECOND,0);
                c.set(Calendar.MILLISECOND,0);
                segEnd=Math.min(c.getTimeInMillis()+3600_000L,windowEnd);
                int hour=c.get(Calendar.HOUR_OF_DAY);
                double hourWeight=(hour<5)?0.15:(hour<7||hour>=22)?0.6:1.0;
                w=(segEnd-cur)/60000.0*hourWeight;
            }else{
                c.set(Calendar.HOUR_OF_DAY,0); c.set(Calendar.MINUTE,0);
                c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0);
                segEnd=Math.min(c.getTimeInMillis()+24L*3600*1000,windowEnd);
                // DST days are 23/25 h; step by calendar day instead.
                Calendar nd=(Calendar)c.clone();
                nd.add(Calendar.DAY_OF_YEAR,1);
                segEnd=Math.min(nd.getTimeInMillis(),windowEnd);
                double overlapH=(segEnd-cur)/3600000.0;
                w=Math.min(overlapH,16.0); // waking-hours-ish weight
            }
            if(segEnd<=cur) segEnd=Math.min(cur+3600_000L,windowEnd);
            segs.add(new long[]{cur,segEnd});
            weights.add(Math.max(0.01,w));
            cur=segEnd;
        }
        // Group segment indexes by local date for the soft day cap.
        List<String> segDate=new ArrayList<>();
        for(long[] s:segs){
            Calendar c=Calendar.getInstance();
            c.setTimeInMillis(s[0]+1);
            segDate.add(Db.fmt(c.getTime()));
        }
        long[] alloc=allocateWithDayCap(weights,segDate,accepted,40_000);
        int goal=Prefs.goal(this);
        Db db=Db.get(this);
        String lastDate=null; int lastTotal=0;
        for(int i=0;i<segs.size();i++){
            long steps=alloc[i];
            if(steps<=0) continue;
            Calendar c=Calendar.getInstance();
            c.setTimeInMillis(segs.get(i)[0]+1);
            String date=segDate.get(i);
            int hour=byHour?c.get(Calendar.HOUR_OF_DAY):12;
            double overlapSec=(segs.get(i)[1]-segs.get(i)[0])/1000.0;
            double activeSec=Math.min(overlapSec,steps*60.0/110.0);
            int total=db.addSteps(date,(int)steps,false,hour,activeSec,goal);
            if(lastDate!=null&&!date.equals(lastDate)) checkGoal(lastDate,lastTotal);
            lastDate=date; lastTotal=total;
        }
        if(lastDate!=null) checkGoal(lastDate,lastTotal);
    }
    /** Proportional integer allocation (largest remainder) with a soft
     *  per-day cap: capped days' excess is redistributed to uncapped
     *  days; if all days cap out, the rest is allocated proportionally
     *  anyway so the total always equals `total`. */
    private static long[] allocateWithDayCap(List<Double> weights,
            List<String> segDate,long total,long dayCap){
        int n=weights.size();
        long[] alloc=new long[n];
        if(n==0||total<=0) return alloc;
        // Day totals under pure proportional allocation.
        java.util.Map<String,Double> dayWeight=new java.util.HashMap<>();
        double wSum=0;
        for(int i=0;i<n;i++){
            dayWeight.merge(segDate.get(i),weights.get(i),Double::sum);
            wSum+=weights.get(i);
        }
        java.util.Map<String,Long> dayAlloc=new java.util.HashMap<>();
        long remaining=total;
        Set<String> capped=new HashSet<>();
        while(remaining>0){
            double openWeight=0;
            for(java.util.Map.Entry<String,Double> e:dayWeight.entrySet())
                if(!capped.contains(e.getKey())) openWeight+=e.getValue();
            if(openWeight<=0){
                // Every day capped: attribute the rest proportionally.
                for(java.util.Map.Entry<String,Double> e:dayWeight.entrySet()){
                    long add=Math.round(remaining*e.getValue()/wSum);
                    dayAlloc.merge(e.getKey(),add,Long::sum);
                }
                break;
            }
            boolean anyCapped=false;
            long assignedThisRound=0;
            for(java.util.Map.Entry<String,Double> e:dayWeight.entrySet()){
                if(capped.contains(e.getKey())) continue;
                long already=dayAlloc.getOrDefault(e.getKey(),0L);
                long want=already+Math.round(remaining*e.getValue()/openWeight);
                if(want>dayCap){
                    dayAlloc.put(e.getKey(),dayCap);
                    capped.add(e.getKey());
                    assignedThisRound+=dayCap-already;
                    anyCapped=true;
                }
            }
            if(!anyCapped){
                for(java.util.Map.Entry<String,Double> e:dayWeight.entrySet()){
                    if(capped.contains(e.getKey())) continue;
                    long add=Math.round(remaining*e.getValue()/openWeight);
                    dayAlloc.merge(e.getKey(),add,Long::sum);
                }
                break;
            }
            remaining-=assignedThisRound;
            if(remaining<0) remaining=0;
        }
        // Fix rounding drift on the largest day.
        long sum=0; String biggest=null; long biggestVal=-1;
        for(java.util.Map.Entry<String,Long> e:dayAlloc.entrySet()){
            sum+=e.getValue();
            if(e.getValue()>biggestVal){ biggestVal=e.getValue(); biggest=e.getKey(); }
        }
        if(biggest!=null&&sum!=total)
            dayAlloc.put(biggest,Math.max(0,biggestVal+(total-sum)));
        // Split each day across its segments proportionally.
        java.util.Map<String,List<Integer>> byDay=new java.util.HashMap<>();
        for(int i=0;i<n;i++)
            byDay.computeIfAbsent(segDate.get(i),k->new ArrayList<>()).add(i);
        for(java.util.Map.Entry<String,List<Integer>> e:byDay.entrySet()){
            long dayTotal=dayAlloc.getOrDefault(e.getKey(),0L);
            List<Integer> idx=e.getValue();
            double dw=0;
            for(int i:idx) dw+=weights.get(i);
            long assigned=0;
            double[] frac=new double[idx.size()];
            for(int j=0;j<idx.size();j++){
                double exact=dw>0?dayTotal*weights.get(idx.get(j))/dw:0;
                alloc[idx.get(j)]=(long)exact;
                frac[j]=exact-(long)exact;
                assigned+=alloc[idx.get(j)];
            }
            long left=dayTotal-assigned;
            while(left>0){
                int best=0;
                for(int j=1;j<idx.size();j++) if(frac[j]>frac[best]) best=j;
                alloc[idx.get(best)]++;
                frac[best]=-1;
                left--;
            }
        }
        return alloc;
    }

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
    private void onSteps(int delta,long eventMs,long spanMs){
        if(delta<=0) return;
        if(Prefs.paused(this)||!canCount(this)){
            prevStepEventMs=eventMs;
            Prefs.clearCadence(this);
            emaCadence=0; runningState=false; lastCadenceBase=0;
            return;
        }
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
            long segStart=eventMs-spanMs;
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
        // tick decays/clears it, so Speed never shows a finished walk
        // forever.
        lastCadenceBase=(float)cadence;
        lastCadenceEventMs=eventMs;
        Prefs.sp(this).edit().putFloat("last_cadence",(float)cadence)
                .putLong("last_cadence_at",eventMs).apply();
        long now=System.currentTimeMillis();
        if(now-lastBadgeCheckAt>60_000){ lastBadgeCheckAt=now; checkBadges(this); }
        updateLiveNotification(false);
        StepWidget.updateAll(this); // widget throttles itself (10s + trailing)
        notifyStepListener(); // UI shows the step immediately
    }

    private static void notifyStepListener(){
        Runnable r=stepListener;
        if(r!=null) try{ r.run(); }catch(Exception ignored){}
    }
    private void checkGoal(String date,int total){
        SharedPreferences sp=Prefs.sp(this);
        Db db=Db.get(this);
        int goal=db.goalForDay(date,Prefs.goal(this));
        if(goal>0&&total>=goal&&!date.equals(sStr(sp,"goal_done_date",""))){
            sp.edit().putString("goal_done_date",date).apply();
            checkBadges(this);
            // A batched/distributed event can complete a past day's goal;
            // latch it in Db (addSteps already did) but don't announce
            // "today's goal" for a past day.
            if(!date.equals(Db.today())) return;
            boolean bn=Prefs.bn(this);
            String title=bn?"🎉 Goal পূরণ হয়েছে!":"🎉 Goal reached!";
            String body=bn?("আজ "+total+" Steps হয়ে গেছে। আলহামদুলিল্লাহ!")
                    :("You reached "+total+" steps today.");
            db.addNotif(title,body);
            if(!UpdateChecker.notificationsAllowed(this)){
                // Deliver the system alert later, once permission is granted.
                sp.edit().putString("goal_notif_pending_date",date)
                        .putInt("goal_notif_pending_total",total).apply();
            }
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            if(nm!=null){
                nm.notify(2,new Notification.Builder(this,CH_ALERT)
                        .setSmallIcon(R.drawable.ic_stat_steps)
                        .setContentTitle(title).setContentText(body)
                        .setContentIntent(openAppIntent())
                        .setAutoCancel(true).build());
            }
            vibrate(this,new long[]{0,250,120,250});
        }
    }

    /** Goal alert earned while Notifications permission was missing:
     *  deliver it as soon as permission exists (checked on app open /
     *  badge checks). Only for today's goal, so it never arrives stale. */
    public static void deliverPendingGoalNotif(Context c){
        SharedPreferences sp=Prefs.sp(c);
        String date=sStr(sp,"goal_notif_pending_date","");
        if(date.isEmpty()) return;
        if(!date.equals(Db.today())){
            sp.edit().remove("goal_notif_pending_date").apply(); return;
        }
        if(!UpdateChecker.notificationsAllowed(c)) return;
        sp.edit().remove("goal_notif_pending_date").apply();
        boolean bn=Prefs.bn(c);
        int total=sInt(sp,"goal_notif_pending_total",0);
        NotificationManager nm=(NotificationManager)
                c.getSystemService(NOTIFICATION_SERVICE);
        if(nm==null) return;
        nm.createNotificationChannel(new NotificationChannel(
                CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT));
        Intent i=new Intent(c,MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi=PendingIntent.getActivity(c,2,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        nm.notify(2,new Notification.Builder(c,CH_ALERT)
                .setSmallIcon(R.drawable.ic_stat_steps)
                .setContentTitle(bn?"🎉 Goal পূরণ হয়েছে!":"🎉 Goal reached!")
                .setContentText(bn?("আজ "+total+" Steps হয়ে গেছে। আলহামদুলিল্লাহ!")
                        :("You reached "+total+" steps today."))
                .setContentIntent(pi).setAutoCancel(true).build());
    }

    // ---------- badge earned notification ----------
    // Badge definitions live in Db.earnedBadgeIds(); MainActivity.badges()
    // only renders them. This diffs earned vs already-notified so a badge
    // earned while the app is closed still notifies. The first ever check
    // seeds the notified set silently (no spam for badges earned long ago).
    // MainActivity may also call this after a backup restore.
    public static void checkBadges(Context c){
        try{ deliverPendingGoalNotif(c); }catch(Exception ignored){}
        try{
            SharedPreferences sp=Prefs.sp(c);
            Set<String> earned=Db.get(c).earnedBadgeIds(Prefs.goal(c));
            if(!sp.contains("badges_notified")){
                sp.edit().putString("badges_notified",String.join(",",earned)).apply();
                return;
            }
            Set<String> notified=new HashSet<>();
            String saved=sStr(sp,"badges_notified","");
            if(!saved.isEmpty())
                for(String s:saved.split(",")) notified.add(s);
            boolean bn=Prefs.bn(c);
            boolean sysOk=UpdateChecker.notificationsAllowed(c);
            Set<String> inApp=new HashSet<>();
            String savedInApp=sStr(sp,"badges_inapp","");
            if(!savedInApp.isEmpty())
                for(String s:savedInApp.split(",")) inApp.add(s);
            for(String id:earned){
                if(notified.contains(id)) continue;
                String name0=badgeName(id,bn);
                if(!inApp.contains(id)){
                    inApp.add(id);
                    Db.get(c).addNotif(bn?"🏅 নতুন Badge অর্জন হয়েছে!":"🏅 New badge earned!",
                        name0+(bn?" — আলহামদুলিল্লাহ!":" — well done!"));
                }
                // Permission missing: do NOT mark notified and do not
                // attempt a system notification; granting permission
                // later must still deliver it.
                if(!sysOk) continue;
                notified.add(id);
                String name=badgeName(id,bn);
                String title=bn?"🏅 নতুন Badge অর্জন হয়েছে!":"🏅 New badge earned!";
                String body=bn?(name+" — আলহামদুলিল্লাহ!"):(name+" — well done!");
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
            sp.edit().putString("badges_notified",String.join(",",notified))
                    .putString("badges_inapp",String.join(",",inApp)).apply();
        }catch(Exception ignored){}
    }
    private static String badgeName(String id,boolean bn){
        int days=0;
        for(int i=0;i<Db.BADGE_STREAK_IDS.length;i++)
            if(Db.BADGE_STREAK_IDS[i].equals(id)) days=Db.BADGE_STREAK_TIERS[i];
        if(days<=0) return id;
        String icon=days>=1825?"💎":days>=1095?"🌟":days>=730?"🏆":days>=365?"👑"
                :days>=180?"🔥":days>=90?"💪":days>=30?"📅":days>=7?"🌱":"🎯";
        return bn?(icon+" টানা "+days+" দিন Goal পূরণ")
                 :(icon+" "+days+"-day goal streak");
    }

    // ---------- notifications ----------
    private void createChannels(){
        NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(nm==null) return;
        NotificationChannel live=new NotificationChannel(
                CH_LIVE,"Live Steps",NotificationManager.IMPORTANCE_LOW);
        live.setShowBadge(false);
        nm.createNotificationChannel(live);
        NotificationChannel alert=new NotificationChannel(
                CH_ALERT,"Goal & Badges",NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(alert);
    }
    private PendingIntent openAppIntent(){
        Intent i=new Intent(this,MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this,0,i,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private static String fmtElapsed(long sec){
        long h=sec/3600,m=(sec%3600)/60,s=sec%60;
        return h>0?String.format(Locale.US,"%d:%02d:%02d",h,m,s)
                :String.format(Locale.US,"%d:%02d",m,s);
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
            // notification off (or in the guard-stop race) keep it
            // minimal: no steps, no distance.
            b.setContentTitle("My Step Counter");
            b.setContentText(Prefs.paused(this)
                    ?(bn?"Step গোনা বন্ধ আছে":"Counting paused")
                    :(bn?"Step গোনা চলছে":"Counting steps"));
            return b.build();
        }
        long cdEnd=countdownEndTs(this);
        String activeKind=activeSessionKind(this);
        if(activeKind==null&&cdEnd>System.currentTimeMillis()){
            long remain=(cdEnd-System.currentTimeMillis()+999)/1000;
            String kind=sStr(Prefs.sp(this),"countdown_kind","");
            b.setContentTitle("run".equals(kind)?"🏃 Running":"🚶 Walking");
            b.setContentText(bn?("প্রস্তুত হোন… "+remain)
                    :("Get ready… "+remain));
            return b.build();
        }
        int steps=Db.get(this).day(Db.today()).steps;
        int goal=Prefs.goal(this);
        if(activeKind!=null){
            boolean paused=sessionPaused(this,activeKind);
            // Cumulative accounting: correct across midnight and with
            // paused-period steps excluded (today-minus-start was not).
            int sessSteps=sessionSteps(this,activeKind);
            String distSuffix=Prefs.hasDistanceEstimate(this)
                    ?" • "+Prefs.formatDistance(this,sessSteps):"";
            b.setContentTitle(activeKind.equals("run")?"🏃 Running":"🚶 Walking");
            b.setContentText(fmtElapsed(sessionElapsedSec(this,activeKind))
                    +" • "+sessSteps+" Steps"+distSuffix
                    +(paused?(bn?" • বিরতি":" • Paused"):""));
            Intent act=new Intent(this,RunActionReceiver.class);
            act.setAction(paused?"com.mashrafe.stepcounter.RESUME_SESSION"
                    :"com.mashrafe.stepcounter.PAUSE_SESSION");
            PendingIntent pi=PendingIntent.getBroadcast(this,paused?22:21,act,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null,
                    paused?(bn?"▶️ আবার শুরু":"▶️ Resume")
                          :(bn?"⏸️ বিরতি":"⏸️ Pause"),pi).build());
        }else{
            String distSuffix=Prefs.hasDistanceEstimate(this)
                    ?" • "+Prefs.formatDistance(this,steps):"";
            b.setContentTitle("My Step Counter");
            b.setContentText((goal>0?steps+" / "+goal+" Steps":steps+" Steps")
                    +distSuffix
                    +(Prefs.paused(this)?(bn?" • বন্ধ আছে":" • Paused"):""));
        }
        return b.build();
    }
    private void updateLiveNotification(boolean force){
        if(!canCount(this)) return;
        if(!Prefs.liveNotif(this)){
            // Keep only the minimal foreground notification; refresh it
            // on force (start/pause/midnight) but never push live steps.
            if(force) startForegroundCompat(buildLiveNotification(),true);
            return;
        }
        long now=System.currentTimeMillis();
        int steps=Db.get(this).day(Db.today()).steps;
        boolean inSession=activeSessionKind(this)!=null
                ||countdownEndTs(this)>now;
        // At most 1 s stale when the step count changed (instant feel
        // without spamming the notification shade every footstep).
        if(!force&&now-lastNotifAt<1_000) return;
        lastNotifAt=now; lastNotifSteps=steps;
        if(desiredFgsType()!=currentFgsType){
            startForegroundCompat(buildLiveNotification(),true);
            return;
        }
        NotificationManager nm=(NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if(nm!=null) nm.notify(1,buildLiveNotification());
    }

    // ---------- GPS route (opt-in, off by default, session-only) ----------
    private LocationManager lm;
    private Location lastGpsLoc;
    private long lastRoutePointAt=0;
    private boolean gpsRequested=false;
    private String gpsProvider=null;
    boolean sessionActive(){ return activeSessionKind(this)!=null; }
    private boolean gpsDesired(){
        if(!canCount(this)||Prefs.paused(this)) return false;
        if(!sBool(Prefs.sp(this),"gps_enabled",false)) return false;
        String kind=activeSessionKind(this);
        if(kind==null) return false;              // no session: no GPS
        if(sessionPaused(this,kind)) return false; // paused: no GPS
        return hasLocationPermission(this);
    }
    /** Reconcile requested location updates with gpsDesired(). Called
     *  on every start/refresh, session change and tick, so toggling
     *  GPS off (or pausing/ending the session) removes updates
     *  immediately instead of at some later restart. */
    private void syncGps(){
        try{
            boolean desired=gpsDesired();
            if(!desired){
                if(gpsRequested) stopGps();
                return;
            }
            if(lm==null) lm=(LocationManager)getSystemService(LOCATION_SERVICE);
            if(lm==null) return;
            String provider=null;
            if(hasFineLocation()
                    &&lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                provider=LocationManager.GPS_PROVIDER;
            else if(lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                provider=LocationManager.NETWORK_PROVIDER;
            if(provider==null){
                if(gpsRequested) stopGps();
                return;
            }
            if(gpsRequested&&provider.equals(gpsProvider)) return;
            if(gpsRequested) stopGps(); // provider switch
            lm.requestLocationUpdates(provider,5000,5f,gpsListener);
            gpsRequested=true;
            gpsProvider=provider;
            lastGpsLoc=null; // never count a jump from before this session
            lastRoutePointAt=0;
            // Location FGS type is now justified; upgrade if needed.
            startForegroundCompat(buildLiveNotification(),false);
        }catch(SecurityException e){
            gpsRequested=false; gpsProvider=null;
        }catch(Exception ignored){}
    }
    private void stopGps(){
        if(lm!=null){
            try{ lm.removeUpdates(gpsListener); }catch(Exception ignored){}
        }
        boolean was=gpsRequested;
        gpsRequested=false;
        gpsProvider=null;
        lastGpsLoc=null;
        lastRoutePointAt=0;
        lastAltitude=Float.NaN;
        // Downgrade the FGS type back to health-only once GPS stops
        // (only while we are legitimately running).
        if(was&&running&&canCount(this))
            startForegroundCompat(buildLiveNotification(),false);
    }
    private final LocationListener gpsListener=new LocationListener(){
        @Override public void onLocationChanged(Location loc){
            try{
                // Refuse to accrue outside an unpaused session, even if
                // this callback raced a toggle-off/pause removal.
                if(!gpsDesired()){ syncGps(); return; }
                if(loc.hasAccuracy()&&loc.getAccuracy()>50f) return;
                SharedPreferences sp=Prefs.sp(StepService.this);
                long now=System.currentTimeMillis();
                if(lastGpsLoc!=null){
                    float d=lastGpsLoc.distanceTo(loc);
                    long dtMs=Math.max(1,now-lastRoutePointAt);
                    double speedMs=d/(dtMs/1000.0);
                    if(d>=3&&d<200&&speedMs<=15){
                        sp.edit().putFloat("session_gps_m",
                                sFloat(sp,"session_gps_m",0)+d).apply();
                    }else if(d>=200||speedMs>15){
                        // Teleport/glitch point: ignore it entirely and
                        // keep the last good point as the anchor.
                        return;
                    }
                    if(d<5&&now-lastRoutePointAt<30_000){
                        lastGpsLoc=loc;
                        return; // too close for a new route point
                    }
                }
                lastGpsLoc=loc;
                lastRoutePointAt=now;
                // Weather location is only ever refreshed from an
                // accepted in-session point — no background GPS for it.
                sp.edit().putFloat("wx_lat",(float)loc.getLatitude())
                        .putFloat("wx_lon",(float)loc.getLongitude()).apply();
                String route=sStr(sp,"session_route","");
                String point=loc.getLatitude()+","+loc.getLongitude()+","+now;
                route=route.isEmpty()?point:route+";"+point;
                if(route.length()>120_000){
                    // Drop the oldest half at a point boundary.
                    int cut=route.indexOf(';',route.length()/2);
                    if(cut>0) route=route.substring(cut+1);
                }
                sp.edit().putString("session_route",route).apply();
            }catch(Exception ignored){}
        }
        @Override public void onStatusChanged(String p,int st,Bundle b){}
        @Override public void onProviderEnabled(String p){ syncGps(); }
        @Override public void onProviderDisabled(String p){ syncGps(); }
    };
}
