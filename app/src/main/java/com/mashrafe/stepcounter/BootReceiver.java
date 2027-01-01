package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Restart counting after boot and after an app update, and re-arm
 * wall-clock reminders after timezone/clock changes.
 *
 * last_raw is deliberately NOT cleared on boot: StepService detects
 * the hardware counter reset (raw < last_raw / elapsed time went
 * backwards) and credits the steps taken since boot. Clearing it
 * here used to throw those steps away. Steps taken while counting
 * was paused/disabled/unpermitted are still excluded via
 * baseline_pending / perm_missing_seen.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        String action=i==null?null:i.getAction();
        if(action==null) return;
        boolean boot=Intent.ACTION_BOOT_COMPLETED.equals(action)
                ||"android.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean replaced=Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        boolean clock=Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                ||Intent.ACTION_TIME_CHANGED.equals(action)
                ||Intent.ACTION_DATE_CHANGED.equals(action);
        if(boot||replaced){
            try{ Prefs.clearCadence(c); }catch(Exception ignored){}
            if(Prefs.paused(c)||!Prefs.isCountingEnabled(c)){
                // Paused/disabled across the restart: re-baseline on the
                // next reading so off-period steps are not added later.
                try{
                    Prefs.sp(c).edit().putBoolean("baseline_pending",true).apply();
                }catch(Exception ignored){}
            }
            // Automatic counting: restart by itself if enabled and the
            // permission is still granted; otherwise no service and no
            // live notification. BOOT_COMPLETED and MY_PACKAGE_REPLACED
            // are both exempt from background FGS-start restrictions.
            // The hardware counter kept counting across an app update,
            // and StepService distributes that gap across its window.
            try{ StepService.startIfEnabled(c); }catch(Exception ignored){}
            try{ StepService.scheduleSessionWake(c); }catch(Exception ignored){}
            try{ StepWidget.updateAllNow(c); }catch(Exception ignored){}
            try{ Reminders.scheduleAll(c); }catch(Exception ignored){}
            try{ UpdateChecker.scheduleBackground(c); }catch(Exception ignored){}
            try{ BackupUtil.rescheduleAfterBoot(c); }catch(Exception ignored){}
        }else if(clock){
            // Reminders fire at local wall-clock times: re-arm them in
            // the new timezone/clock. Never touch last_raw/baseline —
            // step attribution uses elapsed-time gaps, so a clock jump
            // must not lose or duplicate steps. Starting the FGS from
            // here may be refused in the background (not an exempt
            // broadcast); that is caught inside and counting simply
            // continues/restarts on next app open or boot. If the
            // service is already running its own receiver also fires.
            try{ Reminders.scheduleAll(c); }catch(Exception ignored){}
            try{ StepWidget.updateAllNow(c); }catch(Exception ignored){}
            try{ StepService.scheduleSessionWake(c); }catch(Exception ignored){}
            try{ StepService.refreshNotification(c); }catch(Exception ignored){}
            // Daily 9:00 pm Asia/Dhaka backup: re-arm after clock change.
            try{ BackupUtil.schedule(c); }catch(Exception ignored){}
        }
    }
}
