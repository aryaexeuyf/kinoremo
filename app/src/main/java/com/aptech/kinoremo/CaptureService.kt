package com.aptech.kinoremo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import com.google.firebase.database.FirebaseDatabase
import android.util.Base64
import android.media.AudioRecord
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioFormat
import android.media.AudioAttributes






import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.IBinder
import android.view.Surface
import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * MediaProjection service:
 * - H.264 path for local WebServer (legacy)
 * - ImageReader JPEG path for Firebase / GitHub Pages web mirror (v2)
 */
class CaptureService : Service() {

    companion object {
        @Volatile var instance: CaptureService? = null
            private set

        fun start(ctx: Context, code: Int, data: Intent) {
            val i = Intent(ctx, CaptureService::class.java).putExtra("code", code).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, CaptureService::class.java))
        }

        const val MSG_CONFIG = 3
        const val MSG_FRAME = 4
    }

    // Keep ImageReader bitmap/JPEG work off the MediaCodec callback thread.
    private val thread = HandlerThread("kino-enc").apply { start() }
    private val h = Handler(thread.looper)
    private val jpegThread = HandlerThread("kino-jpeg").apply { start() }
    private val jpegHandler = Handler(jpegThread.looper)

    @Volatile private var projection: MediaProjection? = null
    // Android 14+ allows exactly one createVirtualDisplay() per projection session.
    // Both transports reuse this display and only switch its output Surface.
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var attachedSurface: Surface? = null
    private var displayW = 0
    private var displayH = 0
    private var displayDpi = 0
    private var displayListenerRegistered = false
    private var jpegReader: ImageReader? = null
    private var jpegW = 0
    private var jpegH = 0
    private var jpegQuality = 42
    @Volatile private var lastJpegBytes: ByteArray? = null
    @Volatile private var lastJpegAt = 0L
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    @Volatile private var jpegStreaming = false

    // Playback audio is captured only after the user explicitly enables Mirror Audio.
    // Android 10+ limits this API to apps whose playback capture policy permits capture.
    @Volatile private var playbackAudioEnabled = false
    @Volatile private var playbackAudioRecord: AudioRecord? = null
    @Volatile private var playbackAudioThread: Thread? = null

    private var wantW = 0
    private var encoderW = 0
    private var encoderH = 0
    private var kbps = 2000
    private var fps = 30
    private var curKey = ""
    @Volatile var config: ByteArray? = null
        private set
    @Volatile var encMs = 0f
        private set

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            h.post {
                if (projection != null) {
                    if (jpegStreaming) ensureJpegMirrorNow(jpegW.takeIf { it > 0 } ?: 480, jpegQuality)
                    else if (wantW > 0) reconfigure()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        val code = intent?.getIntExtra("code", 0) ?: 0
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (projection != null) return START_NOT_STICKY
        if (data == null) {
            CloudBridge.onProjectionDenied()
            stopSelf()
            return START_NOT_STICKY
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = try { mpm.getMediaProjection(code, data) } catch (_: Exception) { null }
        if (p == null) {
            CloudBridge.onProjectionDenied()
            stopSelf()
            return START_NOT_STICKY
        }
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { h.post { release() }; stopSelf() }
        }, h)
        projection = p
        instance = this
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, h)
        displayListenerRegistered = true
        RemoteService.instance?.onCaptureChanged()
        CloudBridge.onProjectionReady()
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("cap", "Screen streaming", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "cap")
        } else @Suppress("DEPRECATION") Notification.Builder(this)
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = b.setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("KinoRemo")
            .setContentText("Screen streaming ready · by APTECH Dev")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)
    }

    override fun onDestroy() {
        instance = null
        if (displayListenerRegistered) {
            try { (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener) } catch (_: Exception) {}
            displayListenerRegistered = false
        }
        h.post {
            release()
            val oldProjection = projection
            projection = null
            try { oldProjection?.stop() } catch (_: Exception) {}
        }
        thread.quitSafely()
        jpegThread.quitSafely()
        RemoteService.instance?.onCaptureChanged()
        CloudBridge.onProjectionLost()
        super.onDestroy()
    }

    fun setStream(w: Int, kbps: Int, fps: Int) = h.post {
        wantW = w; this.kbps = kbps; this.fps = fps
        reconfigure()
    }

    fun requestKeyFrame() = h.post {
        try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) {}
    }

    fun hasProjection(): Boolean = projection != null

    /** Starts/stops opt-in playback capture. Requires an active MediaProjection consent session. */
    fun setPlaybackAudioCapture(enabled: Boolean) = h.post {
        if (enabled) startPlaybackAudioCaptureNow() else stopPlaybackAudioCaptureNow()
    }

    private fun startPlaybackAudioCaptureNow() {
        if (Build.VERSION.SDK_INT < 29) {
            pushPlaybackAudioStatus(false, "unsupported_android_version")
            return
        }
        val activeProjection = projection ?: run {
            pushPlaybackAudioStatus(false, "projection_required")
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pushPlaybackAudioStatus(false, "record_audio_permission_required")
            return
        }
        if (playbackAudioEnabled && playbackAudioRecord?.state == AudioRecord.STATE_INITIALIZED) return

        stopPlaybackAudioCaptureNow()
        try {
            val playbackConfig = AudioPlaybackCaptureConfiguration.Builder(activeProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .build()
            val sampleRate = 16000
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minBytes = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setAudioPlaybackCaptureConfig(playbackConfig)
                .setBufferSizeInBytes(maxOf(minBytes * 2, 6400))
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                try { record.release() } catch (_: Exception) {}
                pushPlaybackAudioStatus(false, "audio_capture_unavailable")
                return
            }
            record.startRecording()
            playbackAudioRecord = record
            playbackAudioEnabled = true
            pushPlaybackAudioStatus(true, "capturing")
            val worker = Thread({
                val buffer = ByteArray(3200) // 100 ms at 16 kHz, mono, PCM16
                try {
                    while (playbackAudioEnabled && playbackAudioRecord === record) {
                        val count = try {
                            record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                        } catch (_: Exception) { AudioRecord.ERROR_INVALID_OPERATION }
                        if (count > 0) {
                            pushPlaybackAudioChunk(buffer.copyOf(count))
                        } else if (count == AudioRecord.ERROR_DEAD_OBJECT) {
                            break
                        }
                    }
                } catch (e: Exception) {
                    Log.w("KinoRemoCapture", "Playback audio stopped: ${e.message}")
                } finally {
                    val wasActiveRecord = playbackAudioRecord === record
                    if (wasActiveRecord) {
                        playbackAudioRecord = null
                        playbackAudioEnabled = false
                    }
                    if (playbackAudioThread === Thread.currentThread()) playbackAudioThread = null
                    try { record.stop() } catch (_: Exception) {}
                    try { record.release() } catch (_: Exception) {}
                    if (wasActiveRecord) pushPlaybackAudioStatus(false, "stopped")
                }
            }, "kino-playback-audio").apply { isDaemon = true }
            playbackAudioThread = worker
            worker.start()
        } catch (e: Exception) {
            playbackAudioEnabled = false
            stopPlaybackAudioCaptureNow()
            Log.w("KinoRemoCapture", "Playback audio init failed: ${e.message}")
            pushPlaybackAudioStatus(false, "capture_failed")
        }
    }

    private fun stopPlaybackAudioCaptureNow() {
        playbackAudioEnabled = false
        val record = playbackAudioRecord
        playbackAudioRecord = null
        try { record?.stop() } catch (_: Exception) {}
        // The worker owns final release after read() returns.
        if (record == null) {
            try { playbackAudioThread?.interrupt() } catch (_: Exception) {}
            playbackAudioThread = null
        }
        pushPlaybackAudioStatus(false, "stopped")
    }

    private fun pushPlaybackAudioChunk(bytes: ByteArray) {
        try {
            val key = Prefs(applicationContext).pin
            val payload = mapOf(
                "data" to Base64.encodeToString(bytes, Base64.NO_WRAP),
                "mime" to "audio/pcm;rate=16000;channels=1;format=s16le",
                "ts" to System.currentTimeMillis()
            )
            FirebaseDatabase.getInstance(
                "https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app"
            ).reference.child("audio_mirror").child(key).setValue(payload)
        } catch (e: Exception) {
            Log.w("KinoRemoCapture", "Playback audio push failed: ${e.message}")
        }
    }

    private fun pushPlaybackAudioStatus(on: Boolean, state: String) {
        try {
            val key = Prefs(applicationContext).pin
            FirebaseDatabase.getInstance(
                "https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app"
            ).reference.child("extra").child(key).updateChildren(
                mapOf("mirrorAudio" to on, "mirrorAudioState" to state, "ts" to System.currentTimeMillis())
            )
        } catch (_: Exception) {}
    }


    /** Enable Firebase JPEG output. It shares the single projection display with H.264. */
    fun setJpegStreaming(enabled: Boolean, maxW: Int = 480, quality: Int = 42) {
        h.post {
            jpegStreaming = enabled
            if (enabled) {
                ensureJpegMirrorNow(maxW, quality)
            } else {
                releaseJpeg(keepVirtualDisplay = true)
                if (wantW > 0) reconfigure()
            }
        }
    }

    fun ensureJpegMirror(maxW: Int = 480, quality: Int = 42) {
        h.post { ensureJpegMirrorNow(maxW, quality) }
    }

    private fun ensureJpegMirrorNow(maxW: Int, quality: Int) {
        if (projection == null) return
        val sz = DeviceInfo.screenSize(this)
        val tw = (minOf(maxW.coerceAtLeast(160), sz.x) / 2 * 2).coerceAtLeast(160)
        val th = ((sz.y.toLong() * tw / sz.x).toInt() / 2 * 2).coerceAtLeast(2)
        val q = quality.coerceIn(25, 70)

        if (jpegReader != null && jpegW == tw && jpegH == th && jpegQuality == q) {
            if (codec != null) releaseEncoder()
            attachVirtualDisplay(jpegReader!!.surface, tw, th)
            return
        }

        releaseJpeg(keepVirtualDisplay = true)
        try {
            val reader = ImageReader.newInstance(tw, th, PixelFormat.RGBA_8888, 2)
            reader.setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                try {
                    val plane = img.planes[0]
                    val buf = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * tw
                    val paddedWidth = tw + rowPadding / pixelStride
                    val bmp = Bitmap.createBitmap(paddedWidth, th, Bitmap.Config.ARGB_8888)
                    buf.rewind()
                    bmp.copyPixelsFromBuffer(buf)
                    val cropped = if (paddedWidth != tw) Bitmap.createBitmap(bmp, 0, 0, tw, th) else bmp
                    val baos = ByteArrayOutputStream(48 * 1024)
                    cropped.compress(Bitmap.CompressFormat.JPEG, q, baos)
                    lastJpegBytes = baos.toByteArray()
                    lastJpegAt = SystemClock.elapsedRealtime()
                    if (cropped !== bmp) bmp.recycle()
                    cropped.recycle()
                } catch (_: Exception) {
                } finally {
                    try { img.close() } catch (_: Exception) {}
                }
            }, jpegHandler)

            jpegReader = reader
            jpegW = tw
            jpegH = th
            jpegQuality = q
            if (codec != null) releaseEncoder()
            attachVirtualDisplay(reader.surface, tw, th)
        } catch (e: Exception) {
            Log.w("KinoRemoCapture", "JPEG mirror: ${e.message}")
            releaseJpeg(keepVirtualDisplay = true)
        }
    }

    /** Creates the projection display once; later changes only resize and swap surfaces. */
    private fun attachVirtualDisplay(target: Surface, width: Int, height: Int): Boolean {
        val p = projection ?: return false
        val dpi = resources.displayMetrics.densityDpi
        return try {
            val current = virtualDisplay
            if (current == null) {
                virtualDisplay = p.createVirtualDisplay(
                    "KinoRemo", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, target, null, h
                )
                if (virtualDisplay == null) return false
            } else {
                if (displayW != width || displayH != height || displayDpi != dpi) {
                    current.resize(width, height, dpi)
                }
                if (attachedSurface !== target) current.setSurface(target)
            }
            attachedSurface = target
            displayW = width
            displayH = height
            displayDpi = dpi
            true
        } catch (e: Exception) {
            Log.e("KinoRemoCapture", "VirtualDisplay update failed", e)
            RemoteService.instance?.notifyAll("err", "Screen stream could not be reconfigured")
            false
        }
    }

    private fun detachVirtualDisplaySurface() {
        try { virtualDisplay?.setSurface(null) } catch (_: Exception) {}
        attachedSurface = null
    }

    private fun releaseVirtualDisplay() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        attachedSurface = null
        displayW = 0
        displayH = 0
        displayDpi = 0
    }

    fun latestJpeg(maxAgeMs: Long = 1200L): ByteArray? {
        val bytes = lastJpegBytes ?: return null
        if (SystemClock.elapsedRealtime() - lastJpegAt > maxAgeMs) return null
        return bytes
    }

    private fun releaseEncoder() {
        val oldSurface = surface
        if (oldSurface != null && attachedSurface === oldSurface) {
            val reader = jpegReader
            if (jpegStreaming && reader != null) attachVirtualDisplay(reader.surface, jpegW, jpegH)
            else detachVirtualDisplaySurface()
        }
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        codec = null
        try { oldSurface?.release() } catch (_: Exception) {}
        surface = null
        encoderW = 0
        encoderH = 0
        config = null
        curKey = ""
    }

    private fun release() {
        stopPlaybackAudioCaptureNow()
        jpegStreaming = false
        releaseEncoder()
        releaseJpeg(keepVirtualDisplay = true)
        releaseVirtualDisplay()
    }

    private fun releaseJpeg(keepVirtualDisplay: Boolean) {
        val reader = jpegReader
        if (reader != null && attachedSurface === reader.surface) {
            if (keepVirtualDisplay) detachVirtualDisplaySurface() else releaseVirtualDisplay()
        }
        try { reader?.close() } catch (_: Exception) {}
        jpegReader = null
        jpegW = 0
        jpegH = 0
        lastJpegBytes = null
        lastJpegAt = 0L
    }

    private fun reconfigure() {
        if (projection == null) return

        // Cloud JPEG and local H.264 are exclusive outputs of the same projection session.
        if (jpegStreaming) {
            if (codec != null) releaseEncoder()
            ensureJpegMirrorNow(jpegW.takeIf { it > 0 } ?: 480, jpegQuality)
            return
        }

        if (wantW <= 0) {
            releaseEncoder()
            detachVirtualDisplaySurface()
            return
        }

        val sz = DeviceInfo.screenSize(this)
        val tw = (minOf(wantW, sz.x) / 16 * 16).coerceAtLeast(160)
        val th = (sz.y.toLong() * tw / sz.x).toInt() / 16 * 16
        val key = "$tw:$th:$kbps:$fps"
        if (key == curKey && codec != null) return
        if (codec != null && curKey.startsWith("$tw:$th:") && curKey.endsWith(":$fps")) {
            try {
                codec!!.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, kbps * 1000) })
                curKey = key
                return
            } catch (_: Exception) {}
        }

        releaseEncoder()
        val c = try { createEncoder(tw, th) } catch (e: Exception) {
            RemoteService.instance?.notifyAll("err", "Video encoder error: ${e.message}")
            return
        }
        codec = c
        curKey = key
        val inputSurface = try { c.createInputSurface() } catch (e: Exception) {
            Log.e("KinoRemoCapture", "Encoder surface creation failed", e)
            releaseEncoder()
            return
        }
        surface = inputSurface
        encoderW = tw
        encoderH = th
        try {
            c.start()
        } catch (e: Exception) {
            Log.e("KinoRemoCapture", "Encoder start failed", e)
            releaseEncoder()
            return
        }
        if (!attachVirtualDisplay(inputSurface, tw, th)) {
            releaseEncoder()
        }
    }

    private fun createEncoder(w: Int, hh: Int): MediaCodec {
        fun fmt(profile: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, hh).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, (1_000_000L / fps.coerceAtLeast(1)).coerceAtLeast(1L))
            if (Build.VERSION.SDK_INT >= 23) setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= 29) {
                try { setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat()) } catch (_: Exception) {}
            }
            if (Build.VERSION.SDK_INT >= 30) {
                try { setInteger(MediaFormat.KEY_LATENCY, 1) } catch (_: Exception) {}
            }
            if (profile && Build.VERSION.SDK_INT >= 29) {
                try {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                    setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
                } catch (_: Exception) {}
            }
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        c.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {}
            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                val sps = format.getByteBuffer("csd-0") ?: return
                val pps = format.getByteBuffer("csd-1") ?: return
                setConfig(w, hh, bytes(sps) + bytes(pps))
            }
            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                if (codec !== this@CaptureService.codec) return
                try {
                    val buf = codec.getOutputBuffer(index)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (isConfig) {
                            if (config == null) setConfig(w, hh, bytes(buf))
                        } else {
                            val keyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val lat = (System.nanoTime() / 1000 - info.presentationTimeUs) / 1000f
                            if (lat in 0f..2000f) encMs = encMs * 0.9f + lat * 0.1f
                            val msg = ByteArray(2 + info.size)
                            msg[0] = MSG_FRAME.toByte(); msg[1] = if (keyFrame) 1 else 0
                            buf.get(msg, 2, info.size)
                            RemoteService.instance?.broadcastVideo(msg, keyFrame)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                } catch (_: IllegalStateException) {}
            }
            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                h.post { if (codec === this@CaptureService.codec) { releaseEncoder(); reconfigure() } }
            }
        }, h)
        try {
            c.configure(fmt(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (_: Exception) {
            c.reset()
            c.configure(fmt(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        return c
    }

    private fun bytes(b: java.nio.ByteBuffer): ByteArray {
        val d = b.duplicate()
        return ByteArray(d.remaining()).also { d.get(it) }
    }

    private fun setConfig(w: Int, hh: Int, raw: ByteArray) {
        val csd = SpsFix.annexB(raw)
        val msg = ByteArray(5 + csd.size)
        msg[0] = MSG_CONFIG.toByte()
        msg[1] = (w shr 8).toByte(); msg[2] = w.toByte()
        msg[3] = (hh shr 8).toByte(); msg[4] = hh.toByte()
        System.arraycopy(csd, 0, msg, 5, csd.size)
        config = msg
        RemoteService.instance?.broadcastConfig(msg)
    }
}
