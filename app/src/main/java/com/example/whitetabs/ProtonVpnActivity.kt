package com.example.whitetabs

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import android.graphics.Color

class ProtonVpnActivity : Activity() {
    private val requestImport = 7401
    private val requestConsent = 7402
    private var controller: ProtonWireGuard? = null
    private val prefs by lazy { getSharedPreferences("browser", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 22, 22, 22)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply { text = "PROTON VPN"; textSize = 24f; setTextColor(Color.rgb(25,35,60)) })
        root.addView(TextView(this).apply { text = "Embedded WireGuard tunnel"; textSize = 14f })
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
        addButton("SIGN IN & GENERATE CONFIG") { showProtonWebsite() }
        addButton("IMPORT .CONF FILE") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }, requestImport)
        }
        val status = TextView(this).apply {
            text = if (prefs.getString("proton_wireguard_config", null).isNullOrBlank()) "Configuration not imported" else "Configuration ready"
        }
        root.addView(status)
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
            webViewClient = WebViewClient()
            setDownloadListener { url, userAgent, _, _, _ ->
                try {
                    val req = DownloadManager.Request(android.net.Uri.parse(url))
                        .setTitle("Proton WireGuard configuration")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "ProtonVPN.conf")
                    CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                    req.addRequestHeader("User-Agent", userAgent ?: "")
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    Toast.makeText(this@ProtonVpnActivity, "Downloaded. Now import the .conf file.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) { Toast.makeText(this@ProtonVpnActivity, e.message ?: "Download failed", Toast.LENGTH_LONG).show() }
            }
            loadUrl("https://account.protonvpn.com/downloads")
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(Button(this@ProtonVpnActivity).apply {
                text = "IMPORT DOWNLOADED CONFIG"
                setOnClickListener {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                    startActivityForResult(pick, requestImport)
                }
            })
        }
        AlertDialog.Builder(this).setTitle("Proton account").setView(box)
            .setNegativeButton("CLOSE") { _, _ -> web.destroy() }.show()
    }

    @Deprecated("Legacy activity result used for Android VPN consent and document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestConsent) {
            if (resultCode == RESULT_OK) connect()
            return
        }
        if (requestCode == requestImport && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw java.io.IOException("Cannot read selected file")
                require(raw.contains("[Interface]", true) && raw.contains("[Peer]", true)) { "Not a WireGuard configuration" }
                prefs.edit().putString("proton_wireguard_config", raw).apply()
                Toast.makeText(this, "WireGuard configuration imported", Toast.LENGTH_LONG).show()
            } catch (e: Exception) { Toast.makeText(this, e.message ?: "Import failed", Toast.LENGTH_LONG).show() }
        }
    }

    private fun connect() {
        val raw = prefs.getString("proton_wireguard_config", null)
        if (raw.isNullOrBlank()) {
            AlertDialog.Builder(this).setMessage("Generate and import your Proton WireGuard .conf file first.")
                .setPositiveButton("SET UP") { _, _ -> showProtonWebsite() }.setNegativeButton("CANCEL", null).show()
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) { startActivityForResult(consent, requestConsent); return }
        val onlyBrowser = prefs.getBoolean("proton_browser_only", false)
        Thread {
            try {
                if (controller == null) controller = ProtonWireGuard(this)
                controller!!.connect(raw, onlyBrowser, packageName)
                runOnUiThread { Toast.makeText(this, "VPN connected", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                runOnUiThread { AlertDialog.Builder(this).setTitle("VPN connection failed")
                    .setMessage(e.message ?: "Unknown error").setPositiveButton("OK", null).show() }
            }
        }.start()
    }
}
