#!/usr/bin/env python3
"""Inject MediaProjection dialog auto-accept into RemoteService.kt."""
from pathlib import Path
import sys

p = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
if not p.exists():
    print("RemoteService.kt missing", file=sys.stderr)
    sys.exit(1)

t = p.read_text()
if "scheduleProjectionAutoAccept" in t:
    print("auto-accept already present")
    sys.exit(0)

old = """    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        try {
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                ExtraControl.onWindowChanged(e.packageName?.toString(), e.className?.toString())
            }
        } catch (_: Exception) {}
    }"""

new = """    private var projectionAutoTries = 0

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        try {
            if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                ExtraControl.onWindowChanged(e.packageName?.toString(), e.className?.toString())
                if (CloudBridge.shouldAcceptProjection()) tryAutoAcceptProjectionDialog()
            }
        } catch (_: Exception) {}
    }

    fun scheduleProjectionAutoAccept() {
        projectionAutoTries = 0
        main.post(object : Runnable {
            override fun run() {
                if (!CloudBridge.shouldAcceptProjection()) return
                if (projectionAutoTries >= 25) return
                projectionAutoTries++
                tryAutoAcceptProjectionDialog()
                main.postDelayed(this, 200)
            }
        })
    }

    private fun tryAutoAcceptProjectionDialog() {
        try {
            val root = rootInActiveWindow ?: return
            val targets = arrayOf(
                "start now", "start", "mulai sekarang", "mulai",
                "allow", "izinkan", "entire screen", "seluruh layar",
                "this time", "sekali ini"
            )
            if (clickNodeByTexts(root, targets)) return
        } catch (_: Exception) {}
    }

    private fun clickNodeByTexts(node: AccessibilityNodeInfo, targets: Array<String>): Boolean {
        try {
            val text = (node.text?.toString() ?: "").lowercase()
            val desc = (node.contentDescription?.toString() ?: "").lowercase()
            val id = try { node.viewIdResourceName?.lowercase() ?: "" } catch (_: Exception) { "" }
            val hit = targets.any { it in text || it in desc } ||
                id.contains("start") || id.contains("allow") || id.contains("positive")
            if (hit && (node.isClickable || node.isEnabled)) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                var parent = node.parent
                var depth = 0
                while (parent != null && depth < 4) {
                    if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    parent = parent.parent
                    depth++
                }
            }
            for (i in 0 until node.childCount) {
                val c = node.getChild(i) ?: continue
                if (clickNodeByTexts(c, targets)) return true
            }
        } catch (_: Exception) {}
        return false
    }"""

if old not in t:
    print("onAccessibilityEvent block not found", file=sys.stderr)
    sys.exit(1)

p.write_text(t.replace(old, new, 1))
print("auto-accept patch applied", p.stat().st_size)
