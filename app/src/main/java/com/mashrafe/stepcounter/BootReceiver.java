package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())
                || "android.intent.action.QUICKBOOT_POWERON".equals(i.getAction())){
            // hardware counter resets on reboot; clear baseline so first reading re-baselines
            Prefs.sp(c).edit().putLong("last_raw",-1).apply();
            try{ StepService.start(c); }catch(Exception ignored){}
            StepWidget.updateAll(c);
            Reminders.scheduleAll(c);
            UpdateChecker.scheduleBackground(c);
        }
    }
}
