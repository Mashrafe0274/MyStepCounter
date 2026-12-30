package com.mashrafe.stepcounter;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public class StepWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c,AppWidgetManager mgr,int[] ids){
        for(int id:ids) mgr.updateAppWidget(id,build(c));
    }
    static RemoteViews build(Context c){
        int steps=Db.get(c).day(Db.today()).steps;
        int goal=Prefs.goal(c);
        int pct=goal>0?Math.min(100,steps*100/goal):0;
        RemoteViews rv=new RemoteViews(c.getPackageName(),R.layout.widget_steps);
        rv.setTextViewText(R.id.widget_steps,steps+" Steps");
        rv.setTextViewText(R.id.widget_goal,"Goal: "+goal+" • "+pct+"%");
        rv.setTextViewText(R.id.widget_distance,"📍 "+Prefs.formatDistance(c,steps));
        rv.setProgressBar(R.id.widget_progress,100,pct,false);
        Intent i=new Intent(c,MainActivity.class);
        rv.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(c,1,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        return rv;
    }
    public static void updateAll(Context c){
        try{
            AppWidgetManager mgr=AppWidgetManager.getInstance(c);
            int[] ids=mgr.getAppWidgetIds(new ComponentName(c,StepWidget.class));
            for(int id:ids) mgr.updateAppWidget(id,build(c));
        }catch(Exception ignored){}
    }
}
