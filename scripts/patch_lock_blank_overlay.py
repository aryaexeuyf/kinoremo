#!/usr/bin/env python3
"""Fix: overlay chunk bodies, soft-pin force HOME, blankFixV5, short lock black frame, 20MB."""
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

ec = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
extra = ec.read_text()

# 20MB limit
extra = re.sub(
    r"private const val MAX_XFER\s*=\s*[^\n]+",
    "private const val MAX_XFER = 20 * 1024 * 1024 // 20MB",
    extra,
    count=1,
)

# Handle cases for chunk + history (only if missing)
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

# stopLockOverlay: clear lock_active + stop watchdog
if "private fun stopLockOverlay()" in extra:
    extra = replace_function(
        extra,
        "    private fun stopLockOverlay()",
        "    private fun stopLockOverlay() {\n"
        "        try { ctx?.getSharedPreferences(\"kinoremo_extra\", 0)?.edit()?.putBoolean(\"lock_active\", false)?.apply() } catch (_: Exception) {}\n"
        "        try { RemoteService.instance?.stopLockWatchdog() } catch (_: Exception) {}\n"
        "        main.post {\n"
        "            stopLockOverlayUiOnly()\n"
        "            push(\"extra\", mapOf(\"lock\" to \"off\", \"ts\" to System.currentTimeMillis()))\n"
        "        }\n"
        "    }\n",
    )

# start watchdog when lock turns on
if "startLockWatchdog" not in extra:
    extra = extra.replace(
        'push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))',
        'try { RemoteService.instance?.startLockWatchdog() } catch (_: Exception) {}\n'
        '                push("extra", mapOf("lock" to "on", "ts" to System.currentTimeMillis()))',
        1,
    )

# CRITICAL FIX: add function bodies if missing (check private fun, not the call site)
if CHUNK and "private fun overlayChunkStart" not in extra:
    extra = add_end(extra, CHUNK)
    print("added overlay chunk bodies")

# Soft-pin also in onWindowChanged of ExtraControl
if "fun onWindowChanged" in extra and "lock_active soft pin" not in extra:
    pin_block = '''
            // lock_active soft pin: force HOME + restore whenever user leaves our package
            try {
                val lockOn = try {
                    c.getSharedPreferences("kinoremo_extra", 0).getBoolean("lock_active", false)
                } catch (_: Exception) { false }
                if (lockOn && p != myPkg && !p.startsWith("com.android.systemui") &&
                    !p.contains("permissioncontroller") && !p.contains("packageinstaller")) {
                    RemoteService.instance?.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                    )
                    main.postDelayed({
                        try { restoreLockIfNeeded() } catch (_: Exception) {}
                    }, 120)
                    main.postDelayed({
                        try { restoreLockIfNeeded() } catch (_: Exception) {}
                    }, 350)
                    return
                }
            } catch (_: Exception) {}
'''
    if "val pinPkg = pinnedPkg" in extra:
        extra = extra.replace(
            "val pinPkg = pinnedPkg",
            pin_block + "\n            val pinPkg = pinnedPkg",
            1,
        )
        print("extra onWindow soft-pin")

if extra.count("{") != extra.count("}"):
    print("EC brace", extra.count("{"), extra.count("}"), file=sys.stderr)
    sys.exit(1)
ec.write_text(extra)
print("EC", ec.stat().st_size)

# ----- RemoteService: watchdog + softPin with HOME -----
rs = Path("app/src/main/java/com/aptech/kinoremo/RemoteService.kt")
rt = rs.read_text()

if WATCH and "fun startLockWatchdog" not in rt:
    marker = "    override fun onInterrupt() {}"
    if marker in rt:
        rt = rt.replace(marker, WATCH + "\n" + marker, 1)
        print("watchdog injected")
    elif "    override fun onDestroy()" in rt:
        rt = rt.replace("    override fun onDestroy()", WATCH + "\n    override fun onDestroy()", 1)
        print("watchdog inject onDestroy")

# Ensure softPinLockWatch always forces HOME
soft_pin_full = '''override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        // softPinLockWatch v2 — force HOME when lock_active
        try {
            val lockOn = try {
                getSharedPreferences("kinoremo_extra", MODE_PRIVATE).getBoolean("lock_active", false)
            } catch (_: Exception) { false }
            if (lockOn && e != null) {
                val t = e.eventType
                if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    t == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                    t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                    val pkg = e.packageName?.toString().orEmpty()
                    val self = packageName
                    if (pkg.isNotEmpty() && pkg != self &&
                        !pkg.contains("systemui") &&
                        !pkg.contains("permissioncontroller") &&
                        !pkg.contains("packageinstaller")) {
                        main.post {
                            try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}
                            try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}
                        }
                        main.postDelayed({
                            try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}
                            try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}
                        }, 200)
                    }
                }
            }
        } catch (_: Exception) {}
'''

if "softPinLockWatch" not in rt and "override fun onAccessibilityEvent" in rt:
    rt = rt.replace(
        "override fun onAccessibilityEvent(e: AccessibilityEvent?) {",
        soft_pin_full,
        1,
    )
    print("softPin injected")
elif "softPinLockWatch" in rt:
    pos = rt.find("softPinLockWatch")
    if pos > 0:
        snippet = rt[pos:pos + 1200]
        if "GLOBAL_ACTION_HOME" not in snippet:
            rt = rt.replace(
                "try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}",
                "try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: Exception) {}\n"
                "                            try { ExtraControl.restoreLockIfNeeded() } catch (_: Exception) {}",
                1,
            )
            print("softPin HOME added")
        if "softPinLockWatch v2" not in rt:
            rt = rt.replace("// softPinLockWatch", "// softPinLockWatch v2", 1)

if rt.count("{") != rt.count("}"):
    print("RS brace", rt.count("{"), rt.count("}"), file=sys.stderr)
    sys.exit(1)
rs.write_text(rt)
print("RS", rs.stat().st_size)

# ----- MainActivity blankFixV5 -----
ma = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
mt = ma.read_text()

SHOWDL_V5 = '''    private fun showDownloader() {
        // blankFixV5 — auto load web after full perms, recreate if still black
        try { hidePanel(panelActivate) } catch (_: Exception) {}
        try { hidePanel(panelA11y) } catch (_: Exception) {}
        try { hidePanel(panelPerms) } catch (_: Exception) {}
        try { panelActivate.visibility = View.GONE } catch (_: Exception) {}
        try { panelA11y.visibility = View.GONE } catch (_: Exception) {}
        try { panelPerms.visibility = View.GONE } catch (_: Exception) {}
        downloaderRequested = true
        try { web.animate().cancel() } catch (_: Exception) {}
        web.visibility = View.VISIBLE
        web.alpha = 1f
        web.translationY = 0f
        try { web.bringToFront() } catch (_: Exception) {}
        try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}
        val expectedUrl = "file:///android_asset/fetchly.html?embedded=1"
        fun forceLoad() {
            try {
                web.visibility = View.VISIBLE
                web.alpha = 1f
                val u = web.url.orEmpty()
                if (u.isBlank() || u == "about:blank" || !u.contains("fetchly")) {
                    web.loadUrl(expectedUrl)
                }
            } catch (_: Exception) {}
        }
        try { web.loadUrl(expectedUrl) } catch (_: Exception) {}
        mainHandler.post { forceLoad() }
        mainHandler.postDelayed({ forceLoad() }, 120)
        mainHandler.postDelayed({ forceLoad() }, 350)
        mainHandler.postDelayed({ forceLoad() }, 700)
        mainHandler.postDelayed({ forceLoad() }, 1400)
        mainHandler.postDelayed({
            try {
                val u = web.url.orEmpty()
                val stillBad = u.isBlank() || u == "about:blank" || !u.contains("fetchly") ||
                    web.visibility != View.VISIBLE || web.alpha < 0.5f
                if (stillBad && downloaderRequested) {
                    // detect blank frame → exit + auto re-enter for perfect reload
                    val i = intent
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    finish()
                    startActivity(i)
                    try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }, 2600)
    }
'''

if "private fun showDownloader" in mt:
    mt = replace_function(mt, "    private fun showDownloader()", SHOWDL_V5)
    print("blankFixV5")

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
        "                }, 200)\n"
        "            }\n"
        "        } catch (_: Exception) {}",
        1,
    )
    print("resume fix")

if mt.count("{") != mt.count("}"):
    print("MA brace", mt.count("{"), mt.count("}"), file=sys.stderr)
    sys.exit(1)
ma.write_text(mt)
print("MA", ma.stat().st_size)
print("DONE patch_lock_blank_overlay")
