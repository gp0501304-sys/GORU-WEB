package com.example.whitetabs

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import android.graphics.Color

class FreeVpnActivity : Activity() {
    private val requestConsent = 7402
    private var controller: ProtonWireGuard? = null
    private val prefs by lazy { getSharedPreferences("browser", MODE_PRIVATE) }
    private var pendingDownloadId: Long = -1L
    private var receiverRegistered = false
    private lateinit var status: TextView

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (completedId != pendingDownloadId || completedId == -1L) return
            importCompletedDownload(completedId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        receiverRegistered = true

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 22, 22, 22)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply { text = "PROTON VPN"; textSize = 24f; setTextColor(Color.rgb(25,35,60)) })
        root.addView(TextView(this).apply { text = "Built-in Proton VPN • WireGuard"; textSize = 14f })
        val mode = Spinner(this)
        mode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Entire Phone", "GORU WEB Only"))
        mode.setSelection(if (prefs.getBoolean("proton_browser_only", false)) 1 else 0)
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                prefs.edit().putBoolean("proton_browser_only", position == 1).apply()
            }
        }
        root.addView(mode)
        fun addButton(text: String, action: () -> Unit) {
            root.addView(Button(this).apply { this.text = text; setOnClickListener { action() } })
        }
        addButton("AUTO DOWNLOAD & IMPORT PROTON CONFIG") { showProtonWebsite() }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(55, 70, 95))
        }
        root.addView(status)
        updateConfigStatus()
        addButton("CONNECT") { connect() }
        addButton("DISCONNECT") {
            Thread {
                try { controller?.disconnect(); runOnUiThread { status.text = "Disconnected" } }
                catch (e: Exception) { runOnUiThread { status.text = e.message ?: "Disconnect failed" } }
            }.start()
        }
        setContentView(root)
    }

    private fun showProtonWebsite() {
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    status.text = "Opening Proton account page…"
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    status.text = "Proton page loaded • Sign in, open Downloads → WireGuard configuration"
                }
                override fun onReceivedError(
                    view: WebView?, request: android.webkit.WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        status.text = "Page failed to load: ${error?.description ?: "network error"}"
                    }
                }
            }
            webChromeClient = android.webkit.WebChromeClient()
            val webView = this
            setDownloadListener { url, userAgent, _, _, _ ->
                try {
                    val fileName = "Proton-${System.currentTimeMillis()}.conf"
                    val req = DownloadManager.Request(android.net.Uri.parse(url))
                        .setTitle("Proton VPN WireGuard configuration")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                    webView.url?.let { req.addRequestHeader("Referer", it) }
                    req.addRequestHeader("User-Agent", userAgent ?: "")
                    val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                    pendingDownloadId = manager.enqueue(req)
                    status.text = "Downloading Proton WireGuard configuration…"
                    Toast.makeText(this@FreeVpnActivity, "Proton configuration downloading. It will be imported automatically.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@FreeVpnActivity, e.message ?: "Download failed", Toast.LENGTH_LONG).show()
                }
            }
            loadUrl("https://account.protonvpn.com/downloads")
        }
        // Use the full activity window: WebView inside a wrap-content AlertDialog
        // can be measured at zero height on some Android versions.
        setContentView(web)
    }

    private fun importCompletedDownload(downloadId: Long) {
        try {
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(downloadId)
            manager.query(query).use { cursor ->
                if (cursor == null || !cursor.moveToFirst()) throw java.io.IOException("Downloaded file was not found")
                val column = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                if (column < 0 || cursor.getInt(column) != DownloadManager.STATUS_SUCCESSFUL) {
                    throw java.io.IOException("Proton configuration download failed")
                }
            }
            val uri = manager.getUriForDownloadedFile(downloadId) ?: throw java.io.IOException("Cannot open downloaded configuration")
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw java.io.IOException("Cannot read downloaded configuration")
            saveConfig(raw)
            runOnUiThread {
                updateConfigStatus()
                Toast.makeText(this, "Proton WireGuard configuration imported. You can connect now.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            runOnUiThread {
                status.text = "Auto-add failed: ${e.message ?: "unknown error"}"
                AlertDialog.Builder(this).setTitle("Could not add configuration automatically")
                    .setMessage((e.message ?: "Unknown error") + "\nGenerate a valid WireGuard .conf file on Proton VPN.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun saveConfig(raw: String) {
        require(raw.contains("[Interface]", true) && raw.contains("[Peer]", true)) {
            "The downloaded file is not a valid WireGuard .conf configuration."
        }
        prefs.edit()
            .putString("proton_wireguard_config", raw)
            .putLong("proton_config_saved_at", System.currentTimeMillis())
            .apply()
    }

    @Deprecated("Legacy activity result used for Android VPN consent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestConsent && resultCode == RESULT_OK) connect()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(downloadReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun updateConfigStatus() {
        if (!::status.isInitialized) return
        val config = prefs.getString("proton_wireguard_config", null)
        status.text = if (config.isNullOrBlank()) {
            "No Proton configuration yet • Sign in to download one"
        } else {
            "Proton WireGuard configuration ready • You can connect"
        }
    }

    private fun connect() {
        val raw = prefs.getString("proton_wireguard_config", null)
        if (raw.isNullOrBlank()) {
            AlertDialog.Builder(this)
                .setTitle("Set up Proton VPN")
                .setMessage("Sign in to your Proton VPN account, open Downloads → WireGuard configuration, choose a server, tap Create, then Download. GORU WEB will automatically import the downloaded .conf file.")
                .setPositiveButton("SET UP PROTON VPN") { _, _ -> showProtonWebsite() }
                .setNegativeButton("CANCEL", null)
                .show()
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            startActivityForResult(consent, requestConsent)
            return
        }
        val onlyBrowser = prefs.getBoolean("proton_browser_only", false)
        Thread {
            try {
                if (controller == null) controller = ProtonWireGuard(this)
                controller!!.connect(raw, onlyBrowser, packageName)
                runOnUiThread {
                    status.text = if (onlyBrowser) "Proton VPN connected • GORU WEB only"
                        else "Proton VPN connected • Entire phone"
                    Toast.makeText(this, "Proton VPN connected", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Proton VPN connection failed")
                        .setMessage(e.message ?: "Unknown error")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }
}
