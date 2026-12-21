package com.aptech.kinoremo

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var panelActivate: View
    private lateinit var panelPerms: View
    private lateinit var web: WebView
    private var webSoftPaused = false
    private var downloaderRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        prefs.enabled = false

        panelActivate = findViewById(R.id.panelActivate)
        panelPerms = findViewById(R.id.panelPerms)
        web = findViewById(R.id.web)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom); ins
        }

        setupActivate()
        setupPerms()
        setupWeb()
        CloudBridge.init(this)

        when {
            prefs.activated && allSetupReady() -> showDownloader()
            prefs.activated -> showPerms()
            else -> showActivate()
        }
    }

    private fun setupActivate() {
        val button = findViewById<MaterialButton>(R.id.btnActivate)
        button.setOnClickListener {
            val code = findViewById<EditText>(R.id.inputPrem).text?.toString()?.trim().orEmpty()
            if (code.isBlank()) {
                Toast.makeText(this, "Masukkan kode Premium terlebih dahulu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            button.isEnabled = false
            button.text = "Memvalidasi..."
            // Single call — CloudBridge.activatePremiumCode already retries internally (up to 5).
            CloudBridge.activatePremiumCode(code) { success, message ->
                runOnUiThread {
                    button.isEnabled = true
                    button.text = "Aktivasi Sekarang"
                    if (!success) {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        if (prefs.activated) showPerms()
                        return@runOnUiThread
                    }
                    findViewById<TextView>(R.id.activateMsg).visibility = View.VISIBLE
                    Toast.makeText(this@MainActivity, getString(R.string.activate_success), Toast.LENGTH_LONG).show()
                    requestRuntimePerms()
                    showPerms()
                }
            }
        }
    }

    private fun setupPerms() {
        findViewById<MaterialButton>(R.id.btnA11y).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<MaterialButton>(R.id.btnBattery).setOnClickListener { requestBattery() }
        findViewById<MaterialButton>(R.id.btnOverlay).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Exception) {}
            }
        }
        findViewById<MaterialButton>(R.id.btnRuntime).setOnClickListener { requestRuntimePerms() }
        findViewById<MaterialSwitch>(R.id.swCloud).apply {
            isChecked = prefs.cloudEnabled
            setOnCheckedChangeListener { _, on ->
                prefs.cloudEnabled = on
                CloudBridge.setEnabled(on)
            }
        }
        findViewById<MaterialButton>(R.id.btnContinue).setOnClickListener {
            if (!allSetupReady()) {
                refreshPermButtons()
                Toast.makeText(this, "Selesaikan semua izin terlebih dahulu", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.cloudEnabled = true
            CloudBridge.setEnabled(true)
            CloudBridge.forceUpdatePresence()
            showDownloader()
        }
    }

    private fun allSetupReady(): Boolean {
        val ov = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        val runtime = runtimePermissionList().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        return a11yEnabled() && batteryOk() && ov && runtime && prefs.cloudEnabled
    }

    private fun runtimePermissionList(): List<String> {
        val need = ArrayList<String>()
        need.add(Manifest.permission.CAMERA)
        need.add(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) {
            need.add(Manifest.permission.READ_MEDIA_IMAGES)
            need.add(Manifest.permission.READ_MEDIA_VIDEO)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= 28) need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return need
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        CookieManager.getInstance().setAcceptCookie(true)
        web.setBackgroundColor(Color.rgb(7, 9, 15))
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return false
                if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("blob:")) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    return true
                } catch (_: Exception) {
                    return false
                }
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                try {
                    view?.evaluateJavascript(
                        "(function(){try{document.documentElement.classList.add('native-shell');var s=document.getElementById('splash');if(s)s.remove();var a=document.getElementById('bgm');if(a){a.volume=0.35;var p=a.play();if(p&&p.catch)p.catch(function(){});}}catch(e){}})();",
                        null
                    )
                } catch (_: Exception) {}
            }
        }
        web.webChromeClient = WebChromeClient()
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.mediaPlaybackRequiresUserGesture = false
        s.loadsImagesAutomatically = true
        try { web.removeJavascriptInterface("FetchlyBridge") } catch (_: Exception) {}
        web.addJavascriptInterface(FetchlyJsBridge(), "FetchlyBridge")
        if (Build.VERSION.SDK_INT >= 26) s.safeBrowsingEnabled = true

        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val fileName = resolveDownloadFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(Uri.parse(url))
                val safeMime = when {
                    !mimeType.isNullOrBlank() && !mimeType.contains("octet-stream") && !mimeType.contains("php") -> mimeType
                    fileName.endsWith(".mp4", true) -> "video/mp4"
                    fileName.endsWith(".mp3", true) -> "audio/mpeg"
                    fileName.endsWith(".jpg", true) || fileName.endsWith(".jpeg", true) -> "image/jpeg"
                    fileName.endsWith(".png", true) -> "image/png"
                    fileName.endsWith(".webm", true) -> "video/webm"
                    else -> mimeType ?: "application/octet-stream"
                }
                request.setMimeType(safeMime)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) request.addRequestHeader("cookie", cookies)
                request.addRequestHeader("User-Agent", userAgent ?: System.getProperty("http.agent"))
                request.setDescription("Fetchly · by APTECH Dev")
                request.setTitle(fileName)
                request.allowScanningByMediaScanner()
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "Download: $fileName", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Gagal download: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun resolveDownloadFileName(url: String, contentDisposition: String?, mimeType: String?): String {
        var name: String? = null
        if (!contentDisposition.isNullOrBlank()) {
            val cd = contentDisposition
            val star = Regex("filename\\*=(?:UTF-8''|utf-8'')([^;]+)", RegexOption.IGNORE_CASE).find(cd)
            if (star != null) name = Uri.decode(star.groupValues[1].trim())
            if (name.isNullOrBlank()) {
                val quoted = Regex("filename=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(cd)
                if (quoted != null) name = quoted.groupValues[1].trim()
            }
            if (name.isNullOrBlank()) {
                val plain = Regex("filename=([^;\\s]+)", RegexOption.IGNORE_CASE).find(cd)
                if (plain != null) name = plain.groupValues[1].trim().trim('"').trim('\'')
            }
        }
        if (name.isNullOrBlank()) {
            try {
                val path = Uri.parse(url).lastPathSegment
                if (!path.isNullOrBlank() && '.' in path && !path.endsWith(".php", true)) name = path
            } catch (_: Exception) {}
        }
        if (name.isNullOrBlank()) name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        if (name.isBlank()) name = "fetchly_" + System.currentTimeMillis()

        val lower = name.lowercase()
        val known = listOf(".mp4", ".mp3", ".m4a", ".wav", ".jpg", ".jpeg", ".png", ".gif", ".webp", ".webm", ".mkv", ".mov", ".pdf", ".zip")
        val hasExt = known.any { lower.endsWith(it) }
        if (!hasExt || lower.endsWith(".php") || lower.endsWith(".html") || lower.endsWith(".asp")) {
            val ext = when {
                mimeType?.contains("mp4") == true || mimeType?.contains("video") == true -> "mp4"
                mimeType?.contains("mpeg") == true || mimeType?.contains("mp3") == true || mimeType?.contains("audio") == true -> "mp3"
                mimeType?.contains("jpeg") == true || mimeType?.contains("jpg") == true -> "jpg"
                mimeType?.contains("png") == true -> "png"
                mimeType?.contains("webm") == true -> "webm"
                url.contains(".mp4", true) -> "mp4"
                url.contains(".mp3", true) -> "mp3"
                url.contains(".jpg", true) || url.contains(".jpeg", true) -> "jpg"
                else -> "mp4"
            }
            val base = name.substringBeforeLast('.').ifBlank { "fetchly_" + System.currentTimeMillis() }
            name = "$base.$ext"
        }
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "mp4")
        val branded = if (base.contains("Fetchly", ignoreCase = true)) base else "$base - Fetchly"
        return "$branded.$ext".take(180)
    }

    private fun animatePanelIn(view: View) {
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.alpha = 0f
        view.translationY = 12f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(230L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun hidePanel(view: View) {
        view.animate().cancel()
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.GONE
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.animate()
            .alpha(0f)
            .translationY(8f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
                view.translationY = 0f
            }
            .start()
    }

    private fun showActivate() {
        hidePanel(panelPerms)
        hidePanel(web)
        animatePanelIn(panelActivate)
    }

    private fun showPerms() {
        hidePanel(panelActivate)
        hidePanel(web)
        animatePanelIn(panelPerms)
        refreshPermButtons()
    }

    private fun showDownloader() {
        hidePanel(panelActivate)
        hidePanel(panelPerms)
        web.animate().cancel()
        web.visibility = View.VISIBLE
        web.alpha = 0f
        web.translationY = 6f
        web.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        CloudBridge.forceUpdatePresence()

        val expectedUrl = "file:///android_asset/fetchly.html?embedded=1"
        val currentUrl = web.url.orEmpty()
        if (!downloaderRequested || currentUrl.isBlank() || currentUrl == "about:blank") {
            downloaderRequested = true
            web.loadUrl(expectedUrl)
        }
    }

    private fun refreshPermButtons() {
        val a11y = a11yEnabled()
        findViewById<MaterialButton>(R.id.btnA11y).text = if (a11y) "On" else "Enable"
        findViewById<MaterialButton>(R.id.btnA11y).isEnabled = !a11y
        val bat = batteryOk()
        findViewById<MaterialButton>(R.id.btnBattery).text = if (bat) "On" else "Allow"
        findViewById<MaterialButton>(R.id.btnBattery).isEnabled = !bat
        val ov = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
        findViewById<MaterialButton>(R.id.btnOverlay).text = if (ov) "On" else "Allow"
        findViewById<MaterialButton>(R.id.btnOverlay).isEnabled = !ov
        val runtime = runtimePermissionList().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        findViewById<MaterialButton>(R.id.btnRuntime).text = if (runtime) "On" else "Allow"
        findViewById<MaterialButton>(R.id.btnRuntime).isEnabled = !runtime
        findViewById<MaterialSwitch>(R.id.swCloud).isChecked = prefs.cloudEnabled
        val ready = allSetupReady()
        findViewById<MaterialButton>(R.id.btnContinue).isEnabled = ready
        val missing = listOf(
            !a11y to "Accessibility",
            !bat to "Battery",
            !ov to "Overlay",
            !runtime to "Izin aplikasi",
            !prefs.cloudEnabled to "Cloud Sync"
        ).filter { it.first }.map { it.second }
        findViewById<TextView>(R.id.permHint).text =
            if (ready) "Semua izin sudah aktif. Fetchly siap dibuka."
            else "Belum selesai: " + missing.joinToString(", ")
    }

    private fun pauseDownloaderMedia() {
        if (!::web.isInitialized) return
        try {
            web.evaluateJavascript(
                "(function(){try{var a=document.getElementById('bgm');if(a){a.pause();}document.querySelectorAll('audio,video').forEach(function(m){try{m.pause();}catch(e){}});}catch(e){}})();",
                null
            )
        } catch (_: Exception) {}
        try { web.onPause() } catch (_: Exception) {}
        webSoftPaused = true
    }

    private fun resumeDownloaderMedia() {
        if (!::web.isInitialized) return
        try { web.onResume() } catch (_: Exception) {}
        if (web.visibility != View.VISIBLE) return
        try {
            web.evaluateJavascript(
                "(function(){try{var a=document.getElementById('bgm');if(a){a.volume=0.45;var p=a.play();if(p&&p.catch)p.catch(function(){});}}catch(e){}})();",
                null
            )
        } catch (_: Exception) {}
        webSoftPaused = false
    }

    override fun onPause() {
        pauseDownloaderMedia()
        super.onPause()
    }

    override fun onStop() {
        pauseDownloaderMedia()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized && web.visibility == View.VISIBLE) {
            val u = web.url
            if (!downloaderRequested || u.isNullOrBlank() || u == "about:blank") {
                showDownloader()
            } else {
                resumeDownloaderMedia()
            }
        }
        if (panelPerms.visibility == View.VISIBLE) refreshPermButtons()
        try { CloudBridge.forceUpdatePresence() } catch (_: Exception) {}
    }

    /** JS bridge so the downloader page can read the system clipboard (WebView clipboard API is unreliable). */
    inner class FetchlyJsBridge {
        @JavascriptInterface
        fun getClipboard(): String {
            return try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""
            } catch (_: Exception) {
                ""
            }
        }

        @JavascriptInterface
        fun setClipboard(text: String) {
            try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("fetchly", text))
            } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        try {
            if (::web.isInitialized) {
                pauseDownloaderMedia()
                web.stopLoading()
                (web.parent as? android.view.ViewGroup)?.removeView(web)
                web.destroy()
            }
        } catch (_: Exception) {}
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 9911) refreshPermButtons()
    }

    private fun a11yEnabled(): Boolean {
        val expected = ComponentName(this, RemoteService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun batteryOk(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestBattery() {
        if (Build.VERSION.SDK_INT < 23) return
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun requestRuntimePerms() {
        val need = runtimePermissionList().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (need.isNotEmpty()) ActivityCompat.requestPermissions(this, need.toTypedArray(), 9911)
    }
}
