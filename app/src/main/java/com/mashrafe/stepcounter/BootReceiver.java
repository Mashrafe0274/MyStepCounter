package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())
                || "android.intent.action.QUICKBOOT_POWERON".equals(i.getAction())){
            // Hardware counter resets on reboot; clear baseline so the first
            // reading re-baselines instead of counting from zero.
            Prefs.sp(c).edit().putLong("last_raw",-1).apply();
            Prefs.clearCadence(c);
            // Restart counting ONLY if the user had it enabled and the
            // permission is still granted; otherwise no service and no live
            // notification after boot.
            StepService.startIfEnabled(c);
            StepWidget.updateAll(c);
            Reminders.scheduleAll(c);
            UpdateChecker.scheduleBackground(c);
        }
    }
}
