package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires about every 15 minutes for the background update check. */
public class UpdateAlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        if(UpdateChecker.autoCheckOn(c)) UpdateChecker.check(c,null);
    }
}
