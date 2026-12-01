package com.aptech.kinoremo

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cloud presence + command channel via Firebase Realtime Database.
 * Keeps /devices/{pin} alive and listens to /commands/{pin} + /viewers/{pin}.
 */
object CloudBridge {
    private const val TAG = "KinoRemoCloud"
    private val db by lazy {
        FirebaseDatabase.getInstance("https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app").reference
    }

    private var appCtx: Context? = null
    private var prefs: Prefs? = null
    private val handler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private var cmdListener: ValueEventListener? = null
    private var viewersListener: ValueEventListener? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        prefs = Prefs(ctx)
        if (prefs!!.cloudEnabled) start()
    }

    fun setEnabled(on: Boolean) {
        if (on) start() else stop()
    }

    fun forceUpdatePresence() {
        if (running.get()) pushPresence()
    }

    private fun start() {
        if (!running.compareAndSet(false, true)) return
        Log.i(TAG, "CloudBridge started")
        pushPresence()
        listenCommands()
        listenViewers()
        scheduleHeartbeat()
    }

    private fun stop() {
        if (!running.compareAndSet(true, false)) return
        val pin = prefs?.pin ?: return
        cmdListener?.let { db.child("commands").child(pin).removeEventListener(it) }
        viewersListener?.let { db.child("viewers").child(pin).removeEventListener(it) }
        cmdListener = null
        viewersListener = null
        db.child("devices").child(pin).removeValue()
        Log.i(TAG, "CloudBridge stopped")
    }

    private fun scheduleHeartbeat() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!running.get()) return
                pushPresence()
                handler.postDelayed(this, 20_000)
            }
        }, 20_000)
    }

    private fun pushPresence() {
        val p = prefs ?: return
        val pin = p.pin
        val ips = Prefs.localIps()
        val localUrl = ips.firstOrNull()?.let { "http://$it:${p.port}" }

        val info = mapOf(
            "model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ip" to (ips.joinToString(", ").ifEmpty { "—" }),
            "lastSeen" to System.currentTimeMillis()
        )

        val data = hashMapOf<String, Any?>(
            "status" to if (RemoteService.instance?.running == true) "online" else "standby",
            "info" to info,
            "localUrl" to localUrl,
            "ts" to ServerValue.TIMESTAMP
        )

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
                if (System.currentTimeMillis() - ts > 15_000) return // ignore old

                Log.i(TAG, "cmd: $action")
                val svc = RemoteService.instance ?: return
                when (action) {
                    "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    "power" -> {
                        // Prefer lock screen on modern Android, fallback to power dialog
                        if (Build.VERSION.SDK_INT >= 28) {
                            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                        } else {
                            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                        }
                    }
                    "tap" -> {
                        // Tap is currently only fully supported via local WebSocket.
                        // Cloud tap can be extended later with gesture dispatch.
                        Log.i(TAG, "tap command received (x=${map["x"]}, y=${map["y"]}) – local WS preferred for precision")
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "cmd listener cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(cmdListener!!)
    }

    private fun listenViewers() {
        val pin = prefs?.pin ?: return
        val ref = db.child("viewers").child(pin)
        viewersListener = object : ValueEventListener {
            override fun onDataChange(snap: DataSnapshot) {
                val count = snap.childrenCount
                Log.i(TAG, "viewers: $count")
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(viewersListener!!)
    }
}
