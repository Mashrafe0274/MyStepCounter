package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/** Lock-screen / notification controls for an active run/walk session. */
public class RunActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        String action=i.getAction();
        if(action==null) return;
        SharedPreferences sp=Prefs.sp(c);
        for(String kind:new String[]{"run","walk"}){
            long start=sp.getLong(kind+"_start_ts",0);
            if(start<=0) continue;
            if(action.equals("com.mashrafe.stepcounter.PAUSE_SESSION")){
                if(sp.getLong(kind+"_pause_start",0)<=0)
                    sp.edit().putLong(kind+"_pause_start",System.currentTimeMillis()).apply();
            }else if(action.equals("com.mashrafe.stepcounter.RESUME_SESSION")){
                long pauseStart=sp.getLong(kind+"_pause_start",0);
                if(pauseStart>0){
                    long paused=sp.getLong(kind+"_paused_ms",0)
                            +(System.currentTimeMillis()-pauseStart);
                    sp.edit().putLong(kind+"_paused_ms",paused)
                            .remove(kind+"_pause_start").apply();
                }
            }
        }
        StepService.refreshNotification(c);
    }
}
