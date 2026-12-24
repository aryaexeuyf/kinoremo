#!/usr/bin/env python3
"""Make the embedded Fetchly WebView load once, recover from renderer death and expose committed content."""
from pathlib import Path
import sys

p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()

def replace_function(text, signature, replacement):
    start = text.find(signature)
    if start < 0:
        raise SystemExit("missing function: " + signature)
    brace = text.find("{", start)
    if brace < 0:
        raise SystemExit("missing body: " + signature)
    depth = 0
    quote = None
    escaped = False
    for i in range(brace, len(text)):
        ch = text[i]
        if quote:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[:start] + replacement.rstrip() + text[i + 1:]
    raise SystemExit("unbalanced function: " + signature)

if "private var downloaderPageReady = false" not in t:
    marker = "    private var downloaderRequested = false\n"
    if marker not in t:
        raise SystemExit("downloaderRequested marker missing")
    t = t.replace(marker, marker + "    private var downloaderPageReady = false\n", 1)

client_marker = "        web.webViewClient = object : WebViewClient() {\n"
if client_marker not in t:
    raise SystemExit("WebViewClient marker missing")

if "override fun onPageCommitVisible" not in t:
    methods = r'''            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                downloaderPageReady = false
                super.onPageStarted(view, url, favicon)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                downloaderPageReady = true
                view?.visibility = View.VISIBLE
                view?.alpha = 1f
                super.onPageCommitVisible(view, url)
            }

'''
    t = t.replace(client_marker, client_marker + methods, 1)

page_finished = r'''
            override fun onPageFinished(view: WebView?, url: String?) {
                downloaderPageReady = true
                view?.visibility = View.VISIBLE
                view?.alpha = 1f
                try {
                    view?.evaluateJavascript(
                        "(function(){try{document.documentElement.classList.add('native-shell');var s=document.getElementById('splash');if(s)s.remove();var a=document.getElementById('bgm');if(a){a.volume=0.35;var p=a.play();if(p&&p.catch)p.catch(function(){});}}catch(e){}})();",
                        null
                    )
                } catch (_: Exception) {}
            }'''
if "downloaderPageReady = true" not in t[t.find("override fun onPageFinished"):t.find("override fun onPageFinished")+700]:
    t = replace_function(t, "            override fun onPageFinished(", page_finished)

if "override fun onRenderProcessGone" not in t:
    render_methods = r'''
            override fun onReceivedError(
                view: WebView?,
                request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    downloaderPageReady = false
                    downloaderRequested = false
                    android.util.Log.w("KinoRemoWeb", "Main WebView load error: \${error?.description}")
                }
                super.onReceivedError(view, request, error)
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                if (view === web) runOnUiThread { recreateDownloaderWebView() }
                return true
            }

'''
    anchor = "            override fun shouldOverrideUrlLoading"
    if anchor not in t:
        raise SystemExit("shouldOverrideUrlLoading anchor missing")
    t = t.replace(anchor, render_methods + anchor, 1)

show_func = r'''
    private fun showDownloader() {
        try { hidePanel(panelActivate) } catch (_: Exception) {}
        try { hidePanel(panelA11y) } catch (_: Exception) {}
        try { hidePanel(panelPerms) } catch (_: Exception) {}
        panelActivate.visibility = View.GONE
        panelA11y.visibility = View.GONE
        panelPerms.visibility = View.GONE
        web.animate().cancel()
        web.visibility = View.VISIBLE
        web.alpha = 1f
        web.translationY = 0f
        try { web.bringToFront() } catch (_: Exception) {}
        try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}

        val expectedUrl = "file:///android_asset/fetchly.html?embedded=1"
        val currentUrl = web.url.orEmpty()
        // Do not reload a page that is already navigating. Multiple blind retries
        // used to restart its JS/audio while the WebView was still committing.
        if (!downloaderRequested || (!currentUrl.isBlank() && currentUrl != "about:blank" && currentUrl != expectedUrl)) {
            downloaderRequested = true
            downloaderPageReady = false
            web.post {
                try {
                    if (!isFinishing && ::web.isInitialized) web.loadUrl(expectedUrl)
                } catch (e: Exception) {
                    android.util.Log.w("KinoRemoWeb", "load downloader failed: \${e.message}")
                }
            }
        }
    }'''
t = replace_function(t, "    private fun showDownloader()", show_func)

if "private fun recreateDownloaderWebView()" not in t:
    recreate = r'''
    private fun recreateDownloaderWebView() {
        try {
            val old = web
            val parent = old.parent as? android.view.ViewGroup ?: run {
                downloaderRequested = false
                downloaderPageReady = false
                return
            }
            val index = parent.indexOfChild(old).coerceAtLeast(0)
            val params = old.layoutParams
            try { old.stopLoading() } catch (_: Exception) {}
            try { parent.removeView(old) } catch (_: Exception) {}
            try { old.destroy() } catch (_: Exception) {}
            val replacement = WebView(this)
            replacement.id = R.id.web
            replacement.layoutParams = params
            parent.addView(replacement, index)
            web = replacement
            downloaderRequested = false
            downloaderPageReady = false
            setupWeb()
            showDownloader()
        } catch (e: Exception) {
            android.util.Log.e("KinoRemoWeb", "WebView recovery failed", e)
        }
    }

'''
    marker = "    override fun onPause() {\n"
    if marker not in t:
        raise SystemExit("onPause insertion marker missing")
    t = t.replace(marker, recreate + marker, 1)

if t.count("{") != t.count("}"):
    raise SystemExit(f"brace mismatch: {t.count('{')} / {t.count('}')}")
p.write_text(t)
print("WebView recovery patch applied.")
