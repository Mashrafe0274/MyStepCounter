package com.mashrafe.stepcounter;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Locale;

/**
 * Home-screen widget: today's steps, goal, progress and distance.
 *
 * No sample values: while the user has not set a goal the widget says
 * so and hides the progress bar; while height is unset the distance
 * row is hidden instead of showing a fake/placeholder distance.
 * (The initial layout still contains sample text until the first
 * update runs — onEnabled/onUpdate force that update immediately;
 * the layout file itself is outside this change's file list.)
 *
 * Throttling lives here, based on the widget's own last update — the
 * step service must simply call updateAll() on every step batch.
 * updateAll()   throttled: at most one redraw per MIN_INTERVAL_MS,
 *               with a guaranteed trailing redraw so the final step
 *               count is shown even if walking stops mid-interval.
 *               Redraws immediately when the day/goal/language changes.
 * updateAllNow() forced redraw for explicit user actions (goal/unit
 *               change, backup restore, boot, midnight, timezone).
 *
 * Theme: the widget keeps its dark-green brand background with light
 * text in both app themes — readable on any wallpaper, and the title
 * TextView in the layout has no id, so a light background could not
 * recolour it and would make it unreadable. A light variant needs a
 * layout/drawable change (title id + widget_bg_light).
 */
public class StepWidget extends AppWidgetProvider {
    /** Prompt while walking, without redrawing on every single step. */
    public static final long MIN_INTERVAL_MS=10_000L;

    private static final Handler handler=new Handler(Looper.getMainLooper());
    private static long lastUpdateAt=0;
    private static String lastSignature=null;
    private static boolean trailingScheduled=false;

    @Override public void onUpdate(Context c,AppWidgetManager mgr,int[] ids){
        updateAllNow(c);
    }
    @Override public void onEnabled(Context c){
        updateAllNow(c);
    }

    /** Throttled update — safe to call on every step batch. */
    public static void updateAll(Context c){
        final Context app=c.getApplicationContext();
        long now=System.currentTimeMillis();
        synchronized(StepWidget.class){
            long wait=MIN_INTERVAL_MS-(now-lastUpdateAt);
            if(lastUpdateAt!=0&&wait>0&&!signatureHeadChanged(app)){
                if(!trailingScheduled){
                    trailingScheduled=true;
                    handler.postDelayed(()->{
                        synchronized(StepWidget.class){
                            trailingScheduled=false;
                        }
                        updateAllNow(app);
                    },wait);
                }
                return;
            }
        }
        updateAllNow(app);
    }

    /** Immediate update, bypassing the throttle. */
    public static void updateAllNow(Context c){
        final Context app=c.getApplicationContext();
        synchronized(StepWidget.class){ trailingScheduled=false; }
        handler.removeCallbacksAndMessages(null);
        try{
            AppWidgetManager mgr=AppWidgetManager.getInstance(app);
            int[] ids=mgr.getAppWidgetIds(new ComponentName(app,StepWidget.class));
            synchronized(StepWidget.class){
                // Record the attempt even with no widget placed, so the
                // service does not IPC-check on every step batch.
                // Placing a widget later forces an update via onEnabled.
                lastUpdateAt=System.currentTimeMillis();
                lastSignature=signature(app);
            }
            if(ids.length==0) return;
            RemoteViews rv=build(app);
            for(int id:ids) mgr.updateAppWidget(id,rv);
        }catch(Exception ignored){}
    }

    /** Date/goal/language/unit changes must show at once, not after
     *  the throttle interval. Signature: date|goal|lang|unit|steps. */
    private static boolean signatureHeadChanged(Context c){
        if(lastSignature==null) return true;
        String[] now=signature(c).split("\\|");
        String[] last=lastSignature.split("\\|");
        if(now.length<4||last.length<4) return true;
        return !now[0].equals(last[0])||!now[1].equals(last[1])
                ||!now[2].equals(last[2])||!now[3].equals(last[3]);
    }
    private static String signature(Context c){
        int steps=0;
        try{ steps=Db.get(c).day(Db.today()).steps; }catch(Exception ignored){}
        return Db.today()+"|"+Prefs.goal(c)
                +"|"+(Prefs.bn(c)?"bn":"en")
                +"|"+(Prefs.mile(c)?"mile":"km")
                +"|"+steps;
    }

    static RemoteViews build(Context c){
        RemoteViews rv=new RemoteViews(c.getPackageName(),R.layout.widget_steps);
        try{
            int steps=Db.get(c).day(Db.today()).steps;
            int goal=Prefs.goal(c); // 0 while unset — never a sample goal
            boolean bn=Prefs.bn(c);
            rv.setTextViewText(R.id.widget_steps,fmt(steps)+" Steps");
            if(goal>0){
                int pct=steps*100/goal;
                rv.setTextViewText(R.id.widget_goal,
                        "Goal: "+fmt(goal)+" • "+pct+"%");
                rv.setViewVisibility(R.id.widget_progress,View.VISIBLE);
                rv.setProgressBar(R.id.widget_progress,100,
                        Math.min(100,pct),false);
            }else{
                rv.setTextViewText(R.id.widget_goal,
                        bn?"Goal বসানো হয়নি":"Goal not set");
                rv.setViewVisibility(R.id.widget_progress,View.GONE);
            }
            if(Prefs.hasDistanceEstimate(c)){
                rv.setViewVisibility(R.id.widget_distance,View.VISIBLE);
                rv.setTextViewText(R.id.widget_distance,
                        "📍 "+Prefs.formatDistance(c,steps));
            }else{
                // Height unset: no fake distance row.
                rv.setViewVisibility(R.id.widget_distance,View.GONE);
            }
        }catch(Exception ignored){
            // Corrupt prefs/db must not leave a stale sample goal up.
            try{
                rv.setTextViewText(R.id.widget_goal,
                        Prefs.bn(c)?"Goal বসানো হয়নি":"Goal not set");
                rv.setViewVisibility(R.id.widget_progress,View.GONE);
                rv.setViewVisibility(R.id.widget_distance,View.GONE);
            }catch(Exception ignored2){}
        }
        Intent i=new Intent(c,MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                |Intent.FLAG_ACTIVITY_SINGLE_TOP);
        rv.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(c,1,i,
                        PendingIntent.FLAG_UPDATE_CURRENT
                                |PendingIntent.FLAG_IMMUTABLE));
        return rv;
    }
    private static String fmt(int n){
        return String.format(Locale.US,"%,d",n);
    }
}
