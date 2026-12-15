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
    private var controller: FreeWireGuard? = null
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
        root.addView(TextView(this).apply { text = "FREE VPN"; textSize = 24f; setTextColor(Color.rgb(25,35,60)) })
        root.addView(TextView(this).apply { text = "Built-in WireGuard VPN • VPNBook free servers"; textSize = 14f })
        val mode = Spinner(this)
        mode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Entire Phone", "GORU WEB Only"))
        mode.setSelection(if (prefs.getBoolean("freevpn_browser_only", false)) 1 else 0)
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                prefs.edit().putBoolean("freevpn_browser_only", position == 1).apply()
            }
        }
        root.addView(mode)
        fun addButton(text: String, action: () -> Unit) {
            root.addView(Button(this).apply { this.text = text; setOnClickListener { action() } })
        }
        addButton("GENERATE FREE VPN CONFIG") { showVpnBookWebsite() }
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

    private fun showVpnBookWebsite() {
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            setDownloadListener { url, userAgent, _, _, _ ->
                try {
                    val fileName = "VPNBook-${System.currentTimeMillis()}.conf"
                    val req = DownloadManager.Request(android.net.Uri.parse(url))
                        .setTitle("VPNBook WireGuard configuration")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                    req.addRequestHeader("User-Agent", userAgent ?: "")
                    val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                    pendingDownloadId = manager.enqueue(req)
                    status.text = "Downloading VPNBook configuration…"
                    Toast.makeText(this@FreeVpnActivity, "Configuration downloading. It will be added automatically.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this@FreeVpnActivity, e.message ?: "Download failed", Toast.LENGTH_LONG).show()
                }
            }
            loadUrl("https://ducp1tauzqrtp.cloudfront.net/freevpn/wireguard-vpn")
        }
        AlertDialog.Builder(this).setTitle("VPNBook free configuration").setView(web)
            .setNegativeButton("CLOSE") { _, _ -> web.destroy() }.show()
    }

    private fun importCompletedDownload(downloadId: Long) {
        try {
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(downloadId)
            manager.query(query).use { cursor ->
                if (cursor == null || !cursor.moveToFirst()) throw java.io.IOException("Downloaded file was not found")
                val column = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                if (column < 0 || cursor.getInt(column) != DownloadManager.STATUS_SUCCESSFUL) {
                    throw java.io.IOException("VPNBook configuration download failed")
                }
            }
            val uri = manager.getUriForDownloadedFile(downloadId) ?: throw java.io.IOException("Cannot open downloaded configuration")
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw java.io.IOException("Cannot read downloaded configuration")
            saveConfig(raw)
            runOnUiThread {
                updateConfigStatus()
                Toast.makeText(this, "VPNBook .conf added automatically. You can connect now.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            runOnUiThread {
                status.text = "Auto-add failed: ${e.message ?: "unknown error"}"
                AlertDialog.Builder(this).setTitle("Could not add configuration automatically")
                    .setMessage((e.message ?: "Unknown error") + "\nGenerate a valid WireGuard .conf file on VPNBook.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun saveConfig(raw: String) {
        require(raw.contains("[Interface]", true) && raw.contains("[Peer]", true)) {
            "The downloaded file is not a valid WireGuard .conf configuration."
        }
        prefs.edit()
            .putString("freevpn_wireguard_config", raw)
            .putLong("freevpn_config_saved_at", System.currentTimeMillis())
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

    private fun isConfigExpired(): Boolean {
        val savedAt = prefs.getLong("freevpn_config_saved_at", 0L)
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
        return savedAt <= 0L || System.currentTimeMillis() - savedAt >= sevenDaysMs
    }

    private fun updateConfigStatus() {
        if (!::status.isInitialized) return
        val config = prefs.getString("freevpn_wireguard_config", null)
        if (config.isNullOrBlank()) {
            status.text = "No configuration yet • Generate a free VPNBook config"
            return
        }
        val savedAt = prefs.getLong("freevpn_config_saved_at", 0L)
        if (savedAt <= 0L) {
            status.text = "Configuration date unknown • Generate a fresh config"
            return
        }
        val sevenDaysMs = 7L * 24L * 60L * 60L * 1000L
        val remaining = savedAt + sevenDaysMs - System.currentTimeMillis()
        if (remaining <= 0L) {
            status.text = "Configuration expired • Renew free configuration"
        } else {
            val daysLeft = (remaining + 24L * 60L * 60L * 1000L - 1L) / (24L * 60L * 60L * 1000L)
            status.text = "Free configuration active • Expires in $daysLeft day(s)"
        }
    }

    private fun connect() {
        val raw = prefs.getString("freevpn_wireguard_config", null)
        if (raw.isNullOrBlank()) {
            AlertDialog.Builder(this).setMessage("Generate a free WireGuard configuration on VPNBook. Accept its conditions and complete any verification. It will be added automatically.")
                .setPositiveButton("SET UP") { _, _ -> showVpnBookWebsite() }.setNegativeButton("CANCEL", null).show()
            return
        }
        if (isConfigExpired()) {
            AlertDialog.Builder(this)
                .setTitle("Free configuration expired")
                .setMessage("VPNBook free WireGuard configurations are valid for 7 days. Generate a new free configuration to continue.")
                .setPositiveButton("RENEW FREE CONFIG") { _, _ -> showVpnBookWebsite() }
                .setNegativeButton("CANCEL", null)
                .show()
            updateConfigStatus()
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) { startActivityForResult(consent, requestConsent); return }
        val onlyBrowser = prefs.getBoolean("freevpn_browser_only", false)
        Thread {
            try {
                if (controller == null) controller = FreeWireGuard(this)
                controller!!.connect(raw, onlyBrowser, packageName)
                runOnUiThread { Toast.makeText(this, "VPN connected", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("VPN connection failed")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }
}
