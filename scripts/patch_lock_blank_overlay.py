#!/usr/bin/env python3
from pathlib import Path
import re, sys, base64

def replace_function(src, signature, new_body):
    idx = src.find(signature)
    if idx < 0: return src
    brace = src.find("{", idx)
    if brace < 0: return src
    depth = 0; i = brace
    while i < len(src):
        if src[i] == "{": depth += 1
        elif src[i] == "}":
            depth -= 1
            if depth == 0:
                end = i + 1
                if end < len(src) and src[end] == "\n": end += 1
                return src[:idx] + new_body.rstrip() + "\n" + src[end:]
        i += 1
    return src

def add_end(text, block):
    lines = text.rstrip().splitlines()
    if not lines or lines[-1].strip() != "}": raise SystemExit("no end")
    return "\n".join(lines[:-1]) + "\n" + block.rstrip() + "\n}\n"

CHUNK = Path("scripts/overlay_chunk_block.kt").read_text() if Path("scripts/overlay_chunk_block.kt").exists() else ""
WATCH = Path("scripts/lock_watchdog.kt").read_text() if Path("scripts/lock_watchdog.kt").exists() else ""
SHOWDL = Path("scripts/show_downloader.kt").read_text() if Path("scripts/show_downloader.kt").exists() else ""

ec = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
extra = ec.read_text()
extra = re.sub(r"private const val MAX_XFER\s*=\s*[^\n]+", "private const val MAX_XFER = 20 * 1024 * 1024 // 20MB", extra, count=1)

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

if CHUNK and "overlayChunkStart" not in extra:
    extra = add_end(extra, CHUNK)

if extra.count("{") != extra.count("}"):
    print("EC brace", extra.count("{"), extra.count("}"), file=sys.stderr); sys.exit(1)
ec.write_text(extra); print("EC", ec.stat().st_size)

rs = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt"); rt = rs.read_text()
if WATCH and "fun startLockWatchdog" not in rt:
    marker = "    override fun onInterrupt() {}"
    if marker in rt:
        rt = rt.replace(marker, WATCH + "\n" + marker, 1)
    elif "    override fun onDestroy()" in rt:
        rt = rt.replace("    override fun onDestroy()", WATCH + "\n    override fun onDestroy()", 1)
    print("watchdog")
if "softPinLockWatch" in rt:
    pos = rt.find("softPinLockWatch")
    if pos > 0 and "GLOBAL_ACTION_HOME" not in rt[pos:pos+900]:
        rt = rt.replace(
            "try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}",
            "try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}\n"
            "                            try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}",
            1,
        )
if rt.count("{") != rt.count("}"):
    print("RS brace", rt.count("{"), rt.count("}"), file=sys.stderr); sys.exit(1)
rs.write_text(rt); print("RS", rs.stat().st_size)

ma = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt"); mt = ma.read_text()
if SHOWDL and "private fun showDownloader" in mt:
    mt = replace_function(mt, "    private fun showDownloader()", SHOWDL)
    print("blankFixV4")
if "blankResumeFixV2" not in mt and "override fun onResume() {\n        super.onResume()" in mt:
    mt = mt.replace(
        "override fun onResume() {\n        super.onResume()",
        "override fun onResume() {\n        super.onResume()\n"
        "        // blankResumeFixV2\n"
        "        try {\n"
        "            if (prefs.activated && allSetupReady()) {\n"
        "                mainHandler.postDelayed({\n"
        "                    try {\n"
        "                        val u = web.url.orEmpty()\n"
        "                        if (u.isBlank() || u == \"about:blank\" || !u.contains(\"fetchly\") ||\n"
        "                            web.visibility != View.VISIBLE || web.alpha < 0.5f) showDownloader()\n"
        "                    } catch (_: Exception) {}\n"
        "                }, 250)\n"
        "            }\n"
        "        } catch (_: Exception) {}",
        1,
    )
    print("resume")
if mt.count("{") != mt.count("}"):
    print("MA brace", mt.count("{"), mt.count("}"), file=sys.stderr); sys.exit(1)
ma.write_text(mt); print("MA", ma.stat().st_size)
print("DONE")
