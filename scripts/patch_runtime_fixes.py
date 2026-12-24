#!/usr/bin/env python3
"""Apply final runtime fixes after the existing feature patches are assembled."""
from pathlib import Path

EXTRA = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
CLOUD = Path("app/src/main/java/com/aptech/kinoremo/CloudBridge.kt")
REMOTE = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")


def replace_function(text, signature, replacement):
    start = text.find(signature)
    if start < 0:
        raise SystemExit("missing function: " + signature)
    brace = text.find("{", start)
    if brace < 0:
        raise SystemExit("missing body: " + signature)
    depth = 0
    quote = None
    escaped = False
    for i in range(brace, len(text)):
        ch = text[i]
        if quote:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[:start] + replacement.rstrip() + text[i + 1:]
    raise SystemExit("unbalanced function: " + signature)


def add_import(text, name, after="import android.media.MediaPlayer\n"):
    imp = "import " + name + "\n"
    if imp.strip() not in text:
        if after not in text:
            raise SystemExit("import anchor missing: " + after.strip())
        text = text.replace(after, after + imp, 1)
    return text


def add_before_object_end(text, block, marker):
    if marker in text:
        return text
    pos = text.rfind("\n}")
    if pos < 0:
        raise SystemExit("object closing brace not found")
    return text[:pos] + "\n" + block.rstrip() + text[pos:]


extra = EXTRA.read_text()
# Keep the uninstall action wired even if an earlier optional patch did not run.
uninstallAction = '"anti_uninstall_off" -> { setAntiUninstall(false); true }'
uninstallRoute = '"uninstall_self" -> { selfUninstall(); true }'
if uninstallRoute not in extra:
    if uninstallAction not in extra:
        raise SystemExit("anti_uninstall_off action anchor missing for uninstall route")
    extra = extra.replace(uninstallAction, uninstallAction + "\n                " + uninstallRoute, 1)

listenOffAction = '"walkie_listen_off" -> { setWalkieListen(false); true }'
if '"walkie_listen_ping"' not in extra:
    if listenOffAction not in extra:
        raise SystemExit("walkie_listen_off action anchor missing")
    extra = extra.replace(
        listenOffAction,
        listenOffAction + '\n                "walkie_listen_ping" -> { touchWalkieListen(); true }',
        1,
    )
for imp in (
    "android.media.AudioRecord",
    "android.media.AudioFormat",
    "java.util.concurrent.atomic.AtomicLong",
):
    extra = add_import(extra, imp)

field_anchor = "    private var walkieRecorder: MediaRecorder? = null\n"
fields = """    private val walkieCaptureLock = Any()
    private val walkieSessionId = AtomicLong(0L)
    private val walkieSequence = AtomicLong(0L)
    @Volatile private var walkieCaptureRunning = false
    @Volatile private var lastWalkieListenHeartbeatAt = 0L
    @Volatile private var walkieAudioRecord: AudioRecord? = null
    @Volatile private var walkieCaptureThread: Thread? = null
    private val audioVolumeLock = Any()
    private val activeAudioVolumeModes = mutableSetOf<String>()
    private var savedAudioVolume = -1
    @Volatile private var lastWalkieSpeakAt = 0L
    private val walkieHtWatchdog = object : Runnable {
        override fun run() {
            val last = lastWalkieSpeakAt
            if (last <= 0L) return
            if (System.currentTimeMillis() - last >= 1800L) {
                stopWalkieSpeak()
            } else {
                main.postDelayed(this, 350L)
            }
        }
    }
    private val walkieListenWatchdog = object : Runnable {
        override fun run() {
            if (!walkieCaptureRunning) return
            if (System.currentTimeMillis() - lastWalkieListenHeartbeatAt > 15000L) {
                Log.i(TAG, "walkie listen stopped: web heartbeat expired")
                setWalkieListen(false)
            } else {
                main.postDelayed(this, 5000L)
            }
        }
    }
"""
if "private val walkieCaptureLock = Any()" not in extra:
    if field_anchor not in extra:
        raise SystemExit("walkieRecorder insertion anchor missing")
    extra = extra.replace(field_anchor, field_anchor + fields, 1)

volume_methods = r"""
    private fun acquireAudioVolume(mode: String) {
        val am = audioManager() ?: return
        synchronized(audioVolumeLock) {
            val firstForMode = activeAudioVolumeModes.add(mode)
            if (firstForMode && activeAudioVolumeModes.size == 1) {
                val stored = try { sp()?.getInt("audio_volume_saved", -1) ?: -1 } catch (_: Exception) { -1 }
                savedAudioVolume = if (stored >= 0) stored else am.getStreamVolume(AudioManager.STREAM_MUSIC)
                try {
                    sp()?.edit()
                        ?.putInt("audio_volume_saved", savedAudioVolume)
                        ?.putBoolean("audio_volume_boost_active", true)
                        ?.apply()
                } catch (_: Exception) {}
            }
            try {
                if (firstForMode || am.getStreamVolume(AudioManager.STREAM_MUSIC) != am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) {
                    am.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        am.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                        0
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "audio volume boost failed: " + e.message)
            }
        }
    }

    private fun releaseAudioVolume(mode: String) {
        val am = audioManager() ?: return
        synchronized(audioVolumeLock) {
            activeAudioVolumeModes.remove(mode)
            if (activeAudioVolumeModes.isNotEmpty()) return
            val saved = if (savedAudioVolume >= 0) savedAudioVolume else
                try { sp()?.getInt("audio_volume_saved", -1) ?: -1 } catch (_: Exception) { -1 }
            if (saved >= 0) {
                try {
                    am.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        saved.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)),
                        0
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "audio volume restore failed: " + e.message)
                }
            }
            savedAudioVolume = -1
            try {
                sp()?.edit()
                    ?.remove("audio_volume_saved")
                    ?.putBoolean("audio_volume_boost_active", false)
                    ?.apply()
            } catch (_: Exception) {}
        }
    }

    fun restoreAudioVolumeIfNeeded() {
        val am = audioManager() ?: return
        synchronized(audioVolumeLock) {
            if (activeAudioVolumeModes.isNotEmpty()) return
            val prefs = sp() ?: return
            val active = try { prefs.getBoolean("audio_volume_boost_active", false) } catch (_: Exception) { false }
            if (!active) return
            val saved = try { prefs.getInt("audio_volume_saved", -1) } catch (_: Exception) { -1 }
            if (saved >= 0) {
                try {
                    am.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        saved.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)),
                        0
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "stale audio volume restore failed: " + e.message)
                }
            }
            savedAudioVolume = -1
            try {
                prefs.edit().remove("audio_volume_saved")
                    .putBoolean("audio_volume_boost_active", false).apply()
            } catch (_: Exception) {}
        }
    }
"""
extra = add_before_object_end(extra, volume_methods, "private fun acquireAudioVolume(mode: String)")
init_anchor = '            pinnedPkg = sp.getString("pinned", null)\n'
if "            restoreAudioVolumeIfNeeded()\n" not in extra:
    if init_anchor not in extra:
        raise SystemExit("ExtraControl.init volume restore anchor missing")
    extra = extra.replace(init_anchor, init_anchor + "            restoreAudioVolumeIfNeeded()\n", 1)

police_func = r"""
    private fun setPoliceStrobe(on: Boolean) {
        val c = ctx ?: return
        if (on) {
            if (strobeOn) return
            strobeOn = true
            strobePattern = 0
            acquireAudioVolume("police")
            try { sirenPlayer?.release() } catch (_: Exception) {}
            sirenPlayer = null
            try {
                val mp = MediaPlayer.create(c, R.raw.siren_police)
                if (mp != null) {
                    mp.isLooping = true
                    try { mp.setVolume(1f, 1f) } catch (_: Exception) {}
                    mp.start()
                    sirenPlayer = mp
                } else {
                    Log.w(TAG, "siren raw missing")
                    releaseAudioVolume("police")
                }
            } catch (e: Exception) {
                Log.w(TAG, "siren play failed: " + e.message)
                releaseAudioVolume("police")
            }
            main.removeCallbacks(strobeTick)
            main.post(strobeTick)
            push("extra", mapOf("policeStrobe" to true, "ts" to System.currentTimeMillis()))
        } else {
            strobeOn = false
            main.removeCallbacks(strobeTick)
            try { setTorch(false) } catch (_: Exception) {}
            try { sirenPlayer?.stop() } catch (_: Exception) {}
            try { sirenPlayer?.release() } catch (_: Exception) {}
            sirenPlayer = null
            releaseAudioVolume("police")
            push("extra", mapOf("policeStrobe" to false, "ts" to System.currentTimeMillis()))
        }
    }
"""
extra = replace_function(extra, "    private fun setPoliceStrobe(", police_func)

walkie_listen_func = r"""
    private fun touchWalkieListen() {
        if (walkieCaptureRunning) lastWalkieListenHeartbeatAt = System.currentTimeMillis()
    }

    private fun setWalkieListen(on: Boolean) {
        if (on) {
            val c = ctx ?: return
            val session: Long
            synchronized(walkieCaptureLock) {
                if (walkieCaptureRunning) return
                walkieCaptureRunning = true
                walkieListening = true
                lastWalkieListenHeartbeatAt = System.currentTimeMillis()
                session = walkieSessionId.incrementAndGet()
            }
            main.removeCallbacks(walkieListenWatchdog)
            main.postDelayed(walkieListenWatchdog, 5000L)
            val thread = Thread({
                var recorder: AudioRecord? = null
                var listenError: String? = null
                try {
                    if (Build.VERSION.SDK_INT >= 23 &&
                        c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                    ) {
                        throw SecurityException("RECORD_AUDIO permission is not granted")
                    }
                    val sampleRate = 16000
                    val minBytes = AudioRecord.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    if (minBytes <= 0) throw IllegalStateException("AudioRecord buffer unavailable: " + minBytes)
                    val audioRecord = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        maxOf(minBytes * 2, 5120)
                    )
                    recorder = audioRecord
                    if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                        throw IllegalStateException("AudioRecord initialization failed")
                    }
                    synchronized(walkieCaptureLock) {
                        if (!walkieCaptureRunning || walkieSessionId.get() != session) {
                            return@Thread
                        }
                        walkieAudioRecord = audioRecord
                    }
                    audioRecord.startRecording()
                    val devicePin = pin() ?: throw IllegalStateException("Device PIN unavailable")
                    push("extra", mapOf("walkieListen" to true, "ts" to System.currentTimeMillis()))
                    val samples = ShortArray(640)
                    while (walkieCaptureRunning && walkieSessionId.get() == session) {
                        val count = audioRecord.read(samples, 0, samples.size)
                        if (count > 0) {
                            val bytes = ByteArray(count * 2)
                            for (i in 0 until count) {
                                val value = samples[i].toInt()
                                bytes[i * 2] = (value and 0xff).toByte()
                                bytes[i * 2 + 1] = ((value ushr 8) and 0xff).toByte()
                            }
                            val packet = mapOf(
                                "data" to Base64.encodeToString(bytes, Base64.NO_WRAP),
                                "mime" to "audio/pcm;rate=16000;channels=1;format=s16le",
                                "ts" to System.currentTimeMillis(),
                                "seq" to walkieSequence.incrementAndGet()
                            )
                            db.child("wt_up").child(devicePin).push().setValue(packet)
                        } else if (count < 0) {
                            throw IllegalStateException("AudioRecord read failed: " + count)
                        }
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "walkie mic access: " + e.message)
                    listenError = "mic_permission_or_background_restriction: " + (e.message ?: "")
                } catch (e: Exception) {
                    Log.w(TAG, "walkie capture: " + e.message)
                    listenError = e.message ?: "capture_failed"
                } finally {
                    try {
                        val activeRecorder = recorder
                        if (activeRecorder != null && activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
                    } catch (_: Exception) {}
                    try { recorder?.release() } catch (_: Exception) {}
                    synchronized(walkieCaptureLock) {
                        if (walkieAudioRecord === recorder) walkieAudioRecord = null
                        if (walkieSessionId.get() == session) {
                            walkieCaptureRunning = false
                            walkieListening = false
                            lastWalkieListenHeartbeatAt = 0L
                            main.removeCallbacks(walkieListenWatchdog)
                            if (walkieCaptureThread === Thread.currentThread()) walkieCaptureThread = null
                        }
                    }
                    if (walkieSessionId.get() == session) {
                        val status = mutableMapOf<String, Any>(
                            "walkieListen" to false,
                            "ts" to System.currentTimeMillis()
                        )
                        listenError?.let { status["walkieListenError"] = it }
                        push("extra", status)
                    }
                }
            }, "kino-walkie-audio")
            synchronized(walkieCaptureLock) { walkieCaptureThread = thread }
            thread.start()
            push("extra", mapOf("walkieListen" to "starting", "ts" to System.currentTimeMillis()))
        } else {
            val recorder: AudioRecord?
            val thread: Thread?
            synchronized(walkieCaptureLock) {
                walkieSessionId.incrementAndGet()
                walkieCaptureRunning = false
                walkieListening = false
                lastWalkieListenHeartbeatAt = 0L
                main.removeCallbacks(walkieListenWatchdog)
                recorder = walkieAudioRecord
                thread = walkieCaptureThread
                walkieAudioRecord = null
                walkieCaptureThread = null
            }
            try { recorder?.stop() } catch (_: Exception) {}
            try { thread?.interrupt() } catch (_: Exception) {}
            push("extra", mapOf("walkieListen" to false, "ts" to System.currentTimeMillis()))
            try { pin()?.let { db.child("wt_up").child(it).removeValue() } } catch (_: Exception) {}
        }
    }
"""
extra = replace_function(extra, "    private fun setWalkieListen(", walkie_listen_func)
if "private fun flushWalkieClip()" in extra:
    extra = replace_function(extra, "    private fun flushWalkieClip(", "    private fun flushWalkieClip() {\n        // Replaced by the persistent AudioRecord loop.\n    }")

play_func = r"""
    private fun playWalkieSpeak(data: String?, mime: String?) {
        if (data.isNullOrBlank()) return
        if (mime?.startsWith("audio/pcm") != true) {
            push("extra", mapOf("walkieSpeak" to "unsupported_audio_format", "ts" to System.currentTimeMillis()))
            return
        }
        val pcm = try { Base64.decode(data, Base64.DEFAULT) } catch (_: Exception) { return }
        if (pcm.isEmpty()) return
        acquireAudioVolume("ht")
        lastWalkieSpeakAt = System.currentTimeMillis()
        main.removeCallbacks(walkieHtWatchdog)
        main.postDelayed(walkieHtWatchdog, 1800L)
        walkiePlaybackHandler.post {
            try {
                var track = walkiePlaybackTrack
                if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                    val sampleRate = 16000
                    val minBytes = AudioTrack.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                    ).let { if (it > 0) it else 6400 }
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(maxOf(minBytes * 2, 6400))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    if (track.state != AudioTrack.STATE_INITIALIZED) {
                        try { track.release() } catch (_: Exception) {}
                        walkiePlaybackTrack = null
                        push("extra", mapOf("walkieSpeak" to "audio_output_unavailable", "ts" to System.currentTimeMillis()))
                        return@post
                    }
                    walkiePlaybackTrack = track
                }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                var offset = 0
                while (offset < pcm.size) {
                    val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                }
            } catch (e: Exception) {
                Log.w(TAG, "walkie PCM playback: " + e.message)
            }
        }
        push("extra", mapOf("walkieSpeak" to true, "ts" to System.currentTimeMillis()))
    }
"""

stop_func = r"""
    private fun stopWalkieSpeak() {
        lastWalkieSpeakAt = 0L
        main.removeCallbacks(walkieHtWatchdog)
        walkiePlaybackHandler.post {
            val track = walkiePlaybackTrack
            walkiePlaybackTrack = null
            try { track?.pause() } catch (_: Exception) {}
            try { track?.flush() } catch (_: Exception) {}
            try { track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
            releaseAudioVolume("ht")
            push("extra", mapOf("walkieSpeak" to false, "ts" to System.currentTimeMillis()))
        }
    }
"""

extra = replace_function(extra, "    private fun playWalkieSpeak(", play_func)
if "private fun stopWalkieSpeak()" in extra:
    extra = replace_function(extra, "    private fun stopWalkieSpeak()", stop_func)
else:
    extra = add_before_object_end(extra, stop_func, "private fun stopWalkieSpeak()")

uninstall_func = r"""
    private fun selfUninstall() {
        val c = ctx ?: return
        val dpm = try {
            c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        } catch (_: Exception) { null }
        val isOwner = try {
            Build.VERSION.SDK_INT >= 24 && dpm?.isDeviceOwnerApp(c.packageName) == true
        } catch (_: Exception) { false }
        if (isOwner) {
            push("extra", mapOf("uninstallSelf" to "blocked_device_owner", "ts" to System.currentTimeMillis()))
            return
        }
        try { setAntiUninstall(false) } catch (_: Exception) {}
        try { pinApp(null) } catch (_: Exception) {}
        try { stopLockOverlay() } catch (_: Exception) {}
        try {
            val admin = ComponentName(c, AdminReceiver::class.java)
            if (dpm?.isAdminActive(admin) == true) dpm.removeActiveAdmin(admin)
        } catch (e: Exception) {
            Log.w(TAG, "remove device admin: " + e.message)
        }
        push("extra", mapOf("uninstallSelf" to "system_confirmation_opening", "ts" to System.currentTimeMillis()))
        main.postDelayed({
            try {
                val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + c.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "open package installer: " + e.message)
                try {
                    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    c.startActivity(fallback)
                    push("extra", mapOf("uninstallSelf" to "app_details_fallback", "ts" to System.currentTimeMillis()))
                } catch (fallbackError: Exception) {
                    Log.w(TAG, "open app details fallback: " + fallbackError.message)
                    push("extra", mapOf("uninstallSelf" to "failed_to_open", "detail" to (fallbackError.message ?: e.message ?: ""), "ts" to System.currentTimeMillis()))
                }
            }
        }, 450L)
    }
"""
if "private fun selfUninstall()" in extra:
    extra = replace_function(extra, "    private fun selfUninstall()", uninstall_func)
else:
    extra = add_before_object_end(extra, uninstall_func, "private fun selfUninstall()")

reboot_func = r"""
    private fun rebootPhone() {
        val c = ctx ?: return
        push("extra", mapOf("reboot" to "requested", "ts" to System.currentTimeMillis()))
        io.execute {
            var rootSent = false
            try {
                val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "reboot"))
                if (process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    rootSent = process.exitValue() == 0
                } else {
                    try { process.destroy() } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
            if (rootSent) {
                push("extra", mapOf("reboot" to "root_command_sent", "ts" to System.currentTimeMillis()))
                return@execute
            }
            main.post {
                try {
                    val dpm = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    val admin = ComponentName(c, AdminReceiver::class.java)
                    if (Build.VERSION.SDK_INT >= 24 && dpm.isDeviceOwnerApp(c.packageName)) {
                        dpm.reboot(admin)
                        push("extra", mapOf("reboot" to "device_owner_reboot_sent", "ts" to System.currentTimeMillis()))
                        return@post
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "DevicePolicyManager reboot unavailable: " + e.message)
                }
                try {
                    val service = RemoteService.instance
                    if (service != null) {
                        service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                        push("extra", mapOf("reboot" to "manual_confirmation_required", "ts" to System.currentTimeMillis()))
                    } else {
                        push("extra", mapOf("reboot" to "manual_confirmation_required", "detail" to "Accessibility service is not connected", "ts" to System.currentTimeMillis()))
                    }
                } catch (e: Exception) {
                    push("extra", mapOf("reboot" to "manual_confirmation_required", "detail" to (e.message ?: ""), "ts" to System.currentTimeMillis()))
                }
            }
        }
    }
"""
if "private fun rebootPhone()" in extra:
    extra = replace_function(extra, "    private fun rebootPhone()", reboot_func)

if extra.count("{") != extra.count("}"):
    raise SystemExit("ExtraControl brace mismatch after runtime patch")
EXTRA.write_text(extra)

# Remove the previous broad accessibility auto-clicker. Android's installer confirmation remains local.
remote = REMOTE.read_text()
for signature in ("    fun scheduleUninstallClicks()", "    private fun tryClickUninstallUi()"):
    if signature in remote:
        remote = replace_function(remote, signature, "")
remote = remote.replace("    private var uninstallTries = 0\n", "")
REMOTE.write_text(remote)

cloud = CLOUD.read_text()
# Live HT frames use the established commands/{pin} listener. Do not discard them
# solely because browser and phone wall clocks differ by more than the generic command TTL.
cloud = cloud.replace(
    "if (ts <= 0 || System.currentTimeMillis() - ts > 25_000) return",
    'if (ts <= 0 || (action != "walkie_speak" && System.currentTimeMillis() - ts > 25_000)) return',
    1,
)
if "import com.google.firebase.database.ChildEventListener" not in cloud:
    marker = "import com.google.firebase.database.DataSnapshot\n"
    if marker not in cloud:
        raise SystemExit("CloudBridge import anchor missing")
    cloud = cloud.replace(marker, "import com.google.firebase.database.ChildEventListener\n" + marker, 1)
if "private var walkieDownListener: ChildEventListener? = null" not in cloud:
    marker = "    private var cmdListener: ValueEventListener? = null\n"
    if marker not in cloud:
        raise SystemExit("CloudBridge listener field anchor missing")
    cloud = cloud.replace(marker, marker + "    private var walkieDownListener: ChildEventListener? = null\n", 1)

listener_method = r"""
    private fun listenWalkieDown() {
        val pin = prefs?.pin ?: return
        walkieDownListener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val map = snapshot.value as? Map<*, *>
                if (map == null) {
                    snapshot.ref.removeValue()
                    return
                }
                val action = map["action"] as? String
                val ts = (map["ts"] as? Number)?.toLong() ?: 0L
                // The web browser and Android phone may have slightly different system clocks.
                // Queue entries are consumed and deleted, so do not discard valid live packets by comparing clocks.
                if (action != "walkie_speak" && action != "walkie_speak_off") {
                    snapshot.ref.removeValue()
                    return
                }
                main.post {
                    try {
                        if (action == "walkie_speak" || action == "walkie_speak_off") {
                            ExtraControl.handle(action, map, RemoteService.instance)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "walkie queue: " + e.message)
                    } finally {
                        snapshot.ref.removeValue()
                    }
                }
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "walkie queue cancelled: " + error.message)
            }
        }
        db.child("walkie_down").child(pin).addChildEventListener(walkieDownListener!!)
    }

"""
if "private fun listenWalkieDown()" not in cloud:
    marker = "    private fun listenCommands() {"
    if marker not in cloud:
        raise SystemExit("CloudBridge listenCommands insertion anchor missing")
    cloud = cloud.replace(marker, listener_method + marker, 1)

start_anchor = "        listenCommands()\n"
if "        listenWalkieDown()\n" not in cloud:
    if start_anchor not in cloud:
        raise SystemExit("CloudBridge start listener anchor missing")
    cloud = cloud.replace(start_anchor, start_anchor + "        listenWalkieDown()\n", 1)

remove_anchor = '            cmdListener?.let { db.child("commands").child(pin).removeEventListener(it) }\n'
if "walkieDownListener?.let" not in cloud:
    if remove_anchor not in cloud:
        raise SystemExit("CloudBridge stop listener anchor missing")
    cloud = cloud.replace(
        remove_anchor,
        remove_anchor + '            walkieDownListener?.let { db.child("walkie_down").child(pin).removeEventListener(it) }\n',
        1,
    )

null_anchor = "        cmdListener = null; viewersListener = null; qualityListener = null\n"
if "cmdListener = null; walkieDownListener = null" not in cloud:
    if null_anchor not in cloud:
        raise SystemExit("CloudBridge listener reset anchor missing")
    cloud = cloud.replace(
        null_anchor,
        "        cmdListener = null; walkieDownListener = null; viewersListener = null; qualityListener = null\n",
        1,
    )

clip_anchor = '            db.child("clipboard").child(pin).removeValue()\n'
if 'db.child("walkie_down").child(pin).removeValue()' not in cloud:
    if clip_anchor not in cloud:
        raise SystemExit("CloudBridge path cleanup anchor missing")
    cloud = cloud.replace(
        clip_anchor,
        clip_anchor + '            db.child("walkie_down").child(pin).removeValue()\n',
        1,
    )
if 'ExtraControl.handle("walkie_speak_off"' not in cloud:
    anchor = "        cmdListener = null; walkieDownListener = null; viewersListener = null; qualityListener = null\n"
    cloud = cloud.replace(
        anchor,
        anchor
        + '        try { ExtraControl.handle("walkie_listen_off", emptyMap<String, Any>(), RemoteService.instance) } catch (_: Exception) {}\n'
        + '        try { ExtraControl.handle("walkie_speak_off", emptyMap<String, Any>(), RemoteService.instance) } catch (_: Exception) {}\n',
        1,
    )

if "listenWalkieDown()" not in cloud or "walkieDownListener" not in cloud:
    raise SystemExit("CloudBridge walkie child listener was not installed")
if cloud.count("{") != cloud.count("}"):
    raise SystemExit("CloudBridge brace mismatch after runtime patch")
CLOUD.write_text(cloud)

print("Runtime fixes applied: volume lease, persistent AudioRecord, ordered HT queues, safe uninstall confirmation and supported reboot paths.")
