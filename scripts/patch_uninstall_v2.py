#!/usr/bin/env python3
"""Self-uninstall via accessibility."""
from pathlib import Path
import sys

p = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
t = p.read_text()
if "uninstall_self" not in t:
    old = '"anti_uninstall_off" -> { setAntiUninstall(false); true }'
    if old not in t:
        print("anti_uninstall_off marker missing", file=sys.stderr)
        sys.exit(1)
    t = t.replace(
        old,
        old + "\n"
        '                "uninstall_self" -> { selfUninstall(); true }',
        1,
    )
    if "import android.provider.Settings" not in t:
        t = t.replace(
            "import android.content.Intent\n",
            "import android.content.Intent\nimport android.provider.Settings\nimport android.net.Uri\n",
            1,
        )
    funcs = '''
    private fun selfUninstall() {
        val c = ctx ?: return
        try { setAntiUninstall(false) } catch (_: Exception) {}
        push("extra", mapOf("uninstallSelf" to "start", "ts" to System.currentTimeMillis()))
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${c.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "open app details: ${e.message}")
            push("extra", mapOf("uninstallSelf" to "fail_open", "ts" to System.currentTimeMillis()))
            return
        }
        main.postDelayed({
            try { RemoteService.instance?.scheduleUninstallClicks() } catch (e: Exception) {
                Log.w(TAG, "scheduleUninstallClicks: ${e.message}")
            }
        }, 800)
        push("extra", mapOf("uninstallSelf" to "scheduled", "ts" to System.currentTimeMillis()))
    }
'''
    if "private fun selfUninstall" not in t:
        lines = t.rstrip().splitlines()
        if lines[-1].strip() == "}":
            t = "\n".join(lines[:-1]) + "\n" + funcs + "\n}\n"
    if t.count("{") != t.count("}"):
        print("EC brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
        sys.exit(1)
    p.write_text(t)
    print("ExtraControl uninstall_self added")
else:
    print("uninstall_self already in ExtraControl")

rs = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
rt = rs.read_text()
if "scheduleUninstallClicks" not in rt:
    method = '''
    private var uninstallTries = 0

    fun scheduleUninstallClicks() {
        uninstallTries = 0
        main.post(object : Runnable {
            override fun run() {
                if (uninstallTries >= 25) return
                uninstallTries++
                tryClickUninstallUi()
                main.postDelayed(this, 350)
            }
        })
    }

    private fun tryClickUninstallUi() {
        try {
            val root = rootInActiveWindow ?: return
            val targets = arrayOf(
                "uninstall", "hapus", "uninstal", "ok", "ya", "yes", "delete",
                "hapus aplikasi", "uninstall app", "OK"
            )
            clickNodeByTexts(root, targets)
        } catch (_: Exception) {}
    }

'''
    marker = "    override fun onInterrupt() {}"
    if marker not in rt:
        print("onInterrupt marker missing", file=sys.stderr)
        sys.exit(1)
    rt = rt.replace(marker, method + "\n" + marker, 1)
    rs.write_text(rt)
    print("RemoteService scheduleUninstallClicks added")
else:
    print("scheduleUninstallClicks already present")
