#!/usr/bin/env python3
"""Fix blank WebView after permissions WITHOUT skipping optional permission screen."""
from pathlib import Path
import sys
import re
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()

if "softSetupReady" in t:
    t = t.replace("prefs.activated && softSetupReady() -> showDownloader()",
                  "prefs.activated && allSetupReady() -> showDownloader()")
    t = re.sub(r"\n\s*private fun softSetupReady\(\): Boolean = prefs\.activated && a11yEnabled\(\)\n", "\n", t)
    print("removed softSetupReady skip")

if "blankFixV2" not in t and "private fun showDownloader" in t:
    new_dl = '''    private fun showDownloader() {
        // blankFixV2 — only after allSetupReady (activation + a11y + optional)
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
        }, 350)
        mainHandler.postDelayed({
            try {
                web.visibility = View.VISIBLE
                web.alpha = 1f
                if (web.url.isNullOrBlank() || web.url == "about:blank") web.loadUrl(expectedUrl)
            } catch (_: Exception) {}
        }, 1000)
    }'''
    start = t.find("    private fun showDownloader")
    end = t.find("\n    private fun ", start + 10)
    if start >= 0 and end > start:
        t = t[:start] + new_dl + "\n" + t[end:]
        print("showDownloader blankFixV2 keep-3step")
elif "blankFixV2" in t:
    print("blankFixV2 already")

if "if (softSetupReady()) showDownloader()" in t:
    t = t.replace(
        "        mainHandler.postDelayed({\n"
        "            if (softSetupReady()) showDownloader()\n"
        "        }, 5000)",
        "",
    )
    print("removed auto-skip 5s")

if t.count("{") != t.count("}"):
    print("brace", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)
p.write_text(t)
print("blank force ok", p.stat().st_size)
