#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path('app/src/main/java/com/aptech/kinoremo/ExtraControl.kt')
t = p.read_text()

if 'maxMusicVolHidden' not in t and 'private fun audioManager()' in t:
    vol = '''
    private fun maxMusicVolHidden() {
        try {
            val am = audioManager() ?: return
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
        } catch (_: Exception) {}
    }
    private fun restoreMusicVol(saved: Int) {
        try {
            if (saved < 0) return
            val am = audioManager() ?: return
            am.setStreamVolume(AudioManager.STREAM_MUSIC, saved.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
        } catch (_: Exception) {}
    }
'''
    t = t.replace('private fun audioManager()', vol + '\n    private fun audioManager()', 1)
    print('vol')

for a,b in [('Thread.sleep(900)','Thread.sleep(550)'),('Thread.sleep(650)','Thread.sleep(550)'),
            ('walkieChunkMs = 1100L','walkieChunkMs = 700L'),('walkieChunkMs = 850L','walkieChunkMs = 700L'),
            ('walkieChunkMs = 800L','walkieChunkMs = 700L')]:
    if a in t: t = t.replace(a,b,1)

if 'private var walkieListening' in t and 'savedVolHt' not in t:
    t = t.replace('private var walkieListening = false',
                  'private var walkieListening = false\n    private var savedVolHt = -1', 1)

if '"uninstall_self"' not in t:
    for m in ['"anti_uninstall_off" -> { setAntiUninstall(false); true }',
              '"anti_uninstall_on" -> { setAntiUninstall(true); true }']:
        if m in t:
            t = t.replace(m, m + '\n                "uninstall_self" -> { selfUninstall(); true }', 1)
            print('uninstall action'); break

if '"lock_phone"' not in t:
    for m in ['"police_strobe_off" -> { setPoliceStrobe(false); true }',
              '"flashlight_toggle" -> { setTorch(!torchOn); true }']:
        if m in t:
            t = t.replace(m, m + '''
                "lock_phone" -> { startLockOverlay(map["pin"] as? String); true }
                "unlock_phone" -> { stopLockOverlay(); true }
                "reboot_phone" -> { rebootPhone(); true }
                "set_lock_pin" -> { saveLockPin(map["pin"] as? String); true }''', 1)
            print('lock actions'); break

if '"lock_phone"' in t and 'fun startLockOverlay' not in t:
    funcs = open('scripts/lock_reboot_funcs.kt.snippet').read() if Path('scripts/lock_reboot_funcs.kt.snippet').exists() else ''
    if not funcs:
        # inline minimal lock/reboot
        funcs = r'''
    private var lockWv: android.webkit.WebView? = null
    private var lockView: android.view.View? = null
    private var lockPinStored: String = "123456"
    private fun saveLockPin(pin: String?) {
        if (pin.isNullOrBlank()) return
        lockPinStored = pin.filter { it.isDigit() }.take(6)
        try { ctx?.getSharedPreferences("kinoremo_extra", 0)?.edit()?.putString("lock_pin", lockPinStored)?.apply() } catch (_: Exception) {}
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
                    push("extra", mapOf("lock" to "need_overlay", "ts" to System.currentTimeMillis())); return@post
                }
                val wm = c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                val type = if (Build.VERSION.SDK_INT >= 26) android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else @Suppress("DEPRECATION") android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT, type,
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    android.graphics.PixelFormat.TRANSLUCENT)
                if (Build.VERSION.SDK_INT >= 28) {
                    lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                val wv = android.webkit.WebView(c)
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                wv.setBackgroundColor(android.graphics.Color.BLACK)
                wv.addJavascriptInterface(object {
                    @android.webkit.JavascriptInterface
                    fun unlockFromPin() { main.post { stopLockOverlay() } }
                }, "KinoLock")
                wv.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                        try {
                            val pin = lockPinStored
                            view?.evaluateJavascript("(function(){try{window.__LOCK_PIN='"+pin+"';if(window.setCorrectPin)window.setCorrectPin('"+pin+"');}catch(e){}})();", null)
                        } catch (_: Exception) {}
                    }
                }
                wv.loadUrl("file:///android_asset/lock_overlay.html")
                wm.addView(wv, lp)
                lockWv = wv; lockView = wv
                push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))
            } catch (e: Exception) {
                Log.w(TAG, "lock: ${e.message}")
            }
        }
    }
    private fun stopLockOverlayUiOnly() {
        try {
            val c = ctx ?: return; val v = lockView
            if (v != null) {
                val wm = c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                try { wm.removeView(v) } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        try { lockWv?.destroy() } catch (_: Exception) {}
        lockWv = null; lockView = null
    }
    private fun stopLockOverlay() {
        try { ctx?.getSharedPreferences("kinoremo_extra", 0)?.edit()?.putBoolean("lock_active", false)?.apply() } catch (_: Exception) {}
        main.post { stopLockOverlayUiOnly(); push("extra", mapOf("lock" to "off", "ts" to System.currentTimeMillis())) }
    }
    fun restoreLockIfNeeded() {
        try {
            val c = ctx ?: return
            if (c.getSharedPreferences("kinoremo_extra", 0).getBoolean("lock_active", false)) startLockOverlay(null)
        } catch (_: Exception) {}
    }
    private fun rebootPhone() {
        push("extra", mapOf("reboot" to "try", "ts" to System.currentTimeMillis()))
        try { Runtime.getRuntime().exec(arrayOf("su", "-c", "reboot")).waitFor(); return } catch (_: Exception) {}
        try {
            RemoteService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            main.postDelayed({
                try {
                    RemoteService.instance?.let { svc ->
                        val root = svc.rootInActiveWindow ?: return@let
                        val words = listOf("restart", "reboot", "mulai ulang", "hidupkan ulang")
                        fun clickText(n: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                            if (n == null) return false
                            val txt = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()
                            if (words.any { txt.contains(it) } && n.isClickable) {
                                n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK); return true
                            }
                            for (i in 0 until n.childCount) if (clickText(n.getChild(i))) return true
                            return false
                        }
                        clickText(root)
                    }
                } catch (_: Exception) {}
            }, 800)
            push("extra", mapOf("reboot" to "power_dialog", "ts" to System.currentTimeMillis())); return
        } catch (_: Exception) {}
        push("extra", mapOf("reboot" to "need_manual", "ts" to System.currentTimeMillis()))
    }
'''
    lines = t.rstrip().splitlines()
    if lines and lines[-1].strip() == '}':
        t = '\n'.join(lines[:-1]) + '\n' + funcs + '\n}\n'
        print('funcs')
    else:
        print('no end', file=sys.stderr); sys.exit(1)

if t.count('{') != t.count('}'):
    print('brace', t.count('{'), t.count('}'), file=sys.stderr); sys.exit(1)
p.write_text(t)
print('ok', p.stat().st_size)
