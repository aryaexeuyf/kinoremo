package com.aptech.kinoremo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Optional auto-start helper after boot (user still needs Accessibility enabled). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.i("KinoRemo", "Boot completed – waiting for Accessibility service")
            // CloudBridge will be started when Accessibility service connects
        }
    }
}
