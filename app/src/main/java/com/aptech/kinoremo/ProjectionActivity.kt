package com.aptech.kinoremo

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/** Invisible activity that shows the system "start screen capture" consent dialog. */
class ProjectionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            // Accessibility will auto-tap "Start now" / "Mulai" on the system dialog
            try { RemoteService.instance?.scheduleProjectionAutoAccept() } catch (_: Exception) {}
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), 1)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val stillRequested = CloudBridge.shouldAcceptProjection()
        if (resultCode == RESULT_OK && data != null && stillRequested) {
            CaptureService.start(this, resultCode, data)
        } else {
            CloudBridge.onProjectionDenied()
            if (stillRequested) {
                RemoteService.instance?.notifyAll("err", "Screen capture was denied on the phone")
            }
        }
        finish()
    }
}
