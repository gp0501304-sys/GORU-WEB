package com.example.whitetabs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URLEncoder

class MainActivity : Activity() {
    private data class BrowserTab(
        val id: Int,
        val profile: String,
        var title: String = "New tab",
        var url: String = "https://www.google.com",
        var webView: WebView? = null
    )

    private val tabs = mutableListOf<BrowserTab>()
    private var activeId = -1
    private var nextId = 1
    private lateinit var tabStrip: LinearLayout
    private lateinit var webHost: FrameLayout
    private lateinit var address: EditText
    private lateinit var countLabel: TextView
    private lateinit var progress: ProgressBar
    private val blue = Color.rgb(37, 99, 235)
    private val ink = Color.rgb(25, 35, 52)
    private val muted = Color.rgb(105, 116, 132)
    private val line = Color.rgb(229, 233, 239)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            showUnsupported()
            return
        }
        buildUi()
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        val savedCount = prefs.getInt("count", 0).coerceIn(0, 10)
        if (savedCount == 0) {
            addTab("https://www.google.com")
        } else {
            for (i in 0 until savedCount) {
                val id = prefs.getInt("id_$i", nextId)
                nextId = maxOf(nextId, id + 1)
                val profile = prefs.getString("profile_$i", "tab_profile_$id") ?: "tab_profile_$id"
                val url = prefs.getString("url_$i", "https://www.google.com") ?: "https://www.google.com"
                val tab = BrowserTab(id, profile, url = url)
                tabs.add(tab)
                createWebView(tab)
            }
            activeId = prefs.getInt("active", tabs.first().id).takeIf { wanted -> tabs.any { it.id == wanted } } ?: tabs.first().id
            showActiveTab()
        }
        renderTabs()
    }

    private fun showUnsupported() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(TextView(this).apply {
            text = "Separate tab cookies are not supported by the WebView installed on this device. Update Android System WebView or Chrome, then reopen WhiteTabs Browser. No shared-cookie fallback is used."
            textSize = 17f
            setTextColor(ink)
            gravity = Gravity.CENTER
        })
        setContentView(root)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 10, 12, 10)
            setBackgroundColor(Color.WHITE)
        }
        header.addView(TextView(this).apply {
            text = "WhiteTabs"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countLabel = TextView(this).apply { textSize = 12f; setTextColor(muted) }
        header.addView(countLabel)
        root.addView(header)
        root.addView(divider())

        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10, 8, 10, 8)
        }
        address = EditText(this).apply {
            textSize = 14f
            isSingleLine = true
            hint = "Search or enter website"
            setTextColor(ink)
            setHintTextColor(muted)
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(14, 0, 14, 0)
            background = rounded(Color.rgb(245, 247, 250), 14)
            setSelectAllOnFocus(false)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    navigateFromAddress(); true
                } else false
            }
        }
        addressRow.addView(address, LinearLayout.LayoutParams(0, 46, 1f))
        addressRow.addView(actionButton("GO", true) { navigateFromAddress() }, LinearLayout.LayoutParams(48, 42).apply { leftMargin = 8 })
        root.addView(addressRow)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 3))
        root.addView(divider())

        val tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 7, 8, 7)
        }
        tabScroll.addView(tabStrip)
        root.addView(tabScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 54))
        root.addView(divider())
        webHost = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            setBackgroundColor(Color.WHITE)
        }
        controls.addView(actionButton("‹", false) { currentWeb()?.let { if (it.canGoBack()) it.goBack() } }, weightParams())
        controls.addView(actionButton("›", false) { currentWeb()?.let { if (it.canGoForward()) it.goForward() } }, weightParams())
        controls.addView(actionButton("↻", false) { currentWeb()?.reload() }, weightParams())
        controls.addView(actionButton("＋", true) { addTab("https://www.google.com") }, weightParams())
        controls.addView(actionButton("Clear", false) { clearCurrentTab() }, weightParams())
        root.addView(divider())
        root.addView(controls)
        setContentView(root)
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, 46, 1f).apply { leftMargin = 3; rightMargin = 3 }

    private fun actionButton(label: String, primary: Boolean, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = if (label.length > 2) 13f else 22f
        typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.WHITE else ink)
        background = rounded(if (primary) blue else Color.rgb(245, 247, 250), 12)
        setOnClickListener { action() }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * resources.displayMetrics.density
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(line)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
    }

    private fun addTab(initialUrl: String) {
        if (tabs.size >= 10) {
            Toast.makeText(this, "Maximum 10 tabs reached", Toast.LENGTH_SHORT).show()
            return
        }
        val id = nextId++
        val tab = BrowserTab(id, "whitetabs_$id", url = initialUrl)
        tabs.add(tab)
        createWebView(tab)
        activate(tab.id)
        renderTabs()
        saveTabs()
    }

    private fun createWebView(tab: BrowserTab) {
        val view = WebView(this)
        // Must be the first WebView operation: each tab gets a distinct WebView profile.
        WebViewCompat.setProfile(view, tab.profile)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.loadsImagesAutomatically = true
        view.settings.javaScriptCanOpenWindowsAutomatically = false
        view.settings.setSupportMultipleWindows(false)
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (tab.id == activeId) {
                    progress.visibility = View.VISIBLE
                    progress.progress = 5
                    if (url != null) address.setText(url)
                }
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) tab.url = url
                tab.title = view?.title?.takeIf { it.isNotBlank() } ?: hostName(url)
                if (tab.id == activeId) {
                    progress.visibility = View.GONE
                    address.setText(tab.url)
                    renderTabs()
                }
                saveTabs()
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tab.id == activeId) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) tab.title = title
                if (tab.id == activeId) renderTabs()
            }
        }
        tab.webView = view
        view.loadUrl(tab.url)
    }

    private fun activate(id: Int) {
        if (tabs.none { it.id == id }) return
        activeId = id
        showActiveTab()
        renderTabs()
        saveTabs()
    }

    private fun showActiveTab() {
        webHost.removeAllViews()
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        tab.webView?.let { webHost.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        address.setText(tab.url)
    }

    private fun renderTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        countLabel.text = "${tabs.size}/10 tabs"
        tabs.forEach { tab ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 0, 8, 0)
                background = rounded(if (tab.id == activeId) Color.rgb(232, 240, 255) else Color.rgb(245, 247, 250), 12)
                setOnClickListener { activate(tab.id) }
            }
            val title = TextView(this).apply {
                text = tab.title.take(15)
                textSize = 12f
                setTextColor(if (tab.id == activeId) blue else ink)
                maxWidth = (112 * resources.displayMetrics.density).toInt()
                isSingleLine = true
            }
            chip.addView(title)
            val close = TextView(this).apply {
                text = "  ×"
                textSize = 17f
                setTextColor(muted)
                setOnClickListener { closeTab(tab.id) }
            }
            chip.addView(close)
            tabStrip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 38).apply { rightMargin = 7 })
        }
    }

    private fun closeTab(id: Int) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val tab = tabs[index]
        webHost.removeView(tab.webView)
        tab.webView?.stopLoading()
        tab.webView?.destroy()
        tab.webView = null
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            activeId = -1
            addTab("https://www.google.com")
        } else if (activeId == id) {
            activate(tabs[(index - 1).coerceAtLeast(0)].id)
        }
        renderTabs()
        saveTabs()
    }

    private fun clearCurrentTab() {
        val tab = tabs.firstOrNull { it.id == activeId } ?: return
        AlertDialog.Builder(this)
            .setTitle("Clear this tab's data?")
            .setMessage("This permanently signs this tab out of websites and clears its cookies, site storage and browsing cache. Other tabs are not affected.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear data") { _, _ -> resetTabProfile(tab) }
            .show()
    }

    private fun resetTabProfile(tab: BrowserTab) {
        val resumeUrl = tab.webView?.url ?: tab.url
        webHost.removeView(tab.webView)
        tab.webView?.stopLoading()
        tab.webView?.destroy()
        tab.webView = null
        try {
            // Delete only after the tab WebView is destroyed. setProfile() will
            // recreate the named profile when the replacement WebView is created.
            ProfileStore.getInstance().deleteProfile(tab.profile)
            tab.url = resumeUrl
            tab.title = "New tab"
            createWebView(tab)
            if (tab.id == activeId) showActiveTab()
            renderTabs()
            saveTabs()
            Toast.makeText(this, "This tab's cookies and website data were cleared", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not clear tab data: ${e.message ?: "unsupported WebView"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun navigateFromAddress() {
        val raw = address.text.toString().trim()
        if (raw.isEmpty()) return
        val target = if (raw.contains(" ")) {
            "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
        } else if (raw.startsWith("http://") || raw.startsWith("https://")) raw
        else if (raw.contains(".") && !raw.startsWith(".")) "https://$raw"
        else "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
        currentWeb()?.loadUrl(target)
        address.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun currentWeb() = tabs.firstOrNull { it.id == activeId }?.webView
    private fun hostName(url: String?): String = try { android.net.Uri.parse(url).host ?: "New tab" } catch (_: Exception) { "New tab" }

    private fun saveTabs() {
        val prefs = getSharedPreferences("browser", MODE_PRIVATE).edit()
        prefs.putInt("count", tabs.size)
        prefs.putInt("active", activeId)
        tabs.forEachIndexed { index, tab ->
            prefs.putInt("id_$index", tab.id)
            prefs.putString("profile_$index", tab.profile)
            prefs.putString("url_$index", tab.webView?.url ?: tab.url)
        }
        prefs.apply()
    }

    override fun onBackPressed() {
        val web = currentWeb()
        if (web?.canGoBack() == true) web.goBack() else if (tabs.size > 1) closeTab(activeId) else super.onBackPressed()
    }

    override fun onPause() {
        saveTabs()
        super.onPause()
    }

    override fun onDestroy() {
        tabs.forEach { it.webView?.destroy() }
        super.onDestroy()
    }
}
