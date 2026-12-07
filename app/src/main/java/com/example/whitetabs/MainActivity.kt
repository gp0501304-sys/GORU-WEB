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
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private data class JsScript(val name: String, val code: String, val enabled: Boolean = true)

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
    private var nextId = 11
    private val defaultTabs = 10
    private val maxTabs = 20
    private lateinit var tabStrip: LinearLayout
    private lateinit var webHost: FrameLayout
    private lateinit var spreadsheetButton: TextView
    private lateinit var autoclickerButton: TextView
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
        for (id in 1..defaultTabs) {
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
        nextId = (tabs.maxOfOrNull { it.id } ?: 0) + 1
        activeId = p.getInt("active", 1).coerceIn(1, defaultTabs)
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
            setPadding(dp(12), dp(4), dp(12), dp(2))
        }
        tabHeading.addView(label("YOUR TABS", 11, muted, true), LinearLayout.LayoutParams(0, -2, 1f))
        countLabel = label("10 / 20 TABS", 10, muted, true)
        tabHeading.addView(countLabel, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        tabHeading.addView(button("+ NEW TAB", true) { addTab("https://www.instagram.com/") }, LinearLayout.LayoutParams(dp(92).toInt(), dp(30).toInt()))
        root.addView(tabHeading)
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10).toInt(), dp(5).toInt(), dp(10).toInt(), dp(9).toInt())
        }
        scroll.addView(tabStrip)
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(76).toInt()))

        webHost = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHost, LinearLayout.LayoutParams(-1, 0, 1f))
        spreadsheetButton = TextView(this).apply {
            text = "▦"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            elevation = dp(8).toFloat()
            contentDescription = "Open floating spreadsheet"
            setOnClickListener { showSpreadsheet() }
        }
        webHost.addView(spreadsheetButton, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END or Gravity.BOTTOM).apply { rightMargin = dp(16); bottomMargin = dp(18) })
        autoclickerButton = TextView(this).apply {
            text = "✦"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(22, 145, 112)) }
            elevation = dp(8).toFloat()
            contentDescription = "Open Goru Automation Studio"
            setOnClickListener { showAutoclickerManager() }
        }
        webHost.addView(autoclickerButton, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END or Gravity.BOTTOM).apply { rightMargin = dp(16); bottomMargin = dp(82) })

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
        if (tabs.size >= maxTabs) {
            Toast.makeText(this, "Maximum of " + maxTabs + " tabs reached", Toast.LENGTH_SHORT).show()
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
                // Restore this tab's independent autoclicker after each navigation.
                if (getSharedPreferences("browser", MODE_PRIVATE).getBoolean("auto_enabled_" + tab.id, false) && !getSharedPreferences("browser", MODE_PRIVATE).getBoolean("auto_paused_" + tab.id, false)) {
                    startTabAutoclicker(tab.id)
                }
                // Run each enabled saved script independently after page load.
                if (tab.jsEnabled && tab.jsAutoRun) {
                    loadScripts(tab.id).filter { it.enabled && it.code.isNotBlank() }
                        .forEach { view?.evaluateJavascript(it.code, null) }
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
        spreadsheetButton.bringToFront()
        autoclickerButton.bringToFront()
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
        countLabel.text = tabs.size.toString() + " / " + maxTabs + " TABS"
        tabs.forEachIndexed { index, tab ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(9), dp(5), dp(7), dp(4))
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
            card.addView(clear, LinearLayout.LayoutParams(-1, dp(21)).apply { topMargin = dp(3) })
            tabStrip.addView(card, LinearLayout.LayoutParams(dp(124), dp(66)).apply { rightMargin = dp(7) })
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
            .setMessage("Clear cookies, cache and website data in all " + tabs.size + " open tabs. All tabs and their separate profiles will remain.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLEAR ALL DATA") { _, _ -> clearingAll = true; clearAllProfiles(0) }
            .show()
    }

    private fun clearAllProfiles(index: Int) {
        if (index >= tabs.size) {
            tabs.forEach { it.web?.loadUrl("https://www.instagram.com/") }
            clearingAll = false
            Toast.makeText(this, "All " + tabs.size + " tabs cleared. Tabs were not removed.", Toast.LENGTH_LONG).show()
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

    private fun loadScripts(tabId: Int): MutableList<JsScript> {
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        val raw = prefs.getString("scripts_" + tabId, null)
        if (raw.isNullOrBlank()) {
            val legacy = prefs.getString("code_" + tabId, "").orEmpty()
            return if (legacy.isBlank()) mutableListOf() else mutableListOf(JsScript("My first script", legacy, true))
        }
        return try {
            val array = JSONArray(raw)
            MutableList(array.length()) { i ->
                val item = array.getJSONObject(i)
                JsScript(item.optString("name", "Script " + (i + 1)), item.optString("code", ""), item.optBoolean("enabled", true))
            }
        } catch (_: Exception) { mutableListOf() }
    }

    private fun saveScripts(tabId: Int, scripts: List<JsScript>) {
        val array = JSONArray()
        scripts.forEach { script -> array.put(JSONObject().put("name", script.name).put("code", script.code).put("enabled", script.enabled)) }
        getSharedPreferences("browser", MODE_PRIVATE).edit().putString("scripts_" + tabId, array.toString()).apply()
    }

    private data class ScriptEditorRow(val name: EditText, val enabled: CheckBox, val code: EditText)

    private fun showJavaScriptEditor() {
        val t = tabs.firstOrNull { it.id == activeId } ?: return
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(4)) }
        val master = CheckBox(this).apply { text = "Allow custom JavaScript in this tab"; isChecked = t.jsEnabled; setTextColor(ink) }
        val auto = CheckBox(this).apply { text = "Autorun enabled scripts after every page load"; isChecked = t.jsAutoRun; setTextColor(ink) }
        outer.addView(master)
        outer.addView(auto)
        outer.addView(label("Each script has its own ON/OFF switch. Only enabled scripts run.", 11, muted))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = mutableListOf<ScriptEditorRow>()
        fun addScript(script: JsScript) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(9), dp(7), dp(9), dp(7)); background = rounded(pale, 10) }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val name = EditText(this).apply { setSingleLine(true); hint = "Script name"; textSize = 13f; setTextColor(ink); setText(script.name); background = rounded(Color.WHITE, 8); setPadding(dp(8), 0, dp(8), 0) }
            val toggle = CheckBox(this).apply { text = "ON"; isChecked = script.enabled; setTextColor(ink); textSize = 12f }
            top.addView(name, LinearLayout.LayoutParams(0, dp(40), 1f))
            top.addView(toggle)
            card.addView(top)
            val code = EditText(this).apply { hint = "Paste JavaScript code here"; gravity = Gravity.TOP or Gravity.START; minLines = 4; maxLines = 7; textSize = 12f; setTextColor(ink); setPadding(dp(9), dp(8), dp(9), dp(8)); background = rounded(Color.WHITE, 8); setText(script.code) }
            card.addView(code, LinearLayout.LayoutParams(-1, dp(110)).apply { topMargin = dp(5) })
            val remove = TextView(this).apply { text = "REMOVE SCRIPT"; textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(194, 65, 85)); gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(2)); setOnClickListener { rows.removeAll { it.name === name }; list.removeView(card) } }
            card.addView(remove)
            rows.add(ScriptEditorRow(name, toggle, code))
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        loadScripts(t.id).forEach { addScript(it) }
        if (rows.isEmpty()) addScript(JsScript("Script 1", "", true))
        val scroll = ScrollView(this).apply { addView(list) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, dp(330)).apply { topMargin = dp(6) })
        outer.addView(button("+ ADD JAVASCRIPT", true) { addScript(JsScript("Script " + (rows.size + 1), "", true)) }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(5) })
        val dialog = AlertDialog.Builder(this).setTitle("TAB " + (tabs.indexOf(t) + 1) + " • JavaScript").setView(outer).setNegativeButton("CLOSE", null).setNeutralButton("SAVE", null).setPositiveButton("RUN ENABLED", null).create()
        fun persist() {
            t.jsEnabled = master.isChecked
            t.jsAutoRun = auto.isChecked
            val scripts = rows.mapIndexed { i, row -> JsScript(row.name.text.toString().ifBlank { "Script " + (i + 1) }, row.code.text.toString(), row.enabled.isChecked) }
            saveScripts(t.id, scripts)
            getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean("js_" + t.id, t.jsEnabled).putBoolean("js_auto_" + t.id, t.jsAutoRun).remove("code_" + t.id).apply()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { persist(); Toast.makeText(this, "Scripts and ON/OFF settings saved", Toast.LENGTH_SHORT).show() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                persist()
                if (!t.jsEnabled) Toast.makeText(this, "Turn on Allow custom JavaScript first", Toast.LENGTH_SHORT).show()
                else { val scripts = loadScripts(t.id).filter { it.enabled && it.code.isNotBlank() }; scripts.forEach { t.web?.evaluateJavascript(it.code, null) }; Toast.makeText(this, "Ran " + scripts.size + " enabled script(s)", Toast.LENGTH_SHORT).show() }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    // Each tab stores its own click points, interval, scroll direction and running state.
    private fun showAutoclickerManager() {
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        outer.addView(label("Choose tabs and configure browser-only automation: text/image detection, click points, scrolling and saved scenarios.", 12, muted))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tabs.forEachIndexed { index, tab ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
            val enabled = CheckBox(this).apply {
                text = "TAB " + (index + 1)
                isChecked = getSharedPreferences("browser", MODE_PRIVATE).getBoolean("auto_enabled_" + tab.id, false)
                setTextColor(ink)
                setOnCheckedChangeListener { _, checked ->
                    getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean("auto_enabled_" + tab.id, checked).apply()
                    if (checked) startTabAutoclicker(tab.id) else stopTabAutoclicker(tab.id)
                }
            }
            row.addView(enabled, LinearLayout.LayoutParams(0, dp(44), 1f))
            row.addView(button("CONFIGURE", true) { showAutoclickerConfig(tab.id) }, LinearLayout.LayoutParams(dp(104), dp(38)))
            list.addView(row)
        }
        val scroll = ScrollView(this).apply { addView(list) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, dp(360)))
        AlertDialog.Builder(this).setTitle("Goru Automation Studio • Per tab").setView(outer)
            .setNegativeButton("DONE", null).show()
    }

    private fun showAutoclickerConfig(tabId: Int) {
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        activate(tabId)
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        val interval = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("auto_interval_" + tabId, 1000).toString())
            hint = "Interval in milliseconds (minimum 100)"
        }
        val direction = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("No scrolling", "Up", "Down", "Left", "Right"))
            setSelection(prefs.getInt("auto_direction_" + tabId, 0).coerceIn(0, 4))
        }
        val amount = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("auto_scroll_amount_" + tabId, 30).toString())
            hint = "Scroll pixels per tick"
        }
        val textTargets = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 5
            setText(prefs.getString("auto_text_targets_" + tabId, "") ?: "")
            hint = "One target per line, e.g. Submit / Next / Continue"
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = rounded(Color.WHITE, 8)
        }
        val imageTargets = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            setText(prefs.getString("auto_image_targets_" + tabId, "") ?: "")
            hint = "Image alt text / title / URL keyword (one per line)"
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = rounded(Color.WHITE, 8)
        }
        val conditionLogic = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("OR • any target", "AND • text and image required"))
            setSelection(prefs.getInt("auto_condition_logic_" + tabId, 0).coerceIn(0, 1))
        }
        val actionDelay = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("auto_action_delay_" + tabId, 0).toString())
            hint = "Delay before each click (ms)"
        }
        val textMode = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Exact match", "Partial match", "Exact or partial"))
            setSelection(prefs.getInt("auto_text_mode_" + tabId, 2).coerceIn(0, 2))
        }
        val detectInterval = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("auto_text_detect_interval_" + tabId, 1000).toString())
            hint = "Detection interval in milliseconds (minimum 100)"
        }
        val info = label("Click points are selected directly on this tab's webpage. Add several points before starting.", 11, muted)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        box.addView(label("Click interval (ms)", 12, ink, true))
        box.addView(interval)
        box.addView(label("Automatic scroll direction", 12, ink, true))
        box.addView(direction)
        box.addView(label("Scroll amount per tick (pixels)", 12, ink, true))
        box.addView(amount)
        box.addView(label("Multiple text targets (one per line)", 12, ink, true))
        box.addView(textTargets, LinearLayout.LayoutParams(-1, dp(100)))
        box.addView(label("Image targets (alt/title/URL keywords)", 12, ink, true))
        box.addView(imageTargets, LinearLayout.LayoutParams(-1, dp(82)))
        box.addView(label("Detection condition", 12, ink, true))
        box.addView(conditionLogic)
        box.addView(label("Text matching mode", 12, ink, true))
        box.addView(textMode)
        box.addView(label("Text/image detection interval (ms)", 12, ink, true))
        box.addView(detectInterval)
        box.addView(label("Delay before click (ms)", 12, ink, true))
        box.addView(actionDelay)
        box.addView(info)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; }
        controls.addView(button("START", true) { startTabAutoclicker(tabId); Toast.makeText(this, "Autoclicker started for this tab", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        controls.addView(button("PAUSE", false) { pauseTabAutoclicker(tabId); Toast.makeText(this, "Autoclicker paused", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        controls.addView(button("STOP", false) { stopTabAutoclicker(tabId); Toast.makeText(this, "Autoclicker stopped", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(0, dp(40), 1f))
        box.addView(controls, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        val scenarios = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scenarios.addView(button("SAVE SCENARIO", false) {
            val snapshot = JSONObject()
                .put("interval", interval.text.toString()).put("direction", direction.selectedItemPosition)
                .put("amount", amount.text.toString()).put("texts", textTargets.text.toString())
                .put("images", imageTargets.text.toString()).put("logic", conditionLogic.selectedItemPosition)
                .put("mode", textMode.selectedItemPosition).put("detect", detectInterval.text.toString())
                .put("delay", actionDelay.text.toString())
            prefs.edit().putString("auto_scenario_" + tabId, snapshot.toString()).apply()
            Toast.makeText(this, "Scenario saved for this tab", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        scenarios.addView(button("LOAD SCENARIO", false) {
            try {
                val snap = JSONObject(prefs.getString("auto_scenario_" + tabId, "{}") ?: "{}")
                interval.setText(snap.optString("interval", "1000"))
                direction.setSelection(snap.optInt("direction", 0).coerceIn(0, 4))
                amount.setText(snap.optString("amount", "30"))
                textTargets.setText(snap.optString("texts", ""))
                imageTargets.setText(snap.optString("images", ""))
                conditionLogic.setSelection(snap.optInt("logic", 0).coerceIn(0, 1))
                textMode.setSelection(snap.optInt("mode", 2).coerceIn(0, 2))
                detectInterval.setText(snap.optString("detect", "1000"))
                actionDelay.setText(snap.optString("delay", "0"))
                Toast.makeText(this, "Scenario loaded", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) { Toast.makeText(this, "No saved scenario found", Toast.LENGTH_SHORT).show() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        box.addView(scenarios, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) })
        val dialog = AlertDialog.Builder(this).setTitle("TAB " + (tabs.indexOf(tab) + 1) + " • Automation")
            .setView(box).setNegativeButton("CLOSE", null).setNeutralButton("PICK POINTS", null)
            .setPositiveButton("SAVE & START", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val web = tab.web ?: return@setOnClickListener
                web.evaluateJavascript("""(function(){
                    window.__goruPickPoints=[];
                    if(window.__goruPickHandler)document.removeEventListener('click',window.__goruPickHandler,true);
                    var b=document.getElementById('__goru_pick_badge');
                    if(!b){b=document.createElement('div');b.id='__goru_pick_badge';b.style='position:fixed;z-index:2147483647;top:8px;left:8px;background:#168f70;color:white;padding:10px;border-radius:9px;font: bold 14px sans-serif;box-shadow:0 2px 8px #000';document.documentElement.appendChild(b);}
                    b.innerHTML='Tap webpage to add points: 0<br><button id="__goru_finish_pick" style="margin-top:8px;padding:8px">STOP PICKING</button>';
                    window.__goruPickHandler=function(e){if(e.target&&e.target.closest&&e.target.closest('#__goru_pick_badge'))return;e.preventDefault();e.stopImmediatePropagation();window.__goruPickPoints.push([e.clientX/Math.max(1,innerWidth),e.clientY/Math.max(1,innerHeight)]);b.firstChild.textContent='Tap webpage to add points: '+window.__goruPickPoints.length;};
                    document.addEventListener('click',window.__goruPickHandler,true);
                    document.getElementById('__goru_finish_pick').onclick=function(){
                      document.removeEventListener('click',window.__goruPickHandler,true);
                      localStorage.setItem('__goru_auto_points_tab_${tabId}',JSON.stringify(window.__goruPickPoints||[]));
                      b.textContent='Picking stopped • '+(window.__goruPickPoints||[]).length+' points saved';
                      setTimeout(function(){if(b)b.remove();},2500);
                    };
                    return true;
                })();""".trimIndent(), null)
                dialog.dismiss()
                Toast.makeText(this, "Tap webpage positions. Use the green STOP PICKING button when finished.", Toast.LENGTH_LONG).show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ms = interval.text.toString().toLongOrNull()?.coerceIn(100L, 60000L) ?: 1000L
                val px = amount.text.toString().toIntOrNull()?.coerceIn(1, 2000) ?: 30
                val detectMs = detectInterval.text.toString().toLongOrNull()?.coerceIn(100L, 60000L) ?: 1000L
                val delayMs = actionDelay.text.toString().toLongOrNull()?.coerceIn(0L, 60000L) ?: 0L
                val savedTargets = textTargets.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")
                val savedImages = imageTargets.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")
                prefs.edit().putInt("auto_interval_" + tabId, ms.toInt())
                    .putInt("auto_direction_" + tabId, direction.selectedItemPosition)
                    .putInt("auto_scroll_amount_" + tabId, px)
                    .putString("auto_text_targets_" + tabId, savedTargets)
                    .putString("auto_image_targets_" + tabId, savedImages)
                    .putInt("auto_condition_logic_" + tabId, conditionLogic.selectedItemPosition)
                    .putInt("auto_action_delay_" + tabId, delayMs.toInt())
                    .putInt("auto_text_mode_" + tabId, textMode.selectedItemPosition)
                    .putInt("auto_text_detect_interval_" + tabId, detectMs.toInt())
                    .putBoolean("auto_enabled_" + tabId, true).putBoolean("auto_paused_" + tabId, false).apply()
                startTabAutoclicker(tabId)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun startTabAutoclicker(tabId: Int) {
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        val web = tab.web ?: return
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        prefs.edit().putBoolean("auto_enabled_" + tabId, true).putBoolean("auto_paused_" + tabId, false).apply()
        val points = prefs.getString("auto_points_" + tabId, "[]") ?: "[]"
        val interval = prefs.getInt("auto_interval_" + tabId, 1000).coerceIn(100, 60000)
        val detectInterval = prefs.getInt("auto_text_detect_interval_" + tabId, 1000).coerceIn(100, 60000)
        val direction = prefs.getInt("auto_direction_" + tabId, 0).coerceIn(0, 4)
        val amount = prefs.getInt("auto_scroll_amount_" + tabId, 30).coerceIn(1, 2000)
        val targets = (prefs.getString("auto_text_targets_" + tabId, "") ?: "")
            .lines().map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val mode = prefs.getInt("auto_text_mode_" + tabId, 2).coerceIn(0, 2)
        val imageTargets = (prefs.getString("auto_image_targets_" + tabId, "") ?: "").lines().map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val conditionLogic = prefs.getInt("auto_condition_logic_" + tabId, 0).coerceIn(0, 1)
        val actionDelay = prefs.getInt("auto_action_delay_" + tabId, 0).coerceIn(0, 60000)
        val jsImages = JSONArray(imageTargets).toString()
        val jsPoints = try { JSONArray(points).toString() } catch (_: Exception) { "[]" }
        val jsTargets = JSONArray().apply { targets.forEach { put(JSONObject().put("text", it).put("mode", mode)) } }.toString()
        val dx = if (direction == 3) -amount else if (direction == 4) amount else 0
        val dy = if (direction == 1) -amount else if (direction == 2) amount else 0
        val script = """
            (function(){
              if(window.__goruAutoTimer)clearInterval(window.__goruAutoTimer);
              if(window.__goruTextDetectTimer)clearInterval(window.__goruTextDetectTimer);
              try{window.__goruAutoPoints=JSON.parse(localStorage.getItem('__goru_auto_points_tab_${tabId}')||'null')||$jsPoints;}catch(e){window.__goruAutoPoints=$jsPoints;}window.__goruAutoIndex=0;
              window.__goruTextTargets=$jsTargets;window.__goruTextMatches=[];window.__goruTextIndex=0;
              window.__goruImageTargets=$jsImages;window.__goruImageMatches=[];window.__goruImageIndex=0;
              function detectText(){
                var targets=window.__goruTextTargets||[];
                var selectors='a,button,input[type=button],input[type=submit],input[type=reset],[role=button],[onclick],label,[tabindex]';
                var elements=Array.from(document.querySelectorAll(selectors));
                var matches=[];
                targets.forEach(function(t){
                  var wanted=String(t.text||'').trim().toLocaleLowerCase();
                  if(!wanted)return;
                  elements.forEach(function(el){
                    if(!el.isConnected)return;
                    var style=getComputedStyle(el), rect=el.getBoundingClientRect();
                    if(style.display==='none'||style.visibility==='hidden'||rect.width===0||rect.height===0)return;
                    var actual=String(el.innerText||el.value||el.getAttribute('aria-label')||el.title||'').trim().toLocaleLowerCase();
                    var ok=t.mode===0?actual===wanted:(t.mode===1?actual.indexOf(wanted)>=0:(actual===wanted||actual.indexOf(wanted)>=0));
                    if(ok&&matches.indexOf(el)<0)matches.push(el);
                  });
                });
                window.__goruTextMatches=matches;
              }
              function detectImages(){
                var wanted=window.__goruImageTargets||[], matches=[];
                Array.from(document.querySelectorAll('img')).forEach(function(img){
                  var r=img.getBoundingClientRect(), st=getComputedStyle(img);
                  if(!img.isConnected||r.width===0||r.height===0||st.display==='none'||st.visibility==='hidden')return;
                  var hay=[img.alt,img.title,img.currentSrc,img.src].join(' ').toLocaleLowerCase();
                  if(wanted.some(function(term){return hay.indexOf(String(term).toLocaleLowerCase())>=0;})){
                    var target=img.closest('a,button,[role=button],[onclick]')||img;
                    if(matches.indexOf(target)<0)matches.push(target);
                  }
                });
                window.__goruImageMatches=matches;
              }
              if((window.__goruTextTargets||[]).length || (window.__goruImageTargets||[]).length){
                detectText();detectImages();
                window.__goruTextDetectTimer=setInterval(function(){detectText();detectImages();},$detectInterval);
              }
              window.__goruAutoTimer=setInterval(function(){
                var p=window.__goruAutoPoints||[];
                if(p.length){
                  var q=p[window.__goruAutoIndex++%p.length];
                  var x=Math.max(0,Math.min(innerWidth-1,q[0]*innerWidth));
                  var y=Math.max(0,Math.min(innerHeight-1,q[1]*innerHeight));
                  var el=document.elementFromPoint(x,y);if(el)el.click();
                }
                var found=window.__goruTextMatches||[], images=window.__goruImageMatches||[];
                var hasText=(window.__goruTextTargets||[]).length>0, hasImage=(window.__goruImageTargets||[]).length>0;
                var conditionOk=$conditionLogic===0 ? (found.length>0||images.length>0) :
                  ((!hasText||found.length>0)&&(!hasImage||images.length>0)&&(hasText||hasImage));
                if(conditionOk){
                  if(found.length){var target=found[window.__goruTextIndex++%found.length];if(target&&target.isConnected)setTimeout(function(){if(target.isConnected)target.click();},$actionDelay);}
                  if(images.length){var image=images[window.__goruImageIndex++%images.length];if(image&&image.isConnected)setTimeout(function(){if(image.isConnected)image.click();},$actionDelay);}
                }
                if($dx!==0||$dy!==0)window.scrollBy($dx,$dy);
              },$interval);
              return true;
            })();
        """.trimIndent()
        web.evaluateJavascript(script, null)
    }

    private fun pauseTabAutoclicker(tabId: Int) {
        getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean("auto_paused_" + tabId, true).apply()
        tabs.firstOrNull { it.id == tabId }?.web?.evaluateJavascript(
            "if(window.__goruAutoTimer){clearInterval(window.__goruAutoTimer);window.__goruAutoTimer=null;}if(window.__goruTextDetectTimer){clearInterval(window.__goruTextDetectTimer);window.__goruTextDetectTimer=null;}true;", null)
    }

    private fun stopTabAutoclicker(tabId: Int) {
        getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean("auto_enabled_" + tabId, false).putBoolean("auto_paused_" + tabId, false).apply()
        tabs.firstOrNull { it.id == tabId }?.web?.evaluateJavascript(
            "if(window.__goruAutoTimer){clearInterval(window.__goruAutoTimer);window.__goruAutoTimer=null;}if(window.__goruTextDetectTimer){clearInterval(window.__goruTextDetectTimer);window.__goruTextDetectTimer=null;}true;", null)
    }

    private fun spreadsheetData(): JSONArray {
        val raw = getSharedPreferences("browser", MODE_PRIVATE).getString("floating_sheet_v1", null)
        return try { if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw) }
        catch (_: Exception) { JSONArray() }
    }

    private fun saveSpreadsheet(data: JSONArray) {
        getSharedPreferences("browser", MODE_PRIVATE).edit()
            .putString("floating_sheet_v1", data.toString()).apply()
    }

    private fun showSpreadsheet() {
        val data = spreadsheetData()
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        outer.addView(label("4 COLUMNS • Tap to copy • Long-press to edit", 11, muted, true),
            LinearLayout.LayoutParams(-1, dp(34)))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var scroll: ScrollView
        fun renderRows() {
            grid.removeAllViews()
            for (rowIndex in 0 until data.length()) {
                val rowData = data.optJSONArray(rowIndex) ?: JSONArray()
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (column in 0 until 4) {
                    val value = rowData.optString(column, "")
                    val cell = TextView(this).apply {
                        text = if (value.isBlank()) " " else value
                        textSize = 12f
                        setTextColor(ink)
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 3
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(6), dp(7), dp(6), dp(7))
                        background = GradientDrawable().apply {
                            setColor(if (rowIndex % 2 == 0) Color.WHITE else pale)
                            setStroke(dp(1), Color.rgb(218, 223, 235))
                        }
                        setOnClickListener {
                            if (value.isBlank()) Toast.makeText(this@MainActivity, "Empty cell", Toast.LENGTH_SHORT).show()
                            else {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Spreadsheet cell", value))
                                Toast.makeText(this@MainActivity, "Cell copied", Toast.LENGTH_SHORT).show()
                            }
                        }
                        setOnLongClickListener {
                            val editor = EditText(this@MainActivity).apply {
                                setText(value)
                                setSelection(text.length)
                                hint = "Enter cell value"
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Row " + (rowIndex + 1) + " • Column " + "ABCD"[column])
                                .setView(editor)
                                .setNegativeButton("CANCEL", null)
                                .setPositiveButton("SAVE") { _, _ ->
                                    while (rowData.length() <= column) rowData.put("")
                                    rowData.put(column, editor.text.toString())
                                    data.put(rowIndex, rowData)
                                    saveSpreadsheet(data)
                                    renderRows()
                                }.show()
                            true
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(52), 1f))
                }
                grid.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        renderRows()
        scroll = ScrollView(this).apply { addView(grid) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, dp(360)).apply { topMargin = dp(4) })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("+ ADD ROW", true) {
            data.put(JSONArray().put("").put("").put("").put(""))
            saveSpreadsheet(data)
            renderRows()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        outer.addView(actions, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
        AlertDialog.Builder(this).setTitle("Goru Spreadsheet").setView(outer)
            .setNegativeButton("DONE", null).show()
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