#!/usr/bin/env python3
"""Add scheduleAutoPermissionClicks to RemoteService if missing."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
t = p.read_text()
if "scheduleAutoPermissionClicks" in t:
    print("auto-perm already present")
    sys.exit(0)

method = '''
    private var autoPermTries = 0

    /** Click Allow / Izinkan on system permission dialogs while optional setup runs. */
    fun scheduleAutoPermissionClicks() {
        autoPermTries = 0
        main.post(object : Runnable {
            override fun run() {
                if (autoPermTries >= 40) return
                autoPermTries++
                tryClickPermissionAllow()
                main.postDelayed(this, 200)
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
    print("clickNodeByTexts missing - run projection patch first", file=sys.stderr)
    sys.exit(1)

marker = "    override fun onInterrupt() {}"
if marker not in t:
    print("marker missing", file=sys.stderr)
    sys.exit(1)

t = t.replace(marker, method + "\n" + marker, 1)
p.write_text(t)
print("auto-perm injected", p.stat().st_size)
