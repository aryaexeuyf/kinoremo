package com.aptech.kinoremo

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.VideoView
import java.io.File

/** Fullscreen overlay host — more reliable than system overlay on many OEMs. */
class OverlayActivity : Activity() {
    companion object {
        @Volatile var pendingB64: String? = null
        @Volatile var pendingUrl: String? = null
        @Volatile var pendingIsVideo: Boolean = false
        @Volatile var pendingLock: Boolean = false
        @Volatile var instance: OverlayActivity? = null
        fun dismiss() {
            try { instance?.finish() } catch (_: Exception) {}
            instance = null
            pendingB64 = null
            pendingUrl = null
        }
    }

    private var videoView: VideoView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        try {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN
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

        if (isVideo) {
            val vv = VideoView(this)
            videoView = vv
            root.addView(
                vv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            vv.setOnPreparedListener { mp: MediaPlayer ->
                mp.isLooping = true
                vv.start()
            }
            when {
                !b64.isNullOrBlank() -> Thread {
                    try {
                        val pure = b64.substringAfter(",", b64)
                        val bytes = Base64.decode(pure, Base64.DEFAULT)
                        val tmp = File(cacheDir, "ov_${System.currentTimeMillis()}.mp4")
                        tmp.writeBytes(bytes)
                        runOnUiThread {
                            vv.setVideoURI(Uri.fromFile(tmp))
                            vv.start()
                        }
                    } catch (_: Exception) {}
                }.start()
                !url.isNullOrBlank() -> {
                    vv.setVideoURI(Uri.parse(url))
                    vv.start()
                }
            }
        } else {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            root.addView(
                iv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            when {
                !b64.isNullOrBlank() -> Thread {
                    try {
                        val pure = b64.substringAfter(",", b64)
                        val bytes = Base64.decode(pure, Base64.DEFAULT)
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        runOnUiThread { iv.setImageBitmap(bmp) }
                    } catch (_: Exception) {}
                }.start()
                !url.isNullOrBlank() -> Thread {
                    try {
                        val conn = java.net.URL(url).openConnection()
                        conn.connectTimeout = 10000
                        conn.readTimeout = 20000
                        val bmp = conn.getInputStream().use { BitmapFactory.decodeStream(it) }
                        runOnUiThread { iv.setImageBitmap(bmp) }
                    } catch (_: Exception) {}
                }.start()
            }
        }

        if (lock) {
            root.isClickable = true
            root.setOnClickListener { }
        } else {
            root.setOnLongClickListener {
                finish()
                true
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pendingLock) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        try { videoView?.stopPlayback() } catch (_: Exception) {}
        if (instance === this) instance = null
        super.onDestroy()
    }
}
