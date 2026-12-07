package com.example.whitetabs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
        var web: WebView? = null,
        var jsEnabled: Boolean = false,
        var jsAutoRun: Boolean = false
    )

    private val tabs = mutableListOf<BrowserTab>()
    private var activeId = -1
    private var clearingAll = false
    private var nextId = 1
    private lateinit var tabStrip: LinearLayout
    private lateinit var webHost: FrameLayout
    private lateinit var address: EditText
    private lateinit var countLabel: TextView
    private lateinit var progress: ProgressBar
    private val navy = Color.rgb(17, 25, 45)
    private val navy2 = Color.rgb(28, 39, 67)
    private val accent = Color.rgb(111, 92, 255)
    private val ink = Color.rgb(30, 38, 57)
    private val muted = Color.rgb(116, 126, 148)
    private val pale = Color.rgb(243, 245, 251)
    private val dp: Float get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor = navy
        window.navigationBarColor = Color.rgb(12, 18, 34)
        window.decorView.systemUiVisibility = 0
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            showUnsupported()
            return
        }
        buildUi()
        val p = getSharedPreferences("browser", MODE_PRIVATE)
        // Always create ten fixed slots, each with its own persistent profile.
        for (id in 1..10) {
            val profile = "whitetabs_profile_" + id
            val tab = BrowserTab(
                id, profile,
                url = "https://www.instagram.com/",
                jsEnabled = p.getBoolean("js_" + id, false),
                jsAutoRun = p.getBoolean("js_auto_" + id, false)
            )
            tabs.add(tab)
            createWeb(tab)
        }
        activeId = p.getInt("active", 1).coerceIn(1, 10)
        showActive()
        renderTabs()
    }

    private fun showUnsupported() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            setBackgroundColor(navy)
        }
        root.addView(label("Separate cookie profiles are not supported by this device's Android System WebView. Update Android System WebView or Chrome and reopen WhiteTabs.", 17, Color.WHITE))
        setContentView(root)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(247, 248, 252))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(navy, navy2))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brand = label("◈  WHITETABS", 19, Color.WHITE, true)
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        countLabel = label("0 / 10 TABS", 11, Color.rgb(202, 207, 255), true)
        top.addView(countLabel)
        header.addView(top)
        header.addView(label("PRIVATE PROFILES  •  TEN INDEPENDENT SPACES", 10, Color.rgb(178, 188, 218)))
        root.addView(header)

        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        address = EditText(this).apply {
            textSize = 14f
            isSingleLine = true
            hint = "Search or enter website"
            setTextColor(ink)
            setHintTextColor(muted)
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(13).toInt(), 0, dp(10).toInt(), 0)
            background = rounded(pale, 14)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { navigate(); true } else false
            }
        }
        // Compact navigation toolbar shares this row with a short address field.
        // The address field occupies approximately one quarter of the screen width.
        addressRow.addView(address, LinearLayout.LayoutParams(
            (resources.displayMetrics.widthPixels / 4 - dp(8)).coerceAtLeast(dp(72)),
            dp(42).toInt()
        ))
        addressRow.addView(button("GO", true) { navigate() },
            LinearLayout.LayoutParams(dp(34).toInt(), dp(40).toInt()).apply { leftMargin = dp(4).toInt() })

        fun tool(text: String, width: Int, primary: Boolean = false, action: () -> Unit) {
            val b = button(text, primary, action).apply {
                textSize = if (text.length > 3) 9f else 12f
                contentDescription = when (text) {
                    "‹" -> "Back"
                    "›" -> "Forward"
                    "↻" -> "Refresh"
                    "JS" -> "JavaScript editor"
                    "CLR" -> "Clear current tab data"
                    "ALL" -> "Clear all tabs data"
                    else -> text
                }
            }
            addressRow.addView(b, LinearLayout.LayoutParams(dp(width).toInt(), dp(40).toInt()).apply {
                leftMargin = dp(3).toInt()
            })
        }
        tool("‹", 29) { currentWeb()?.let { if (it.canGoBack()) it.goBack() } }
        tool("›", 29) { currentWeb()?.let { if (it.canGoForward()) it.goForward() } }
        tool("↻", 30) { currentWeb()?.reload() }
        tool("JS", 38, true) { showJavaScriptEditor() }
        tool("CLR", 36) { clearTab(activeId) }
        tool("ALL", 42, true) { confirmClearAll() }
        root.addView(addressRow)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(3).toInt()))
        
        val tabHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(4))
        }
        tabHeading.addView(label("YOUR TABS", 11, muted, true), LinearLayout.LayoutParams(0, -2, 1f))
        tabHeading.addView(button("+ NEW TAB", true) { addTab("https://www.instagram.com/") }, LinearLayout.LayoutParams(dp(105).toInt(), dp(34).toInt()))
        root.addView(tabHeading)
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10).toInt(), dp(5).toInt(), dp(10).toInt(), dp(9).toInt())
        }
        scroll.addView(tabStrip)
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(94).toInt()))

        webHost = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHost, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
    }

    private fun dp(v: Int): Int = (v * dp).toInt()
    private fun weight() = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun button(text: String, primary: Boolean, action: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = if (text.length > 4) 11f else 19f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.WHITE else ink)
        background = rounded(if (primary) accent else pale, 12)
        setOnClickListener { action() }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun addTab(url: String) {
        if (tabs.size >= 10) {
            Toast.makeText(this, "All 10 tabs are in use", Toast.LENGTH_SHORT).show()
            return
        }
        val id = nextId++
        val tab = BrowserTab(id, "whitetabs_profile_" + id, url = url)
        tabs.add(tab)
        createWeb(tab)
        activate(id)
        saveTabs()
    }

    private fun createWeb(tab: BrowserTab) {
        val w = WebView(this)
        // Assign profile before touching WebView settings: this isolates cookies and origin storage.
        WebViewCompat.setProfile(w, tab.profile)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.databaseEnabled = true
        w.settings.loadsImagesAutomatically = true
        w.settings.javaScriptCanOpenWindowsAutomatically = false
        w.settings.setSupportMultipleWindows(false)
        w.setBackgroundColor(Color.WHITE)
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (tab.id == activeId) {
                    progress.visibility = View.VISIBLE
                    if (url != null) address.setText(url)
                }
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) tab.url = url
                tab.title = view?.title?.takeIf { it.isNotBlank() } ?: hostName(url)
                if (tab.id == activeId) {
                    progress.visibility = View.GONE
                    address.setText(tab.url)
                }
                // Run this tab's saved script after each page load only when both switches are enabled.
                val prefs = getSharedPreferences("browser", MODE_PRIVATE)
                if (tab.jsEnabled && tab.jsAutoRun) {
                    val savedScript = prefs.getString("code_" + tab.id, "").orEmpty()
                    if (savedScript.isNotBlank()) view?.evaluateJavascript(savedScript, null)
                }
                renderTabs()
                saveTabs()
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, value: Int) {
                if (tab.id == activeId) {
                    progress.progress = value
                    progress.visibility = if (value >= 100) View.GONE else View.VISIBLE
                }
            }
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) tab.title = title
                renderTabs()
            }
        }
        tab.web = w
        // Keep every tab's WebView attached; hide inactive views instead of destroying/reloading them.
        webHost.addView(w, FrameLayout.LayoutParams(-1, -1))
        w.visibility = if (tab.id == activeId) View.VISIBLE else View.INVISIBLE
        w.loadUrl(tab.url)
    }

    private fun activate(id: Int) {
        if (tabs.none { it.id == id }) return
        activeId = id
        tabs.forEach { it.web?.visibility = if (it.id == id) View.VISIBLE else View.INVISIBLE }
        address.setText(tabs.first { it.id == id }.web?.url ?: tabs.first { it.id == id }.url)
        renderTabs()
        saveTabs()
    }

    private fun showActive() {
        tabs.forEach { it.web?.visibility = if (it.id == activeId) View.VISIBLE else View.INVISIBLE }
        val t = tabs.firstOrNull { it.id == activeId } ?: return
        address.setText(t.web?.url ?: t.url)
    }

    private fun renderTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        countLabel.text = tabs.size.toString() + " / 10 TABS"
        tabs.forEachIndexed { index, tab ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(7), dp(8), dp(6))
                background = rounded(if (tab.id == activeId) Color.rgb(235, 232, 255) else Color.WHITE, 13)
                elevation = dp(2).toFloat()
                setOnClickListener { activate(tab.id) }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(label("TAB " + (index + 1), 11, if (tab.id == activeId) accent else ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            val close = TextView(this).apply {
                text = "×"
                textSize = 19f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setOnClickListener { closeTab(tab.id) }
            }
            top.addView(close, LinearLayout.LayoutParams(dp(22), dp(22)))
            card.addView(top)
            card.addView(label(tab.title.take(15), 10, muted))
            val clear = TextView(this).apply {
                text = "⌫ CLEAR DATA"
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(194, 65, 85))
                gravity = Gravity.CENTER
                background = rounded(Color.rgb(255, 237, 240), 8)
                setOnClickListener { clearTab(tab.id) }
            }
            card.addView(clear, LinearLayout.LayoutParams(-1, dp(25)).apply { topMargin = dp(5) })
            tabStrip.addView(card, LinearLayout.LayoutParams(dp(132), dp(82)).apply { rightMargin = dp(8) })
        }
    }

    private fun closeTab(id: Int) {
        val t = tabs.firstOrNull { it.id == id } ?: return
        webHost.removeView(t.web)
        t.web?.stopLoading()
        t.web?.destroy()
        tabs.remove(t)
        if (tabs.isEmpty()) {
            activeId = -1
            addTab("https://www.google.com")
        } else if (activeId == id) activate(tabs.first().id)
        renderTabs()
        saveTabs()
    }

    private fun clearTab(id: Int) {
        if (clearingAll) return
        val t = tabs.firstOrNull { it.id == id } ?: return
        AlertDialog.Builder(this)
            .setTitle("Clear TAB " + (tabs.indexOf(t) + 1) + " data?")
            .setMessage("Only this tab's cookies, login sessions, local storage, website data and cache will be deleted. Other tabs stay separate.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLEAR THIS TAB") { _, _ -> resetProfile(t) }
            .show()
    }

    private fun resetProfile(t: BrowserTab) {
        if (clearingAll) return
        val web = t.web ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            Toast.makeText(this, "Update Android System WebView or Chrome to enable complete data clearing.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            // Clear data inside this WebView's own profile. Never delete the profile itself.
            // The WebView stays attached and its profile remains available after clearing.
            web.stopLoading()
            val profile = WebViewCompat.getProfile(web)
            androidx.webkit.WebStorageCompat.deleteBrowsingData(profile.webStorage) {
                web.clearHistory()
                web.clearFormData()
                web.loadUrl("https://www.instagram.com/")
                t.url = "https://www.instagram.com/"
                renderTabs()
                saveTabs()
                clearingAll = false
                Toast.makeText(this, "TAB " + (tabs.indexOf(t) + 1) + ": cookies, cache and website data cleared", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            clearingAll = false
            Toast.makeText(this, "Could not clear TAB " + (tabs.indexOf(t) + 1) + ": " + (e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmClearAll() {
        if (clearingAll) return
        AlertDialog.Builder(this)
            .setTitle("Clear all app data?")
            .setMessage("Clear cookies, cache and website data in all 10 tabs. All 10 tabs and their separate profiles will remain.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLEAR ALL DATA") { _, _ -> clearingAll = true; clearAllProfiles(0) }
            .show()
    }

    private fun clearAllProfiles(index: Int) {
        if (index >= tabs.size) {
            tabs.forEach { it.web?.loadUrl("https://www.instagram.com/") }
            clearingAll = false
            Toast.makeText(this, "All 10 tabs cleared. Tabs were not removed.", Toast.LENGTH_LONG).show()
            return
        }
        val tab = tabs[index]
        val web = tab.web
        if (web == null) { clearAllProfiles(index + 1); return }
        try {
            web.stopLoading()
            val profile = WebViewCompat.getProfile(web)
            androidx.webkit.WebStorageCompat.deleteBrowsingData(profile.webStorage) {
                web.clearHistory()
                web.clearFormData()
                clearAllProfiles(index + 1)
            }
        } catch (e: Exception) {
            clearingAll = false
            Toast.makeText(this, "Could not clear TAB " + (index + 1) + ": " + (e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun showJavaScriptEditor() {
        val t = tabs.firstOrNull { it.id == activeId } ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        val enabled = CheckBox(this).apply {
            text = "Allow running custom scripts in this tab"
            isChecked = t.jsEnabled
            setTextColor(ink)
        }
        val autoRun = CheckBox(this).apply {
            text = "Autorun saved JavaScript whenever a page loads"
            isChecked = t.jsAutoRun
            setTextColor(ink)
        }
        val code = EditText(this).apply {
            hint = "Write or paste JavaScript here..."
            gravity = Gravity.TOP or Gravity.START
            minLines = 7
            maxLines = 12
            textSize = 13f
            setTextColor(ink)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(pale, 10)
            setText(getSharedPreferences("browser", MODE_PRIVATE).getString("code_" + t.id, ""))
        }
        box.addView(enabled)
        box.addView(autoRun)
        box.addView(label("Autorun works only when custom scripts are allowed. It runs after each completed page load in this tab.", 11, muted))
        box.addView(code, LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(8) })
        val dialog = AlertDialog.Builder(this)
            .setTitle("TAB " + (tabs.indexOf(t) + 1) + " • JavaScript")
            .setView(box)
            .setNegativeButton("CLOSE", null)
            .setNeutralButton("SAVE", null)
            .setPositiveButton("RUN", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                t.jsEnabled = enabled.isChecked
                t.jsAutoRun = autoRun.isChecked
                getSharedPreferences("browser", MODE_PRIVATE).edit()
                    .putBoolean("js_" + t.id, t.jsEnabled)
                    .putBoolean("js_auto_" + t.id, t.jsAutoRun)
                    .putString("code_" + t.id, code.text.toString()).apply()
                Toast.makeText(this, "JavaScript setting saved for this tab", Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                t.jsEnabled = enabled.isChecked
                t.jsAutoRun = autoRun.isChecked
                getSharedPreferences("browser", MODE_PRIVATE).edit()
                    .putBoolean("js_" + t.id, t.jsEnabled)
                    .putBoolean("js_auto_" + t.id, t.jsAutoRun)
                    .putString("code_" + t.id, code.text.toString()).apply()
                if (!t.jsEnabled) {
                    Toast.makeText(this, "Allow custom scripts in this tab first", Toast.LENGTH_SHORT).show()
                } else {
                    val script = code.text.toString()
                    if (script.isNotBlank()) {
                        t.web?.evaluateJavascript(script, null)
                        Toast.makeText(this, "Script sent to TAB " + (tabs.indexOf(t) + 1), Toast.LENGTH_SHORT).show()
                    }
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun navigate() {
        val raw = address.text.toString().trim()
        if (raw.isEmpty()) return
        val target = when {
            raw.startsWith("https://") || raw.startsWith("http://") -> raw
            raw.contains(" ") || !raw.contains(".") -> "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
            else -> "https://" + raw
        }
        currentWeb()?.loadUrl(target)
        address.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun currentWeb() = tabs.firstOrNull { it.id == activeId }?.web
    private fun hostName(url: String?): String = try { android.net.Uri.parse(url).host ?: "New tab" } catch (_: Exception) { "New tab" }

    private fun saveTabs() {
        val p = getSharedPreferences("browser", MODE_PRIVATE).edit()
        p.putInt("count", tabs.size)
        p.putInt("active", activeId)
        tabs.forEachIndexed { i, t ->
            p.putInt("id_" + i, t.id)
            p.putString("profile_" + i, t.profile)
            p.putString("url_" + i, t.web?.url ?: t.url)
            p.putBoolean("js_" + t.id, t.jsEnabled)
        }
        p.apply()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val w = currentWeb()
        if (w?.canGoBack() == true) w.goBack()
        else if (tabs.size > 1) closeTab(activeId)
        else super.onBackPressed()
    }

    override fun onPause() {
        saveTabs()
        super.onPause()
    }

    override fun onDestroy() {
        // Do not pauseTimers() on tab switches; Android may still throttle background pages.
        tabs.forEach { it.web?.destroy() }
        super.onDestroy()
    }
}