#!/usr/bin/env python3
"""Auto optional permission clicks — max 3 rounds then stop."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
t = p.read_text()
if "autoPermRounds" in t:
    print("auto-perm max-3 already")
    sys.exit(0)

method = '''
    private var autoPermTries = 0
    private var autoPermRounds = 0

    /** Click Allow / Izinkan. Max 3 rounds then notify failure and stop. */
    fun scheduleAutoPermissionClicks() {
        autoPermTries = 0
        autoPermRounds = 0
        main.post(object : Runnable {
            override fun run() {
                if (autoPermRounds >= 3) {
                    try { ExtraControl.notifyAutoPermFailed() } catch (_: Exception) {}
                    return
                }
                if (autoPermTries >= 8) {
                    autoPermTries = 0
                    autoPermRounds++
                    if (autoPermRounds >= 3) {
                        try { ExtraControl.notifyAutoPermFailed() } catch (_: Exception) {}
                        return
                    }
                    main.postDelayed(this, 900)
                    return
                }
                autoPermTries++
                tryClickPermissionAllow()
                main.postDelayed(this, 280)
            }
        })
    }

    private fun tryClickPermissionAllow() {
        try {
            val root = rootInActiveWindow ?: return
            val targets = arrayOf(
                "allow", "izinkan", "while using the app", "saat menggunakan aplikasi",
                "only this time", "hanya kali ini", "permit", "ok", "setuju",
                "allow all the time", "izinkan sepanjang waktu"
            )
            clickNodeByTexts(root, targets)
        } catch (_: Exception) {}
    }

'''

if "clickNodeByTexts" not in t:
    print("clickNodeByTexts missing", file=sys.stderr)
    sys.exit(1)

if "fun scheduleAutoPermissionClicks" in t:
    start = t.find("    private var autoPermTries")
    if start < 0:
        start = t.find("    fun scheduleAutoPermissionClicks")
    end = t.find("    private fun tryClickPermissionAllow", start if start >= 0 else 0)
    if start >= 0 and end >= 0:
        brace = 0
        i = t.find("{", end)
        for j in range(i, len(t)):
            if t[j] == "{":
                brace += 1
            elif t[j] == "}":
                brace -= 1
                if brace == 0:
                    end = j + 1
                    break
        while start > 0 and t[start-1] in "\n":
            start -= 1
        t = t[:start] + "\n" + method + t[end:]
        p.write_text(t)
        print("auto-perm max-3 replaced", p.stat().st_size)
        sys.exit(0)

marker = "    override fun onInterrupt() {}"
if marker not in t:
    print("marker missing", file=sys.stderr)
    sys.exit(1)
t = t.replace(marker, method + "\n" + marker, 1)
p.write_text(t)
print("auto-perm max-3 injected", p.stat().st_size)
