package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Lock-screen / notification controls for an active run/walk session,
 *  plus the session wake alarm entry point.
 *
 *  Pause/resume use StepService's shared accounting helpers, so a
 *  notification pause followed by an in-app resume (or vice versa)
 *  produces exactly the same _pause_cum / _paused_steps / _paused_ms
 *  state as doing both in the app. A manual pause here also clears
 *  the auto-pause mark, so walking again never auto-resumes a session
 *  the user deliberately paused. */
public class RunActionReceiver extends BroadcastReceiver {
    public static final String ACTION_PAUSE=
            "com.mashrafe.stepcounter.PAUSE_SESSION";
    public static final String ACTION_RESUME=
            "com.mashrafe.stepcounter.RESUME_SESSION";

    @Override public void onReceive(Context c,Intent i){
        String action=i==null?null:i.getAction();
        if(action==null) return;
        if(StepService.ACTION_SESSION_WAKE.equals(action)){
            StepService.handleSessionWake(c);
            return;
        }
        if(!ACTION_PAUSE.equals(action)&&!ACTION_RESUME.equals(action)) return;
        String kind=StepService.activeSessionKind(c);
        if(kind!=null){
            if(ACTION_PAUSE.equals(action))
                StepService.pauseSessionAccounting(c,kind,false);
            else
                StepService.resumeSessionAccounting(c,kind);
        }
        // Re-sync GPS (pause removes updates, resume re-adds them if
        // GPS is on) and refresh the live notification/action label.
        // Notification-action taps are exempt from background
        // FGS-start restrictions.
        StepService.onSessionChanged(c);
    }
}
