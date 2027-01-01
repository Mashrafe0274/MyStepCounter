package com.mashrafe.stepcounter;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationManager;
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
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    // theme colours (set in render)
    int BG,CARD,BORDER,TEXT,MUTED,ACCENT,ACCENT2,ONACCENT;
    String screen="home", param="";
    // Navigation history: each entry is {screen, param, scrollY} so Back
    // returns to the exact place the user left, not the top of the page.
    final ArrayList<String[]> stack=new ArrayList<>();
    // Scroll position remembered per root tab (bottom nav / drawer roots).
    final HashMap<String,Integer> tabScroll=new HashMap<>();
    ScrollView currentSv=null;      // ScrollView of the currently shown screen
    String currentKey=null;         // screen+"|"+param of the shown screen
    int pendingScroll=-1;           // scrollY to restore on next render (-1 = auto)
    String histTab="7";
    boolean expandPrivacy=false, expandAbout=false, expandDesign=false, drawerOpen=false;
    String searchQuery="";
    // Food List state survives detail visits (search/category/depth).
    String foodListQuery="", foodListCat="";
    int foodListShown=0;
    // Edit Details draft state is declared with the form code below.
    final Handler handler=new Handler(Looper.getMainLooper());
    boolean resumed=false;
    // Update popup on resume: true after onStop, so returning to the
    // foreground (next open) re-shows a pending update the user
    // cancelled with বাতিল/Cancel and re-checks for a newer one.
    boolean appWasStopped=false;
    boolean updatePopupDeferred=false;
    boolean updatePopupExplicitDeferred=false;
    boolean permAskDeferred=false;
    long lastAutoUpdateCheckAt=0;
    boolean refreshChain=false;
    boolean themeDark=true;
    boolean searchFocus=false;
    int searchSel=-1;
    int metronomeGen=0, breathingGen=0;
    // Performance caches (v1.8): density/text-scale/typefaces/avatar are
    // read/decoded once, not for every TextView and every render.
    float cachedDensity=0, cachedTextScale=1f;
    Typeface fontNormal=null, fontBold=null;
    String cachedAvatarUri=null;
    android.graphics.Bitmap cachedAvatarBmp=null, cachedDevBmp=null;
    View rootView=null, drawerOverlay=null;
    String lastHomeSig="";
    // One persistent host is the activity content view for the whole
    // session; screens swap INSIDE it in a single frame. Calling
    // setContentView() on every navigation dropped the old hierarchy
    // before the new one drew, flashing the near-black window
    // background (user bug 2026-12-30: black screen on button tap).
    FrameLayout contentHost=null;
    View splashOverlay=null; // splash kept on top while it fades out
    void setScreenView(View v){
        if(contentHost==null){
            contentHost=new FrameLayout(this);
            contentHost.setBackgroundColor(BG);
            setContentView(contentHost);
        }
        contentHost.setBackgroundColor(BG);
        if(v.getParent() instanceof ViewGroup)
            ((ViewGroup)v.getParent()).removeView(v);
        contentHost.removeAllViews();
        contentHost.addView(v,new FrameLayout.LayoutParams(-1,-1));
        if(splashOverlay!=null&&splashOverlay!=v){
            View ov=splashOverlay; splashOverlay=null;
            if(ov.getParent() instanceof ViewGroup)
                ((ViewGroup)ov.getParent()).removeView(ov);
            contentHost.addView(ov,new FrameLayout.LayoutParams(-1,-1));
            ov.animate().alpha(0f).translationY(-dp(24)).setDuration(420)
                .withEndAction(()->contentHost.removeView(ov)).start();
        }
    }
    int dialogStyle(){ return themeDark?R.style.DialogAnim:R.style.DialogAnimLight; }
    int iconBg(){ return Color.parseColor(themeDark?"#0A3D24":"#DCFCE7"); }

    SharedPreferences sp(){ return Prefs.sp(this); }
    boolean bn(){ return Prefs.bn(this); }
    String t(String bn,String en){ return bn()?bn:en; }
    int dp(float v){ if(cachedDensity==0) cachedDensity=getResources().getDisplayMetrics().density;
        return Math.round(v*cachedDensity); }
    float ts(float v){ return v*cachedTextScale; }

    String uiCacheKey="";
    void refreshUiCache(){
        String key=Prefs.textScale(this)+"|"+sp().getString("font","sans");
        if(key.equals(uiCacheKey)&&fontNormal!=null) return;
        uiCacheKey=key;
        cachedDensity=getResources().getDisplayMetrics().density;
        cachedTextScale=Prefs.textScale(this);
        String fam=sp().getString("font","sans");
        String family=fam.equals("serif")?"serif":fam.equals("rounded")?"sans-serif-rounded":"sans-serif";
        fontNormal=Typeface.create(family,Typeface.NORMAL);
        fontBold=Typeface.create(family,Typeface.BOLD);
    }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        // Android 13+ predictive/gesture Back: with
        // enableOnBackInvokedCallback=true in the manifest the system
        // delivers Back to this callback INSTEAD of onBackPressed().
        // Register exactly once here and delegate, so gesture/button
        // Back and the in-app back buttons all run the same single
        // history pop in onBackPressed() (no double-pop: nothing else
        // intercepts KEYCODE_BACK). Below API 33 the system calls
        // onBackPressed() directly as before.
        if(Build.VERSION.SDK_INT>=33){
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                this::onBackPressed);
        }
        refreshUiCache();
        // Walking/step counting is AUTOMATIC (user rule 2026-12-30): no
        // button to click. If the Physical Activity permission is already
        // granted, counting starts by itself; if not, a friendly Bangla
        // explanation + the system request appear automatically once,
        // after the splash (see maybeAutoAskActivityPermission). Other
        // permissions stay contextual to their feature.
        // Existing users (pre-1.4) must not be forced into Setup again;
        // true first open shows Setup once (see afterSplash).
        // first_open_at alone does NOT count: closing the app mid-Setup
        // must show Setup again next time, not skip it forever.
        boolean existingUser=sp().getBoolean("setup_done",false)
                ||Db.get(this).totalSteps()>0
                ||sp().getBoolean("height_set",false)
                ||Prefs.isNameSet(this)||Prefs.isGoalSet(this);
        if(existingUser) sp().edit().putBoolean("setup_done",true).apply();
        autoStartCounting();
        Reminders.scheduleAll(this);
        maybeAutoUpdateCheck();
        checkAutoBackup();
        checkBackupReminder();
        showSplash();
    }
    @Override protected void onResume(){
        super.onResume(); resumed=true;
        // Instant step display: the service calls this the moment a
        // footstep is counted; re-render Home/session at once instead
        // of waiting for the 1 s refresh tick.
        StepService.stepListener=()->{
            if(!resumed||!splashDone) return;
            if(screen.equals("home")||screen.equals("running")
                    ||screen.equals("walking")){
                lastHomeSig="";
                render();
            }
        };
        // Permission granted later (e.g. from system Settings) -> counting
        // starts by itself, no button needed.
        autoStartCounting();
        checkInstallResult();
        checkBadges();
        StepWidget.updateAllNow(this);
        StepService.refreshNotification(this);
        scheduleRefresh();
        // Resume = next open: a pending update (e.g. cancelled with
        // বাতিল last time) pops up again at once, and a fresh check
        // runs so a release published while we were in the background
        // is found immediately — not only on process restart or the
        // 15-minute background alarm. Checks are coalesced in
        // UpdateChecker, and a known pending popup needs no network.
        if(splashDone&&(appWasStopped||updatePopupDeferred
                ||updatePopupExplicitDeferred)){
            boolean explicit=updatePopupExplicitDeferred;
            appWasStopped=false;
            updatePopupDeferred=false;
            updatePopupExplicitDeferred=false;
            handler.post(()->{
                maybeShowUpdateSheet(explicit);
                if(!updateSheetShowing) maybeAutoUpdateCheck();
            });
        }
    }
    @Override protected void onStop(){
        super.onStop();
        appWasStopped=true;
    }
    @Override public void onConfigurationChanged(
            android.content.res.Configuration newConfig){
        super.onConfigurationChanged(newConfig);
        // System theme/font-size change: re-render in place. No Splash
        // restart, Edit Details draft (fields) is preserved.
        if(splashDone) render();
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        // Explicit notification tap -> show sheet even if auto/Stay gate
        // would suppress the automatic popup.
        boolean explicit=intent!=null
                &&intent.getBooleanExtra(UpdateChecker.EXTRA_OPEN_UPDATE,false);
        // Immediate: no artificial delay. If we are not resumed yet,
        // maybeShowUpdateSheet defers to onResume instead of showing
        // a dialog over a paused activity.
        handler.post(()->maybeShowUpdateSheet(explicit));
    }
    void checkInstallResult(){
        int st=InstallReceiver.lastStatus(this);
        if(st!=InstallReceiver.STATUS_NONE){
            String msg=InstallReceiver.lastMessage(this);
            InstallReceiver.clearLastResult(this);
            if(InstallReceiver.isFailure(st)){
                // Install cancelled/failed: Update can be retried at once.
                if(sheetUpdateBtn!=null) sheetUpdateBtn.setEnabled(true);
                if(sheetDismissBtn!=null) sheetDismissBtn.setEnabled(true);
                if(sheetCancelBtn!=null) sheetCancelBtn.setVisibility(View.GONE);
                if(sheetProgressLabel!=null)
                    sheetProgressLabel.setText(t("Install বাতিল/হয়নি — আবার Update চাপলে আবার চেষ্টা হবে।",
                        "Install cancelled/failed — tap Update to retry."));
                String reason=InstallReceiver.reason(this,st,msg);
                handler.postDelayed(()->infoDialog(
                        t("Update install হয়নি","Update not installed"),reason),400);
            }
        }
    }
    void checkBadges(){ StepService.checkBadges(this); }
    @Override protected void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    @Override protected void onPause(){
        super.onPause(); resumed=false;
        StepService.stepListener=null;
        stopMetronome(); breathingGen++;
    }
    void stopMetronome(){ metronomeOn=false; metronomeGen++; }
    private void scheduleRefresh(){
        if(refreshChain) return;
        refreshChain=true;
        handler.postDelayed(new Runnable(){
            @Override public void run(){
                if(!resumed){ refreshChain=false; return; }
                tickActiveSessions();
                // Never render over the Welcome splash: screen defaults to
                // "home", so the 1s tick used to replace the splash after
                // ~1s — the progress line never got to fill (user bug
                // 2026-12-30). The splash owns the screen for its 4.5s.
                if(!splashDone){ handler.postDelayed(this,1000); return; }
                // Performance: do NOT rebuild the whole screen every
                // second (that blocked taps). Home re-renders only when
                // steps/pause/goal/minute actually change; session
                // screens only while a session timer is running.
                if(screen.equals("home")){
                    Db.Day td=Db.get(MainActivity.this).day(Db.today());
                    String sig=td.steps+"|"+Prefs.paused(MainActivity.this)+"|"
                        +Prefs.goal(MainActivity.this)+"|"
                        +Calendar.getInstance().get(Calendar.MINUTE);
                    if(!sig.equals(lastHomeSig)){ lastHomeSig=sig; render(); }
                }else if(screen.equals("running")||screen.equals("walking")){
                    String kind=screen.equals("running")?"run":"walk";
                    if(sp().getLong(kind+"_start_ts",0)>0) render();
                }
                handler.postDelayed(this,1000);
            }
        },1000);
    }
    /** Session alerts (splits/voice/target/hydration/pace) even off-screen. */
    void tickActiveSessions(){
        for(String kind:new String[]{"run","walk"}){
            if(sp().getLong(kind+"_start_ts",0)>0&&!sessionPaused(kind)){
                int steps=sessionSteps(kind);
                sessionTick(kind,steps,Prefs.distanceM(this,steps),sessionElapsedSec(kind));
            }
        }
    }
    boolean activityPermOk(){
        return Build.VERSION.SDK_INT<29
            ||checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)
                ==PackageManager.PERMISSION_GRANTED;
    }
    boolean notifPermOk(){
        return Build.VERSION.SDK_INT<33
            ||checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                ==PackageManager.PERMISSION_GRANTED;
    }
    /** Friendly Bangla explanation first, then the system dialog. */
    void explainThenRequest(String title,String body,String[] perms,int code){
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(t("ঠিক আছে, চালু করুন","OK, enable"),
                    (d,w)->requestPermissions(perms,code))
            .setNegativeButton(t("এখন না","Not now"),null)
            .show();
    }
    /** Automatic counting: permission present -> service starts by itself. */
    void autoStartCounting(){
        if(activityPermOk()){
            StepService.setEnabled(this,true);
        }else{
            try{ StepService.start(this); }catch(Exception ignored){}
        }
    }
    /** Once only, automatically on app open (after splash / after Setup):
     *  friendly Bangla explanation, then the system permission request.
     *  No "enable counting" button anywhere. If denied/dismissed we never
     *  nag on later opens — Home shows a gentle note and the Permissions
     *  screen can retry. */
    void maybeAutoAskActivityPermission(){
        if(activityPermOk()){ autoStartCounting(); return; }
        if(sp().getBoolean("activity_perm_asked",false)) return;
        sp().edit().putBoolean("activity_perm_asked",true).apply();
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("👣 হাঁটার Step নিজে নিজেই গোনা হবে","👣 Walking steps count automatically"))
            .setMessage(t("কোনো বাটন চাপতে হবে না — হাঁটলেই Step গোনা হবে। শুধু ফোনের Physical Activity permission-টা লাগবে। এটা শুধু Step গোনার জন্য, আপনার তথ্য ফোনেই থাকবে, কোথাও পাঠানো হবে না। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
              "No button to press — steps count as you walk. Only the Physical Activity permission is needed, only for counting; your data stays on this phone. Tap Allow on the next screen."))
            .setPositiveButton(t("ঠিক আছে","OK"),
                    (d,w)->requestPermissions(
                        new String[]{Manifest.permission.ACTIVITY_RECOGNITION},7))
            .setNegativeButton(t("এখন না","Not now"),(d,w)->
                    Toast.makeText(this,t("ঠিক আছে। পরে দিতে চাইলে Menu → Permissions থেকে দিতে পারবেন।",
                        "No problem. You can allow it later from Menu → Permissions."),
                        Toast.LENGTH_LONG).show())
            .show();
    }
    /** Permissions-screen retry only (explicit user visit there). */
    void enableCounting(){
        if(activityPermOk()){
            StepService.setEnabled(this,true);
            Toast.makeText(this,t("✅ Step গোনা চালু আছে।","✅ Step counting is on."),
                    Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        sp().edit().putBoolean("activity_perm_asked",true).apply();
        explainThenRequest(t("👣 Step গোনার permission","👣 Step counting permission"),
            t("আপনার হাঁটা-দৌড়ের Step গুনতে ফোনের Physical Activity permission লাগবে। এটা শুধু Step গোনার জন্য — আপনার তথ্য ফোনেই থাকবে, কোথাও পাঠানো হবে না। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
              "Counting your steps needs the Physical Activity permission. It is only for counting — your data stays on this phone. Tap Allow on the next screen."),
            new String[]{Manifest.permission.ACTIVITY_RECOGNITION},7);
    }
    void enableNotifications(){
        if(notifPermOk()) return;
        explainThenRequest(t("🔔 Notification চালু করুন","🔔 Enable notifications"),
            t("Goal পূরণ, Reminder আর নতুন Update-এর খবর জানাতে Notification permission লাগবে। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
              "Goal, reminder and update alerts need the Notification permission. Tap Allow on the next screen."),
            new String[]{Manifest.permission.POST_NOTIFICATIONS},8);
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
        boolean anyGranted=false, fineGranted=false;
        for(int i=0;i<g.length;i++){
            if(g[i]==PackageManager.PERMISSION_GRANTED){
                anyGranted=true;
                if(i<p.length&&Manifest.permission.ACCESS_FINE_LOCATION.equals(p[i]))
                    fineGranted=true;
            }
        }
        if(rc==7&&anyGranted){
            StepService.setEnabled(this,true);
            Toast.makeText(this,t("✅ Step গোনা চালু হয়েছে।","✅ Step counting enabled."),Toast.LENGTH_SHORT).show();
        }else if(rc==8&&anyGranted){
            Toast.makeText(this,t("✅ Notification চালু হয়েছে।","✅ Notifications enabled."),Toast.LENGTH_SHORT).show();
            // Goal/badge alerts earned while permission was missing go out now.
            checkBadges();
        }else if(rc==9){
            boolean gpsPending=sp().getBoolean("gps_pending",false);
            boolean wxPending=sp().getBoolean("wx_perm_pending",false);
            sp().edit().putBoolean("gps_pending",false)
                    .putBoolean("wx_perm_pending",false).apply();
            if(gpsPending){
                if(fineGranted){
                    sp().edit().putBoolean("gps_enabled",true).apply();
                    StepService.onGpsSettingChanged(this);
                    Toast.makeText(this,t("✅ GPS Route চালু হয়েছে।","✅ GPS route enabled."),Toast.LENGTH_SHORT).show();
                }else if(anyGranted){
                    // Approximate only: enough for weather, not for a route.
                    Toast.makeText(this,t("শুধু আনুমানিক (Approximate) Location দেওয়া হয়েছে — GPS Route-এর জন্য Precise Location লাগবে। আবহাওয়ার জন্য এটাই চলবে।",
                        "Only approximate location was granted — GPS route needs precise location. Weather works with approximate."),
                        Toast.LENGTH_LONG).show();
                }else{
                    Toast.makeText(this,t("Location দেওয়া হয়নি, GPS Route বন্ধই থাকল।",
                        "Location not granted; GPS route stays off."),Toast.LENGTH_LONG).show();
                }
            }
            if(wxPending){
                if(anyGranted){
                    // Weather permission must never switch GPS route on.
                    if(Weather.isApproximateOnly(this))
                        Toast.makeText(this,t("আনুমানিক Location দিয়ে আবহাওয়া আনা হচ্ছে — শহরটা মোটামুটি ঠিক থাকবে।",
                            "Fetching weather with approximate location."),
                            Toast.LENGTH_LONG).show();
                    fetchWeatherByLocation();
                }else{
                    Toast.makeText(this,t("Location দেওয়া হয়নি। শহরের নাম দিয়েও আবহাওয়া দেখা যাবে।",
                        "Location not granted. You can use a city name for weather."),
                        Toast.LENGTH_LONG).show();
                }
            }
            if(!gpsPending&&!wxPending&&anyGranted)
                Toast.makeText(this,t("✅ Location চালু হয়েছে।","✅ Location enabled."),Toast.LENGTH_SHORT).show();
        }else if(rc==7){
            Toast.makeText(this,t("ঠিক আছে। পরে দিতে চাইলে Menu → Permissions থেকে দিতে পারবেন।",
                    "No problem. You can allow it later from Menu → Permissions."),Toast.LENGTH_LONG).show();
        }
        render();
    }
    /** Weather Location button flow: explain, request fine+coarse, then
     *  fetchCurrentLocation on ANY grant. Never enables GPS route. */
    void weatherLocationTapped(){
        if(Weather.hasLocationPermission(this)){
            if(Weather.isApproximateOnly(this))
                Toast.makeText(this,t("আনুমানিক Location দিয়ে আবহাওয়া আনা হচ্ছে।",
                    "Fetching weather with approximate location."),Toast.LENGTH_SHORT).show();
            fetchWeatherByLocation();
            return;
        }
        sp().edit().putBoolean("wx_perm_pending",true).apply();
        explainThenRequest(t("📍 আবহাওয়ার Location","📍 Weather location"),
            t("আপনার জায়গার আবহাওয়া আনতে Location permission লাগবে। শুধু আবহাওয়ার জন্যই ব্যবহার হবে — GPS Route এতে চালু হবে না। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন; আনুমানিক (Approximate) দিলেও আবহাওয়া চলবে।",
              "Weather for your place needs Location permission, used only for weather — this does not turn GPS route on. Tap Allow next; approximate location is enough."),
            new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION},9);
    }
    void fetchWeatherByLocation(){
        Toast.makeText(this,t("আবহাওয়া আনা হচ্ছে…","Fetching weather…"),Toast.LENGTH_SHORT).show();
        Weather.fetchCurrentLocation(this,(ok,err)->handler.post(()->{
            if(ok) Toast.makeText(this,t("✅ আবহাওয়া হালনাগাদ হয়েছে।","✅ Weather updated."),
                    Toast.LENGTH_SHORT).show();
            else if("location_off".equals(err))
                Toast.makeText(this,t("ফোনের Location বন্ধ আছে। Location চালু করুন, অথবা শহরের নাম দিন।",
                    "Device location is off. Turn it on, or enter a city."),Toast.LENGTH_LONG).show();
            else Toast.makeText(this,t("আবহাওয়া আনা যায়নি। Internet দেখে আবার চেষ্টা করুন, অথবা শহরের নাম দিন।",
                    "Could not fetch weather. Check internet or enter a city."),Toast.LENGTH_LONG).show();
            render();
        }));
    }
    /** Global counting pause/resume: service re-syncs session/GPS/notification. */
    void setGlobalPaused(boolean paused){
        sp().edit().putBoolean("paused",paused).apply();
        if(paused) Prefs.clearCadence(this);
        StepService.onSessionChanged(this);
        StepWidget.updateAllNow(this);
    }
    private void maybeAutoUpdateCheck(){
        UpdateChecker.scheduleBackground(this);
        if(!UpdateChecker.autoCheckOn(this)) return;
        // Debounce only duplicate triggers within seconds (create +
        // resume + splash); a real return to the app always re-checks.
        // Offline/rate-limit failures stay silent here — a known
        // pending popup is shown from stored data regardless.
        long now=System.currentTimeMillis();
        if(now-lastAutoUpdateCheckAt<10000) return;
        lastAutoUpdateCheckAt=now;
        UpdateChecker.check(this,(ok,tag,url,err)->{
            if(ok && UpdateChecker.isNewer(this,tag))
                handler.post(this::maybeShowUpdateSheet);
        });
    }

    int curScroll(){ return currentSv!=null?currentSv.getScrollY():0; }
    // Push the page being left onto the Back history. Consecutive
    // duplicates collapse (scroll refreshed) and history is capped so
    // endless tab switching cannot grow it without bound.
    void pushHistory(){
        String[] top=stack.isEmpty()?null:stack.get(stack.size()-1);
        if(top!=null&&top[0].equals(screen)&&top[1].equals(param)){
            top[2]=String.valueOf(curScroll());
            return;
        }
        stack.add(new String[]{screen,param,String.valueOf(curScroll())});
        while(stack.size()>60) stack.remove(0);
    }
    void go(String s){ go(s,""); }
    void go(String s,String p){
        if(screen.equals("editdetails")&&editDirty()&&!s.equals("editdetails")){
            confirmLeaveEditDetails(()->{ clearEditDraft(); go(s,p); }); return;
        }
        if(!s.equals("running")&&!s.equals("walking")) stopMetronome();
        if(!s.equals("guides")) breathingGen++;
        if(screen.equals(s)&&param.equals(p)) { render(); return; }
        // Remember where we are leaving from, so Back lands right back here.
        drawerOpen=false; drawerOverlay=null;
        pushHistory();
        screen=s; param=p; pendingAnim=true; pendingScroll=0; render();
    }
    void goRoot(String s){
        if(screen.equals("setup")&&!s.equals("setup"))
            sp().edit().putBoolean("setup_done",true).apply();
        if(screen.equals("editdetails")&&editDirty()&&!s.equals("editdetails")){
            confirmLeaveEditDetails(()->{ clearEditDraft(); goRoot(s); }); return;
        }
        stopMetronome(); breathingGen++;
        drawerOpen=false; drawerOverlay=null;
        // Switching root tabs: keep each tab's scroll position.
        tabScroll.put(screen+"|"+param,curScroll());
        if(screen.equals(s)&&param.isEmpty()){ render(); return; }
        // Back must return to the EXACT previous page, root tabs and
        // Home included: push where we are leaving from instead of
        // clearing history. One exception: the one-time Setup page is
        // finished for good once left, so it is never pushed (Back
        // from Home after Setup must exit, not reopen Setup).
        if(!screen.equals("setup")) pushHistory();
        screen=s; param=""; pendingAnim=true;
        Integer y=tabScroll.get(s+"|");
        pendingScroll=y!=null?y:0;
        render();
    }
    @Override public void onBackPressed(){
        if(drawerOpen){ hideDrawer(); return; }
        if(screen.equals("editdetails")&&editDirty()){
            confirmLeaveEditDetails(this::leaveEditDetails); return;
        }
        if(!stack.isEmpty()){
            // Pop the exact previous page; never push the page being
            // left, so repeated Back walks history backwards only.
            String[] prev=stack.remove(stack.size()-1);
            drawerOpen=false; drawerOverlay=null;
            screen=prev[0]; param=prev[1];
            pendingScroll=prev.length>2?parseScroll(prev[2]):0;
            pendingAnim=true;
            render();
        }else if(!screen.equals("home")){
            // No history left but not on Home (e.g. first page shown
            // was not Home): go Home directly WITHOUT pushing, so the
            // next Back exits instead of ping-ponging back here.
            if(screen.equals("setup"))
                sp().edit().putBoolean("setup_done",true).apply();
            stopMetronome(); breathingGen++;
            drawerOpen=false; drawerOverlay=null;
            tabScroll.put(screen+"|"+param,curScroll());
            screen="home"; param=""; pendingAnim=true;
            Integer y=tabScroll.get("home|");
            pendingScroll=y!=null?y:0;
            render();
        }else super.onBackPressed(); // history empty on Home: exit
    }
    int parseScroll(String v){ try{ return Integer.parseInt(v); }catch(Exception e){ return 0; } }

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
        if(fontNormal==null) refreshUiCache();
        v.setTypeface(bold?fontBold:fontNormal);
        v.setLineSpacing(0,1.12f);
        return v;
    }
    LinearLayout col(){ LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row(){ LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    void pad(View v,int l,int t,int r,int b){ v.setPadding(dp(l),dp(t),dp(r),dp(b)); }
    LinearLayout.LayoutParams lp(int w,int h){ return new LinearLayout.LayoutParams(w,h); }
    LinearLayout.LayoutParams lpW(){ return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT); }
    void gap(LinearLayout parent,int h){ View v=new View(this); v.setLayoutParams(lp(1,dp(h))); parent.addView(v); }

    boolean animOn(){ return sp().getBoolean("animation_on",true); }
    boolean pendingAnim=true;
    boolean animatingNow=false;
    int cardAnimIndex=0;
    LinearLayout card(LinearLayout parent){
        LinearLayout c=col();
        c.setBackground(roundBg(CARD,BORDER,20));
        pad(c,15,14,15,14);
        LinearLayout.LayoutParams p=lpW(); p.bottomMargin=dp(11);
        parent.addView(c,p);
        if(animOn()&&animatingNow&&cardAnimIndex<6){
            // Slide only — never alpha 0. Cards starting invisible over
            // the near-black background looked like a black-screen flash
            // on every button tap (user bug 2026-12-30).
            int delay=cardAnimIndex*18;
            c.setTranslationY(dp(8));
            c.animate().translationY(0f).setStartDelay(delay)
                    .setDuration(170).start();
        }
        cardAnimIndex++;
        return c;
    }
    TextView pill(String s){
        TextView v=tv(s,11,true,ACCENT2);
        v.setBackground(roundBg(Color.TRANSPARENT,ACCENT,999));
        pad(v,9,4,9,4);
        return v;
    }
    /** Distinct source line: divider + 📚 + bold "Source:" + italic text,
     *  so it never blends into the content above it. */
    void sourceLine(LinearLayout parent,String text){
        gap(parent,10);
        View div=new View(this);
        div.setLayoutParams(lp(-1,dp(1)));
        div.setBackgroundColor(BORDER);
        parent.addView(div);
        gap(parent,7);
        LinearLayout r=row();
        r.setGravity(Gravity.TOP);
        r.addView(tv("📚 ",12,false,MUTED));
        TextView lab=tv("Source: ",11.5f,true,ACCENT2);
        r.addView(lab);
        TextView body=tv(text,11.5f,false,MUTED);
        body.setTypeface(Typeface.create(fontNormal,Typeface.ITALIC));
        r.addView(body,new LinearLayout.LayoutParams(0,-2,1f));
        parent.addView(r);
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
    /** User avatar: only the photo the USER picked (user_photo_uri).
     *  No picture is pre-filled — with no photo it shows initials once a
     *  name is set, otherwise a neutral person placeholder. The bundled
     *  developer picture is used only by developerAvatarView(). */
    View avatarView(int sizeDp){
        String uri=sp().getString("user_photo_uri","");
        if(uri!=null&&!uri.isEmpty()){
            try{
                if(!uri.equals(cachedAvatarUri)){
                    cachedAvatarUri=uri;
                    cachedAvatarBmp=decodeUriBitmap(Uri.parse(uri),256);
                }
                if(cachedAvatarBmp!=null) return circleImage(cachedAvatarBmp,sizeDp);
            }catch(Exception ignored){}
        }
        boolean named=Prefs.isNameSet(this);
        TextView v=tv(named?initials():"👤",sizeDp*(named?0.36f:0.44f),true,Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setLayoutParams(lp(dp(sizeDp),dp(sizeDp)));
        v.setBackground(roundBg(Color.parseColor("#4C1D95"),ACCENT,999));
        return v;
    }
    /** Developer credit picture (separate from the user's profile photo). */
    View developerAvatarView(int sizeDp){
        try{
            if(cachedDevBmp==null)
                cachedDevBmp=BitmapFactory.decodeResource(getResources(),R.drawable.profile);
            if(cachedDevBmp!=null) return circleImage(cachedDevBmp,sizeDp);
        }catch(Exception ignored){}
        TextView v=tv("M",sizeDp*0.36f,true,Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setLayoutParams(lp(dp(sizeDp),dp(sizeDp)));
        v.setBackground(roundBg(Color.parseColor("#4C1D95"),ACCENT,999));
        return v;
    }
    View circleImage(android.graphics.Bitmap bmp,int sizeDp){
        ImageView iv=new ImageView(this);
        iv.setImageBitmap(bmp);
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
    }
    android.graphics.Bitmap decodeUriBitmap(Uri uri,int maxPx)throws Exception{
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        try(InputStream is=getContentResolver().openInputStream(uri)){
            BitmapFactory.decodeStream(is,null,bounds);
        }
        int sample=1;
        while(bounds.outWidth/sample>maxPx||bounds.outHeight/sample>maxPx) sample*=2;
        BitmapFactory.Options opt=new BitmapFactory.Options();
        opt.inSampleSize=sample;
        try(InputStream is=getContentResolver().openInputStream(uri)){
            return BitmapFactory.decodeStream(is,null,opt);
        }
    }
    /**
     * Open the Photos/Gallery app for picking a single image — never the
     * file manager (user request, 2026-12-30). Used for every image pick
     * in the app: profile photo (47), session photo (45) and the bug
     * report screenshot (48).
     *
     * Order of attempts:
     * 1. ACTION_PICK_IMAGES — Android's Photo Picker (built into
     *    Android 13+, backported to some Android 11/12 phones). Shows
     *    photos directly, needs no storage permission.
     * 2. ACTION_PICK on MediaStore images — opens the Gallery/Photos
     *    app on phones without the Photo Picker.
     * 3. ACTION_GET_CONTENT for images, last resort only, so a photo
     *    can still be picked on a phone with no gallery handler.
     * ACTION_OPEN_DOCUMENT is deliberately not used for images because
     * it opens the file manager, where photos are hard to find.
     * Each step is tried by actually starting it: resolveActivity()
     * can wrongly return null under Android 11+ package visibility,
     * which used to skip straight to the file-manager-style chooser.
     */
    void launchPhotoPicker(int requestCode){
        Intent picker=new Intent("android.provider.action.PICK_IMAGES");
        picker.setType("image/*");
        try{
            startActivityForResult(picker,requestCode);
            return;
        }catch(Exception ignored){}
        Intent gallery=new Intent(Intent.ACTION_PICK);
        gallery.setDataAndType(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "image/*");
        gallery.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{
            startActivityForResult(gallery,requestCode);
            return;
        }catch(Exception ignored){}
        Intent fallback=new Intent(Intent.ACTION_GET_CONTENT);
        fallback.addCategory(Intent.CATEGORY_OPENABLE);
        fallback.setType("image/*");
        fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{
            startActivityForResult(
                    Intent.createChooser(fallback,
                            t("ছবি বেছে নিন","Choose a photo")),
                    requestCode);
        }catch(Exception e){
            Toast.makeText(this,t("ছবি বাছার কোনো অ্যাপ পাওয়া যায়নি।",
                    "No app found for choosing a photo."),Toast.LENGTH_LONG).show();
            if(requestCode==47) editPhotoPicking=false;
            if(requestCode==45) pendingPhotoSessionId=0;
            if(requestCode==48) sendBugEmail(null);
        }
    }
    void pickProfilePhoto(){ launchPhotoPicker(47); }

    /**
     * Copy a picked image into this app's private storage and return a
     * file:// Uri string for the copy. The Photo Picker grants only
     * temporary read access, so storing the original Uri would break
     * later; the copy keeps working with no storage permission and is
     * not affected if the original photo is moved or deleted.
     */
    String copyPickedPhoto(Uri source,String prefix)throws Exception{
        String mime=getContentResolver().getType(source);
        if(mime!=null&&!mime.startsWith("image/"))
            throw new Exception("not an image");
        File dir=new File(getFilesDir(),"photos");
        if(!dir.isDirectory()&&!dir.mkdirs())
            throw new Exception("cannot create photo folder");
        String ext=android.webkit.MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(mime==null?"":mime);
        if(ext==null||ext.isEmpty()) ext="jpg";
        String base=prefix+"_"+System.currentTimeMillis()+"_"
                +Math.abs(new java.util.Random().nextInt());
        File tmp=new File(dir,base+".part");
        File out=new File(dir,base+"."+ext);
        try{
            long copied=0;
            try(InputStream is=getContentResolver().openInputStream(source);
                OutputStream os=new FileOutputStream(tmp)){
                if(is==null) throw new Exception("cannot open photo");
                byte[] buf=new byte[32768]; int n;
                while((n=is.read(buf))>0){ os.write(buf,0,n); copied+=n; }
            }
            if(copied<=0) throw new Exception("empty photo");
            BitmapFactory.Options bounds=new BitmapFactory.Options();
            bounds.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(),bounds);
            if(bounds.outWidth<=0||bounds.outHeight<=0)
                throw new Exception("not a readable image");
            if(!tmp.renameTo(out)) throw new Exception("cannot save photo");
            return Uri.fromFile(out).toString();
        }catch(Exception e){
            // Never leave a partial copy behind.
            try{ if(tmp.exists()) tmp.delete(); }catch(Exception ignored){}
            try{ if(out.exists()) out.delete(); }catch(Exception ignored){}
            throw e;
        }
    }
    /** Delete a photo copy owned by this app (never a user/gallery file). */
    void deleteAppPhotoCopy(String uriString){
        if(uriString==null||uriString.isEmpty()) return;
        try{
            Uri uri=Uri.parse(uriString);
            if(!"file".equals(uri.getScheme())||uri.getPath()==null) return;
            File photosDir=new File(getFilesDir(),"photos").getCanonicalFile();
            File file=new File(uri.getPath()).getCanonicalFile();
            if(file.getParentFile()!=null
                    &&photosDir.equals(file.getParentFile())&&file.isFile())
                file.delete();
        }catch(Exception ignored){}
    }
    String initials(){
        String n=Prefs.name(this).trim();
        if(n.isEmpty()) return "";
        String[] parts=n.split("\\s+");
        String s=parts[0].substring(0,1).toUpperCase(Locale.US);
        if(parts.length>1) s+=parts[parts.length-1].substring(0,1).toUpperCase(Locale.US);
        return s;
    }
    View iconBtn(String emoji,int badge,Runnable onClick){
        FrameLayout f=new FrameLayout(this);
        int box=Math.max(36,Math.round(36*Prefs.textScale(this)));
        f.setLayoutParams(lp(dp(box),dp(box)));
        TextView v=tv(emoji,15,false,TEXT);
        v.setIncludeFontPadding(false); v.setSingleLine(true);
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
        float shownPct=0f;
        Ring(float pct,String center,String sub){ super(MainActivity.this);
            this.pct=pct; this.center=center; this.sub=sub;
            setLayoutParams(lp(dp(108),dp(108)));
            if(animOn()){
                android.animation.ValueAnimator va=
                        android.animation.ValueAnimator.ofFloat(0f,pct);
                va.setDuration(700);
                va.addUpdateListener(a->{ shownPct=(float)a.getAnimatedValue(); invalidate(); });
                va.start();
            }else shownPct=pct;
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            float size=Math.min(getWidth(),getHeight());
            float stroke=dp(11);
            RectF r=new RectF(stroke/2+dp(2),stroke/2+dp(2),size-stroke/2-dp(2),size-stroke/2-dp(2));
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(stroke); p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(BORDER); c.drawArc(r,0,360,false,p);
            p.setColor(ACCENT); c.drawArc(r,-90,360*Math.min(1f,shownPct),false,p);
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

    void applyThemeColors(){
        String appearance=sp().getString("appearance","dark");
        boolean systemDark=(getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        String theme=appearance.equals("system")?(systemDark?"dark":"light"):appearance;
        boolean dark=!theme.equals("light");
        themeDark=dark;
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
            BORDER=Color.parseColor("#7FBF97"); TEXT=Color.parseColor("#0B2E1A");
            MUTED=Color.parseColor("#33543F");
        }
        // Status/navigation bars match the chosen theme (Light included).
        try{
            android.view.Window win=getWindow();
            // Window background follows the theme, so any uncovered
            // frame is the app colour — never a black flash.
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
            win.setStatusBarColor(BG);
            win.setNavigationBarColor(BG);
            int flags=win.getDecorView().getSystemUiVisibility();
            if(dark) flags&=~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    |View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            else flags|=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    |View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            win.getDecorView().setSystemUiVisibility(flags);
        }catch(Exception ignored){}
        String accentName=sp().getString("accent","green");
        switch(accentName){
            case "blue": ACCENT=Color.parseColor("#0EA5E9"); ACCENT2=Color.parseColor(dark?"#38BDF8":"#0369A1"); break;
            case "purple": ACCENT=Color.parseColor("#8B5CF6"); ACCENT2=Color.parseColor(dark?"#A78BFA":"#6D28D9"); break;
            case "orange": ACCENT=Color.parseColor("#F97316"); ACCENT2=Color.parseColor(dark?"#FB923C":"#C2410C"); break;
            case "pink": ACCENT=Color.parseColor("#EC4899"); ACCENT2=Color.parseColor(dark?"#F472B6":"#BE185D"); break;
            default: ACCENT=Color.parseColor("#22C55E"); ACCENT2=Color.parseColor(dark?"#4ADE80":"#16A34A");
        }
        ONACCENT=Color.parseColor("#FFFFFF");
        if(sp().getString("bgdesign","classic").equals("plain")) BORDER=CARD;

    }

    // ---------- render root ----------
    void render(){
        refreshUiCache();
        animatingNow=pendingAnim; pendingAnim=false;
        cardAnimIndex=0;
        // Decide scroll position for the screen being built:
        // explicit restore (Back / tab switch / forward-to-top) wins;
        // an in-place re-render of the same screen keeps its position
        // (expand/collapse, toggles, drawer, 1s refresh) instead of
        // jumping to the top.
        final String key=screen+"|"+param;
        final int restoreY;
        if(pendingScroll>=0) restoreY=pendingScroll;
        else if(key.equals(currentKey)) restoreY=curScroll();
        else restoreY=0;
        pendingScroll=-1;
        applyThemeColors();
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
            case "runsettings": screenRunSettings(content); break;
            case "runstats": screenRunStats(content); break;
            case "guides": screenGuides(content); break;
            case "weightlog": screenWeightLog(content); break;
            case "water": HealthFeatures.screenWater(this,content); break;
            case "sleep": HealthFeatures.screenSleep(this,content); break;
            case "food": HealthFeatures.screenFood(this,content); break;
            case "foodlist": FoodList.screenFoodList(this,content); break;
            case "fooddetail": FoodList.screenFoodDetail(this,content,param); break;
            case "routemap": screenRouteMap(content,param); break;
            case "setup": screenSetup(content); break;
            case "profile": screenProfile(content); break;
            case "editdetails": screenEditDetails(content); break;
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
            case "features": screenFeatures(content); break;
            case "daycount": screenDayCount(content); break;
            case "reminders": screenReminders(content); break;
            case "permissions": screenPermissions(content); break;
            case "help": screenHelp(content); break;
            default: screenHome(content);
        }
        rootView=root;
        if(drawerOpen){
            FrameLayout frame=new FrameLayout(this);
            frame.addView(root);
            View dim=new View(this);
            dim.setBackgroundColor(Color.parseColor("#99000000"));
            dim.setOnClickListener(v->hideDrawer());
            frame.addView(dim,new FrameLayout.LayoutParams(-1,-1));
            View drawer=drawerPanel();
            frame.addView(drawer);
            drawerOverlay=frame;
            setScreenView(frame);
            if(animOn()&&animatingNow){
                drawer.setTranslationX(-getResources().getDisplayMetrics().widthPixels*0.84f);
                drawer.animate().translationX(0f).setDuration(260).start();
            }
        }else{
            drawerOverlay=null;
            setScreenView(root);
        }
        currentSv=sv; currentKey=key;
        if(restoreY>0){
            // Restore after layout so the content height is known.
            sv.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener(){
                    @Override public void onGlobalLayout(){
                        sv.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        sv.scrollTo(0,restoreY);
                    }
                });
            sv.post(()->sv.scrollTo(0,restoreY));
        }
    }

    View topBar(){
        LinearLayout bar=row();
        pad(bar,12,10,12,6);
        boolean isSettings=screen.equals("settings")||screen.equals("developer")||screen.equals("privacy");
        boolean isHome=screen.equals("home");
        if(isHome){
            bar.addView(iconBtn("☰",0,this::showDrawer));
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
            bar.addView(iconBtn("☰",0,this::showDrawer));
            gapH(bar,6);
            if(!stack.isEmpty()||(!screen.equals("home")&&!screen.equals("setup"))){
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
            case "runsettings": return t("Run Settings","Run Settings");
            case "runstats": return t("Run-এর হিসাব","Run Stats");
            case "guides": return t("গাইড ও Plan","Guides & Plans");
            case "weightlog": return t("ওজনের হিসাব","Weight Log");
            case "water": return t("পানির হিসাব","Water Intake");
            case "sleep": return t("ঘুমের হিসাব","Sleep Log");
            case "food": return t("খাবারের ক্যালোরি","Food Calories");
            case "foodlist": return t("খাবারের তালিকা","Food List");
            case "fooddetail": return t("খাবারের বিবরণ","Food Details");
            case "routemap": return t("GPS Route","GPS Route");
            case "profile": return "Profile";
            case "editdetails": return t("তথ্য বদলান","Edit Details");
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
            case "features": return t("সব Feature","All Features");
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
            case "editdetails": return t("সব তথ্য এক পেজে, এক Save","All details, one page, one Save");
            case "privacy": return t("তথ্য থাকে শুধু আপনার ফোনে","Your data stays on your phone");
            case "daycount": return t("মোট সক্রিয় দিন ও Streak","Total active days & streak");
            case "reminders": return t("হাঁটা ও Goal-এর Reminder","Walk & goal reminders");
            case "permissions": return t("কোন অনুমতি কেন লাগে","Why each permission is needed");
            case "help": return t("কীভাবে কাজ করে, সাধারণ প্রশ্ন","How it works, FAQ");
            case "water": return t("প্রতিদিন কত পানি খেলেন","How much water you drink");
            case "sleep": return t("কখন ঘুমালেন, কখন উঠলেন","Bedtime and wake time");
            case "food": return t("বাংলাদেশি খাবারের ক্যালোরি","Bangladeshi food calories");
            case "foodlist": return t("সব খাবার, ক্যালোরি ও Scientific নাম","All foods, calories & scientific names");
            case "fooddetail": return t("ক্যালোরি, প্রোটিন, ফ্যাট","Calories, protein, fat");
            default: return t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy");
        }
    }
    /** Open the Menu drawer as an overlay over the CURRENT screen —
     *  no full screen rebuild, so it opens instantly. */
    void showDrawer(){
        if(drawerOpen||rootView==null) return;
        drawerOpen=true;
        FrameLayout frame=new FrameLayout(this);
        if(rootView.getParent() instanceof ViewGroup)
            ((ViewGroup)rootView.getParent()).removeView(rootView);
        frame.addView(rootView);
        View dim=new View(this);
        dim.setBackgroundColor(Color.parseColor("#99000000"));
        dim.setOnClickListener(v->hideDrawer());
        frame.addView(dim,new FrameLayout.LayoutParams(-1,-1));
        View drawer=drawerPanel();
        frame.addView(drawer);
        drawerOverlay=frame;
        setScreenView(frame);
        if(animOn()){
            drawer.setTranslationX(-getResources().getDisplayMetrics().widthPixels*0.84f);
            drawer.animate().translationX(0f).setDuration(220).start();
        }
    }
    void hideDrawer(){
        if(!drawerOpen) return;
        drawerOpen=false; drawerOverlay=null;
        if(rootView!=null){
            if(rootView.getParent() instanceof ViewGroup)
                ((ViewGroup)rootView.getParent()).removeView(rootView);
            setScreenView(rootView);
        }else render();
    }
    void showMenu(){
        String[] items={"🏠 Home","📅 History","🏆 Records","👤 Profile","⚙️ Settings",
                "🔍 "+t("খুঁজুন","Search"),"🔔 "+t("নোটিফিকেশন","Notifications"),
                "📊 "+t("ঘণ্টা অনুযায়ী","Hourly"),"ℹ️ About","👨‍💻 Developer Info"};
        String[] dest={"home","history","records","profile","settings","search","notifs","hourly","about","developer"};
        new AlertDialog.Builder(this,dialogStyle()).setTitle("My Step Counter")
                .setItems(items,(d,w)->{
                    if(dest[w].equals("home")||dest[w].equals("history")||dest[w].equals("records")
                            ||dest[w].equals("profile")||dest[w].equals("settings")) goRoot(dest[w]);
                    else go(dest[w]);
                }).show();
    }

    View bottomNav(){
        // The centre Step button is raised above the pill, so the outer
        // frame reserves real space for the raised part and the button is
        // overlaid inside those bounds. (A negative top margin inside the
        // pill got clipped by the pill's edge — user screenshot 2026-12-30.)
        FrameLayout outer=new FrameLayout(this);
        outer.setClipChildren(false);
        outer.setClipToPadding(false);
        LinearLayout nav=row();
        nav.setBackground(roundBg(CARD,BORDER,999));
        nav.setClipChildren(false);
        nav.setClipToPadding(false);
        pad(nav,6,6,6,6);
        nav.addView(navItem("🏠","Home",screen.equals("home"),()->goRoot("home")));
        nav.addView(navItem("📅","History",screen.equals("history"),()->goRoot("history")));
        // spacer keeps the four items evenly placed around the centre button
        View spacer=new View(this);
        spacer.setLayoutParams(lp(dp(56),dp(1)));
        nav.addView(spacer);
        nav.addView(navItem("👤","Profile",screen.equals("profile"),()->goRoot("profile")));
        nav.addView(navItem("⚙️","Settings",screen.equals("settings"),()->goRoot("settings")));
        FrameLayout.LayoutParams np=new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        np.leftMargin=dp(10); np.rightMargin=dp(10);
        np.topMargin=dp(20); np.bottomMargin=dp(10);
        outer.addView(nav,np);
        // centre raised footprints button — fully inside the outer frame
        TextView centre=tv("👣",23,false,ONACCENT);
        centre.setGravity(Gravity.CENTER);
        centre.setIncludeFontPadding(false);
        centre.setSingleLine(true);
        centre.setBackground(roundBg(ACCENT,ACCENT,999));
        centre.setElevation(dp(6));
        centre.setContentDescription(t("Step","Step"));
        centre.setOnClickListener(v->go("quick"));
        FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(dp(56),dp(56));
        cp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
        outer.addView(centre,cp);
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
        if(active){
            l.setBackground(roundBg(iconBg(),0,999));
            if(animOn()){
                l.setScaleX(0.85f); l.setScaleY(0.85f);
                l.animate().scaleX(1f).scaleY(1f).setDuration(280).start();
            }
        }
        pad(l,2,4,2,4);
        l.setOnClickListener(v->onClick.run());
        return l;
    }

    // ---------- HOME ----------
    String greeting(){
        int h=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if(bn()){
            String g=h<5?"শুভ রাত":h<12?"শুভ সকাল":h<16?"শুভ দুপুর":h<19?"শুভ বিকাল":"শুভ সন্ধ্যা";
            return Prefs.isNameSet(this)?g+", "+Prefs.name(this)+" 👋":g+" 👋";
        }
        String g=h<12?"Good morning":h<17?"Good afternoon":"Good evening";
        return Prefs.isNameSet(this)?g+", "+Prefs.name(this)+" 👋":g+" 👋";
    }
    void screenHome(LinearLayout root){
        Db db=Db.get(this);
        Db.Day today=db.day(Db.today());
        int goal=Prefs.goal(this);
        int pct=goal>0?Math.min(100,today.steps*100/goal):0;

        root.addView(tv(greeting(),22,true,TEXT));
        root.addView(tv(t("আজকের Step, Goal আর সব হিসাব এক জায়গায়","Today's steps, goal and stats in one place"),13.5f,false,MUTED));
        gap(root,12);
        if(BackupUtil.autoBackupNeedsAttention(this)){
            LinearLayout warn=card(root);
            warn.addView(tv(t("⚠️ Auto Backup লেখা যাচ্ছে না","⚠️ Auto Backup cannot write"),15,true,TEXT));
            gap(warn,4);
            warn.addView(tv(t("Folder মুছে গেছে বা অনুমতি হারিয়ে গেছে হতে পারে। Settings থেকে ঠিক করুন।",
                    "The folder may be gone or permission lost. Fix it in Settings."),12.5f,false,MUTED));
            gap(warn,8);
            Button fix=btn(t("ঠিক করুন","Fix"),true);
            fix.setOnClickListener(v->showAutoBackupAttention());
            warn.addView(fix,lpW());
        }
        if(!StepService.canCount(this)){
            // Status note only — walking needs no button. Counting starts
            // by itself once the permission is granted.
            LinearLayout noteCard=card(root);
            noteCard.addView(tv(t("👣 Step গোনা permission-এর অপেক্ষায়","👣 Step counting is waiting for permission"),16,true,TEXT));
            gap(noteCard,5);
            noteCard.addView(tv(t("Physical Activity permission দিলেই হাঁটার Step নিজে নিজেই গোনা শুরু হবে — কোনো বাটন চাপতে হবে না। পরে দিতে চাইলে Menu → Permissions থেকে দিন। তথ্য শুধু এই ফোনেই থাকবে।",
                    "Once the Physical Activity permission is allowed, walking steps count automatically — no button to press. Allow it later from Menu → Permissions. Data stays only on this phone."),12.5f,false,MUTED));
        }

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
        Ring ring=new Ring(goal>0?(float)today.steps/goal:0,goal>0?pct+"%":"—",
                goal>0?"Goal\n"+fmtInt(goal)+" Steps":t("Goal\nবসানো হয়নি","Goal\nNot set"));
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
        if(goal<=0){
            gap(c,10);
            Button goalBtn=btn(t("🎯 Daily Goal বসান","🎯 Set your Daily Goal"),true);
            goalBtn.setOnClickListener(v->go("editdetails"));
            c.addView(goalBtn,lpW());
            gap(c,5);
            c.addView(tv(t("Goal বসালে অগ্রগতি আর Streak হিসাব হবে। পরামর্শ: "+fmtInt(Prefs.SUGGESTED_GOAL)+" Steps।",
                    "Set a goal to track progress and streaks. Suggestion: "+fmtInt(Prefs.SUGGESTED_GOAL)+" steps."),12,false,MUTED));
        }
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

        addWeatherCard(root);
        // metric grid
        double dist=Prefs.distanceKm(this,today.steps);
        double cal=Prefs.calories(this,today.steps);
        float cadence=Prefs.currentCadence(this);
        // Live speed only: 0 when stopped, never a daily average.
        double speedKmh=Prefs.currentSpeedKmh(this);
        double speed=Prefs.mile(this)?speedKmh/1.609344:speedKmh;
        String[][] metrics={
            {"distance","📍 Distance",sp().getBoolean("height_set",false)
                    ?Prefs.formatDistance(this,today.steps):"—",
                    sp().getBoolean("height_set",false)?"":t("Height বসান","Set height")},
            {"calories","🔥 Calories",Prefs.hasCaloriesEstimate(this)
                    ?String.format(Locale.US,"%.0f",cal):"—",
                    Prefs.hasCaloriesEstimate(this)?"kcal"
                        :(!Prefs.isHeightSet(this)?t("Height বসান","Set height"):t("Weight বসান","Set weight"))},
            {"active","⏱️ Active Time",String.valueOf(today.activeMin),"min"},
            {"speed","⚡ Speed",Prefs.isHeightSet(this)?String.format(Locale.US,"%.1f",speed):"—",
                    Prefs.isHeightSet(this)?(Prefs.mile(this)?"mile/h":"km/h"):t("Height বসান","Set height")},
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
        HealthFeatures.homeCard(this,root);
        if(Prefs.paused(this)){
            LinearLayout pc=card(root);
            pc.addView(tv(t("⏸️ Step গোনা বন্ধ আছে","⏸️ Counting is paused"),14,true,TEXT));
            gap(pc,8);
            Button resume=btn(t("আবার চালু করুন","Resume counting"),true);
            resume.setOnClickListener(v->{ setGlobalPaused(false); render(); });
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
        int counted=db.daysCountedInAverage(n);
        c.addView(tv(t("মোট: ","Total: ")+fmtInt(sum)+" Steps • "+t("গড়: ","Average: ")
                +fmtInt(db.averageStepsLastDays(n))+" Steps ("
                +bnNum(String.valueOf(counted))+t(" দিনের হিসাব"," days counted")+")",
                12.5f,false,MUTED));
        // list newest first
        for(int i=n-1;i>=0;i--){
            Db.Day d=days.get(i);
            LinearLayout r=card(root);
            LinearLayout line=row();
            LinearLayout left=col();
            left.addView(tv(dateLabel(d.date),13.5f,true,TEXT));
            left.addView(tv(Prefs.formatDistance(this,d.steps)
                    +" • "+d.activeMin+" min"+(d.metGoal(goal)?t(" • ✅ Goal পূরণ"," • ✅ Goal met"):""),11.5f,false,MUTED));
            line.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(fmtInt(d.steps)+" Steps",15,true,d.metGoal(goal)?ACCENT2:TEXT));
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
        int dayGoal=d.effectiveGoal(goal);
        main.addView(new Ring(dayGoal>0?(float)d.steps/dayGoal:0,
                dayGoal>0?(Math.min(100,d.steps*100/dayGoal))+"%":"—",
                dayGoal>0?"Goal\n"+fmtInt(dayGoal):t("Goal\nবসানো হয়নি","Goal\nNot set")));
        gapH(main,14);
        LinearLayout right=col();
        right.addView(tv(fmtInt(d.steps),28,true,TEXT));
        right.addView(tv("Steps",12.5f,false,MUTED));
        right.addView(tv(dayGoal<=0?t("Daily Goal বসানো হয়নি","Daily Goal not set")
                :d.metGoal(goal)?t("✅ Goal পূরণ হয়েছে","✅ Goal met")
                :t("Goal থেকে বাকি ","")+fmtInt(Math.max(0,dayGoal-d.steps))+" Steps",12.5f,true,ACCENT2));
        main.addView(right,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(main);
        String[][] rows={
            {"📍 Distance",Prefs.isHeightSet(this)?Prefs.formatDistance(this,d.steps)
                    :t("— (Height বসানো হয়নি)","— (height not set)")},
            {"🔥 Calories",Prefs.hasCaloriesEstimate(this)
                    ?String.format(Locale.US,"%.0f kcal",Prefs.calories(this,d.steps))
                    :t("— (Height/Weight বসানো হয়নি)","— (height/weight not set)")},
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
            case "speed": return d.date.equals(Db.today())?Prefs.currentSpeedKmh(this)
                    :(d.activeMin>0?Prefs.distanceKm(this,d.steps)/(d.activeMin/60.0):0);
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
        boolean metricUnset=(key.equals("distance")||key.equals("speed"))&&!Prefs.isHeightSet(this)
                ||key.equals("calories")&&!Prefs.hasCaloriesEstimate(this);
        if(metricUnset){
            vr.addView(tv("—",32,true,TEXT));
            gapH(vr,6);
            vr.addView(tv(t("বসানো হয়নি","Not set"),13,false,MUTED));
        }else if(key.equals("distance")){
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
            bc.addView(tv("📍 "+Prefs.formatDistance(this,best.steps)
                    +(Prefs.hasCaloriesEstimate(this)
                        ?String.format(Locale.US,"   🔥 %.0f kcal",Prefs.calories(this,best.steps))
                        :"   🔥 —"),12.5f,false,MUTED));
            bc.setOnClickListener(v->go("day",best.date));
        }
        LinearLayout c=card(root);
        c.addView(tv("Highlights",17.5f,true,TEXT));
        gap(c,6);
        String[][] rows={
            {"🔥 "+t("বর্তমান Streak","Current Streak"),bnNum(String.valueOf(db.streak(goal)))+t(" দিন"," days")},
            {"📅 "+t("সেরা Streak","Best Streak"),bnNum(String.valueOf(db.bestStreak(goal)))+t(" দিন"," days")},
            {"🗓️ "+t("এই সপ্তাহে মোট","This week total"),fmtInt(weekTotal)+" Steps"},
            {"📊 "+t("সপ্তাহের দৈনিক গড়","Week daily average"),
                fmtInt(db.weeklyAverageSteps())+" Steps ("+bnNum(String.valueOf(db.daysCountedInAverage(7)))
                +t(" দিনের হিসাব"," days counted")+")"},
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
        boolean earnedFlag; long earnedAt;
        Badge(String id,String icon,String tb,String te,String db,String de,long target,long current){
            this.id=id;this.icon=icon;titleBn=tb;titleEn=te;descBn=db;descEn=de;this.target=target;this.current=current;
        }
        boolean earned(){ return earnedFlag||(target>0&&current>=target); }
    }
    List<Badge> badges(){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        int streak=db.streak(goal), bestStreak=db.bestStreak(goal);
        int best=Math.max(streak,bestStreak);
        if(db.anyGoalMetDay(goal)) best=Math.max(best,1);
        java.util.Set<String> earnedIds=db.refreshEarnedBadges(goal);
        java.util.Map<String,Long> earnedDates=db.earnedBadgesWithDates();
        String[] icons={"🎯","🌱","📅","💪","🔥","👑","🏆","🌟","💎"};
        List<Badge> out=new ArrayList<>();
        for(int i=0;i<Db.BADGE_STREAK_TIERS.length;i++){
            int days=Db.BADGE_STREAK_TIERS[i];
            Badge b=new Badge(Db.BADGE_STREAK_IDS[i],icons[i],
                "টানা "+bnNum(String.valueOf(days))+" দিন Goal পূরণ",
                days+"-Day Goal Streak",
                "টানা "+bnNum(String.valueOf(days))+" দিন Daily Goal পূরণ করুন।",
                "Meet your daily goal "+days+" days in a row.",
                days,Math.min(streak,days));
            b.earnedFlag=earnedIds.contains(b.id);
            Long at=earnedDates.get(b.id);
            b.earnedAt=at==null?0:at;
            out.add(b);
        }
        return out;
    }
    void screenRecords(LinearLayout root){
        Db db=Db.get(this); int goal=Prefs.goal(this);
        Db.Day best=db.bestDay();
        LinearLayout c=card(root);
        c.addView(tv(t("আমার অর্জন","My Achievements"),17.5f,true,TEXT));
        List<Badge> badgeList=badges();
        int earnedCount=0; for(Badge bb:badgeList) if(bb.earned()) earnedCount++;
        gap(c,4);
        c.addView(tv("👑 "+bnNum(String.valueOf(earnedCount))+" / "+bnNum(String.valueOf(badgeList.size()))
                +t("টি Badge অর্জন হয়েছে"," badges earned"),13,true,ACCENT2));
        gap(c,4);
        c.addView(tv(t("Badge শুধু Daily Goal টানা পূরণের জন্য — ১, ৭, ৩০, ৯০, ১৮০, ৩৬৫, ৭৩০, ১০৯৫ ও ১৮২৫ দিন।",
                "Badges are only for daily-goal streaks: 1, 7, 30, 90, 180, 365, 730, 1095 and 1825 days."),
                12,false,MUTED));
        if(goal<=0){
            gap(c,8);
            c.addView(tv(t("🎯 আগে Daily Goal বসান — Goal ছাড়া Streak আর Badge হিসাব হবে না।",
                    "🎯 Set a Daily Goal first — streaks and badges need a goal."),13,true,TEXT));
            gap(c,8);
            Button goalBtn=btn(t("🎯 Daily Goal বসান","🎯 Set your Daily Goal"),true);
            goalBtn.setOnClickListener(v->go("editdetails"));
            c.addView(goalBtn,lpW());
        }else{
            Badge next=null;
            for(Badge bb:badgeList) if(!bb.earned()){ next=bb; break; }
            gap(c,8);
            if(next!=null){
                int cur=db.streak(goal);
                c.addView(tv(t("পরের Badge: ","Next badge: ")+(bn()?next.titleBn:next.titleEn)
                        +" — "+bnNum(String.valueOf(Math.min(cur,(int)next.target)))
                        +" / "+bnNum(String.valueOf(next.target))+t(" দিন"," days"),
                        13,true,ACCENT2));
            }else{
                c.addView(tv(t("💎 সব Badge অর্জন হয়ে গেছে। আলহামদুলিল্লাহ!",
                        "💎 All badges earned. Well done!"),13,true,ACCENT2));
            }
        }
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
        for(Badge b:badgeList){
            LinearLayout bc=card(root);
            LinearLayout line=row();
            TextView ic=tv(b.icon,24,false,TEXT);
            ic.setGravity(Gravity.CENTER);
            ic.setLayoutParams(lp(dp(46),dp(46)));
            ic.setBackground(roundBg(iconBg(),BORDER,999));
            if(!b.earned()) ic.setAlpha(0.45f);
            line.addView(ic);
            gapH(line,11);
            LinearLayout mid=col();
            mid.addView(tv(bn()?b.titleBn:b.titleEn,15.5f,true,b.earned()?TEXT:MUTED));
            mid.addView(tv(b.earned()
                    ?t("✅ অর্জন হয়েছে","✅ Earned")+(b.earnedAt>0
                        ?" • "+new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(new Date(b.earnedAt)):"")
                    :bnNum(String.valueOf(Math.min(b.current,b.target)))+" / "
                        +bnNum(String.valueOf(b.target))+t(" দিন"," days"),11.5f,false,MUTED));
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
        ic.setBackground(roundBg(iconBg(),ACCENT,999));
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
        int pct=found.earned()?100:(found.target>0?(int)Math.min(100,found.current*100/found.target):0);
        c.addView(tv(fmtInt(Math.min(found.current,found.target))+" / "+fmtInt(found.target)+" ("+pct+"%)",15,true,ACCENT2));
        gap(c,8);
        long remain=Math.max(0,found.target-found.current);
        c.addView(tv(found.earned()
                ?t("✅ এই Badge অর্জন হয়ে গেছে। আলহামদুলিল্লাহ!","✅ Badge earned. Well done!")
                    +(found.earnedAt>0?"\n"+t("অর্জনের তারিখ: ","Earned on: ")
                        +new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(new Date(found.earnedAt)):"")
                :Prefs.goal(this)<=0
                    ?t("আগে Daily Goal বসান — Goal ছাড়া এই Badge-এর হিসাব হবে না।",
                        "Set a Daily Goal first — this badge needs a goal.")
                    :t("আরও "+bnNum(String.valueOf(remain))+" দিন টানা Goal পূরণ বাকি আছে।",
                        "Only "+remain+" more goal days in a row to go."),13,false,MUTED));
    }

    // ---------- dialogs ----------
    interface InputCb{ void done(String v); }
    void inputDialog(String title,String initial,boolean numeric,InputCb cb){
        EditText et=new EditText(this);
        et.setText(initial==null?"":initial);
        et.setHint(title);
        et.setSingleLine(true);
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(17));
        et.setBackground(roundBg(BG,ACCENT,12));
        if(numeric) et.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        int p=dp(14); et.setPadding(p,dp(12),p,dp(12));
        LinearLayout wrap=col();
        pad(wrap,20,8,20,4);
        wrap.addView(et,lpW());
        AlertDialog dlg=new AlertDialog.Builder(this,dialogStyle()).setTitle(title).setView(wrap)
                .setPositiveButton(t("সেভ করুন","Save"),(d,w)->cb.done(et.getText().toString().trim()))
                .setNegativeButton(t("বাতিল","Cancel"),null).create();
        et.setOnEditorActionListener((v,actionId,ev)->{
            if(actionId==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){
                cb.done(et.getText().toString().trim()); dlg.dismiss(); return true;
            }
            return false;
        });
        dlg.show();
        // focus the field, select existing text so typing replaces it, and raise keyboard
        et.requestFocus();
        et.selectAll();
        if(dlg.getWindow()!=null){
            dlg.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        et.postDelayed(()->{
            android.view.inputmethod.InputMethodManager imm=
                (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            if(imm!=null) imm.showSoftInput(et,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        },120);
    }
    void badInput(String msg){
        Toast.makeText(this,msg,Toast.LENGTH_LONG).show();
    }
    // ---------- HEIGHT (Cm or Feet/Inch) ----------
    // Stored internally always in cm ("height"); "height_unit" remembers
    // the unit the user last chose ("ft" default — most people here know
    // their height in feet/inch, e.g. 5 ফুট 9 ইঞ্চি).
    String heightUnit(){ return sp().getString("height_unit","ft"); }
    int[] cmToFeetInch(float cm){
        int totalIn=Math.round(cm/2.54f);
        return new int[]{totalIn/12,totalIn%12};
    }
    String feetInchLabel(float cm){
        int[] fi=cmToFeetInch(cm);
        return bn()?bnNum(String.valueOf(fi[0]))+" ফুট "+bnNum(String.valueOf(fi[1]))+" ইঞ্চি"
                   :fi[0]+" ft "+fi[1]+" in";
    }
    String cmLabel(float cm){
        String n=trimDecimal(cm);
        return (bn()?bnNum(n):n)+" cm";
    }
    /** Height in the chosen unit first, the other unit in brackets. */
    String heightLabel(){
        if(!sp().getBoolean("height_set",false)) return t("বসানো হয়নি","Not set");
        float cm=Prefs.heightCm(this);
        return heightUnit().equals("cm")
            ?cmLabel(cm)+" ("+feetInchLabel(cm)+")"
            :feetInchLabel(cm)+" ("+cmLabel(cm)+")";
    }
    EditText heightField(String hint,String initial){
        EditText et=new EditText(this);
        et.setText(initial); et.setHint(hint); et.setSingleLine(true);
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(17));
        et.setBackground(roundBg(BG,ACCENT,12));
        et.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        int p=dp(14); et.setPadding(p,dp(12),p,dp(12));
        return et;
    }
    void heightDialog(){
        boolean set=sp().getBoolean("height_set",false);
        float cm=set?Prefs.heightCm(this):0f;
        int[] fi=set?cmToFeetInch(cm):new int[]{0,0};
        final boolean[] useFt={heightUnit().equals("ft")};
        LinearLayout wrap=col(); pad(wrap,20,8,20,4);
        // unit chooser: Cm | ফুট/ইঞ্চি
        LinearLayout unitRow=row();
        Button cmBtn=btn("Cm",false), ftBtn=btn(t("ফুট / ইঞ্চি","Feet / Inch"),false);
        unitRow.addView(ftBtn,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(unitRow,8);
        unitRow.addView(cmBtn,new LinearLayout.LayoutParams(0,-2,1f));
        wrap.addView(unitRow,lpW());
        gap(wrap,12);
        // feet + inch fields
        LinearLayout ftRow=row();
        LinearLayout ftCol=col();
        ftCol.addView(tv(t("ফুট (Feet)","Feet"),13,true,MUTED));
        gap(ftCol,4);
        EditText feetEt=heightField(t("যেমন 5","e.g. 5"),set?String.valueOf(fi[0]):"");
        ftCol.addView(feetEt,lpW());
        LinearLayout inCol=col();
        inCol.addView(tv(t("ইঞ্চি (Inch)","Inch"),13,true,MUTED));
        gap(inCol,4);
        EditText inchEt=heightField(t("যেমন 9","e.g. 9"),set?String.valueOf(fi[1]):"");
        inCol.addView(inchEt,lpW());
        ftRow.addView(ftCol,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(ftRow,10);
        ftRow.addView(inCol,new LinearLayout.LayoutParams(0,-2,1f));
        wrap.addView(ftRow,lpW());
        // cm field
        LinearLayout cmCol=col();
        cmCol.addView(tv("Cm",13,true,MUTED));
        gap(cmCol,4);
        EditText cmEt=heightField(t("যেমন 175","e.g. 175"),
            set?trimDecimal(cm):"");
        cmCol.addView(cmEt,lpW());
        wrap.addView(cmCol,lpW());
        gap(wrap,10);
        TextView preview=tv("",13.5f,true,ACCENT2);
        preview.setGravity(Gravity.CENTER);
        wrap.addView(preview,lpW());
        Runnable refresh=()->{
            ftRow.setVisibility(useFt[0]?View.VISIBLE:View.GONE);
            cmCol.setVisibility(useFt[0]?View.GONE:View.VISIBLE);
            ftBtn.setBackground(roundBg(useFt[0]?ACCENT:BG,useFt[0]?ACCENT:BORDER,14));
            ftBtn.setTextColor(useFt[0]?Color.parseColor("#052E16"):TEXT);
            cmBtn.setBackground(roundBg(!useFt[0]?ACCENT:BG,!useFt[0]?ACCENT:BORDER,14));
            cmBtn.setTextColor(!useFt[0]?Color.parseColor("#052E16"):TEXT);
            float v=parseHeightCm(useFt[0],feetEt,inchEt,cmEt);
            preview.setText(v>0?"= "+(useFt[0]?cmLabel(v):feetInchLabel(v)):"");
        };
        android.text.TextWatcher tw=new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){ refresh.run(); }
            public void afterTextChanged(android.text.Editable s){}
        };
        feetEt.addTextChangedListener(tw); inchEt.addTextChangedListener(tw);
        cmEt.addTextChangedListener(tw);
        ftBtn.setOnClickListener(v->{
            if(!useFt[0]){
                // Convert typed cm -> feet/inch, never wipe the value.
                try{
                    float cmv=Float.parseFloat(cmEt.getText().toString().trim());
                    int[] conv=cmToFeetInch(cmv);
                    feetEt.setText(String.valueOf(conv[0]));
                    inchEt.setText(String.valueOf(conv[1]));
                }catch(Exception ignored){}
            }
            useFt[0]=true; refresh.run(); feetEt.requestFocus();
        });
        cmBtn.setOnClickListener(v->{
            if(useFt[0]){
                float conv=parseHeightCm(true,feetEt,inchEt,cmEt);
                if(conv>0) cmEt.setText(trimDecimal(conv));
            }
            useFt[0]=false; refresh.run(); cmEt.requestFocus();
        });
        refresh.run();
        AlertDialog dlg=new AlertDialog.Builder(this,dialogStyle())
            .setTitle("Height").setView(wrap)
            .setPositiveButton(t("সেভ করুন","Save"),null)
            .setNegativeButton(t("বাতিল","Cancel"),null).create();
        dlg.setOnShowListener(d->dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(v->{
                float hv=parseHeightCm(useFt[0],feetEt,inchEt,cmEt);
                if(hv<=80f||hv>=250f){
                    badInput(useFt[0]
                        ?t("Height ঠিকমতো লিখুন — ফুট 3 থেকে 7, ইঞ্চি 0 থেকে 11 (যেমন 5 ফুট 9 ইঞ্চি)",
                           "Enter height — feet 3 to 7, inch 0 to 11 (e.g. 5 ft 9 in)")
                        :t("Height ঠিকমতো লিখুন (cm-এ, যেমন 175)",
                           "Enter height in cm, e.g. 175"));
                    return; // keep dialog open so he can fix it
                }
                sp().edit().putFloat("height",hv).putBoolean("height_set",true)
                    .putString("height_unit",useFt[0]?"ft":"cm").apply();
                dlg.dismiss(); render();
            }));
        dlg.show();
        EditText first=useFt[0]?feetEt:cmEt;
        first.requestFocus(); first.selectAll();
        if(dlg.getWindow()!=null)
            dlg.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }
    /** Height in cm from the fields, or 0 if not a sane height. */
    float parseHeightCm(boolean useFt,EditText feetEt,EditText inchEt,EditText cmEt){
        try{
            if(useFt){
                float feet=Float.parseFloat(feetEt.getText().toString().trim());
                String inS=inchEt.getText().toString().trim();
                float inch=inS.isEmpty()?0f:Float.parseFloat(inS);
                if(feet<3f||feet>7f||inch<0f||inch>=12f) return 0f;
                return (feet*12f+inch)*2.54f;
            }
            return Float.parseFloat(cmEt.getText().toString().trim());
        }catch(Exception e){ return 0f; }
    }
    void infoDialog(String title,String body){
        new AlertDialog.Builder(this,dialogStyle()).setTitle(title).setMessage(body)
                .setPositiveButton(t("ঠিক আছে","OK"),null).show();
    }
    LinearLayout settingRow(LinearLayout parent,String icon,String title,String subtitle,String value,Runnable onClick){
        LinearLayout line=row();
        LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(4); p.bottomMargin=dp(4);
        line.setLayoutParams(p);
        TextView iconBox=tv(icon,20,false,TEXT);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setLayoutParams(lp(dp(44),dp(44)));
        iconBox.setBackground(roundBg(iconBg(),0,13));
        line.addView(iconBox);
        gapH(line,10);
        LinearLayout mid=col();
        mid.addView(tv(title,15.5f,true,TEXT));
        if(subtitle!=null&&!subtitle.isEmpty()) mid.addView(tv(subtitle,12.5f,false,MUTED));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        if(value!=null&&!value.isEmpty()){
            TextView valuePill=pill(value);
            valuePill.setSingleLine(false);
            valuePill.setMaxWidth(dp(130));
            line.addView(valuePill);
        }
        line.addView(tv("  ›",17,false,MUTED));
        pad(line,2,7,2,7);
        if(onClick!=null){ line.setClickable(true); line.setFocusable(true);
            line.setOnClickListener(v->onClick.run()); }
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
        tIcon.setBackground(roundBg(iconBg(),0,13));
        line.addView(tIcon);
        gapH(line,10);
        LinearLayout mid=col();
        mid.addView(tv(title,15.5f,true,TEXT));
        if(subtitle!=null&&!subtitle.isEmpty()) mid.addView(tv(subtitle,12.5f,false,MUTED));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        line.addView(toggleView(on,onClick));
        pad(line,2,5,2,5);
        line.setClickable(true); line.setFocusable(true);
        line.setOnClickListener(v->onClick.run());
        parent.addView(line);
        return line;
    }

    // ---------- PROFILE ----------
    void screenProfile(LinearLayout root){
        LinearLayout c=card(root);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        View av=avatarView(92);
        av.setOnClickListener(v->go("editdetails"));
        c.addView(av);
        gap(c,9);
        TextView nm=tv(Prefs.isNameSet(this)?Prefs.name(this):t("নাম বসান","Add your name"),19,true,TEXT);
        nm.setGravity(Gravity.CENTER);
        nm.setOnClickListener(v->go("editdetails"));
        c.addView(nm);
        TextView sub=tv(t("👣 My Step Counter ব্যবহারকারী","👣 My Step Counter user"),12,false,MUTED);
        sub.setGravity(Gravity.CENTER);
        c.addView(sub);
        gap(c,8);
        Db db=Db.get(this);
        TextView stats=tv(fmtInt(db.totalSteps())+" Steps • 🔥 "+db.streak(Prefs.goal(this))+t(" দিনের Streak","-day Streak"),12.5f,true,ACCENT2);
        stats.setGravity(Gravity.CENTER);
        stats.setOnClickListener(v->go("records"));
        c.addView(stats);

        healthCard(root);
        // Compact summary only — all fields live on the one-page form.
        LinearLayout e=card(root);
        e.addView(tv(t("আমার তথ্য","My Details"),17,true,TEXT));
        gap(e,8);
        String sex=sp().getString("sex","");
        String[][] rows={
            {"📏 Height",heightLabel()},
            {"⚖️ Weight",Prefs.isWeightSet(this)
                ?trimDecimal(Prefs.weightKg(this))+" kg":t("বসানো হয়নি","Not set")},
            {"🎯 Daily Goal",Prefs.isGoalSet(this)?fmtInt(Prefs.goal(this))+" Steps":t("বসানো হয়নি","Not set")},
            {"🎂 "+t("বয়স (Age)","Age"),sp().getInt("age",0)>0
                ?bnNum(String.valueOf(sp().getInt("age",0))):t("বসানো হয়নি","Not set")},
            {"⚧️ "+t("লিঙ্গ (Sex)","Sex"),sex.equals("female")?t("মহিলা","Female")
                :sex.equals("male")?t("পুরুষ","Male"):t("বসানো হয়নি","Not set")},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(6);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],13.5f,true,TEXT));
            e.addView(line);
        }
        gap(e,12);
        Button editAll=btn(t("✏️ তথ্য বদলান (Edit Details)","✏️ Edit Details"),true);
        editAll.setOnClickListener(v->go("editdetails"));
        e.addView(editAll,lpW());
        LinearLayout bk=card(root);
        boolean autoReady=!sp().getString("auto_backup_folder","").isEmpty()
                &&sp().getLong("last_auto_backup_at",0)>0;
        if(autoReady){
            // Folder picked once and a backup already exists: keep it simple —
            // only the Auto Backup row, 🔄 and Change Folder. Manual
            // export/import/restore stay in Settings → Data (Backup).
            addAutoBackupReloadRow(bk);
        }else{
            bk.addView(tv(t("💾 Backup","💾 Backup"),16,true,TEXT));
            gap(bk,6);
            bk.addView(tv(t("অ্যাপ মুছে ফেললে ফোনের তথ্যও মুছে যায়। Backup ফাইল আলাদা জায়গায় থাকলে সব ফিরিয়ে আনা যায়।",
                    "Uninstalling deletes app data. A backup file kept separately restores everything."),12.5f,false,MUTED));
            gap(bk,10);
            Button bkBtn=btn(t("💾 এখনই Backup নিন","💾 Back up now"),true);
            bkBtn.setOnClickListener(v->exportBackup());
            bk.addView(bkBtn,lpW());
            addAutoBackupReloadRow(bk);
        }
    }
    /** 🔄 reload beside Backup: re-back-up immediately to the SAME folder
     *  (picked once). Shows last backup time/status. */
    void addAutoBackupReloadRow(LinearLayout parent){
        String folder=sp().getString("auto_backup_folder","");
        gap(parent,10);
        LinearLayout line=row();
        LinearLayout mid=col();
        long lastAuto=sp().getLong("last_auto_backup_at",0);
        mid.addView(tv(t("Auto Backup","Auto Backup"),14,true,TEXT));
        boolean permLost=!folder.isEmpty()&&!BackupUtil.hasFolderPermission(this);
        mid.addView(tv(folder.isEmpty()
                ?t("Folder বসানো হয়নি — File Manager বা Google Drive থেকে একবার Folder বেছে দিন, তারপর আর জিজ্ঞেস করবে না। প্রতিদিন রাত ৯:০০টায় (Asia/Dhaka) নিজে নিজে Backup হবে, অ্যাপ বন্ধ থাকলেও।",
                    "No folder set — pick once from File Manager or Google Drive; it won't ask again. Backs up daily at 9:00 pm (Asia/Dhaka), even with the app closed.")
                :permLost?t("⚠️ Folder-এর permission হারিয়ে গেছে — Change Folder দিয়ে আবার বেছে দিন। শেষ Backup: ",
                        "⚠️ Folder permission lost — pick it again with Change Folder. Last backup: ")
                    +(lastAuto>0?new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(lastAuto)):t("হয়নি","none"))
                :lastAuto>0?t("শেষ Backup: ","Last backup: ")
                    +new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(lastAuto))
                    +" • "+(BackupUtil.folderKind(this).equals("drive")?"Google Drive":"File Manager")
                    +t(" • প্রতিদিন রাত ৯:০০টা"," • Daily 9:00 pm")
                    +(BackupUtil.autoBackupNeedsAttention(this)
                        ?t(" • ⚠️ শেষ চেষ্টা ব্যর্থ হয়েছে"," • ⚠️ last attempt failed")
                        :t(" • ✅ সফল"," • ✅ OK"))
                :t("Folder বসানো আছে (","Folder set (")
                    +(BackupUtil.folderKind(this).equals("drive")?"Google Drive":"File Manager")
                    +t("), এখনো Backup হয়নি। প্রতিদিন রাত ৯:০০টায় হবে।","); no backup yet. Daily at 9:00 pm."),
                11.5f,false,permLost?Color.parseColor("#DC2626"):MUTED));
        line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
        Button reload=btn(t("🔄 Refresh","🔄 Refresh"),false);
        reload.setContentDescription(t("এখনই আবার Backup নিন","Back up again now"));
        reload.setOnClickListener(v->reloadAutoBackup());
        line.addView(reload);
        parent.addView(line,lpW());
        if(!folder.isEmpty()){
            gap(parent,6);
            LinearLayout acts=row();
            TextView change=tv(t("🗂️ Change Folder","🗂️ Change Folder"),12,true,ACCENT2);
            change.setPadding(dp(2),dp(6),dp(14),dp(6));
            change.setOnClickListener(v->pickAutoBackupFolder());
            acts.addView(change);
            TextView restore=tv(t("⬇️ Restore","⬇️ Restore"),12,true,ACCENT2);
            restore.setPadding(dp(2),dp(6),dp(2),dp(6));
            restore.setOnClickListener(v->restoreFromAutoFolder());
            acts.addView(restore);
            parent.addView(acts);
        }
    }
    void reloadAutoBackup(){
        String folder=sp().getString("auto_backup_folder","");
        if(folder.isEmpty()){
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("Auto Backup Folder","Auto Backup Folder"))
                .setMessage(t("একবার Folder বেছে দিন — File Manager বা Google Drive থেকে। এরপর প্রতিদিন রাত ৯:০০টায় একই Folder-এ নিজে নিজে Backup হবে, আর জিজ্ঞেস করবে না।",
                    "Pick a folder once — from File Manager or Google Drive. It then backs up daily at 9:00 pm to that same folder, without asking again."))
                .setPositiveButton(t("Folder বেছে নিন","Pick folder"),(d,w)->pickAutoBackupFolder())
                .setNegativeButton(t("বাতিল","Cancel"),null).show();
            return;
        }
        Toast.makeText(this,t("Backup নেওয়া হচ্ছে…","Backing up…"),Toast.LENGTH_SHORT).show();
        new Thread(()->{
            boolean ok=BackupUtil.writeAutoBackup(this);
            BackupUtil.schedule(this);
            handler.post(()->{
                if(ok) Toast.makeText(this,t("✅ একই Folder-এ Backup হয়ে গেছে।",
                        "✅ Backed up to the same folder."),Toast.LENGTH_LONG).show();
                else if(BackupUtil.autoBackupNeedsAttention(this))
                    showAutoBackupAttention();
                else Toast.makeText(this,t("Backup হয়নি। Folder-টা আছে কিনা দেখুন।",
                        "Backup failed. Check the folder still exists."),Toast.LENGTH_LONG).show();
                render();
            });
        }).start();
    }
    void showAutoBackupAttention(){
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("⚠️ Auto Backup-এ সমস্যা","⚠️ Auto Backup problem"))
            .setMessage(t("আগের Folder-এ Backup লেখা যাচ্ছে না — Folder মুছে গেছে বা অনুমতি হারিয়ে গেছে হতে পারে। শুধু এই কারণেই আবার Folder বেছে দিতে বলা হচ্ছে।",
                "Backups cannot be written to the previous folder — it may have been deleted or permission lost. That is the only reason you are being asked to pick again."))
            .setPositiveButton(t("আবার Folder বেছে নিন","Pick folder again"),(d,w)->pickAutoBackupFolder())
            .setNegativeButton(t("পরে","Later"),null).show();
    }

    // ---------- SEARCH ----------
    // ---------- HEALTH (BMI / BMR) ----------
    int bmiCatIndex(double bmi){ return bmi<18.5?0:bmi<25?1:bmi<30?2:3; }
    void healthCard(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("❤️ স্বাস্থ্য (BMI ও BMR)","❤️ Health (BMI & BMR)"),17,true,TEXT));
        gap(c,6);
        float h=Prefs.heightCm(this), w=Prefs.weightKg(this);
        int age=sp().getInt("age",0);
        boolean hSet=Prefs.isHeightSet(this), wSet=Prefs.isWeightSet(this);
        String sex0=sp().getString("sex","");
        if(!hSet||!wSet){
            c.addView(tv(t("BMI চার্ট দেখতে এই তথ্যগুলো বসান:","To see your BMI chart, fill in:"),13,true,TEXT));
            gap(c,6);
            c.addView(tv((hSet?"✅ ":"⬜ ")+"Height"+(hSet?"":" — "+t("বসানো হয়নি","not set")),13,false,hSet?MUTED:TEXT));
            c.addView(tv((wSet?"✅ ":"⬜ ")+"Weight"+(wSet?"":" — "+t("বসানো হয়নি","not set")),13,false,wSet?MUTED:TEXT));
            c.addView(tv((age>0?"✅ ":"⬜ ")+t("বয়স (Age)","Age")+(age>0?"":" — "+t("BMR-এর জন্য বসানো হয়নি","not set, needed for BMR")),13,false,age>0?MUTED:TEXT));
            c.addView(tv((!sex0.isEmpty()?"✅ ":"⬜ ")+t("লিঙ্গ (Sex)","Sex")+(sex0.isEmpty()?" — "+t("BMR-এর জন্য বসানো হয়নি","not set, needed for BMR"):""),13,false,!sex0.isEmpty()?MUTED:TEXT));
            gap(c,10);
            Button fill=btn(t("✏️ তথ্য বসান","✏️ Fill in details"),true);
            fill.setOnClickListener(v->go("editdetails"));
            c.addView(fill,lpW());
            gap(c,8);
            Button wl2=btn(t("⚖️ ওজনের হিসাব (Weight Log)","⚖️ Weight Log"),false);
            wl2.setOnClickListener(v->go("weightlog"));
            c.addView(wl2,lpW());
            return;
        }
        String sex=sp().getString("sex","");
        double bmi=w/Math.pow(h/100.0,2);
        String cat=bmi<18.5?t("কম ওজন","Underweight"):bmi<25?t("স্বাভাবিক","Normal")
                :bmi<30?t("বেশি ওজন","Overweight"):t("স্থূলতা","Obese");
        c.addView(tv("BMI: "+String.format(Locale.US,"%.2f",bmi)+" — "+cat,16,true,ACCENT2));
        gap(c,6);
        // visual scale 14..40 with marker
        FrameLayout scale=new FrameLayout(this);
        LinearLayout.LayoutParams sp2=lpW(); sp2.height=dp(16);
        scale.setLayoutParams(sp2);
        LinearLayout segments=row();
        int[] segColors={Color.parseColor("#38BDF8"),Color.parseColor("#22C55E"),
                Color.parseColor("#F59E0B"),Color.parseColor("#EF4444")};
        float[] segWeights={4.5f,6.5f,5f,10f};
        for(int i=0;i<4;i++){
            View seg=new View(this);
            seg.setBackgroundColor(segColors[i]);
            segments.addView(seg,new LinearLayout.LayoutParams(0,-1,segWeights[i]));
        }
        scale.addView(segments,new FrameLayout.LayoutParams(-1,-1));
        TextView marker=tv("▼",13,true,TEXT);
        scale.addView(marker);
        scale.post(()->{
            float frac=(float)Math.max(0,Math.min(1,(bmi-14)/26.0));
            marker.setX(scale.getWidth()*frac-dp(7));
            marker.setY(-dp(2));
        });
        c.addView(scale);
        // Boundary labels sit exactly under the segment joints:
        // weights 4.5/6.5/5/10 on a 14..40 scale => joints at 18.5/25/30.
        FrameLayout scaleLabs=new FrameLayout(this);
        LinearLayout.LayoutParams sllp=lpW(); sllp.height=dp(16);
        scaleLabs.setLayoutParams(sllp);
        String[] boundLabs={"18.5","25","30"};
        float[] boundFrac={4.5f/26f,11f/26f,16f/26f};
        for(int i=0;i<3;i++){
            TextView bl=tv(boundLabs[i],10,false,MUTED);
            bl.setGravity(Gravity.CENTER);
            scaleLabs.addView(bl);
            final float frac=boundFrac[i];
            bl.post(()->bl.setX(scaleLabs.getWidth()*frac-bl.getWidth()/2f));
        }
        c.addView(scaleLabs);
        LinearLayout catLabs=row();
        String[] cats={t("কম","Under"),t("স্বাভাবিক","Normal"),t("বেশি","Over"),t("স্থূলতা","Obese")};
        float[] catW={4.5f,6.5f,5f,10f};
        for(int i=0;i<4;i++){
            TextView cl=tv(cats[i],10.5f,bmiCatIndex(bmi)==i,bmiCatIndex(bmi)==i?ACCENT2:MUTED);
            cl.setGravity(Gravity.CENTER);
            catLabs.addView(cl,new LinearLayout.LayoutParams(0,-2,catW[i]));
        }
        c.addView(catLabs);
        gap(c,6);
        c.addView(tv(t("BMI মানে Height অনুযায়ী ওজন ঠিক আছে কিনা তার একটা ধারণা।",
                "BMI gives an idea whether weight fits your height."),12,false,MUTED));
        gap(c,10);
        if(age<6||age>119||!(sex.equals("male")||sex.equals("female"))){
            c.addView(tv(t("BMR ও প্রতিদিনের ক্যালোরি (TDEE) দেখতে বসান:","To see BMR & daily calories (TDEE), fill in:"),13,true,TEXT));
            gap(c,6);
            if(age<6||age>119) c.addView(tv("⬜ "+t("বয়স (Age) — বসানো হয়নি","Age — not set"),13,false,TEXT));
            if(!(sex.equals("male")||sex.equals("female"))) c.addView(tv("⬜ "+t("লিঙ্গ (Sex) — বসানো হয়নি","Sex — not set"),13,false,TEXT));
            gap(c,10);
            Button fill2=btn(t("✏️ তথ্য বসান","✏️ Fill in details"),true);
            fill2.setOnClickListener(v->go("editdetails"));
            c.addView(fill2,lpW());
        }else{
            double bmr=10*w+6.25*h-5*age+(sex.equals("male")?5:-161);
            c.addView(tv("BMR: "+Math.round(bmr)+" kcal/"+t("দিন","day"),16,true,ACCENT2));
            gap(c,4);
            c.addView(tv(t("BMR মানে বিশ্রামে থাকলেও শরীর প্রতিদিন যত ক্যালোরি খরচ করে।",
                    "BMR is the calories your body burns at rest each day."),12,false,MUTED));
            gap(c,8);
            String[][] levels={
                {t("বসে কাজ","Sedentary"),"1.2"},
                {t("হালকা পরিশ্রম","Light"),"1.375"},
                {t("মাঝারি পরিশ্রম","Moderate"),"1.55"},
                {t("বেশি পরিশ্রম","Very active"),"1.725"},
                {t("ক্রীড়াবিদ / খুব বেশি পরিশ্রম","Athlete / extra active"),"1.9"},
            };
            c.addView(tv(t("প্রতিদিন মোট ক্যালোরি দরকার (TDEE):","Daily calorie need (TDEE):"),13.5f,true,TEXT));
            for(String[] lv:levels){
                LinearLayout line=row();
                LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(6);
                line.setLayoutParams(p);
                line.addView(tv(lv[0],13,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
                line.addView(tv(Math.round(bmr*Double.parseDouble(lv[1]))+" kcal",13.5f,true,TEXT));
                c.addView(line);
            }
            Db.Day today=Db.get(this).day(Db.today());
            gap(c,8);
            c.addView(tv(t("আজ হাঁটা-দৌড়ে খরচ হয়েছে আনুমানিক ","Burned today by walking/running: ~")
                    +Math.round(Prefs.calories(this,today.steps))+" kcal",12.5f,false,MUTED));
        }
        sourceLine(c,"WHO (BMI) • Mifflin–St Jeor formula (BMR)");
        gap(c,8);
        c.addView(tv(t("হিসাবটা আন্তর্জাতিক formula দিয়ে একদম ঠিকভাবে করা — তবে BMR/TDEE শরীরের আনুমানিক হিসাব, মাপা মান নয়। চিকিৎসকের পরামর্শের বিকল্প নয়।",
                "Calculated exactly with the international formula — but BMR/TDEE are body estimates, not measured values. Not medical advice."),11.5f,false,MUTED));
        gap(c,10);
        Button wl=btn(t("⚖️ ওজনের হিসাব (Weight Log)","⚖️ Weight Log"),false);
        wl.setOnClickListener(v->go("weightlog"));
        c.addView(wl,lpW());
    }
    void screenWeightLog(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("ওজনের হিসাব","Weight Log"),17,true,TEXT));
        gap(c,6);
        c.addView(tv(sp().getBoolean("weight_set",false)
                ?t("বর্তমান ওজন: ","Current weight: ")
                    +trimDecimal(Prefs.weightKg(this))+" kg"
                :t("বর্তমান ওজন: বসানো হয়নি","Current weight: not set"),14,true,ACCENT2));
        gap(c,10);
        Button add=btn(t("➕ আজকের ওজন যোগ করুন","➕ Add today's weight"),true);
        add.setOnClickListener(v->
            inputDialog(t("ওজন (kg)","Weight (kg)"),sp().getBoolean("weight_set",false)?trimDecimal(Prefs.weightKg(this)):"",true,val->{
                try{
                    float kg=Float.parseFloat(val);
                    if(kg<=20||kg>=300){ badInput(t("Weight ঠিকমতো লিখুন (kg-তে, যেমন 65)","Enter weight in kg, e.g. 65")); }
                    else if(kg>20&&kg<300){
                        Db.get(this).addWeight(kg);
                        sp().edit().putFloat("weight",kg).putBoolean("weight_set",true).apply();
                        Toast.makeText(this,t("✅ ওজন সেভ হয়েছে। BMI/BMR হালনাগাদ হয়েছে।",
                                "✅ Weight saved. BMI/BMR updated."),Toast.LENGTH_SHORT).show();
                        render();
                    }
                }catch(Exception ex){ badInput(t("Weight ঠিকমতো লিখুন (kg-তে, যেমন 65)","Enter weight in kg, e.g. 65")); }
            }));
        c.addView(add,lpW());
        List<Db.WeightEntry> entries=Db.get(this).weightEntries();
        if(entries.size()>=2){
            gap(c,12);
            int[] vals=new int[entries.size()]; String[] labs=new String[entries.size()];
            for(int i=0;i<entries.size();i++){
                vals[i]=(int)Math.round(entries.get(i).kg*10);
                labs[i]=i%Math.max(1,entries.size()/6)==0
                        ?new SimpleDateFormat("d/M",Locale.US).format(new Date(entries.get(i).ts)):"";
            }
            BarChart chart=new BarChart(vals,labs);
            chart.highlight=vals.length-1;
            c.addView(chart);
        }
        for(int i=entries.size()-1;i>=0;i--){
            Db.WeightEntry we=entries.get(i);
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(8);
            line.setLayoutParams(p);
            line.addView(tv(new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH)
                    .format(new Date(we.ts)),13,false,MUTED),
                    new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(trimDecimal((float)we.kg)+" kg",14,true,TEXT));
            gapH(line,8);
            TextView edit=tv("✏️",15,false,ACCENT2);
            edit.setContentDescription(t("ওজন বদলান","Edit weight"));
            edit.setOnClickListener(v->inputDialog(t("ওজন (kg)","Weight (kg)"),
                    trimDecimal((float)we.kg),true,val->{
                        try{
                            float kg=Float.parseFloat(val);
                            if(kg<=20||kg>=300) throw new Exception();
                            Db.get(this).updateWeight(we.id,kg);
                            refreshWeightFromLog();
                            Toast.makeText(this,t("✅ ওজন বদলানো হয়েছে।","✅ Weight updated."),
                                    Toast.LENGTH_SHORT).show();
                            render();
                        }catch(Exception ex){
                            badInput(t("Weight ঠিকমতো লিখুন (kg-তে, যেমন 65.5)",
                                    "Enter weight in kg, e.g. 65.5"));
                        }
                    }));
            line.addView(edit);
            gapH(line,10);
            TextView del=tv("🗑️",15,false,Color.parseColor("#F87171"));
            del.setContentDescription(t("ওজন মুছুন","Delete weight"));
            del.setOnClickListener(v->new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("এই ওজন মুছবেন?","Delete this weight entry?"))
                .setMessage(new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(new Date(we.ts))
                        +" • "+trimDecimal((float)we.kg)+" kg")
                .setPositiveButton(t("হ্যাঁ, মুছুন","Yes, delete"),(d,w)->{
                    Db.get(this).deleteWeight(we.id);
                    refreshWeightFromLog();
                    render();
                })
                .setNegativeButton(t("বাতিল","Cancel"),null).show());
            line.addView(del);
            c.addView(line);
        }
        if(entries.isEmpty()){
            gap(c,8);
            c.addView(tv(t("এখনো ওজন যোগ করা হয়নি।","No weight entries yet."),12.5f,false,MUTED));
        }
    }
    /** "65.5" stays "65.5", "65.0" shows "65" — decimals never truncated. */
    String trimDecimal(float v){
        String s=String.format(Locale.US,"%.2f",v);
        if(s.contains(".")) s=s.replaceAll("0+$","").replaceAll("\\.$","");
        return s;
    }
    /** After weight-log edit/delete, Profile weight = latest log entry. */
    void refreshWeightFromLog(){
        double latest=Db.get(this).latestWeightKg();
        if(latest>20&&latest<300)
            sp().edit().putFloat("weight",(float)latest).putBoolean("weight_set",true).apply();
    }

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
             "profile প্রোফাইল নাম name height উচ্চতা ফুট feet inch ইঞ্চি cm weight ওজন goal লক্ষ্য","profile",""},
            {"screen","⚙️","Settings",t("সব অপশন","All options"),
             "settings সেটিংস অপশন options","settings",""},
            {"screen","👨‍💻","Developer Info",t("অ্যাপটি কে বানিয়েছে + আমার অন্য App","Who made this app + my other apps"),
             "developer ডেভেলপার mashrafe মাশরাফে বানিয়েছে about অন্য app apps promotion open now play now strength expense social gaming gk master","developer",""},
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
            {"screen","✉️",t("যোগাযোগ / Bug Report","Contact / Bug Report"),
             t("সমস্যা পেলে Email করে জানান","Email us if you find a problem"),
             "bug report যোগাযোগ email ইমেইল contact সমস্যা জানান","help",""},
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
            {"settings","🎯","Daily Goal",goal>0?fmtInt(goal)+" Steps":t("বসানো হয়নি","Not set"),
             "goal লক্ষ্য daily target টার্গেট","editdetails",""},
            {"settings","⏸️",t("Step গোনা বন্ধ/চালু","Pause / Resume counting"),"",
             "pause resume বন্ধ চালু counting গোনা","quick",""},
            {"settings","🔔","Live Notification",t("Notification bar-এ Steps","Steps in notification bar"),
             "live notification নোটিফিকেশন bar","settings",""},
            {"metric","📍","Distance",Prefs.isHeightSet(this)?Prefs.formatDistance(this,today.steps):t("বসানো হয়নি","Not set"),
             "distance দূরত্ব km কিলোমিটার","metric","distance"},
            {"metric","🔥","Calories",Prefs.hasCaloriesEstimate(this)?String.format(Locale.US,"%.0f kcal",Prefs.calories(this,today.steps)):t("বসানো হয়নি","Not set"),
             "calories ক্যালোরি kcal burn","metric","calories"},
            {"metric","⏱️","Active Time",today.activeMin+" min",
             "active time সক্রিয় সময় মিনিট minute","metric","active"},
            {"metric","⚡","Speed","","speed গতি km/h pace","metric","speed"},
            {"metric","🚶","Walking",fmtInt(today.walk)+" Steps • "+Prefs.formatDistance(this,today.walk),
             "walking হাঁটা walk সময় দূরত্ব","walking",""},
            {"metric","🏃","Running",fmtInt(today.run)+" Steps • "+Prefs.formatDistance(this,today.run),
             "running দৌড় run সময় দূরত্ব pace","running",""},
            {"screen","❤️","BMI / BMR",t("স্বাস্থ্য: BMI, BMR, TDEE","Health: BMI, BMR, TDEE"),
             "bmi bmr tdee স্বাস্থ্য health ওজন weight age বয়স chart চার্ট গ্রাফ","profile",""},
            {"screen","⚖️",t("ওজনের হিসাব","Weight Log"),t("ওজনের গ্রাফ","Weight graph"),
             "weight log ওজন গ্রাফ","weightlog",""},
            {"screen","💧",t("পানির হিসাব","Water Intake"),t("গ্লাস, ml, Goal ও Reminder","Glasses, ml, goal & reminder"),
             "water পানি গ্লাস glass ml drink খাওয়া তৃষ্ণা","water",""},
            {"screen","😴",t("ঘুমের হিসাব","Sleep Log"),t("ঘুম ও ওঠার সময়, গড় ঘুম","Bedtime, wake time, average"),
             "sleep ঘুম bedtime wake ওঠা রাত","sleep",""},
            {"screen","🍽️",t("খাবারের ক্যালোরি","Food Calories"),t("ভাত, বিরিয়ানি, মাছ — সব খাবারের kcal","Rice, biryani, fish — kcal for foods"),
             "food খাবার ক্যালোরি calorie kcal ভাত বিরিয়ানি মাছ ডিম ফুচকা চা মিষ্টি rice biryani","food",""},
            {"screen","🍽️",t("খাবারের তালিকা","Food List"),t("সব বাংলাদেশি খাবার, Scientific নামসহ","All Bangladeshi foods with scientific names"),
             "food list খাবারের তালিকা scientific নাম আম mango mangifera ইলিশ hilsa শাক সবজি ফল মাছ মাংস স্ন্যাকস পানীয়","foodlist",""},
            {"screen","🏃","Running / Run Settings",t("Target, Interval, Voice, GPS","Targets, intervals, voice, GPS"),
             "running run দৌড় target interval voice gps route map weather আবহাওয়া pace splits metronome","running",""},
            {"screen","📊",t("Run-এর হিসাব","Run Stats"),t("Personal Best, Challenge, Export","Personal bests, challenge, export"),
             "run stats personal best challenge export gpx csv shoe জুতা prediction","runstats",""},
            {"screen","🧘",t("গাইড ও Plan","Guides & Plans"),t("Stretching, Breathing, Beginner Plan","Stretching, breathing, beginner plan"),
             "stretching breathing beginner plan guide ব্যায়াম","guides",""},
            {"screen","🌤️",t("আবহাওয়া","Weather"),t("তাপমাত্রা ও বৃষ্টির সম্ভাবনা","Temperature and rain chance"),
             "weather আবহাওয়া temperature বৃষ্টি rain","running",""},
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
        et.setSingleLine(true);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        et.setOnEditorActionListener((v,actionId,ev)->{
            if(actionId==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){
                searchQuery=et.getText().toString().trim();
                saveRecentSearch(searchQuery); render(); return true;
            }
            return false;
        });
        // Results as you type (debounced, focus/cursor restored).
        et.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence a,int b,int c2,int d){}
            public void onTextChanged(CharSequence a,int b,int c2,int d){}
            public void afterTextChanged(android.text.Editable e){
                String q=e.toString().trim();
                if(q.equals(searchQuery)) return;
                handler.removeCallbacksAndMessages("searchtype");
                handler.postDelayed(()->{
                    searchQuery=q; searchFocus=true; searchSel=et.getSelectionStart(); render();
                },"searchtype",350);
            }
        });
        c.addView(et,lpW());
        if(searchFocus){
            searchFocus=false;
            et.post(()->{
                et.requestFocus();
                et.setSelection(searchSel>=0?Math.min(searchSel,et.getText().length()):et.getText().length());
                android.view.inputmethod.InputMethodManager imm=
                    (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
                if(imm!=null) imm.showSoftInput(et,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            });
        }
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
        // Foods are searchable too (Bangla/English/scientific, fuzzy).
        java.util.List<String[]> foodHits=new ArrayList<>();
        if(searchQuery.trim().length()>=2){
            FoodSearch.Prepared pq=FoodSearch.prepare(searchQuery.trim());
            java.util.List<int[]> scored=new ArrayList<>();
            for(int i=0;i<FoodData.ITEMS.length;i++){
                String[] f=FoodData.ITEMS[i];
                int r=FoodSearch.rank(pq,f[1],f[2],f[3]);
                if(r!=FoodSearch.NO_MATCH&&r<4000) scored.add(new int[]{r,i});
            }
            scored.sort((x,y)->x[0]!=y[0]?Integer.compare(x[0],y[0]):Integer.compare(x[1],y[1]));
            for(int i=0;i<Math.min(10,scored.size());i++)
                foodHits.add(FoodData.ITEMS[scored.get(i)[1]]);
        }
        if(results.isEmpty()&&foodHits.isEmpty()){
            // handled by empty state above via results check below
        }
        if(results.isEmpty()&&foodHits.isEmpty()){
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
        root.addView(tv(t("ফলাফল: ","Results: ")+bnNum(String.valueOf(results.size()+foodHits.size())),13,true,MUTED));
        gap(root,8);
        if(!foodHits.isEmpty()){
            root.addView(tv(t("🍽️ খাবার","🍽️ Foods"),13.5f,true,ACCENT2));
            gap(root,6);
            for(String[] f:foodHits){
                LinearLayout r=card(root);
                LinearLayout line=row();
                TextView ic=tv(FoodList.foodEmoji(f),18,false,TEXT);
                ic.setGravity(Gravity.CENTER);
                ic.setLayoutParams(lp(dp(46),dp(46)));
                ic.setBackground(roundBg(iconBg(),BORDER,999));
                line.addView(ic); gapH(line,11);
                LinearLayout mid=col();
                mid.addView(tv(bn()?f[1]:f[2],15,true,TEXT));
                mid.addView(tv((bn()?f[2]:f[1])+" • "+bnNum(f[6])+" kcal",11.5f,false,MUTED));
                line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
                line.addView(tv("›",19,false,MUTED));
                r.addView(line);
                final String bnName=f[1];
                r.setOnClickListener(v->{ saveRecentSearch(searchQuery); go("fooddetail",bnName); });
            }
        }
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
                if(++shown>25){
                    root.addView(tv(t("আরও "+bnNum(String.valueOf(inGroup.size()-25))
                            +"টি ফলাফল আছে — খোঁজটা আরও নির্দিষ্ট করুন।",
                            "And "+(inGroup.size()-25)+" more — narrow your search."),
                            12,false,MUTED));
                    gap(root,8);
                    break;
                }
                LinearLayout r=card(root);
                LinearLayout line=row();
                TextView ic=tv(item.icon,18,false,TEXT);
                ic.setGravity(Gravity.CENTER);
                ic.setLayoutParams(lp(dp(46),dp(46)));
                ic.setBackground(roundBg(iconBg(),BORDER,999));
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
                        new AlertDialog.Builder(this,dialogStyle()).setTitle("💬 Daily Quote")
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
        boolean anyUnseen=false,anySeen=false;
        for(Db.Notif n:list){ if(n.seen) anySeen=true; else anyUnseen=true; }
        if(anyUnseen){
            Button markAll=btn(t("সব পড়া হয়েছে বলে ধরুন","Mark all as read"),false);
            markAll.setOnClickListener(v->{ Db.get(this).markAllSeen(); render(); });
            root.addView(markAll,lpW());
            gap(root,10);
        }
        // Delete options (user request 2026-12-30): old notifications
        // are useless — delete read ones, or delete everything.
        if(anySeen){
            Button delRead=btn(t("🗑️ পড়া নোটিফিকেশনগুলো মুছুন","🗑️ Delete read notifications"),false);
            delRead.setOnClickListener(v->new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("পড়া নোটিফিকেশন মুছবেন?","Delete read notifications?"))
                .setMessage(t("পড়া হয়ে যাওয়া সব নোটিফিকেশন মুছে যাবে। না-পড়াগুলো থাকবে।",
                        "All read notifications will be deleted. Unread ones will stay."))
                .setPositiveButton(t("হ্যাঁ, মুছুন","Yes, delete"),(d,w)->{
                    int n=Db.get(this).deleteReadNotifs();
                    Toast.makeText(this,t("🗑️ "+n+"টি নোটিফিকেশন মোছা হয়েছে।",
                            "🗑️ Deleted "+n+" notifications."),Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton(t("বাতিল","Cancel"),null).show());
            root.addView(delRead,lpW());
            gap(root,10);
        }
        if(!list.isEmpty()){
            Button delAll=btn(t("🗑️ সব নোটিফিকেশন মুছুন","🗑️ Delete all notifications"),false);
            delAll.setOnClickListener(v->new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("সব নোটিফিকেশন মুছবেন?","Delete all notifications?"))
                .setMessage(t("সব নোটিফিকেশন মুছে যাবে, আর ফেরত পাওয়া যাবে না।",
                        "All notifications will be deleted and cannot be recovered."))
                .setPositiveButton(t("হ্যাঁ, সব মুছুন","Yes, delete all"),(d,w)->{
                    int n=Db.get(this).deleteAllNotifs();
                    Toast.makeText(this,t("🗑️ "+n+"টি নোটিফিকেশন মোছা হয়েছে।",
                            "🗑️ Deleted "+n+" notifications."),Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton(t("বাতিল","Cancel"),null).show());
            root.addView(delAll,lpW());
            gap(root,10);
        }
        for(Db.Notif n:list){
            LinearLayout c=card(root);
            LinearLayout line=row();
            LinearLayout left=col();
            left.addView(tv(n.title,14,true,n.seen?MUTED:TEXT));
            left.addView(tv(n.body,12.5f,false,MUTED));
            left.addView(tv(new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(n.ts)),11,false,MUTED));
            line.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
            if(!n.seen){ line.addView(tv("●",13,true,ACCENT2)); gapH(line,8); }
            // Single delete: tap 🗑️ on the card (no confirm — old
            // notifications have no value, fast cleanup wanted).
            TextView del=tv("🗑️",16,false,Color.parseColor("#F87171"));
            del.setContentDescription(t("এই নোটিফিকেশন মুছুন","Delete this notification"));
            pad(del,8,8,4,8);
            del.setOnClickListener(v->{
                Db.get(this).deleteNotif(n.id);
                Toast.makeText(this,t("🗑️ নোটিফিকেশন মোছা হয়েছে।",
                        "🗑️ Notification deleted."),Toast.LENGTH_SHORT).show();
                render();
            });
            line.addView(del);
            c.addView(line);
            c.setOnClickListener(v->{
                Db.get(this).markSeen(n.id);
                if(n.title.contains("Update")) go("settings");
                else go("records");
            });
        }
        // Opening the list does NOT mark everything seen; only a tap
        // (or the explicit button above) does.
    }

    // ---------- QUICK ACTIONS (centre button) ----------
    void screenQuick(LinearLayout root){
        Db.Day today=Db.get(this).day(Db.today());
        int goal=Prefs.goal(this);
        LinearLayout c=card(root);
        c.addView(tv(t("আজকের সারাংশ","Today's Summary"),17.5f,true,TEXT));
        gap(c,7);
        c.addView(tv(goal>0?fmtInt(today.steps)+" / "+fmtInt(goal)+" Steps ("+Math.min(100,today.steps*100/goal)+"%)"
                :fmtInt(today.steps)+" Steps • "+t("Goal বসানো হয়নি","Goal not set"),17,true,ACCENT2));
        c.addView(tv("📍 "+Prefs.formatDistance(this,today.steps)
                +(Prefs.hasCaloriesEstimate(this)
                    ?String.format(Locale.US,"   🔥 %.0f kcal",Prefs.calories(this,today.steps))
                    :"   🔥 —")
                +"   ⏱️ "+today.activeMin+" min",12.5f,false,MUTED));
        gap(c,11);
        boolean paused=Prefs.paused(this);
        Button pauseBtn=btn(paused?t("▶️ Step গোনা আবার চালু করুন","▶️ Resume counting")
                :t("⏸️ Step গোনা সাময়িক বন্ধ করুন","⏸️ Pause counting"),!paused);
        pauseBtn.setOnClickListener(v->{
            setGlobalPaused(!paused);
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
        boolean sensorKnown=sp().contains("sensor_hardware");
        boolean hw=sp().getBoolean("sensor_hardware",false);
        String name=sp().getString("sensor_name","—");
        LinearLayout c=card(root);
        c.addView(tv("Sensor",17.5f,true,TEXT));
        gap(c,7);
        c.addView(tv(!sensorKnown
                ?t("ℹ️ এখনো জানা যায়নি কোন sensor দিয়ে গোনা হচ্ছে — Step গোনা শুরু হলেই এখানে দেখাবে।",
                    "ℹ️ Not known yet which sensor counts — it will show here once counting starts.")
                :hw?t("✅ Hardware Step Sensor ব্যবহার হচ্ছে","✅ Hardware step sensor in use")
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
        o.addView(tv(t("Step গোনা আর আপনার সব তথ্য সম্পূর্ণ offline — ফোনেই থাকে, কোথাও পাঠানো হয় না। Internet শুধু Update চেক, আবহাওয়া আর GPS Map-এর ছবির জন্য — তাও আপনি চালু করলেই।",
                "Step counting and all your data are fully offline on this phone, never sent anywhere. Internet is used only when you check for updates in Settings."),12.5f,false,MUTED));
        gap(o,9);
        Button pauseBtn=btn(Prefs.paused(this)?t("▶️ Step গোনা চালু করুন","▶️ Resume counting")
                :t("⏸️ Step গোনা বন্ধ করুন","⏸️ Pause counting"),false);
        pauseBtn.setOnClickListener(v->{
            setGlobalPaused(!Prefs.paused(this)); render();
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
        c.addView(pill("Version "+UpdateChecker.currentVersion(this)+" (Build "+UpdateChecker.currentVersionCode(this)+")"));
        LinearLayout d=card(root);
        d.addView(tv(t("এই অ্যাপ কী করে","What this app does"),17,true,TEXT));
        gap(d,6);
        d.addView(tv(t("প্রতিদিনের হাঁটা-দৌড়ের Step, Distance, Calories, Active Time আর Speed হিসাব করে। Daily Goal, Streak, Records, Badge, History গ্রাফ, Home Screen Widget — সবই আছে। সম্পূর্ণ offline, কোনো account লাগে না।",
                "Counts your daily walking and running steps, distance, calories, active time and speed. Daily goal, streak, records, badges, history graphs and a home-screen widget — fully offline, no account needed."),12.5f,false,MUTED));
        gap(d,9);
        Button feat=btn(t("🌟 সব Feature দেখুন","🌟 See all features"),false);
        feat.setOnClickListener(v->go("features"));
        d.addView(feat,lpW());
        gap(d,8);
        Button dev=btn("👨‍💻 Developer Info",false);
        dev.setOnClickListener(v->go("developer"));
        d.addView(dev,lpW());
        gap(d,8);
        Button priv=btn("🔒 Privacy Policy",false);
        priv.setOnClickListener(v->go("privacy"));
        d.addView(priv,lpW());
        gap(d,8);
        Button contact=btn(t("✉️ যোগাযোগ / Bug Report","✉️ Contact / Bug Report"),false);
        contact.setOnClickListener(v->contactBugReport());
        d.addView(contact,lpW());
    }

    /** All-features guide (user 2026-12-30): what the app can do, in
     *  simple Bangla/English. Reached from Settings + About.
     *  Two columns side by side (v2.5): everyday Basic features on the
     *  left, Advanced extras on the right. The app has no premium/paid
     *  tier — every feature in both columns is free and unlocked, and
     *  the page says so plainly instead of implying a paywall. */
    void screenFeatures(LinearLayout root){
        String[][][] groups={
          {{"👣 Step গোনা","👣 Step counting"},
           {"পা ফেললেই Step বাড়বে — বাটন চাপতে হবে না, নিজে নিজেই গুনবে। ফোনের আসল sensor ব্যবহার হয়, ভুয়া নড়াচড়া বাদ দেওয়া হয়।",
            "Steps count the moment your foot lands — no button to press. Uses the phone's real sensor and rejects fake movement."},
           {"Walking আর Running আলাদা হিসাব, Speed আর Active Time-ও দেখা যাবে।",
            "Walking and running counted separately, with speed and active time."}},
          {{"🎯 Goal, Streak ও Badge","🎯 Goal, streak & badges"},
           {"প্রতিদিনের Goal বসাতে পারবেন, পূরণ হলে notification আসবে। পরপর কত দিন Goal পূরণ হলো সেটাই Streak, আর Streak অনুযায়ী Badge পাবেন।",
            "Set a daily goal and get notified when you reach it. Your streak counts goal days in a row, and badges reward longer streaks."}},
          {{"📊 History ও Records","📊 History & records"},
           {"ঘণ্টা অনুযায়ী, সাপ্তাহিক আর মাসিক graph; সেরা দিন, মোট Steps, Highlights — সব দেখা যাবে।",
            "Hourly, weekly and monthly graphs, your best day, all-time total and highlights."}},
          {{"🏃 Running / Walking Session","🏃 Running / walking sessions"},
           {"দৌড় বা হাঁটার আলাদা session: সময়, Distance, Pace, প্রতি কিলোমিটারের হিসাব, GPS Map-এ রাস্তা, আবহাওয়া, voice ঘোষণা।",
            "Dedicated run/walk sessions: time, distance, pace, per-km splits, GPS route map, weather and voice announcements."}},
          {{"❤️ স্বাস্থ্য","❤️ Health"},
           {"Height, Weight, Age, Sex বসালে BMI ও BMR হিসাব হবে। পানি খাওয়া, ঘুম আর খাবারের Calories-ও লিখে রাখতে পারবেন — ১,২৫৯টা খাবারের তালিকাসহ।",
            "BMI and BMR from your height, weight, age and sex. Log water, sleep and food calories, with a list of 1,259 foods."}},
          {{"🔔 Reminder ও Widget","🔔 Reminders & widget"},
           {"হাঁটার reminder, পানির reminder, Home Screen Widget আর Live Notification-এ আজকের Steps।",
            "Walk and water reminders, a home-screen widget and today's steps in a live notification."}},
          {{"💾 Backup ও Update","💾 Backup & updates"},
           {"সব তথ্য Backup করে রাখা যাবে, Auto Backup-ও আছে। নতুন version এলে অ্যাপ নিজেই জানাবে আর অ্যাপের ভেতর থেকেই Update হবে।",
            "Back up all your data, with auto backup too. The app tells you about new versions and updates from inside the app."}},
          {{"🔒 Privacy","🔒 Privacy"},
           {"সব তথ্য শুধু আপনার ফোনে থাকে। কোনো account লাগে না, বিজ্ঞাপন নেই। Internet শুধু Update, আবহাওয়া আর Map-এর জন্য — তাও আপনি চালু করলে।",
            "All data stays only on your phone. No account, no ads. Internet is only for updates, weather and maps, when you enable them."}},
          {{"🎨 সাজানো","🎨 Personalise"},
           {"বাংলা/English ভাষা, Dark/Mid/Light theme, লেখার আকার, রঙ — নিজের মতো সাজাতে পারবেন। Search দিয়ে অ্যাপের সবকিছু খুঁজে পাবেন।",
            "Bangla/English, dark/mid/light themes, text size and colours. Search finds everything in the app."},
           {"অ্যাপ খুললেই Logo, নাম আর স্বাগতম লেখাসহ সুন্দর Welcome পর্দা আসবে, নিচের line ৪–৫ সেকেন্ডে ভরে অ্যাপে ঢুকবে — চাইলে চাপ দিয়েই এড়িয়ে যাওয়া যাবে। Step গোনা এর জন্য থামে না, পেছনে চলতেই থাকে।",
            "Every open starts with a Welcome screen — logo, app name and a progress line that fills in 4–5 seconds, then glides into the app. Tap anywhere to skip; step counting never waits for it."}},
          {{"📱 আমার অন্য App","📱 My other apps"},
           {"Developer Info পেজে Developer-এর বাকি ৯টা App-এর আসল Logo, নাম আর ছোট পরিচিতি আছে। Open Now / Play Now চাপলেই GitHub থেকে সেই App-এর latest version download হবে।",
            "The Developer Info page shows the developer's other nine apps with their real logos, names and a short line. Tap Open Now / Play Now to download that app's latest version from GitHub."}},
        };
        // Which column each group belongs to, same order as groups[]:
        // Basic = everyday core (counting, goal, privacy, personalise);
        // Advanced = deeper tools (graphs/records, sessions, health
        // logging, reminders/widget, backup/update). Nothing is removed
        // or locked — both columns are fully free.
        boolean[] basic={true,true,false,false,false,false,false,true,true,true};

        LinearLayout intro=card(root);
        intro.addView(tv(t("🌟 সব Feature সবার জন্য খোলা","🌟 Every feature is open to everyone"),16,true,TEXT));
        gap(intro,5);
        intro.addView(tv(t("কোনো Feature বন্ধ বা লক করা নেই। বামে প্রতিদিনের সাধারণ (Basic) Feature, ডানে বাড়তি বিশেষ (Advanced) Feature — দুই দিকের সবই সবার জন্য খোলা।",
                "Nothing is locked. Everyday Basic features are on the left, extra Advanced features on the right, and both sides are open to everyone."),12.5f,false,MUTED));

        LinearLayout cols=row();
        cols.setGravity(Gravity.TOP);
        LinearLayout[] columns=new LinearLayout[2];
        String[][] heads={
            {"✅ সাধারণ\nBasic","✅ Basic\nEveryday"},
            {"⭐ বিশেষ\nAdvanced","⭐ Advanced\nExtras"}};
        for(int side=0;side<2;side++){
            LinearLayout column=col();
            TextView head=tv(t(heads[side][0],heads[side][1]),14.5f,true,
                    side==0?TEXT:Color.parseColor("#052E16"));
            head.setGravity(Gravity.CENTER);
            head.setBackground(roundBg(side==0?CARD:ACCENT,side==0?BORDER:ACCENT,16));
            pad(head,8,10,8,10);
            LinearLayout.LayoutParams hp=lpW(); hp.bottomMargin=dp(9);
            column.addView(head,hp);
            columns[side]=column;
            if(side==1) gapH(cols,9);
            cols.addView(column,new LinearLayout.LayoutParams(0,-2,1f));
        }
        for(int gi=0;gi<groups.length;gi++){
            String[][] g=groups[gi];
            LinearLayout c=col();
            c.setBackground(roundBg(CARD,BORDER,16));
            pad(c,11,11,11,11);
            LinearLayout.LayoutParams cp=lpW(); cp.bottomMargin=dp(9);
            // Titles/bullets wrap in full — no maxLines or ellipsize, so
            // nothing is cut off however narrow the column or large the
            // user's text-size setting; the page simply scrolls taller.
            c.addView(tv(t(g[0][0],g[0][1]),13.5f,true,TEXT));
            for(int i=1;i<g.length;i++){
                gap(c,5);
                c.addView(tv("• "+t(g[i][0],g[i][1]),11.5f,false,MUTED));
            }
            columns[basic[gi]?0:1].addView(c,cp);
        }
        root.addView(cols,lpW());
    }
    void screenPrivacy(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv("Privacy Policy",16,true,TEXT));
        gap(c,8);
        String[][] secs={
            {t("আপনার তথ্য কোথায় থাকে","Where your data stays"),
             t("আপনার Steps, History, Profile (নাম, Height, Weight) — সব তথ্য শুধু আপনার ফোনেই থাকে। কোনো server-এ পাঠানো হয় না, কোনো account নেই, কোনো বিজ্ঞাপন বা tracking নেই। অ্যাপ মুছে ফেললে (Uninstall) ফোনে থাকা তথ্যও মুছে যাবে। তাই Settings থেকে Backup ফাইল বের করে রাখুন, অথবা Auto Backup Folder বসিয়ে দিন — তাহলে অ্যাপ মুছলেও Backup ফাইল থেকে সব ফিরিয়ে আনা যাবে। GitHub-এ শুধু অ্যাপের Code আর APK থাকে, আপনার ব্যক্তিগত তথ্য কখনো GitHub-এ যায় না।",
               "Your steps, history and profile (name, height, weight) stay only on your phone. Nothing is sent to any server, there is no account, no ads and no tracking. Uninstalling deletes the data, so take a Backup from Settings if you want to keep it.")},
            {t("Internet কখন ব্যবহার হয়","When internet is used"),
             t("তিনটি কাজে: (১) Update চেক — GitHub থেকে নতুন version আছে কিনা দেখতে; (২) আবহাওয়া — Open-Meteo থেকে তাপমাত্রা আনতে (শুধু শহর/অবস্থানটুকু যায়); (৩) GPS Map-এর ছবি — OpenStreetMap থেকে। Step গোনা আর আপনার তথ্যের জন্য কখনোই internet লাগে না, তথ্য ফোনেই থাকে। GitHub-এ শুধু অ্যাপের Code আর APK থাকে, আপনার ব্যক্তিগত তথ্য কখনো GitHub-এ যায় না। কোনো account বা Google Sign-In নেই — অ্যাপটি শুধু আপনার নিজের ব্যবহারের জন্য।",
               "Three uses: (1) update check on GitHub; (2) weather from Open-Meteo (only city/coordinates sent); (3) GPS map tiles from OpenStreetMap. Counting and your data never need internet and stay on the phone. GitHub holds only code and the APK, never personal data. No account or Google Sign-In — personal use only.")},
            {t("Permissionগুলো কেন লাগে","Why each permission is needed"),
             t("• Physical Activity: Step গোনার জন্য।\n• Notifications: Goal পূরণের খবর আর Live Steps দেখানোর জন্য।\n• Foreground Service: অ্যাপ বন্ধ থাকলেও গোনা চালু রাখতে।\n• Boot Completed: ফোন restart-এর পর গোনা আবার শুরু করতে।\n• Vibration: Goal পূরণ হলে জানাতে।\n• Battery Optimization ছাড়: কিছু ফোন যাতে অ্যাপ বন্ধ করে Step মিস না করে।\n• Internet: Update চেক, আবহাওয়া আর Map-এর ছবির জন্য।\n• Location: শুধু আপনি GPS Route/আবহাওয়া চালু করলে।",
               "• Physical Activity: to count steps.\n• Notifications: goal alerts and live steps.\n• Foreground Service: keep counting with the app closed.\n• Boot Completed: restart counting after reboot.\n• Vibration: goal-reached alert.\n• Battery exemption: stop some phones killing counting.\n• Internet: update check, weather, map tiles.\n• Location: only if you enable GPS route/weather.")},
            {t("যোগাযোগ","Contact"),
             t("কোনো সমস্যা বা প্রশ্ন থাকলে Help বা Settings থেকে \"যোগাযোগ / Bug Report\"-এ চাপ দিয়ে Email করুন: whyitworks.science@gmail.com",
               "For any problem or question, tap \"Contact / Bug Report\" in Help or Settings to email: whyitworks.science@gmail.com")},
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
        head.addView(developerAvatarView(84));
        gapH(head,14);
        LinearLayout names=col();
        names.addView(tv(t("তৈরি করেছেন","Built by"),11,true,MUTED));
        TextView name=tv("Md. Mashrafe Fardoush",19,true,TEXT);
        name.setTypeface(Typeface.SERIF,Typeface.BOLD);
        names.addView(name);
        gap(names,5);
        names.addView(pill("👣 My Step Counter • v"+UpdateChecker.currentVersion(this)));
        head.addView(names,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(head);
        gap(c,11);
        c.addView(tv(t("প্রতিদিনের হাঁটার সঙ্গী হিসেবে বানানো — যাতে সুস্থ থাকা সহজ হয়, ইনশাআল্লাহ।",
                "Built as a daily walking companion, to make staying healthy easier, InshaAllah."),12.5f,false,MUTED));
        LinearLayout info=card(root);
        String[][] rows={{"📱 Platform","Android"},{"🔨 Build",String.valueOf(UpdateChecker.currentVersionCode(this))},{"📦 Package","com.mashrafe.stepcounter"},
                {"🌐 Language",t("বাংলা + English","Bangla + English")}};
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(6); p.bottomMargin=dp(6);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],13.5f,true,TEXT));
            info.addView(line);
        }
        // Developer's other apps: this app itself is excluded; the
        // other eight keep their true serial numbers (1,3,4,5,6,7,8,9,10)
        // in the owner's order. Each card shows the app's real logo
        // prominently with only a small serial badge on its corner.
        // keeps the screenshot-style dark-green look in every theme,
        // and its button opens the GitHub latest-release download.
        LinearLayout promoHead=card(root);
        promoHead.addView(tv(t("📱 আমার অন্য App","📱 My Other Apps"),17,true,TEXT));
        gap(promoHead,5);
        promoHead.addView(tv(t("Developer-এর বাকি ৯টা App — পছন্দেরটায় Open Now / Play Now চাপলেই GitHub থেকে latest version download হবে।",
                "The developer's other nine apps — tap Open Now / Play Now to download the latest version from GitHub."),12.5f,false,MUTED));
        Object[][] otherApps={
            {1,R.drawable.promo_strength_builder,"My Strength Builder",
             "You are stronger than the urge.","Open Now",
             "https://github.com/Mashrafe0274/my-strength-builder-updates/releases/latest/download/My-Strength-Builder.apk"},
            {3,R.drawable.promo_expense,"My Expense",
             "Track easily, spend wisely.","Open Now",
             "https://github.com/Mashrafe0274/MyExpense/releases/latest/download/MyExpense.apk"},
            {4,R.drawable.promo_social_tracker,"My Social Tracker",
             "All your social followers in one place.","Open Now",
             "https://github.com/Mashrafe0274/MySocialTracker/releases/latest/download/MySocialTracker.apk"},
            {5,R.drawable.promo_gaming_app,"My Gaming App",
             "Play, win, level up.","Play Now",
             "https://github.com/Mashrafe0274/MyGamingApp/releases/latest/download/MyGamingApp.apk"},
            {6,R.drawable.promo_gk_master,"My GK Master",
             "Grow knowledge, be a Master.","Open Now",
             "https://github.com/Mashrafe0274/MyGKMaster/releases/latest/download/MyGKMaster.apk"},
            {7,R.drawable.promo_weather_app,"My Weather App",
             "Weather, alerts and disasters.","Open Now",
             "https://github.com/Mashrafe0274/MyWeatherApp/releases/latest/download/MyWeatherApp.apk"},
            {8,R.drawable.promo_calculator_pro,"My Calculator Pro",
             "Fast, exact, professional.","Open Now",
             "https://github.com/Mashrafe0274/MyCalculatorPro/releases/latest/download/MyCalculatorPro.apk"},
            {9,R.drawable.promo_theme,"My Theme",
             "Dark wallpapers, themes and fonts.","Open Now",
             "https://github.com/Mashrafe0274/MyTheme/releases/latest/download/MyTheme.apk"},
            {10,R.drawable.promo_ramadan,"My Ramadan",
             "Ramadan, prayer times and Quran.","Open Now",
             "https://github.com/Mashrafe0274/MyRamadan/releases/latest/download/MyRamadan.apk"},
        };
        for(int i=0;i<otherApps.length;i++){
            final int serialNo=(Integer)otherApps[i][0];
            final String appName=(String)otherApps[i][2];
            final String actionLabel=(String)otherApps[i][4];
            final String downloadUrl=(String)otherApps[i][5];
            boolean play=actionLabel.equals("Play Now");
            LinearLayout promo=col();
            promo.setGravity(Gravity.CENTER_HORIZONTAL);
            GradientDrawable promoBg=new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.parseColor("#06351F"),Color.parseColor("#02140B")});
            promoBg.setCornerRadius(dp(22));
            promoBg.setStroke(dp(1.2f),Color.parseColor("#14532D"));
            promo.setBackground(promoBg);
            pad(promo,16,16,16,16);
            LinearLayout.LayoutParams pp=lpW(); pp.bottomMargin=dp(11);
            root.addView(promo,pp);

            // Real logo, prominent (60dp, rounded); the serial is
            // only a small 20dp badge overlaid on its top corner —
            // never a big number square in place of the logo.
            FrameLayout logoWrap=new FrameLayout(this);
            logoWrap.setLayoutParams(lp(dp(66),dp(66)));
            ImageView logo=new ImageView(this);
            logo.setImageResource((Integer)otherApps[i][1]);
            logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            FrameLayout.LayoutParams logoLp=new FrameLayout.LayoutParams(dp(60),dp(60));
            logoLp.gravity=Gravity.CENTER;
            logo.setLayoutParams(logoLp);
            logo.setClipToOutline(true);
            logo.setOutlineProvider(new ViewOutlineProvider(){
                @Override public void getOutline(View view,Outline outline){
                    outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),dp(14));
                }
            });
            logo.setContentDescription(appName+" logo");
            logoWrap.addView(logo);
            TextView serial=tv(String.valueOf(serialNo),10.5f,true,
                    Color.parseColor("#052E16"));
            serial.setGravity(Gravity.CENTER);
            serial.setBackground(roundBg(Color.parseColor("#D4AF37"),
                    Color.parseColor("#D4AF37"),999));
            FrameLayout.LayoutParams badgeLp=new FrameLayout.LayoutParams(
                    dp(20),dp(20),Gravity.TOP|Gravity.START);
            serial.setLayoutParams(badgeLp);
            logoWrap.addView(serial);
            promo.addView(logoWrap);
            gap(promo,10);

            TextView promoName=tv(appName,17,true,Color.WHITE);
            promoName.setGravity(Gravity.CENTER);
            promo.addView(promoName);
            gap(promo,3);
            TextView promoLine=tv((String)otherApps[i][3],12.5f,false,
                    Color.parseColor("#5ED6B2"));
            promoLine.setGravity(Gravity.CENTER);
            promo.addView(promoLine);
            gap(promo,12);

            Button action=new Button(this);
            action.setText(actionLabel);
            action.setTextSize(ts(14));
            action.setTypeface(fontBold);
            action.setAllCaps(false);
            action.setTextColor(play?Color.parseColor("#052E16"):Color.WHITE);
            int actionColor=Color.parseColor(play?"#D4AF37":"#16A34A");
            action.setBackground(roundBg(actionColor,actionColor,999));
            action.setMinHeight(dp(44));
            pad(action,18,8,18,8);
            action.setLayoutParams(lp(dp(168),ViewGroup.LayoutParams.WRAP_CONTENT));
            action.setContentDescription(actionLabel+" — "+appName);
            action.setOnClickListener(v->openOtherApp(downloadUrl));
            promo.addView(action);
            promo.setClickable(true);
            promo.setContentDescription(appName+" — "+actionLabel);
            promo.setOnClickListener(v->openOtherApp(downloadUrl));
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

    /** Open another app's GitHub latest-release download in the browser. */
    void openOtherApp(String url){
        try{
            Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse(url));
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        }catch(Exception e){
            Toast.makeText(this,t("Browser খোলা যায়নি — আবার চেষ্টা করুন।",
                    "Could not open the browser — please try again."),
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---------- picker dialog (screenshot style) ----------
    interface PickCb{ void picked(int idx); }
    void showPicker(String title,String[] labels,int selected,PickCb cb){
        LinearLayout list=col();
        list.setBackground(roundBg(CARD,BORDER,20));
        pad(list,16,14,16,10);
        list.addView(tv(title,18,true,TEXT));
        gap(list,10);
        AlertDialog dlg=new AlertDialog.Builder(this,dialogStyle()).setView(list).create();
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
        stIcon.setBackground(roundBg(iconBg(),BORDER,999));
        stLine.addView(stIcon);
        gapH(stLine,11);
        LinearLayout stMid=col();
        stMid.addView(tv(pausedNow?t("Step গোনা বন্ধ আছে","Counting is paused")
                :t("Step গোনা চলছে","Counting is on"),15,true,pausedNow?TEXT:ACCENT2));
        stMid.addView(tv(t("আজ ","Today ")+fmtInt(Db.get(this).day(Db.today()).steps)+" Steps • "
                +(!sp().contains("sensor_hardware")?"Sensor":sp().getBoolean("sensor_hardware",false)?"Hardware Sensor":"Accelerometer")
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
                sp().edit().putString("lang",idx==0?"bn":"en").apply(); StepWidget.updateAllNow(this); render();
            }));
        String appearance=sp().getString("appearance","dark");
        final String[] appKeys={"dark","mid","light","system"};
        final String[] appLabels={"🌙 Dark","🌗 Mid Theme","☀️ Light","📱 System"};
        int appSel=0; for(int i=0;i<appKeys.length;i++) if(appKeys[i].equals(appearance)) appSel=i; final int appSelF=appSel;
        settingRow(g,"🎨","Appearance",t("থিম বেছে নিন","Choose theme"),
            appLabels[appSel].substring(2),()->
            showPicker("Appearance",appLabels,appSelF,idx->{
                sp().edit().putString("appearance",appKeys[idx])
                        .putBoolean("dark",appKeys[idx].equals("dark")||appKeys[idx].equals("mid")).apply(); render();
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
            toggleRow(ds,"🎞️","Animation",
                t("Screen বদলালে মসৃণ Animation হবে। বন্ধ করলে সব সঙ্গে সঙ্গে আসবে।",
                  "Smooth transitions between screens. Off = instant."),
                animOn(),()->{
                    sp().edit().putBoolean("animation_on",!animOn()).apply(); render();
                });
        }

        // Counting
        LinearLayout cn=card(root);
        cn.addView(tv(t("Step গোনা","Counting"),17,true,TEXT));
        settingRow(cn,"🎯","Daily Goal","",Prefs.isGoalSet(this)?fmtInt(Prefs.goal(this))+" Steps":t("বসানো হয়নি","Not set"),()->
            inputDialog("Daily Goal (Steps)",Prefs.isGoalSet(this)?String.valueOf(Prefs.goal(this)):"",true,v->{
                try{ int gv=Integer.parseInt(v); if(gv>=100&&gv<=100000){
                    Prefs.setGoal(this,gv); StepWidget.updateAll(this); render(); }
                    else badInput(t("Goal ঠিকমতো লিখুন (যেমন 10000)","Enter a goal, e.g. 10000")); }
                catch(Exception ex){ badInput(t("Goal ঠিকমতো লিখুন (যেমন 10000)","Enter a goal, e.g. 10000")); }
            }));
        toggleRow(cn,"⏸️",t("Step গোনা বন্ধ রাখুন","Pause counting"),
            t("গাড়িতে থাকলে বন্ধ রাখলে ভুল Step হবে না।","Pause while travelling to avoid false steps."),
            Prefs.paused(this),()->{
                setGlobalPaused(!Prefs.paused(this));
                render();
            });
        toggleRow(cn,"🔔","Live Notification",
            t("Notification bar-এ আজকের Steps দেখাবে। বন্ধ করলেও Step গোনার জন্য ছোট notification থাকতে পারে (Android-এর নিয়ম)।",
              "Shows today's steps in the notification bar. A minimal counting notification may remain when off (Android rule)."),
            Prefs.liveNotif(this),()->{
                sp().edit().putBoolean("livenotif",!Prefs.liveNotif(this)).apply();
                try{ StepService.start(this); }catch(Exception ignored){}
                render();
            });
        settingRow(cn,"📡","Sensor",
            !sp().contains("sensor_hardware")?t("গোনা শুরু হলে জানা যাবে","Known once counting starts")
                    :sp().getBoolean("sensor_hardware",false)?t("Hardware Step Sensor চলছে","Hardware step sensor active")
                    :t("Accelerometer দিয়ে গোনা হচ্ছে","Accelerometer fallback"),
            "",()->go("sensor"));

        // Data
        LinearLayout da=card(root);
        da.addView(tv(t("তথ্য (Backup)","Data (Backup)"),17,true,TEXT));
        settingRow(da,"💾",t("Backup বের করুন","Export Backup"),
            t("সব দিনের হিসাব ফাইলে সেভ করুন।","Save all your history to a file."),"",this::exportBackup);
        settingRow(da,"📂",t("Backup ফিরিয়ে আনুন","Import Backup"),
            t("আগের Backup ফাইল থেকে হিসাব ফেরত আনুন।","Restore history from a backup file."),"",this::importBackup);
        long lastBackup=sp().getLong("last_backup_at",0);
        gap(da,6);
        da.addView(tv(lastBackup>0?t("শেষ Backup: ","Last backup: ")
                +new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(lastBackup))
                :t("এখনো কোনো Backup নেওয়া হয়নি।","No backup taken yet."),12,false,MUTED));
        if(BackupUtil.autoBackupNeedsAttention(this)){
            gap(da,8);
            LinearLayout warn=row();
            warn.setBackground(roundBg(Color.parseColor(themeDark?"#3B2F0B":"#FEF3C7"),
                    Color.parseColor("#F59E0B"),14));
            pad(warn,12,10,12,10);
            warn.addView(tv(t("⚠️ Auto Backup লেখা যাচ্ছে না — Folder মুছে গেছে বা অনুমতি হারিয়ে গেছে হতে পারে।",
                    "⚠️ Auto Backup cannot write — the folder may be gone or permission lost."),
                    12.5f,true,TEXT),new LinearLayout.LayoutParams(0,-2,1f));
            Button fix=btn(t("ঠিক করুন","Fix"),true);
            fix.setOnClickListener(v->showAutoBackupAttention());
            warn.addView(fix);
            da.addView(warn,lpW());
            gap(da,6);
        }
        addAutoBackupReloadRow(da);
        settingRow(da,"🗂️",t("Auto Backup Folder (Change Folder)","Auto Backup Folder (Change Folder)"),
            t("File Manager বা Google Drive থেকে একবার Folder বেছে দিন — প্রতিদিন রাত ৯:০০টায় (Asia/Dhaka) অ্যাপ বন্ধ থাকলেও নিজে নিজে Backup হবে। কোনো notification আসবে না। অ্যাপ মুছলেও ফাইল থেকে যাবে।",
              "Pick once from File Manager or Google Drive — backs up daily at 9:00 pm (Asia/Dhaka), even with the app closed. No notification. Survives uninstall."),
            sp().getString("auto_backup_folder","").isEmpty()?t("বসানো হয়নি","Not set")
                :!BackupUtil.hasFolderPermission(this)?t("⚠️ Permission নেই","⚠️ No permission")
                :t("বসানো আছে ✓","Set ✓"),
            this::pickAutoBackupFolder);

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
                +(UpdateChecker.isNewer(this,latest)?t(" • নতুন Update আছে!"," • Update available!")
                        :t(" • আপনি সর্বশেষ version-এ আছেন।"," • You are on the latest version."));
        u.addView(tv(t("বর্তমান Version: ","Current version: ")+UpdateChecker.currentVersion(this),12.5f,true,TEXT));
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
            UpdateChecker.autoUpdateOn(this),()->{
                UpdateChecker.setAutoUpdate(this,!UpdateChecker.autoUpdateOn(this));
                render();
            });
        settingRow(u,"✋",t("এই Version-এই থাকুন","Stay on this version"),
            UpdateChecker.stayOn(this)
                ?t("বর্তমান version-এই থাকবেন, Update-এর খবর দেখাবে না।","Staying on current version; update alerts off.")
                :t("Update এলে কী করবেন, বেছে নিন।","Choose what happens when an update arrives."),
            UpdateChecker.stayOn(this)?"ON":"OFF",this::stayDialog);

        // Privacy / About expandables + rows (like My Strength Builder)
        LinearLayout pa=card(root);
        settingRow(pa,"🔒","Privacy",t("তথ্য থাকে শুধু আপনার ফোনে","Data stays only on your phone"),
            expandPrivacy?"▾":"▸",()->{ expandPrivacy=!expandPrivacy; render(); });
        if(expandPrivacy){
            pa.addView(tv(t("আপনার Steps, History আর Profile শুধু এই ফোনেই থাকে। কোনো server-এ যায় না, account লাগে না, বিজ্ঞাপন বা tracking নেই। Internet শুধু Update চেক, আবহাওয়া আর Map-এর ছবির জন্য — তাও আপনি চালু করলে।",
                    "Your steps, history and profile stay only on this phone. No server, no account, no ads, no tracking. Internet is only for update check, weather and map tiles, when you enable them."),12.5f,false,MUTED));
            gap(pa,6);
        }
        settingRow(pa,"ℹ️","About",t("অ্যাপটা কী কাজে লাগে","What this app is for"),
            expandAbout?"▾":"▸",()->{ expandAbout=!expandAbout; render(); });
        if(expandAbout){
            pa.addView(tv(t("My Step Counter Version "+UpdateChecker.currentVersion(this)+" — প্রতিদিনের Steps, Distance, Calories, Goal, Streak আর Records হিসাব করে, সম্পূর্ণ offline।",
                    "My Step Counter Version "+UpdateChecker.currentVersion(this)+" — daily steps, distance, calories, goal, streak and records, fully offline."),12.5f,false,MUTED));
            gap(pa,6);
        }
        settingRow(pa,"🌟",t("সব Feature", "All Features"),
            t("এই অ্যাপে কী কী আছে, সহজ ভাষায়","Everything this app can do, in simple words"),
            "",()->go("features"));
        settingRow(pa,"📄",t("Privacy Policy (পুরোটা পড়ুন)","Privacy Policy (read in full)"),"","",()->go("privacy"));
        settingRow(pa,"👨‍💻","Developer Info",t("কার তৈরি এই অ্যাপ","Who built this app"),"",()->go("developer"));
        settingRow(pa,"✉️",t("যোগাযোগ / Bug Report","Contact / Bug Report"),
            t("সমস্যা পেলে Email করে জানান","Email us if you find a problem"),
            "",this::contactBugReport);
    }
    void stayDialog(){
        boolean stay=UpdateChecker.stayOn(this);
        new AlertDialog.Builder(this,dialogStyle()).setTitle("Stay")
            .setMessage(t("বর্তমান version-এই থাকতে চাইলে Update-এর খবর আর দেখাবে না। পরে যেকোনো সময় \"Check For Updates\" চেপে নিজে চেক করতে পারবেন।",
                    "Staying on the current version turns off update alerts. You can still check manually any time."))
            .setPositiveButton(stay?t("Update-এর খবর চালু করুন","Turn update alerts on")
                    :t("বর্তমান version-এই থাকুন","Stay on current version"),
                (d,w)->{ UpdateChecker.setStay(this,!stay); render(); })
            .setNegativeButton(t("বাতিল","Cancel"),null).show();
    }
    void doUpdateCheck(){
        Toast.makeText(this,t("Update চেক করা হচ্ছে…","Checking for updates…"),Toast.LENGTH_SHORT).show();
        UpdateChecker.checkManual(this,(ok,newer,tag,url,err,message)->handler.post(()->{
            render();
            if(newer&&!UpdateChecker.stayOn(this)){
                // Manual check found one — or the check was blocked
                // (rate limit/offline) but a pending version is already
                // known: either way show the sheet, message in toast.
                Toast.makeText(this,message,Toast.LENGTH_LONG).show();
                if(!updateSheetShowing) showUpdateSheet(tag);
            }else{
                // Always a result message — including Stay ON.
                infoDialog("App Update",message);
            }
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
    String pendingFolderKind="file";
    /** Two folder choices: phone File Manager or Google Drive. Both go
     *  through the system folder picker (SAF) and the grant is taken
     *  persistable, so permission is asked only this once. */
    void pickAutoBackupFolder(){
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("Backup Folder কোথায় রাখবেন?","Where should backups go?"))
            .setMessage(t("একবার বেছে দিন। এরপর প্রতিদিন রাত ৯:০০টায় ওই Folder-এ নিজে নিজে Backup হবে, আর জিজ্ঞেস করবে না।",
                "Pick once. Backups then go to that folder daily at 9:00 pm, without asking again."))
            .setPositiveButton(t("📁 File Manager","📁 File Manager"),
                (d,w)->launchFolderPicker("file"))
            .setNegativeButton(t("☁️ Google Drive","☁️ Google Drive"),
                (d,w)->launchFolderPicker("drive"))
            .setNeutralButton(t("বাতিল","Cancel"),null)
            .show();
    }
    static boolean isDriveUri(Uri uri){
        if(uri==null) return false;
        String a=uri.getAuthority();
        return "com.google.android.apps.docs.storage".equals(a)
            ||"com.google.android.apps.docs.storage.legacy".equals(a);
    }
    boolean driveProviderAvailable(){
        try{
            return getPackageManager().resolveContentProvider(
                    "com.google.android.apps.docs.storage",0)!=null
                ||getPackageManager().resolveContentProvider(
                    "com.google.android.apps.docs.storage.legacy",0)!=null;
        }catch(Exception e){ return false; }
    }
    /** A folder of this kind the user already granted once, so the
     *  picker can open straight inside it (for Drive this is the only
     *  reliable way to land in Drive: its document IDs are opaque
     *  per-account values and its roots cannot be queried by apps,
     *  so no fabricated "root" URI is ever sent — that silently fell
     *  back to the phone's File Manager). */
    Uri rememberedFolderUri(String kind){
        String saved=sp().getString("auto_backup_"+kind+"_folder","");
        try{
            for(android.content.UriPermission perm
                    :getContentResolver().getPersistedUriPermissions()){
                if(!perm.isWritePermission()) continue;
                Uri u=perm.getUri();
                if(u.toString().equals(saved)
                        &&isDriveUri(u)==kind.equals("drive")) return u;
            }
            for(android.content.UriPermission perm
                    :getContentResolver().getPersistedUriPermissions()){
                if(!perm.isWritePermission()) continue;
                Uri u=perm.getUri();
                if(isDriveUri(u)==kind.equals("drive")) return u;
            }
        }catch(Exception ignored){}
        return null;
    }
    void launchFolderPicker(String kind){
        pendingFolderKind=kind;
        if(kind.equals("drive")&&!driveProviderAvailable()){
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("☁️ Google Drive পাওয়া যায়নি","☁️ Google Drive not found"))
                .setMessage(t("এই ফোনে Google Drive অ্যাপ পাওয়া যাচ্ছে না, তাই Drive Folder বাছা যাবে না। Google Drive অ্যাপ বসিয়ে নিজের অ্যাকাউন্টে ঢুকে আবার চেষ্টা করুন — অথবা এখন File Manager-এ Backup রাখুন।",
                    "The Google Drive app was not found on this phone, so a Drive folder cannot be picked. Install Google Drive, sign in, and try again — or keep backups in File Manager for now."))
                .setPositiveButton(t("📁 File Manager","📁 File Manager"),
                    (d,w)->launchFolderPicker("file"))
                .setNegativeButton(t("বাতিল","Cancel"),null)
                .show();
            return;
        }
        Uri remembered=rememberedFolderUri(kind);
        if(kind.equals("drive")&&remembered==null){
            // First Drive pick: Android gives apps no way to force the
            // system picker open inside Drive, so say exactly where to
            // tap instead of silently landing in the File Manager.
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("☁️ Google Drive Folder বাছুন","☁️ Pick a Google Drive folder"))
                .setMessage(t("এরপর ফোনের Folder বাছার পর্দা খুলবে। সেখানে উপরের বাঁদিকের ☰ মেনু চাপুন, তারপর \"Google Drive\" চাপুন। Drive-এর ভেতরে পছন্দের Folder-এ ঢুকে \"Use this folder\" / \"এই Folder ব্যবহার করুন\" চাপুন, তারপর Allow দিন।\n\nএকবার Drive Folder বেছে দিলে পরেরবার এই বাটন সরাসরি ওই Drive Folder-এই খুলবে।",
                    "The phone's folder picker opens next. Tap the ☰ menu at the top left, then tap \"Google Drive\". Go into the folder you want inside Drive, tap \"Use this folder\", then Allow.\n\nOnce a Drive folder is picked, this button opens straight in that Drive folder next time."))
                .setPositiveButton(t("☁️ Drive Folder বাছুন","☁️ Pick Drive folder"),
                    (d,w)->openFolderPicker("drive",null))
                .setNegativeButton(t("বাতিল","Cancel"),null)
                .show();
            return;
        }
        openFolderPicker(kind,remembered);
    }
    void openFolderPicker(String kind,Uri remembered){
        pendingFolderKind=kind;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                |Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                |Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try{
            if(remembered!=null)
                i.putExtra("android.provider.extra.INITIAL_URI",remembered);
            else if(kind.equals("file")){
                i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
                i.putExtra("android.provider.extra.INITIAL_URI",
                    android.provider.DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents","primary:Download"));
            }
            // Drive with nothing remembered: no INITIAL_URI at all.
            // A guessed Drive document ID is ignored by the picker and
            // it falls back to the last (local) place — the old bug.
        }catch(Exception ignored){}
        try{ startActivityForResult(i,46); }
        catch(Exception e){ Toast.makeText(this,t("Folder বেছে নেওয়া যাচ্ছে না।","Cannot pick folder."),Toast.LENGTH_SHORT).show(); }
    }
    /** Save a picked folder. The kind is taken from where the folder
     *  really is, never from which button was tapped. */
    void acceptAutoBackupFolder(Uri uri){
        String actualKind=isDriveUri(uri)?"drive":"file";
        try{
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                    |Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        }catch(Exception ignored){}
        sp().edit().putString("auto_backup_folder",uri.toString())
                .putString("auto_backup_folder_kind",actualKind)
                .putString("auto_backup_"+actualKind+"_folder",uri.toString())
                .apply();
        BackupUtil.clearAutoBackupFailure(this);
        new Thread(()->{
            boolean ok=BackupUtil.writeAutoBackup(this);
            BackupUtil.schedule(this);
            handler.post(()->{
                Toast.makeText(this,ok?t("✅ Auto Backup Folder বসানো হয়েছে, প্রথম Backup রাখা হয়েছে।",
                        "✅ Auto Backup folder set, first backup written.")
                        :t("Folder বসানো হয়েছে, কিন্তু প্রথম Backup লেখা যায়নি। Folder-এর অনুমতি দেখুন।",
                          "Folder set, but the first backup could not be written. Check folder permission."),
                        Toast.LENGTH_LONG).show();
                render();
            });
        }).start();
    }
    /** Restore the newest auto-backup from the chosen folder (Yes/No
     *  confirmation in confirmRestore). Falls back to picking a file. */
    void restoreFromAutoFolder(){
        Toast.makeText(this,t("সর্বশেষ Backup খোঁজা হচ্ছে…","Looking for the latest backup…"),Toast.LENGTH_SHORT).show();
        new Thread(()->{
            Uri uri=BackupUtil.latestAutoBackupUri(this);
            String text=null;
            if(uri!=null){
                try(InputStream is=getContentResolver().openInputStream(uri);
                    BufferedReader br=new BufferedReader(new InputStreamReader(is,"UTF-8"))){
                    StringBuilder sb=new StringBuilder(); String line;
                    while((line=br.readLine())!=null) sb.append(line);
                    text=sb.toString();
                }catch(Exception ignored){}
            }
            final String ft=text;
            handler.post(()->{
                if(ft==null||BackupUtil.validateBackupJson(ft)!=null){
                    new AlertDialog.Builder(this,dialogStyle())
                        .setTitle(t("Restore","Restore"))
                        .setMessage(t("Folder-এ ঠিকঠাক Backup পাওয়া যায়নি। নিজে Backup ফাইল বেছে দেবেন?",
                            "No valid backup found in the folder. Pick a backup file yourself?"))
                        .setPositiveButton(t("হ্যাঁ, ফাইল বেছে নিন","Yes, pick a file"),(d,w)->importBackup())
                        .setNegativeButton(t("না","No"),null).show();
                }else{
                    try{ confirmRestore(new JSONObject(ft)); }
                    catch(Exception e){ Toast.makeText(this,t("Backup ফিরিয়ে আনা যায়নি।","Restore failed."),Toast.LENGTH_LONG).show(); }
                }
            });
        }).start();
    }
    void checkAutoBackup(){
        BackupUtil.schedule(this);
        if(BackupUtil.isAutoBackupDue(this)){
            new Thread(()->{
                BackupUtil.writeAutoBackup(this);
                BackupUtil.schedule(this);
            }).start();
        }
    }
    void checkBackupReminder(){
        // Auto backup is silent by design: no notification, ever.
        // Status (last backup / failure / permission warning) is shown
        // in Profile and Settings -> Data instead.
    }
    void confirmRestore(JSONObject root){
        String error=BackupUtil.validateBackup(root);
        if(error!=null){
            infoDialog(t("Backup ফিরিয়ে আনা যাবে না","Cannot restore this backup"),
                t("এই ফাইলটি My Step Counter-এর ঠিকঠাক Backup নয়, তাই কিছুই বদলানো হয়নি। কারণ: ",
                    "This file is not a valid My Step Counter backup, so nothing was changed. Reason: ")
                +error);
            return;
        }
        BackupUtil.Summary sum=BackupUtil.summarize(root);
        String msg=t("Backup-এর তারিখ: ","Backup date: ")
            +(sum.createdAt>0?new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH)
                    .format(new Date(sum.createdAt)):t("জানা নেই","unknown"))
            +"\n"+t("দিনের হিসাব: ","Days: ")+bnNum(String.valueOf(sum.days))
            +"\n"+t("মোট Steps: ","Total steps: ")+fmtInt(sum.totalSteps)
            +"\n"+t("Run/Walk: ","Runs/walks: ")+bnNum(String.valueOf(sum.sessions))
            +"\n"+t("ওজনের হিসাব: ","Weight entries: ")+bnNum(String.valueOf(sum.weights))
            +"\n"+t("Badge: ","Badges: ")+bnNum(String.valueOf(sum.badges))
            +(sum.water>0?"\n"+t("পানির হিসাব: ","Water entries: ")+bnNum(String.valueOf(sum.water)):"")
            +(sum.sleep>0?"\n"+t("ঘুমের হিসাব: ","Sleep entries: ")+bnNum(String.valueOf(sum.sleep)):"")
            +(sum.food>0?"\n"+t("খাবারের হিসাব: ","Food entries: ")+bnNum(String.valueOf(sum.food)):"")
            +(sum.includesGpsRoutes||sum.includesLocation
                ?"\n\n"+t("⚠️ এই Backup-এ GPS Route/অবস্থানের তথ্য আছে। ফিরিয়ে আনলে সেগুলোও এই ফোনে আসবে।",
                    "⚠️ This backup contains GPS routes/location data. Restoring brings them onto this phone too.")
                :"")
            +"\n\n"+t("ফিরিয়ে আনলে Backup-এর তথ্য যোগ হবে; একই দিনে বেশি Steps-টাই থাকবে। অন্য ফোনের Backup হলেও ভুল Step যোগ হবে না।",
                    "Restoring merges data; for the same day the higher step count is kept. A backup from another phone adds no fake steps.");
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("Backup ফিরিয়ে আনবেন?","Restore this backup?"))
            .setMessage(msg)
            .setPositiveButton(t("হ্যাঁ, ফিরিয়ে আনুন","Yes, restore"),(d,w)->applyRestore(root))
            .setNegativeButton(t("না","No"),null)
            .show();
    }
    void applyRestore(JSONObject root){
        if(BackupUtil.validateBackup(root)!=null){
            Toast.makeText(this,t("এই Backup ফিরিয়ে আনা যাবে না।","This backup cannot be restored."),
                    Toast.LENGTH_LONG).show();
            return;
        }
        try{
            int count=0;
            JSONArray days=root.optJSONArray("days");
            if(days!=null){
                for(int i=0;i<days.length();i++){
                    JSONObject o=days.optJSONObject(i);
                    if(o==null||o.optString("date","").isEmpty()) continue;
                    Db.Day incoming=new Db.Day(o.optString("date"),o.optInt("steps"),
                            o.optInt("walk"),o.optInt("run"),o.optInt("active"));
                    incoming.activeSec=o.optDouble("active_sec",0);
                    incoming.goal=o.optInt("goal",0);
                    incoming.goalMet=o.optBoolean("goal_met",false);
                    Db.Day existing=Db.get(this).day(incoming.date);
                    if(existing.steps>incoming.steps) continue;
                    int[] hours=null;
                    JSONArray ha=o.optJSONArray("hours");
                    if(ha!=null){
                        hours=new int[24];
                        for(int h=0;h<Math.min(24,ha.length());h++) hours[h]=ha.optInt(h);
                    }
                    if(Db.get(this).putDay(incoming,hours)) count++;
                }
            }
            JSONArray sessions=root.optJSONArray("sessions");
            int sessionCount=0;
            if(sessions!=null){
                for(int i=0;i<sessions.length();i++){
                    JSONObject o=sessions.optJSONObject(i);
                    if(o==null) continue;
                    long ts=o.optLong("ts");
                    // Dedupe via the storage guard: existing (kind,ts) returns
                    // its id without inserting; count only real inserts.
                    boolean existed=Db.get(this).hasSessionAt(ts);
                    long id=Db.get(this).addSession(o.optString("kind","run"),ts,
                            o.optInt("duration"),o.optInt("steps"),o.optDouble("distance_m"));
                    if(id<=0) continue;
                    if(!existed){
                        sessionCount++;
                        Db.get(this).updateSession(id,o.optString("notes",null),o.optInt("effort"),
                                o.optString("photo_uri",null),o.optString("route",null),
                                o.optDouble("gps_m"));
                    }
                }
            }
            JSONArray weights=root.optJSONArray("weights");
            if(weights!=null){
                java.util.List<double[]> entries=new ArrayList<>();
                for(int i=0;i<weights.length();i++){
                    JSONObject o=weights.optJSONObject(i);
                    if(o!=null) entries.add(new double[]{o.optLong("ts"),o.optDouble("kg")});
                }
                Db.get(this).restoreWeightLog(entries);
                refreshWeightFromLog();
            }
            // Health features merge: water/food dedupe by ts+amount/name,
            // sleep keeps the existing record per date.
            JSONArray waterArr=root.optJSONArray("water");
            if(waterArr!=null){
                java.util.Set<String> have=new java.util.HashSet<>();
                for(Db.WaterEntry w:Db.get(this).waterEntries())
                    have.add(w.ts+"|"+w.ml);
                for(int i=0;i<waterArr.length();i++){
                    JSONObject o=waterArr.optJSONObject(i);
                    if(o==null) continue;
                    String key=o.optLong("ts")+"|"+o.optInt("ml");
                    if(!have.contains(key)){
                        Db.get(this).addWaterAt(o.optLong("ts"),o.optInt("ml"));
                        have.add(key);
                    }
                }
            }
            JSONArray sleepArr=root.optJSONArray("sleep");
            if(sleepArr!=null){
                for(int i=0;i<sleepArr.length();i++){
                    JSONObject o=sleepArr.optJSONObject(i);
                    if(o==null) continue;
                    String date=o.optString("date","");
                    if(date.isEmpty()||Db.get(this).sleepOn(date)!=null) continue;
                    Db.get(this).saveSleep(date,o.optLong("bed_ts"),o.optLong("wake_ts"));
                }
            }
            JSONArray foodArr=root.optJSONArray("food");
            if(foodArr!=null){
                java.util.Set<String> have=new java.util.HashSet<>();
                for(Db.FoodEntry f:Db.get(this).foodEntries())
                    have.add(f.ts+"|"+f.nameBn+"|"+f.nameEn+"|"+f.qty);
                for(int i=0;i<foodArr.length();i++){
                    JSONObject o=foodArr.optJSONObject(i);
                    if(o==null) continue;
                    String key=o.optLong("ts")+"|"+o.optString("name_bn","")
                        +"|"+o.optString("name_en","")+"|"+o.optDouble("qty",1);
                    if(!have.contains(key)){
                        Db.get(this).addFoodAt(o.optLong("ts"),
                            o.optString("name_bn",""),o.optString("name_en",""),
                            o.optString("serving",""),o.optDouble("qty",1),
                            o.optDouble("kcal_per",0));
                        have.add(key);
                    }
                }
            }
            JSONArray customArr=root.optJSONArray("custom_foods");
            if(customArr!=null){
                java.util.Set<String> have=new java.util.HashSet<>();
                for(Db.CustomFood cf:Db.get(this).customFoods()) have.add(cf.name);
                for(int i=0;i<customArr.length();i++){
                    JSONObject o=customArr.optJSONObject(i);
                    if(o==null) continue;
                    String name=o.optString("name","");
                    if(!name.isEmpty()&&!have.contains(name)){
                        Db.get(this).addCustomFood(name,
                            o.optString("serving",""),o.optDouble("kcal",0));
                        have.add(name);
                    }
                }
            }
            BackupUtil.applySettings(this,root);
            BackupUtil.applyBadges(this,root);
            JSONObject profile=root.optJSONObject("profile");
            if(profile!=null){
                SharedPreferences.Editor ed=sp().edit();
                if(profile.has("name")&&!profile.optString("name","").trim().isEmpty())
                    ed.putString("name",profile.optString("name",""));
                int rAge=profile.optInt("age",0);
                if(rAge>=6&&rAge<=119) ed.putInt("age",rAge);
                String rSex=profile.optString("sex","");
                if(rSex.equals("male")||rSex.equals("female")) ed.putString("sex",rSex);
                if(profile.has("height_set")){
                    ed.putBoolean("height_set",profile.optBoolean("height_set"));
                    if(profile.optBoolean("height_set"))
                        ed.putFloat("height",(float)profile.optDouble("height"));
                }
                if(profile.has("height_unit"))
                    ed.putString("height_unit",profile.optString("height_unit","ft"));
                if(profile.has("weight_set")){
                    ed.putBoolean("weight_set",profile.optBoolean("weight_set"));
                    if(profile.optBoolean("weight_set"))
                        ed.putFloat("weight",(float)profile.optDouble("weight"));
                }
                ed.apply();
                if(profile.optBoolean("goal_set",profile.optInt("goal",0)>0)
                        &&profile.optInt("goal",0)>0)
                    Prefs.setGoal(this,profile.optInt("goal"));
            }
            // Cross-phone restore: re-baseline the hardware counter so the
            // other phone's raw count never becomes fake steps here.
            sp().edit().putBoolean("baseline_pending",true)
                    .remove("last_raw").remove("last_seen_wall")
                    .remove("last_seen_elapsed").apply();
            Prefs.clearCadence(this);
            // Refresh every scheduler with restored settings.
            try{ Reminders.scheduleAll(this); }catch(Exception ignored){}
            try{ UpdateChecker.scheduleBackground(this); }catch(Exception ignored){}
            try{ BackupUtil.schedule(this); }catch(Exception ignored){}
            Db.get(this).refreshEarnedBadges(Prefs.goal(this));
            checkBadges();
            StepWidget.updateAllNow(this);
            StepService.refreshNotification(this);
            Toast.makeText(this,t("✅ ফিরিয়ে আনা হয়েছে: ","✅ Restored: ")
                    +bnNum(String.valueOf(count))+t(" দিন, "," days, ")
                    +bnNum(String.valueOf(sessionCount))+" Run/Walk",
                    Toast.LENGTH_LONG).show();
            render();
        }catch(Exception e){
            Toast.makeText(this,t("Backup ফিরিয়ে আনা যায়নি।","Restore failed."),Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null||data.getData()==null){
            // Cancelled picker must not misroute the NEXT photo/session.
            if(req==47) editPhotoPicking=false;
            if(req==45) pendingPhotoSessionId=0;
            return;
        }
        Uri uri=data.getData();
        if(req==REQ_EXPORT){
            String json=BackupUtil.backupJson(this);
            if(json==null){
                Toast.makeText(this,t("Backup তৈরি করা যায়নি — কিছুই সেভ হয়নি।",
                        "Backup could not be created — nothing was saved."),Toast.LENGTH_LONG).show();
                return;
            }
            try(OutputStream os=getContentResolver().openOutputStream(uri,"wt")){
                if(os==null) throw new Exception("no stream");
                os.write(json.getBytes("UTF-8"));
                sp().edit().putLong("last_backup_at",System.currentTimeMillis()).apply();
                Toast.makeText(this,t("✅ Backup সেভ হয়েছে।","✅ Backup saved."),Toast.LENGTH_SHORT).show();
            }catch(Exception e){
                Toast.makeText(this,t("Backup সেভ হয়নি।","Backup failed."),Toast.LENGTH_SHORT).show();
            }
        }else if(req==REQ_IMPORT){
            try(InputStream is=getContentResolver().openInputStream(uri);
                BufferedReader br=new BufferedReader(new InputStreamReader(is,"UTF-8"))){
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
                String error=BackupUtil.validateBackupJson(sb.toString());
                if(error!=null){
                    infoDialog(t("Backup ফিরিয়ে আনা যাবে না","Cannot restore this backup"),
                        t("এই ফাইলটি My Step Counter-এর ঠিকঠাক Backup নয়, তাই কিছুই বদলানো হয়নি। কারণ: ",
                            "This file is not a valid My Step Counter backup, so nothing was changed. Reason: ")
                        +error);
                }else confirmRestore(new JSONObject(sb.toString()));
            }catch(Exception e){
                Toast.makeText(this,t("এই ফাইল থেকে Backup আনা যায়নি।","Could not import this file."),Toast.LENGTH_LONG).show();
            }
        }else if(req==44){
            try(OutputStream os=getContentResolver().openOutputStream(uri,"wt")){
                os.write(buildRunsExport(pendingExportGpx).getBytes("UTF-8"));
                Toast.makeText(this,t("✅ Export সেভ হয়েছে।","✅ Export saved."),Toast.LENGTH_SHORT).show();
            }catch(Exception e){
                Toast.makeText(this,t("Export সেভ হয়নি।","Export failed."),Toast.LENGTH_SHORT).show();
            }
        }else if(req==45){
            long sessionId=pendingPhotoSessionId;
            pendingPhotoSessionId=0;
            String copied=null;
            try{
                copied=copyPickedPhoto(uri,"session");
                Db.Session old=Db.get(this).sessionById(sessionId);
                String oldPhoto=old==null?null:old.photoUri;
                if(!Db.get(this).updateSession(sessionId,null,0,copied,null,0))
                    throw new Exception("session not found");
                if(oldPhoto!=null&&!oldPhoto.equals(copied))
                    deleteAppPhotoCopy(oldPhoto);
                Toast.makeText(this,t("✅ ছবি যোগ হয়েছে।","✅ Photo attached."),Toast.LENGTH_SHORT).show();
            }catch(Exception e){
                deleteAppPhotoCopy(copied);
                Toast.makeText(this,t("ছবিটা যোগ করা যায়নি। আবার চেষ্টা করুন।",
                        "That photo could not be attached. Please try again."),
                        Toast.LENGTH_LONG).show();
            }
            render();
        }else if(req==47){
            String copied=null;
            try{
                copied=copyPickedPhoto(uri,"profile");
                if(editPhotoPicking){
                    editPhotoPicking=false;
                    // Re-picking replaces the unsaved draft copy.
                    if(editPhotoUri!=null&&!editPhotoUri.equals(copied))
                        deleteAppPhotoCopy(editPhotoUri);
                    editPhotoUri=copied;
                }else{
                    String oldPhoto=sp().getString("user_photo_uri","");
                    sp().edit().putString("user_photo_uri",copied).apply();
                    if(!oldPhoto.equals(copied)) deleteAppPhotoCopy(oldPhoto);
                    Toast.makeText(this,t("✅ Profile ছবি বসানো হয়েছে।","✅ Profile photo set."),Toast.LENGTH_SHORT).show();
                }
            }catch(Exception e){
                editPhotoPicking=false;
                deleteAppPhotoCopy(copied);
                Toast.makeText(this,t("ছবিটা বসানো যায়নি। আবার চেষ্টা করুন।",
                        "That photo could not be set. Please try again."),
                        Toast.LENGTH_LONG).show();
            }
            render();
        }else if(req==48){
            sendBugEmail(uri);
        }else if(req==46){
            if(pendingFolderKind.equals("drive")&&!isDriveUri(uri)){
                // Drive was asked for but a phone folder came back:
                // never silently save it labelled as Drive.
                new AlertDialog.Builder(this,dialogStyle())
                    .setTitle(t("⚠️ এটা Google Drive নয়","⚠️ This is not Google Drive"))
                    .setMessage(t("আপনি ফোনের File Manager-এর Folder বেছেছেন, Google Drive-এর নয়। এখানে রাখলে Backup ফোনেই থাকবে, Drive-এ যাবে না।\n\nDrive-এ রাখতে আবার বাছুন — Folder বাছার পর্দায় উপরের বাঁদিকের ☰ মেনু থেকে \"Google Drive\" চাপুন।",
                        "You picked a folder in the phone's File Manager, not in Google Drive. Backups kept here stay on the phone and never reach Drive.\n\nTo keep them in Drive, pick again — in the folder picker tap \"Google Drive\" from the ☰ menu at the top left."))
                    .setPositiveButton(t("☁️ আবার Drive বাছুন","☁️ Pick Drive again"),
                        (d,w)->launchFolderPicker("drive"))
                    .setNegativeButton(t("📁 এটাই File Manager হিসেবে রাখুন","📁 Keep as File Manager"),
                        (d,w)->acceptAutoBackupFolder(uri))
                    .setNeutralButton(t("বাতিল","Cancel"),null)
                    .show();
            }else{
                acceptAutoBackupFolder(uri);
            }
        }
    }

    // ---------- MENU DRAWER ----------
    View drawerPanel(){
        int width=(int)(getResources().getDisplayMetrics().widthPixels*0.80f);
        LinearLayout outer=col();
        FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(width,-1,Gravity.START);
        outer.setLayoutParams(fp);
        outer.setBackgroundColor(BG);

        // pinned drawer header (compact: user found menu text/icons too big)
        LinearLayout header=col();
        pad(header,12,12,12,8);
        LinearLayout head=row();
        head.addView(iconBtn("←",0,this::hideDrawer));
        gapH(head,8);
        LinearLayout titles=col();
        titles.addView(tv(t("সব মেনু","All Menu"),18,true,TEXT));
        titles.addView(tv(t("যেখানে যেতে চান বেছে নিন","Pick where you want to go"),11,false,MUTED));
        titles.addView(tv("👣 "+fmtInt(Db.get(this).day(Db.today()).steps)+" Steps • 🔥 "
                +Db.get(this).streak(Prefs.goal(this))+t(" দিনের Streak","-day Streak"),11,true,ACCENT2));
        head.addView(titles,new LinearLayout.LayoutParams(0,-2,1f));
        View drawerAvatar=avatarView(42);
        drawerAvatar.setOnClickListener(v->{ drawerOpen=false; go("profile"); });
        head.addView(drawerAvatar);
        header.addView(head);
        gap(header,10);
        LinearLayout searchRow=row();
        EditText et=new EditText(this);
        et.setHint(t("খুঁজুন… যেমন Backup","Search… e.g. Backup"));
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(13.5f));
        et.setBackground(roundBg(CARD,BORDER,999));
        et.setMinimumHeight(dp(48));
        pad(et,12,7,12,7);
        et.setSingleLine(true);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        et.setOnEditorActionListener((v,actionId,ev)->{
            if(actionId==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){
                searchQuery=et.getText().toString().trim();
                saveRecentSearch(searchQuery); drawerOpen=false; go("search"); return true;
            }
            return false;
        });
        searchRow.addView(et,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(searchRow,6);
        Button goBtn=btn("🔍",true);
        goBtn.setTextSize(ts(14));
        goBtn.setMinimumHeight(dp(48));
        goBtn.setMinimumWidth(dp(52));
        pad(goBtn,10,7,10,7);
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
        pad(panel,12,10,12,14);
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
            {"❤️",t("স্বাস্থ্য (BMI ও BMR)","Health (BMI & BMR)"),t("BMI চার্ট, BMR ও ক্যালোরি","BMI chart, BMR & calories"),"profile","#EF4444"},
            {"💧",t("পানির হিসাব","Water"),t("প্রতিদিন কত পানি খেলেন","Daily water intake"),"water","#0284C7"},
            {"😴",t("ঘুমের হিসাব","Sleep"),t("ঘুম ও ওঠার সময়","Bedtime & wake time"),"sleep","#6366F1"},
            {"🍽️",t("খাবারের ক্যালোরি","Food Calories"),t("বাংলাদেশি খাবারের হিসাব","Bangladeshi food log"),"food","#EA580C"},
            {"🍽️",t("খাবারের তালিকা","Food List"),t("সব খাবার ও Scientific নাম","All foods & scientific names"),"foodlist","#16A34A"},
            {"🔐","Permissions",t("কী কী অনুমতি চালু আছে","Which permissions are on"),"permissions","#EC4899"},
            {"❓","Help",t("প্রশ্নের উত্তর এখানে","Answers to common questions"),"help","#06B6D4"},
            {"⚙️","Settings",t("ভাষা, থিম, Design","Language, theme, design"),"settings","#64748B"},
        };
        for(String[] it:items){
            LinearLayout line=row();
            LinearLayout.LayoutParams lp2=lpW(); lp2.bottomMargin=dp(6);
            line.setLayoutParams(lp2);
            line.setBackground(roundBg(CARD,BORDER,14));
            line.setMinimumHeight(dp(52));
            pad(line,10,7,10,7);
            // Smaller circle, but glyph fills more of it so the icon
            // stays crisp and recognisable; saturated fill + light ring
            // keeps contrast in Dark/Mid/Light/System themes.
            TextView ic=tv(it[0],19,false,TEXT);
            ic.setGravity(Gravity.CENTER);
            ic.setIncludeFontPadding(false);
            ic.setLineSpacing(0,1f);
            ic.setLayoutParams(lp(dp(38),dp(38)));
            ic.setBackground(roundBg(Color.parseColor(it[4]),
                    Color.argb(90,255,255,255),999));
            line.addView(ic);
            gapH(line,10);
            LinearLayout mid=col();
            TextView rowTitle=tv(it[1],14.5f,true,TEXT);
            rowTitle.setLineSpacing(0,1.05f);
            mid.addView(rowTitle);
            TextView rowSub=tv(it[2],11.5f,false,MUTED);
            rowSub.setLineSpacing(0,1.05f);
            mid.addView(rowSub);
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
        gap(panel,6);
        TextView foot=tv("My Step Counter v"+UpdateChecker.currentVersion(this)+" • "+t("হাঁটো প্রতিদিন, সুস্থ থাকো","Walk daily, stay healthy"),10.5f,false,MUTED);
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
            if(d.metGoal(goal)) goalDays++;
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
        if(Reminders.needsPermissionPrompt(this)){
            LinearLayout warn=card(root);
            warn.addView(tv("⚠️ "+Reminders.deliveryWarning(this),13,true,TEXT));
            gap(warn,8);
            Button wb=btn(t("🔔 Notification চালু করুন","🔔 Enable notifications"),true);
            wb.setOnClickListener(v->enableNotifications());
            warn.addView(wb,lpW());
        }
        boolean walkOn=sp().getBoolean("rem_walk_on",false);
        int wh=sp().getInt("rem_walk_h",7), wm=sp().getInt("rem_walk_m",0);
        toggleRow(c,"👣",t("হাঁটার Reminder","Walk Reminder"),
            t("প্রতিদিন নির্দিষ্ট সময়ে হাঁটতে মনে করিয়ে দেবে।","A daily nudge to go for a walk."),
            walkOn,()->{
                sp().edit().putBoolean("rem_walk_on",!walkOn).apply();
                if(!walkOn) enableNotifications();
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
            notifPermOk()
              ?t("Goal বাকি থাকলে সন্ধ্যায় মনে করিয়ে দেবে। পূরণ হয়ে গেলে আসবে না।",
                "An evening nudge if your goal is not met yet. Silent if already done.")
              :t("⚠️ Notification permission বন্ধ — চালু না করলে Reminder আসবে না। চালু করতে এখানে চাপুন।",
                "⚠️ Notification permission is off — reminders will not arrive. Tap to enable."),
            goalOn,()->{
                sp().edit().putBoolean("rem_goal_on",!goalOn).apply();
                if(!goalOn) enableNotifications();
                Reminders.scheduleAll(this); render();
            });
        settingRow(c,"🕐",t("Goal Reminder-এর সময়","Goal reminder time"),"",timeLabel(gh,gm),()->
            pickTime("Goal",gh,gm,(h,m)->{
                sp().edit().putInt("rem_goal_h",h).putInt("rem_goal_m",m)
                        .putBoolean("rem_goal_on",true).apply();
                Reminders.scheduleAll(this); render();
            }));
        boolean runOn=sp().getBoolean("rem_run_on",false);
        int rh=sp().getInt("rem_run_h",6), rm=sp().getInt("rem_run_m",30);
        toggleRow(c,"🏃",t("Run Reminder","Run Reminder"),
            t("প্রতিদিন নির্দিষ্ট সময়ে দৌড়াতে মনে করিয়ে দেবে।","A daily nudge for your run."),
            runOn,()->{
                sp().edit().putBoolean("rem_run_on",!runOn).apply();
                if(!runOn) enableNotifications();
                Reminders.scheduleAll(this); render();
            });
        settingRow(c,"🕐",t("Run-এর সময়","Run time"),"",timeLabel(rh,rm),()->
            pickTime("Run",rh,rm,(h,m)->{
                sp().edit().putInt("rem_run_h",h).putInt("rem_run_m",m)
                        .putBoolean("rem_run_on",true).apply();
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
            t("Step গোনার জন্য জরুরি।","Essential for counting steps."),actOk,this::enableCounting);
        permRow(c,"🔔","Notifications",
            t("Goal, Reminder আর Live Steps-এর জন্য।","For goal, reminders and live steps."),notifOk,this::enableNotifications);
        permRow(c,"🔋",t("Battery Restriction বন্ধ","Battery Restriction Off"),
            t("ফোন যাতে background-এ গোনা বন্ধ না করে।","Stops the phone killing background counting."),battOk,()->{
                try{
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:"+getPackageName())));
                }catch(Exception ignored){}
            });
        boolean locOk=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                ==PackageManager.PERMISSION_GRANTED;
        permRow(c,"📍","Location (GPS)",
            t("শুধু GPS Route আর আবহাওয়ার জন্য, আপনি চালু করলেই। বন্ধ থাকলে লাগে না। Location কোথাও পাঠানো হয় না — শুধু আবহাওয়া/Map-এর ছবি আনার সময় দরকারি অংশটুকু যায়।",
              "Only for GPS route and weather, when you turn them on. Location is never uploaded except the minimum needed for weather/map tiles."),
            locOk,()->explainThenRequest(t("📍 Location চালু করুন","📍 Enable location"),
                t("শুধু GPS Route আর আবহাওয়ার জন্য Location লাগবে। আপনি চালু না করলে ব্যবহার হবে না, তথ্য কোথাও পাঠানো হবে না। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
                  "Location is only for GPS route and weather, when you enable them. Tap Allow on the next screen."),
                new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION},9));
        permRow(c,"🌐","Internet",
            t("শুধু Update চেক, আবহাওয়া আর Map-এর ছবির জন্য। Step গোনা ও তথ্য সম্পূর্ণ offline।",
              "Only for update check, weather and map tiles. Counting and data are fully offline."),true,null);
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
        tIcon.setBackground(roundBg(iconBg(),0,13));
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

    // ---------- CONTACT / BUG REPORT ----------
    static final String CONTACT_EMAIL="whyitworks.science@gmail.com";
    String bugReportSubject(){
        return "My Step Counter — Bug Report (Version "
                +UpdateChecker.currentVersion(this)+")";
    }
    String bugReportBody(){
        String version=UpdateChecker.currentVersion(this);
        return t(
            "আসসালামু আলাইকুম,\n\n"
            +"সমস্যাটা কী:\n"
            +"কোন স্ক্রিনে:\n"
            +"কখন হয়:\n"
            +"(সম্ভব হলে screenshot যোগ করুন — Power + Volume Down একসাথে চেপে screenshot নিন)\n\n"
            +"— — —\n"
            +"App Version: "+version+"\n"
            +"Android Version: "+Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")\n"
            +"Phone Model: "+Build.MANUFACTURER+" "+Build.MODEL+"\n",
            "Hello,\n\n"
            +"What is the problem:\n"
            +"Which screen:\n"
            +"When does it happen:\n"
            +"(Please attach a screenshot if possible — Power + Volume Down together)\n\n"
            +"— — —\n"
            +"App Version: "+version+"\n"
            +"Android Version: "+Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")\n"
            +"Phone Model: "+Build.MANUFACTURER+" "+Build.MODEL+"\n");
    }
    void contactBugReport(){
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("যোগাযোগ / Bug Report","Contact / Bug Report"))
            .setMessage(t("সমস্যাটা লিখে Email করুন: "+CONTACT_EMAIL
                    +"\n\nScreenshot থাকলে বোঝা সহজ হয়: Power + Volume Down একসাথে চেপে screenshot নিন, তারপর নিচের Screenshot বাটনে সেটা বেছে দিন।",
                    "Email the problem to: "+CONTACT_EMAIL
                    +"\n\nA screenshot helps: press Power + Volume Down together, then pick it with the Screenshot button below."))
            .setPositiveButton(t("✉️ Email করুন","✉️ Email"),(d,w)->sendBugEmail(null))
            .setNeutralButton(t("🖼️ Screenshotসহ পাঠান","🖼️ Send with screenshot"),(d,w)->{
                // Gallery/Photos picker, not the file manager.
                launchPhotoPicker(48);
            })
            .setNegativeButton(t("📋 Template Copy করুন","📋 Copy template"),(d,w)->{
                android.content.ClipboardManager cm=(android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "Bug Report",CONTACT_EMAIL+"\n"+bugReportSubject()
                        +"\n\n"+bugReportBody()));
                Toast.makeText(this,t("✅ Template Copy হয়েছে — যেকোনো জায়গায় Paste করে পাঠাতে পারবেন।",
                        "✅ Template copied — paste it anywhere to send."),
                        Toast.LENGTH_LONG).show();
            })
            .show();
    }
    void sendBugEmail(Uri screenshot){
        try{
            Intent mail;
            if(screenshot!=null){
                mail=new Intent(Intent.ACTION_SEND);
                mail.setType("image/*");
                mail.putExtra(Intent.EXTRA_EMAIL,new String[]{CONTACT_EMAIL});
                mail.putExtra(Intent.EXTRA_STREAM,screenshot);
                mail.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }else{
                mail=new Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:"+CONTACT_EMAIL));
            }
            mail.putExtra(Intent.EXTRA_SUBJECT,bugReportSubject());
            mail.putExtra(Intent.EXTRA_TEXT,bugReportBody());
            startActivity(Intent.createChooser(mail,
                    t("Bug Report পাঠান","Send bug report")));
        }catch(Exception e){
            // No email app: template stays copyable.
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("যোগাযোগ / Bug Report","Contact / Bug Report"))
                .setMessage(t("ফোনে কোনো Email অ্যাপ পাওয়া যায়নি। এই ঠিকানায় নিজে পাঠান:\n\n",
                        "No email app was found. Please send to:\n\n")+CONTACT_EMAIL)
                .setPositiveButton(t("📋 Template Copy করুন","📋 Copy template"),(d,w)->{
                    android.content.ClipboardManager cm=(android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(
                            "Bug Report",CONTACT_EMAIL+"\n"+bugReportSubject()
                            +"\n\n"+bugReportBody()));
                    Toast.makeText(this,t("✅ Template Copy হয়েছে।","✅ Template copied."),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(t("বন্ধ করুন","Close"),null)
                .show();
        }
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
             t("সব তথ্য শুধু আপনার ফোনেই থাকে। কোনো account, বিজ্ঞাপন বা tracking নেই। Internet শুধু Update চেক, আবহাওয়া আর Map-এর ছবির জন্য। ফোন বদলানোর আগে Settings থেকে Backup নিয়ে রাখুন।",
               "All data stays only on your phone. No account, ads or tracking. Internet is only for update check, weather and map tiles. Take a Backup before changing phones.")},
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
        LinearLayout contact=card(root);
        settingRow(contact,"✉️",t("যোগাযোগ / Bug Report","Contact / Bug Report"),
            t("সমস্যা পেলে Email করে জানান","Email us if you find a problem"),
            "",this::contactBugReport);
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
    // ---------- RUN ENGINE HELPERS ----------
    android.speech.tts.TextToSpeech tts;
    android.media.ToneGenerator toneGen;
    boolean metronomeOn=false;
    boolean ttsReady=false;
    final java.util.List<String> ttsQueue=new ArrayList<>();
    void speak(String text){
        try{
            if(tts==null){
                tts=new android.speech.tts.TextToSpeech(this,status->{
                    if(status==android.speech.tts.TextToSpeech.SUCCESS&&tts!=null){
                        int r=tts.setLanguage(bn()?new Locale("bn","BD"):Locale.ENGLISH);
                        if(r==android.speech.tts.TextToSpeech.LANG_MISSING_DATA
                                ||r==android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED){
                            tts.setLanguage(Locale.ENGLISH);
                        }
                        ttsReady=true;
                        for(String q:ttsQueue)
                            tts.speak(q,android.speech.tts.TextToSpeech.QUEUE_ADD,null,"run");
                        ttsQueue.clear();
                    }else beep(250);
                });
            }
            if(ttsReady) tts.speak(text,android.speech.tts.TextToSpeech.QUEUE_ADD,null,"run");
            else ttsQueue.add(text);
        }catch(Exception e){ beep(250); }
    }
    void beep(int ms){
        try{
            if(toneGen==null) toneGen=new android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_MUSIC,80);
            toneGen.startTone(android.media.ToneGenerator.TONE_PROP_BEEP,ms);
        }catch(Exception ignored){}
    }
    void vibratePattern(long[] pattern){
        try{
            android.os.Vibrator v=(android.os.Vibrator)getSystemService(VIBRATOR_SERVICE);
            if(v!=null) v.vibrate(android.os.VibrationEffect.createWaveform(pattern,-1));
        }catch(Exception ignored){}
    }
    long sessionElapsedSec(String kind){
        long start=sp().getLong(kind+"_start_ts",0);
        if(start<=0) return 0;
        long pausedMs=sp().getLong(kind+"_paused_ms",0);
        long pauseStart=sp().getLong(kind+"_pause_start",0);
        long now=pauseStart>0?pauseStart:System.currentTimeMillis();
        return Math.max(0,(now-start-pausedMs)/1000);
    }
    boolean sessionPaused(String kind){ return sp().getLong(kind+"_pause_start",0)>0; }
    long cumulativeSteps(){
        long total=0;
        for(Db.Day d:Db.get(this).allDaysDesc()) total+=d.steps;
        return total;
    }
    /** Session steps: cumulative counter (midnight-safe), pause excluded. */
    int sessionSteps(String kind){
        long startCum=sp().getLong(kind+"_start_cum",-1);
        if(startCum<0){ // legacy session started before 1.4
            return Math.max(0,Db.get(this).day(Db.today()).steps
                    -sp().getInt(kind+"_start_steps",0));
        }
        long excluded=sp().getLong(kind+"_paused_steps",0);
        long pauseCum=sp().getLong(kind+"_pause_cum",-1);
        if(pauseCum>=0) excluded+=Math.max(0,cumulativeSteps()-pauseCum);
        return (int)Math.max(0,cumulativeSteps()-startCum-excluded);
    }
    void pauseSession(String kind){ StepService.pauseSession(this,kind); }
    void resumeSession(String kind){ StepService.resumeSession(this,kind); }
    /** side-effect checks each second while a session screen is open */
    void sessionTick(String kind,int sessionSteps,double distM,long elapsedSec){
        if(sessionPaused(kind)) return;
        // splits per km/mile + voice + distance alerts
        double unitM=Prefs.mile(this)?1609.344:1000.0;
        int unitsDone=(int)(distM/unitM);
        int lastUnit=sp().getInt(kind+"_last_unit",0);
        if(unitsDone>lastUnit){
            String splits=sp().getString(kind+"_splits","");
            for(int u=lastUnit+1;u<=unitsDone;u++){
                splits=splits.isEmpty()?String.valueOf(elapsedSec):splits+","+elapsedSec;
            }
            sp().edit().putInt(kind+"_last_unit",unitsDone).putString(kind+"_splits",splits).apply();
            vibratePattern(new long[]{0,200,100,200});
            if(sp().getBoolean("voice_on",false)){
                speak(bn()?(unitsDone+" "+(Prefs.mile(this)?"মাইল":"কিলোমিটার")+" শেষ")
                        :(unitsDone+(Prefs.mile(this)?" mile":" kilometer")+" done"));
            }else beep(250);
        }
        int alertEvery=sp().getInt("dist_alert_m",500);
        if(alertEvery>0){
            int marks=(int)(distM/alertEvery);
            if(marks>sp().getInt(kind+"_last_alert",0)){
                sp().edit().putInt(kind+"_last_alert",marks).apply();
                vibratePattern(new long[]{0,150});
            }
        }
        // target reached
        double targetM=sp().getFloat("target_dist_km",0)*1000.0;
        long targetSec=sp().getInt("target_time_min",0)*60L;
        if(!sp().getBoolean(kind+"_target_done",false)
                &&((targetM>0&&distM>=targetM)||(targetSec>0&&elapsedSec>=targetSec))){
            sp().edit().putBoolean(kind+"_target_done",true).apply();
            vibratePattern(new long[]{0,300,150,300,150,300});
            beep(500);
            if(sp().getBoolean("voice_on",false))
                speak(bn()?"লক্ষ্য পূরণ হয়েছে":"Target reached");
            Toast.makeText(this,t("🎯 লক্ষ্য পূরণ হয়েছে!","🎯 Target reached!"),Toast.LENGTH_LONG).show();
        }
        // hydration reminder
        int hydMin=sp().getInt("hydration_min",0);
        if(hydMin>0&&elapsedSec>0&&elapsedSec%(hydMin*60L)==0
                &&sp().getLong(kind+"_last_hyd",0)!=elapsedSec){
            sp().edit().putLong(kind+"_last_hyd",elapsedSec).apply();
            vibratePattern(new long[]{0,200,100,200});
            Toast.makeText(this,t("💧 পানি পান করুন","💧 Drink some water"),Toast.LENGTH_LONG).show();
            if(sp().getBoolean("voice_on",false)) speak(bn()?"পানি পান করুন":"Drink water");
        }
        // pace alert
        int paceTarget=sp().getInt("pace_target_sec",0);
        if(paceTarget>0&&distM>200&&elapsedSec>60){
            double pace=elapsedSec/(distM/unitM);
            if(pace>paceTarget+20&&System.currentTimeMillis()-sp().getLong(kind+"_pace_alert_at",0)>60000){
                sp().edit().putLong(kind+"_pace_alert_at",System.currentTimeMillis()).apply();
                beep(200);
                Toast.makeText(this,t("🐢 Pace কমে গেছে","🐢 Pace is dropping"),Toast.LENGTH_SHORT).show();
            }
        }
        // speed samples for graph (every ~10s)
        if(elapsedSec>0&&elapsedSec%10==0&&sp().getLong(kind+"_last_sample",0)!=elapsedSec){
            sp().edit().putLong(kind+"_last_sample",elapsedSec).apply();
            float cadence=Prefs.currentCadence(this);
            double kmh=cadence*Prefs.strideM(this)*60/1000.0;
            String samples=sp().getString(kind+"_speed_samples","");
            samples=samples.isEmpty()?String.valueOf(Math.round(kmh*10))
                    :samples+","+Math.round(kmh*10);
            if(samples.length()>4000) samples=samples.substring(samples.length()-4000);
            sp().edit().putString(kind+"_speed_samples",samples).apply();
        }
    }
    String intervalPhase(long elapsedSec){
        int runMin=sp().getInt("interval_run_min",0);
        int walkMin=sp().getInt("interval_walk_min",0);
        int rounds=sp().getInt("interval_rounds",0);
        if(runMin<=0||walkMin<=0||rounds<=0) return null;
        long cycle=(runMin+walkMin)*60L;
        long total=cycle*rounds;
        if(elapsedSec>=total) return t("✅ Interval শেষ","✅ Intervals done");
        long inCycle=elapsedSec%cycle;
        int round=(int)(elapsedSec/cycle)+1;
        if(inCycle<runMin*60L)
            return t("🏃 দৌড় ","🏃 Run ")+round+"/"+rounds+" • "+fmtDuration(runMin*60L-inCycle);
        return t("🚶 হাঁটা ","🚶 Walk ")+round+"/"+rounds+" • "+fmtDuration(cycle-inCycle);
    }
    void startSession(String kind){
        String other=kind.equals("run")?"walk":"run";
        if(sp().getLong(other+"_start_ts",0)>0){
            Toast.makeText(this,t("আগে চলমান "+(other.equals("run")?"Run":"Walk")
                    +" শেষ করুন — একসাথে দুটো চলবে না।",
                    "Finish the current "+other+" first — both cannot run together."),
                    Toast.LENGTH_LONG).show();
            go(other.equals("run")?"running":"walking");
            return;
        }
        if(sp().getLong(kind+"_start_ts",0)>0) return; // double-tap guard
        if(StepService.startSessionAccounting(this,kind))
            StepService.onSessionChanged(this);
        render();
    }
    boolean stoppingSession=false;
    void stopAndSaveSession(String kind){
        if(stoppingSession) return; // double-tap guard
        long start=sp().getLong(kind+"_start_ts",0);
        if(start<=0) return;
        stoppingSession=true;
        try{
            long dur=sessionElapsedSec(kind);
            int steps=sessionSteps(kind);
            double distM=Prefs.distanceM(this,steps);
            long id=Db.get(this).addSession(kind,start,(int)dur,steps,distM);
            if(id<=0){
                // 0-second / rejected: honestly not saved, no shoe mileage,
                // no effort dialog.
                clearSession(kind);
                StepService.onSessionChanged(this);
                Toast.makeText(this,t("খুব ছোট ছিল বলে সেভ হয়নি।","Too short — not saved."),
                        Toast.LENGTH_LONG).show();
                render();
                return;
            }
            String route=sp().getString("session_route","");
            double gpsM=sp().getFloat("session_gps_m",0);
            if(!route.isEmpty()||gpsM>0) Db.get(this).updateSession(id,null,0,null,route,gpsM);
            float shoeKm=sp().getFloat("shoe_km",0);
            sp().edit().putFloat("shoe_km",shoeKm+(float)(distM/1000.0)).apply();
            clearSession(kind);
            StepService.onSessionChanged(this);
            final long sessionId=id;
            String[] efforts={"1 😌","2","3","4","5 🙂","6","7","8 😤","9","10 🥵"};
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("✅ সেভ হয়েছে! কতটা কষ্ট হলো? (Effort)","✅ Saved! How hard was it? (Effort)"))
                .setMessage(fmtDuration(dur)+" • "+Prefs.formatDistanceM(this,distM)
                        +" • Pace "+fmtPace(distM,dur))
                .setItems(efforts,(d,w)->{
                    Db.get(this).updateSession(sessionId,null,w+1,null,null,0);
                    render();
                })
                .setNegativeButton(t("পরে","Later"),(d,w)->render())
                .show();
            render();
        }finally{ stoppingSession=false; }
    }
    void clearSession(String kind){
        sp().edit().remove(kind+"_start_ts").remove(kind+"_start_steps")
                .remove(kind+"_start_cum").remove(kind+"_paused_steps")
                .remove(kind+"_pause_cum")
                .remove(kind+"_paused_ms").remove(kind+"_pause_start")
                .remove(kind+"_splits").remove(kind+"_speed_samples").apply();
    }

    // ---------- WEATHER CARD ----------
    void addWeatherCard(LinearLayout root){
        // Refresh only when the weather feature is shown and enabled.
        float wlat=sp().getFloat("wx_lat",0), wlon=sp().getFloat("wx_lon",0);
        if(Weather.isEnabled(this)&&(wlat!=0||wlon!=0))
            Weather.fetchIfStale(this,wlat,wlon,sp().getString("wx_city",""),
                    (ok,err)->handler.post(this::render));
        LinearLayout c=card(root);
        long wxTime=sp().getLong("wx_time",0);
        LinearLayout head=row();
        head.addView(tv(t("🌤️ আবহাওয়া","🌤️ Weather"),15.5f,true,TEXT),
                new LinearLayout.LayoutParams(0,-2,1f));
        TextView refresh=tv("🔄",16,false,ACCENT2);
        refresh.setOnClickListener(v->{
            if(!Weather.isEnabled(this)){
                Toast.makeText(this,t("আবহাওয়া বন্ধ আছে। চালু করতে নিচের সুইচটি চালু করুন।",
                    "Weather is off. Turn the switch below on."),Toast.LENGTH_LONG).show();
                return;
            }
            fetchWeather(true);
        });
        head.addView(refresh);
        c.addView(head);
        toggleRow(c,"🌤️",t("আবহাওয়া চালু","Weather on"),
            t("বন্ধ করলে আবহাওয়া আনা বন্ধ হবে, internet ব্যবহার হবে না।",
              "Off stops all weather fetching and internet use."),
            Weather.isEnabled(this),()->{
                Weather.setEnabled(this,!Weather.isEnabled(this));
                render();
            });
        if(Weather.isApproximateOnly(this)&&Weather.isEnabled(this)){
            c.addView(tv(t("📍 আনুমানিক Location দেওয়া আছে — আবহাওয়া মোটামুটি আপনার এলাকারই হবে।",
                    "📍 Approximate location granted — weather is for roughly your area."),
                    11.5f,false,MUTED));
            gap(c,4);
        }
        gap(c,6);
        if(wxTime>0){
            float temp=sp().getFloat("wx_temp",0);
            int code=sp().getInt("wx_code",0);
            int rain=sp().getInt("wx_rain",-1);
            String place=sp().getString("wx_place","");
            c.addView(tv(String.format(Locale.US,"%.0f°C",temp)+" • "
                    +(bn()?Weather.conditionBn(code):Weather.conditionEn(code))
                    +(rain>=0?t(" • বৃষ্টির সম্ভাবনা "," • Rain chance ")+bnNum(String.valueOf(rain))+"%":""),
                    15,true,TEXT));
            gap(c,3);
            c.addView(tv((place.isEmpty()?"":place+" • ")
                    +t("শেষ হালনাগাদ: ","Updated: ")
                    +new SimpleDateFormat("h:mm a",Locale.ENGLISH).format(new Date(wxTime)),
                    11.5f,false,MUTED));
        }else{
            c.addView(tv(t("আবহাওয়া দেখতে internet লাগবে। Location চালু করুন অথবা শহরের নাম দিন।",
                    "Weather needs internet. Enable location or enter your city."),12.5f,false,MUTED));
        }
        gap(c,9);
        LinearLayout btnRow=row();
        Button cityBtn=btn(t("🏙️ শহর বেছে নিন","🏙️ Choose city"),false);
        cityBtn.setOnClickListener(v->
            inputDialog(t("শহরের নাম (English-এ)","City name"),sp().getString("wx_city",""),false,city->{
                if(city.isEmpty()) return;
                Toast.makeText(this,t("আবহাওয়া আনা হচ্ছে…","Fetching weather…"),Toast.LENGTH_SHORT).show();
                Weather.geocodeCity(this,city,(ok,err)->handler.post(()->{
                    Toast.makeText(this,ok?t("✅ আবহাওয়া হালনাগাদ হয়েছে।","✅ Weather updated.")
                            :t("শহর পাওয়া যায়নি বা internet নেই।","City not found or no internet."),
                            Toast.LENGTH_LONG).show();
                    render();
                }));
            }));
        cityBtn.setSingleLine(true);
        btnRow.addView(cityBtn,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(btnRow,8);
        Button locBtn=btn(t("📍 Location","📍 Location"),false);
        locBtn.setOnClickListener(v->weatherLocationTapped());
        locBtn.setSingleLine(true);
        locBtn.setTextSize(ts(13));
        cityBtn.setTextSize(ts(13));
        btnRow.addView(locBtn,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(btnRow,lpW());
    }
    void fetchWeather(boolean announce){
        float lat=sp().getFloat("wx_lat",0), lon=sp().getFloat("wx_lon",0);
        String city=sp().getString("wx_city","");
        if(lat==0&&lon==0){
            if(!city.isEmpty()){
                Weather.geocodeCity(this,city,(ok,err)->handler.post(this::render));
            }else if(announce){
                Toast.makeText(this,t("আগে শহর বেছে নিন বা Location চালু করুন।",
                        "Choose a city or enable location first."),Toast.LENGTH_LONG).show();
            }
            return;
        }
        long last=sp().getLong("wx_time",0);
        if(!announce&&System.currentTimeMillis()-last<30*60_000L) return;
        Weather.fetch(this,lat,lon,city,(ok,err)->handler.post(()->{
            if(announce) Toast.makeText(this,ok?t("✅ আবহাওয়া হালনাগাদ হয়েছে।","✅ Weather updated.")
                    :t("ইন্টারনেট নেই — আগের তথ্যই দেখাচ্ছে।","No internet — showing last data."),
                    Toast.LENGTH_LONG).show();
            render();
        }));
    }

    void screenSession(LinearLayout root,String kind){
        boolean isRun=kind.equals("run");
        Db db=Db.get(this);
        Db.Day today=db.day(Db.today());
        int todaySteps=isRun?today.run:today.walk;
        double todayDistM=Prefs.distanceM(this,todaySteps);
        long todaySec=Math.round(todaySteps/(isRun?160.0:100.0)*60);
        boolean big=sp().getBoolean("big_number",false);

        addWeatherCard(root);

        LinearLayout c=card(root);
        LinearLayout head=row();
        head.addView(tv(isRun?"🏃 Running":"🚶 Walking",17.5f,true,TEXT),
                new LinearLayout.LayoutParams(0,-2,1f));
        head.addView(pill("● Offline"));
        c.addView(head);
        gap(c,8);
        float cadence=Prefs.currentCadence(this);
        String[][] todayRows={
            {t("আজকের সময় (আনুমানিক)","Time today (approx.)"),fmtDuration(todaySec)},
            {t("আজকের দূরত্ব","Distance today"),Prefs.formatDistanceM(this,todayDistM)},
            {"Steps",fmtInt(todaySteps)},
            {"Pace",fmtPace(todayDistM,todaySec)},
            {"Cadence",cadence>0?Math.round(cadence)+" spm":"—"},
        };
        for(String[] r:todayRows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],15,true,TEXT));
            c.addView(line);
        }
        if(sp().getBoolean("has_barometer",false)){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv("⛰️ Elevation gain",13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(Math.round(sp().getFloat("session_elev_gain",0))+" m",15,true,TEXT));
            c.addView(line);
        }
        gap(c,6);
        c.addView(tv(t("Distance Steps × Height থেকে ধরা দৈর্ঘ্য দিয়ে হিসাব করা, GPS ছাড়া — সম্পূর্ণ offline। GPS চালু করলে আসল Route ও GPS Distance-ও পাবেন।",
                "Distance is steps × stride from your height, no GPS — fully offline. Turn GPS on for a real route and GPS distance."),11.5f,false,MUTED));

        // GPS toggle
        LinearLayout gpsCard=card(root);
        boolean gpsOn=sp().getBoolean("gps_enabled",false);
        toggleRow(gpsCard,"🛰️","GPS Route",
            t("ব্যাটারি বেশি খরচ হবে, Map-এর ছবি প্রথমবার internet থেকে আসবে। বন্ধ থাকলে সম্পূর্ণ offline।",
              "Uses more battery; map tiles need internet the first time. Off = fully offline."),
            gpsOn,()->{
                if(!gpsOn&&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        !=PackageManager.PERMISSION_GRANTED){
                    sp().edit().putBoolean("gps_pending",true).apply();
                    explainThenRequest(t("🛰️ GPS Route চালু করুন","🛰️ Enable GPS route"),
                        t("GPS Route-এর জন্য Location permission লাগবে। শুধু Run/Walk-এর সময় Route আঁকা হবে, তথ্য ফোনেই থাকবে। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
                          "GPS route needs Location permission, only during runs/walks. Tap Allow on the next screen."),
                        new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION},9);
                    return;
                }
                sp().edit().putBoolean("gps_enabled",!gpsOn).apply();
                StepService.onGpsSettingChanged(this);
                render();
            });
        if(gpsOn){
            gpsCard.addView(tv(t("GPS Distance: ","GPS distance: ")
                    +Prefs.formatDistanceM(this,sp().getFloat("session_gps_m",0)),13,true,ACCENT2));
        }

        // live session
        long startTs=sp().getLong(kind+"_start_ts",0);
        boolean active=startTs>0;
        boolean paused=sessionPaused(kind);
        LinearLayout sc=card(root);
        long cdEnd=StepService.countdownEndTs(this);
        String cdKind=sp().getString("countdown_kind","");
        if(cdEnd>System.currentTimeMillis()&&cdKind.equals(kind)){
            long remain=(cdEnd-System.currentTimeMillis()+999)/1000;
            TextView cd=tv(String.valueOf(remain),64,true,ACCENT2);
            cd.setGravity(Gravity.CENTER);
            sc.addView(cd);
            TextView ready=tv(t("প্রস্তুত হোন…","Get ready…"),14,false,MUTED);
            ready.setGravity(Gravity.CENTER);
            sc.addView(ready);
            gap(sc,12);
            Button cdCancel=btn(t("বাতিল করুন","Cancel"),false);
            cdCancel.setOnClickListener(v->{
                StepService.cancelCountdown(this); render();
            });
            sc.addView(cdCancel,lpW());
            // Service starts the session at zero (survives lock/background);
            // this screen only renders the countdown from countdownEndTs.
        }else if(active){
            long elapsedSec=sessionElapsedSec(kind);
            int sessionSteps=sessionSteps(kind);
            double distM=Prefs.distanceM(this,sessionSteps);
            // auto-pause / auto-resume
            if(sp().getBoolean("auto_pause",false)){
                // Track cumulative steps: sessionSteps is frozen while
                // paused, so it can never signal auto-resume.
                long cumNow=cumulativeSteps();
                long lastStepsSeen=sp().getLong(kind+"_autopause_cum",-1);
                long lastChange=sp().getLong(kind+"_autopause_at",System.currentTimeMillis());
                if(cumNow!=lastStepsSeen){
                    sp().edit().putLong(kind+"_autopause_cum",cumNow)
                            .putLong(kind+"_autopause_at",System.currentTimeMillis()).apply();
                    if(paused&&sp().getBoolean(kind+"_auto_paused",false)){
                        sp().edit().putBoolean(kind+"_auto_paused",false).apply();
                        resumeSession(kind); paused=false;
                    }
                }else if(!paused&&System.currentTimeMillis()-lastChange>15000){
                    StepService.autoPauseSession(this,kind); paused=true;
                }
            }
            sessionTick(kind,sessionSteps,distM,elapsedSec);
            double speedMs=elapsedSec>0?distM/elapsedSec:0;
            double speed=Prefs.mile(this)?speedMs*2.23694:speedMs*3.6;
            sc.addView(tv(paused?t("⏸️ বিরতিতে আছে","⏸️ Paused"):t("⏱️ চলছে…","⏱️ In progress…"),16,true,TEXT));
            // warm up / cool down / interval phase
            int warmMin=sp().getInt("warmup_min",0), coolMin=sp().getInt("cooldown_min",0);
            double targetM=sp().getFloat("target_dist_km",0)*1000.0;
            String phase=null;
            if(warmMin>0&&elapsedSec<warmMin*60L)
                phase=t("🔥 Warm Up বাকি ","🔥 Warm up left ")+fmtDuration(warmMin*60L-elapsedSec);
            else if(coolMin>0&&targetM>0&&distM>=targetM)
                phase=t("🧊 Cool Down করুন","🧊 Cool down now");
            String interval=intervalPhase(elapsedSec);
            if(interval!=null) phase=phase==null?interval:phase+" • "+interval;
            if(phase!=null){ gap(sc,5); sc.addView(tv(phase,13.5f,true,ACCENT2)); }
            gap(sc,8);
            TextView timer=tv(fmtDuration(elapsedSec),big?56:36,true,ACCENT2);
            timer.setGravity(Gravity.CENTER);
            sc.addView(timer);
            TextView distBig=tv(Prefs.formatDistanceM(this,distM),big?40:24,true,TEXT);
            distBig.setGravity(Gravity.CENTER);
            sc.addView(distBig);
            gap(sc,8);
            // goal countdown
            long targetSec=sp().getInt("target_time_min",0)*60L;
            if(targetM>0||targetSec>0){
                String goalText="";
                if(targetM>0) goalText+=t("লক্ষ্য থেকে বাকি ","To goal: ")
                        +Prefs.formatDistanceM(this,Math.max(0,targetM-distM));
                if(targetSec>0) goalText+=(goalText.isEmpty()?"":" • ")
                        +t("সময় বাকি ","Time left ")+fmtDuration(Math.max(0,targetSec-elapsedSec));
                sc.addView(tv("🎯 "+goalText,13,true,ACCENT2));
                gap(sc,6);
            }
            // race vs best run
            List<Db.Session> past=db.sessions(kind);
            if(!past.isEmpty()&&distM>100){
                Db.Session best=null; double bestPace=Double.MAX_VALUE;
                for(Db.Session ss:past){
                    if(ss.distanceM>500){
                        double pace=ss.durationSec/(ss.distanceM/1000.0);
                        if(pace<bestPace){ bestPace=pace; best=ss; }
                    }
                }
                if(best!=null){
                    long bestAtThisDist=Math.round(bestPace*(distM/1000.0));
                    long diff=bestAtThisDist-elapsedSec;
                    sc.addView(tv(diff>=0
                        ?t("🏁 সেরা Run-এর চেয়ে ","🏁 Ahead of best by ")+fmtDuration(diff)
                        :t("🏁 সেরা Run-এর চেয়ে পিছিয়ে ","🏁 Behind best by ")+fmtDuration(-diff),
                        13,true,diff>=0?ACCENT2:Color.parseColor("#F59E0B")));
                    gap(sc,6);
                }
            }
            String[][] liveRows={
                {"Steps",fmtInt(sessionSteps)},
                {"Cadence",cadence>0?Math.round(cadence)+" spm":"—"},
                {"Speed",Prefs.isHeightSet(this)
                    ?String.format(Locale.US,"%.1f %s",speed,Prefs.mile(this)?"mile/h":"km/h")
                    :t("— (Height বসানো হয়নি)","— (height not set)")},
                {"Pace",Prefs.isHeightSet(this)?fmtPace(distM,elapsedSec):"—"},
                {"Calories",(Prefs.hasCaloriesEstimate(this)
                    ?Math.round(Prefs.calories(this,sessionSteps))+" kcal":"—")
                    +(sp().getInt("cal_target",0)>0?" / "+sp().getInt("cal_target",0):"")},
            };
            for(String[] r:liveRows){
                LinearLayout line=row();
                LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
                line.setLayoutParams(p);
                line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
                line.addView(tv(r[1],15,true,TEXT));
                sc.addView(line);
            }
            // splits
            String splits=sp().getString(kind+"_splits","");
            if(!splits.isEmpty()){
                gap(sc,10);
                sc.addView(tv("Splits ("+(Prefs.mile(this)?"mile":"km")+")",14,true,TEXT));
                String[] parts=splits.split(",");
                long prev=0;
                for(int i=0;i<parts.length;i++){
                    long at=Long.parseLong(parts[i]);
                    LinearLayout line=row();
                    LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(5);
                    line.setLayoutParams(p);
                    line.addView(tv((i+1)+" "+(Prefs.mile(this)?"mile":"km"),13,false,MUTED),
                            new LinearLayout.LayoutParams(0,-2,1f));
                    line.addView(tv(fmtDuration(at-prev),13.5f,true,TEXT));
                    sc.addView(line);
                    prev=at;
                }
            }
            // speed graph
            String samples=sp().getString(kind+"_speed_samples","");
            if(samples.contains(",")){
                gap(sc,10);
                sc.addView(tv(t("Speed Graph (km/h)","Speed Graph (km/h)"),14,true,TEXT));
                String[] sp2=samples.split(",");
                int[] vals=new int[sp2.length]; String[] labs=new String[sp2.length];
                for(int i=0;i<sp2.length;i++){ vals[i]=Integer.parseInt(sp2[i]); labs[i]=""; }
                BarChart chart=new BarChart(vals,labs);
                chart.highlight=vals.length-1;
                sc.addView(chart);
            }
            gap(sc,12);
            Button pauseBtn=btn(paused?t("▶️ আবার শুরু করুন","▶️ Resume"):t("⏸️ বিরতি দিন","⏸️ Pause"),false);
            if(big){ pauseBtn.setTextSize(ts(20)); pad(pauseBtn,14,16,14,16); }
            pauseBtn.setOnClickListener(v->{
                if(sessionPaused(kind)) resumeSession(kind); else pauseSession(kind);
                render();
            });
            sc.addView(pauseBtn,lpW());
            gap(sc,8);
            Button stop=btn(t("⏹️ শেষ করুন ও সেভ করুন","⏹️ Stop & Save"),true);
            stop.setOnClickListener(v->stopAndSaveSession(kind));
            sc.addView(stop,lpW());
            gap(sc,8);
            Button cancel=btn(t("বাতিল করুন (সেভ হবে না)","Cancel (don't save)"),false);
            cancel.setOnClickListener(v->new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("বাতিল করবেন?","Cancel this session?"))
                .setMessage(t("এই "+(isRun?"Run":"Walk")+"-এর হিসাব সেভ হবে না, মুছে যাবে।",
                        "This "+(isRun?"run":"walk")+" will be discarded, not saved."))
                .setPositiveButton(t("হ্যাঁ, বাতিল করুন","Yes, cancel"),(d,w)->{
                    clearSession(kind); StepService.onSessionChanged(this); render();
                })
                .setNegativeButton(t("না, চলুক","No, keep going"),null).show());
            sc.addView(cancel,lpW());
        }else{
            sc.addView(tv(t(isRun?"নতুন Run শুরু করুন":"নতুন Walk শুরু করুন",
                    isRun?"Start a new run":"Start a new walk"),16,true,TEXT));
            gap(sc,6);
            sc.addView(tv(t("Start চাপলে Timer, Distance, Speed, Pace আর Splits সরাসরি দেখাবে। শেষ হলে Stop চাপলেই সেভ হয়ে যাবে।",
                    "Tap Start for live timer, distance, speed, pace and splits. Tap Stop to save."),12.5f,false,MUTED));
            gap(sc,11);
            Button start=btn(isRun?t("▶️ Run শুরু করুন","▶️ Start Run"):t("▶️ Walk শুরু করুন","▶️ Start Walk"),true);
            start.setOnClickListener(v->{
                if(sp().getBoolean("countdown_on",true)){
                    if(StepService.scheduleCountdownStart(this,kind,3)) render();
                    else startSession(kind);
                }else startSession(kind);
            });
            sc.addView(start,lpW());
        }
        // music controls + metronome + big number
        LinearLayout tools=card(root);
        tools.addView(tv(t("🎵 Music ও অন্যান্য","🎵 Music & more"),15.5f,true,TEXT));
        gap(tools,9);
        LinearLayout musicRow=row();
        String[][] music={{"⏮️","prev"},{"⏯️","play"},{"⏭️","next"}};
        for(String[] m:music){
            Button mb=btn(m[0],false);
            LinearLayout.LayoutParams p=lp(0,-2); p.weight=1; p.rightMargin=dp(6);
            mb.setLayoutParams(p);
            final String act=m[1];
            mb.setOnClickListener(v->mediaKey(act));
            musicRow.addView(mb);
        }
        tools.addView(musicRow,lpW());
        toggleRow(tools,"🔢",t("বড় সংখ্যা (Big Number)","Big Number Mode"),
            t("Timer আর Distance বড় করে দেখাবে।","Shows timer and distance extra large."),
            big,()->{ sp().edit().putBoolean("big_number",!big).apply(); render(); });
        toggleRow(tools,"🎼","Metronome",
            t("তালে তালে শব্দ হবে (Run Settings-এ গতি বদলান)।","Beeps at your set cadence (change in Run Settings)."),
            metronomeOn,()->{ if(metronomeOn) stopMetronome(); else { metronomeOn=true; metronomeTick(); } render(); });
        LinearLayout navRow=row();
        Button rsBtn=btn("⚙️ Run Settings",false);
        rsBtn.setOnClickListener(v->go("runsettings"));
        navRow.addView(rsBtn,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(navRow,8);
        Button stBtn=btn(t("📊 Run-এর হিসাব","📊 Run Stats"),false);
        stBtn.setOnClickListener(v->go("runstats"));
        navRow.addView(stBtn,new LinearLayout.LayoutParams(0,-2,1f));
        tools.addView(navRow,lpW());
        gap(tools,8);
        Button guideBtn=btn(t("🧘 Stretching, Breathing ও Plan","🧘 Stretching, Breathing & Plans"),false);
        guideBtn.setOnClickListener(v->go("guides"));
        tools.addView(guideBtn,lpW());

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
            mid.addView(tv("⏱️ "+fmtDuration(ss.durationSec)+" • 👣 "+fmtInt(ss.steps)
                    +" Steps • Pace "+fmtPace(ss.distanceM,ss.durationSec)
                    +(ss.effort>0?" • Effort "+ss.effort+"/10":"")
                    +(ss.gpsDistanceM>0?" • GPS "+Prefs.formatDistanceM(this,ss.gpsDistanceM):""),
                    12,false,MUTED));
            if(ss.notes!=null&&!ss.notes.isEmpty())
                mid.addView(tv("📝 "+ss.notes,12,false,MUTED));
            if(ss.photoUri!=null&&!ss.photoUri.isEmpty()){
                try{
                    ImageView ph=new ImageView(this);
                    ph.setImageURI(Uri.parse(ss.photoUri));
                    ph.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    LinearLayout.LayoutParams php=lpW(); php.height=dp(160);
                    php.topMargin=dp(8);
                    ph.setLayoutParams(php);
                    mid.addView(ph);
                }catch(Exception ignored){}
            }
            line.addView(mid,new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(Prefs.formatDistanceM(this,ss.distanceM),15,true,ACCENT2));
            r.addView(line);
            r.setOnClickListener(v->sessionActions(ss,kind));
        }
    }
    void mediaKey(String act){
        try{
            android.media.AudioManager am=(android.media.AudioManager)getSystemService(AUDIO_SERVICE);
            int code=act.equals("next")?android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                    :act.equals("prev")?android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    :android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,code));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_UP,code));
        }catch(Exception ignored){}
    }
    void metronomeTick(){
        if(!metronomeOn) return;
        final int gen=++metronomeGen;
        beep(80);
        int bpm=sp().getInt("metronome_bpm",170);
        handler.postDelayed(()->{ if(metronomeOn&&gen==metronomeGen) metronomeTick(); },
                Math.max(200,60000/Math.max(60,bpm)));
    }

    // ---------- RUN SETTINGS ----------
    void screenRunSettings(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("লক্ষ্য (Target)","Targets"),16,true,TEXT));
        settingRow(c,"🎯",t("Distance Target","Distance Target"),t("পূরণ হলে শব্দ ও কাঁপুনি হবে","Sound + vibration when reached"),
            sp().getFloat("target_dist_km",0)>0?Prefs.formatDistanceM(this,sp().getFloat("target_dist_km",0)*1000):t("বন্ধ","Off"),
            ()->inputDialog(t("Distance Target (km, 0 = বন্ধ)","Distance target (km, 0 = off)"),
                String.valueOf(sp().getFloat("target_dist_km",0)),true,v->{
                    try{ sp().edit().putFloat("target_dist_km",Math.max(0,Float.parseFloat(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c,"⏱️",t("Time Target","Time Target"),t("মিনিটে","In minutes"),
            sp().getInt("target_time_min",0)>0?bnNum(String.valueOf(sp().getInt("target_time_min",0)))+" min":t("বন্ধ","Off"),
            ()->inputDialog(t("Time Target (মিনিট, 0 = বন্ধ)","Time target (minutes, 0 = off)"),
                String.valueOf(sp().getInt("target_time_min",0)),true,v->{
                    try{ sp().edit().putInt("target_time_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c,"🔥",t("Calories Target","Calories Target"),t("এক Run-এ কত kcal","kcal per run"),
            sp().getInt("cal_target",0)>0?sp().getInt("cal_target",0)+" kcal":t("বন্ধ","Off"),
            ()->inputDialog("Calories Target (kcal, 0 = off)",
                String.valueOf(sp().getInt("cal_target",0)),true,v->{
                    try{ sp().edit().putInt("cal_target",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c,"📅",t("সাপ্তাহিক Run Goal","Weekly Run Goal"),t("সপ্তাহে মোট কত km দৌড়","Total run km per week"),
            sp().getFloat("weekly_run_km",0)>0?sp().getFloat("weekly_run_km",0)+" km":t("বন্ধ","Off"),
            ()->inputDialog(t("সাপ্তাহিক Goal (km, 0 = বন্ধ)","Weekly goal (km, 0 = off)"),
                String.valueOf(sp().getFloat("weekly_run_km",0)),true,v->{
                    try{ sp().edit().putFloat("weekly_run_km",Math.max(0,Float.parseFloat(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c,"🏆",t("মাসিক Challenge","Monthly Challenge"),t("মাসে মোট কত km","Total km this month"),
            sp().getFloat("monthly_km",0)>0?sp().getFloat("monthly_km",0)+" km":t("বন্ধ","Off"),
            ()->inputDialog(t("মাসিক Challenge (km, 0 = বন্ধ)","Monthly challenge (km, 0 = off)"),
                String.valueOf(sp().getFloat("monthly_km",0)),true,v->{
                    try{ sp().edit().putFloat("monthly_km",Math.max(0,Float.parseFloat(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));

        LinearLayout c2=card(root);
        c2.addView(tv(t("Run-এর সময়","During a run"),16,true,TEXT));
        toggleRow(c2,"3️⃣","Countdown",t("Start-এর আগে ৩-২-১ গণনা","3-2-1 before starting"),
            sp().getBoolean("countdown_on",true),()->{
                sp().edit().putBoolean("countdown_on",!sp().getBoolean("countdown_on",true)).apply(); render(); });
        toggleRow(c2,"⏸️","Auto-Pause",t("থামলে নিজে থেকে বিরতি, চললে আবার শুরু","Pauses when you stop, resumes when you move"),
            sp().getBoolean("auto_pause",false),()->{
                sp().edit().putBoolean("auto_pause",!sp().getBoolean("auto_pause",false)).apply(); render(); });
        toggleRow(c2,"🔊",t("Voice Announcement","Voice Announcement"),
            t("প্রতি km/mile-এ মুখে বলবে (না থাকলে শব্দ ও কাঁপুনি)","Speaks each km/mile (else beep + vibration)"),
            sp().getBoolean("voice_on",false),()->{
                sp().edit().putBoolean("voice_on",!sp().getBoolean("voice_on",false)).apply(); render(); });
        settingRow(c2,"🎼","Metronome গতি (BPM)",t("তালের গতি","Beat speed"),
            String.valueOf(sp().getInt("metronome_bpm",170)),
            ()->inputDialog("Metronome BPM (120-200)",String.valueOf(sp().getInt("metronome_bpm",170)),true,v->{
                try{ int b=Integer.parseInt(v); if(b>=60&&b<=240){ sp().edit().putInt("metronome_bpm",b).apply(); render(); } }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));
        settingRow(c2,"📏",t("Distance Alert","Distance Alert"),t("কত মিটার পর পর কাঁপুনি","Vibrate every X meters"),
            sp().getInt("dist_alert_m",500)>0?sp().getInt("dist_alert_m",500)+" m":t("বন্ধ","Off"),
            ()->showPicker("Distance Alert",new String[]{t("বন্ধ","Off"),"250 m","500 m","1000 m"},
                sp().getInt("dist_alert_m",500)==0?0:sp().getInt("dist_alert_m",500)==250?1
                        :sp().getInt("dist_alert_m",500)==1000?3:2,
                idx->{ sp().edit().putInt("dist_alert_m",new int[]{0,250,500,1000}[idx]).apply(); render(); }));
        settingRow(c2,"🐢","Pace Alert",t("Pace এর চেয়ে ধীর হলে জানাবে (সেকেন্ড/km)","Warn if slower than this pace (sec/km)"),
            sp().getInt("pace_target_sec",0)>0?fmtDuration(sp().getInt("pace_target_sec",0))+" /km":t("বন্ধ","Off"),
            ()->inputDialog("Pace target (seconds per km, 0 = off; 360 = 6:00/km)",
                String.valueOf(sp().getInt("pace_target_sec",0)),true,v->{
                    try{ sp().edit().putInt("pace_target_sec",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c2,"💧",t("পানি পানের Reminder","Hydration Reminder"),t("Run-এর সময় কত মিনিট পর পর","Every X minutes during a run"),
            sp().getInt("hydration_min",0)>0?bnNum(String.valueOf(sp().getInt("hydration_min",0)))+" min":t("বন্ধ","Off"),
            ()->inputDialog(t("কত মিনিট পর পর (0 = বন্ধ)","Every X minutes (0 = off)"),
                String.valueOf(sp().getInt("hydration_min",0)),true,v->{
                    try{ sp().edit().putInt("hydration_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
                }));
        settingRow(c2,"🔥","Warm Up",t("শুরুতে কত মিনিট","Minutes at the start"),
            sp().getInt("warmup_min",0)>0?bnNum(String.valueOf(sp().getInt("warmup_min",0)))+" min":t("বন্ধ","Off"),
            ()->inputDialog("Warm Up (minutes, 0 = off)",String.valueOf(sp().getInt("warmup_min",0)),true,v->{
                try{ sp().edit().putInt("warmup_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));
        settingRow(c2,"🧊","Cool Down",t("লক্ষ্য পূরণের পর মনে করিয়ে দেবে","Reminds after target is reached"),
            sp().getInt("cooldown_min",0)>0?bnNum(String.valueOf(sp().getInt("cooldown_min",0)))+" min":t("বন্ধ","Off"),
            ()->inputDialog("Cool Down (minutes, 0 = off)",String.valueOf(sp().getInt("cooldown_min",0)),true,v->{
                try{ sp().edit().putInt("cooldown_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));

        LinearLayout c3=card(root);
        c3.addView(tv("Interval Training",16,true,TEXT));
        settingRow(c3,"🏃",t("দৌড়ের সময়","Run minutes"),t("প্রতি ধাপে","Each round"),
            bnNum(String.valueOf(sp().getInt("interval_run_min",0)))+" min",
            ()->inputDialog("Run minutes (0 = off)",String.valueOf(sp().getInt("interval_run_min",0)),true,v->{
                try{ sp().edit().putInt("interval_run_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));
        settingRow(c3,"🚶",t("হাঁটার সময়","Walk minutes"),t("প্রতি ধাপে","Each round"),
            bnNum(String.valueOf(sp().getInt("interval_walk_min",0)))+" min",
            ()->inputDialog("Walk minutes (0 = off)",String.valueOf(sp().getInt("interval_walk_min",0)),true,v->{
                try{ sp().edit().putInt("interval_walk_min",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));
        settingRow(c3,"🔁",t("কতবার (Rounds)","Rounds"),t("মোট ধাপ","Total rounds"),
            bnNum(String.valueOf(sp().getInt("interval_rounds",0))),
            ()->inputDialog("Rounds (0 = off)",String.valueOf(sp().getInt("interval_rounds",0)),true,v->{
                try{ sp().edit().putInt("interval_rounds",Math.max(0,Integer.parseInt(v))).apply(); render(); }catch(Exception ex){ badInput(t("ঠিক সংখ্যা লিখুন (0 = বন্ধ)।","Enter a valid number (0 = off).")); }
            }));

        LinearLayout c4=card(root);
        c4.addView(tv(t("জুতা (Shoe)","Shoe"),16,true,TEXT));
        settingRow(c4,"👟",t("জুতার নাম","Shoe name"),t("কোন জুতা পরে দৌড়ান","Your running shoe"),
            sp().getString("shoe_name",t("বসানো হয়নি","Not set")),
            ()->inputDialog(t("জুতার নাম","Shoe name"),sp().getString("shoe_name",""),false,v->{
                sp().edit().putString("shoe_name",v).apply(); render();
            }));
        gap(c4,8);
        c4.addView(tv(t("এই জুতায় মোট: ","Mileage on this shoe: ")
                +String.format(Locale.US,"%.1f km",sp().getFloat("shoe_km",0))
                +(sp().getFloat("shoe_km",0)>=600?t(" — নতুন জুতা নেওয়ার সময় হয়েছে!"," — time for new shoes!"):""),
                13.5f,true,ACCENT2));
        gap(c4,9);
        Button shoeReset=btn(t("নতুন জুতা — হিসাব ০ করুন","New shoe — reset mileage"),false);
        shoeReset.setOnClickListener(v->{
            sp().edit().putFloat("shoe_km",0).apply(); render();
        });
        c4.addView(shoeReset,lpW());

        LinearLayout c5=card(root);
        c5.addView(tv("GPS & Weather",16,true,TEXT));
        boolean gpsOn=sp().getBoolean("gps_enabled",false);
        toggleRow(c5,"🛰️","GPS Route",
            t("ব্যাটারি বেশি খরচ হবে। Map-এর ছবি প্রথমবার internet থেকে আসবে, পরে cache থেকে চলবে।",
              "Uses more battery. Map tiles load from internet first, then from cache."),
            gpsOn,()->{
                if(!gpsOn&&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        !=PackageManager.PERMISSION_GRANTED){
                    sp().edit().putBoolean("gps_pending",true).apply();
                    explainThenRequest(t("🛰️ GPS Route চালু করুন","🛰️ Enable GPS route"),
                        t("GPS Route-এর জন্য Location permission লাগবে। শুধু Run/Walk-এর সময় Route আঁকা হবে, তথ্য ফোনেই থাকবে। পরের ধাপে ফোন জিজ্ঞেস করলে Allow চাপুন।",
                          "GPS route needs Location permission, only during runs/walks. Tap Allow on the next screen."),
                        new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION},9);
                    return;
                }
                sp().edit().putBoolean("gps_enabled",!gpsOn).apply();
                StepService.onGpsSettingChanged(this); render();
            });
        toggleRow(c5,"🌤️",t("আবহাওয়া চালু","Weather on"),
            t("বন্ধ করলে আবহাওয়া আনা বন্ধ হবে।","Off stops weather fetching."),
            Weather.isEnabled(this),()->{
                Weather.setEnabled(this,!Weather.isEnabled(this)); render();
            });
        settingRow(c5,"🏙️",t("আবহাওয়ার শহর","Weather city"),t("Location না দিলে শহর দিয়ে চলবে","Used when location is off"),
            sp().getString("wx_city",t("বসানো হয়নি","Not set")),
            ()->inputDialog(t("শহরের নাম (English-এ)","City name"),sp().getString("wx_city",""),false,city->{
                if(city.isEmpty()) return;
                Weather.geocodeCity(this,city,(ok,err)->handler.post(()->{
                    Toast.makeText(this,ok?t("✅ শহর সেভ হয়েছে।","✅ City saved.")
                            :t("শহর পাওয়া যায়নি বা internet নেই।","City not found or no internet."),
                            Toast.LENGTH_LONG).show();
                    render();
                }));
            }));
    }

    // ---------- RUN STATS ----------
    void screenRunStats(LinearLayout root){
        Db db=Db.get(this);
        List<Db.Session> runs=db.sessions("run");
        long now=System.currentTimeMillis();
        double weekM=0,monthM=0,yearM=0,totalM=0,morningM=0,eveningM=0;
        Calendar cal=Calendar.getInstance();
        int thisMonth=cal.get(Calendar.MONTH), thisYear=cal.get(Calendar.YEAR);
        java.util.Set<String> runDays=new java.util.HashSet<>();
        for(Db.Session ss:runs){
            totalM+=ss.distanceM;
            if(now-ss.ts<7L*86400000) weekM+=ss.distanceM;
            Calendar c2=Calendar.getInstance(); c2.setTimeInMillis(ss.ts);
            if(c2.get(Calendar.MONTH)==thisMonth&&c2.get(Calendar.YEAR)==thisYear) monthM+=ss.distanceM;
            if(c2.get(Calendar.YEAR)==thisYear) yearM+=ss.distanceM;
            int hour=c2.get(Calendar.HOUR_OF_DAY);
            if(hour<12) morningM+=ss.distanceM; else eveningM+=ss.distanceM;
            runDays.add(new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(new Date(ss.ts)));
        }
        // run streak
        int streak=0;
        Calendar dayCal=Calendar.getInstance();
        for(int i=0;i<365;i++){
            String key=new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(dayCal.getTime());
            if(runDays.contains(key)) streak++;
            else if(i>0) break;
            dayCal.add(Calendar.DAY_OF_YEAR,-1);
        }
        LinearLayout c=card(root);
        c.addView(tv(t("📊 Run-এর হিসাব","📊 Run Stats"),17,true,TEXT));
        gap(c,6);
        String[][] rows={
            {t("এই সপ্তাহে","This week"),Prefs.formatDistanceM(this,weekM)
                +(sp().getFloat("weekly_run_km",0)>0?" / "+sp().getFloat("weekly_run_km",0)+" km":"")},
            {t("এই মাসে (Challenge)","This month (challenge)"),Prefs.formatDistanceM(this,monthM)
                +(sp().getFloat("monthly_km",0)>0?" / "+sp().getFloat("monthly_km",0)+" km":"")},
            {t("এই বছরে মোট","This year total"),Prefs.formatDistanceM(this,yearM)},
            {t("সব মিলিয়ে মোট","All-time total"),Prefs.formatDistanceM(this,totalM)},
            {"🔥 Run Streak",bnNum(String.valueOf(streak))+t(" দিন"," days")},
            {t("🌅 সকালে দৌড়","🌅 Morning runs"),Prefs.formatDistanceM(this,morningM)},
            {t("🌇 বিকাল/সন্ধ্যায় দৌড়","🌇 Evening runs"),Prefs.formatDistanceM(this,eveningM)},
            {"👟 "+sp().getString("shoe_name",t("জুতা","Shoe")),
                String.format(Locale.US,"%.1f km",sp().getFloat("shoe_km",0))},
        };
        for(String[] r:rows){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(8);
            line.setLayoutParams(p);
            line.addView(tv(r[0],13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(r[1],14.5f,true,TEXT));
            c.addView(line);
        }
        // compare with previous + weekly report + rest advice
        if(runs.size()>=2){
            Db.Session last=runs.get(0), prev=runs.get(1);
            gap(c,10);
            double diffM=last.distanceM-prev.distanceM;
            c.addView(tv(t("শেষ Run আগেরটার চেয়ে ","Last run vs previous: ")
                    +(diffM>=0?"+":"−")+Prefs.formatDistanceM(this,Math.abs(diffM))
                    +" • Pace "+fmtPace(last.distanceM,last.durationSec)
                    +" ("+t("আগে ","was ")+fmtPace(prev.distanceM,prev.durationSec)+")",
                    12.5f,false,MUTED));
        }
        gap(c,8);
        c.addView(tv(t("সাপ্তাহিক Report: গত ৭ দিনে ","Weekly report: last 7 days ")
                +Prefs.formatDistanceM(this,weekM)+t(", গড়ে দিনে ",", avg ")
                +Prefs.formatDistanceM(this,weekM/7)+t("।","/day."),12.5f,false,MUTED));
        gap(c,8);
        String advice=weekM>40000?t("এই সপ্তাহে অনেক দৌড় হয়েছে — ১-২ দিন বিশ্রাম নিন, শরীর সেরে উঠবে।",
                        "Heavy week — take 1-2 rest days to recover.")
                :weekM>15000?t("ভালো চলছে। মাঝে একদিন হালকা হাঁটা বা বিশ্রাম রাখুন।",
                        "Good load. Keep one light/rest day in between.")
                :t("আস্তে আস্তে বাড়ান — প্রতি সপ্তাহে আগের চেয়ে সামান্য বেশি দৌড়ান।",
                        "Build up slowly — a little more each week.");
        c.addView(tv("🛌 "+t("বিশ্রামের পরামর্শ: ","Rest advice: ")+advice,12.5f,false,MUTED));

        // personal bests + best pace + 5k prediction
        LinearLayout pb=card(root);
        pb.addView(tv(t("🏅 Personal Best (আনুমানিক)","🏅 Personal Bests (estimated)"),16,true,TEXT));
        gap(pb,3);
        pb.addView(tv(t("সময়গুলো পুরো Run-এর গড় Pace থেকে আনুমানিক ধরা — হুবহু Split নয়।",
                "Times are estimated from whole-run average pace, not exact splits."),11.5f,false,MUTED));
        gap(pb,6);
        double bestPaceSec=Double.MAX_VALUE;
        Db.Session bestSession=null;
        for(Db.Session ss:runs){
            if(ss.distanceM>=500){
                double pace=ss.durationSec/(ss.distanceM/1000.0);
                if(pace<bestPaceSec){ bestPaceSec=pace; bestSession=ss; }
            }
        }
        for(int km:new int[]{1,2,5}){
            long bestTime=Long.MAX_VALUE;
            for(Db.Session ss:runs){
                if(ss.distanceM>=km*1000.0){
                    long est=Math.round(ss.durationSec*(km*1000.0/ss.distanceM));
                    if(est<bestTime) bestTime=est;
                }
            }
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(7);
            line.setLayoutParams(p);
            line.addView(tv(km+" km",13.5f,false,MUTED),new LinearLayout.LayoutParams(0,-2,1f));
            line.addView(tv(bestTime==Long.MAX_VALUE?t("এখনো হয়নি","Not yet"):fmtDuration(bestTime),
                    14.5f,true,TEXT));
            pb.addView(line);
        }
        gap(pb,8);
        pb.addView(tv(t("সেরা Pace: ","Best pace: ")
                +(bestSession==null?t("এখনো হয়নি","Not yet")
                        :fmtDuration(Math.round(bestPaceSec))+" /km"),13.5f,true,ACCENT2));
        if(bestSession!=null){
            double t1=bestSession.durationSec, d1=bestSession.distanceM;
            double pred5k=t1*Math.pow(5000.0/d1,1.06);
            gap(pb,5);
            pb.addView(tv(t("5 km দৌড়ের আনুমানিক সময়: ","Predicted 5 km time: ")
                    +fmtDuration(Math.round(pred5k)),13,false,MUTED));
        }
        // export
        LinearLayout ex=card(root);
        ex.addView(tv(t("Run Export","Export Runs"),16,true,TEXT));
        gap(ex,9);
        boolean hasRuns=!runs.isEmpty()
                ||!Db.get(this).sessions("walk").isEmpty();
        if(!hasRuns){
            ex.addView(tv(t("এখনো কোনো Run/Walk সেভ হয়নি — Export করার কিছু নেই।",
                    "No runs/walks saved yet — nothing to export."),12.5f,false,MUTED));
            gap(ex,8);
        }
        Button csv=btn(t("📄 CSV ফাইলে Export করুন","📄 Export as CSV"),false);
        csv.setEnabled(hasRuns); csv.setAlpha(hasRuns?1f:0.45f);
        csv.setOnClickListener(v->exportRuns(false));
        ex.addView(csv,lpW());
        gap(ex,8);
        Button gpx=btn(t("🗺️ GPX ফাইলে Export করুন (GPS Routeসহ)","🗺️ Export as GPX (with GPS route)"),false);
        gpx.setEnabled(hasRuns); gpx.setAlpha(hasRuns?1f:0.45f);
        gpx.setOnClickListener(v->exportRuns(true));
        ex.addView(gpx,lpW());
    }
    void exportRuns(boolean gpx){
        pendingExportGpx=gpx;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(gpx?"application/gpx+xml":"text/csv");
        i.putExtra(Intent.EXTRA_TITLE,gpx?"my-runs.gpx":"my-runs.csv");
        startActivityForResult(i,44);
    }
    boolean pendingExportGpx=false;
    String buildRunsExport(boolean gpx){
        List<Db.Session> all=new ArrayList<>();
        all.addAll(Db.get(this).sessions("run"));
        all.addAll(Db.get(this).sessions("walk"));
        if(gpx){
            StringBuilder sb=new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"My Step Counter\">\n");
            for(Db.Session ss:all){
                if(ss.route==null||ss.route.isEmpty()) continue;
                sb.append("<trk><name>").append(ss.kind).append(" ")
                  .append(new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).format(new Date(ss.ts)))
                  .append("</name><trkseg>\n");
                for(String point:ss.route.split(";")){
                    String[] parts=point.split(",");
                    if(parts.length<3) continue;
                    sb.append("<trkpt lat=\"").append(parts[0]).append("\" lon=\"").append(parts[1])
                      .append("\"><time>")
                      .append(gpxTime(Long.parseLong(parts[2])))
                      .append("</time></trkpt>\n");
                }
                sb.append("</trkseg></trk>\n");
            }
            sb.append("</gpx>");
            return sb.toString();
        }
        StringBuilder sb=new StringBuilder("kind,date,duration_sec,steps,distance_m,gps_distance_m,effort,notes\n");
        for(Db.Session ss:all){
            sb.append(ss.kind).append(",")
              .append(new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).format(new Date(ss.ts)))
              .append(",").append(ss.durationSec).append(",").append(ss.steps).append(",")
              .append(Math.round(ss.distanceM)).append(",").append(Math.round(ss.gpsDistanceM))
              .append(",").append(ss.effort).append(",\"")
              .append(ss.notes==null?"":ss.notes.replace("\"","'")).append("\"\n");
        }
        return sb.toString();
    }

    String gpxTime(long ts){
        SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'",Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ts));
    }
    // ---------- GUIDES ----------
    void screenGuides(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("🧘 দৌড়ের আগে-পরে Stretching","🧘 Stretching Before/After Runs"),16,true,TEXT));
        String[][] stretches={
            {t("পায়ের পিছনের মাংস (Calf)","Calf stretch"),t("দেয়ালে হাত রেখে এক পা পিছনে, ৩০ সেকেন্ড।","Hands on wall, one leg back, 30 seconds.")},
            {t("উরুর সামনে (Quadriceps)","Quadriceps"),t("দাঁড়িয়ে পা পিছনে ধরে ৩০ সেকেন্ড।","Stand, hold foot behind you, 30 seconds.")},
            {t("উরুর পিছনে (Hamstring)","Hamstring"),t("পা সামনে রেখে আস্তে ঝুঁকুন, ৩০ সেকেন্ড।","Leg forward, bend gently, 30 seconds.")},
            {t("কোমর (Hip)","Hip stretch"),t("এক হাঁটু বুকের দিকে টানুন, ৩০ সেকেন্ড।","Pull one knee to chest, 30 seconds.")},
            {t("কাঁধ ও ঘাড়","Shoulders & neck"),t("কাঁধ ঘোরান, ঘাড় দুই দিকে আস্তে কাত করুন।","Roll shoulders, tilt neck gently both ways.")},
        };
        for(String[] st:stretches){
            gap(c,9);
            c.addView(tv("• "+st[0],14,true,TEXT));
            c.addView(tv(st[1],12.5f,false,MUTED));
        }
        LinearLayout b=card(root);
        b.addView(tv(t("🌬️ শ্বাসের ব্যায়াম (Breathing)","🌬️ Breathing Exercise"),16,true,TEXT));
        gap(b,6);
        b.addView(tv(t("৪ সেকেন্ড শ্বাস নিন, ৪ সেকেন্ড ধরে রাখুন, ৪ সেকেন্ড ছাড়ুন। Start চাপলে নির্দেশনা আসবে।",
                "Breathe in 4s, hold 4s, out 4s. Tap Start for guidance."),12.5f,false,MUTED));
        gap(b,10);
        TextView phaseView=tv("",20,true,ACCENT2);
        phaseView.setGravity(Gravity.CENTER);
        b.addView(phaseView);
        Button startB=btn(t("▶️ Breathing শুরু করুন","▶️ Start Breathing"),true);
        startB.setOnClickListener(v->breathingCycle(phaseView,0));
        b.addView(startB,lpW());
        LinearLayout plan=card(root);
        plan.addView(tv(t("🌱 Beginner Training Plan (৮ সপ্তাহ)","🌱 Beginner Training Plan (8 weeks)"),16,true,TEXT));
        gap(plan,6);
        plan.addView(tv(t("সপ্তাহে ৩ দিন, মাঝে বিশ্রাম। কষ্ট হলে আগের সপ্তাহে ফিরে যান।",
                "3 days a week with rest between. Repeat a week if it feels hard."),12.5f,false,MUTED));
        String[][] weeks={
            {"1",t("১ মিনিট দৌড় + ২ মিনিট হাঁটা × ৬","1 min run + 2 min walk × 6")},
            {"2",t("২ মিনিট দৌড় + ২ মিনিট হাঁটা × ৫","2 min run + 2 min walk × 5")},
            {"3",t("৩ মিনিট দৌড় + ২ মিনিট হাঁটা × ৪","3 min run + 2 min walk × 4")},
            {"4",t("৫ মিনিট দৌড় + ২ মিনিট হাঁটা × ৩","5 min run + 2 min walk × 3")},
            {"5",t("৮ মিনিট দৌড় + ২ মিনিট হাঁটা × ২","8 min run + 2 min walk × 2")},
            {"6",t("১২ মিনিট টানা দৌড়","12 min continuous run")},
            {"7",t("১৮ মিনিট টানা দৌড়","18 min continuous run")},
            {"8",t("২৫ মিনিট টানা দৌড় 🎉","25 min continuous run 🎉")},
        };
        for(String[] w:weeks){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.topMargin=dp(8);
            line.setLayoutParams(p);
            line.addView(tv(t("সপ্তাহ ","Week ")+bnNum(w[0]),13.5f,true,ACCENT2),
                    new LinearLayout.LayoutParams(dp(90),-2));
            line.addView(tv(w[1],13,false,TEXT),new LinearLayout.LayoutParams(0,-2,1f));
            plan.addView(line);
        }
        gap(plan,10);
        Button intervalBtn=btn(t("⏱️ Interval Training বসান","⏱️ Set up Interval Training"),false);
        intervalBtn.setOnClickListener(v->go("runsettings"));
        plan.addView(intervalBtn,lpW());
    }
    void breathingCycle(TextView view,int step){
        final int gen=step==0?++breathingGen:breathingGen;
        if(step>=12){ view.setText(t("✅ শেষ! ভালো লাগছে তো?","✅ Done! Feeling calm?")); return; }
        String[] phases={t("🌬️ শ্বাস নিন…","🌬️ Breathe in…"),
                t("✋ ধরে রাখুন…","✋ Hold…"),t("😮‍💨 ছাড়ুন…","😮‍💨 Breathe out…")};
        view.setText(phases[step%3]);
        beep(120);
        handler.postDelayed(()->{
            if(gen==breathingGen&&screen.equals("guides")&&view.isAttachedToWindow())
                breathingCycle(view,step+1);
        },4000);
    }

    // ---------- SESSION ACTIONS / SHARE / MAP ----------
    void sessionActions(Db.Session ss,String kind){
        List<String> items=new ArrayList<>();
        items.add(t("🖼️ Result Card Share করুন","🖼️ Share result card"));
        if(ss.route!=null&&!ss.route.isEmpty()) items.add(t("🗺️ GPS Route Map দেখুন","🗺️ View GPS route map"));
        items.add(t("📝 Note লিখুন","📝 Add/edit note"));
        items.add(t("😤 Effort Rating দিন","😤 Set effort rating"));
        items.add(t("📷 ছবি যোগ করুন","📷 Attach photo"));
        items.add(t("✏️ ঠিক করুন (সময়/দূরত্ব)","✏️ Fix time/distance"));
        items.add(t("🗑️ মুছে ফেলুন","🗑️ Delete"));
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(new SimpleDateFormat("d MMM yyyy, h:mm a",Locale.ENGLISH).format(new Date(ss.ts))
                    +" • "+Prefs.formatDistanceM(this,ss.distanceM))
            .setItems(items.toArray(new String[0]),(d,w)->{
                String chosen=items.get(w);
                if(chosen.contains("Share")) shareResultCard(ss);
                else if(chosen.contains("Map")) go("routemap",String.valueOf(ss.id)+":"+kind);
                else if(chosen.contains("Note"))
                    inputDialog(t("Note","Note"),ss.notes==null?"":ss.notes,false,note->{
                        Db.get(this).updateSession(ss.id,note,0,null,null,0); render();
                    });
                else if(chosen.contains("Effort")){
                    String[] efforts={"1 😌","2","3","4","5 🙂","6","7","8 😤","9","10 🥵"};
                    new AlertDialog.Builder(this,dialogStyle())
                        .setTitle(t("কতটা কষ্ট হলো?","How hard was it?"))
                        .setItems(efforts,(d2,w2)->{
                            Db.get(this).updateSession(ss.id,null,w2+1,null,null,0); render();
                        }).show();
                }
                else if(chosen.contains("ছবি")||chosen.contains("photo")){
                    pendingPhotoSessionId=ss.id;
                    launchPhotoPicker(45);
                }
                else if(chosen.contains("ঠিক")||chosen.contains("Fix")){
                    inputDialog(t("সময় (মিনিট)","Duration (minutes)"),
                            String.valueOf(ss.durationSec/60),true,min->{
                        inputDialog(t("দূরত্ব (মিটার)","Distance (meters)"),
                                String.valueOf(Math.round(ss.distanceM)),true,meters->{
                            try{
                                Db.get(this).fixSession(ss.id,
                                        Integer.parseInt(min)*60,Double.parseDouble(meters));
                                render();
                            }catch(Exception ignored){}
                        });
                    });
                }
                else if(chosen.contains("মুছে")||chosen.contains("Delete")){
                    new AlertDialog.Builder(this,dialogStyle())
                        .setTitle(t("মুছে ফেলবেন?","Delete this?"))
                        .setMessage(t("এই Run-এর তথ্য আর ফিরে পাওয়া যাবে না।","This cannot be undone."))
                        .setPositiveButton(t("মুছে ফেলুন","Delete"),(d2,w2)->{
                            if(Db.get(this).deleteSession(ss.id))
                                deleteAppPhotoCopy(ss.photoUri);
                            render();
                        })
                        .setNegativeButton(t("না","Cancel"),null)
                        .show();
                }
            })
            .show();
    }
    long pendingPhotoSessionId=0;
    void shareResultCard(Db.Session ss){
        try{
            int W=1080,H=1080;
            android.graphics.Bitmap bmp=android.graphics.Bitmap.createBitmap(W,H,
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(bmp);
            canvas.drawColor(Color.parseColor("#03130B"));
            android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.parseColor("#062015"));
            canvas.drawRoundRect(60,60,W-60,H-60,48,48,paint);
            paint.setColor(Color.parseColor("#22C55E"));
            paint.setTextSize(54); paint.setFakeBoldText(true);
            canvas.drawText("👣 My Step Counter",110,180,paint);
            paint.setColor(Color.WHITE); paint.setTextSize(110);
            canvas.drawText(Prefs.formatDistanceM(this,ss.distanceM),110,360,paint);
            paint.setTextSize(52); paint.setFakeBoldText(false);
            paint.setColor(Color.parseColor("#B7D8C2"));
            canvas.drawText("⏱️ "+fmtDuration(ss.durationSec)+"   Pace "+fmtPace(ss.distanceM,ss.durationSec),110,480,paint);
            canvas.drawText("👣 "+ss.steps+" Steps   🔥 "+Math.round(Prefs.calories(this,ss.steps))+" kcal",110,570,paint);
            canvas.drawText(new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(new Date(ss.ts)),110,660,paint);
            paint.setColor(Color.parseColor("#4ADE80")); paint.setTextSize(44);
            canvas.drawText("হাঁটো প্রতিদিন, সুস্থ থাকো",110,800,paint);
            android.net.Uri uri=null;
            try{
                android.content.ContentValues values=new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                        "run-"+ss.ts+".png");
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/png");
                uri=getContentResolver().insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
                if(uri!=null) try(java.io.OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
                }
            }catch(Exception ignored){ uri=null; }
            if(uri==null){
                // Older Android / MediaStore denied: cache file via FileProvider
                java.io.File f=new java.io.File(getCacheDir(),"run-"+ss.ts+".png");
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(f)){
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
                }
                uri=ShareProvider.uriFor(this,f);
            }
            Intent share=new Intent(Intent.ACTION_SEND);
            share.setType("image/png");
            share.putExtra(Intent.EXTRA_STREAM,uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share,t("Result Share করুন","Share result")));
        }catch(Exception e){
            Toast.makeText(this,t("Share করা গেল না: ","Share failed: ")+e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }
    void screenRouteMap(LinearLayout root,String param){
        String[] parts=param.split(":");
        long id=Long.parseLong(parts[0]); String kind=parts[1];
        Db.Session found=null;
        for(Db.Session ss:Db.get(this).sessions(kind)) if(ss.id==id) found=ss;
        LinearLayout c=card(root);
        if(found==null||found.route==null||found.route.isEmpty()){
            c.addView(tv(t("এই Run-এ GPS Route নেই।","No GPS route for this run."),13,false,MUTED));
            return;
        }
        c.addView(tv(t("🗺️ GPS Route","🗺️ GPS Route"),16,true,TEXT));
        gap(c,4);
        c.addView(tv(t("GPS Distance: ","GPS distance: ")
                +Prefs.formatDistanceM(this,found.gpsDistanceM)
                +t(" • Map: © OpenStreetMap contributors, প্রথমবার internet লাগে।",
                    " • Map: © OpenStreetMap contributors, internet needed first time."),12,false,MUTED));
        gap(c,10);
        android.webkit.WebView web=new android.webkit.WebView(this);
        web.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(420)));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setCacheMode(android.webkit.WebSettings.LOAD_DEFAULT);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.getSettings().setSupportZoom(true);
        StringBuilder points=new StringBuilder();
        for(String point:found.route.split(";")){
            String[] pp=point.split(",");
            if(pp.length>=2) points.append("[").append(pp[0]).append(",").append(pp[1]).append("],");
        }
        String html="<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
            +"<style>body{margin:0;background:#062015}#map{position:relative;width:100%;height:100vh;overflow:hidden}"
            +".tile{position:absolute;width:256px;height:256px}svg{position:absolute;left:0;top:0}</style></head>"
            +"<body><div id='map'></div><script>"
            +"var pts=["+points+"];var z=16;"
            +"function fitZ(){var la=pts.map(function(p){return p[0];}),lo=pts.map(function(p){return p[1];});"
            +"var span=Math.max(Math.max.apply(null,la)-Math.min.apply(null,la),"
            +"(Math.max.apply(null,lo)-Math.min.apply(null,lo))*0.8);"
            +"for(var zz=18;zz>=3;zz--){if(span*Math.pow(2,zz)*2<360)return zz;}return 3;}"
            +"z=fitZ();"
            +"function tx(lon){return (lon+180)/360*Math.pow(2,z);}"
            +"function ty(lat){var r=lat*Math.PI/180;return (1-Math.log(Math.tan(r)+1/Math.cos(r))/Math.PI)/2*Math.pow(2,z);}"
            +"var cx=0,cy=0;pts.forEach(function(p){cx+=tx(p[1]);cy+=ty(p[0]);});cx/=pts.length;cy/=pts.length;"
            +"var map=document.getElementById('map');var W=map.clientWidth,H=map.clientHeight;"
            +"var ox=W/2-cx*256,oy=H/2-cy*256;"
            +"for(var x=Math.floor(cx)-2;x<=Math.floor(cx)+2;x++)for(var y=Math.floor(cy)-2;y<=Math.floor(cy)+2;y++){"
            +"var img=document.createElement('img');img.className='tile';"
            +"img.src='https://tile.openstreetmap.org/'+z+'/'+x+'/'+y+'.png';"
            +"img.style.left=(ox+x*256)+'px';img.style.top=(oy+y*256)+'px';map.appendChild(img);}"
            +"var svg=document.createElementNS('http://www.w3.org/2000/svg','svg');"
            +"svg.setAttribute('width',W);svg.setAttribute('height',H);"
            +"var line=document.createElementNS('http://www.w3.org/2000/svg','polyline');"
            +"line.setAttribute('points',pts.map(function(p){return (ox+tx(p[1])*256)+','+(oy+ty(p[0])*256);}).join(' '));"
            +"line.setAttribute('fill','none');line.setAttribute('stroke','#22C55E');line.setAttribute('stroke-width','5');"
            +"svg.appendChild(line);map.appendChild(svg);"
            +"var scale=1,px=0,py=0;function apply(){map.style.transform="
            +"'translate('+px+'px,'+py+'px) scale('+scale+')';}"
            +"var ctr=document.createElement('div');"
            +"ctr.style.cssText='position:fixed;right:10px;bottom:26px;z-index:9';"
            +"ctr.innerHTML='<button id=zi style=\"font-size:22px;padding:6px 14px\">+</button> '"
            +"+'<button id=zo style=\"font-size:22px;padding:6px 14px\">−</button>';"
            +"document.body.appendChild(ctr);"
            +"document.getElementById('zi').onclick=function(){scale=Math.min(4,scale*1.4);apply();};"
            +"document.getElementById('zo').onclick=function(){scale=Math.max(0.4,scale/1.4);apply();};"
            +"var sx=0,sy=0,drag=false;"
            +"document.addEventListener('touchstart',function(e){if(e.touches.length==1){drag=true;sx=e.touches[0].clientX-px;sy=e.touches[0].clientY-py;}});"
            +"document.addEventListener('touchmove',function(e){if(drag&&e.touches.length==1){px=e.touches[0].clientX-sx;py=e.touches[0].clientY-sy;apply();}});"
            +"document.addEventListener('touchend',function(){drag=false;});"
            +"var attr=document.createElement('div');"
            +"attr.textContent='© OpenStreetMap contributors';"
            +"attr.style.cssText='position:fixed;left:6px;bottom:4px;font-size:11px;background:rgba(255,255,255,.75);padding:1px 5px;z-index:9';"
            +"document.body.appendChild(attr);"
            +"</script></body></html>";
        web.loadDataWithBaseURL("https://tile.openstreetmap.org/",html,"text/html","UTF-8",null);
        c.addView(web);
        gap(c,8);
        Button gpx=btn(t("🗺️ GPX Export করুন","🗺️ Export GPX"),false);
        gpx.setOnClickListener(v->exportRuns(true));
        c.addView(gpx,lpW());
    }


    // ---------- SPLASH / WELCOME ----------
    boolean splashDone=false;
    final Runnable splashTimeout=this::finishSplash;
    View splashRoot,splashLogo;
    void showSplash(){
        applyThemeColors(); // colours only — building Home here wasted startup time
        LinearLayout root=col();
        root.setBackgroundColor(BG);
        root.setGravity(Gravity.CENTER);
        pad(root,28,28,28,28);
        // logo with fade/scale-in
        FrameLayout logoWrap=new FrameLayout(this);
        logoWrap.setLayoutParams(lp(dp(132),dp(132)));
        logoWrap.setBackground(roundBg(CARD,BORDER,30));
        logoWrap.setClipChildren(false);
        logoWrap.setClipToPadding(false);
        // Real app logo (shield + footprints), fitCenter with padding so
        // it is always fully visible — the old big emoji got clipped.
        ImageView logo=new ImageView(this);
        logo.setImageResource(R.drawable.ic_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setAdjustViewBounds(true);
        pad(logo,14,14,14,14);
        logoWrap.addView(logo,new FrameLayout.LayoutParams(-1,-1));
        root.addView(logoWrap);
        logoWrap.setAlpha(0f); logoWrap.setScaleX(0.7f); logoWrap.setScaleY(0.7f);
        logoWrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700).start();
        gap(root,22);
        TextView name=tv("My Step Counter",30,true,TEXT);
        name.setGravity(Gravity.CENTER);
        root.addView(name);
        gap(root,8);
        // Welcome text on every app open (v2.6), under the app name.
        TextView welcome=tv(t("👋 স্বাগতম!","👋 Welcome!"),19,true,ACCENT2);
        welcome.setGravity(Gravity.CENTER);
        root.addView(welcome);
        gap(root,5);
        TextView tag=tv(t("হাঁটো প্রতিদিন, সুস্থ থাকো",
                "Walk daily, stay healthy"),15,false,MUTED);
        tag.setGravity(Gravity.CENTER);
        root.addView(tag);
        // Gentle staggered rise-in for name/Welcome/tagline.
        View[] rise={name,welcome,tag};
        for(int i=0;i<rise.length;i++){
            rise[i].setAlpha(0f); rise[i].setTranslationY(dp(14));
            rise[i].animate().alpha(1f).translationY(0f)
                    .setStartDelay(150L+i*160L).setDuration(550).start();
        }
        gap(root,26);
        // thin progress line
        FrameLayout track=new FrameLayout(this);
        track.setLayoutParams(lp(dp(160),dp(4)));
        track.setBackground(roundBg(BORDER,0,999));
        View line=new View(this);
        line.setLayoutParams(new FrameLayout.LayoutParams(dp(160),dp(4)));
        line.setBackground(roundBg(ACCENT,0,999));
        track.addView(line);
        root.addView(track);
        // Progress line fills over 4.5 seconds (v2.6; was 3.5s), driven
        // by ONE animator that also ends the splash — no separate timer
        // that can fire before the line is full. Started on the first
        // frame actually drawn, so startup/layout time never eats into
        // it. Step counting does NOT wait for this: autoStartCounting()
        // already ran in onCreate before showSplash(), and again in
        // onResume, so the service/sensor run during the splash.
        line.setPivotX(0f);
        line.setScaleX(0f);
        splashLine=line;
        gap(root,14);
        TextView skip=tv(t("এড়াতে যেকোনো জায়গায় চাপ দিন",
                "Tap anywhere to skip"),12,false,MUTED);
        skip.setGravity(Gravity.CENTER);
        root.addView(skip);
        // bottom credits
        LinearLayout bottom=col();
        LinearLayout.LayoutParams bp=lpW(); bp.topMargin=dp(64);
        bottom.setLayoutParams(bp);
        TextView ver=tv("Version "+UpdateChecker.currentVersion(this),12,false,MUTED);
        ver.setGravity(Gravity.CENTER);
        bottom.addView(ver);
        gap(bottom,4);
        TextView dev=tv("Md. Mashrafe Fardoush",13,true,MUTED);
        dev.setGravity(Gravity.CENTER);
        bottom.addView(dev);
        root.addView(bottom);
        root.setOnClickListener(v->finishSplash());
        splashRoot=root;
        splashLogo=logoWrap;
        setScreenView(root);
        root.post(()->{
            if(splashDone||splashLine==null) return;
            splashAnim=android.animation.ValueAnimator.ofFloat(0f,1f);
            splashAnim.setDuration(4500);
            splashAnim.setInterpolator(
                new android.view.animation.LinearInterpolator());
            splashAnim.addUpdateListener(a->
                splashLine.setScaleX((Float)a.getAnimatedValue()));
            splashAnim.addListener(new android.animation.AnimatorListenerAdapter(){
                @Override public void onAnimationEnd(android.animation.Animator a){
                    if(splashLine!=null) splashLine.setScaleX(1f); // fully full first
                    finishSplash();
                }
            });
            splashAnim.start();
        });
    }
    android.animation.ValueAnimator splashAnim=null;
    View splashLine=null;
    void finishSplash(){
        if(splashDone) return;
        splashDone=true;
        handler.removeCallbacks(splashTimeout);
        if(splashAnim!=null){ splashAnim.removeAllListeners(); splashAnim.cancel(); splashAnim=null; }
        // Render the next screen UNDER the splash and fade the splash
        // out over it (see setScreenView) — no black gap between them.
        splashOverlay=splashRoot;
        if(splashLogo!=null) splashLogo.animate().scaleX(1.15f).scaleY(1.15f)
                .setDuration(420).start();
        afterSplash();
    }
    void afterSplash(){
        if(isFinishing()||isDestroyed()) return;
        if(!sp().getBoolean("setup_done",false)){
            // true first open: Setup once
            if(sp().getLong("first_open_at",0)==0)
                sp().edit().putLong("first_open_at",System.currentTimeMillis()).apply();
            screen="setup";
        }else if(screen.equals("setup")) screen="home";
        pendingAnim=true;
        render();
        // Pending update pops up as soon as the splash ends — no
        // extra delay. The one-time permission ask waits until the
        // sheet is dismissed so dialogs never stack.
        boolean explicit=getIntent()!=null
                &&getIntent().getBooleanExtra(UpdateChecker.EXTRA_OPEN_UPDATE,false);
        maybeShowUpdateSheet(explicit);
        if(sp().getBoolean("setup_done",false)){
            if(updateSheetShowing) permAskDeferred=true;
            else handler.postDelayed(
                    this::maybeAutoAskActivityPermission,600);
        }
    }
    // ---------- EDIT DETAILS (one page, one Save) ----------
    // Draft survives re-renders (photo picker, unit toggle) via watchers.
    final HashMap<String,String> editDraft=new HashMap<>();
    String editInitial=null;          // snapshot for unsaved-changes check
    String editPhotoUri=null;         // null = untouched, "" = remove, else new uri
    boolean editPhotoPicking=false;   // picker launched from this form
    String draftGet(String k){ String v=editDraft.get(k); return v==null?"":v; }
    void initEditDraft(){
        if(editInitial!=null) return;
        editDraft.clear(); editPhotoUri=null;
        boolean hSet=sp().getBoolean("height_set",false);
        float cm=hSet?Prefs.heightCm(this):0f;
        int[] fi=hSet?cmToFeetInch(cm):new int[]{0,0};
        editDraft.put("name",Prefs.name(this));
        editDraft.put("hunit",heightUnit());
        editDraft.put("feet",hSet?String.valueOf(fi[0]):"");
        editDraft.put("inch",hSet?String.valueOf(fi[1]):"");
        editDraft.put("cm",hSet?trimDecimal(cm):"");
        editDraft.put("weight",sp().getBoolean("weight_set",false)
                ?trimDecimal(Prefs.weightKg(this)):"");
        editDraft.put("goal",Prefs.isGoalSet(this)?String.valueOf(Prefs.goal(this)):"");
        editDraft.put("age",sp().getInt("age",0)>0?String.valueOf(sp().getInt("age",0)):"");
        editDraft.put("sex",sp().getString("sex",""));
        editInitial=editSnapshot();
    }
    String editSnapshot(){
        StringBuilder sb=new StringBuilder();
        for(String k:new String[]{"name","hunit","feet","inch","cm","weight","goal","age","sex"})
            sb.append(k).append('=').append(draftGet(k).trim()).append(';');
        sb.append("photo=").append(editPhotoUri==null?"-":editPhotoUri);
        return sb.toString();
    }
    boolean editDirty(){ return editInitial!=null&&!editSnapshot().equals(editInitial); }
    void clearEditDraft(){
        // An unsaved picked photo is an app-storage copy; discarding the
        // draft removes it. saveEditDetails nulls editPhotoUri first so
        // the saved copy is kept.
        deleteAppPhotoCopy(editPhotoUri);
        editDraft.clear(); editInitial=null; editPhotoUri=null;
    }
    EditText formField(LinearLayout parent,String label,String hint,String key,boolean numeric){
        parent.addView(tv(label,13.5f,true,MUTED));
        gap(parent,4);
        EditText et=new EditText(this);
        et.setText(draftGet(key)); et.setHint(hint); et.setSingleLine(true);
        et.setTextColor(TEXT); et.setHintTextColor(MUTED); et.setTextSize(ts(16));
        et.setBackground(roundBg(BG,BORDER,12));
        if(numeric) et.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        int p=dp(14); et.setPadding(p,dp(11),p,dp(11));
        et.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){
                editDraft.put(key,s.toString());
            }
            public void afterTextChanged(android.text.Editable s){}
        });
        parent.addView(et,lpW());
        gap(parent,12);
        return et;
    }
    void choiceBtn(Button b,boolean on){
        b.setBackground(roundBg(on?ACCENT:CARD,on?ACCENT:BORDER,14));
        b.setTextColor(on?Color.parseColor("#052E16"):TEXT);
    }
    void screenEditDetails(LinearLayout root){
        initEditDraft();
        LinearLayout c=card(root);
        c.addView(tv(t("✏️ তথ্য বদলান","✏️ Edit Details"),18,true,TEXT));
        gap(c,5);
        c.addView(tv(t("সব তথ্য এক পেজেই বসান, শেষে একবার Save চাপুন। যেটা বসাতে চান না, খালি রাখুন।",
                "Fill everything on this one page, then tap Save once. Leave anything you don't want empty."),12.5f,false,MUTED));
        gap(c,14);
        // photo
        LinearLayout photoRow=row();
        String shownPhoto=editPhotoUri!=null?editPhotoUri:sp().getString("user_photo_uri","");
        View av;
        if(shownPhoto!=null&&!shownPhoto.isEmpty()){
            android.graphics.Bitmap bmp=null;
            try{ bmp=decodeUriBitmap(Uri.parse(shownPhoto),512); }catch(Exception ignored){}
            av=bmp!=null?circleImage(bmp,64):avatarView(64);
        }else av=avatarView(64);
        photoRow.addView(av);
        gapH(photoRow,12);
        LinearLayout photoBtns=col();
        Button pick=btn(t("🖼️ Profile ছবি দিন","🖼️ Add profile photo"),false);
        pick.setOnClickListener(v->{ editPhotoPicking=true; pickProfilePhoto(); });
        photoBtns.addView(pick,lpW());
        if(shownPhoto!=null&&!shownPhoto.isEmpty()){
            gap(photoBtns,7);
            Button rm=btn(t("ছবি সরিয়ে দিন","Remove photo"),false);
            rm.setOnClickListener(v->{
                // Removing an unsaved draft pick deletes its copy now;
                // removing the saved photo only takes effect on Save.
                if(editPhotoUri!=null&&!editPhotoUri.isEmpty())
                    deleteAppPhotoCopy(editPhotoUri);
                editPhotoUri=""; render();
            });
            photoBtns.addView(rm,lpW());
        }
        photoRow.addView(photoBtns,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(photoRow,lpW());
        gap(c,14);
        formField(c,t("👤 নাম","👤 Name"),t("নাম বসান","Enter your name"),"name",false);
        // height unit + fields
        c.addView(tv("📏 Height",13.5f,true,MUTED));
        gap(c,6);
        boolean useFt=draftGet("hunit").equals("ft");
        LinearLayout unitRow=row();
        Button ftBtn=btn(t("ফুট / ইঞ্চি","Feet / Inch"),false);
        Button cmBtn=btn("Cm",false);
        choiceBtn(ftBtn,useFt); choiceBtn(cmBtn,!useFt);
        ftBtn.setOnClickListener(v->{
            if(!draftGet("hunit").equals("ft")){
                try{
                    float cmv=Float.parseFloat(draftGet("cm").trim());
                    int[] conv=cmToFeetInch(cmv);
                    editDraft.put("feet",String.valueOf(conv[0]));
                    editDraft.put("inch",String.valueOf(conv[1]));
                }catch(Exception ignored){}
            }
            editDraft.put("hunit","ft"); render();
        });
        cmBtn.setOnClickListener(v->{
            if(draftGet("hunit").equals("ft")){
                try{
                    float feet=Float.parseFloat(draftGet("feet").trim());
                    String inS=draftGet("inch").trim();
                    float inch=inS.isEmpty()?0f:Float.parseFloat(inS);
                    if(feet>=3&&feet<=7&&inch>=0&&inch<12)
                        editDraft.put("cm",trimDecimal((feet*12f+inch)*2.54f));
                }catch(Exception ignored){}
            }
            editDraft.put("hunit","cm"); render();
        });
        unitRow.addView(ftBtn,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(unitRow,8);
        unitRow.addView(cmBtn,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(unitRow,lpW());
        gap(c,10);
        if(useFt){
            LinearLayout ftRow=row();
            LinearLayout ftCol=col();
            formField(ftCol,t("ফুট (Feet)","Feet"),t("যেমন 5","e.g. 5"),"feet",true);
            LinearLayout inCol=col();
            formField(inCol,t("ইঞ্চি (Inch)","Inch"),t("যেমন 9","e.g. 9"),"inch",true);
            ftRow.addView(ftCol,new LinearLayout.LayoutParams(0,-2,1f));
            gapH(ftRow,10);
            ftRow.addView(inCol,new LinearLayout.LayoutParams(0,-2,1f));
            c.addView(ftRow,lpW());
        }else{
            formField(c,"Cm",t("যেমন 175","e.g. 175"),"cm",true);
        }
        formField(c,"⚖️ Weight (kg)",t("যেমন 65","e.g. 65"),"weight",true);
        formField(c,"🎯 Daily Goal (Steps)",t("যেমন ","e.g. ")+fmtInt(Prefs.SUGGESTED_GOAL),"goal",true);
        c.addView(tv(t("পরামর্শ: প্রতিদিন "+fmtInt(Prefs.SUGGESTED_GOAL)+" Steps। নিজের মতো করে বসান, খালি রাখলেও চলবে।",
                "Suggestion: "+fmtInt(Prefs.SUGGESTED_GOAL)+" steps a day. Set your own, or leave empty."),12,false,MUTED));
        gap(c,12);
        formField(c,t("🎂 বয়স (Age)","🎂 Age"),t("যেমন 25","e.g. 25"),"age",true);
        c.addView(tv(t("⚧️ লিঙ্গ (Sex)","⚧️ Sex"),13.5f,true,MUTED));
        gap(c,6);
        String sex=draftGet("sex");
        LinearLayout sexRow=row();
        Button male=btn(t("পুরুষ","Male"),false);
        Button female=btn(t("মহিলা","Female"),false);
        Button none=btn(t("বসানো হয়নি","Not set"),false);
        choiceBtn(male,sex.equals("male"));
        choiceBtn(female,sex.equals("female"));
        choiceBtn(none,sex.isEmpty());
        male.setOnClickListener(v->{ editDraft.put("sex","male"); render(); });
        female.setOnClickListener(v->{ editDraft.put("sex","female"); render(); });
        none.setOnClickListener(v->{ editDraft.put("sex",""); render(); });
        sexRow.addView(male,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(sexRow,8);
        sexRow.addView(female,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(sexRow,8);
        sexRow.addView(none,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(sexRow,lpW());
        gap(c,16);
        Button save=btn(t("💾 Save করুন","💾 Save"),true);
        save.setOnClickListener(v->saveEditDetails());
        c.addView(save,lpW());
        gap(c,9);
        Button cancel=btn(t("বাতিল","Cancel"),false);
        cancel.setOnClickListener(v->confirmLeaveEditDetails(this::leaveEditDetails));
        c.addView(cancel,lpW());
    }
    void leaveEditDetails(){
        clearEditDraft();
        if(!stack.isEmpty()){
            String[] prev=stack.remove(stack.size()-1);
            screen=prev[0]; param=prev[1];
            pendingScroll=prev.length>2?parseScroll(prev[2]):0;
        }else{ screen="profile"; param=""; }
        pendingAnim=true; render();
    }
    void confirmLeaveEditDetails(Runnable leave){
        if(!editDirty()){ leave.run(); return; }
        new AlertDialog.Builder(this,dialogStyle())
            .setTitle(t("Save করা হয়নি","Unsaved changes"))
            .setMessage(t("বদলানো তথ্য Save করা হয়নি। Save করে যাবেন, নাকি বাদ দিয়ে যাবেন?",
                    "Your changes are not saved. Save them, or discard?"))
            .setPositiveButton(t("💾 Save করুন","💾 Save"),(d,w)->saveEditDetails(leave))
            .setNegativeButton(t("বাদ দিন","Discard"),(d,w)->{ clearEditDraft(); leave.run(); })
            .setNeutralButton(t("থাকুন","Stay"),null)
            .show();
    }
    void saveEditDetails(){ saveEditDetails(null); }
    void saveEditDetails(Runnable afterSave){
        ArrayList<String> errors=new ArrayList<>();
        String name=draftGet("name").trim();
        boolean useFt=draftGet("hunit").equals("ft");
        float heightCm=0; boolean heightEmpty;
        if(useFt){
            String f=draftGet("feet").trim(), in=draftGet("inch").trim();
            heightEmpty=f.isEmpty()&&in.isEmpty();
            if(!heightEmpty){
                try{
                    int feet=Integer.parseInt(f), inch=in.isEmpty()?0:Integer.parseInt(in);
                    if(feet<3||feet>7||inch<0||inch>11) throw new Exception();
                    heightCm=(feet*12+inch)*2.54f;
                }catch(Exception e){
                    errors.add(t("Height: ফুট 3 থেকে 7, ইঞ্চি 0 থেকে 11 লিখুন (যেমন 5 ফুট 9 ইঞ্চি)।",
                            "Height: feet 3-7, inch 0-11 (e.g. 5 ft 9 in)."));
                }
            }
        }else{
            String cmS=draftGet("cm").trim();
            heightEmpty=cmS.isEmpty();
            if(!heightEmpty){
                try{
                    heightCm=Float.parseFloat(cmS);
                    if(heightCm<=80f||heightCm>=250f) throw new Exception();
                }catch(Exception e){
                    errors.add(t("Height: cm-এ ঠিকমতো লিখুন (যেমন 175)।",
                            "Height: enter cm correctly (e.g. 175)."));
                }
            }
        }
        float weight=0; String wS=draftGet("weight").trim();
        if(!wS.isEmpty()){
            try{ weight=Float.parseFloat(wS); if(weight<=20||weight>=300) throw new Exception(); }
            catch(Exception e){ errors.add(t("Weight: kg-তে ঠিকমতো লিখুন (যেমন 65)।",
                    "Weight: enter kg correctly (e.g. 65).")); }
        }
        int goal=0; String gS=draftGet("goal").trim();
        if(!gS.isEmpty()){
            try{ goal=Integer.parseInt(gS); if(goal<100||goal>100000) throw new Exception(); }
            catch(Exception e){ errors.add(t("Daily Goal: 100 থেকে 100,000 Steps-এর মধ্যে লিখুন।",
                    "Daily Goal: enter 100 to 100,000 steps.")); }
        }
        int age=0; String aS=draftGet("age").trim();
        if(!aS.isEmpty()){
            try{ age=Integer.parseInt(aS); if(age<=5||age>=120) throw new Exception(); }
            catch(Exception e){ errors.add(t("বয়স: ঠিকমতো লিখুন (যেমন 25)।",
                    "Age: enter correctly (e.g. 25).")); }
        }
        if(!errors.isEmpty()){
            StringBuilder sb=new StringBuilder();
            for(String e:errors) sb.append("• ").append(e).append("\n");
            new AlertDialog.Builder(this,dialogStyle())
                .setTitle(t("কিছু তথ্য ঠিক করুন","Please fix these"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(t("ঠিক আছে","OK"),null).show();
            return; // stay on the form, nothing saved
        }
        SharedPreferences.Editor ed=sp().edit();
        ed.putString("name",name);
        ed.putString("height_unit",useFt?"ft":"cm");
        if(heightEmpty){ ed.remove("height"); ed.putBoolean("height_set",false); }
        else{ ed.putFloat("height",heightCm); ed.putBoolean("height_set",true); }
        if(wS.isEmpty()){ ed.remove("weight"); ed.putBoolean("weight_set",false); }
        else{ ed.putFloat("weight",weight); ed.putBoolean("weight_set",true); }
        if(aS.isEmpty()) ed.remove("age"); else ed.putInt("age",age);
        ed.putString("sex",draftGet("sex"));
        String oldPhoto=sp().getString("user_photo_uri","");
        if(editPhotoUri!=null){
            if(editPhotoUri.isEmpty()) ed.remove("user_photo_uri");
            else ed.putString("user_photo_uri",editPhotoUri);
        }
        ed.apply();
        if(editPhotoUri!=null){
            // Photo replaced/removed: drop the old app-storage copy, and
            // keep the newly saved copy when clearEditDraft() runs below.
            if(!oldPhoto.equals(editPhotoUri)) deleteAppPhotoCopy(oldPhoto);
            editPhotoUri=null;
        }
        if(gS.isEmpty()) sp().edit().remove("goal").putBoolean("goal_set",false).apply();
        else Prefs.setGoal(this,goal);
        // Saving via Edit Details reached from Setup completes Setup.
        boolean fromSetup=false;
        for(String[] e:stack) if(e[0].equals("setup")) fromSetup=true;
        if(fromSetup) sp().edit().putBoolean("setup_done",true).apply();
        StepWidget.updateAllNow(this);
        StepService.refreshNotification(this);
        Toast.makeText(this,t("✅ সব তথ্য Save হয়েছে।","✅ All details saved."),Toast.LENGTH_SHORT).show();
        clearEditDraft();
        if(afterSave!=null){
            // Unsaved-changes Save: continue to the intended destination,
            // back stack preserved (leave/goRoot handle it).
            afterSave.run();
        }else if(fromSetup){
            stack.clear(); screen="home"; param="";
            pendingScroll=0; pendingAnim=true; render();
            handler.postDelayed(this::maybeAutoAskActivityPermission,600);
        }else{
            // Back to wherever Edit Details was opened from.
            leaveEditDetails();
        }
    }
    void screenSetup(LinearLayout root){
        LinearLayout c=card(root);
        c.addView(tv(t("👋 স্বাগতম!","👋 Welcome!"),20,true,TEXT));
        gap(c,6);
        c.addView(tv(t("শুরু করার আগে আপনার কিছু তথ্য দিন — এতে Distance, Calories, BMI আর BMR ঠিকমতো হিসাব হবে। পরে Profile থেকে বদলাতে পারবেন।",
                "A few details first — they make Distance, Calories, BMI and BMR accurate. Change them anytime in Profile."),13,false,MUTED));
        settingRow(c,"👤",t("নাম","Name"),"",Prefs.isNameSet(this)?Prefs.name(this):t("নাম বসান","Add name"),()->
            inputDialog(t("নাম","Name"),Prefs.name(this),false,v->{
                if(!v.isEmpty()) sp().edit().putString("name",v).apply(); render();
            }));
        settingRow(c,"📏","Height",t("ফুট/ইঞ্চি বা cm","Feet/inch or cm"),heightLabel(),()->heightDialog());
        settingRow(c,"⚖️","Weight","kg",sp().getBoolean("weight_set",false)?trimDecimal(Prefs.weightKg(this)):t("বসানো হয়নি","Not set"),()->
            inputDialog("Weight (kg)",sp().getBoolean("weight_set",false)?trimDecimal(Prefs.weightKg(this)):"",true,v->{
                try{ float w=Float.parseFloat(v); if(w>20&&w<300){ sp().edit().putFloat("weight",w).putBoolean("weight_set",true).apply(); render(); }
                    else badInput(t("Weight ঠিকমতো লিখুন (kg-তে, যেমন 65)","Enter weight in kg, e.g. 65")); }
                catch(Exception ex){ badInput(t("Weight ঠিকমতো লিখুন (kg-তে, যেমন 65)","Enter weight in kg, e.g. 65")); }
            }));
        settingRow(c,"🎂",t("বয়স (Age)","Age"),"",
            sp().getInt("age",0)>0?bnNum(String.valueOf(sp().getInt("age",0))):t("বসানো হয়নি","Not set"),()->
            inputDialog(t("বয়স (বছর)","Age (years)"),sp().getInt("age",0)>0?String.valueOf(sp().getInt("age",0)):"",true,v->{
                try{ int a=Integer.parseInt(v); if(a>5&&a<120){ sp().edit().putInt("age",a).apply(); render(); }
                    else badInput(t("বয়স ঠিকমতো লিখুন (যেমন 25)","Enter your age, e.g. 25")); }
                catch(Exception ex){ badInput(t("বয়স ঠিকমতো লিখুন (যেমন 25)","Enter your age, e.g. 25")); }
            }));
        settingRow(c,"⚧️",t("লিঙ্গ (Sex)","Sex"),"",
            sp().getString("sex","").equals("female")?t("মহিলা","Female")
                    :sp().getString("sex","").equals("male")?t("পুরুষ","Male"):t("বসানো হয়নি","Not set"),()->
            showPicker(t("লিঙ্গ (Sex)","Sex"),new String[]{t("পুরুষ","Male"),t("মহিলা","Female")},
                sp().getString("sex","").equals("female")?1
                        :sp().getString("sex","").equals("male")?0:-1,idx->{
                    sp().edit().putString("sex",idx==1?"female":"male").apply(); render();
                }));
        settingRow(c,"🎯","Daily Goal","Steps",Prefs.isGoalSet(this)?fmtInt(Prefs.goal(this)):t("বসানো হয়নি","Not set"),()->
            inputDialog("Daily Goal (Steps)",Prefs.isGoalSet(this)?String.valueOf(Prefs.goal(this)):"",true,v->{
                try{ int g=Integer.parseInt(v); if(g>=1000&&g<=100000){ Prefs.setGoal(this,g); StepWidget.updateAllNow(this); render(); }
                    else badInput(t("Goal ঠিকমতো লিখুন (যেমন 10000)","Enter a goal, e.g. 10000")); }
                catch(Exception ex){ badInput(t("Goal ঠিকমতো লিখুন (যেমন 10000)","Enter a goal, e.g. 10000")); }
            }));
        gap(c,12);
        Button allBtn=btn(t("✏️ সব তথ্য এক পেজে বসান","✏️ Fill all details on one page"),false);
        allBtn.setOnClickListener(v->go("editdetails"));
        c.addView(allBtn,lpW());
        gap(c,10);
        c.addView(tv(t("👣 হাঁটার Step নিজে নিজেই গোনা হবে — কোনো বাটন চাপতে হবে না। শুধু একবার ফোনের permission লাগতে পারে।",
                "👣 Walking steps count automatically — no button to press. Only a one-time phone permission may be needed."),12.5f,false,MUTED));
        gap(c,10);
        Button done=btn(t("✅ শুরু করুন","✅ Get Started"),true);
        done.setOnClickListener(v->{
            sp().edit().putBoolean("setup_done",true).apply();
            goRoot("home");
            handler.postDelayed(this::maybeAutoAskActivityPermission,600);
        });
        c.addView(done,lpW());
        gap(c,8);
        Button skip=btn(t("পরে বসাবো","Set up later"),false);
        skip.setOnClickListener(v->{
            sp().edit().putBoolean("setup_done",true).apply();
            goRoot("home");
            handler.postDelayed(this::maybeAutoAskActivityPermission,600);
        });
        c.addView(skip,lpW());
    }

    // ---------- UPDATE BOTTOM SHEET ----------
    boolean updateSheetShowing=false;
    Button sheetUpdateBtn,sheetDismissBtn,sheetCancelBtn;
    TextView sheetProgressLabel;
    long sheetDownloadToken=0;
    void maybeShowUpdateSheet(){ maybeShowUpdateSheet(false); }
    void maybeShowUpdateSheet(boolean explicitTap){
        if(updateSheetShowing) return;
        if(!splashDone) return; // afterSplash shows it immediately
        if(!resumed){
            // Check finished / notification tapped while paused or
            // stopped: show on the next resume, never in background.
            updatePopupDeferred=true;
            if(explicitTap) updatePopupExplicitDeferred=true;
            return;
        }
        String pending=UpdateChecker.pendingVersion(this);
        if(pending.isEmpty()) return;
        if(!UpdateChecker.isNewer(this,pending)){
            // Same/older version never pops up (e.g. just installed).
            UpdateChecker.clearPending(this);
            return;
        }
        // Automatic popup respects auto-check OFF / Stay ON; an explicit
        // notification tap is the user asking, so it bypasses that gate.
        if(!explicitTap&&!UpdateChecker.shouldShowPendingPopup(this)) return;
        showUpdateSheet(pending);
    }
    java.util.List<String> parseChangelog(String body){
        // ONLY the decoded MSC1 block, every item, no cap — the sheet
        // scrolls and numbers them serially (Bangla numerals in
        // Bangla mode). Readable release-body text never shows here.
        java.util.List<String> items=
                UpdateChecker.parseChangelogItems(body);
        if(items.isEmpty())
            items.add(t("নতুন version-এ উন্নতি ও সমস্যা ঠিক করা হয়েছে।",
                    "Improvements and fixes in the new version."));
        return items;
    }
    void showUpdateSheet(String version){
        updateSheetShowing=true;
        android.app.Dialog dialog=new android.app.Dialog(this,dialogStyle());
        LinearLayout sheet=col();
        sheet.setBackground(roundBg(CARD,BORDER,24));
        pad(sheet,20,18,20,18);
        TextView ver=tv(version.startsWith("v")||version.startsWith("V")?version:"v"+version,
                26,true,ACCENT2);
        ver.setGravity(Gravity.CENTER);
        sheet.addView(ver);
        gap(sheet,4);
        TextView head=tv("What Is New In This Version",17,true,TEXT);
        head.setGravity(Gravity.CENTER);
        sheet.addView(head);
        gap(sheet,14);
        // Scrollable changelog: buttons below stay reachable however
        // long the list / large the text.
        ScrollView changelogScroll=new ScrollView(this);
        changelogScroll.setVerticalScrollBarEnabled(true);
        changelogScroll.setScrollbarFadingEnabled(false);
        LinearLayout changelogBox=col();
        java.util.List<String> items=parseChangelog(sp().getString("pending_changelog",""));
        for(int i=0;i<items.size();i++){
            LinearLayout line=row();
            LinearLayout.LayoutParams p=lpW(); p.bottomMargin=dp(8);
            line.setLayoutParams(p);
            int serialW=dp(30+Math.max(0,
                    String.valueOf(items.size()).length()-2)*11);
            line.addView(tv(bnNum(String.valueOf(i+1))+".",14,true,ACCENT2),new LinearLayout.LayoutParams(serialW,-2));
            line.addView(tv(items.get(i),14,false,TEXT),new LinearLayout.LayoutParams(0,-2,1f));
            changelogBox.addView(line);
        }
        changelogScroll.addView(changelogBox);
        int maxChangelogH=(int)(getResources().getDisplayMetrics().heightPixels*0.42f);
        sheet.addView(changelogScroll,new LinearLayout.LayoutParams(-1,maxChangelogH));
        // download progress (hidden until Update tapped)
        LinearLayout progressBox=col();
        progressBox.setVisibility(View.GONE);
        gap(sheet,6);
        TextView progressLabel=tv("",13,true,TEXT);
        progressBox.addView(progressLabel);
        gap(progressBox,6);
        android.widget.ProgressBar bar=new android.widget.ProgressBar(
                this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        progressBox.addView(bar,lpW());
        sheet.addView(progressBox);
        gap(sheet,14);
        LinearLayout btnRow=row();
        // বাতিল/Cancel (never "Later"): closes the sheet only. The
        // pending version is kept, so the popup returns on the next
        // open/resume until the user updates.
        Button dismiss=btn(t("বাতিল","Cancel"),false);
        dismiss.setOnClickListener(v->dialog.dismiss());
        btnRow.addView(dismiss,new LinearLayout.LayoutParams(0,-2,1f));
        gapH(btnRow,10);
        Button update=btn(t("⬇️ Update করুন","⬇️ Update"),true);
        btnRow.addView(update,new LinearLayout.LayoutParams(0,-2,1f));
        sheet.addView(btnRow,lpW());
        sheetUpdateBtn=update; sheetDismissBtn=dismiss; sheetProgressLabel=progressLabel;
        Button cancelDl=btn(t("Download বাতিল করুন","Cancel download"),false);
        sheetCancelBtn=cancelDl;
        cancelDl.setVisibility(View.GONE);
        gap(sheet,8);
        sheet.addView(cancelDl,lpW());
        cancelDl.setOnClickListener(v->{
            UpdateChecker.cancelDownload(this,sheetDownloadToken);
            cancelDl.setVisibility(View.GONE);
            update.setEnabled(true); dismiss.setEnabled(true);
            dialog.setCancelable(true);
            progressLabel.setText(t("Download বাতিল করা হয়েছে।","Download cancelled."));
        });
        update.setOnClickListener(v->{
            if(!UpdateChecker.canRequestPackageInstalls(this)){
                new AlertDialog.Builder(this,dialogStyle())
                    .setTitle(t("Install-এর অনুমতি লাগবে","Install permission needed"))
                    .setMessage(t("Update install করতে ফোনের Settings-এ এই অ্যাপকে \"Unknown apps install\" অনুমতি দিতে হবে। Settings খুলে অনুমতি দিয়ে ফিরে এসে আবার Update চাপুন।",
                            "To install the update, allow this app to install unknown apps in Settings, then tap Update again."))
                    .setPositiveButton(t("Settings খুলুন","Open Settings"),(d,w)->{
                        try{ startActivity(UpdateChecker.installPermissionIntent(this)); }
                        catch(Exception e){
                            try{ startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)); }
                            catch(Exception ignored){}
                        }
                    })
                    .setNegativeButton(t("বাতিল","Cancel"),null).show();
                return;
            }
            String apkUrl=sp().getString("pending_apk_url","");
            if(apkUrl.isEmpty()){
                Toast.makeText(this,t("এই Release-এ APK ফাইল পাওয়া যায়নি।",
                        "No APK file in this release."),Toast.LENGTH_LONG).show();
                return;
            }
            long token=UpdateChecker.beginDownload(this);
            if(token==0){
                Toast.makeText(this,t("Download ইতিমধ্যে চলছে।","A download is already running."),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            sheetDownloadToken=token;
            update.setEnabled(false); dismiss.setEnabled(false);
            cancelDl.setVisibility(View.VISIBLE);
            dialog.setCancelable(false); // Back won't strand a running download
            progressBox.setVisibility(View.VISIBLE);
            downloadAndInstall(apkUrl,token,bar,progressLabel,dialog,update,dismiss,cancelDl);
        });
        dialog.setContentView(sheet);
        dialog.setOnDismissListener(d->{
            updateSheetShowing=false;
            sheetUpdateBtn=null; sheetDismissBtn=null; sheetCancelBtn=null;
            sheetProgressLabel=null;
            if(permAskDeferred){
                permAskDeferred=false;
                handler.postDelayed(
                        this::maybeAutoAskActivityPermission,400);
            }
        });
        android.view.Window win=dialog.getWindow();
        if(win!=null){
            win.setGravity(Gravity.BOTTOM);
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        dialog.show();
    }
    void downloadAndInstall(String apkUrl,long token,android.widget.ProgressBar bar,
                            TextView label,android.app.Dialog dialog,
                            Button update,Button dismiss,Button cancelDl){
        new Thread(()->{
            // Per-token file: a cancelled thread can never clobber a retry.
            java.io.File out=new java.io.File(getCacheDir(),"update-"+token+".apk");
            // Clean stale partials from earlier taps/versions.
            try{
                java.io.File[] olds=getCacheDir().listFiles(
                        (d,n)->n.startsWith("update-")&&n.endsWith(".apk"));
                if(olds!=null) for(java.io.File f:olds)
                    if(!f.getName().equals(out.getName())) f.delete();
            }catch(Exception ignored){}
            long expectedSize=sp().getLong("pending_apk_size",0);
            String expectedDigest=sp().getString("pending_apk_digest","");
            if(expectedDigest==null) expectedDigest="";
            if(expectedDigest.startsWith("sha256:"))
                expectedDigest=expectedDigest.substring(7);
            String verifyError=null;
            // Two fresh passes: if the downloaded file turns out corrupt
            // (bad size/hash/ZIP magic, or PackageManager cannot parse it),
            // delete it and download once more from scratch — a resumed
            // partial must never be the reason an update fails forever.
            for(int pass=0;pass<2;pass++){
                Exception failure=null;
                // Up to 6 attempts, resuming with Range from bytes already
                // on disk, so a dropped mobile connection continues instead
                // of restarting. Short read timeout = stall detected ~15 s.
                for(int attempt=1;attempt<=6;attempt++){
                    java.net.HttpURLConnection con=null;
                    try{
                        long have=out.exists()?out.length():0;
                        if(expectedSize>0&&have>expectedSize){
                            out.delete(); have=0; // stale/oversized partial
                        }
                        con=(java.net.HttpURLConnection)
                                new java.net.URL(apkUrl).openConnection();
                        if(!UpdateChecker.registerDownloadConnection(token,con)) return;
                        con.setConnectTimeout(15000); con.setReadTimeout(15000);
                        con.setUseCaches(false);
                        con.setRequestProperty("User-Agent",
                                "MyStepCounter/"+UpdateChecker.currentVersion(this));
                        con.setRequestProperty("Accept-Encoding","identity");
                        con.setInstanceFollowRedirects(true);
                        if(have>0) con.setRequestProperty("Range","bytes="+have+"-");
                        int code=con.getResponseCode();
                        long total=-1; boolean append=false;
                        if(code==206){ // partial: server honoured Range
                            // Validate Content-Range START equals bytes we
                            // already have. Appending a body that starts
                            // anywhere else silently corrupts the APK —
                            // that was a real failure mode (download showed
                            // 100%, verify said "invalid/corrupt").
                            String cr=con.getHeaderField("Content-Range");
                            long start=-1;
                            if(cr!=null){
                                try{
                                    String range=cr.trim();
                                    int sp=range.indexOf(' ');
                                    if(sp>=0) range=range.substring(sp+1);
                                    int dash=range.indexOf('-');
                                    int slash=range.lastIndexOf('/');
                                    start=Long.parseLong(range.substring(0,dash).trim());
                                    String tot=range.substring(slash+1).trim();
                                    if(!tot.equals("*")) total=Long.parseLong(tot);
                                }catch(Exception ignored){ start=-1; }
                            }
                            if(start!=have){
                                out.delete();
                                throw new Exception("range mismatch start="
                                        +start+" have="+have);
                            }
                            append=true;
                            if(total<0&&con.getContentLengthLong()>0)
                                total=have+con.getContentLengthLong();
                        }else if(code==200){ // full body (Range ignored)
                            have=0; total=con.getContentLengthLong();
                        }else if(code==416){ // already have everything
                            total=have;
                        }else throw new Exception("HTTP "+code);
                        if(code!=416){
                            long done=have; int lastPct=-1;
                            try(java.io.InputStream in=con.getInputStream();
                                java.io.FileOutputStream fos=
                                        new java.io.FileOutputStream(out,append)){
                                byte[] buf=new byte[16384]; int n;
                                while((n=in.read(buf))!=-1){
                                    if(n==0) continue;
                                    if(!UpdateChecker.isDownloadCurrent(token))
                                        throw new Exception("cancelled");
                                    fos.write(buf,0,n); done+=n;
                                    int pct=total>0?(int)Math.min(100,done*100/total):-1;
                                    if(pct!=lastPct){
                                        lastPct=pct;
                                        final long d=done; final long tot=total;
                                        final int p=pct; final int att=attempt;
                                        handler.post(()->{
                                            if(!UpdateChecker.isDownloadCurrent(token)) return;
                                            String retry=att>1?t(" (আবার চেষ্টা "," (retry ")
                                                    +att+")":"";
                                            if(tot>0){
                                                bar.setProgress(p);
                                                label.setText(t("Download হচ্ছে… ",
                                                        "Downloading… ")+p+"%"+retry);
                                            }else{
                                                label.setText(t("Download হচ্ছে… ",
                                                        "Downloading… ")+(d/1024)+" KB"+retry);
                                            }
                                        });
                                    }
                                }
                                fos.flush();
                                try{ fos.getFD().sync(); }catch(Exception ignored){}
                            }
                        }
                        if(!UpdateChecker.isDownloadCurrent(token)) return;
                        if(total>0&&out.length()!=total)
                            throw new Exception("incomplete "+out.length()+"/"+total);
                        if(out.length()==0) throw new Exception("empty file");
                        failure=null;
                        break; // downloaded completely
                    }catch(Exception e){
                        failure=e;
                        if(!UpdateChecker.isDownloadCurrent(token)) return;
                        if(attempt<6){
                            final int att=attempt+1;
                            handler.post(()->{
                                if(!UpdateChecker.isDownloadCurrent(token)) return;
                                label.setText(t("Connection বিচ্ছিন্ন — আবার চেষ্টা হচ্ছে (",
                                        "Connection lost — retrying (")+att+")…");
                            });
                            try{ Thread.sleep(2000L*attempt); }
                            catch(InterruptedException ie){ return; }
                            if(!UpdateChecker.isDownloadCurrent(token)) return;
                        }
                    }finally{
                        if(con!=null) con.disconnect();
                    }
                }
                if(failure!=null){
                    // finishDownload on UI thread AFTER result UI (see v1.7
                    // freeze fix): never invalidate token before runnable.
                    handler.post(()->{
                        if(!UpdateChecker.isDownloadCurrent(token)) return;
                        UpdateChecker.finishDownload(this,token);
                        label.setText(t("❌ Download হয়নি। Internet দেখে আবার Update চাপুন।",
                                "❌ Download failed. Check internet and tap Update again."));
                        update.setEnabled(true); dismiss.setEnabled(true);
                        cancelDl.setVisibility(View.GONE); dialog.setCancelable(true);
                    });
                    return;
                }
                // Verify on this background thread (hashing + parsing).
                handler.post(()->{
                    if(UpdateChecker.isDownloadCurrent(token))
                        label.setText(t("যাচাই করা হচ্ছে…","Verifying…"));
                });
                verifyError=verifyDownloadedApk(out,expectedSize,expectedDigest);
                if(verifyError==null) break; // good file
                if(!isCorruptError(verifyError)||pass==1) break;
                // Corrupt download: delete and fetch fresh once, no Range.
                out.delete();
                handler.post(()->{
                    if(!UpdateChecker.isDownloadCurrent(token)) return;
                    bar.setProgress(0);
                    label.setText(t("ফাইলটি নষ্ট এসেছে — নতুন করে download হচ্ছে…",
                            "The file arrived corrupt — downloading fresh…"));
                });
                if(!UpdateChecker.isDownloadCurrent(token)) return;
            }
            final String error=verifyError;
            handler.post(()->{
                if(!UpdateChecker.isDownloadCurrent(token)) return;
                if(error!=null){
                    UpdateChecker.finishDownload(this,token);
                    out.delete(); // never keep a bad file for the next tap
                    label.setText("❌ "+stripErrorKind(error));
                    update.setEnabled(true); dismiss.setEnabled(true);
                    cancelDl.setVisibility(View.GONE); dialog.setCancelable(true);
                    Toast.makeText(this,stripErrorKind(error),Toast.LENGTH_LONG).show();
                    return;
                }
                if(!UpdateChecker.beginInstall(this,token)) return;
                label.setText(t("✅ যাচাই ঠিক আছে। Install হচ্ছে…",
                        "✅ Verified. Installing…"));
                cancelDl.setVisibility(View.GONE); dialog.setCancelable(true);
                dismiss.setEnabled(true);
                if(!installApk(out)){
                    UpdateChecker.resetAfterInstallResult(this,0);
                    update.setEnabled(true);
                    label.setText(t("Install শুরু করা যায়নি — আবার Update চাপুন।",
                            "Install could not start — tap Update to retry."));
                }
            });
        }).start();
    }
    // Error kinds are prefixed so the caller knows whether a fresh
    // re-download could help (corrupt) or not (wrong app/version/signature).
    static boolean isCorruptError(String e){
        return e!=null&&e.startsWith("CORRUPT:");
    }
    static String stripErrorKind(String e){
        if(e==null) return null;
        int i=e.indexOf(':');
        return i>=0?e.substring(i+1):e;
    }
    /** Full check: size, SHA-256 (when GitHub gave one), ZIP magic, then
     *  package identity / newer version / same signature. Returns a
     *  kind-prefixed error, or null if safe to install. */
    String verifyDownloadedApk(java.io.File file,long expectedSize,
                               String expectedDigest){
        try{
            if(!file.exists()||file.length()==0)
                return "CORRUPT:"+t("ফাইলটি খালি এসেছে। Install করা হবে না।",
                        "The downloaded file is empty. Not installing.");
            if(expectedSize>0&&file.length()!=expectedSize)
                return "CORRUPT:"+t("ফাইলটি অসম্পূর্ণ এসেছে ("+file.length()
                        +" / "+expectedSize+" byte)। Install করা হবে না।",
                        "The file is incomplete ("+file.length()+" / "
                        +expectedSize+" bytes). Not installing.");
            // ZIP/APK magic "PK\x03\x04" — catches HTML error pages etc.
            try(java.io.FileInputStream in=new java.io.FileInputStream(file)){
                byte[] magic=new byte[4];
                if(in.read(magic)!=4||magic[0]!='P'||magic[1]!='K'
                        ||magic[2]!=3||magic[3]!=4)
                    return "CORRUPT:"+t("Download করা ফাইলটি অ্যাপের ফাইল নয় (নষ্ট এসেছে)। Install করা হবে না।",
                            "The downloaded file is not an app file (corrupt). Not installing.");
            }
            if(expectedDigest!=null&&!expectedDigest.isEmpty()){
                java.security.MessageDigest md=
                        java.security.MessageDigest.getInstance("SHA-256");
                try(java.io.FileInputStream in=new java.io.FileInputStream(file)){
                    byte[] buf=new byte[16384]; int n;
                    while((n=in.read(buf))!=-1) md.update(buf,0,n);
                }
                StringBuilder hex=new StringBuilder();
                for(byte b:md.digest()) hex.append(String.format("%02x",b));
                if(!hex.toString().equalsIgnoreCase(expectedDigest))
                    return "CORRUPT:"+t("ফাইলটি নষ্ট এসেছে (hash মেলেনি)। Install করা হবে না।",
                            "The file is corrupt (hash mismatch). Not installing.");
            }
            // Let the system package parser read the cache file.
            try{ file.setReadable(true,false); }catch(Exception ignored){}
            String err=verifyApk(file);
            if(err==null) return null;
            return err; // already kind-prefixed by verifyApk
        }catch(Exception e){
            return "CORRUPT:"+t("ফাইল যাচাই করা যায়নি। Install করা হবে না।",
                    "Could not verify the file. Not installing.");
        }
    }
    /** Returns kind-prefixed Bangla/English error, or null if safe. */
    String verifyApk(java.io.File file){
        try{
            int sigFlag=Build.VERSION.SDK_INT>=28
                    ?android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                    :android.content.pm.PackageManager.GET_SIGNATURES;
            android.content.pm.PackageInfo archive=null;
            // Android 13+ typed flags first, then the legacy int overload,
            // then a plain parse — a parser quirk with one flag set must
            // not brand a good file "corrupt".
            if(Build.VERSION.SDK_INT>=33){
                try{
                    archive=getPackageManager().getPackageArchiveInfo(
                            file.getAbsolutePath(),
                            android.content.pm.PackageManager.PackageInfoFlags
                                    .of(sigFlag));
                }catch(Exception ignored){}
            }
            if(archive==null){
                try{
                    archive=getPackageManager()
                            .getPackageArchiveInfo(file.getAbsolutePath(),sigFlag);
                }catch(Exception ignored){}
            }
            boolean parsedWithoutSig=false;
            if(archive==null){
                try{
                    archive=getPackageManager()
                            .getPackageArchiveInfo(file.getAbsolutePath(),0);
                    parsedWithoutSig=archive!=null;
                }catch(Exception ignored){}
            }
            if(archive==null)
                return "CORRUPT:"+t("ফাইলটি ঠিক নেই (নষ্ট বা অসম্পূর্ণ)। Install করা হবে না।",
                        "The file is invalid/corrupt. Not installing.");
            if(!getPackageName().equals(archive.packageName))
                return "OTHER:"+t("এটি অন্য অ্যাপের ফাইল। Install করা হবে না।",
                        "This file is for a different app. Not installing.");
            android.content.pm.PackageInfo installed=getPackageManager()
                    .getPackageInfo(getPackageName(),sigFlag);
            long newCode=Build.VERSION.SDK_INT>=28?archive.getLongVersionCode():archive.versionCode;
            long curCode=Build.VERSION.SDK_INT>=28?installed.getLongVersionCode():installed.versionCode;
            if(newCode<=curCode)
                return "OTHER:"+t("এই version নতুন নয়। Install করা হবে না।",
                        "This version is not newer. Not installing.");
            if(parsedWithoutSig)
                return "CORRUPT:"+t("ফাইলটির Signature পড়া যায়নি। Install করা হবে না।",
                        "Could not read the file signature. Not installing.");
            java.security.MessageDigest md=java.security.MessageDigest.getInstance("SHA-256");
            java.util.Set<String> newSigs=new java.util.HashSet<>();
            java.util.Set<String> curSigs=new java.util.HashSet<>();
            if(Build.VERSION.SDK_INT>=28){
                if(archive.signingInfo!=null)
                    for(android.content.pm.Signature sig:archive.signingInfo.getApkContentsSigners())
                        newSigs.add(android.util.Base64.encodeToString(
                                md.digest(sig.toByteArray()),android.util.Base64.NO_WRAP));
                if(installed.signingInfo!=null)
                    for(android.content.pm.Signature sig:installed.signingInfo.getApkContentsSigners())
                        curSigs.add(android.util.Base64.encodeToString(
                                md.digest(sig.toByteArray()),android.util.Base64.NO_WRAP));
            }else{
                if(archive.signatures!=null)
                    for(android.content.pm.Signature sig:archive.signatures)
                        newSigs.add(android.util.Base64.encodeToString(
                                md.digest(sig.toByteArray()),android.util.Base64.NO_WRAP));
                if(installed.signatures!=null)
                    for(android.content.pm.Signature sig:installed.signatures)
                        curSigs.add(android.util.Base64.encodeToString(
                                md.digest(sig.toByteArray()),android.util.Base64.NO_WRAP));
            }
            if(newSigs.isEmpty()||!newSigs.equals(curSigs))
                return "OTHER:"+t("ফাইলটির Signature মিলছে না — নিরাপদ নয়। Install করা হবে না।",
                        "Signature does not match — not safe. Not installing.");
            return null;
        }catch(Exception e){
            return "CORRUPT:"+t("ফাইল যাচাই করা যায়নি। Install করা হবে না।",
                    "Could not verify the file. Not installing.");
        }
    }
    boolean installApk(java.io.File file){
        try{
            android.content.pm.PackageInstaller installer=
                    getPackageManager().getPackageInstaller();
            android.content.pm.PackageInstaller.SessionParams params=
                    new android.content.pm.PackageInstaller.SessionParams(
                            android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(getPackageName());
            int sessionId=installer.createSession(params);
            android.content.pm.PackageInstaller.Session session=
                    installer.openSession(sessionId);
            boolean committed=false;
            try{
            try(java.io.InputStream in=new java.io.FileInputStream(file);
                java.io.OutputStream out=session.openWrite("update.apk",0,file.length())){
                byte[] buf=new byte[16384]; int n;
                while((n=in.read(buf))>0) out.write(buf,0,n);
                session.fsync(out);
            }
            Intent intent=new Intent(this,InstallReceiver.class);
            android.app.PendingIntent pi=android.app.PendingIntent.getBroadcast(
                    this,sessionId,intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                            |android.app.PendingIntent.FLAG_MUTABLE);
            session.commit(pi.getIntentSender());
            committed=true;
            UpdateChecker.markInstallPending(this);
            return true;
            }finally{
                try{ if(!committed) session.abandon(); }catch(Exception ignored){}
                try{ session.close(); }catch(Exception ignored){}
            }
        }catch(Exception e){
            Toast.makeText(this,t("Install শুরু করা যায়নি: ","Could not start install: ")
                    +e.getMessage(),Toast.LENGTH_LONG).show();
            return false;
        }
    }

}
