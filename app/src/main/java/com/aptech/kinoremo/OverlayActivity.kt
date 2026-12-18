package com.aptech.kinoremo

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.VideoView
import java.io.File

/**
 * Fullscreen media overlay. Shows image/video from base64 or URL.
 * Long-press to dismiss when not locked.
 */
class OverlayActivity : Activity() {
    companion object {
        private const val TAG = "KinoOverlay"
        @Volatile var pendingB64: String? = null
        @Volatile var pendingUrl: String? = null
        @Volatile var pendingIsVideo: Boolean = false
        @Volatile var pendingLock: Boolean = false
        @Volatile var instance: OverlayActivity? = null

        fun dismiss() {
            try {
                Handler(Looper.getMainLooper()).post {
                    try { instance?.finish() } catch (_: Exception) {}
                    instance = null
                }
            } catch (_: Exception) {
                try { instance?.finish() } catch (_: Exception) {}
                instance = null
            }
            // keep pending* until next show sets them — cleared after load
        }
    }

    private var videoView: VideoView? = null
    private var tmpFile: File? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            }
            window.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        } catch (_: Exception) {}

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)

        val isVideo = pendingIsVideo
        val b64 = pendingB64
        val url = pendingUrl
        val lock = pendingLock

        Log.i(TAG, "show isVideo=$isVideo lock=$lock b64Len=${b64?.length ?: 0} url=${url != null}")

        if (isVideo) {
            val vv = VideoView(this)
            videoView = vv
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            root.addView(vv, lp)
            vv.setOnPreparedListener { mp ->
                try {
                    mp.isLooping = true
                    mp.setVolume(1f, 1f)
                    vv.start()
                    Log.i(TAG, "video prepared & started")
                } catch (e: Exception) {
                    Log.w(TAG, "video start: ${e.message}")
                }
            }
            vv.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "video error what=$what extra=$extra")
                true
            }
            when {
                !b64.isNullOrBlank() -> Thread({
                    try {
                        val pure = stripDataUrl(b64)
                        val bytes = Base64.decode(pure, Base64.DEFAULT)
                        if (bytes.isEmpty()) {
                            Log.w(TAG, "video b64 empty after decode")
                            return@Thread
                        }
                        val tmp = File(cacheDir, "kino_ov_${System.currentTimeMillis()}.mp4")
                        tmp.writeBytes(bytes)
                        tmpFile = tmp
                        Log.i(TAG, "video file ${tmp.length()} bytes ${tmp.absolutePath}")
                        main.post {
                            try {
                                vv.setVideoURI(Uri.fromFile(tmp))
                                vv.requestFocus()
                                vv.start()
                            } catch (e: Exception) {
                                Log.w(TAG, "setVideoURI: ${e.message}")
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "video decode: ${e.message}")
                    }
                }, "kino-ov-vid").start()
                !url.isNullOrBlank() -> {
                    try {
                        vv.setVideoURI(Uri.parse(url))
                        vv.requestFocus()
                        vv.start()
                    } catch (e: Exception) {
                        Log.w(TAG, "video url: ${e.message}")
                    }
                }
                else -> Log.w(TAG, "video: no data")
            }
        } else {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.adjustViewBounds = true
            root.addView(
                iv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            when {
                !b64.isNullOrBlank() -> Thread({
                    try {
                        val pure = stripDataUrl(b64)
                        val bytes = Base64.decode(pure, Base64.DEFAULT)
                        val opts = BitmapFactory.Options().apply {
                            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                        }
                        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        if (bmp == null) {
                            Log.w(TAG, "bitmap decode null, len=${bytes.size}")
                            return@Thread
                        }
                        // downscale if huge
                        if (bmp.width > 1600 || bmp.height > 1600) {
                            val scale = 1600f / maxOf(bmp.width, bmp.height)
                            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
                            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
                            val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
                            if (scaled !== bmp) {
                                bmp.recycle()
                                bmp = scaled
                            }
                        }
                        val finalBmp = bmp
                        main.post {
                            try {
                                iv.setImageBitmap(finalBmp)
                                iv.visibility = View.VISIBLE
                                Log.i(TAG, "image shown ${finalBmp.width}x${finalBmp.height}")
                            } catch (e: Exception) {
                                Log.w(TAG, "setImage: ${e.message}")
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "image decode: ${e.message}")
                    }
                }, "kino-ov-img").start()
                !url.isNullOrBlank() -> Thread({
                    try {
                        val conn = java.net.URL(url).openConnection()
                        conn.connectTimeout = 12000
                        conn.readTimeout = 20000
                        val bmp = conn.getInputStream().use { BitmapFactory.decodeStream(it) }
                        if (bmp != null) main.post { iv.setImageBitmap(bmp) }
                    } catch (e: Exception) {
                        Log.w(TAG, "image url: ${e.message}")
                    }
                }, "kino-ov-url").start()
                else -> Log.w(TAG, "image: no data")
            }
        }

        if (lock) {
            root.isClickable = true
            root.setOnClickListener { /* absorb */ }
        } else {
            root.setOnLongClickListener {
                finish()
                true
            }
        }
    }

    private fun stripDataUrl(s: String): String {
        val i = s.indexOf("base64,")
        return if (i >= 0) s.substring(i + 7) else s.trim()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pendingLock) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        try { videoView?.stopPlayback() } catch (_: Exception) {}
        try { tmpFile?.delete() } catch (_: Exception) {}
        if (instance === this) instance = null
        super.onDestroy()
    }
}
