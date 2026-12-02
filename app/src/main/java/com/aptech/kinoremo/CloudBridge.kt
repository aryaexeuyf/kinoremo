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
 * Cloud control + JPEG preview via Firebase RTDB.
 */
object CloudBridge {
    private const val TAG = "KinoRemoCloud"
    private const val PREVIEW_W = 360
    private const val JPEG_Q = 45
    private const val FRAME_MS = 900L
    private const val FAIL_MS = 1800L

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
    private var lastCmdSig = ""
    private var lastCmdTs = 0L

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        prefs = Prefs(ctx)
        if (prefs!!.cloudEnabled) start()
    }

    /** Call from AccessibilityService.onServiceConnected */
    fun onServiceReady() {
        if (prefs?.cloudEnabled == true) {
            if (!running.get()) start()
            else pushStatus("service_ready")
        }
    }

    fun setEnabled(on: Boolean) {
        if (on) start() else stop()
    }

    fun forceUpdatePresence() {
        if (running.get()) pushStatus(null)
    }

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        Log.i(TAG, "CloudBridge start")
        pushStatus("started")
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
        try {
            db.child("devices").child(pin).removeValue()
            db.child("previews").child(pin).removeValue()
        } catch (_: Exception) {}
        Log.i(TAG, "CloudBridge stop")
    }

    private fun scheduleHeartbeat() {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushStatus(null)
                main.postDelayed(this, 20_000)
            }
        }, 20_000)
    }

    private fun pushStatus(note: String?) {
        val p = prefs ?: return
        val pin = p.pin
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val svc = RemoteService.instance

        val data = hashMapOf<String, Any?>(
            "status" to when {
                streaming.get() && svc != null -> "streaming"
                svc != null -> "online"
                else -> "standby"
            },
            "sdk" to Build.VERSION.SDK_INT,
            "canShot" to (Build.VERSION.SDK_INT >= 30),
            "hasService" to (svc != null),
            "streaming" to streaming.get(),
            "screenOn" to pm.isInteractive,
            "info" to mapOf(
                "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "ip" to Prefs.localIps().joinToString(", ").ifEmpty { "—" },
                "lastSeen" to System.currentTimeMillis()
            ),
            "ts" to ServerValue.TIMESTAMP
        )
        if (note != null) data["note"] = note

        try {
            db.child("devices").child(pin).updateChildren(data)
        } catch (e: Exception) {
            Log.w(TAG, "status write: ${e.message}")
        }
    }

    private fun pushPreview(b64: String) {
        val pin = prefs?.pin ?: return
        // Separate node keeps presence writes small and reliable
        try {
            db.child("previews").child(pin).setValue(
                mapOf(
                    "img" to b64,
                    "ts" to System.currentTimeMillis()
                )
            ).addOnFailureListener {
                Log.w(TAG, "preview write fail: ${it.message}")
                pushStatus("preview_write_fail")
            }
        } catch (e: Exception) {
            Log.w(TAG, "preview ex: ${e.message}")
        }
        pushStatus("frame_ok")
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
                    if (ts <= 0 || System.currentTimeMillis() - ts > 12_000) return
                    val sig = "$action:$ts:${map["x"]}:${map["y"]}:${map["x2"]}:${map["y2"]}"
                    if (sig == lastCmdSig) return
                    lastCmdSig = sig
                    lastCmdTs = ts
                    main.post { handleCommand(action, map) }
                } catch (e: Exception) {
                    Log.w(TAG, "cmd: ${e.message}")
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(cmdListener!!)
    }

    private fun handleCommand(action: String, map: Map<*, *>) {
        val svc = RemoteService.instance
        when (action) {
            "back" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "power" -> handlePower(svc)
            "tap" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                if (svc != null) gestureTap(svc, x, y)
            }
            "swipe" -> {
                val x1 = (map["x"] as? Number)?.toInt() ?: return
                val y1 = (map["y"] as? Number)?.toInt() ?: return
                val x2 = (map["x2"] as? Number)?.toInt() ?: return
                val y2 = (map["y2"] as? Number)?.toInt() ?: return
                val dur = (map["dur"] as? Number)?.toInt()?.coerceIn(80, 1200) ?: 280
                if (svc != null) gestureSwipe(svc, x1, y1, x2, y2, dur)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun handlePower(svc: AccessibilityService?) {
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            if (pm.isInteractive) {
                if (Build.VERSION.SDK_INT >= 28 && svc != null) {
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                } else {
                    svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                }
            } else {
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

    private fun toPx(svc: AccessibilityService, x10000: Int, y10000: Int): Pair<Float, Float> {
        val ctx = appCtx ?: return 0f to 0f
        val sz = DeviceInfo.screenSize(ctx)
        val px = (x10000.coerceIn(0, 10000) / 10000f) * (sz.x - 1).coerceAtLeast(1)
        val py = (y10000.coerceIn(0, 10000) / 10000f) * (sz.y - 1).coerceAtLeast(1)
        return px to py
    }

    private fun gestureTap(svc: AccessibilityService, x: Int, y: Int) {
        try {
            val (px, py) = toPx(svc, x, y)
            val path = Path().apply {
                moveTo(px, py)
                lineTo(px + 0.5f, py + 0.5f)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, 50)
            svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                null,
                main
            )
        } catch (e: Exception) {
            Log.w(TAG, "tap: ${e.message}")
        }
    }

    private fun gestureSwipe(
        svc: AccessibilityService,
        x1: Int, y1: Int, x2: Int, y2: Int, durMs: Int
    ) {
        try {
            val (p1x, p1y) = toPx(svc, x1, y1)
            val (p2x, p2y) = toPx(svc, x2, y2)
            val path = Path().apply {
                moveTo(p1x, p1y)
                lineTo(p2x, p2y)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, durMs.toLong())
            svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                null,
                main
            )
        } catch (e: Exception) {
            Log.w(TAG, "swipe: ${e.message}")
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
                    streaming.set(true)
                    pushStatus("viewers_$count")
                    scheduleCapture(100)
                } else {
                    streaming.set(false)
                    pushStatus("no_viewers")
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
        if (svc == null) {
            capturing.set(false)
            pushStatus("no_service")
            scheduleCapture(FAIL_MS)
            return
        }
        if (Build.VERSION.SDK_INT < 30) {
            capturing.set(false)
            pushStatus("need_android_11")
            scheduleCapture(5000)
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

                            val src = full
                            if (src == null) {
                                pushStatus("null_bitmap")
                                return
                            }
                            val tw = minOf(PREVIEW_W, src.width).coerceAtLeast(160)
                            val th = (src.height.toLong() * tw / src.width).toInt().coerceAtLeast(1)
                            scaled = if (tw >= src.width) src
                            else Bitmap.createScaledBitmap(src, tw, th, true)

                            val baos = ByteArrayOutputStream(64 * 1024)
                            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, baos)
                            val bytes = baos.toByteArray()
                            Log.i(TAG, "frame ${bytes.size}b ${tw}x$th")
                            if (bytes.isNotEmpty() && bytes.size < 800_000) {
                                pushPreview(Base64.encodeToString(bytes, Base64.NO_WRAP))
                            } else {
                                pushStatus("frame_too_big_${bytes.size}")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "encode", e)
                            pushStatus("encode_fail")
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
                        Log.w(TAG, "shot fail code=$errorCode")
                        capturing.set(false)
                        pushStatus("shot_fail_$errorCode")
                        // 3 = INTERVAL_TIME_SHORT
                        val d = if (errorCode == 3) 500L else FAIL_MS
                        if (streaming.get() && running.get()) scheduleCapture(d)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "takeScreenshot", e)
            capturing.set(false)
            pushStatus("shot_ex")
            scheduleCapture(FAIL_MS)
        }
    }
}
