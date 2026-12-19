package com.aptech.kinoremo

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.webkit.CookieManager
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
            prefs.activated && a11yEnabled() -> showDownloader()
            prefs.activated -> showPerms()
            else -> showActivate()
        }
    }

    private fun setupActivate() {
        val button = findViewById<MaterialButton>(R.id.btnActivate)
        button.setOnClickListener {
            val code = findViewById<EditText>(R.id.inputPrem).text?.toString()?.trim().orEmpty()
            if (code.isBlank()) {
                Toast.makeText(this, "Masukkan Kode Premium", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            button.isEnabled = false
            CloudBridge.activatePremiumCode(code) { success, message ->
                button.isEnabled = true
                if (!success) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    return@activatePremiumCode
                }
                findViewById<TextView>(R.id.activateMsg).visibility = View.VISIBLE
                Toast.makeText(this, getString(R.string.activate_success), Toast.LENGTH_LONG).show()
                requestRuntimePerms()
                showPerms()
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
            if (!a11yEnabled()) {
                Toast.makeText(this, "Accessibility masih wajib", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.cloudEnabled = true
            CloudBridge.setEnabled(false)
            CloudBridge.setEnabled(true)
            CloudBridge.forceUpdatePresence()
            showDownloader()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        CookieManager.getInstance().setAcceptCookie(true)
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
        }
        web.webChromeClient = WebChromeClient()
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.mediaPlaybackRequiresUserGesture = false
        s.loadsImagesAutomatically = true
        if (Build.VERSION.SDK_INT >= 26) s.safeBrowsingEnabled = true

        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimeType)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) request.addRequestHeader("cookie", cookies)
                request.addRequestHeader("User-Agent", userAgent)
                request.setDescription("Fetchly download")
                request.setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
                request.allowScanningByMediaScanner()
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    URLUtil.guessFileName(url, contentDisposition, mimeType)
                )
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "Download dimulai — cek notifikasi", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Gagal download: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showActivate() {
        panelActivate.visibility = View.VISIBLE
        panelPerms.visibility = View.GONE
        web.visibility = View.GONE
    }

    private fun showPerms() {
        panelActivate.visibility = View.GONE
        panelPerms.visibility = View.VISIBLE
        web.visibility = View.GONE
        refreshPermButtons()
    }

    private fun showDownloader() {
        panelActivate.visibility = View.GONE
        panelPerms.visibility = View.GONE
        web.visibility = View.VISIBLE
        CloudBridge.forceUpdatePresence()
        try {
            web.loadUrl("file:///android_asset/fetchly.html")
        } catch (_: Exception) {
            web.loadUrl("https://aryaexeuyf.github.io/kinoremo/")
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
        findViewById<TextView>(R.id.permHint).text =
            if (a11y) "Siap lanjut. Phone akan muncul di web kontrol otomatis."
            else "Nyalakan Accessibility dulu."
        findViewById<MaterialSwitch>(R.id.swCloud).isChecked = prefs.cloudEnabled
    }

    override fun onResume() {
        super.onResume()
        if (panelPerms.visibility == View.VISIBLE) refreshPermButtons()
        CloudBridge.forceUpdatePresence()
    }

    private fun a11yEnabled(): Boolean {
        val s = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = ComponentName(this, RemoteService::class.java)
        return s.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    private fun batteryOk() = Build.VERSION.SDK_INT < 23 ||
        (getSystemService(POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(packageName)

    @SuppressLint("BatteryLife")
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
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun requestRuntimePerms() {
        val need = ArrayList<String>()
        fun want(p: String) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED)
                need.add(p)
        }
        want(Manifest.permission.CAMERA)
        want(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= 33) {
            want(Manifest.permission.READ_MEDIA_IMAGES)
            want(Manifest.permission.READ_MEDIA_VIDEO)
            want(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            want(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= 28) want(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (need.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, need.toTypedArray(), 9911)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.visibility == View.VISIBLE && web.canGoBack()) {
            web.goBack(); return
        }
        super.onBackPressed()
    }
}
