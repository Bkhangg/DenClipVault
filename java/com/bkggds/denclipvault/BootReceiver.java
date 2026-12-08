package com.bkggds.denclipvault;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the foreground monitor after a reboot when the user had it enabled. */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        ClipStore store = ClipStore.get(context);
        if (store.monitorEnabled()) {
            try {
                context.startForegroundService(new Intent(context, CaptureService.class));
            } catch (Throwable ignored) {
            }
        }
    }
}
