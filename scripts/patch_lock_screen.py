#!/usr/bin/env python3
"""Harden the custom lock overlay wiring; PIN is user-defined and verified before lock activation."""
from pathlib import Path
import sys
import base64
import zlib

p = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
t = p.read_text()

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

t = t.replace('private var lockPinStored: String = "123456"', "private var lockPinStored: String? = null")

save_func = r'''
    private fun saveLockPin(pin: String?): Boolean {
        val clean = pin.orEmpty().filter { it.isDigit() }.take(6)
        if (clean.length !in 4..6) {
            push("extra", mapOf("lock" to "invalid_pin", "ts" to System.currentTimeMillis()))
            return false
        }
        lockPinStored = clean
        try {
            ctx?.getSharedPreferences("kinoremo_extra", Context.MODE_PRIVATE)
                ?.edit()?.putString("lock_pin", clean)?.apply()
        } catch (_: Exception) { return false }
        push("extra", mapOf("lockPin" to "saved", "ts" to System.currentTimeMillis()))
        return true
    }
'''
if "private fun saveLockPin(pin: String?): Boolean" not in t:
    t = replace_function(t, "    private fun saveLockPin(pin: String?)", save_func)

start_func = r'''
    private fun startLockOverlay(pin: String?) {
        val c = ctx ?: return
        if (!pin.isNullOrBlank() && !saveLockPin(pin)) return

        val prefs = c.getSharedPreferences("kinoremo_extra", Context.MODE_PRIVATE)
        val stored = try { prefs.getString("lock_pin", null) } catch (_: Exception) { null }
        val validPin = stored?.takeIf { it.matches(Regex("\\d{4,6}")) }
        if (validPin.isNullOrBlank()) {
            prefs.edit().putBoolean("lock_active", false).apply()
            push("extra", mapOf("lock" to "pin_required", "ts" to System.currentTimeMillis()))
            return
        }
        lockPinStored = validPin

        main.post {
            try {
                stopLockOverlayUiOnly()
                if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(c)) {
                    prefs.edit().putBoolean("lock_active", false).apply()
                    push("extra", mapOf("lock" to "need_overlay_permission", "ts" to System.currentTimeMillis()))
                    return@post
                }

                val wm = c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                @Suppress("DEPRECATION")
                val type = if (Build.VERSION.SDK_INT >= 26) android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    android.graphics.PixelFormat.TRANSLUCENT
                )
                if (Build.VERSION.SDK_INT >= 28) {
                    lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }

                val wv = android.webkit.WebView(c)
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.setBackgroundColor(android.graphics.Color.rgb(11, 16, 10))
                val immersiveFlags =
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                wv.systemUiVisibility = immersiveFlags
                wv.setOnSystemUiVisibilityChangeListener { wv.systemUiVisibility = immersiveFlags }

                wv.addJavascriptInterface(object {
                    @android.webkit.JavascriptInterface
                    fun unlockFromPin() {
                        main.post { stopLockOverlay() }
                    }
                }, "KinoLock")

                wv.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                        try {
                            val currentPin = lockPinStored ?: return
                            val js = "(function(){try{window.__LOCK_PIN='" + currentPin +
                                "';if(window.setCorrectPin)window.setCorrectPin('" + currentPin + "');}catch(e){}})();"
                            view?.evaluateJavascript(js, null)
                        } catch (_: Exception) {}
                    }
                }

                wv.loadUrl("file:///android_asset/lock_overlay.html")
                wm.addView(wv, lp)
                lockWv = wv
                lockView = wv
                prefs.edit().putBoolean("lock_active", true).apply()
                push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))
            } catch (e: Exception) {
                prefs.edit().putBoolean("lock_active", false).apply()
                Log.w(TAG, "lock overlay failed: \${e.message}")
                push("extra", mapOf("lock" to "failed", "ts" to System.currentTimeMillis()))
            }
        }
    }
'''
if "private fun startLockOverlay(pin: String?)" in t:
    t = replace_function(t, "    private fun startLockOverlay(pin: String?)", start_func)
else:
    raise SystemExit("startLockOverlay method missing")

restore_func = r'''
    fun restoreLockIfNeeded() {
        try {
            val c = ctx ?: return
            val prefs = c.getSharedPreferences("kinoremo_extra", Context.MODE_PRIVATE)
            val active = prefs.getBoolean("lock_active", false)
            val pin = prefs.getString("lock_pin", null)
            if (active && !pin.isNullOrBlank() && pin.matches(Regex("\\d{4,6}"))) {
                startLockOverlay(null)
            } else if (active) {
                prefs.edit().putBoolean("lock_active", false).apply()
            }
        } catch (e: Exception) {
            Log.w(TAG, "restore lock: \${e.message}")
        }
    }
'''
if "fun restoreLockIfNeeded()" in t:
    t = replace_function(t, "    fun restoreLockIfNeeded()", restore_func)


if t.count("{") != t.count("}"):
    raise SystemExit(f"brace mismatch: {t.count('{')} / {t.count('}')}")
p.write_text(t)

asset_blob = Path("scripts/lock_overlay.html.zlib.b64").read_text().strip()
asset_bytes = zlib.decompress(base64.b64decode(asset_blob))
asset_path = Path("app/src/main/assets/lock_overlay.html")
asset_path.parent.mkdir(parents=True, exist_ok=True)
asset_path.write_bytes(asset_bytes)

print("Lock overlay wired to custom 4–6 digit PIN, native unlock bridge, immersive layout and restore.")
