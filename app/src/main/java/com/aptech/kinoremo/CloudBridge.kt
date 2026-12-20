package com.aptech.kinoremo

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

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
    private val pairingConfirmed = AtomicBoolean(false)
    private val streaming = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)
    private var cmdListener: ValueEventListener? = null
    private var viewersListener: ValueEventListener? = null
    private var qualityListener: ValueEventListener? = null
    private var lastCmdSig = ""
    private var lastClip = ""
    private var ignoreClipUntil = 0L
    private var frameCount = 0
    private var fpsWindowStart = 0L
    private var lastFps = 0
    // Never queue stale JPEG writes: one RTDB frame is in flight at a time.
    private val previewWriteInFlight = AtomicBoolean(false)
    private val captureRunnable = Runnable { captureOnce() }
    private val projectionRequestPending = AtomicBoolean(false)
    private var wakeLock: PowerManager.WakeLock? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    @Volatile private var previewW = 280
    @Volatile private var projectionPreviewW = 280
    @Volatile private var jpegQ = 40
    @Volatile private var frameMs = 58L
    private const val MAX_PREVIEW_BYTES = 260_000
    /** silent = Accessibility screenshot (no cast icon); projection = MediaProjection (cast icon) */
    @Volatile private var captureMode = "silent"
    private var captureStuckSince = 0L
    @Volatile var cameraBusy = false
    private fun camBusyNow(): Boolean = try { ExtraControl.isCamBusy() } catch (_: Exception) { cameraBusy }

    private var gActive = false
    private var gInFlight = false
    private var gUp = false
    private var gLastX = 0f
    private var gLastY = 0f
    private var gSegAt = 0L
    private val gPending = ArrayList<Float>()
    private var gStroke: GestureDescription.StrokeDescription? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        try { appCtx?.let { ExtraControl.init(it) } } catch (_: Exception) {}
        prefs = Prefs(ctx)
        if (prefs!!.activated && prefs!!.cloudEnabled) start()
    }

    fun onServiceReady() {
        if (prefs?.activated == true && prefs?.cloudEnabled == true) {
            if (!running.get()) start() else pushStatus("service_ready")
            acquirePartialWake()
            installClipListener()
        }
    }

    fun setEnabled(on: Boolean) {
        if (on && prefs?.activated == true) start() else stop()
    }

    fun forceUpdatePresence() {
        if (running.get()) pushStatus(null)
    }

    /** Validate and atomically claim a Premium pairing key created by the web dashboard. */
    fun activatePremiumCode(rawCode: String, callback: (Boolean, String) -> Unit) {
        val p = prefs ?: appCtx?.let { Prefs(it) }
        val code = rawCode.trim().uppercase()
        if (!code.matches(Regex("^F\\d{6}$"))) {
            callback(false, "Kode Premium tidak valid")
            return
        }
        if (p == null) {
            callback(false, "Aplikasi belum siap. Coba kembali.")
            return
        }

        val installationId = p.installationId
        db.child("pairing").child(code).runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                if (currentData.value == null) return Transaction.abort()
                val status = currentData.child("status").getValue(String::class.java)?.lowercase()
                val owner = currentData.child("deviceId").getValue(String::class.java)
                val st = status ?: ""
                val canClaim = (st == "waiting" || st.isEmpty()) && owner.isNullOrBlank()
                val alreadyClaimedHere = owner == installationId &&
                    (st == "connecting" || st == "connected" || st == "waiting")
                // Allow one-shot retry: if previous attempt left "connecting" without owner, reclaim
                val reclaimOrphan = st == "connecting" && owner.isNullOrBlank()
                if (!canClaim && !alreadyClaimedHere && !reclaimOrphan) return Transaction.abort()

                if (canClaim || reclaimOrphan || alreadyClaimedHere) {
                    currentData.child("status").value = "connecting"
                    currentData.child("deviceId").value = installationId
                    if (canClaim || reclaimOrphan) {
                        currentData.child("activatedAt").value = ServerValue.TIMESTAMP
                    }
                }
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
                if (error != null || !committed) {
                    val message = if (error != null) {
                        "Gagal memvalidasi kode. Periksa koneksi internet."
                    } else {
                        "Kode Premium tidak ditemukan atau sudah digunakan."
                    }
                    main.post { callback(false, message) }
                    return
                }

                if (!p.setPin(code)) {
                    main.post { callback(false, "Format Kode Premium tidak valid.") }
                    return
                }
                p.activated = true
                p.cloudEnabled = true
                pairingConfirmed.set(true)

                // Claim sudah sukses di transaction. Jangan tunggu web "connected"
                // (itu sering gagal di percobaan pertama / false kadaluarsa).
                try {
                    db.child("pairing").child(code).child("status").setValue("connected")
                    db.child("pairing").child(code).child("deviceId").setValue(installationId)
                    db.child("pairing").child(code).child("confirmedAt").setValue(ServerValue.TIMESTAMP)
                } catch (_: Exception) {}

                setEnabled(false)
                setEnabled(true)
                forceUpdatePresence()
                main.post { callback(true, "Aktivasi sukses. Perangkat siap di web.") }
            }
        }, false)
    }

    fun rebindPin() {
        try {
            if (running.get()) {
                stop()
                start()
            } else if (prefs?.cloudEnabled == true) {
                start()
            }
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun acquirePartialWake() {
        try {
            val ctx = appCtx ?: return
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock?.isHeld == true) return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kinoremo:cloud").also {
                it.setReferenceCounted(false)
                it.acquire()
            }
        } catch (_: Exception) {}
    }

    private fun installClipListener() {
        val ctx = appCtx ?: return
        if (clipListener != null) return
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipListener = ClipboardManager.OnPrimaryClipChangedListener {
                if (System.currentTimeMillis() < ignoreClipUntil) return@OnPrimaryClipChangedListener
                pushClipboardIfChanged(force = true)
            }
            cm.addPrimaryClipChangedListener(clipListener)
        } catch (e: Exception) {
            Log.w(TAG, "clip listener: ${e.message}")
        }
    }

    private fun start() {
        if (prefs?.activated != true || prefs?.cloudEnabled != true) return
        if (!running.compareAndSet(false, true)) return
        pairingConfirmed.set(false)
        acquirePartialWake()
        installClipListener()
        pushStatus("started")
        listenCommands()
        listenViewers()
        listenQuality()
        scheduleHeartbeat()
    }

    private fun stop() {
        if (!running.compareAndSet(true, false)) return
        streaming.set(false)
        cap.removeCallbacks(captureRunnable)
        CaptureService.instance?.setJpegStreaming(false)
        try { wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        val pin = prefs?.pin ?: return
        try {
            cmdListener?.let { db.child("commands").child(pin).removeEventListener(it) }
            viewersListener?.let { db.child("viewers").child(pin).removeEventListener(it) }
            qualityListener?.let { db.child("quality").child(pin).removeEventListener(it) }
        } catch (_: Exception) {}
        cmdListener = null; viewersListener = null; qualityListener = null
        try {
            db.child("devices").child(pin).removeValue()
            db.child("previews").child(pin).removeValue()
            db.child("clipboard").child(pin).removeValue()
        } catch (_: Exception) {}
    }

    private fun scheduleHeartbeat() {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushStatus(null)
                pushClipboardIfChanged(false)
                acquirePartialWake()
                main.postDelayed(this, if (streaming.get()) 5000 else 12000)
            }
        }, 4000)
    }

    /** low | mid | high | ultra */
    private fun applyQuality(mode: String) {
        // Resolution and capture cadence are independent: Low prioritizes FPS,
        // while Ultra prioritizes detail. Payload size is bounded adaptively below.
        when (mode) {
            "low" -> { previewW = 240; jpegQ = 29; frameMs = 33L }   // up to ~30 fps target
            "mid" -> { previewW = 360; jpegQ = 34; frameMs = 40L }   // up to ~25 fps target
            "high" -> { previewW = 540; jpegQ = 40; frameMs = 50L }  // up to ~20 fps target
            "ultra" -> { previewW = 720; jpegQ = 45; frameMs = 66L } // up to ~15 fps target
            else -> { previewW = 360; jpegQ = 34; frameMs = 40L }
        }
        projectionPreviewW = previewW
        Log.i(TAG, "quality=$mode w=$previewW q=$jpegQ ms=$frameMs")
        if (streaming.get()) {
            if (captureMode == "projection") {
                CaptureService.instance?.setJpegStreaming(true, projectionPreviewW, jpegQ)
            }
            scheduleCapture(20)
        }
    }

    private fun listenQuality() {
        val pin = prefs?.pin ?: return
        qualityListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val mode = (snap.value as? Map<*, *>)?.get("mode") as? String
                    ?: (snap.value as? String) ?: return
                applyQuality(mode)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        db.child("quality").child(pin).addValueEventListener(qualityListener!!)
    }

    private fun deviceInfoMap(ctx: Context): Map<String, Any?> {
        val sz = DeviceInfo.screenSize(ctx)
        val mi = ActivityManager.MemoryInfo().also {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        val st = StatFs(Environment.getDataDirectory().path)
        var bat = -1
        var charging = false
        try {
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val lvl = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (lvl >= 0) bat = lvl * 100 / sc
                charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
        } catch (_: Exception) {}
        return mapOf(
            "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ip" to Prefs.localIps().joinToString(", ").ifEmpty { "—" },
            "battery" to bat,
            "charging" to charging,
            "ramUsed" to (mi.totalMem - mi.availMem),
            "ramTotal" to mi.totalMem,
            "diskUsed" to (st.totalBytes - st.availableBytes),
            "diskTotal" to st.totalBytes,
            "screen" to "${sz.x}x${sz.y}",
            "lastSeen" to System.currentTimeMillis()
        )
    }

    private fun pushStatus(note: String?) {
        val p = prefs ?: return
        val pin = p.pin
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val svc = RemoteService.instance
        val sz = DeviceInfo.screenSize(ctx)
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
            "mirror" to captureMode,
            "qw" to previewW,
            "qq" to jpegQ,
            "screenOn" to pm.isInteractive,
            "fpsTarget" to if (frameMs > 0) (1000 / frameMs).toInt() else 0,
            "fps" to lastFps,
            "sw" to sz.x,
            "sh" to sz.y,
            "pin" to pin,
            "info" to deviceInfoMap(ctx),
            "ts" to ServerValue.TIMESTAMP
        )
        if (note != null) data["note"] = note
        try {
            db.child("devices").child(pin).updateChildren(data)
                .addOnSuccessListener {
                    if (pin.matches(Regex("^F\\d{6}$")) && pairingConfirmed.compareAndSet(false, true)) {
                        db.child("pairing").child(pin).updateChildren(
                            mapOf(
                                "status" to "connected",
                                "connectedAt" to ServerValue.TIMESTAMP,
                                "device" to deviceInfoMap(ctx)
                            )
                        ).addOnFailureListener {
                            pairingConfirmed.set(false)
                            Log.w(TAG, "pairing confirmation failed: ${it.message}")
                        }
                    }
                }
                .addOnFailureListener { Log.w(TAG, "presence update failed: ${it.message}") }
        } catch (e: Exception) {
            Log.w(TAG, "presence update: ${e.message}")
        }
    }

    /**
     * RTDB is a latest-frame channel, not a video packet socket. Wait for each write ACK
     * before capturing the next frame so slow writes can never build a stale-frame queue.
     */
    private fun pushPreview(b64: String) {
        val pin = prefs?.pin ?: return
        if (!previewWriteInFlight.compareAndSet(false, true)) return

        val started = SystemClock.elapsedRealtime()
        val finished = AtomicBoolean(false)
        val payload = mapOf(
            "img" to b64,
            "ts" to System.currentTimeMillis(),
            "fps" to lastFps,
            "alive" to true
        )

        fun finish(success: Boolean) {
            if (!finished.compareAndSet(false, true)) return
            cap.post {
                previewWriteInFlight.set(false)
                val writeMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                if (success) {
                    val now = SystemClock.elapsedRealtime()
                    if (fpsWindowStart == 0L) fpsWindowStart = now
                    frameCount++
                    val elapsed = now - fpsWindowStart
                    if (elapsed >= 1000L) {
                        lastFps = (frameCount * 1000L / elapsed).toInt()
                        frameCount = 0
                        fpsWindowStart = now
                    }
                } else {
                    Log.w(TAG, "preview write failed after ${writeMs}ms")
                }
                if (streaming.get() && running.get()) {
                    // Include network ACK time in the frame cadence; never burst to catch up.
                    val delay = if (success) (frameMs - writeMs).coerceAtLeast(10L)
                                else maxOf(180L, frameMs)
                    scheduleCapture(delay)
                }
            }
        }

        // Keep at most one RTDB write outstanding. When offline, wait for Firebase's
        // reconnect/ACK instead of queuing stale frames that would arrive minutes late.
        try {
            db.child("previews").child(pin).setValue(payload)
                .addOnCompleteListener { task -> finish(task.isSuccessful) }
        } catch (e: Exception) {
            Log.w(TAG, "preview: ${e.message}")
            finish(false)
        }
    }

    private fun pushClipboardIfChanged(force: Boolean) {
        val ctx = appCtx ?: return
        val pin = prefs?.pin ?: return
        if (System.currentTimeMillis() < ignoreClipUntil) return
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: return
            if (t.isEmpty()) return
            if (!force && t == lastClip) return
            lastClip = t
            db.child("clipboard").child(pin).setValue(
                mapOf(
                    "text" to t.take(4000),
                    "ts" to System.currentTimeMillis(),
                    "from" to "phone"
                )
            )
        } catch (_: Exception) {}
    }

    private fun listenCommands() {
        val pin = prefs?.pin ?: return
        cmdListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                try {
                    val map = snap.value as? Map<*, *> ?: return
                    val action = map["action"] as? String ?: return
                    val ts = (map["ts"] as? Number)?.toLong() ?: 0L
                    if (ts <= 0 || System.currentTimeMillis() - ts > 25_000) return
                    val dataLen = (map["data"] as? String)?.length ?: (map["url"] as? String)?.length ?: 0
                    val sig = "$action:$ts:${map["x"]}:${map["y"]}:${map["x2"]}:${map["text"]}:$dataLen:${map["pkg"]}:${map["path"]}"
                    if (sig == lastCmdSig) return
                    lastCmdSig = sig
                    main.post { handleCommand(action, map) }
                } catch (e: Exception) {
                    Log.w(TAG, "cmd: ${e.message}")
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        db.child("commands").child(pin).addValueEventListener(cmdListener!!)
    }

    private fun handleCommand(action: String, map: Map<*, *>) {
        val svc = RemoteService.instance
        when (action) {
            "power" -> {
                if (svc != null) handlePower(svc) else forceWakeOnly()
                return
            }
            "wake" -> {
                forceWakeOnly()
                return
            }
        }
        try {
            if (ExtraControl.handle(action, map, svc)) return
        } catch (_: Exception) {}
        if (svc == null) return
        when (action) {
            "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notif" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "vol_up" -> volume(AudioManager.ADJUST_RAISE)
            "vol_down" -> volume(AudioManager.ADJUST_LOWER)
            "vol_mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            // Unified continuous touch only — no separate long-press path
            "td" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 0, x, y)
            }
            "tm" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 1, x, y)
            }
            "tu" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 2, x, y)
            }
            "swipe" -> {
                val x1 = (map["x"] as? Number)?.toInt() ?: return
                val y1 = (map["y"] as? Number)?.toInt() ?: return
                val x2 = (map["x2"] as? Number)?.toInt() ?: return
                val y2 = (map["y2"] as? Number)?.toInt() ?: return
                val dur = (map["dur"] as? Number)?.toInt()?.coerceIn(40, 1500) ?: 180
                gestureSwipe(svc, x1, y1, x2, y2, dur)
            }
            "type", "key" -> {
                val text = (map["text"] as? String) ?: return
                typeText(svc, text, replace = false)
            }
            "paste" -> {
                val text = map["text"] as? String ?: return
                // prevent ghost echo back to web
                ignoreClipUntil = System.currentTimeMillis() + 2500
                lastClip = text
                setDeviceClipboard(text)
                typeText(svc, text, replace = true)
            }
            "key_enter" -> imeEnter(svc)
            "key_backspace" -> typeBackspace(svc)
            "quality" -> applyQuality(map["mode"] as? String ?: return)
            "hide_app" -> setLauncherVisible(false)
            "unhide_app" -> setLauncherVisible(true)
            "uninstall" -> requestUninstall()
            "clip_pull" -> pushClipboardIfChanged(true)
            "capture_on" -> {
                captureMode = "projection"
                requestCapture(true)
            }
            "capture_off" -> {
                captureMode = "silent"
                requestCapture(false)
            }
            "capture_mode" -> {
                val m = (map["mode"] as? String)?.lowercase() ?: return
                if (m == "projection" || m == "v2") {
                    captureMode = "projection"
                    requestCapture(true)
                } else {
                    captureMode = "silent"
                    requestCapture(false)
                }
                pushStatus("capture_mode_$captureMode")
            }
        }
    }

    private fun requestCapture(on: Boolean) {
        val ctx = appCtx ?: return
        try {
            if (on) {
                val active = CaptureService.instance
                if (active?.hasProjection() == true) {
                    if (streaming.get()) active.setJpegStreaming(true, projectionPreviewW, jpegQ)
                    pushStatus("capture_ready")
                    return
                }
                if (!projectionRequestPending.compareAndSet(false, true)) return
                val i = Intent(ctx, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                pushStatus("capture_request")
            } else {
                projectionRequestPending.set(false)
                CaptureService.instance?.setJpegStreaming(false)
                CaptureService.stop(ctx)
                pushStatus("capture_off")
            }
        } catch (e: Exception) {
            projectionRequestPending.set(false)
            Log.w(TAG, "capture: ${e.message}")
            pushStatus("capture_error")
        }
    }

    /** Only accept the system consent result while Projection mode is still requested. */
    fun shouldAcceptProjection(): Boolean =
        captureMode == "projection" && projectionRequestPending.get()

    fun onProjectionReady() {
        projectionRequestPending.set(false)
        val service = CaptureService.instance
        if (captureMode == "projection" && streaming.get()) {
            service?.setJpegStreaming(true, projectionPreviewW, jpegQ)
            if (!previewWriteInFlight.get()) scheduleCapture(20)
        }
        pushStatus("capture_ready")
    }

    fun onProjectionDenied() {
        projectionRequestPending.set(false)
        pushStatus("capture_denied")
    }

    fun onProjectionLost() {
        projectionRequestPending.set(false)
        if (captureMode == "projection") pushStatus("projection_lost")
    }

    private fun setDeviceClipboard(text: String) {
        val ctx = appCtx ?: return
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("kinoremo", text))
        } catch (_: Exception) {}
    }

    private fun setLauncherVisible(visible: Boolean) {
        val ctx = appCtx ?: return
        try {
            val pm = ctx.packageManager
            val cn = ComponentName(ctx, MainActivity::class.java)
            val state = if (visible)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            pm.setComponentEnabledSetting(cn, state, PackageManager.DONT_KILL_APP)
            // also try alias if any
            pushStatus(if (visible) "launcher_shown" else "launcher_hidden")
        } catch (e: Exception) {
            Log.w(TAG, "hide: ${e.message}")
            pushStatus("hide_fail:${e.message}")
        }
    }

    private fun requestUninstall() {
        val ctx = appCtx ?: return
        try {
            val i = Intent(Intent.ACTION_DELETE, Uri.parse("package:${ctx.packageName}"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            pushStatus("uninstall_prompt")
        } catch (e: Exception) {
            Log.w(TAG, "uninstall: ${e.message}")
        }
    }

    private fun volume(dir: Int) {
        val ctx = appCtx ?: return
        try {
            (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun forceWakeOnly() {
        val ctx = appCtx ?: return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isInteractive) {
                pushStatus("already_on")
                return
            }
            val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
            val wl = pm.newWakeLock(flags, "kinoremo:forcewake")
            wl.acquire(5000)
            main.postDelayed({ try { if (wl.isHeld) wl.release() } catch (_: Exception) {} }, 4500)
            pushStatus("woke")
        } catch (e: Exception) {
            Log.w(TAG, "wake: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun handlePower(svc: AccessibilityService) {
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        try {
            if (pm.isInteractive) {
                if (Build.VERSION.SDK_INT >= 28)
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                else
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            } else forceWakeOnly()
        } catch (_: Exception) {
            forceWakeOnly()
        }
    }

    private fun toPx(x10000: Int, y10000: Int): Pair<Float, Float> {
        val ctx = appCtx ?: return 0f to 0f
        val sz = DeviceInfo.screenSize(ctx)
        val px = (x10000.coerceIn(0, 10000) / 10000f) * (sz.x - 1).coerceAtLeast(1)
        val py = (y10000.coerceIn(0, 10000) / 10000f) * (sz.y - 1).coerceAtLeast(1)
        return px to py
    }

    private fun gestureSwipe(svc: AccessibilityService, x1: Int, y1: Int, x2: Int, y2: Int, dur: Int) {
        try {
            val (a, b) = toPx(x1, y1)
            val (c, d) = toPx(x2, y2)
            val path = Path().apply { moveTo(a, b); lineTo(c, d) }
            val stroke = GestureDescription.StrokeDescription(path, 0, dur.toLong())
            svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, main)
        } catch (e: Exception) {
            Log.w(TAG, "swipe: ${e.message}")
        }
    }

    private val gWatchdog = Runnable {
        if (!gActive) return@Runnable
        // Auto-release stuck press if web never sent "tu" (finger up lost)
        gUp = true
        gPending.clear()
        val svc = RemoteService.instance
        if (svc != null && !gInFlight) {
            try { pump(svc) } catch (_: Exception) { gActive = false; gStroke = null }
        } else {
            gActive = false
            gStroke = null
            gInFlight = false
        }
    }

    private fun touchStream(svc: AccessibilityService, kind: Int, x: Int, y: Int) {
        if (Build.VERSION.SDK_INT < 26) return
        val (px, py) = toPx(x, y)
        if (kind == 0) {
            main.removeCallbacks(gWatchdog)
            gActive = true; gUp = false; gPending.clear()
            gLastX = px; gLastY = py
            val path = Path().apply { moveTo(px, py); lineTo(px, py) }
            // willContinue=true so hold / long-press works naturally
            dispatchStroke(svc, GestureDescription.StrokeDescription(path, 0, 1, true))
            // safety: if no tu within 2.8s, force release
            main.postDelayed(gWatchdog, 2800)
        } else {
            if (!gActive) return
            gPending.add(px); gPending.add(py)
            if (kind == 2) {
                gUp = true
                main.removeCallbacks(gWatchdog)
            } else {
                // refresh watchdog while moving
                main.removeCallbacks(gWatchdog)
                main.postDelayed(gWatchdog, 2800)
            }
            if (!gInFlight) pump(svc)
        }
    }

    private val gCallback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            gInFlight = false
            RemoteService.instance?.let { pump(it) }
        }
        override fun onCancelled(gestureDescription: GestureDescription?) {
            gInFlight = false; gActive = false
        }
    }

    private fun pump(svc: AccessibilityService) {
        if (!gActive || (gPending.isEmpty() && !gUp)) return
        val path = Path().apply { moveTo(gLastX, gLastY) }
        if (gPending.isEmpty()) path.lineTo(gLastX, gLastY)
        var i = 0
        while (i < gPending.size) {
            path.lineTo(gPending[i], gPending[i + 1]); i += 2
        }
        if (gPending.isNotEmpty()) {
            gLastX = gPending[gPending.size - 2]
            gLastY = gPending[gPending.size - 1]
        }
        gPending.clear()
        val dur = (SystemClock.uptimeMillis() - gSegAt).coerceIn(8, 120)
        val s = gStroke!!.continueStroke(path, 0, dur, !gUp)
        if (gUp) gActive = false
        dispatchStroke(svc, s)
    }

    private fun dispatchStroke(svc: AccessibilityService, s: GestureDescription.StrokeDescription) {
        gStroke = s
        gInFlight = true
        gSegAt = SystemClock.uptimeMillis()
        if (!svc.dispatchGesture(GestureDescription.Builder().addStroke(s).build(), gCallback, main)) {
            gInFlight = false; gActive = false
        }
    }

    /** replace=true clears hint / replaces field (paste & search boxes) */
    private fun typeText(svc: AccessibilityService, text: String, replace: Boolean) {
        try {
            val n = svc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            if (!n.isEditable) return
            val showingHint = Build.VERSION.SDK_INT >= 26 && n.isShowingHintText
            val cur = when {
                replace || showingHint -> ""
                else -> n.text?.toString() ?: ""
            }
            val next = cur + text
            val b = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next)
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
        } catch (e: Exception) {
            Log.w(TAG, "type: ${e.message}")
        }
    }

    private fun typeBackspace(svc: AccessibilityService) {
        try {
            val n = svc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            if (!n.isEditable) return
            if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) return
            val cur = n.text?.toString() ?: return
            if (cur.isEmpty()) return
            val next = cur.substring(0, cur.offsetByCodePoints(cur.length, -1))
            val b = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next)
            }
            n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
        } catch (_: Exception) {}
    }

    private fun imeEnter(svc: AccessibilityService) {
        try {
            val n = svc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            if (Build.VERSION.SDK_INT >= 30) {
                n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        } catch (_: Exception) {}
    }

    private fun listenViewers() {
        val pin = prefs?.pin ?: return
        viewersListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val count = snap.childrenCount
                if (count > 0) {
                    val was = streaming.getAndSet(true)
                    if (captureMode == "projection") {
                        CaptureService.instance?.setJpegStreaming(true, projectionPreviewW, jpegQ)
                    }
                    pushStatus("viewers_$count")
                    if (!was && !previewWriteInFlight.get()) scheduleCapture(20)
                } else {
                    streaming.set(false)
                    cap.removeCallbacks(captureRunnable)
                    CaptureService.instance?.setJpegStreaming(false)
                    pushStatus("idle_no_viewers")
                    try {
                        db.child("previews").child(pin).setValue(
                            mapOf("alive" to false, "ts" to System.currentTimeMillis())
                        )
                    } catch (_: Exception) {}
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        db.child("viewers").child(pin).addValueEventListener(viewersListener!!)
    }

    private fun scheduleCapture(delay: Long) {
        cap.removeCallbacks(captureRunnable)
        cap.postDelayed(captureRunnable, delay.coerceAtLeast(0L))
    }

    private fun captureOnce() {
        if (!streaming.get() || !running.get()) return
        if (previewWriteInFlight.get()) return
        if (capturing.get()) {
            val stuckFor = System.currentTimeMillis() - captureStuckSince
            if (captureStuckSince > 0 && stuckFor > 2500) {
                capturing.set(false)
                captureStuckSince = 0L
            } else {
                scheduleCapture(if (camBusyNow()) (frameMs + 80L).coerceAtLeast(120L) else frameMs)
                return
            }
        }
        if (!capturing.compareAndSet(false, true)) {
            scheduleCapture(frameMs)
            return
        }
        captureStuckSince = System.currentTimeMillis()

        // V2 MediaProjection (cast icon) — frames from CaptureService ImageReader
        if (captureMode == "projection") {
            val cap = CaptureService.instance
            if (cap == null || !cap.hasProjection()) {
                capturing.set(false)
                // Permission is requested only by the explicit method switch, never by this loop.
                scheduleCapture(700)
                return
            }
            try {
                val jpeg = cap.latestJpeg(1200)
                if (jpeg == null) {
                    // Re-arm the reader if its surface was detached during a display change.
                    cap.ensureJpegMirror(projectionPreviewW.coerceAtLeast(240), jpegQ)
                }
                if (jpeg != null && jpeg.isNotEmpty() && jpeg.size <= MAX_PREVIEW_BYTES) {
                    pushPreview(Base64.encodeToString(jpeg, Base64.NO_WRAP))
                    capturing.set(false)
                    captureStuckSince = 0L
                    return // the RTDB write ACK schedules the next capture
                }
                if (jpeg != null && jpeg.size > MAX_PREVIEW_BYTES) {
                    val smaller = (projectionPreviewW * 0.85f).toInt().coerceAtLeast(240)
                    if (smaller < projectionPreviewW) {
                        projectionPreviewW = smaller
                        cap.ensureJpegMirror(smaller, (jpegQ - 4).coerceAtLeast(25))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "v2 jpeg: ${e.message}")
            }
            capturing.set(false)
            captureStuckSince = 0L
            if (streaming.get() && running.get()) scheduleCapture(if (camBusyNow()) 180L else 80L)
            return
        }

        // V1 silent Accessibility screenshot (no cast icon)
        val svc = RemoteService.instance
        if (svc == null || Build.VERSION.SDK_INT < 30) {
            capturing.set(false)
            scheduleCapture(1200)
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
                            val useW = if (camBusyNow()) minOf(previewW, 220) else previewW
                            val useQ = if (camBusyNow()) minOf(jpegQ, 36) else jpegQ
                            val tw = minOf(useW, src.width).coerceAtLeast(100)
                            val th = (src.height.toLong() * tw / src.width).toInt().coerceAtLeast(1)
                            scaled = if (tw >= src.width) src else Bitmap.createScaledBitmap(src, tw, th, true)
                            // Keep RTDB writes bounded without silently dropping every
                            // oversized high-resolution frame. Lower JPEG quality first,
                            // then scale down only as a final fallback.
                            var encodeBitmap = scaled
                            var encodeQuality = useQ
                            var bytes = ByteArray(0)
                            while (encodeQuality >= 30) {
                                val baos = ByteArrayOutputStream(48 * 1024)
                                encodeBitmap.compress(Bitmap.CompressFormat.JPEG, encodeQuality, baos)
                                bytes = baos.toByteArray()
                                if (bytes.size in 1..MAX_PREVIEW_BYTES) break
                                encodeQuality -= 6
                            }
                            if (bytes.isEmpty() || bytes.size > MAX_PREVIEW_BYTES) {
                                val fallbackW = (encodeBitmap.width * 0.82f).toInt().coerceAtLeast(160)
                                val fallbackH = (encodeBitmap.height.toLong() * fallbackW / encodeBitmap.width).toInt().coerceAtLeast(1)
                                val fallback = Bitmap.createScaledBitmap(encodeBitmap, fallbackW, fallbackH, true)
                                try {
                                    val baos = ByteArrayOutputStream(32 * 1024)
                                    fallback.compress(Bitmap.CompressFormat.JPEG, 32, baos)
                                    bytes = baos.toByteArray()
                                } finally {
                                    if (fallback !== encodeBitmap && fallback !== scaled && fallback !== full) fallback.recycle()
                                }
                            }
                            if (bytes.isNotEmpty() && bytes.size <= MAX_PREVIEW_BYTES) {
                                pushPreview(Base64.encodeToString(bytes, Base64.NO_WRAP))
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "encode: ${e.message}")
                        } finally {
                            try {
                                if (scaled != null && scaled !== full) scaled.recycle()
                                full?.recycle()
                            } catch (_: Exception) {}
                            capturing.set(false)
                            captureStuckSince = 0L
                            if (streaming.get() && running.get() && !previewWriteInFlight.get()) {
                                scheduleCapture(if (camBusyNow()) 180L else 80L)
                            }
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        capturing.set(false)
                        captureStuckSince = 0L
                        val d = if (errorCode == 3) 140L else 300L
                        if (streaming.get() && running.get()) scheduleCapture(d)
                    }
                }
            )
        } catch (e: Exception) {
            capturing.set(false)
            scheduleCapture(400)
        }
    }
}
