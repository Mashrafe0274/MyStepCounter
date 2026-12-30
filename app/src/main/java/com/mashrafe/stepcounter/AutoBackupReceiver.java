package com.mashrafe.stepcounter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Runs auto-backup in background (app need not be open), then reschedules.
 *
 * <p>Failure handling lives in {@link BackupUtil}: a failed write (e.g.
 * folder permission lost) records exponential backoff
 * (1h/6h/24h/3d/7d) plus an {@code auto_backup_needs_attention} flag for
 * the UI, and {@link BackupUtil#schedule(Context)} arms the retry at the
 * backed-off time — never a 1-minute wakeup loop. This receiver also
 * refuses to attempt a backup that is not due yet (stale/early alarm,
 * clock change), so even a mis-armed alarm cannot spin.
 *
 * <p>Reboot: alarms do not survive reboot. This receiver handles
 * BOOT_COMPLETED if it is ever given that intent-filter, but the manifest
 * currently registers it with no filter (exported=false), so the hook
 * still needed outside this file is one of:
 * <ul>
 *   <li>BootReceiver calls {@code BackupUtil.rescheduleAfterBoot(c)}, or</li>
 *   <li>manifest adds BOOT_COMPLETED + QUICKBOOT_POWERON to this receiver
 *       (and exported=true, like BootReceiver).</li>
 * </ul>
 */
public class AutoBackupReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            // Just re-arm; the alarm fires when the backup is actually due
            // (schedule() honours both the interval and failure backoff).
            BackupUtil.rescheduleAfterBoot(ctx);
            return;
        }
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                if (BackupUtil.isAutoBackupDue(ctx)) {
                    // writeAutoBackup records success/failure + backoff
                    // itself and never deletes the previous good backup
                    // on failure.
                    BackupUtil.writeAutoBackup(ctx);
                }
            } catch (Exception ignored) {
                // writeAutoBackup already recorded the failure state;
                // scheduling below must still happen.
            } finally {
                try { BackupUtil.schedule(ctx); } catch (Exception ignored) {}
                pr.finish();
            }
        }).start();
    }
}
