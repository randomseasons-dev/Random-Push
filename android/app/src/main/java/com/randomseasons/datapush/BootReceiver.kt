package com.randomseasons.datapush

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Start the receiver after a reboot (and after an app update). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == Watchdog.ACTION_RESTART) {
            PushService.start(ctx)
            Watchdog.schedule(ctx)
        }
    }
}
