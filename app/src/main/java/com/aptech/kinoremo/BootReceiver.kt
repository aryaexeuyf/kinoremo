package com.aptech.kinoremo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * After reboot: if Accessibility is still enabled by the system, CloudBridge
 * will attach when RemoteService connects. We only re-init prefs/cloud flag here.
 * (Android does not allow enabling Accessibility automatically without user action.)
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        Log.i("KinoRemo", "boot/replace — cloud standby until Accessibility binds")
        try {
            ExtraControl.init(context.applicationContext)
            ExtraControl.restoreLockIfNeeded()
            val prefs = Prefs(context)
            if (prefs.activated && prefs.cloudEnabled) {
                // Warm init; actual capture starts when service connects + web viewers appear
                CloudBridge.init(context.applicationContext)
            }
        } catch (e: Exception) {
            Log.w("KinoRemo", "boot init: ${e.message}")
        }
    }
}
