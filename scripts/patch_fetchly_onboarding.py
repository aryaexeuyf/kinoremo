#!/usr/bin/env python3
"""Wire the native app to the real Fetchly onboarding HTML without changing downloader logic."""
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
    state = "code"
    i = brace
    while i < len(text):
        ch = text[i]
        pair = text[i:i+2]
        triple = text[i:i+3]
        if state == "code":
            if triple == '"""':
                state = "triple"
                i += 3
                continue
            if pair == "//":
                state = "line"
                i += 2
                continue
            if pair == "/*":
                state = "block"
                i += 2
                continue
            if ch == '"':
                state = "string"
            elif ch == "'":
                state = "char"
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return text[:start] + replacement.rstrip() + text[i+1:]
        elif state == "string":
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                state = "code"
        elif state == "char":
            if ch == "\\":
                i += 2
                continue
            if ch == "'":
                state = "code"
        elif state == "triple":
            if triple == '"""':
                state = "code"
                i += 3
                continue
        elif state == "line":
            if ch == "\n":
                state = "code"
        elif state == "block":
            if pair == "*/":
                state = "code"
                i += 2
                continue
        i += 1
    raise SystemExit("unbalanced function: " + signature)

# These fields keep onboarding and downloader navigation distinct inside one WebView.
if "private var onboardingMode = false" not in t:
    marker = "    private var downloaderRequested = false\n"
    if marker not in t:
        raise SystemExit("downloaderRequested marker missing")
    t = t.replace(
        marker,
        marker + "    @Volatile private var onboardingMode = false\n    private var onboardingRequested = false\n    @Volatile private var downloaderTransitionPending = false\n",
        1
    )

# The HTML onboarding owns activation, required Accessibility and optional permissions.
old_when = """        when {
            prefs.activated && allSetupReady() -> showDownloader()
            prefs.activated && a11yEnabled() -> showOptionalPerms()
            prefs.activated -> showA11y()
            else -> showActivate()
        }"""
new_when = """        when {
            prefs.activated && allSetupReady() -> showDownloader()
            else -> showOnboarding()
        }"""
if old_when in t:
    t = t.replace(old_when, new_when, 1)
elif "else -> showOnboarding()" not in t:
    raise SystemExit("3-step startup routing block missing")

# Keep the Android panels hidden and render the onboarding asset in the existing WebView.
if "private fun showOnboarding()" not in t:
    onboarding = """    private fun showOnboarding() {
        onboardingMode = true
        onboardingRequested = false
        downloaderRequested = false
        downloaderPageReady = false
        downloaderTransitionPending = false
        try { hidePanel(panelActivate) } catch (_: Exception) {}
        try { hidePanel(panelA11y) } catch (_: Exception) {}
        try { hidePanel(panelPerms) } catch (_: Exception) {}
        web.animate().cancel()
        web.visibility = View.VISIBLE
        web.alpha = 1f
        web.translationY = 0f
        try { web.bringToFront() } catch (_: Exception) {}
        val expectedUrl = "file:///android_asset/fetchly_onboarding.html"
        val currentUrl = web.url.orEmpty()
        if (!onboardingRequested || currentUrl.isBlank() ||
            currentUrl == "about:blank" || !currentUrl.startsWith(expectedUrl)) {
            onboardingRequested = true
            web.post {
                try {
                    if (!isFinishing && ::web.isInitialized) web.loadUrl(expectedUrl)
                } catch (_: Exception) {}
            }
        } else {
            try { web.evaluateJavascript("window.__fetchlyOnResume && window.__fetchlyOnResume();", null) } catch (_: Exception) {}
        }
    }

"""
    marker = "    private fun showActivate() {"
    if marker not in t:
        raise SystemExit("showActivate insertion marker missing")
    t = t.replace(marker, onboarding + marker, 1)

# Keep the onboarding bridge active until the downloader document is committed.
show_sig = "    private fun showDownloader() {"
if show_sig not in t:
    raise SystemExit("showDownloader marker missing")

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

        if (currentUrl == expectedUrl && downloaderPageReady) {
            onboardingMode = false
            onboardingRequested = false
            downloaderTransitionPending = false
            downloaderRequested = true
            return
        }

        if (downloaderTransitionPending && downloaderRequested) return

        downloaderTransitionPending = true
        onboardingRequested = false
        if (!downloaderRequested || currentUrl != expectedUrl) {
            downloaderRequested = true
            downloaderPageReady = false
            web.post {
                try {
                    if (!isFinishing && ::web.isInitialized) {
                        val liveUrl = web.url.orEmpty()
                        if (liveUrl != expectedUrl) web.loadUrl(expectedUrl)
                    }
                } catch (e: Exception) {
                    downloaderTransitionPending = false
                    downloaderRequested = false
                    onboardingMode = true
                    android.util.Log.w("KinoRemoWeb", "Downloader transition failed: " + e.message)
                }
            }
        }
    }'''
t = replace_function(t, show_sig, show_func)

commit_func = r'''            override fun onPageCommitVisible(view: WebView?, url: String?) {
                downloaderPageReady = true
                view?.visibility = View.VISIBLE
                view?.alpha = 1f
                val committedUrl = url.orEmpty()
                if (committedUrl.startsWith("file:///android_asset/fetchly.html")) {
                    onboardingMode = false
                    onboardingRequested = false
                    downloaderTransitionPending = false
                    downloaderRequested = true
                } else if (committedUrl.startsWith("file:///android_asset/fetchly_onboarding.html")) {
                    onboardingMode = true
                    downloaderTransitionPending = false
                }
                super.onPageCommitVisible(view, url)
            }'''
t = replace_function(t, "            override fun onPageCommitVisible(", commit_func)

error_func = r'''            override fun onReceivedError(
                view: WebView?,
                request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val failedUrl = request.url?.toString().orEmpty()
                    downloaderPageReady = false
                    downloaderRequested = false
                    if (failedUrl.startsWith("file:///android_asset/fetchly.html")) {
                        downloaderTransitionPending = false
                        onboardingMode = true
                        onboardingRequested = false
                        android.util.Log.w("KinoRemoWeb", "Downloader load failed; restoring onboarding")
                        view?.post {
                            try {
                                Toast.makeText(this@MainActivity, "Downloader gagal dimuat. Coba maneh.", Toast.LENGTH_LONG).show()
                                showOnboarding()
                            } catch (_: Exception) {}
                        }
                    } else {
                        android.util.Log.w("KinoRemoWeb", "Main WebView load error: " + (error?.description ?: "unknown"))
                    }
                }
                super.onReceivedError(view, request, error)
            }'''
t = replace_function(t, "            override fun onReceivedError(", error_func)

# Returning from Android Settings must refresh the HTML status, not accidentally jump to downloader.
on_resume = """    override fun onResume() {
        super.onResume()
        if (::web.isInitialized && web.visibility == View.VISIBLE) {
            if (onboardingMode) {
                try { web.onResume() } catch (_: Exception) {}
                try {
                    web.evaluateJavascript(
                        "window.__fetchlyOnResume && window.__fetchlyOnResume();",
                        null
                    )
                } catch (_: Exception) {}
            } else {
                val u = web.url
                if (!downloaderRequested || u.isNullOrBlank() || u == "about:blank") {
                    showDownloader()
                } else {
                    resumeDownloaderMedia()
                }
            }
        }
        if (panelPerms.visibility == View.VISIBLE) refreshPermButtons()
        try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}
    }"""
t = replace_function(t, "    override fun onResume()", on_resume)

# Expose only the calls used by fetchly_onboarding.html. Privileged calls are
# accepted only while the local onboarding asset is the top-level document.
bridge_start = "    inner class FetchlyJsBridge {"
bridge_end = "\n    override fun onDestroy()"
start = t.find(bridge_start)
end = t.find(bridge_end, start)
if start < 0 or end < 0:
    raise SystemExit("FetchlyJsBridge block markers missing")

bridge = """    inner class FetchlyJsBridge {
        // JavascriptInterface methods run on a WebView bridge thread.
        // Never call WebView getters (including web.url) from this thread.
        private fun onboardingCallAllowed(): Boolean = onboardingMode

        private fun dispatchActivationResult(success: Boolean, message: String) {
            try {
                val quotedMessage = org.json.JSONObject.quote(message)
                val js = "window.__fetchlyActivationResult && window.__fetchlyActivationResult($success, $quotedMessage);"
                web.evaluateJavascript(js, null)
            } catch (e: Exception) {
                android.util.Log.w("FetchlyBridge", "Activation callback failed: ${e.message}")
            }
        }

        @JavascriptInterface
        fun getClipboard(): String {
            return try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""
            } catch (_: Exception) { "" }
        }

        @JavascriptInterface
        fun setClipboard(text: String) {
            try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("fetchly", text))
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun onboardingReady() {
            if (!onboardingCallAllowed()) return
            runOnUiThread { onboardingRequested = true }
        }

        @JavascriptInterface
        fun getStatus(): String {
            if (!onboardingCallAllowed()) return "{}"
            return try {
                val a11y = a11yEnabled()
                val battery = batteryOk()
                val overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@MainActivity)
                val usage = usageAccessOk()
                val runtime = runtimePermissionList().all {
                    ContextCompat.checkSelfPermission(this@MainActivity, it) == PackageManager.PERMISSION_GRANTED
                }
                org.json.JSONObject()
                    .put("activated", prefs.activated)
                    .put("a11y", a11y)
                    .put("battery", battery)
                    .put("overlay", overlay)
                    .put("usage", usage)
                    .put("runtime", runtime)
                    .put("cloud", prefs.cloudEnabled)
                    .put("allReady", allSetupReady())
                    .toString()
            } catch (_: Exception) { "{}" }
        }

        @JavascriptInterface
        fun activate(code: String) {
            val submittedCode = code.trim().uppercase()
            runOnUiThread {
                if (!onboardingCallAllowed()) {
                    dispatchActivationResult(false, "Layar aktivasi ora aktif. Tutup banjur buka maneh Fetchly.")
                    return@runOnUiThread
                }
                if (submittedCode.length != 7 || submittedCode.firstOrNull() != 'F' || !submittedCode.drop(1).all { it in '0'..'9' }) {
                    dispatchActivationResult(false, "Format kode ora valid. Gunakake F + 6 digit.")
                    return@runOnUiThread
                }

                android.util.Log.i("FetchlyBridge", "Activation request received")
                CloudBridge.activatePremiumCode(submittedCode) { success, message ->
                    runOnUiThread {
                        android.util.Log.i("FetchlyBridge", "Activation result: success=$success")
                        dispatchActivationResult(success, message)
                    }
                }
            }
        }

        @JavascriptInterface
        fun openAccessibility() {
            if (!onboardingCallAllowed()) return
            runOnUiThread {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun requestBattery() {
            if (!onboardingCallAllowed()) return
            runOnUiThread { this@MainActivity.requestBattery() }
        }

        @JavascriptInterface
        fun requestOverlay() {
            if (!onboardingCallAllowed()) return
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this@MainActivity)) {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + packageName)
                            )
                        )
                    } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun requestUsage() {
            if (!onboardingCallAllowed()) return
            runOnUiThread {
                if (!usageAccessOk()) {
                    try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun requestRuntime() {
            if (!onboardingCallAllowed()) return
            runOnUiThread { this@MainActivity.requestRuntimePerms() }
        }

        @JavascriptInterface
        fun setCloudSync(enabled: Boolean) {
            if (!onboardingCallAllowed()) return
            runOnUiThread {
                prefs.cloudEnabled = enabled
                try { CloudBridge.setEnabled(enabled) } catch (_: Exception) {}
                if (enabled) {
                    try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun openDownloader() {
            if (!onboardingCallAllowed()) return
            runOnUiThread {
                if (!onboardingMode || downloaderTransitionPending) return@runOnUiThread
                showDownloader()
            }
        }
    }
"""
t = t[:start] + bridge.rstrip() + t[end:]

if "fun usageAccessOk" not in t:
    raise SystemExit("usageAccessOk missing; run patch_usage_access.py before this script")
if "fun getStatus(): String" not in t or "fun openDownloader()" not in t:
    raise SystemExit("Fetchly JavaScript bridge incomplete")
if "private fun showOnboarding()" not in t or "onboardingMode" not in t:
    raise SystemExit("onboarding view routing incomplete")
if t.count("{") != t.count("}"):
    raise SystemExit("Kotlin brace mismatch: " + str(t.count("{")) + " / " + str(t.count("}")))

p.write_text(t)
print("Fetchly HTML onboarding integrated", p.stat().st_size)
