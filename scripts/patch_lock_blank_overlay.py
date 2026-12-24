#!/usr/bin/env python3
"""Fix lock flicker + stable blankFixV6 + overlay chunk bodies + soft-pin v3."""
from pathlib import Path
import re, sys

def replace_function(src, signature, new_body):
    idx = src.find(signature)
    if idx < 0:
        return src
    brace = src.find("{", idx)
    if brace < 0:
        return src
    depth = 0
    i = brace
    while i < len(src):
        if src[i] == "{":
            depth += 1
        elif src[i] == "}":
            depth -= 1
            if depth == 0:
                end = i + 1
                if end < len(src) and src[end] == "\n":
                    end += 1
                return src[:idx] + new_body.rstrip() + "\n" + src[end:]
        i += 1
    return src

def add_end(text, block):
    lines = text.rstrip().splitlines()
    if not lines or lines[-1].strip() != "}":
        raise SystemExit("no end brace")
    return "\n".join(lines[:-1]) + "\n" + block.rstrip() + "\n}\n"

CHUNK = Path("scripts/overlay_chunk_block.kt").read_text() if Path("scripts/overlay_chunk_block.kt").exists() else ""
WATCH = Path("scripts/lock_watchdog.kt").read_text() if Path("scripts/lock_watchdog.kt").exists() else ""
SHOWDL = Path("scripts/show_downloader.kt").read_text() if Path("scripts/show_downloader.kt").exists() else ""

RESTORE = """    fun restoreLockIfNeeded() {
        try {
            val c = ctx ?: return
            val prefs = c.getSharedPreferences(\"kinoremo_extra\", Context.MODE_PRIVATE)
            val active = prefs.getBoolean(\"lock_active\", false)
            if (!active) return
            val pin = prefs.getString(\"lock_pin\", null)
            if (pin.isNullOrBlank()) {
                prefs.edit().putBoolean(\"lock_active\", false).apply()
                return
            }
            // already showing? do not recreate (prevents flicker)
            val v = lockView
            if (v != null) {
                try {
                    if (v.isAttachedToWindow) {
                        try { v.bringToFront() } catch (_: Exception) {}
                        return
                    }
                } catch (_: Exception) {}
            }
            startLockOverlay(null)
        } catch (e: Exception) {
            Log.w(TAG, \"restore lock: ${e.message}\")
        }
    }
"""

ec = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
extra = ec.read_text()

extra = re.sub(
    r"private const val MAX_XFER\s*=\s*[^\n]+",
    "private const val MAX_XFER = 20 * 1024 * 1024 // 20MB",
    extra,
    count=1,
)

if '"overlay_chunk_start"' not in extra and '"overlay_clear"' in extra:
    extra = extra.replace(
        '"overlay_clear" -> { clearOverlay(); true }',
        '"overlay_clear" -> { clearOverlay(); true }\n'
        '                "overlay_chunk_start" -> { overlayChunkStart(map); true }\n'
        '                "overlay_chunk" -> { overlayChunkData(map); true }\n'
        '                "overlay_chunk_end" -> { overlayChunkEnd(map); true }\n'
        '                "overlay_history_list" -> { overlayHistoryList(); true }\n'
        '                "overlay_history_play" -> { overlayHistoryPlay(map["id"] as? String, map["lock"] as? Boolean ?: false); true }\n'
        '                "overlay_history_delete" -> { overlayHistoryDelete(map["id"] as? String); true }',
        1,
    )

if "private fun stopLockOverlay()" in extra:
    extra = replace_function(extra, "    private fun stopLockOverlay()",
        "    private fun stopLockOverlay() {\n"
        "        try { ctx?.getSharedPreferences(\"kinoremo_extra\", 0)?.edit()?.putBoolean(\"lock_active\", false)?.apply() } catch (_: Exception) {}\n"
        "        try { RemoteService.instance?.stopLockWatchdog() } catch (_: Exception) {}\n"
        "        main.post {\n"
        "            stopLockOverlayUiOnly()\n"
        "            push(\"extra\", mapOf(\"lock\" to \"off\", \"ts\" to System.currentTimeMillis()))\n"
        "        }\n"
        "    }\n")

if "startLockWatchdog" not in extra:
    extra = extra.replace(
        'push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))',
        'try { RemoteService.instance?.startLockWatchdog() } catch (_: Exception) {}\n'
        '                push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))',
        1,
    )

if "fun restoreLockIfNeeded()" in extra:
    extra = replace_function(extra, "    fun restoreLockIfNeeded()", RESTORE)
    print("restore no-flicker")
elif "restoreLockIfNeeded" not in extra:
    extra = add_end(extra, RESTORE)
    print("restore added")

if "private fun startLockOverlay(pin: String?)" in extra and "lockViewAlreadyUp" not in extra:
    extra = extra.replace(
        "    private fun startLockOverlay(pin: String?) {\n        val c = ctx ?: return",
        "    private fun startLockOverlay(pin: String?) {\n"
        "        // lockViewAlreadyUp — skip full recreate to prevent flicker\n"
        "        try {\n"
        "            val existing = lockView\n"
        "            if (existing != null && existing.isAttachedToWindow) {\n"
        "                if (!pin.isNullOrBlank()) { try { saveLockPin(pin) } catch (_: Exception) {} }\n"
        "                try { ctx?.getSharedPreferences(\"kinoremo_extra\", 0)?.edit()?.putBoolean(\"lock_active\", true)?.apply() } catch (_: Exception) {}\n"
        "                try { existing.bringToFront() } catch (_: Exception) {}\n"
        "                try { RemoteService.instance?.startLockWatchdog() } catch (_: Exception) {}\n"
        "                return\n"
        "            }\n"
        "        } catch (_: Exception) {}\n"
        "        val c = ctx ?: return",
        1,
    )
    print("startLock guard")

if CHUNK and "private fun overlayChunkStart" not in extra:
    extra = add_end(extra, CHUNK)
    print("chunk bodies added")
elif "private fun overlayChunkStart" in extra:
    print("chunk bodies already present")
else:
    print("WARN: no CHUNK")

if extra.count("{") != extra.count("}"):
    print("EC brace", extra.count("{"), extra.count("}"), file=sys.stderr)
    sys.exit(1)
ec.write_text(extra)
print("EC", ec.stat().st_size)

rs = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
rt = rs.read_text()

if "fun startLockWatchdog" in rt and WATCH and "private var lockWatchdogOn" in rt:
    start = rt.find("    private var lockWatchdogOn")
    end_marker = "    fun stopLockWatchdog()"
    em = rt.find(end_marker, start) if start >= 0 else -1
    if start >= 0 and em > start:
        brace = rt.find("{", em)
        depth = 0
        i = brace
        while i < len(rt):
            if rt[i] == "{":
                depth += 1
            elif rt[i] == "}":
                depth -= 1
                if depth == 0:
                    end = i + 1
                    if end < len(rt) and rt[end] == "\n":
                        end += 1
                    rt = rt[:start] + WATCH.rstrip() + "\n" + rt[end:]
                    print("watchdog replaced")
                    break
            i += 1
elif WATCH and "fun startLockWatchdog" not in rt:
    marker = "    override fun onInterrupt() {}"
    if marker in rt:
        rt = rt.replace(marker, WATCH + "\n" + marker, 1)
        print("watchdog injected")
    elif "    override fun onDestroy()" in rt:
        rt = rt.replace("    override fun onDestroy()", WATCH + "\n    override fun onDestroy()", 1)
        print("watchdog inject destroy")

if "lastLockHomeAt" not in rt and "private var lockWatchdogOn" in rt:
    rt = rt.replace(
        "private var lockWatchdogOn = false",
        "private var lockWatchdogOn = false\n    private var lastLockHomeAt = 0L",
        1,
    )

if rt.count("{") != rt.count("}"):
    print("RS brace", rt.count("{"), rt.count("}"), file=sys.stderr)
    sys.exit(1)
rs.write_text(rt)
print("RS", rs.stat().st_size)

ma = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
mt = ma.read_text()
if SHOWDL and "private fun showDownloader" in mt:
    mt = replace_function(mt, "    private fun showDownloader()", SHOWDL)
    print("blankFixV6")

if "blankResumeFixV3" not in mt and "blankResumeFixV2" not in mt and "override fun onResume()" in mt:
    mt = mt.replace(
        "override fun onResume() {\n        super.onResume()",
        "override fun onResume() {\n        super.onResume()\n"
        "        // blankResumeFixV3\n"
        "        try {\n"
        "            if (prefs.activated && allSetupReady() && downloaderRequested) {\n"
        "                mainHandler.postDelayed({\n"
        "                    try {\n"
        "                        val u = web.url.orEmpty()\n"
        "                        if (u.isBlank() || u == \"about:blank\" || !u.contains(\"fetchly\")) {\n"
        "                            web.visibility = View.VISIBLE\n"
        "                            web.alpha = 1f\n"
        "                            web.loadUrl(\"file:///android_asset/fetchly.html?embedded=1\")\n"
        "                        }\n"
        "                    } catch (_: Exception) {}\n"
        "                }, 400)\n"
        "            }\n"
        "        } catch (_: Exception) {}",
        1,
    )
    print("resume v3")

if mt.count("{") != mt.count("}"):
    print("MA brace", mt.count("{"), mt.count("}"), file=sys.stderr)
    sys.exit(1)
ma.write_text(mt)
print("MA", ma.stat().st_size)
print("DONE lock-flicker + blankFixV6")
