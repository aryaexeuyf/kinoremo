#!/usr/bin/env python3
"""Stable HT volume, lock overlay, reboot, faster camera."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
t = p.read_text()

if "setMusicVolHidden" not in t and "private fun audioManager()" in t:
    vol_helpers = '''
    private fun setMusicVolHidden(vol: Int) {
        try {
            val am = audioManager() ?: return
            am.setStreamVolume(AudioManager.STREAM_MUSIC, vol.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
        } catch (_: Exception) {}
    }
    private fun maxMusicVolHidden() {
        try {
            val am = audioManager() ?: return
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        } catch (_: Exception) {}
    }
'''
    t = t.replace("private fun audioManager()", vol_helpers + "\n    private fun audioManager()", 1)
    print("vol helpers")

# Actions
if '"lock_phone"' not in t:
    for marker in [
        '"police_strobe_off" -> { setPoliceStrobe(false); true }',
        '"flashlight_toggle" -> { setTorch(!torchOn); true }',
    ]:
        if marker in t:
            t = t.replace(
                marker,
                marker + "\n"
                '                "lock_phone" -> { startLockOverlay(map["pin"] as? String); true }\n'
                '                "unlock_phone" -> { stopLockOverlay(); true }\n'
                '                "reboot_phone" -> { rebootPhone(); true }\n'
                '                "set_lock_pin" -> { saveLockPin(map["pin"] as? String); true }',
                1,
            )
            print("lock/reboot actions")
            break

# Functions — always ensure present if actions exist
if '"lock_phone"' in t and "fun startLockOverlay" not in t:
    funcs = r'''
    private var lockWv: android.webkit.WebView? = null
    private var lockView: android.view.View? = null
    private var lockPinStored: String = "123456"

    private fun saveLockPin(pin: String?) {
        if (pin.isNullOrBlank()) return
        lockPinStored = pin.filter { it.isDigit() }.take(6)
        try {
            ctx?.getSharedPreferences("kinoremo_extra", 0)?.edit()?.putString("lock_pin", lockPinStored)?.apply()
        } catch (_: Exception) {}
        push("extra", mapOf("lockPinSet" to true, "ts" to System.currentTimeMillis()))
    }

    private fun startLockOverlay(pin: String?) {
        val c = ctx ?: return
        if (!pin.isNullOrBlank()) saveLockPin(pin)
        try {
            val sp = c.getSharedPreferences("kinoremo_extra", 0)
            lockPinStored = sp.getString("lock_pin", lockPinStored) ?: lockPinStored
            sp.edit().putBoolean("lock_active", true).apply()
        } catch (_: Exception) {}
        main.post {
            try {
                stopLockOverlayUiOnly()
                if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(c)) {
                    push("extra", mapOf("lock" to "need_overlay", "ts" to System.currentTimeMillis()))
                    return@post
                }
                val wm = c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    if (Build.VERSION.SDK_INT >= 26)
                        android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else
                        @Suppress("DEPRECATION") android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    android.graphics.PixelFormat.TRANSLUCENT
                )
                val wv = android.webkit.WebView(c)
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.setBackgroundColor(android.graphics.Color.BLACK)
                wv.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                        try {
                            val p = lockPinStored
                            view?.evaluateJavascript(
                                "(function(){try{window.__LOCK_PIN='" + p + "';if(window.setCorrectPin)window.setCorrectPin('" + p + "');}catch(e){}})();",
                                null
                            )
                        } catch (_: Exception) {}
                    }
                }
                wv.loadUrl("file:///android_asset/lock_overlay.html")
                wm.addView(wv, lp)
                lockWv = wv
                lockView = wv
                push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))
            } catch (e: Exception) {
                Log.w(TAG, "lock overlay: ${e.message}")
                push("extra", mapOf("lock" to "fail", "err" to (e.message ?: ""), "ts" to System.currentTimeMillis()))
            }
        }
    }

    private fun stopLockOverlayUiOnly() {
        try {
            val c = ctx ?: return
            val v = lockView
            if (v != null) {
                val wm = c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                try { wm.removeView(v) } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        try { lockWv?.destroy() } catch (_: Exception) {}
        lockWv = null
        lockView = null
    }

    private fun stopLockOverlay() {
        try {
            ctx?.getSharedPreferences("kinoremo_extra", 0)?.edit()?.putBoolean("lock_active", false)?.apply()
        } catch (_: Exception) {}
        main.post {
            stopLockOverlayUiOnly()
            push("extra", mapOf("lock" to "off", "ts" to System.currentTimeMillis()))
        }
    }

    fun restoreLockIfNeeded() {
        try {
            val c = ctx ?: return
            if (c.getSharedPreferences("kinoremo_extra", 0).getBoolean("lock_active", false)) {
                startLockOverlay(null)
            }
        } catch (_: Exception) {}
    }

    private fun rebootPhone() {
        push("extra", mapOf("reboot" to "try", "ts" to System.currentTimeMillis()))
        try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", "reboot"))
            return
        } catch (_: Exception) {}
        try {
            RemoteService.instance?.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            )
        } catch (_: Exception) {}
        push("extra", mapOf("reboot" to "need_manual", "ts" to System.currentTimeMillis()))
    }
'''
    # insert before final closing brace of object
    lines = t.rstrip().splitlines()
    if lines and lines[-1].strip() == "}":
        t = "\n".join(lines[:-1]) + "\n" + funcs + "\n}\n"
        print("lock/reboot funcs injected")
    else:
        print("cannot find object end", file=sys.stderr)
        sys.exit(1)

if "Thread.sleep(900)" in t:
    t = t.replace("Thread.sleep(900)", "Thread.sleep(650)", 1)
if "walkieChunkMs = 1100L" in t:
    t = t.replace("walkieChunkMs = 1100L", "walkieChunkMs = 800L", 1)
if "walkieChunkMs = 850L" in t:
    t = t.replace("walkieChunkMs = 850L", "walkieChunkMs = 800L", 1)
if "if (now - last < 400)" in t:
    t = t.replace("if (now - last < 400)", "if (now - last < 150)", 1)
if "ImageReader.newInstance(480, 360" in t:
    t = t.replace(
        "ImageReader.newInstance(480, 360, android.graphics.ImageFormat.JPEG, 2)",
        "ImageReader.newInstance(640, 480, android.graphics.ImageFormat.JPEG, 2)",
        1,
    )

if t.count("{") != t.count("}"):
    print("brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)

# verify symbols
for need in ["startLockOverlay", "stopLockOverlay", "rebootPhone", "saveLockPin"]:
    if need not in t and '"lock_phone"' in t:
        print("missing after patch", need, file=sys.stderr)
        sys.exit(1)

p.write_text(t)
print("stability patched", p.stat().st_size)
