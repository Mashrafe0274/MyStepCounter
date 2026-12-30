package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Runs auto-backup in background (app need not be open), then reschedules. */
public class AutoBackupReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx,Intent intent){
        final PendingResult pr=goAsync();
        new Thread(()->{
            try{ BackupUtil.writeAutoBackup(ctx); }
            catch(Exception ignored){}
            BackupUtil.schedule(ctx);
            pr.finish();
        }).start();
    }
}
