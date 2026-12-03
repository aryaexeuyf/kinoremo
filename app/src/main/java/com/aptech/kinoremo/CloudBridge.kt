package com.aptech.kinoremo

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cloud bridge: presence + adaptive JPEG preview + full gesture control via Firebase RTDB.
 * Stream runs ONLY while web viewers are present (quota save).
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
    private val capturing = AtomicBoolean(false)
    private var cmdListener: ChildEventListener? = null
    private var touchListener: ValueEventListener? = null
    private val processedTouchIds = LinkedHashSet<String>()
    private val processedCommandIds = LinkedHashSet<String>()
    @Volatile private var boundPin: String? = null
    private var viewersListener: ValueEventListener? = null
    private var qualityListener: ValueEventListener? = null
    private var clipboardListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    @Volatile private var lastRemoteClipboardText: String? = null

    // Adaptive quality (changed from web)
    @Volatile private var previewW = 280
    @Volatile private var jpegQ = 32
    @Volatile private var frameMs = 110L
    private val previewLock = Any()
    private var previewWriteInFlight = false
    private var pendingPreview: String? = null
    @Volatile private var previewFps = 0
    private var fpsFrames = 0
    private var fpsWindowStart = SystemClock.elapsedRealtime()

    // Continuous gesture state (emulator-like)
    private var gActive = false
    private var gInFlight = false
    private var touchWaitReported = false
    private var gUp = false
    private var gLastX = 0f
    private var gLastY = 0f
    private var gSegAt = 0L
    // Preserve a complete next gesture if it arrives before the previous UP callback.
    private val gDeferredTouch = java.util.ArrayDeque<Triple<Int, Int, Int>>()
    private val gPending = ArrayList<Float>()
    private var gStroke: GestureDescription.StrokeDescription? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        prefs = Prefs(ctx)
        if (prefs!!.cloudEnabled) start()
    }

    fun onServiceReady() {
        if (prefs?.cloudEnabled == true) {
            if (!running.get()) {
                start()
            } else {
                touchWaitReported = false
                // Replay only recent touch events retained while Accessibility was unavailable.
                listenTouchStream()
                pushStatus("service_ready")
            }
        }
    }

    fun setEnabled(on: Boolean) {
        if (on) start() else stop()
    }

    fun forceUpdatePresence() {
        if (!running.get()) return
        if (prefs?.pin != boundPin) {
            // A regenerated Phone Code changes every Firebase path. Rebind all listeners
            // instead of leaving the bridge subscribed to the previous code forever.
            stop()
            if (prefs?.cloudEnabled == true) start()
        } else {
            pushStatus(null)
        }
    }

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        boundPin = prefs?.pin
        if (boundPin == null) {
            running.set(false)
            return
        }
        Log.i(TAG, "start")
        pushStatus("started")
        listenCommands()
        listenTouchStream()
        listenViewers()
        listenQuality()
        listenClipboard()
        scheduleHeartbeat()
    }

    private fun stop() {
        if (!running.compareAndSet(true, false)) return
        streaming.set(false)
        resetTouch()
        gDeferredTouch.clear()
        touchWaitReported = false
        val pin = boundPin ?: prefs?.pin ?: return
        try {
            cmdListener?.let { db.child("commandQueue").child(pin).removeEventListener(it) }
            touchListener?.let { db.child("touchQueue").child(pin).removeEventListener(it) }
            viewersListener?.let { db.child("viewers").child(pin).removeEventListener(it) }
            qualityListener?.let { db.child("quality").child(pin).removeEventListener(it) }
            val clipboard = appCtx?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboardListener?.let { clipboard?.removePrimaryClipChangedListener(it) }
        } catch (_: Exception) {}
        cmdListener = null
        touchListener = null
        synchronized(processedCommandIds) { processedCommandIds.clear() }
        synchronized(processedTouchIds) { processedTouchIds.clear() }
        viewersListener = null
        qualityListener = null
        clipboardListener = null
        boundPin = null
        try {
            db.child("devices").child(pin).removeValue()
            db.child("previews").child(pin).removeValue()
            db.child("commandQueue").child(pin).removeValue()
            db.child("touchQueue").child(pin).removeValue()
        } catch (_: Exception) {}
    }

    private fun scheduleHeartbeat() {
        main.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushStatus(null)
                main.postDelayed(this, if (streaming.get()) 12_000 else 25_000)
            }
        }, 15_000)
    }

    private fun applyQuality(mode: String) {
        // Firebase JPEG mode is deliberately conservative; latest-frame-only publishing
        // prevents a slow connection from building an ever-growing stale-frame backlog.
        when (mode) {
            // These are the pre-upgrade cloud presets: smaller JPEG payloads
            // keep Firebase throughput predictable on slower mobile networks.
            "low" -> { previewW = 200; jpegQ = 22; frameMs = 70L }
            "mid" -> { previewW = 280; jpegQ = 32; frameMs = 110L }
            "high" -> { previewW = 420; jpegQ = 48; frameMs = 220L }
            else -> { previewW = 280; jpegQ = 32; frameMs = 110L }
        }
        Log.i(TAG, "quality=$mode w=$previewW q=$jpegQ ms=$frameMs")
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

    private fun listenClipboard() {
        val ctx = appCtx ?: return
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboardListener?.let { clipboard.removePrimaryClipChangedListener(it) }
        clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
            try {
                val clip = clipboard.primaryClip ?: return@OnPrimaryClipChangedListener
                if (clip.itemCount == 0) return@OnPrimaryClipChangedListener
                val text = clip.getItemAt(0).coerceToText(ctx)?.toString() ?: return@OnPrimaryClipChangedListener
                if (text.isBlank() || text.length > 100_000 || text == lastRemoteClipboardText) return@OnPrimaryClipChangedListener
                val pin = prefs?.pin ?: return@OnPrimaryClipChangedListener
                db.child("devices").child(pin).child("clipboard").setValue(
                    mapOf("text" to text, "ts" to System.currentTimeMillis())
                )
                publishActionResult("Phone clipboard synced to web")
            } catch (e: Exception) {
                Log.d(TAG, "clipboard watcher unavailable: ${e.message}")
            }
        }
        clipboard.addPrimaryClipChangedListener(clipboardListener!!)
    }

    private fun Double.formatOne(): String = String.format(java.util.Locale.US, "%.1f", this)

    private fun pushStatus(note: String?) {
        val p = prefs ?: return
        val pin = p.pin
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val svc = RemoteService.instance
        val screen = DeviceInfo.screenSize(ctx)
        val memory = ActivityManager.MemoryInfo().also {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        val storage = StatFs(Environment.getDataDirectory().path)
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
            "fpsTarget" to if (frameMs > 0) (1000 / frameMs).toInt() else 0,
            "fps" to previewFps,
            "canHideApps" to ((ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isDeviceOwnerApp(ctx.packageName)),
            "info" to mapOf(
                "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "ip" to Prefs.localIps().joinToString(", ").ifEmpty { "—" },
                "screen" to "${screen.x}x${screen.y}",
                "lastSeen" to System.currentTimeMillis(),
                "ram" to "${((memory.totalMem - memory.availMem) / 1_000_000_000.0).formatOne()} / ${(memory.totalMem / 1_000_000_000.0).formatOne()} GB",
                "storage" to "${((storage.totalBytes - storage.availableBytes) / 1_000_000_000.0).formatOne()} / ${(storage.totalBytes / 1_000_000_000.0).formatOne()} GB"
            ),
            "ts" to ServerValue.TIMESTAMP
        )
        if (note != null) data["note"] = note
        try { db.child("devices").child(pin).updateChildren(data) } catch (_: Exception) {}
    }

    /**
     * Keep Firebase writes latest-frame-only. A slow mobile connection must not build
     * a backlog of stale screenshots, otherwise the web viewer appears increasingly delayed.
     */
    private fun pushPreview(b64: String) {
        synchronized(previewLock) {
            pendingPreview = b64
            if (previewWriteInFlight) return
            previewWriteInFlight = true
        }
        flushPreview()
    }

    private fun flushPreview() {
        val next = synchronized(previewLock) {
            val value = pendingPreview
            pendingPreview = null
            if (value == null) previewWriteInFlight = false
            value
        } ?: return
        val pin = prefs?.pin
        if (pin == null) {
            synchronized(previewLock) { previewWriteInFlight = false; pendingPreview = null }
            return
        }
        db.child("previews").child(pin).setValue(
            mapOf("img" to next, "ts" to System.currentTimeMillis())
        ).addOnCompleteListener {
            val hasMore = synchronized(previewLock) {
                if (pendingPreview == null) {
                    previewWriteInFlight = false
                    false
                } else true
            }
            if (hasMore) flushPreview()
        }
    }

    /**
     * Listen to both the ordered queue and the legacy root command value.
     * A shared commandId deduplicates the same action received through both paths.
     */
    private fun listenCommands() {
        val pin = prefs?.pin ?: return
        cmdListener = object : ChildEventListener {
            override fun onChildAdded(snap: DataSnapshot, previousChildName: String?) {
                val map = snap.value as? Map<*, *>
                val action = map?.get("action") as? String
                val ts = (map?.get("ts") as? Number)?.toLong() ?: 0L
                if (map == null || action == null || !isFreshCommand(ts)) {
                    snap.ref.removeValue()
                    return
                }
                receiveCommand(action, map, ts, snap.ref)
            }
            override fun onChildChanged(snap: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snap: DataSnapshot) {}
            override fun onChildMoved(snap: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "command queue cancelled: " + error.message)
                publishCommandStatus("queue", "Firebase queue listener cancelled: " + error.message)
            }
        }
        // Durable actions are kept outside /commands/{pin}. A value listener on
        // the parent would download the entire queue whenever any child changed.
        db.child("commandQueue").child(pin).addChildEventListener(cmdListener!!)
        publishCommandStatus("ready", "Listening for ordered commands and live touch")
    }

    /**
     * Single-value live touch channel, matching the stable pre-upgrade RTDB model.
     * Each new pointer phase replaces the previous value; no push-key backlog or
     * per-event delete round-trip is created. The current gesture engine still
     * handles continuation, quick successive taps and Android callback timing.
     */
    private fun listenTouchStream() {
        val pin = prefs?.pin ?: return
        touchListener?.let { db.child("touchQueue").child(pin).removeEventListener(it) }
        touchListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                receiveTouchSnapshot(snap)
            }
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "touch value listener cancelled: " + error.message)
                publishCommandStatus("touch", "Firebase touch listener cancelled: " + error.message)
            }
        }
        db.child("touchQueue").child(pin).addValueEventListener(touchListener!!)
    }

    private fun receiveTouchSnapshot(snap: DataSnapshot) {
        val map = snap.value as? Map<*, *> ?: return
        val action = map["action"] as? String ?: return
        val ts = (map["ts"] as? Number)?.toLong() ?: 0L
        if (action !in setOf("td", "tm", "tu") || !isFreshTouch(ts, action)) return
        val x = (map["x"] as? Number)?.toInt() ?: return
        val y = (map["y"] as? Number)?.toInt() ?: return
        val identity = (map["commandId"] as? String)?.takeIf { it.isNotBlank() }
            ?: listOf(snap.key, action, ts, x, y).joinToString("|")
        val first = synchronized(processedTouchIds) {
            if (!processedTouchIds.add(identity)) false
            else {
                while (processedTouchIds.size > 1024) {
                    val iterator = processedTouchIds.iterator()
                    if (iterator.hasNext()) { iterator.next(); iterator.remove() } else break
                }
                true
            }
        }
        if (!first) return
        val kind = when (action) { "td" -> 0; "tm" -> 1; "tu" -> 2; else -> return }
        main.post {
            if (!running.get()) return@post
            val svc = RemoteService.instance
            if (svc == null) {
                // Keep the latest Firebase value eligible for replay when the
                // Accessibility service reconnects; do not consume its identity.
                synchronized(processedTouchIds) { processedTouchIds.remove(identity) }
                if (!touchWaitReported) {
                    touchWaitReported = true
                    publishCommandStatus("touch", "Waiting for Accessibility service")
                }
                return@post
            }
            touchStream(svc, kind, x, y)
        }
    }

    private fun isFreshCommand(ts: Long): Boolean =
        ts > 0L && System.currentTimeMillis() - ts in 0L..30_000L

    // Match the legacy command window, but give UP more room so a delayed release
    // cannot leave Android holding a virtual finger after a brief network stall.
    private fun isFreshTouch(ts: Long, action: String): Boolean {
        val maxAge = if (action == "tu") 15_000L else 5_000L
        return ts > 0L && System.currentTimeMillis() - ts in 0L..maxAge
    }

    private fun commandIdentity(action: String, map: Map<*, *>): String =
        (map["commandId"] as? String)?.takeIf { it.isNotBlank() }
            ?: listOf(action, map["ts"], map["x"], map["y"], map["x2"], map["y2"], map["text"], map["long"])
                .joinToString("|")

    private fun claimCommand(identity: String): Boolean =
        synchronized(processedCommandIds) {
            if (!processedCommandIds.add(identity)) return@synchronized false
            while (processedCommandIds.size > 512) {
                val iterator = processedCommandIds.iterator()
                if (iterator.hasNext()) { iterator.next(); iterator.remove() } else break
            }
            true
        }

    private fun receiveCommand(
        action: String,
        map: Map<*, *>,
        ts: Long,
        queueRef: DatabaseReference?
    ) {
        val identity = commandIdentity(action, map)
        if (!claimCommand(identity)) {
            queueRef?.removeValue()
            return
        }
        main.post { dispatchQueuedCommand(queueRef, action, map, ts, identity) }
    }

    private fun dispatchQueuedCommand(
        queueRef: DatabaseReference?,
        action: String,
        map: Map<*, *>,
        queuedAt: Long,
        identity: String
    ) {
        if (!running.get()) {
            queueRef?.removeValue()
            return
        }
        if (RemoteService.instance == null && System.currentTimeMillis() - queuedAt < 8_000L) {
            main.postDelayed({ dispatchQueuedCommand(queueRef, action, map, queuedAt, identity) }, 250L)
            return
        }
        if (RemoteService.instance != null) {
            try {
                handleCommand(action, map)
                publishCommandAck(action, identity, "Received")
            } catch (error: Exception) {
                Log.e(TAG, "command $action failed", error)
                publishCommandAck(action, identity, "Failed: " + (error.message ?: "unknown"))
            }
        } else {
            Log.w(TAG, "dropping command: accessibility service unavailable")
            publishCommandAck(action, identity, "Accessibility service unavailable")
        }
        queueRef?.removeValue()
    }

    private fun publishCommandAck(action: String, identity: String, result: String) {
        val pin = prefs?.pin ?: return
        db.child("devices").child(pin).child("lastCommand").setValue(
            mapOf(
                "commandId" to identity,
                "action" to action,
                "result" to result,
                "ts" to System.currentTimeMillis()
            )
        )
    }

    private fun publishCommandStatus(source: String, message: String) {
        val pin = prefs?.pin ?: return
        db.child("devices").child(pin).child("commandStatus").setValue(
            mapOf("source" to source, "message" to message, "ts" to System.currentTimeMillis())
        )
    }

    private fun handleCommand(action: String, map: Map<*, *>) {
        val svc = RemoteService.instance ?: return
        Log.i(TAG, "command received: $action")
        when (action) {
            "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notif" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "power" -> handlePower(svc)
            "wake" -> wakeScreen()
            "vol_up" -> volume(AudioManager.ADJUST_RAISE)
            "vol_down" -> volume(AudioManager.ADJUST_LOWER)
            "vol_mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            "stroke" -> dispatchRecordedStroke(svc, map)
            "tap" -> {
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                val long = map["long"] == true || map["long"] == "true"
                val commandId = map["commandId"] as? String
                if (long) gestureTap(svc, x, y, 650, commandId) else gestureTap(svc, x, y, 45, commandId)
            }
            "swipe" -> {
                val x1 = (map["x"] as? Number)?.toInt() ?: return
                val y1 = (map["y"] as? Number)?.toInt() ?: return
                val x2 = (map["x2"] as? Number)?.toInt() ?: return
                val y2 = (map["y2"] as? Number)?.toInt() ?: return
                val dur = (map["dur"] as? Number)?.toInt()?.coerceIn(60, 1500) ?: 220
                gestureSwipe(svc, x1, y1, x2, y2, dur, map["commandId"] as? String)
            }
            // Continuous pointer stream (emulator-like)
            "td" -> { // touch down
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 0, x, y)
            }
            "tm" -> { // touch move
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 1, x, y)
            }
            "tu" -> { // touch up
                val x = (map["x"] as? Number)?.toInt() ?: return
                val y = (map["y"] as? Number)?.toInt() ?: return
                touchStream(svc, 2, x, y)
            }
            "type" -> {
                val text = map["text"] as? String ?: return
                typeText(svc, text)
            }
            "key_enter" -> imeEnter(svc)
            "key_backspace" -> typeBackspace(svc)
            "quality" -> {
                val mode = map["mode"] as? String ?: return
                applyQuality(mode)
            }
            "clipboard_set" -> {
                val text = map["text"] as? String ?: return
                setPhoneClipboard(text)
            }
            "clipboard_get" -> getPhoneClipboard()
            "apps_list" -> publishAppList()
            "app_hide" -> setAppHidden(map["package"] as? String ?: return, true)
            "app_unhide" -> setAppHidden(map["package"] as? String ?: return, false)
            "app_uninstall" -> requestAppUninstall(map["package"] as? String ?: return)
        }
    }

    /**
     * One Firebase command represents one complete finger stroke. This avoids
     * racing independent down/move/up writes through RTDB while preserving holds.
     */
    private fun dispatchRecordedStroke(svc: AccessibilityService, map: Map<*, *>) {
        try {
            val raw = map["points"] as? List<*> ?: return
            val points = raw.take(240).mapNotNull { item ->
                val pair = item as? List<*> ?: return@mapNotNull null
                val x = (pair.getOrNull(0) as? Number)?.toInt() ?: return@mapNotNull null
                val y = (pair.getOrNull(1) as? Number)?.toInt() ?: return@mapNotNull null
                toPx(x, y)
            }
            if (points.isEmpty()) return
            val path = Path().apply {
                moveTo(points.first().first, points.first().second)
                points.drop(1).forEach { lineTo(it.first, it.second) }
                if (points.size == 1) lineTo(points.first().first + 0.1f, points.first().second + 0.1f)
            }
            val duration = ((map["dur"] as? Number)?.toLong() ?: 80L).coerceIn(1L, 60_000L)
            val id = map["commandId"] as? String
            val accepted = svc.dispatchGesture(
                GestureDescription.Builder().addStroke(
                    GestureDescription.StrokeDescription(path, 0L, duration)
                ).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        id?.let { publishCommandAck("stroke", it, "Stroke completed") }
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        publishActionResult("Touch stroke cancelled by Android")
                        id?.let { publishCommandAck("stroke", it, "Stroke cancelled") }
                    }
                },
                main
            )
            if (!accepted) {
                publishActionResult("Android refused touch stroke")
                id?.let { publishCommandAck("stroke", it, "Android refused stroke") }
            }
        } catch (e: Exception) {
            Log.w(TAG, "stroke: ${e.message}")
            publishActionResult("Touch stroke failed: ${e.message}")
        }
    }

    private fun publishActionResult(message: String) {
        val pin = prefs?.pin ?: return
        db.child("devices").child(pin).updateChildren(
            mapOf("actionResult" to message, "actionAt" to System.currentTimeMillis())
        )
    }

    private fun setPhoneClipboard(text: String) {
        val ctx = appCtx ?: return
        if (text.length > 100_000) return publishActionResult("Clipboard rejected: text is too large")
        try {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            lastRemoteClipboardText = text
            clipboard.setPrimaryClip(ClipData.newPlainText("KinoRemo", text))
            publishActionResult("Text copied to phone clipboard")
        } catch (e: Exception) {
            publishActionResult("Clipboard failed: " + e.message)
        }
    }

    private fun getPhoneClipboard() {
        val ctx = appCtx ?: return
        val pin = prefs?.pin ?: return
        try {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip
            val text = if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(ctx)?.toString()
            } else null
            when {
                text == null -> publishActionResult("Phone clipboard empty or blocked by Android")
                text.length > 100_000 -> publishActionResult("Phone clipboard too large to sync")
                else -> {
                    db.child("devices").child(pin).child("clipboard").setValue(
                        mapOf("text" to text, "ts" to System.currentTimeMillis())
                    )
                    publishActionResult("Phone clipboard sent to web")
                }
            }
        } catch (e: Exception) {
            publishActionResult("Clipboard read blocked: " + e.message)
        }
    }

    private fun publishAppList() {
        val ctx = appCtx ?: return
        val pin = prefs?.pin ?: return
        try {
            val pm = ctx.packageManager
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(ctx, AdminReceiver::class.java)
            val canHide = dpm.isDeviceOwnerApp(ctx.packageName)

            // Keep a small local inventory so a package remains visible in this manager
            // after it has been hidden and disappears from normal launcher queries.
            val inventoryPrefs = ctx.getSharedPreferences("kino_app_inventory", Context.MODE_PRIVATE)
            val remembered = org.json.JSONArray(inventoryPrefs.getString("launchable", "[]") ?: "[]")
            val known = LinkedHashMap<String, String>()
            for (i in 0 until remembered.length()) {
                val item = remembered.optJSONObject(i) ?: continue
                val packageName = item.optString("package")
                val label = item.optString("label", packageName)
                if (packageName.isNotBlank()) known[packageName] = label
            }

            pm.getInstalledApplications(0)
                .filter { it.packageName != ctx.packageName && pm.getLaunchIntentForPackage(it.packageName) != null }
                .forEach { known[it.packageName] = it.loadLabel(pm).toString() }

            val apps = known.mapNotNull { (packageName, label) ->
                if (packageName == ctx.packageName) return@mapNotNull null
                val hidden = if (canHide) {
                    try { dpm.isApplicationHidden(admin, packageName) } catch (_: Exception) { false }
                } else false
                val launchable = pm.getLaunchIntentForPackage(packageName) != null
                if (!launchable && !hidden) return@mapNotNull null
                mapOf(
                    "package" to packageName,
                    "label" to label,
                    "hidden" to hidden
                )
            }.sortedBy { it["label"].toString().lowercase() }.take(160)

            val saved = org.json.JSONArray()
            apps.forEach { app ->
                saved.put(
                    org.json.JSONObject()
                        .put("package", app["package"])
                        .put("label", app["label"])
                )
            }
            inventoryPrefs.edit().putString("launchable", saved.toString()).apply()

            db.child("devices").child(pin).updateChildren(
                mapOf("apps" to apps, "canHideApps" to canHide)
            )
            publishActionResult("Loaded " + apps.size + " launchable apps")
        } catch (e: Exception) {
            publishActionResult("Cannot list apps: " + e.message)
        }
    }

    private fun setAppHidden(packageName: String, hidden: Boolean) {
        val ctx = appCtx ?: return
        if (packageName.isBlank() || packageName == ctx.packageName) {
            return publishActionResult("Invalid app package")
        }
        try {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (!dpm.isDeviceOwnerApp(ctx.packageName)) {
                return publishActionResult("Hide/unhide needs KinoRemo to be provisioned as Device Owner")
            }
            val changed = dpm.setApplicationHidden(
                ComponentName(ctx, AdminReceiver::class.java), packageName, hidden
            )
            publishActionResult(
                if (changed) {
                    if (hidden) "App hidden: " + packageName else "App shown: " + packageName
                } else "Android refused app visibility change"
            )
            publishAppList()
        } catch (e: Exception) {
            publishActionResult("App visibility change failed: " + e.message)
        }
    }

    private fun requestAppUninstall(packageName: String) {
        val ctx = appCtx ?: return
        if (packageName.isBlank() || packageName == ctx.packageName) {
            return publishActionResult("Cannot uninstall KinoRemo or invalid package")
        }
        try {
            val info = ctx.packageManager.getApplicationInfo(packageName, 0)
            if (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) {
                return publishActionResult("System apps cannot be removed from this console")
            }
            val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
            ctx.startActivity(intent)
            publishActionResult("Uninstall confirmation opened on phone")
        } catch (e: Exception) {
            publishActionResult("Cannot start uninstall: " + e.message)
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
    private fun wakeScreen() {
        val ctx = appCtx ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) return
        try {
            val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
            val wakeLock = pm.newWakeLock(flags, "kinoremo:wake-refresh")
            wakeLock.acquire(3000L)
            main.postDelayed({
                try { if (wakeLock.isHeld) wakeLock.release() } catch (_: Exception) {}
            }, 2500L)
            publishActionResult("Wake requested")
        } catch (e: Exception) {
            publishActionResult("Wake blocked by Android: " + (e.message ?: "unknown"))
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
            } else {
                val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE
                val wl = pm.newWakeLock(flags, "kinoremo:wake")
                wl.acquire(3000)
                main.postDelayed({ try { if (wl.isHeld) wl.release() } catch (_: Exception) {} }, 2500)
            }
        } catch (_: Exception) {}
    }

    private fun toPx(x10000: Int, y10000: Int): Pair<Float, Float> {
        val ctx = appCtx ?: return 0f to 0f
        val sz = DeviceInfo.screenSize(ctx)
        val px = (x10000.coerceIn(0, 10000) / 10000f) * (sz.x - 1).coerceAtLeast(1)
        val py = (y10000.coerceIn(0, 10000) / 10000f) * (sz.y - 1).coerceAtLeast(1)
        return px to py
    }

    private fun gestureTap(svc: AccessibilityService, x: Int, y: Int, ms: Int, commandId: String? = null) {
        try {
            val (px, py) = toPx(x, y)
            val path = Path().apply { moveTo(px, py); lineTo(px + 1f, py + 1f) }
            val stroke = GestureDescription.StrokeDescription(
                path, 0, ms.toLong().coerceIn(40, 2000)
            )
            val accepted = svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d(TAG, "tap completed at $x,$y long=${ms >= 480}")
                        commandId?.let { publishCommandAck("tap", it, "Gesture completed") }
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(TAG, "tap cancelled at $x,$y")
                        publishActionResult("Tap gesture cancelled by Android")
                        commandId?.let { publishCommandAck("tap", it, "Gesture cancelled by Android") }
                    }
                },
                main
            )
            if (!accepted) {
                publishActionResult("Android refused tap gesture")
                commandId?.let { publishCommandAck("tap", it, "Android refused gesture") }
            }
        } catch (e: Exception) {
            Log.w(TAG, "tap: ${e.message}")
            publishActionResult("Tap failed: ${e.message}")
        }
    }

    private fun gestureSwipe(svc: AccessibilityService, x1: Int, y1: Int, x2: Int, y2: Int, dur: Int, commandId: String? = null) {
        try {
            val (a, b) = toPx(x1, y1)
            val (c, d) = toPx(x2, y2)
            val path = Path().apply { moveTo(a, b); lineTo(c, d) }
            val stroke = GestureDescription.StrokeDescription(
                path, 0, dur.toLong().coerceIn(60, 1500)
            )
            val accepted = svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d(TAG, "swipe completed $x1,$y1 -> $x2,$y2")
                        commandId?.let { publishCommandAck("swipe", it, "Gesture completed") }
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(TAG, "swipe cancelled $x1,$y1 -> $x2,$y2")
                        publishActionResult("Swipe gesture cancelled by Android")
                        commandId?.let { publishCommandAck("swipe", it, "Gesture cancelled by Android") }
                    }
                },
                main
            )
            if (!accepted) {
                publishActionResult("Android refused swipe gesture")
                commandId?.let { publishCommandAck("swipe", it, "Android refused gesture") }
            }
        } catch (e: Exception) {
            Log.w(TAG, "swipe: ${e.message}")
            publishActionResult("Swipe failed: ${e.message}")
        }
    }

    /** Continuous finger stream like local vitRemote (down/move/up). */
    private fun touchStream(svc: AccessibilityService, kind: Int, x: Int, y: Int) {
        if (Build.VERSION.SDK_INT < 26) {
            if (kind == 0) gestureTap(svc, x, y, 45)
            return
        }

        // The prior finger-up has been dispatched but its callback has not arrived.
        // Queue the next gesture's phases in order instead of dropping its down/move/up.
        if (gInFlight && !gActive) {
            if (gDeferredTouch.size < 256) gDeferredTouch.addLast(Triple(kind, x, y))
            return
        }

        val (px, py) = toPx(x, y)
        if (kind == 0) {
            // A second down during an active stroke is invalid unless UP is already queued.
            if (gActive && !gUp) return
            if (gInFlight) {
                if (gDeferredTouch.size < 256) gDeferredTouch.addLast(Triple(kind, x, y))
                return
            }
            beginTouch(svc, px, py)
        } else {
            if (!gActive) return
            // Only retain the newest move while Android is completing a segment.
            if (gPending.size >= 2) {
                gPending[0] = px
                gPending[1] = py
            } else {
                gPending.add(px)
                gPending.add(py)
            }
            if (kind == 2) gUp = true
            if (!gInFlight) pump(svc)
        }
    }

    private fun beginTouch(svc: AccessibilityService, px: Float, py: Float) {
        gActive = true
        gUp = false
        gPending.clear()
        gStroke = null
        gLastX = px
        gLastY = py
        gSegAt = SystemClock.uptimeMillis()
        val path = Path().apply { moveTo(px, py); lineTo(px + 0.1f, py + 0.1f) }
        dispatchStroke(svc, GestureDescription.StrokeDescription(path, 0L, 1L, true))
    }

    private fun drainDeferredTouch(svc: AccessibilityService) {
        // Drain only while no previous final segment is in flight. touchStream()
        // will naturally pause again if a queued UP starts another async segment.
        while (gDeferredTouch.isNotEmpty() && !gInFlight) {
            val event = gDeferredTouch.removeFirst()
            touchStream(svc, event.first, event.second, event.third)
        }
    }

    private val gCallback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            gInFlight = false
            val svc = RemoteService.instance
            if (svc == null) {
                resetTouch()
                gDeferredTouch.clear()
                return
            }
            if (gActive || gUp) {
                pump(svc)
            } else {
                gStroke = null
                gPending.clear()
            }
            // If the current stroke is idle between segments, feed queued events now.
            drainDeferredTouch(svc)
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            Log.w(TAG, "continuous touch stroke cancelled by Android")
            resetTouch()
            val svc = RemoteService.instance
            if (svc != null) drainDeferredTouch(svc) else gDeferredTouch.clear()
        }
    }

    private fun pump(svc: AccessibilityService) {
        if (!gActive || gInFlight || (gPending.isEmpty() && !gUp)) return
        val path = Path().apply { moveTo(gLastX, gLastY) }
        if (gPending.isEmpty()) {
            path.lineTo(gLastX + 0.1f, gLastY + 0.1f)
        } else {
            path.lineTo(gPending[0], gPending[1])
            gLastX = gPending[0]
            gLastY = gPending[1]
        }
        gPending.clear()

        // continueStroke creates a segment in a new GestureDescription; its start
        // time is relative to that new gesture, so it must begin at zero.
        val duration = (SystemClock.uptimeMillis() - gSegAt).coerceIn(8L, 180L)
        val keepGoing = !gUp
        val stroke = try {
            gStroke?.continueStroke(path, 0L, duration, keepGoing)
                ?: run {
                    resetTouch()
                    drainDeferredTouch(svc)
                    return
                }
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "cannot continue touch stroke: ${error.message}")
            resetTouch()
            drainDeferredTouch(svc)
            return
        } catch (error: IllegalStateException) {
            Log.w(TAG, "touch stroke is no longer continuable: ${error.message}")
            resetTouch()
            drainDeferredTouch(svc)
            return
        }
        if (gUp) {
            gActive = false
            gUp = false
        }
        dispatchStroke(svc, stroke)
    }

    private fun dispatchStroke(svc: AccessibilityService, stroke: GestureDescription.StrokeDescription) {
        gStroke = stroke
        gInFlight = true
        gSegAt = SystemClock.uptimeMillis()
        val accepted = try {
            svc.dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                gCallback,
                main
            )
        } catch (error: Exception) {
            Log.w(TAG, "dispatch touch stroke failed: ${error.message}")
            false
        }
        if (!accepted) {
            Log.w(TAG, "Android rejected continuous touch segment")
            resetTouch()
            drainDeferredTouch(svc)
        }
    }

    private fun resetTouch() {
        gActive = false
        gInFlight = false
        gUp = false
        gStroke = null
        gPending.clear()
    }

    private fun typeText(svc: AccessibilityService, text: String) {
        try {
            val n = svc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (n == null || !n.isEditable) {
                Log.w(TAG, "no editable focus")
                return
            }
            val cur = n.text?.toString() ?: ""
            val start = n.textSelectionStart.takeIf { it >= 0 } ?: cur.length
            val end = n.textSelectionEnd.takeIf { it >= start } ?: start
            val safeStart = start.coerceIn(0, cur.length)
            val safeEnd = end.coerceIn(safeStart, cur.length)
            val next = cur.substring(0, safeStart) + text + cur.substring(safeEnd)
            val b = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next)
            }
            if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                val cursor = safeStart + text.length
                val selection = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
                }
                n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
            }
        } catch (e: Exception) {
            Log.w(TAG, "type: ${e.message}")
        }
    }

    private fun typeBackspace(svc: AccessibilityService) {
        try {
            val n = svc.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            if (!n.isEditable) return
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
                    pushStatus("viewers_$count")
                    if (!was) scheduleCapture(50)
                } else {
                    // Quota save: stop frames, keep presence heartbeat
                    streaming.set(false)
                    pushStatus("idle_no_viewers")
                    try { db.child("previews").child(pin).removeValue() } catch (_: Exception) {}
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        db.child("viewers").child(pin).addValueEventListener(viewersListener!!)
    }

    private fun scheduleCapture(delay: Long) {
        cap.removeCallbacksAndMessages(null)
        cap.postDelayed({ captureOnce() }, delay)
    }

    private fun captureOnce() {
        if (!streaming.get() || !running.get()) return
        if (!capturing.compareAndSet(false, true)) {
            scheduleCapture(frameMs)
            return
        }
        val svc = RemoteService.instance
        if (svc == null || Build.VERSION.SDK_INT < 30) {
            capturing.set(false)
            pushStatus(if (svc == null) "no_service" else "need_android_11")
            scheduleCapture(2000)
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
                            val now = SystemClock.elapsedRealtime()
                            fpsFrames++
                            if (now - fpsWindowStart >= 1000) {
                                previewFps = (fpsFrames * 1000f / (now - fpsWindowStart)).toInt()
                                fpsFrames = 0
                                fpsWindowStart = now
                                val currentPin = prefs?.pin
                                if (currentPin != null) {
                                    db.child("devices").child(currentPin).child("fps").setValue(previewFps)
                                }
                            }
                            val tw = minOf(previewW, src.width).coerceAtLeast(120)
                            val th = (src.height.toLong() * tw / src.width).toInt().coerceAtLeast(1)
                            scaled = if (tw >= src.width) src else Bitmap.createScaledBitmap(src, tw, th, true)
                            val baos = ByteArrayOutputStream(48 * 1024)
                            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQ, baos)
                            val bytes = baos.toByteArray()
                            if (bytes.isNotEmpty() && bytes.size < 700_000) {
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
                            if (streaming.get() && running.get()) scheduleCapture(frameMs)
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        capturing.set(false)
                        val d = when (errorCode) {
                            3 -> (frameMs / 2).coerceAtLeast(40) // interval too short
                            else -> 400L
                        }
                        if (streaming.get() && running.get()) scheduleCapture(d)
                    }
                }
            )
        } catch (e: Exception) {
            capturing.set(false)
            scheduleCapture(500)
        }
    }
}
