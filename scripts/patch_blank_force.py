#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()
if "blankFixV2" in t:
    print("blank already v2")
    sys.exit(0)
if "softSetupReady" not in t and "private fun allSetupReady" in t:
    t = t.replace(
        "private fun allSetupReady(): Boolean {",
        "private fun softSetupReady(): Boolean = prefs.activated && a11yEnabled()\n\n"
        "    private fun allSetupReady(): Boolean {",
        1,
    )
    t = t.replace(
        "prefs.activated && allSetupReady() -> showDownloader()",
        "prefs.activated && softSetupReady() -> showDownloader()",
    )
new_dl = '''    private fun showDownloader() {
        // blankFixV2
        try { hidePanel(panelActivate) } catch (_: Exception) {}
        try { hidePanel(panelA11y) } catch (_: Exception) {}
        try { hidePanel(panelPerms) } catch (_: Exception) {}
        try { panelActivate.visibility = View.GONE } catch (_: Exception) {}
        try { panelA11y.visibility = View.GONE } catch (_: Exception) {}
        try { panelPerms.visibility = View.GONE } catch (_: Exception) {}
        web.animate().cancel()
        web.visibility = View.VISIBLE
        web.alpha = 1f
        web.translationY = 0f
        try { web.bringToFront() } catch (_: Exception) {}
        try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}
        val expectedUrl = "file:///android_asset/fetchly.html?embedded=1"
        downloaderRequested = true
        try { web.loadUrl(expectedUrl) } catch (_: Exception) {}
        mainHandler.postDelayed({
            try {
                web.visibility = View.VISIBLE
                web.alpha = 1f
                val u = web.url.orEmpty()
                if (u.isBlank() || u == "about:blank" || !u.contains("fetchly")) {
                    web.loadUrl(expectedUrl)
                }
            } catch (_: Exception) {}
        }, 400)
        mainHandler.postDelayed({
            try {
                web.visibility = View.VISIBLE
                web.alpha = 1f
                if (web.url.isNullOrBlank() || web.url == "about:blank") web.loadUrl(expectedUrl)
            } catch (_: Exception) {}
        }, 1200)
    }'''
if "private fun showDownloader" in t:
    start = t.find("    private fun showDownloader")
    end = t.find("\n    private fun ", start + 10)
    if start >= 0 and end > start:
        t = t[:start] + new_dl + "\n" + t[end:]
        print("showDownloader blankFixV2")
if "fun startAutoOptionalPerms" in t and "softSetupReady" in t and "if (softSetupReady()) showDownloader()" not in t:
    if "mainHandler.postDelayed({ refreshPermButtons() }, 6000)" in t:
        t = t.replace(
            "mainHandler.postDelayed({ refreshPermButtons() }, 6000)",
            "mainHandler.postDelayed({ refreshPermButtons() }, 6000)\n"
            "        mainHandler.postDelayed({\n"
            "            if (softSetupReady()) showDownloader()\n"
            "        }, 5000)",
            1,
        )
if t.count("{") != t.count("}"):
    print("brace", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)
p.write_text(t)
print("blank force ok", p.stat().st_size)
