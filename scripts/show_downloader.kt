    private fun showDownloader() {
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
                    val i = intent
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    finish()
                    startActivity(i)
                    try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }, 2600)
    }
