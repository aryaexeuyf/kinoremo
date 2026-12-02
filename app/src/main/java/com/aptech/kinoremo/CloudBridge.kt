package com.aptech.kinoremo

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Display
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cloud presence + low-res JPEG preview + command channel via Firebase RTDB.
 * When web viewers are present, phone pushes preview frames so GitHub Pages
 * can show the screen without local URL.
 */
object CloudBridge {
    private const val TAG = "KinoRemoCloud"
    private val db by lazy {
        FirebaseDatabase.getInstance(
            "https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app"
        ).reference
    }

    private var appCtx: Context? = null
    private var prefs: Prefs? = null
    private val main = Handler(Looper.getMainLooper())
    private val capThread = HandlerThread("kino-cloud-cap").apply { start() }
    private val cap = Handler(capThread.looper)

    private val running = AtomicBoolean(false)
    private val streaming = AtomicBoolean(false)
    private var cmdListener: ValueEventListener? = null
    private var viewersListener: ValueEventListener? = null
    private var capturing = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        prefs = Prefs(ctx)
        if (prefs!!.cloudEnabled) start()
    }

    fun setEnabled(on: Boolean) {
        if (on) start() else stop()
    }

    fun forceUpdatePresence() {
        if (running.get()) pushPresence(null)
    }

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        Log.i(TAG, "CloudBridge started")
        pushPresence(null)
        listenCommands()
        listenViewers()
        scheduleHeartbeat()
    }

    private fun stop() {
        if (!running.compareAndSet(true, false)) return
        streaming.set(false)
        val pin = prefs?.pin ?: return
        cmdListener?.let { db.child("commands").child(pin).removeEventListener(it) }
        viewersListener?.let { db.child("viewers").child(pin).removeEventListener(it) }
        cmdListener = null
        viewersListener = null
        db.child("devices").child(pin).removeValue()
        Log.i(TAG, "CloudBridge stopped")
    }

    private fun scheduleHeartbeat() {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushPresence(null)
                main.postDelayed(this, 20_000)
            }
        }, 20_000)
    }

    private fun pushPresence(previewB64: String?) {
        val p = prefs ?: return
        val pin = p.pin
        val ips = Prefs.localIps()

        val info = mapOf(
            "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ip" to (ips.joinToString(", ").ifEmpty { "—" }),
            "battery" to "—",
            "lastSeen" to System.currentTimeMillis()
        )

        val data = hashMapOf<String, Any?>(
            "status" to if (streaming.get()) "streaming" else if (RemoteService.instance != null) "online" else "standby",
            "info" to info,
            "ts" to ServerValue.TIMESTAMP
        )
        if (previewB64 != null) data["preview"] = previewB64

        db.child("devices").child(pin).updateChildren(data)
            .addOnFailureListener { Log.w(TAG, "presence fail: ${it.message}") }
    }

    private fun listenCommands() {
        val pin = prefs?.pin ?: return
        val ref = db.child("commands").child(pin)
        cmdListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val map = snap.value as? Map<*, *> ?: return
                val action = map["action"] as? String ?: return
                val ts = (map["ts"] as? Number)?.toLong() ?: 0L
                if (System.currentTimeMillis() - ts > 12_000) return

                val svc = RemoteService.instance ?: return
                Log.i(TAG, "cmd: $action")

                when (action) {
                    "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    "power" -> {
                        if (Build.VERSION.SDK_INT >= 28) {
                            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                        } else {
                            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                        }
                    }
                    "tap" -> {
                        val x = (map["x"] as? Number)?.toInt() ?: return
                        val y = (map["y"] as? Number)?.toInt() ?: return
                        cloudTap(svc, x, y)
                    }
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "cmd cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(cmdListener!!)
    }

    /** Coordinates 0..10000 of screen width/height */
    private fun cloudTap(svc: AccessibilityService, x10000: Int, y10000: Int) {
        val ctx = appCtx ?: return
        val sz = DeviceInfo.screenSize(ctx)
        val px = x10000.coerceIn(0, 10000) * (sz.x - 1) / 10000f
        val py = y10000.coerceIn(0, 10000) * (sz.y - 1) / 10000f
        val path = Path().apply {
            moveTo(px, py)
            lineTo(px, py)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        svc.dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            null,
            null
        )
    }

    private fun listenViewers() {
        val pin = prefs?.pin ?: return
        val ref = db.child("viewers").child(pin)
        viewersListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val count = snap.childrenCount
                Log.i(TAG, "viewers: $count")
                if (count > 0) {
                    if (streaming.compareAndSet(false, true)) {
                        Log.i(TAG, "start cloud preview")
                        scheduleCapture()
                    }
                } else {
                    streaming.set(false)
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(viewersListener!!)
    }

    private fun scheduleCapture() {
        cap.post {
            if (!streaming.get() || !running.get()) return@post
            captureOnce()
        }
    }

    private fun captureOnce() {
        if (capturing) return
        val svc = RemoteService.instance
        if (svc == null || Build.VERSION.SDK_INT < 30) {
            // No screenshot API – still keep presence
            pushPresence(null)
            if (streaming.get()) cap.postDelayed({ captureOnce() }, 1500)
            return
        }
        capturing = true
        try {
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                { r -> cap.post(r) },
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            val full = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hb.close()
                            hw?.recycle()
                            if (full != null) {
                                // Low-res for Firebase (max width ~360)
                                val tw = minOf(360, full.width)
                                val th = full.height * tw / full.width
                                val scaled = if (tw == full.width) full
                                else Bitmap.createScaledBitmap(full, tw, th, true)
                                val baos = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 40, baos)
                                if (scaled !== full) scaled.recycle()
                                full.recycle()
                                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                                // Keep under RTDB practical limits
                                if (b64.length < 900_000) pushPresence(b64)
                                else Log.w(TAG, "preview too large: ${b64.length}")
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "preview encode fail: ${e.message}")
                        } finally {
                            capturing = false
                            if (streaming.get() && running.get()) {
                                cap.postDelayed({ captureOnce() }, 800) // ~1.2 fps
                            }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        capturing = false
                        Log.w(TAG, "screenshot fail code=$errorCode")
                        if (streaming.get() && running.get()) {
                            cap.postDelayed({ captureOnce() }, 1500)
                        }
                    }
                }
            )
        } catch (e: Exception) {
            capturing = false
            Log.w(TAG, "takeScreenshot error: ${e.message}")
            if (streaming.get()) cap.postDelayed({ captureOnce() }, 2000)
        }
    }
}
