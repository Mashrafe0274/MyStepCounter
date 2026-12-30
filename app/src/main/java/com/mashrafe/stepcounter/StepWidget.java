package com.mashrafe.stepcounter;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.RemoteViews;

import java.util.Locale;

/**
 * Home-screen widget: today's steps, goal, progress and distance.
 *
 * Throttling lives here, based on the widget's own last update — the
 * step service must simply call updateAll() on every step batch.
 * (Previously the service gated the call on its notification
 * timestamp, which it had just refreshed, so the widget almost never
 * updated while walking.)
 *
 * updateAll()   throttled: at most one redraw per MIN_INTERVAL_MS,
 *               with a guaranteed trailing redraw so the final step
 *               count is shown even if walking stops mid-interval.
 *               Redraws immediately when the day or goal changes.
 * updateAllNow() forced redraw for explicit user actions (goal/unit
 *               change, backup restore, boot, midnight).
 */
public class StepWidget extends AppWidgetProvider {
    /** Prompt while walking, without redrawing on every single step. */
    public static final long MIN_INTERVAL_MS=15_000L;

    private static final Handler handler=new Handler(Looper.getMainLooper());
    private static long lastUpdateAt=0;
    private static String lastSignature=null;
    private static boolean trailingScheduled=false;
    private static Context appContext=null;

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
            appContext=app;
            long wait=MIN_INTERVAL_MS-(now-lastUpdateAt);
            if(lastUpdateAt!=0&&wait>0&&!dayOrGoalChanged(app)){
                if(!trailingScheduled){
                    trailingScheduled=true;
                    handler.postDelayed(()->{
                        synchronized(StepWidget.class){ trailingScheduled=false; }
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
        synchronized(StepWidget.class){
            appContext=app;
            trailingScheduled=false;
        }
        handler.removeCallbacksAndMessages(null);
        try{
            AppWidgetManager mgr=AppWidgetManager.getInstance(app);
            int[] ids=mgr.getAppWidgetIds(new ComponentName(app,StepWidget.class));
            if(ids.length==0) return; // no widget placed; nothing to do
            RemoteViews rv=build(app);
            for(int id:ids) mgr.updateAppWidget(id,rv);
            synchronized(StepWidget.class){
                lastUpdateAt=System.currentTimeMillis();
                lastSignature=signature(app);
            }
        }catch(Exception ignored){}
    }

    private static boolean dayOrGoalChanged(Context c){
        String sig=signature(c);
        // Signature is date|goal|steps|distance; a new day or a goal
        // change must show at once, not after the throttle interval.
        if(lastSignature==null) return true;
        String[] now=sig.split("\\|"), last=lastSignature.split("\\|");
        return !now[0].equals(last[0])||!now[1].equals(last[1]);
    }
    private static String signature(Context c){
        int steps=Db.get(c).day(Db.today()).steps;
        return Db.today()+"|"+Prefs.goal(c)+"|"+steps
                +"|"+Prefs.formatDistance(c,steps);
    }

    static RemoteViews build(Context c){
        int steps=Db.get(c).day(Db.today()).steps;
        int goal=Prefs.goal(c);
        int pct=goal>0?steps*100/goal:0;
        RemoteViews rv=new RemoteViews(c.getPackageName(),R.layout.widget_steps);
        rv.setTextViewText(R.id.widget_steps,fmt(steps)+" Steps");
        rv.setTextViewText(R.id.widget_goal,goal>0
                ?"Goal: "+fmt(goal)+" • "+pct+"%"
                :(Prefs.bn(c)?"Goal বসানো হয়নি":"Goal not set"));
        rv.setTextViewText(R.id.widget_distance,"📍 "+Prefs.formatDistance(c,steps));
        rv.setProgressBar(R.id.widget_progress,100,Math.min(100,pct),false);
        Intent i=new Intent(c,MainActivity.class);
        rv.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(c,1,i,
                        PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        return rv;
    }
    private static String fmt(int n){
        return String.format(Locale.US,"%,d",n);
    }
}
