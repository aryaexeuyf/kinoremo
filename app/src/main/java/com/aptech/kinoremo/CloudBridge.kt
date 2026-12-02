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
import android.os.PowerManager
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
 * Cloud-only control + low-res preview via Firebase RTDB.
 * No local web server required.
 */
object CloudBridge {
    private const val TAG = "KinoRemoCloud"
    private const val PREVIEW_W = 320
    private const val JPEG_Q = 35
    private const val FRAME_MS = 1000L
    private const val FAIL_MS = 2000L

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
    private val capturing = AtomicBoolean(false)
    private var cmdListener: ValueEventListener? = null
    private var viewersListener: ValueEventListener? = null
    private var lastCmdTs = 0L
    private var lastCmdSig = ""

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
        Log.i(TAG, "started")
        pushPresence(null)
        listenCommands()
        listenViewers()
        scheduleHeartbeat()
    }

    private fun stop() {
        if (!running.compareAndSet(true, false)) return
        streaming.set(false)
        val pin = prefs?.pin ?: return
        try {
            cmdListener?.let { db.child("commands").child(pin).removeEventListener(it) }
            viewersListener?.let { db.child("viewers").child(pin).removeEventListener(it) }
        } catch (_: Exception) {}
        cmdListener = null
        viewersListener = null
        try { db.child("devices").child(pin).removeValue() } catch (_: Exception) {}
        Log.i(TAG, "stopped")
    }

    private fun scheduleHeartbeat() {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushPresence(null)
                main.postDelayed(this, 25_000)
            }
        }, 25_000)
    }

    private fun pushPresence(previewB64: String?) {
        val p = prefs ?: return
        val pin = p.pin
        val ctx = appCtx ?: return
        val ips = Prefs.localIps()
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager

        val info = mapOf(
            "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ip" to (ips.joinToString(", ").ifEmpty { "—" }),
            "screenOn" to pm.isInteractive,
            "lastSeen" to System.currentTimeMillis()
        )

        val data = hashMapOf<String, Any?>(
            "status" to when {
                streaming.get() -> "streaming"
                RemoteService.instance != null -> "online"
                else -> "standby"
            },
            "info" to info,
            "ts" to ServerValue.TIMESTAMP
        )
        if (previewB64 != null) data["preview"] = previewB64

        try {
            db.child("devices").child(pin).updateChildren(data)
                .addOnFailureListener { Log.w(TAG, "presence: ${it.message}") }
        } catch (e: Exception) {
            Log.w(TAG, "presence ex: ${e.message}")
        }
    }

    private fun listenCommands() {
        val pin = prefs?.pin ?: return
        val ref = db.child("commands").child(pin)
        cmdListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                try {
                    val map = snap.value as? Map<*, *> ?: return
                    val action = map["action"] as? String ?: return
                    val ts = (map["ts"] as? Number)?.toLong() ?: 0L
                    if (ts <= 0 || System.currentTimeMillis() - ts > 10_000) return

                    // de-dupe same command
                    val sig = "$action:$ts:${map["x"]}:${map["y"]}"
                    if (sig == lastCmdSig && ts == lastCmdTs) return
                    lastCmdSig = sig
                    lastCmdTs = ts

                    main.post { handleCommand(action, map) }
                } catch (e: Exception) {
                    Log.w(TAG, "cmd parse: ${e.message}")
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "cmd cancel: ${error.message}")
            }
        }
        ref.addValueEventListener(cmdListener!!)
    }

    private fun handleCommand(action: String, map: Map<*, *>) {
        val svc = RemoteService.instance
        Log.i(TAG, "cmd $action svc=${svc != null}")
        when (action) {
            "back" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "power" -> handlePower(svc)
            "tap" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                if (svc != null) cloudTap(svc, x, y)
            }
        }
    }

    /** Toggle: screen on → lock / off; screen off → wake */
    @Suppress("DEPRECATION")
    private fun handlePower(svc: AccessibilityService?) {
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            if (pm.isInteractive) {
                // turn off / lock
                when {
                    Build.VERSION.SDK_INT >= 28 && svc != null ->
                        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                    svc != null ->
                        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                    else -> {
                        val wl = pm.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK,
                            "kinoremo:power"
                        )
                        wl.acquire(1)
                        wl.release()
                    }
                }
            } else {
                // wake screen
                val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE
                val wl = pm.newWakeLock(flags, "kinoremo:wake")
                wl.acquire(3000)
                main.postDelayed({
                    try { if (wl.isHeld) wl.release() } catch (_: Exception) {}
                }, 2500)
            }
        } catch (e: Exception) {
            Log.w(TAG, "power: ${e.message}")
        }
    }

    /** x,y in 0..10000 of full screen */
    private fun cloudTap(svc: AccessibilityService, x10000: Int, y10000: Int) {
        val ctx = appCtx ?: return
        try {
            val sz = DeviceInfo.screenSize(ctx)
            if (sz.x <= 0 || sz.y <= 0) return
            val px = (x10000.coerceIn(0, 10000) / 10000f) * (sz.x - 1)
            val py = (y10000.coerceIn(0, 10000) / 10000f) * (sz.y - 1)

            val path = Path().apply {
                moveTo(px, py)
                lineTo(px + 1f, py + 1f)
            }
            // short click ~60ms
            val stroke = GestureDescription.StrokeDescription(path, 0, 60)
            val ok = svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d(TAG, "tap ok $px,$py")
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(TAG, "tap cancelled")
                    }
                },
                main
            )
            if (!ok) Log.w(TAG, "dispatchGesture returned false")
        } catch (e: Exception) {
            Log.w(TAG, "tap ex: ${e.message}")
        }
    }

    private fun listenViewers() {
        val pin = prefs?.pin ?: return
        val ref = db.child("viewers").child(pin)
        viewersListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val count = snap.childrenCount
                Log.i(TAG, "viewers=$count")
                if (count > 0) {
                    if (streaming.compareAndSet(false, true)) {
                        scheduleCapture(0)
                    }
                } else {
                    streaming.set(false)
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(viewersListener!!)
    }

    private fun scheduleCapture(delay: Long) {
        cap.removeCallbacksAndMessages(null)
        cap.postDelayed({ captureOnce() }, delay)
    }

    private fun captureOnce() {
        if (!streaming.get() || !running.get()) return
        if (!capturing.compareAndSet(false, true)) {
            scheduleCapture(FRAME_MS)
            return
        }

        val svc = RemoteService.instance
        if (svc == null || Build.VERSION.SDK_INT < 30) {
            capturing.set(false)
            pushPresence(null)
            scheduleCapture(FAIL_MS)
            return
        }

        try {
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                { r -> cap.post(r) },
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        var full: Bitmap? = null
                        var scaled: Bitmap? = null
                        try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            full = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            try { hb.close() } catch (_: Exception) {}
                            hw?.recycle()

                            val src = full ?: return
                            val tw = minOf(PREVIEW_W, src.width).coerceAtLeast(1)
                            val th = (src.height.toLong() * tw / src.width).toInt().coerceAtLeast(1)
                            scaled = if (tw == src.width) src
                            else Bitmap.createScaledBitmap(src, tw, th, true)

                            val baos = ByteArrayOutputStream(48 * 1024)
                            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, baos)
                            val bytes = baos.toByteArray()
                            if (bytes.size in 1..700_000) {
                                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                pushPresence(b64)
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "encode: ${e.message}")
                        } finally {
                            try {
                                if (scaled != null && scaled !== full) scaled.recycle()
                                full?.recycle()
                            } catch (_: Exception) {}
                            capturing.set(false)
                            if (streaming.get() && running.get()) scheduleCapture(FRAME_MS)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "shot fail $errorCode")
                        capturing.set(false)
                        // INTERVAL_TIME_SHORT = 3 on many devices
                        val delay = if (errorCode == 3) 400L else FAIL_MS
                        if (streaming.get() && running.get()) scheduleCapture(delay)
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "takeScreenshot: ${e.message}")
            capturing.set(false)
            if (streaming.get()) scheduleCapture(FAIL_MS)
        }
    }
}
