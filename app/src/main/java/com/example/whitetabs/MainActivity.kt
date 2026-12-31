package com.example.whitetabs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Parcel
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.JavascriptInterface
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.provider.Settings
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
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener

private const val REQUEST_EXPORT_AUTOCLICK = 7301
private const val REQUEST_IMPORT_AUTOCLICK = 7302

class MainActivity : Activity() {
    private data class TaskAction(val kind: String, val selector: String, val value: String = "", var delayMs: Long = 1000L)
    private data class SavedTask(val id: Long, val name: String, val actions: List<TaskAction>, val intervalMs: Long = 1000L, val textCondition: String = "", val imageCondition: String = "", val logic: String = "AND")
    private val taskHandler = Handler(Looper.getMainLooper())
    private val cloudBackupHandler = Handler(Looper.getMainLooper())
    private val cloudBackupExecutor = Executors.newSingleThreadExecutor()
    private var restoringCloudBackup = false
    private val cloudBackupListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != CLOUD_BACKUP_URI_KEY && !restoringCloudBackup) scheduleCloudBackup()
    }
    private val cloudBackupRunnable = Runnable { scheduleCloudBackupWrite() }
    private val runningTasks = mutableMapOf<Int, SavedTask>()
    private val runningIndexes = mutableMapOf<Int, Int>()
    private val taskCallbacks = mutableMapOf<Int, Runnable>()
    private val taskRetries = mutableMapOf<Int, Int>()
    private data class JsScript(val name: String, val code: String, val enabled: Boolean = true, val syncWord: String = "", val syncBaseCode: String = "")

    private data class BrowserTab(
        val id: Int,
        val profile: String,
        var title: String = "New tab",
        var url: String = "https://www.instagram.com/accounts/login/?mtn",
        var web: WebView? = null,
        var jsEnabled: Boolean = true,
        var jsAutoRun: Boolean = true
    )

    private val tabs = mutableListOf<BrowserTab>()
    private var activeId = -1
    private var clearingAll = false
    private var floatingAutoClickerOpen = false
    private var pendingAutoClickExport: (() -> String)? = null
    private var pendingAutoClickImport: ((List<TaskAction>) -> Unit)? = null
    private var nextId = 11
    private val defaultTabs = 10
    private val maxTabs = 60
    private var userTabLimit = 60
    private val tabLoadQueue = java.util.ArrayDeque<Int>()
    private var tabLoadInProgress = false
    private var hasResumedOnce = false
    private var currentQueuedTabId = -1
    private var sequenceAllTabsEnabled = false
    private lateinit var tabStrip: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var tabNameLabel: TextView
    private lateinit var webHost: FrameLayout
    private lateinit var address: EditText
    private lateinit var countLabel: TextView
    private lateinit var loadingButton: TextView
    private val loadedTabIds = mutableSetOf<Int>()
    private val restoredTabIds = mutableSetOf<Int>()
    private lateinit var progress: ProgressBar
    private val navy = Color.rgb(246, 247, 255)
    private val navy2 = Color.rgb(231, 235, 255)
    private val accent = Color.rgb(116, 76, 238)
    private val ink = Color.rgb(35, 39, 68)
    private val muted = Color.rgb(91, 99, 130)
    private val pale = Color.rgb(241, 243, 255)
    private val dp: Float get() = resources.displayMetrics.density

    private val presenceHandler = Handler(Looper.getMainLooper())
    private val firebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val liveDatabase by lazy { FirebaseDatabase.getInstance("https://goru-web-default-rtdb.firebaseio.com/") }
    private var liveUid: String? = null
    private var deviceId: String = ""
    private var accessBlockedDialogShown = false
    private var deviceAccessListener: ValueEventListener? = null
    private var deviceRegistryListener: ValueEventListener? = null
    private var liveName: String = ""
    private var liveUsersListener: ValueEventListener? = null
    private var liveChatListener: ChildEventListener? = null
    private var liveChatQuery: Query? = null
    private var liveChatDialog: AlertDialog? = null
    private var liveChatMessages: LinearLayout? = null
    private var liveChatScroll: ScrollView? = null
    private var liveChatOpen = false
    private var chatPopupStack: LinearLayout? = null
    private var notificationChatListener: ChildEventListener? = null
    private var notificationInitialized = false
    private var connectedListener: ValueEventListener? = null
    private var announcementListener: ValueEventListener? = null
    private var clientPopupListener: ValueEventListener? = null
    private var clientPopupDialog: AlertDialog? = null
    private var clientPopupLocked = false
    private var clientPopupUpdatedAt = 0L
    private var announcementDialogShownThisLaunch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.statusBarColor = Color.rgb(247, 248, 255)
        window.navigationBarColor = Color.rgb(255, 255, 255)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            showUnsupported()
            return
        }
        buildUi()
        val p = getSharedPreferences("browser", MODE_PRIVATE)
        // Restore every saved tab (including tabs added by the user) after app restart.
        // Only create the original ten starter tabs on a first launch with no saved session.
        val savedCount = p.getInt("count", 0)
        if (savedCount > 0) {
            for (index in 0 until savedCount.coerceAtMost(maxTabs)) {
                val id = p.getInt("id_" + index, index + 1)
                val profile = p.getString("profile_" + index, "whitetabs_profile_" + id)
                    ?: "whitetabs_profile_" + id
                val url = p.getString("url_" + index, "https://www.instagram.com/accounts/login/?mtn")
                    ?: "https://www.instagram.com/accounts/login/?mtn"
                val tab = BrowserTab(
                    id, profile, url = url,
                    jsEnabled = p.getBoolean("js_" + id, true),
                    jsAutoRun = p.getBoolean("js_auto_" + id, true)
                )
                tabs.add(tab)
                createWeb(tab)
                restoreWebState(tab, savedInstanceState)
            }
        } else {
            // On a first launch, seed the starter tabs from the persisted default address.
            val firstLaunchAddress = getDefaultAddress()?.takeIf { it.isNotBlank() }
                ?: "https://www.instagram.com/accounts/login/?mtn"
            for (id in 1..defaultTabs) {
                val tab = BrowserTab(
                    id, "whitetabs_profile_" + id,
                    url = firstLaunchAddress,
                    jsEnabled = p.getBoolean("js_" + id, true),
                    jsAutoRun = p.getBoolean("js_auto_" + id, true)
                )
                tabs.add(tab)
                createWeb(tab)
                restoreWebState(tab, savedInstanceState)
            }
        }
        // One-time migration: enable custom JavaScript and autorun by default.
        // Users can still turn either setting OFF independently in the JavaScript panel.
        if (!p.getBoolean("js_defaults_on_v2", false)) {
            tabs.forEach { tab -> tab.jsEnabled = true; tab.jsAutoRun = true }
            val migration = p.edit()
            tabs.forEach { tab ->
                migration.putBoolean("js_" + tab.id, true)
                migration.putBoolean("js_auto_" + tab.id, true)
            }
            migration.putBoolean("js_defaults_on_v2", true).apply()
        }
        nextId = (tabs.maxOfOrNull { it.id } ?: 0) + 1
        val savedActive = p.getInt("active", tabs.firstOrNull()?.id ?: 1)
        activeId = if (tabs.any { it.id == savedActive }) savedActive else tabs.first().id
        showActive()
        renderTabs()
        saveTabs()
        // Only load tabs whose WebView state could not be restored. Restored tabs
        // keep their page, scroll position and back/forward history without a forced reload.
        tabs.filter { !restoredTabIds.contains(it.id) }.forEach { tab -> tab.web?.loadUrl(tab.url) }
        getSharedPreferences("browser", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(cloudBackupListener)
        initializeLiveCommunity()
    }


    private fun showUnsupported() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 28, 28, 28)
            setBackgroundColor(navy)
        }
        root.addView(label("Separate cookie profiles are not supported by this device's Android System WebView. Update Android System WebView or Chrome and reopen GORU WEB.", 17, ink))
        setContentView(root)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient(intArrayOf(Color.rgb(220, 228, 255), Color.rgb(233, 215, 255), Color.rgb(255, 218, 232)), 0)
        }

        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
            background = gradient(intArrayOf(Color.WHITE, Color.rgb(239, 243, 255), Color.rgb(250, 239, 255)), 18)
        }
        address = EditText(this).apply {
            textSize = 14f
            isSingleLine = true
            hint = "Search or enter website"
            setTextColor(ink)
            setHintTextColor(Color.rgb(83, 93, 123))
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(13).toInt(), 0, dp(10).toInt(), 0)
            background = gradient(intArrayOf(Color.rgb(247, 246, 255), Color.rgb(231, 235, 255)), 16)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { navigate(); true } else false
            }
        }
        // Compact navigation toolbar shares this row with a short address field.
        // The address field occupies approximately one quarter of the screen width.
        addressRow.addView(address, LinearLayout.LayoutParams(
            (resources.displayMetrics.widthPixels / 5 - dp(8)).coerceAtLeast(dp(58)),
            dp(42).toInt()
        ))
        val goButton = button("GO", true) { navigate() }.apply {
            contentDescription = "Go to entered website. Long press for address options."
            setOnLongClickListener {
                showGoAddressOptions()
                true
            }
        }
        addressRow.addView(goButton,
            LinearLayout.LayoutParams(dp(34).toInt(), dp(40).toInt()).apply { leftMargin = dp(3).toInt() })
        addressRow.addView(button("COOKIE", false) { showPageCookies() }.apply {
            textSize = 9f
            contentDescription = "View and copy cookies for the current webpage"
        }, LinearLayout.LayoutParams(dp(46).toInt(), dp(40).toInt()).apply {
            leftMargin = dp(3).toInt()
        })

        fun tool(text: String, width: Int, primary: Boolean = false, action: () -> Unit) {
            val b = button(text, primary, action).apply {
                textSize = if (text.length > 3) 10f else 12f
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
        tool("‹", 24) { currentWeb()?.let { if (it.canGoBack()) it.goBack() } }
        tool("›", 24) { currentWeb()?.let { if (it.canGoForward()) it.goForward() } }
        tool("↻", 24) { currentWeb()?.reload() }
        tool("R ALL", 38, true) { refreshTabsSequentially() }
        tool("AUTO+", 34, true) { showFloatingAutoClicker() }
        tool("CLR", 30) { clearTab(activeId) }
        tool("ALL", 34, true) { confirmClearAll() }
        // Right-edge switch: run the selected script sequence across every tab.
        val sequenceToggle = TextView(this).apply {
            text = if (getSharedPreferences("browser", MODE_PRIVATE).getBoolean("js_sequence_all_tabs", false)) "SEQ ON" else "SEQ OFF"
            textSize = 10f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(if (getSharedPreferences("browser", MODE_PRIVATE).getBoolean("js_sequence_all_tabs", false)) Color.WHITE else ink); setPadding(dp(8), dp(5), dp(8), dp(5))
            background = rounded(if (getSharedPreferences("browser", MODE_PRIVATE).getBoolean("js_sequence_all_tabs", false)) Color.rgb(0, 155, 105) else Color.rgb(221, 228, 255), 18)
            elevation = dp(10).toFloat()
            contentDescription = "Toggle running the selected script sequence in every tab"
            setOnClickListener {
                sequenceAllTabsEnabled = !getSharedPreferences("browser", MODE_PRIVATE).getBoolean("js_sequence_all_tabs", false)
                getSharedPreferences("browser", MODE_PRIVATE).edit().putBoolean("js_sequence_all_tabs", sequenceAllTabsEnabled).apply()
                text = if (sequenceAllTabsEnabled) "SEQ ON" else "SEQ OFF"
                setTextColor(if (sequenceAllTabsEnabled) Color.WHITE else ink)
                background = rounded(if (sequenceAllTabsEnabled) Color.rgb(0, 155, 105) else Color.rgb(221, 228, 255), 18)
                Toast.makeText(this@MainActivity, if (sequenceAllTabsEnabled) "Sequence mode ON: same script number runs in every tab" else "Sequence mode OFF: current tab only", Toast.LENGTH_SHORT).show()
            }
        }
        addressRow.addView(sequenceToggle, LinearLayout.LayoutParams(dp(58).toInt(), dp(40).toInt()).apply {
            leftMargin = dp(3).toInt()
        })
        // Keep the complete browser option strip on one row and let users swipe horizontally.
        val addressScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setFadingEdgeLength(dp(18))
            isHorizontalFadingEdgeEnabled = true
        }
        addressScroller.addView(addressRow, ViewGroup.LayoutParams(-2, -2))
        root.addView(addressScroller, LinearLayout.LayoutParams(-1, dp(60)))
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
        tabNameLabel = label("✦  New tab", 12, ink, true)
        tabHeading.addView(tabNameLabel, LinearLayout.LayoutParams(0, -2, 1f))
        tabHeading.addView(button("‹ PREV", false) { moveTab(-1) }.apply {
            textSize = 10f
            contentDescription = "Go to previous tab"
        }, LinearLayout.LayoutParams(dp(57).toInt(), dp(34).toInt()).apply { rightMargin = dp(4) })
        tabHeading.addView(button("NEXT ›", true) { moveTab(1) }.apply {
            textSize = 10f
            contentDescription = "Go to next tab"
        }, LinearLayout.LayoutParams(dp(57).toInt(), dp(34).toInt()).apply { rightMargin = dp(6) })
        countLabel = label("10 / 60 TABS", 10, ink, true)
        tabHeading.addView(countLabel, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(5) })
        loadingButton = label("0/0 LOADED", 8, ink, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Loaded tabs progress"
        }
        tabHeading.addView(loadingButton, LinearLayout.LayoutParams(dp(78), dp(30)).apply { rightMargin = dp(5) })
        tabHeading.addView(button("LIVE", true) { showLiveUsers() }.apply {
            textSize = 10f
            contentDescription = "Live users and public chat"
        }, LinearLayout.LayoutParams(dp(48).toInt(), dp(34).toInt()).apply { rightMargin = dp(4) })
        tabHeading.addView(button("ADMIN", false) { showAdminPasswordPrompt() }.apply {
            textSize = 9f
            contentDescription = "Open password-protected Admin Panel"
        }, LinearLayout.LayoutParams(dp(48).toInt(), dp(34).toInt()).apply { rightMargin = dp(4) })
        tabHeading.addView(button("☁", false) { showCloudBackupOptions() }.apply {
            textSize = 18f
            contentDescription = "Google Drive backup and restore"
        }, LinearLayout.LayoutParams(dp(34).toInt(), dp(34).toInt()).apply { rightMargin = dp(4) })
        tabHeading.addView(button("+", true) { addTab("https://www.instagram.com/accounts/login/?mtn") }.apply {
            textSize = 19f
            contentDescription = "Add new tab"
        }, LinearLayout.LayoutParams(dp(34).toInt(), dp(34).toInt()))
        // The upper action/options line also scrolls instead of clipping controls on narrow phones.
        val headingScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setFadingEdgeLength(dp(18))
            isHorizontalFadingEdgeEnabled = true
        }
        headingScroller.addView(tabHeading, ViewGroup.LayoutParams(-2, -2))
        root.addView(headingScroller, LinearLayout.LayoutParams(-1, dp(44)))
        tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
        }
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12).toInt(), dp(7).toInt(), dp(12).toInt(), dp(10).toInt())
            clipChildren = false
            clipToPadding = false
        }
        tabScroll.addView(tabStrip, ViewGroup.LayoutParams(-2, -2))
        root.addView(tabScroll, LinearLayout.LayoutParams(-1, dp(108).toInt()))

        // Keep browser pages and the floating dock in separate sibling layers.
        // WebView surfaces can draw above overlays hosted inside their own FrameLayout.
        val browserLayer = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        webHost = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(250, 250, 255))
            clipChildren = false
            clipToPadding = false
        }
        browserLayer.addView(webHost, FrameLayout.LayoutParams(-1, -1))
        root.addView(browserLayer, LinearLayout.LayoutParams(-1, 0, 1f))
        // Colourful, high-contrast floating shortcut dock.
        val dock = LinearLayout(this).apply {
            contentDescription = "GORU_FLOATING_DOCK"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // Transparent container: only the individual circular shortcut buttons are visible.
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Color.TRANSPARENT)
            elevation = 0f
            clipChildren = false
            clipToPadding = false
        }
        val dockActions = mutableListOf<TextView>()
        var dockExpanded = true

        fun addDockAction(text: String, description: String, colors: IntArray, textSize: Float = 10f, action: () -> Unit) {
            val item = TextView(this).apply {
                this.text = text
                this.textSize = textSize
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
                setPadding(dp(3).toInt(), dp(2).toInt(), dp(3).toInt(), dp(2).toInt())
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), 0xFFFFE2A3.toInt())
                }
                elevation = dp(5).toFloat()
                contentDescription = description
                visibility = View.VISIBLE
                isAllCaps = true
                setOnClickListener { action() }
            }
            dockActions.add(item)
            dock.addView(item, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                bottomMargin = dp(5)
            })
        }

        addDockAction("NEXT", "Switch to next browser tab", intArrayOf(0xFF00B4D8.toInt(), 0xFF0077B6.toInt()), 8.5f) { moveTab(1) }
        addDockAction("JS", "Open JavaScript editor", intArrayOf(0xFF8B5CF6.toInt(), 0xFF5B21B6.toInt()), 10f) { showJavaScriptEditor() }
        addDockAction("CONTACT", "Open contact and social profile links", intArrayOf(0xFFFF5C8A.toInt(), 0xFFCF2778.toInt()), 7f) { showContactLinks() }
        addDockAction("VPN", "Open NordVPN", intArrayOf(0xFFFF9F1C.toInt(), 0xFFE85D04.toInt()), 9f) { openVpnProvider("com.nordvpn.android", "NordVPN") }
        addDockAction("SHEET", "Open floating spreadsheet", intArrayOf(0xFF20C997.toInt(), 0xFF087F5B.toInt()), 8f) { showSpreadsheet() }

        val dockToggle = TextView(this).apply {
            text = "✦"
            textSize = 26f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFFF4D9D.toInt(), 0xFF7B2FF7.toInt(), 0xFF246BFD.toInt())).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), 0xFFFFE2A3.toInt())
            }
            elevation = dp(10).toFloat()
            contentDescription = "Expand floating shortcuts dock"
            setOnClickListener {
                dockExpanded = !dockExpanded
                dockActions.forEach { it.visibility = if (dockExpanded) View.VISIBLE else View.GONE }
                text = if (dockExpanded) "×" else "✦"
                contentDescription = if (dockExpanded) "Collapse floating shortcuts dock" else "Expand floating shortcuts dock"
            }
        }
        dock.addView(dockToggle, LinearLayout.LayoutParams(dp(54), dp(54)))
        // Dock is a sibling above the WebView host, so switching pages cannot cover it.
        browserLayer.addView(dock, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(14)
            bottomMargin = dp(16)
        })
        setContentView(root)
    }

    private fun showPageCookies() {
        val web = currentWeb()
        val pageUrl = web?.url
        if (web == null || pageUrl.isNullOrBlank()) {
            Toast.makeText(this, "No webpage is currently open.", Toast.LENGTH_SHORT).show()
            return
        }
        val cookieText = try {
            WebViewCompat.getProfile(web).cookieManager.getCookie(pageUrl).orEmpty()
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to read cookies for this tab.", Toast.LENGTH_LONG).show()
            return
        }
        val displayText = if (cookieText.isBlank()) "No cookies are available for this webpage." else cookieText
        val cookieView = TextView(this).apply {
            text = displayText
            textSize = 13f
            setTextColor(ink)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setTextIsSelectable(true)
            background = gradient(intArrayOf(Color.rgb(247, 246, 255), Color.rgb(231, 235, 255)), 16)
        }
        val scroll = ScrollView(this).apply {
            addView(cookieView)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Webpage Cookies")
            .setMessage(hostName(pageUrl) + "\nCookies may contain login/session tokens. Keep them private.")
            .setView(scroll)
            .setNegativeButton("CLOSE", null)
            .setPositiveButton("COPY", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (cookieText.isBlank()) {
                    Toast.makeText(this, "There are no cookies to copy.", Toast.LENGTH_SHORT).show()
                } else {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Webpage cookies", cookieText))
                    Toast.makeText(this, "Cookies copied. Keep them private.", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun showContactLinks() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
        }
        val instagramRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = gradient(intArrayOf(Color.rgb(247, 246, 255), Color.rgb(231, 235, 255)), 16)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val instagramUrl = "https://www.instagram.com/accounts/login/?mtnch.gaurav.panwar?knvt=aWNmYThhdDhxOGx4"
                try {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(instagramUrl)))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Unable to open Instagram", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val instagramIcon = TextView(this).apply {
            text = "◎"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(131, 58, 180), Color.rgb(225, 48, 108), Color.rgb(245, 133, 41))
            ).apply { cornerRadius = dp(12).toFloat().toFloat() }
        }
        instagramRow.addView(instagramIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        val instagramLabel = TextView(this).apply {
            text = "Follow on Instagram"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        instagramRow.addView(instagramLabel, LinearLayout.LayoutParams(0, dp(48), 1f))
        instagramRow.addView(TextView(this).apply {
            text = "›"
            textSize = 28f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(24), dp(48)))
        content.addView(instagramRow, LinearLayout.LayoutParams(-1, -2))

        val telegramRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = gradient(intArrayOf(Color.rgb(247, 246, 255), Color.rgb(231, 235, 255)), 16)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val telegramUrl = "https://t.me/mrfail_goru"
                try {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(telegramUrl)))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Unable to open Telegram", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val telegramIcon = TextView(this).apply {
            text = "➤"
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(36, 161, 222))
                cornerRadius = dp(12).toFloat().toFloat()
            }
        }
        telegramRow.addView(telegramIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        val telegramLabel = TextView(this).apply {
            text = "Message on Telegram"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        telegramRow.addView(telegramLabel, LinearLayout.LayoutParams(0, dp(48), 1f))
        telegramRow.addView(TextView(this).apply {
            text = "›"
            textSize = 28f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(24), dp(48)))
        val telegramParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        content.addView(telegramRow, telegramParams)
        AlertDialog.Builder(this)
            .setTitle("Contact & Social Profiles")
            .setView(content)
            .setPositiveButton("CLOSE", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * dp).toInt()
    private fun weight() = LinearLayout.LayoutParams(0, dp(44), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        // Use a stronger neutral for secondary copy; never render low-contrast grey on light cards.
        setTextColor(if (color == muted) Color.rgb(72, 82, 112) else color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.012f
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = true
    }

    private fun button(text: String, primary: Boolean, action: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = if (text.length > 5) 10.5f else if (text.length > 3) 12f else 19f
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = 0.025f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.WHITE else Color.rgb(43, 43, 82))
        background = if (primary) gradient(intArrayOf(Color.rgb(126, 72, 235), Color.rgb(54, 121, 242), Color.rgb(0, 174, 190)), 17) else gradient(intArrayOf(Color.rgb(213, 226, 255), Color.rgb(239, 211, 255), Color.rgb(255, 218, 232)), 17)
        elevation = dp(7).toFloat()
        setPadding(dp(8), dp(5), dp(8), dp(5))
        minHeight = dp(36).toInt()
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun gradient(colors: IntArray, radius: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0x557A8DCA)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0x263D4D83)
    }

    private fun addTab(url: String) {
        if (tabs.size >= userTabLimit) {
            Toast.makeText(this, "Your administrator set your tab limit to " + userTabLimit, Toast.LENGTH_LONG).show()
            return
        }
        val id = nextId++
        val previousTab = tabs.firstOrNull { it.id == activeId }
        val defaultUrl = getDefaultAddress()?.takeIf { it.isNotBlank() } ?: url
        val tab = BrowserTab(
            id,
            "whitetabs_profile_" + id,
            url = defaultUrl,
            jsEnabled = previousTab?.jsEnabled ?: true,
            jsAutoRun = previousTab?.jsAutoRun ?: true
        )
        // Clone the complete JavaScript manager configuration from the tab being copied.
        // Each new tab receives its own independent script list, so later edits do not
        // change the source tab or any other tab.
        val inheritedScripts = previousTab?.let { loadScripts(it.id).map { script -> script.copy() } }
            ?: emptyList()
        saveScripts(id, inheritedScripts)
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        if (previousTab != null) {
            prefs.edit()
                .putBoolean("js_" + id, previousTab.jsEnabled)
                .putBoolean("js_auto_" + id, previousTab.jsAutoRun)
                .putBoolean("js_click_run_" + id, prefs.getBoolean("js_click_run_" + previousTab.id, true))
                .apply()
        }
        tabs.add(tab)
        createWeb(tab)
        activate(id)
        tab.web?.loadUrl(tab.url)
        saveTabs()
    }

    private fun restoreWebState(tab: BrowserTab, savedInstanceState: Bundle?) {
        // Prefer Android's Activity snapshot, then fall back to a durable per-tab
        // snapshot written before the app entered the background.
        val state = savedInstanceState?.getBundle("goru_web_state_" + tab.id)
            ?: readPersistedWebState(tab.id)
            ?: return
        val restored = try {
            tab.web?.restoreState(state) != null
        } catch (_: Exception) {
            false
        }
        if (restored) {
            restoredTabIds.add(tab.id)
            tab.url = tab.web?.url ?: tab.url
            loadedTabIds.add(tab.id)
        }
    }

    private fun readPersistedWebState(tabId: Int): Bundle? {
        val file = "goru_web_tab_state_" + tabId + ".bin"
        return try {
            if (!getFileStreamPath(file).exists()) return null
            val bytes = openFileInput(file).use { it.readBytes() }
            val parcel = Parcel.obtain()
            try {
                parcel.unmarshall(bytes, 0, bytes.size)
                parcel.setDataPosition(0)
                parcel.readBundle(javaClass.classLoader)
            } finally {
                parcel.recycle()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun persistWebStates() {
        // Save each tab independently. This survives Android reclaiming the app process
        // while it is backgrounded, preserving page history and scroll position.
        tabs.forEach { tab ->
            val web = tab.web ?: return@forEach
            val state = Bundle()
            try {
                if (web.saveState(state) != null) {
                    val parcel = Parcel.obtain()
                    try {
                        parcel.writeBundle(state)
                        val bytes = parcel.marshall()
                        openFileOutput("goru_web_tab_state_" + tab.id + ".bin", MODE_PRIVATE).use {
                            it.write(bytes)
                        }
                    } finally {
                        parcel.recycle()
                    }
                }
                tab.url = web.url ?: tab.url
            } catch (_: Exception) {
                // The URL remains saved by saveTabs() as a safe fallback.
            }
        }
    }

    private fun createWeb(tab: BrowserTab) {
        val w = WebView(this)
        // Assign profile before touching WebView settings: this isolates cookies and origin storage.
        WebViewCompat.setProfile(w, tab.profile)
        w.settings.javaScriptEnabled = true
        // Keep hidden-tab renderers at their requested priority. Waiving priority while
        // invisible can let Android freeze/reclaim a page that is still expected to run.
        // Android may still reclaim renderers under severe memory pressure.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        w.settings.domStorageEnabled = true
        w.settings.databaseEnabled = true
        w.settings.loadsImagesAutomatically = true
        w.settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.settings.javaScriptCanOpenWindowsAutomatically = false
        w.settings.setSupportMultipleWindows(false)
        w.setBackgroundColor(Color.rgb(250, 250, 255))
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                loadedTabIds.remove(tab.id)
                updateLoadingButton()
                if (tab.id == activeId) {
                    progress.visibility = View.VISIBLE
                    if (url != null) address.setText(url)
                }
            }
            override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    if (tab.id == activeId) {
                        progress.visibility = View.GONE
                        Toast.makeText(this@MainActivity, "Page load failed: " + (error?.description?.toString() ?: "network error"), Toast.LENGTH_LONG).show()
                    }
                    finishQueuedTabLoad(tab.id)
                }
            }
            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                // A renderer can be reclaimed by Android under memory pressure, especially
                // when many independent tabs are open. Consume the callback and rebuild only
                // the affected tab instead of allowing the whole app process to exit.
                val crashedView = view ?: return true
                // A renderer crash affects background tabs too. Preserve the last known
                // URL and rebuild that tab immediately so it is usable when selected again.
                val recoveredUrl = crashedView.url?.takeIf { it.isNotBlank() } ?: tab.url
                tab.url = recoveredUrl
                (crashedView.parent as? ViewGroup)?.removeView(crashedView)
                crashedView.destroy()
                if (tab.web === crashedView) tab.web = null
                loadedTabIds.remove(tab.id)
                updateLoadingButton()
                if (!isFinishing && tabs.any { it.id == tab.id }) {
                    createWeb(tab)
                    tab.web?.post { tab.web?.loadUrl(recoveredUrl) }
                }
                if (tab.id == activeId) {
                    progress.visibility = View.VISIBLE
                    Toast.makeText(this@MainActivity, "A tab renderer restarted. Restoring this tab.", Toast.LENGTH_LONG).show()
                }
                return true
            }
            override fun onReceivedHttpError(view: WebView?, request: android.webkit.WebResourceRequest?, response: android.webkit.WebResourceResponse?) {
                if (request?.isForMainFrame == true && tab.id == activeId && (response?.statusCode ?: 200) >= 400) {
                    Toast.makeText(this@MainActivity, "Website returned HTTP " + response?.statusCode, Toast.LENGTH_LONG).show()
                }
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                if (runningTasks.containsKey(tab.id)) scheduleTaskStep(tab.id, 900)
                if (url != null) tab.url = url
                loadedTabIds.add(tab.id)
                updateLoadingButton()
                tab.title = view?.title?.takeIf { it.isNotBlank() } ?: hostName(url)
                if (tab.id == activeId) {
                    progress.visibility = View.GONE
                    address.setText(tab.url)
                }
                // Run each enabled saved script independently after page load.
                if (tab.jsEnabled && tab.jsAutoRun) {
                    loadScripts(tab.id).filter { it.enabled && it.code.isNotBlank() }
                        .forEach { view?.evaluateJavascript(it.code, null) }
                }
                renderTabs()
                saveTabs()
                finishQueuedTabLoad(tab.id)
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
        // WebViews are added after the dock during startup and tab creation. Keep the dock
        // above every page so webpage content can never cover its floating controls.
        webHost.getChildAt(webHost.childCount - 1)?.let { added ->
            if (added === w) {
                val dockView = webHost.getChildAt(0)
                // The dock is the first overlay child created by buildUi; re-add it last.
                if (dockView !== w && dockView is LinearLayout && dockView.contentDescription == "GORU_FLOATING_DOCK") {
                    webHost.removeView(dockView)
                    webHost.addView(dockView)
                }
            }
        }
    }

    private fun updateLoadingButton() {
        if (!::loadingButton.isInitialized) return
        val loaded = loadedTabIds.count { id -> tabs.any { it.id == id } }
        val total = tabs.size
        val loading = loaded < total
        loadingButton.text = if (loading) "LOADING $loaded/$total" else "$loaded/$total LOADED"
        loadingButton.contentDescription = "$loaded of $total tabs loaded" +
            if (loading) ". Tabs are loading. Tap to refresh all tabs." else ". Tap to refresh all tabs."
    }

    private fun startNextTabLoad() {
        if (tabLoadInProgress) return
        while (tabLoadQueue.isNotEmpty()) {
            val id = tabLoadQueue.removeFirst()
            val tab = tabs.firstOrNull { it.id == id } ?: continue
            val web = tab.web ?: continue
            tabLoadInProgress = true
            currentQueuedTabId = id
            updateLoadingButton()
            web.loadUrl(tab.url)
            if (id == activeId) progress.visibility = View.VISIBLE
            return
        }
    }

    private fun finishQueuedTabLoad(id: Int) {
        if (!tabLoadInProgress || currentQueuedTabId != id) return
        tabLoadInProgress = false
        currentQueuedTabId = -1
        updateLoadingButton()
        startNextTabLoad()
    }

    private fun refreshTabsSequentially() {
        loadedTabIds.clear()
        tabs.forEach { tab -> tab.web?.reload() }
        updateLoadingButton()
        Toast.makeText(this, "Refreshing all tabs", Toast.LENGTH_SHORT).show()
    }

    private fun activate(id: Int) {
        if (tabs.none { it.id == id }) return
        activeId = id
        tabs.forEach { it.web?.visibility = if (it.id == id) View.VISIBLE else View.INVISIBLE }
        address.setText(tabs.first { it.id == id }.web?.url ?: tabs.first { it.id == id }.url)
        // Reassert the floating dock's overlay order after changing the visible WebView.
        // WebView surfaces can otherwise cover the dock after switching tabs.
        if (::webHost.isInitialized) {
            for (index in 0 until webHost.childCount) {
                val child = webHost.getChildAt(index)
                if (child is LinearLayout && child.contentDescription == "GORU_FLOATING_DOCK") {
                    child.bringToFront()
                    child.visibility = View.VISIBLE
                    child.invalidate()
                    webHost.invalidate()
                    break
                }
            }
        }
        renderTabs()
        saveTabs()
    }

    private fun moveTab(direction: Int) {
        if (tabs.isEmpty()) return
        val currentIndex = tabs.indexOfFirst { it.id == activeId }.let { if (it < 0) 0 else it }
        val nextIndex = (currentIndex + direction + tabs.size) % tabs.size
        activate(tabs[nextIndex].id)
    }

    private fun showActive() {
        tabs.forEach { it.web?.visibility = if (it.id == activeId) View.VISIBLE else View.INVISIBLE }
        val t = tabs.firstOrNull { it.id == activeId } ?: return
        address.setText(t.web?.url ?: t.url)
    }

    private fun renderTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        countLabel.text = tabs.size.toString() + " / " + userTabLimit + " TABS"
        updateLoadingButton()
        val activeTab = tabs.firstOrNull { it.id == activeId }
        tabNameLabel.text = activeTab?.let { "Tab " + (tabs.indexOf(it) + 1) } ?: "Tab 1"
        tabs.forEachIndexed { index, tab ->
            val selected = tab.id == activeId
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(5), dp(7), dp(5))
                background = if (selected) gradient(intArrayOf(Color.rgb(104, 55, 232), Color.rgb(0, 145, 219), Color.rgb(0, 174, 166)), 14)
                    else gradient(intArrayOf(Color.rgb(255, 205, 224), Color.rgb(190, 224, 255), Color.rgb(220, 204, 255)), 14)
                elevation = dp(5).toFloat()
                setOnClickListener { activate(tab.id) }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val tabLabel = label("TAB " + (index + 1), 11, if (selected) Color.WHITE else Color.rgb(35, 39, 68), true).apply {
                letterSpacing = 0.045f
                setShadowLayer(1f, 0f, 1f, 0x55000000)
            }
            top.addView(tabLabel, LinearLayout.LayoutParams(0, -2, 1f))
            val close = TextView(this).apply {
                text = "×"
                textSize = 23f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (selected) Color.WHITE else Color.rgb(45, 48, 82))
                gravity = Gravity.CENTER
                contentDescription = "Close tab " + (index + 1)
                setOnClickListener { closeTab(tab.id) }
            }
            top.addView(close, LinearLayout.LayoutParams(dp(22), dp(22)))
            card.addView(top)
            val pageTitle = label(tab.title.ifBlank { "New tab" }.take(18), 10, if (selected) Color.WHITE else Color.rgb(43, 48, 82), true).apply {
                setShadowLayer(1f, 0f, 1f, 0x55000000)
                maxLines = 1
            }
            card.addView(pageTitle, LinearLayout.LayoutParams(-1, dp(19)))
            val clear = TextView(this).apply {
                text = "⌫  CLEAR DATA"
                textSize = 8f
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = 0.015f
                setTextColor(Color.rgb(153, 25, 59))
                gravity = Gravity.CENTER
                background = gradient(intArrayOf(Color.rgb(255, 226, 233), Color.rgb(255, 193, 211)), 11)
                minHeight = dp(22).toInt()
                setPadding(dp(5), dp(2), dp(5), dp(2))
                contentDescription = "Clear browsing data for tab " + (index + 1)
                setOnClickListener { clearTab(tab.id) }
            }
            card.addView(clear, LinearLayout.LayoutParams(-1, dp(22)).apply { topMargin = dp(2) })
            tabStrip.addView(card, LinearLayout.LayoutParams(dp(120), dp(72)).apply { rightMargin = dp(7) })
        }
        // Keep the selected tab card visible even when it is beyond the initial viewport.
        val activeIndex = tabs.indexOfFirst { it.id == activeId }
        if (activeIndex >= 0) {
            tabScroll.post {
                val activeCard = tabStrip.getChildAt(activeIndex)
                if (activeCard != null) tabScroll.smoothScrollTo((activeCard.left - dp(10)).coerceAtLeast(0), 0)
            }
        }
    }

    private fun closeTab(id: Int) {
        val t = tabs.firstOrNull { it.id == id } ?: return
        val tabNumber = tabs.indexOf(t) + 1
        AlertDialog.Builder(this)
            .setTitle("CLOSE TAB $tabNumber?")
            .setMessage("Are you sure you want to close TAB $tabNumber? This tab will be removed from your open tabs.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CLOSE TAB") { _, _ ->
                // Re-check the tab because the dialog may have remained open while tabs changed.
                val current = tabs.firstOrNull { it.id == id } ?: return@setPositiveButton
                webHost.removeView(current.web)
                current.web?.stopLoading()
                current.web?.destroy()
                tabs.remove(current)
                if (tabs.isEmpty()) {
                    activeId = -1
                    addTab("https://www.instagram.com/accounts/login/?mtn")
                } else if (activeId == id) activate(tabs.first().id)
                renderTabs()
                saveTabs()
            }
            .show()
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
                val reloadUrl = getDefaultAddress()?.takeIf { it.isNotBlank() }
                    ?: "https://www.instagram.com/accounts/login/?mtn"
                web.loadUrl(reloadUrl)
                t.url = reloadUrl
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
            loadedTabIds.clear()
            val reloadUrl = getDefaultAddress()?.takeIf { it.isNotBlank() }
                ?: "https://www.instagram.com/accounts/login/?mtn"
            tabs.forEach { tab ->
                tab.url = reloadUrl
                tab.web?.loadUrl(reloadUrl)
            }
            clearingAll = false
            updateLoadingButton()
            Toast.makeText(this, "All " + tabs.size + " tabs cleared. Reloading tabs.", Toast.LENGTH_LONG).show()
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
            val loaded = MutableList(array.length()) { i ->
                val item = array.getJSONObject(i)
                JsScript(item.optString("name", "Script " + (i + 1)), item.optString("code", ""), item.optBoolean("enabled", true), item.optString("syncWord", ""), item.optString("syncBaseCode", ""))
            }
            // Migrate scripts saved by older builds: copied rows may contain the
            // source script's name instead of their own name, and had no saved template.
            loaded.map { script ->
                if (script.syncWord.isBlank() || script.syncBaseCode.isNotEmpty()) return@map script
                val siblingTemplate = loaded.firstOrNull { candidate ->
                    candidate !== script && candidate.syncWord == script.syncWord &&
                        candidate.syncWord.isNotBlank() &&
                        (candidate.syncBaseCode.isNotEmpty() ||
                            candidate.code.contains(candidate.syncWord) ||
                            candidate.code.contains(candidate.name))
                }?.let { candidate ->
                    candidate.syncBaseCode.takeIf { it.isNotEmpty() }
                        ?: replaceSyncWord(candidate.code, candidate.name, candidate.syncWord)
                }
                val ownTemplate = replaceSyncWord(script.code, script.name, script.syncWord)
                script.copy(syncBaseCode = siblingTemplate ?: ownTemplate)
            }.toMutableList()
        } catch (_: Exception) { mutableListOf() }
    }

    private fun saveScripts(tabId: Int, scripts: List<JsScript>) {
        val array = JSONArray()
        scripts.forEach { script -> array.put(JSONObject().put("name", script.name).put("code", script.code).put("enabled", script.enabled).put("syncWord", script.syncWord).put("syncBaseCode", script.syncBaseCode)) }
        getSharedPreferences("browser", MODE_PRIVATE).edit().putString("scripts_" + tabId, array.toString()).apply()
    }

    private data class ScriptEditorRow(val name: TextView, val enabled: CheckBox, var code: String, var syncWord: String, var syncBaseCode: String)

    // Replace only the explicitly selected sync word, as a whole JavaScript identifier/word.
    private fun replaceSyncWord(code: String, oldWord: String, newWord: String): String {
        if (oldWord.isBlank()) return code
        val pattern = Regex("(?<![A-Za-z0-9_$])" + Regex.escape(oldWord) + "(?![A-Za-z0-9_$])")
        return pattern.replace(code) { newWord }
    }

    private fun showJavaScriptEditor() {
        val t = tabs.firstOrNull { it.id == activeId } ?: return
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(4)) }

        // Click-to-run is a separate feature switch and is ON by default for each tab.
        val clickRunRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        clickRunRow.addView(label("Tap script name to run", 12, ink, true), LinearLayout.LayoutParams(0, dp(42), 1f))
        val clickRun = Switch(this).apply {
            text = "ON"
            isChecked = prefs.getBoolean("js_click_run_" + t.id, true)
            setTextColor(ink)
        }
        clickRunRow.addView(clickRun, LinearLayout.LayoutParams(-2, dp(42)))
        outer.addView(clickRunRow)

        val master = CheckBox(this).apply { text = "Allow custom JavaScript in this tab"; isChecked = t.jsEnabled; setTextColor(ink) }
        val auto = CheckBox(this).apply { text = "Autorun enabled scripts after every page load"; isChecked = t.jsAutoRun; setTextColor(ink) }
        outer.addView(master)
        outer.addView(auto)
        outer.addView(label("Tap a script name to run only that script. Long-press its name to rename. Tap EDIT to change its code.", 11, muted))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = mutableListOf<ScriptEditorRow>()

        fun persistRows() {
            val scripts = rows.mapIndexed { i, row ->
                JsScript(row.name.text.toString().ifBlank { "Script " + (i + 1) }, row.code, row.enabled.isChecked, row.syncWord, row.syncBaseCode)
            }
            saveScripts(t.id, scripts)
        }

        var scriptDialog: AlertDialog? = null
        fun runOneScript(row: ScriptEditorRow) {
            // Script-name taps do nothing unless the dedicated click-to-run switch is ON.
            if (!clickRun.isChecked) return
            if (!master.isChecked) {
                Toast.makeText(this, "Turn on Allow custom JavaScript first", Toast.LENGTH_SHORT).show()
                return
            }
            // Resolve the tapped row by its current position, persist the exclusive
            // selection, then execute that exact saved entry (not a stale row value).
            val selectedIndex = rows.indexOf(row)
            if (selectedIndex < 0) return
            rows.forEachIndexed { index, item -> item.enabled.isChecked = (index == selectedIndex) }
            persistRows()
            val selectedScript = loadScripts(t.id).getOrNull(selectedIndex)
            if (selectedScript == null || selectedScript.code.isBlank()) {
                Toast.makeText(this, "Selected script is ON, but its code is empty", Toast.LENGTH_SHORT).show()
                return
            }
            t.jsEnabled = master.isChecked
            t.jsAutoRun = auto.isChecked
            prefs.edit()
                .putBoolean("js_click_run_" + t.id, clickRun.isChecked)
                .putBoolean("js_" + t.id, t.jsEnabled)
                .putBoolean("js_auto_" + t.id, t.jsAutoRun)
                .putInt("js_selected_script_" + t.id, selectedIndex)
                .apply()
            if (sequenceAllTabsEnabled || prefs.getBoolean("js_sequence_all_tabs", false)) {
                // Each tab resolves the selected sequence number from its own script list.
                var ran = 0
                tabs.toList().forEach { targetTab ->
                    val ownScripts = loadScripts(targetTab.id)
                    val ownScript = ownScripts.getOrNull(selectedIndex)
                    if (targetTab.jsEnabled && ownScript != null && ownScript.code.isNotBlank()) {
                        saveScripts(targetTab.id, ownScripts.mapIndexed { index, script -> script.copy(enabled = index == selectedIndex) })
                        prefs.edit().putInt("js_selected_script_" + targetTab.id, selectedIndex).apply()
                        targetTab.web?.evaluateJavascript(ownScript.code, null)
                        ran++
                    }
                }
                Toast.makeText(this, "Sequence " + (selectedIndex + 1) + " ran in " + ran + " tab(s)", Toast.LENGTH_SHORT).show()
            } else {
                t.web?.evaluateJavascript(selectedScript.code, null)
                Toast.makeText(this, "Running: " + selectedScript.name, Toast.LENGTH_SHORT).show()
            }
            scriptDialog?.dismiss()
        }

        fun editScript(row: ScriptEditorRow) {
            val editor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(4)) }
            val scriptName = EditText(this).apply {
                hint = "Script name"
                setSingleLine(true)
                textSize = 14f
                setTextColor(ink)
                setHintTextColor(Color.rgb(83, 93, 123))
                setText(row.name.text.toString())
                background = rounded(pale, 8)
                setPadding(dp(9), 0, dp(9), 0)
            }
            val sync = EditText(this).apply { hint = "Word in code to sync with script name"; setSingleLine(true); textSize = 13f; setTextColor(ink); setText(row.syncWord); background = rounded(pale, 8); setPadding(dp(9), 0, dp(9), 0) }
            val code = EditText(this).apply { hint = "Paste JavaScript code here"; gravity = Gravity.TOP or Gravity.START; minLines = 8; maxLines = 14; textSize = 12f; setTextColor(ink); setPadding(dp(9), dp(8), dp(9), dp(8)); background = rounded(pale, 8); setText(row.code) }
            editor.addView(label("SCRIPT NAME", 10, muted))
            editor.addView(scriptName, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(4) })
            editor.addView(label("SYNC WORD (exact word in code to replace with the script name)", 10, muted))
            editor.addView(sync, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(4) })
            editor.addView(label("JAVASCRIPT CODE", 10, muted))
            editor.addView(code, LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(7) })
            AlertDialog.Builder(this).setTitle("EDIT SCRIPT").setView(editor)
                .setNegativeButton("CANCEL", null).setPositiveButton("SAVE") { _, _ ->
                    val newName = scriptName.text.toString().trim().ifBlank { row.name.text.toString() }
                    val newSyncWord = sync.text.toString().trim()
                    val editedCode = code.text.toString()
                    // Preserve the original template when the sync token is unchanged.
                    // This is essential for copied scripts and names containing spaces.
                    val oldName = row.name.text.toString()
                    row.syncBaseCode = when {
                        newSyncWord.isBlank() -> editedCode
                        newSyncWord == row.syncWord && row.syncBaseCode.isNotEmpty() -> row.syncBaseCode
                        else -> editedCode.replace(oldName, newSyncWord)
                    }
                    row.syncWord = newSyncWord
                    row.code = if (newSyncWord.isNotBlank())
                        replaceSyncWord(row.syncBaseCode, newSyncWord, newName) else editedCode
                    row.name.text = newName
                    persistRows()
                }.show()
        }

        fun renameScript(row: ScriptEditorRow) {
            val field = EditText(this).apply {
                setSingleLine(true)
                setText(row.name.text.toString())
                setSelection(text.length)
                hint = "Script name"
            }
            AlertDialog.Builder(this).setTitle("Rename script").setView(field)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("SAVE") { _, _ ->
                    val newName = field.text.toString().trim()
                    if (newName.isNotBlank()) {
                        if (row.syncWord.isNotBlank()) row.code = replaceSyncWord(row.syncBaseCode, row.syncWord, newName)
                        row.name.text = newName
                        persistRows()
                    }
                }.show()
        }

        fun addScript(script: JsScript, inheritedSyncBaseCode: String? = null) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(5), dp(8), dp(5)); background = rounded(pale, 9) }
            val name = TextView(this).apply {
                text = script.name
                textSize = 13f
                setTextColor(ink)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                background = rounded(Color.WHITE, 8)
                setPadding(dp(10), 0, dp(8), 0)
                isClickable = true
                isFocusable = true
            }
            val toggle = CheckBox(this).apply { text = "ON"; isChecked = script.enabled; setTextColor(ink); textSize = 11f }
            // A newly copied script must inherit the source row's original template.
            // Do not try to recover it using the copy's new name: the code still contains
            // the source script's substituted name at this point.
            val syncTemplate = script.syncBaseCode.takeIf { it.isNotEmpty() }
                ?: inheritedSyncBaseCode
                ?: if (script.syncWord.isNotBlank()) replaceSyncWord(script.code, script.name, script.syncWord)
                else script.code
            val initialCode = if (script.syncWord.isNotBlank())
                replaceSyncWord(syncTemplate, script.syncWord, script.name)
            else script.code
            val row = ScriptEditorRow(name, toggle, initialCode, script.syncWord, syncTemplate)
            name.setOnClickListener { runOneScript(row) }
            name.setOnLongClickListener { renameScript(row); true }
            val edit = button("EDIT", false) { editScript(row) }.apply { textSize = 10f; minWidth = dp(48).toInt() }
            val delete = button("DEL", false) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete script?")
                    .setMessage("Delete \"" + name.text.toString() + "\"?")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("DELETE") { _, _ ->
                        rows.remove(row)
                        list.removeView(card)
                        persistRows()
                    }.show()
            }.apply { textSize = 9f; minWidth = dp(38).toInt(); setTextColor(Color.rgb(194, 65, 85)) }
            card.addView(name, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(5) })
            card.addView(edit, LinearLayout.LayoutParams(dp(48), dp(38)).apply { leftMargin = dp(3) })
            card.addView(delete, LinearLayout.LayoutParams(dp(38), dp(38)).apply { leftMargin = dp(2) })
            card.addView(toggle)
            rows.add(row)
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        loadScripts(t.id).forEach { addScript(it) }
        if (rows.isEmpty()) addScript(JsScript("Script 1", "", true))
        val scroll = ScrollView(this).apply { addView(list) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, dp(330)).apply { topMargin = dp(6) })
        outer.addView(button("+ ADD JAVASCRIPT (COPY LAST)", true) {
            val sourceRow = rows.lastOrNull()
            val previous = sourceRow?.let { JsScript(it.name.text.toString(), it.code, it.enabled.isChecked, it.syncWord, it.syncBaseCode) }
                ?: JsScript("Script 1", "", true)
            addScript(
                JsScript(previous.name + " Copy", previous.code, previous.enabled, previous.syncWord),
                sourceRow?.syncBaseCode
            )
            persistRows()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(5) })

        val dialog = AlertDialog.Builder(this).setTitle("TAB " + (tabs.indexOf(t) + 1) + " • JavaScript").setView(outer).setNegativeButton("CLOSE", null).setNeutralButton("SAVE", null).setPositiveButton("RUN ENABLED", null).create()
        scriptDialog = dialog
        clickRun.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("js_click_run_" + t.id, checked).apply()
        }
        fun persist() {
            t.jsEnabled = master.isChecked
            t.jsAutoRun = auto.isChecked
            prefs.edit().putBoolean("js_click_run_" + t.id, clickRun.isChecked).apply()
            persistRows()
            prefs.edit().putBoolean("js_" + t.id, t.jsEnabled).putBoolean("js_auto_" + t.id, t.jsAutoRun).remove("code_" + t.id).apply()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { persist(); Toast.makeText(this, "Scripts and settings saved", Toast.LENGTH_SHORT).show() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                persist()
                if (!t.jsEnabled) Toast.makeText(this, "Turn on Allow custom JavaScript first", Toast.LENGTH_SHORT).show()
                else {
                    val scripts = loadScripts(t.id).filter { it.enabled && it.code.isNotBlank() }
                    scripts.forEach { t.web?.evaluateJavascript(it.code, null) }
                    Toast.makeText(this, "Ran " + scripts.size + " enabled script(s)", Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            }
        }
        dialog.show()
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

    private fun openVpnProvider(packageName: String, providerName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (_: Exception) {
                showVpnInstallPrompt(providerName, packageName)
            }
        } else {
            showVpnInstallPrompt(providerName, packageName)
        }
    }

    private fun showVpnInstallPrompt(providerName: String, packageName: String) {
        AlertDialog.Builder(this)
            .setTitle("$providerName is not installed")
            .setMessage("Install $providerName to use it. Goru Browser can open the provider app, but the VPN connection must be started and approved in that app.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("OPEN PLAY STORE") { _, _ ->
                val market = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("market://details?id=$packageName")
                )
                try {
                    startActivity(market)
                } catch (_: Exception) {
                    startActivity(android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
                    ))
                }
            }
            .show()
    }

    companion object {
        private const val REQUEST_EXPORT_SHEET = 7301
        private const val REQUEST_IMPORT_SHEET = 7302
        private const val REQUEST_CLOUD_BACKUP_CREATE = 7310
        private const val REQUEST_CLOUD_BACKUP_RESTORE = 7311
        private const val CLOUD_BACKUP_URI_KEY = "cloud_backup_document_uri"
        private const val CLOUD_BACKUP_FORMAT = 1
    }

    private fun showCloudBackupOptions() {
        AlertDialog.Builder(this)
            .setTitle("Google Drive Backup")
            .setItems(arrayOf("Create / change backup file", "Restore from backup")) { _, which ->
                if (which == 0) {
                    val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(android.content.Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        putExtra(android.content.Intent.EXTRA_TITLE, "GORU_WEB_Backup.json")
                    }
                    startActivityForResult(intent, REQUEST_CLOUD_BACKUP_CREATE)
                } else {
                    val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(android.content.Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    }
                    startActivityForResult(intent, REQUEST_CLOUD_BACKUP_RESTORE)
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun buildCloudBackupJson(): String {
        val all = getSharedPreferences("browser", MODE_PRIVATE).all
        val values = JSONObject()
        all.forEach { (key, value) ->
            if (key == CLOUD_BACKUP_URI_KEY) return@forEach
            val item = JSONObject()
            when (value) {
                is String -> item.put("type", "string").put("value", value)
                is Boolean -> item.put("type", "boolean").put("value", value)
                is Int -> item.put("type", "int").put("value", value)
                is Long -> item.put("type", "long").put("value", value)
                is Float -> item.put("type", "float").put("value", value.toDouble())
                is Set<*> -> {
                    val array = JSONArray()
                    value.filterIsInstance<String>().forEach { array.put(it) }
                    item.put("type", "string_set").put("value", array)
                }
                else -> return@forEach
            }
            values.put(key, item)
        }
        // Store an explicit, ordered browser-session snapshot as well as the full
        // preferences map. This makes tab count/order and every tab's JS manager
        // data unambiguous and independently restorable.
        val tabCount = (all["count"] as? Int ?: 0).coerceIn(0, maxTabs)
        val tabSnapshot = JSONArray()
        for (index in 0 until tabCount) {
            val id = all["id_" + index] as? Int ?: (index + 1)
            val tab = JSONObject()
                .put("id", id)
                .put("profile", all["profile_" + index] as? String ?: "whitetabs_profile_" + id)
                .put("url", all["url_" + index] as? String ?: "https://www.instagram.com/accounts/login/?mtn")
                .put("jsEnabled", all["js_" + id] as? Boolean ?: true)
                .put("jsAutoRun", all["js_auto_" + id] as? Boolean ?: true)
                .put("clickRun", all["js_click_run_" + id] as? Boolean ?: true)
            val scriptsRaw = all["scripts_" + id] as? String
            val scripts = try { if (scriptsRaw.isNullOrBlank()) JSONArray() else JSONArray(scriptsRaw) }
                catch (_: Exception) { JSONArray() }
            tab.put("scripts", scripts)
            tabSnapshot.put(tab)
        }
        return JSONObject()
            .put("app", "GORU_WEB")
            .put("format", CLOUD_BACKUP_FORMAT)
            .put("createdAt", System.currentTimeMillis())
            .put("tabSession", JSONObject()
                .put("count", tabCount)
                .put("active", all["active"] as? Int ?: (tabSnapshot.optJSONObject(0)?.optInt("id") ?: 1))
                .put("tabs", tabSnapshot))
            .put("preferences", values)
            .toString(2)
    }

    private fun writeCloudBackup(uri: android.net.Uri, notify: Boolean) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(buildCloudBackupJson())
            } ?: throw java.io.IOException("Google Drive did not open the backup file")
            if (notify) Toast.makeText(this, "Backup saved to Google Drive", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            if (notify) Toast.makeText(this, "Backup failed: " + (e.message ?: "file error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun scheduleCloudBackup() {
        cloudBackupHandler.removeCallbacks(cloudBackupRunnable)
        cloudBackupHandler.postDelayed(cloudBackupRunnable, 1800L)
    }

    private fun scheduleCloudBackupWrite() {
        val uriText = getSharedPreferences("browser", MODE_PRIVATE)
            .getString(CLOUD_BACKUP_URI_KEY, null) ?: return
        val uri = try { android.net.Uri.parse(uriText) } catch (_: Exception) { return }
        cloudBackupExecutor.execute {
            try {
                contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(buildCloudBackupJson())
                } ?: throw java.io.IOException("Backup file is unavailable")
            } catch (_: Exception) {
                // Keep local data safe; the next app-data change will retry the Drive backup.
            }
        }
    }

    private fun restoreCloudBackup(uri: android.net.Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw java.io.IOException("Unable to read selected backup")
            val root = JSONObject(raw)
            require(root.optString("app") == "GORU_WEB") { "This is not a GORU WEB backup" }
            require(root.optInt("format") == CLOUD_BACKUP_FORMAT) { "Unsupported backup version" }
            val values = root.getJSONObject("preferences")
            restoringCloudBackup = true
            try {
                val prefs = getSharedPreferences("browser", MODE_PRIVATE)
                val editor = prefs.edit().clear()
                val keys = values.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key == CLOUD_BACKUP_URI_KEY) continue
                    val item = values.getJSONObject(key)
                    when (item.optString("type")) {
                        "string" -> editor.putString(key, item.optString("value"))
                        "boolean" -> editor.putBoolean(key, item.optBoolean("value"))
                        "int" -> editor.putInt(key, item.optInt("value"))
                        "long" -> editor.putLong(key, item.optLong("value"))
                        "float" -> editor.putFloat(key, item.optDouble("value").toFloat())
                        "string_set" -> {
                            val array = item.optJSONArray("value") ?: JSONArray()
                            val set = mutableSetOf<String>()
                            for (i in 0 until array.length()) set.add(array.optString(i))
                            editor.putStringSet(key, set)
                        }
                    }
                }
                // Prefer the explicit session snapshot when present. Older backups
                // remain supported through their preferences-only tab data.
                root.optJSONObject("tabSession")?.let { session ->
                    val savedTabs = session.optJSONArray("tabs") ?: JSONArray()
                    val count = savedTabs.length().coerceIn(0, maxTabs)
                    editor.putInt("count", count)
                    editor.putInt("active", session.optInt("active", savedTabs.optJSONObject(0)?.optInt("id") ?: 1))
                    for (index in 0 until count) {
                        val tab = savedTabs.getJSONObject(index)
                        val id = tab.optInt("id", index + 1)
                        editor.putInt("id_" + index, id)
                        editor.putString("profile_" + index, tab.optString("profile", "whitetabs_profile_" + id))
                        editor.putString("url_" + index, tab.optString("url", "https://www.instagram.com/accounts/login/?mtn"))
                        editor.putBoolean("js_" + id, tab.optBoolean("jsEnabled", true))
                        editor.putBoolean("js_auto_" + id, tab.optBoolean("jsAutoRun", true))
                        editor.putBoolean("js_click_run_" + id, tab.optBoolean("clickRun", true))
                        editor.putString("scripts_" + id, (tab.optJSONArray("scripts") ?: JSONArray()).toString())
                    }
                }
                prefs.getString(CLOUD_BACKUP_URI_KEY, null)?.let {
                    editor.putString(CLOUD_BACKUP_URI_KEY, it)
                }
                editor.apply()
            } finally {
                restoringCloudBackup = false
            }
            Toast.makeText(this, "Backup restored. GORU WEB will reload.", Toast.LENGTH_LONG).show()
            window.decorView.postDelayed({ recreate() }, 900L)
        } catch (e: Exception) {
            restoringCloudBackup = false
            Toast.makeText(this, "Restore failed: " + (e.message ?: "invalid backup"), Toast.LENGTH_LONG).show()
        }
    }

    private fun spreadsheetCsv(data: JSONArray, columns: Int): String {
        val rows = mutableListOf<String>()
        for (i in 0 until data.length()) {
            val row = data.optJSONArray(i) ?: JSONArray()
            val fields = (0 until columns).map { column ->
                val value = row.optString(column, "")
                "\"" + value.replace("\"", "\"\"") + "\""
            }
            rows.add(fields.joinToString(","))
        }
        return rows.joinToString("\r\n")
    }

    private fun parseSpreadsheetCsv(csv: String): JSONArray {
        val result = JSONArray()
        var row = JSONArray()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < csv.length) {
            val ch = csv[i]
            when {
                ch == '"' && quoted && i + 1 < csv.length && csv[i + 1] == '"' -> {
                    cell.append('"'); i++
                }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    row.put(cell.toString()); cell.setLength(0)
                }
                (ch == '\n' || ch == '\r') && !quoted -> {
                    row.put(cell.toString()); cell.setLength(0)
                    if (row.length() > 1 || row.optString(0).isNotEmpty()) result.put(row)
                    row = JSONArray()
                    if (ch == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.length() > 0) {
            row.put(cell.toString())
            if (row.length() > 1 || row.optString(0).isNotEmpty()) result.put(row)
        }
        return result
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, dataIntent: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, dataIntent)
        if (handleAutoClickActivityResult(requestCode, resultCode, dataIntent)) return
        if (resultCode != RESULT_OK) return
        val uri = dataIntent?.data ?: return
        when (requestCode) {
            REQUEST_CLOUD_BACKUP_CREATE -> {
                try {
                    val flags = dataIntent?.flags ?: 0
                    contentResolver.takePersistableUriPermission(uri,
                        flags and (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                    getSharedPreferences("browser", MODE_PRIVATE).edit()
                        .putString(CLOUD_BACKUP_URI_KEY, uri.toString()).apply()
                    writeCloudBackup(uri, true)
                } catch (e: Exception) {
                    Toast.makeText(this, "Drive backup setup failed: " + (e.message ?: "permission error"), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_CLOUD_BACKUP_RESTORE -> {
                try {
                    val flags = dataIntent?.flags ?: 0
                    contentResolver.takePersistableUriPermission(uri,
                        flags and (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                    getSharedPreferences("browser", MODE_PRIVATE).edit()
                        .putString(CLOUD_BACKUP_URI_KEY, uri.toString()).apply()
                    restoreCloudBackup(uri)
                } catch (e: Exception) {
                    Toast.makeText(this, "Restore setup failed: " + (e.message ?: "permission error"), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_EXPORT_SHEET -> {
                try {
                    val rows = spreadsheetData()
                    val columns = getSharedPreferences("browser", MODE_PRIVATE)
                        .getInt("floating_sheet_columns_v2", 2).coerceAtLeast(1)
                    contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(spreadsheetCsv(rows, columns).toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException("Unable to open destination")
                    Toast.makeText(this, "Spreadsheet exported as CSV", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Export failed: " + (e.message ?: "file error"), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_IMPORT_SHEET -> {
                try {
                    val csv = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw java.io.IOException("Unable to read selected file")
                    val imported = parseSpreadsheetCsv(csv.removePrefix("\uFEFF"))
                    if (imported.length() == 0) throw IllegalArgumentException("The selected CSV has no rows")
                    var maxColumns = 1
                    for (i in 0 until imported.length()) {
                        val row = imported.optJSONArray(i) ?: JSONArray()
                        maxColumns = maxOf(maxColumns, row.length())
                    }
                    if (imported.length() > 1000 || maxColumns > 12) {
                        throw IllegalArgumentException("CSV limit is 1,000 rows and 12 columns")
                    }
                    getSharedPreferences("browser", MODE_PRIVATE).edit()
                        .putInt("floating_sheet_columns_v2", maxColumns).apply()
                    saveSpreadsheet(imported)
                    Toast.makeText(this, "Imported " + imported.length() + " rows and " + maxColumns + " columns. Reopen the sheet to view.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Import failed: " + (e.message ?: "invalid CSV"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showSpreadsheet() {
        val data = spreadsheetData()
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)
        var columns = prefs.getInt("floating_sheet_columns_v2",
            if (data.length() > 0) 4 else 2).coerceAtLeast(1)
        if (data.length() == 0) {
            repeat(2) {
                val row = JSONArray()
                repeat(columns) { row.put("") }
                data.put(row)
            }
            saveSpreadsheet(data)
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val hint = label("Double-tap a cell to copy • Long-press to edit", 11, muted, true)
        outer.addView(hint, LinearLayout.LayoutParams(-1, dp(34)))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var scroll: ScrollView
        val rowColors = intArrayOf(
            Color.rgb(232, 242, 255), Color.rgb(235, 249, 239),
            Color.rgb(255, 242, 225), Color.rgb(248, 235, 255),
            Color.rgb(255, 235, 239), Color.rgb(232, 248, 247)
        )
        lateinit var renderRows: () -> Unit
        lateinit var editCell: (Int, Int, JSONArray, String) -> Unit
        fun persistShape() {
            prefs.edit().putInt("floating_sheet_columns_v2", columns).apply()
            saveSpreadsheet(data)
        }
        editCell = { rowIndex, column, rowData, value ->
            val editor = EditText(this@MainActivity).apply {
                setText(value)
                setSelection(text.length)
                this.hint = "Enter cell value"
                minLines = 2
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Row " + (rowIndex + 1) + " • Column " + (column + 1))
                .setView(editor)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("SAVE") { _, _ ->
                    while (rowData.length() < columns) rowData.put("")
                    rowData.put(column, editor.text.toString())
                    data.put(rowIndex, rowData)
                    persistShape()
                    renderRows()
                }.show()
        }
        renderRows = {
            grid.removeAllViews()
            for (rowIndex in 0 until data.length()) {
                val rowData = data.optJSONArray(rowIndex) ?: JSONArray()
                while (rowData.length() < columns) rowData.put("")
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (column in 0 until columns) {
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
                            setColor(rowColors[rowIndex % rowColors.size])
                            setStroke(dp(1), Color.rgb(205, 214, 230))
                        }
                        val detector = android.view.GestureDetector(
                            this@MainActivity,
                            object : android.view.GestureDetector.SimpleOnGestureListener() {
                                override fun onDown(e: android.view.MotionEvent): Boolean = true
                                override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                                    if (value.isBlank()) {
                                        Toast.makeText(this@MainActivity, "Empty cell", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Spreadsheet cell", value))
                                        Toast.makeText(this@MainActivity, "Cell copied", Toast.LENGTH_SHORT).show()
                                    }
                                    return true
                                }
                                override fun onLongPress(e: android.view.MotionEvent) {
                                    editCell(rowIndex, column, rowData, value)
                                }
                            }
                        )
                        setOnTouchListener { _, event ->
                            detector.onTouchEvent(event)
                            true
                        }
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(54), 1f))
                }
                data.put(rowIndex, rowData)
                grid.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        renderRows()
        scroll = ScrollView(this).apply { addView(grid) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, dp(300)).apply { topMargin = dp(4) })

        fun actionButton(text: String, action: () -> Unit) =
            button(text, true, action).apply { textSize = 10f }
        val rowActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rowActions.addView(actionButton("+ ROW") {
            val newRow = JSONArray()
            repeat(columns) { newRow.put("") }
            data.put(newRow)
            persistShape()
            renderRows()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(3) })
        rowActions.addView(actionButton("− ROW") {
            if (data.length() <= 1) {
                Toast.makeText(this@MainActivity, "Keep at least one row", Toast.LENGTH_SHORT).show()
            } else {
                data.remove(data.length() - 1)
                persistShape()
                renderRows()
            }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(3) })
        outer.addView(rowActions, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(6) })

        val columnActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        columnActions.addView(actionButton("+ COLUMN") {
            if (columns >= 12) {
                Toast.makeText(this@MainActivity, "Maximum 12 columns", Toast.LENGTH_SHORT).show()
            } else {
                columns++
                for (i in 0 until data.length()) {
                    val row = data.optJSONArray(i) ?: JSONArray()
                    while (row.length() < columns) row.put("")
                    data.put(i, row)
                }
                persistShape()
                renderRows()
            }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(3) })
        columnActions.addView(actionButton("− COLUMN") {
            if (columns <= 1) {
                Toast.makeText(this@MainActivity, "Keep at least one column", Toast.LENGTH_SHORT).show()
            } else {
                columns--
                for (i in 0 until data.length()) {
                    val row = data.optJSONArray(i) ?: JSONArray()
                    while (row.length() > columns) row.remove(row.length() - 1)
                    data.put(i, row)
                }
                persistShape()
                renderRows()
            }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(3) })
        outer.addView(columnActions, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(3) })

        val fileActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fileActions.addView(actionButton("EXPORT CSV") {
            val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "text/csv"
                putExtra(android.content.Intent.EXTRA_TITLE, "goru-spreadsheet.csv")
            }
            startActivityForResult(intent, REQUEST_EXPORT_SHEET)
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(3) })
        fileActions.addView(actionButton("IMPORT CSV") {
            val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("text/csv", "text/comma-separated-values", "application/vnd.ms-excel", "text/plain"))
            }
            startActivityForResult(intent, REQUEST_IMPORT_SHEET)
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(3) })
        outer.addView(fileActions, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(3) })

        AlertDialog.Builder(this).setTitle("Goru Spreadsheet").setView(outer)
            .setNegativeButton("DONE", null).show()
    }

    private fun savedTasks(): MutableList<SavedTask> {
        val prefs = getSharedPreferences("browser", MODE_PRIVATE)

        fun parseSaved(raw: String): MutableList<SavedTask> {
            val arr = JSONArray(raw)
            return MutableList(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                val acts = obj.optJSONArray("actions") ?: JSONArray()
                val parsed = MutableList(acts.length()) { j ->
                    val a = acts.getJSONObject(j)
                    TaskAction(a.optString("kind", "screen"), a.optString("selector"),
                        a.optString("value"), a.optLong("delayMs", 1000L))
                }
                SavedTask(obj.optLong("id", i.toLong()),
                    obj.optString("name", "Automation " + (i + 1)), parsed,
                    obj.optLong("intervalMs", 1000L).coerceIn(100L, 60000L),
                    obj.optString("textCondition", ""), obj.optString("imageCondition", ""),
                    obj.optString("logic", "AND"))
            }
        }

        // Automation scenarios are shared by the whole app, not owned by an individual tab.
        val globalRaw = prefs.getString("automation_scenarios_global", null)
        if (globalRaw != null) {
            return try { parseSaved(globalRaw) } catch (_: Exception) { mutableListOf() }
        }

        // One-time migration: combine scenarios previously saved separately in each tab.
        val migrated = mutableListOf<SavedTask>()
        val seenIds = mutableSetOf<Long>()
        tabs.forEach { tab ->
            val perTab = prefs.getString("automation_scenarios_tab_" + tab.id, null)
            if (perTab != null) {
                try {
                    parseSaved(perTab).forEach { task ->
                        if (seenIds.add(task.id)) migrated.add(task)
                    }
                } catch (_: Exception) { }
            }
        }

        // Also import older click-task records, converting WebView-relative points to screen points.
        tabs.forEach { tab ->
            val legacy = prefs.getString("tasks_" + tab.id, null) ?: return@forEach
            try {
                val arr = JSONArray(legacy)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val acts = obj.optJSONArray("actions") ?: JSONArray()
                    val converted = mutableListOf<TaskAction>()
                    val web = tab.web
                    val location = IntArray(2)
                    web?.getLocationOnScreen(location)
                    for (j in 0 until acts.length()) {
                        val a = acts.getJSONObject(j)
                        val p = a.optString("selector").split(",")
                        if (p.size >= 2) {
                            val x = p[0].toFloatOrNull() ?: continue
                            val y = p[1].toFloatOrNull() ?: continue
                            val sx = (location[0] + x * (web?.scale ?: 1f)).toInt()
                            val sy = (location[1] + y * (web?.scale ?: 1f)).toInt()
                            converted.add(TaskAction("screen", "$sx,$sy", "", 1000L))
                        }
                    }
                    val id = obj.optLong("id", System.currentTimeMillis() + i)
                    if (converted.isNotEmpty() && seenIds.add(id)) {
                        migrated.add(SavedTask(id, obj.optString("name", "Imported automation"), converted, 1000L))
                    }
                }
            } catch (_: Exception) { }
        }

        if (migrated.isEmpty()) {
            val oldPoints = prefs.getString("autoclick_point_sequences", null)
            if (oldPoints != null) {
                try { migrated.addAll(parseSaved(oldPoints)) } catch (_: Exception) { }
            }
        }
        saveTasks(migrated)
        return migrated
    }

    private fun saveTasks(tasks: List<SavedTask>) {
        val arr = JSONArray()
        tasks.forEach { task ->
            val acts = JSONArray()
            task.actions.forEach { a ->
                acts.put(JSONObject().put("kind", a.kind).put("selector", a.selector)
                    .put("value", a.value).put("delayMs", a.delayMs))
            }
            arr.put(JSONObject().put("id", task.id).put("name", task.name)
                .put("intervalMs", task.intervalMs).put("textCondition", task.textCondition)
                .put("imageCondition", task.imageCondition).put("logic", task.logic)
                .put("actions", acts))
        }
        getSharedPreferences("browser", MODE_PRIVATE).edit()
            .putString("automation_scenarios_global", arr.toString()).apply()
    }

    private fun showClickManager() {
        val steps = mutableListOf<TaskAction>()
        var editingId: Long? = null
        var logicValue = "AND"
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        outer.addView(label("GLOBAL AUTOMATION • ALL TABS + ALL APP SCREENS", 12, muted, true), LinearLayout.LayoutParams(-1, dp(30)))
        outer.addView(button("ENABLE ANDROID ACCESSIBILITY", false) { openAccessibilitySettings() }, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(6) })
        val name = EditText(this).apply { hint = "Automation name"; setSingleLine(true); setTextColor(ink) }
        outer.addView(name, LinearLayout.LayoutParams(-1, dp(44)))
        val textCondition = EditText(this).apply { hint = "Run when visible screen contains this text (optional)"; setSingleLine(true); setTextColor(ink) }
        outer.addView(textCondition, LinearLayout.LayoutParams(-1, dp(44)))
        val imageCondition = EditText(this).apply { hint = "Run when visible image description contains (optional)"; setSingleLine(true); setTextColor(ink) }
        outer.addView(imageCondition, LinearLayout.LayoutParams(-1, dp(44)))
        val conditionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        lateinit var logicButton: TextView
        logicButton = button("MATCH: AND", false) {
            logicValue = if (logicValue == "AND") "OR" else "AND"
            logicButtonLabel(logicButton, logicValue)
        }
        conditionRow.addView(logicButton, LinearLayout.LayoutParams(dp(112), dp(38)))
        conditionRow.addView(label("Both conditions must match (AND), or either (OR).", 10, muted), LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(7) })
        outer.addView(conditionRow)
        val interval = EditText(this).apply {
            hint = "Detection / action interval (ms)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true); setText("1000"); setTextColor(ink)
        }
        outer.addView(interval, LinearLayout.LayoutParams(-1, dp(44)))
        outer.addView(label("One shared automation library for every tab. Actions and conditions target the currently visible screen across the whole GORU WEB interface, including webpages, toolbar, tab controls, floating buttons and app dialogs. Leave both conditions blank to repeat continuously.", 11, muted),
            LinearLayout.LayoutParams(-1, dp(42)))
        val stepList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderSteps() {
            stepList.removeAllViews()
            if (steps.isEmpty()) stepList.addView(label("No actions added yet.", 12, muted), LinearLayout.LayoutParams(-1, dp(32)))
            steps.forEachIndexed { index, action ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(3), dp(4), dp(3)); background = rounded(pale, 9) }
                val title = if (action.kind == "scroll") "SCROLL ${action.value.uppercase()} • ${action.selector}" else {
                    val p = action.selector.split(","); "TAP ${index + 1} • X:${p.getOrNull(0)} Y:${p.getOrNull(1)}"
                }
                row.addView(label(title, 11, ink, true), LinearLayout.LayoutParams(0, dp(36), 1f))
                row.addView(button("↑", false) { if (index > 0) { val a = steps.removeAt(index); steps.add(index - 1, a); renderSteps() } }, LinearLayout.LayoutParams(dp(34), dp(32)))
                row.addView(button("↓", false) { if (index < steps.lastIndex) { val a = steps.removeAt(index); steps.add(index + 1, a); renderSteps() } }, LinearLayout.LayoutParams(dp(34), dp(32)))
                row.addView(button("×", false) { steps.removeAt(index); renderSteps() }, LinearLayout.LayoutParams(dp(34), dp(32)))
                stepList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            }
        }
        renderSteps()
        outer.addView(ScrollView(this).apply { addView(stepList) }, LinearLayout.LayoutParams(-1, dp(118)))
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addRow.addView(button("+ ADD TAP POINT", true) {
            if (steps.size >= 100) Toast.makeText(this, "Maximum 100 actions", Toast.LENGTH_SHORT).show()
            else pickScreenPoint { x, y -> steps.add(TaskAction("screen", "${x.toInt()},${y.toInt()}")); renderSteps() }
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(4) })
        addRow.addView(button("+ SCROLL", false) {
            val options = arrayOf("Scroll down", "Scroll up")
            AlertDialog.Builder(this).setTitle("Add screen scroll").setItems(options) { _, which ->
                val x = resources.displayMetrics.widthPixels / 2f
                val y = (resources.displayMetrics.heightPixels * 0.65f)
                steps.add(TaskAction("scroll", "${x.toInt()},${y.toInt()}", if (which == 0) "down" else "up"))
                renderSteps()
            }.show()
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(4) })
        outer.addView(addRow)
        val savedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderSaved() {
            savedList.removeAllViews()
            val tasks = savedTasks()
            if (tasks.isEmpty()) savedList.addView(label("No saved automations yet.", 12, muted))
            tasks.forEach { task ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(5), dp(4), dp(5), dp(4)); background = rounded(pale, 9) }
                row.addView(label(task.name + " • " + task.actions.size + " actions", 10, ink, true), LinearLayout.LayoutParams(0, dp(36), 1f))
                row.addView(button("EDIT", false) {
                    editingId = task.id
                    name.setText(task.name); textCondition.setText(task.textCondition); imageCondition.setText(task.imageCondition)
                    logicValue = task.logic; logicButtonLabel(logicButton, logicValue); interval.setText(task.intervalMs.toString())
                    steps.clear(); steps.addAll(task.actions); renderSteps()
                }, LinearLayout.LayoutParams(dp(48), dp(32)))
                row.addView(button("RUN", true) { replayTask(task) }, LinearLayout.LayoutParams(dp(48), dp(32)))
                row.addView(button("×", false) { saveTasks(savedTasks().filterNot { it.id == task.id }); renderSaved() }, LinearLayout.LayoutParams(dp(32), dp(32)))
                savedList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            }
        }
        outer.addView(label("SAVED AUTOMATIONS", 11, muted, true), LinearLayout.LayoutParams(-1, dp(27)))
        renderSaved()
        outer.addView(ScrollView(this).apply { addView(savedList) }, LinearLayout.LayoutParams(-1, dp(112)))
        val dialog = AlertDialog.Builder(this).setTitle("GORU Automation Studio").setView(outer).setNegativeButton("CLOSE", null).create()
        outer.addView(button("SAVE AUTOMATION", true) {
            if (steps.isEmpty()) { Toast.makeText(this, "Add at least one action", Toast.LENGTH_SHORT).show(); return@button }
            val delay = interval.text.toString().toLongOrNull()?.coerceIn(100L, 60000L) ?: 1000L
            val taskId = editingId ?: System.currentTimeMillis()
            val task = SavedTask(taskId, name.text.toString().ifBlank { "Automation ${savedTasks().size + 1}" }, steps.toList(), delay,
                textCondition.text.toString().trim(), imageCondition.text.toString().trim(), logicValue)
            val tasks = savedTasks()
            val existing = tasks.indexOfFirst { it.id == taskId }
            if (existing >= 0) tasks[existing] = task else tasks.add(task)
            saveTasks(tasks)
            Toast.makeText(this, "Automation saved", Toast.LENGTH_SHORT).show()
            editingId = null; steps.clear(); name.setText(""); textCondition.setText(""); imageCondition.setText(""); interval.setText("1000")
            renderSteps(); renderSaved()
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6) })
        outer.addView(button("STOP AUTOMATION", false) { stopTask(0) }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(5) })
        dialog.show()
    }


    private fun exportAutoClickScript(json: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(android.content.Intent.EXTRA_TITLE, "goru-autoclick-script.json")
        }
        pendingAutoClickExport = { json }
        try {
            startActivityForResult(intent, REQUEST_EXPORT_AUTOCLICK)
        } catch (e: Exception) {
            pendingAutoClickExport = null
            Toast.makeText(this, "Unable to open file picker", Toast.LENGTH_LONG).show()
        }
    }

    private fun importAutoClickScript(onImported: (List<TaskAction>) -> Unit) {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        pendingAutoClickImport = onImported
        try {
            startActivityForResult(intent, REQUEST_IMPORT_AUTOCLICK)
        } catch (e: Exception) {
            pendingAutoClickImport = null
            Toast.makeText(this, "Unable to open file picker", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleAutoClickActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?): Boolean {
        if (requestCode != REQUEST_EXPORT_AUTOCLICK && requestCode != REQUEST_IMPORT_AUTOCLICK) return false
        if (resultCode != Activity.RESULT_OK || data?.data == null) {
            if (requestCode == REQUEST_EXPORT_AUTOCLICK) pendingAutoClickExport = null
            if (requestCode == REQUEST_IMPORT_AUTOCLICK) pendingAutoClickImport = null
            return true
        }
        val uri = data.data ?: return true
        when (requestCode) {
            REQUEST_EXPORT_AUTOCLICK -> {
                val json = pendingAutoClickExport?.invoke()
                pendingAutoClickExport = null
                if (json == null) return true
                try {
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
                        ?: throw IllegalStateException("Unable to write selected file")
                    Toast.makeText(this, "Autoclick script exported", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Export failed: " + (e.message ?: "file error"), Toast.LENGTH_LONG).show()
                }
            }
            REQUEST_IMPORT_AUTOCLICK -> {
                val callback = pendingAutoClickImport
                pendingAutoClickImport = null
                if (callback == null) return true
                try {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: throw IllegalStateException("Unable to read selected file")
                    val root = JSONObject(raw)
                    if (root.optInt("formatVersion", 0) != 1) throw IllegalArgumentException("Unsupported autoclick script format")
                    val array = root.optJSONArray("actions") ?: throw IllegalArgumentException("Script has no actions")
                    if (array.length() !in 1..100) throw IllegalArgumentException("Script must contain 1–100 points")
                    val imported = mutableListOf<TaskAction>()
                    for (i in 0 until array.length()) {
                        val item = array.getJSONObject(i)
                        val kind = item.optString("kind", "screen")
                        val selector = item.optString("selector")
                        val coords = selector.split(",")
                        if (kind != "screen" || coords.size != 2 ||
                            coords[0].trim().toFloatOrNull() == null || coords[1].trim().toFloatOrNull() == null) {
                            throw IllegalArgumentException("Invalid click point at row " + (i + 1))
                        }
                        val delay = item.optLong("delayMs", 1000L).coerceIn(100L, 60000L)
                        imported.add(TaskAction("screen", selector, "", delay))
                    }
                    callback(imported)
                    Toast.makeText(this, "Imported " + imported.size + " autoclick point(s)", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Import failed: " + (e.message ?: "invalid file"), Toast.LENGTH_LONG).show()
                }
            }
        }
        return true
    }

    /**
     * Floating multi-point autoclicker. Coordinates are screen coordinates and
     * taps are dispatched by GoruAccessibilityService as real Android gestures.
     */
    private fun showFloatingAutoClicker() {
        // Repeated taps on AUTO+ must not create duplicate floating controllers.
        if (floatingAutoClickerOpen) return
        val points = mutableListOf<TaskAction>()
        val markers = mutableListOf<TextView>()
        val root = window.decorView as? ViewGroup ?: return
        floatingAutoClickerOpen = true
        val rootLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(6), dp(5), dp(6))
            background = gradient(intArrayOf(Color.WHITE, Color.rgb(236, 240, 255), Color.rgb(255, 240, 250)), 18)
            elevation = dp(14).toFloat()
        }
        fun control(text: String, color: Int, action: () -> Unit) {
            toolbar.addView(TextView(this).apply {
                this.text = text
                textSize = 23f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                background = GradientDrawable().apply { setColor(color); cornerRadius = dp(12).toFloat().toFloat(); setStroke(dp(1), Color.WHITE) }
                isClickable = true
                contentDescription = text
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(dp(46), dp(48)).apply { bottomMargin = dp(5) })
        }
        var toolbarParams: FrameLayout.LayoutParams? = null
        var restoreButton: TextView? = null
        var controllerHidden = false
        fun makeDraggable(touchView: View, movingView: View, params: FrameLayout.LayoutParams, onClick: (() -> Unit)? = null) {
            var downX = 0f
            var downY = 0f
            var startLeft = 0
            var startTop = 0
            var dragged = false
            touchView.setOnTouchListener { _, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startLeft = params.leftMargin; startTop = params.topMargin
                        dragged = false
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downX).toInt()
                        val dy = (event.rawY - downY).toInt()
                        if (kotlin.math.abs(dx) > dp(4) || kotlin.math.abs(dy) > dp(4)) dragged = true
                        if (dragged) {
                            val maxX = (root.width - movingView.width).coerceAtLeast(0)
                            val maxY = (root.height - movingView.height).coerceAtLeast(0)
                            params.leftMargin = (startLeft + dx).coerceIn(0, maxX)
                            params.topMargin = (startTop + dy).coerceIn(0, maxY)
                            root.updateViewLayout(movingView, params)
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!dragged) onClick?.invoke()
                        true
                    }
                    else -> true
                }
            }
        }
        fun showControllerAgain() {
            controllerHidden = false
            restoreButton?.let { root.removeView(it) }
            restoreButton = null
            toolbar.visibility = View.VISIBLE
            if (!runningTasks.containsKey(0)) markers.forEach { it.visibility = View.VISIBLE }
        }
        fun hideController() {
            controllerHidden = true
            toolbar.visibility = View.GONE
            markers.forEach { it.visibility = View.GONE }
            if (restoreButton != null) return
            val mini = TextView(this).apply {
                text = "↗"
                textSize = 25f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply { setColor(0xEE087ED1.toInt()); cornerRadius = dp(28).toFloat().toFloat() }
                elevation = dp(18).toFloat()
                contentDescription = "Show autoclick controller"
            }
            val miniParams = FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = dp(8); topMargin = dp(120)
            }
            makeDraggable(mini, mini, miniParams) { showControllerAgain() }
            root.addView(mini, miniParams)
            restoreButton = mini
        }
        lateinit var addPoint: () -> Unit
        fun refreshMarkers() {
            markers.forEach { root.removeView(it) }
            markers.clear()
            points.forEachIndexed { index, point ->
                val xy = point.selector.split(",")
                val x = xy.getOrNull(0)?.toFloatOrNull() ?: return@forEachIndexed
                val y = xy.getOrNull(1)?.toFloatOrNull() ?: return@forEachIndexed
                val marker = TextView(this).apply {
                    text = (index + 1).toString()
                    textSize = 10f
                    gravity = Gravity.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(0xFFFF6D00.toInt())
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x332196F3)
                        setStroke(dp(1), 0xFF087ED1.toInt())
                    }
                    elevation = dp(16).toFloat()
                    contentDescription = "Autoclick point ${index + 1}. Tap to set interval"
                    setOnClickListener {
                        val field = EditText(this@MainActivity).apply {
                            inputType = android.text.InputType.TYPE_CLASS_NUMBER
                            setText(point.delayMs.toString())
                            hint = "Milliseconds before next point"
                        }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Point ${index + 1} interval")
                            .setMessage("Delay after this point before the next click (100–60000 ms)")
                            .setView(field)
                            .setNegativeButton("CANCEL", null)
                            .setPositiveButton("SAVE") { _, _ ->
                                point.delayMs = (field.text.toString().toLongOrNull() ?: 1000L).coerceIn(100L, 60000L)
                            }.show()
                    }
                }
                val params = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = (x - rootLocation[0] - dp(12)).toInt().coerceAtLeast(0)
                    topMargin = (y - rootLocation[1] - dp(12)).toInt().coerceAtLeast(0)
                }
                root.addView(marker, params)
                markers.add(marker)
            }
        }
        addPoint = {
            if (points.size >= 100) Toast.makeText(this, "Maximum 100 points", Toast.LENGTH_SHORT).show()
            else pickScreenPoint { x, y ->
                points.add(TaskAction("screen", "${x.toInt()},${y.toInt()}", "", 1000L))
                refreshMarkers()
                Toast.makeText(this, "Point ${points.size} added", Toast.LENGTH_SHORT).show()
            }
        }
        val dragHandle = TextView(this).apply {
            text = "⠿  MOVE"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFFB8C8DF.toInt())
            contentDescription = "Drag to move autoclick controller"
        }
        toolbar.addView(dragHandle, LinearLayout.LayoutParams(dp(46), dp(32)).apply { bottomMargin = dp(4) })
        control("+", 0xFF087ED1.toInt()) { addPoint() }
        control("−", 0xFFB3261E.toInt()) {
            if (points.isEmpty()) {
                Toast.makeText(this, "No point to remove", Toast.LENGTH_SHORT).show()
            } else {
                val removedIndex = points.lastIndex
                points.removeAt(removedIndex)
                refreshMarkers()
                Toast.makeText(this, "Removed point ${removedIndex + 1}", Toast.LENGTH_SHORT).show()
            }
        }
        control("–", 0xFF546E7A.toInt()) { hideController() }
        control("▶", 0xFF087F43.toInt()) {
            if (points.isEmpty()) { Toast.makeText(this, "Add at least one point", Toast.LENGTH_SHORT).show(); return@control }
            if (GoruAccessibilityService.instance == null) {
                AlertDialog.Builder(this).setTitle("Accessibility permission required")
                    .setMessage("Enable GORU WEB Autoclick in Android Accessibility settings.")
                    .setNegativeButton("CANCEL", null)
                    .setPositiveButton("OPEN SETTINGS") { _, _ -> openAccessibilitySettings() }.show()
            } else {
                markers.forEach { it.visibility = View.GONE }
                val task = SavedTask(System.currentTimeMillis(), "Floating autoclick", points.toList(), 1000L)
                replayTask(task)
            }
        }
        control("■", 0xFFB3261E.toInt()) {
            stopTask(0)
            markers.forEach { it.visibility = if (controllerHidden) View.GONE else View.VISIBLE }
        }
        control("L", 0xFF455A64.toInt()) {
            markers.forEach { root.removeView(it) }
            root.removeView(toolbar)
            restoreButton?.let { root.removeView(it) }
            floatingAutoClickerOpen = false
            showClickManager()
        }
        control("S", 0xFF6750A4.toInt()) {
            if (points.isEmpty()) { Toast.makeText(this, "Add points before saving", Toast.LENGTH_SHORT).show(); return@control }
            val name = EditText(this).apply { setSingleLine(true); setText("My autoclick sequence") }
            AlertDialog.Builder(this).setTitle("Save autoclick sequence").setView(name)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("SAVE") { _, _ ->
                    val tasks = savedTasks()
                    tasks.add(SavedTask(System.currentTimeMillis(), name.text.toString().ifBlank { "Autoclick sequence" }, points.toList(), 1000L))
                    saveTasks(tasks)
                    Toast.makeText(this, "Sequence saved globally", Toast.LENGTH_SHORT).show()
                }.show()
        }

        control("E", 0xFF00695C.toInt()) {
            if (points.isEmpty()) { Toast.makeText(this, "Add points before exporting", Toast.LENGTH_SHORT).show(); return@control }
            val actions = JSONArray()
            points.forEach { point ->
                actions.put(JSONObject().put("kind", point.kind).put("selector", point.selector)
                    .put("delayMs", point.delayMs.coerceIn(100L, 60000L)))
            }
            val script = JSONObject().put("format", "GORU_WEB_AUTOCLICK")
                .put("formatVersion", 1).put("name", "GORU WEB autoclick script")
                .put("actions", actions).toString(2)
            exportAutoClickScript(script)
        }
        control("I", 0xFF0277BD.toInt()) {
            importAutoClickScript { imported ->
                points.clear()
                points.addAll(imported)
                refreshMarkers()
                showControllerAgain()
            }
        }
        control("×", 0xFF596273.toInt()) {
            stopTask(0)
            markers.forEach { root.removeView(it) }
            restoreButton?.let { root.removeView(it) }
            root.removeView(toolbar)
            floatingAutoClickerOpen = false
        }
        toolbarParams = FrameLayout.LayoutParams(dp(56), -2, Gravity.LEFT or Gravity.CENTER_VERTICAL).apply {
            leftMargin = dp(2)
        }
        root.addView(toolbar, toolbarParams)
        makeDraggable(dragHandle, toolbar, toolbarParams!!)
        Toast.makeText(this, "Tap + to add points. Tap a numbered point to set its interval.", Toast.LENGTH_LONG).show()
    }

    private fun logicButtonLabel(button: TextView, logic: String) {
        button.text = "MATCH: " + logic
    }

    private fun pickScreenPoint(onPicked: (Float, Float) -> Unit) {
        val overlay = TextView(this).apply {
            text = "TAP THE LOCATION TO ADD IT AS A POINT\n\nTap anywhere on the screen"
            textSize = 18f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(ink); setBackgroundColor(0xEAF1F4FF.toInt())
            isClickable = true; isFocusable = true
        }
        val root = window.decorView as? ViewGroup
        if (root == null) { Toast.makeText(this, "Unable to open point picker", Toast.LENGTH_SHORT).show(); return }
        overlay.setOnTouchListener { _, event ->
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                val x = event.rawX; val y = event.rawY
                root.removeView(overlay); onPicked(x, y); true
            } else true
        }
        root.addView(overlay, ViewGroup.LayoutParams(-1, -1))
    }

private fun openAccessibilitySettings() {
        try {
            startActivity(android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "Open Android Settings > Accessibility and enable GORU WEB Autoclick", Toast.LENGTH_LONG).show()
        }
    }

    private fun replayTask(task: SavedTask) {
        if (task.actions.isEmpty()) { Toast.makeText(this, "This automation has no actions", Toast.LENGTH_SHORT).show(); return }
        if (GoruAccessibilityService.instance == null) {
            AlertDialog.Builder(this).setTitle("Accessibility permission required")
                .setMessage("Enable GORU WEB Autoclick in Android Accessibility settings before running this automation.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("OPEN SETTINGS") { _, _ -> openAccessibilitySettings() }.show()
            return
        }
        runningTasks[0] = task
        runningIndexes[0] = 0
        taskRetries[0] = 0
        Toast.makeText(this, "Running automation: " + task.name, Toast.LENGTH_SHORT).show()
        runTaskStep(0)
    }

    private fun checkTaskConditions(task: SavedTask, callback: (Boolean) -> Unit) {
        val service = GoruAccessibilityService.instance
        if (service == null) { callback(false); return }
        callback(service.matchesVisibleContent(task.textCondition, task.imageCondition, task.logic))
    }

    private fun runTaskStep(taskId: Int) {
        taskCallbacks.remove(taskId)
        val task = runningTasks[taskId] ?: return
        val index = runningIndexes[taskId] ?: 0
        if (index >= task.actions.size) {
            runningIndexes[taskId] = 0
            scheduleTaskStep(taskId, task.intervalMs)
            return
        }
        if (index == 0 && (task.textCondition.isNotBlank() || task.imageCondition.isNotBlank())) {
            checkTaskConditions(task) { matched ->
                if (!runningTasks.containsKey(taskId)) return@checkTaskConditions
                if (matched) performTaskAction(taskId, task, index)
                else scheduleTaskStep(taskId, task.intervalMs)
            }
        } else performTaskAction(taskId, task, index)
    }

    private fun performTaskAction(taskId: Int, task: SavedTask, index: Int) {
        val action = task.actions[index]
        val parts = action.selector.split(",")
        val x = parts.getOrNull(0)?.toFloatOrNull()
        val y = parts.getOrNull(1)?.toFloatOrNull()
        if (x == null || y == null || (action.kind != "screen" && action.kind != "scroll")) {
            stopTask(taskId)
            Toast.makeText(this, "This automation contains an invalid action.", Toast.LENGTH_LONG).show()
            return
        }
        val service = GoruAccessibilityService.instance
        if (service == null) {
            stopTask(taskId)
            AlertDialog.Builder(this).setTitle("Accessibility service is off")
                .setMessage("Enable GORU WEB Autoclick in Android Accessibility settings to continue.")
                .setPositiveButton("OPEN SETTINGS") { _, _ -> openAccessibilitySettings() }
                .setNegativeButton("CANCEL", null).show()
            return
        }
        val accepted = if (action.kind == "scroll") service.swipe(x, y, action.value) { completed ->
            if (!runningTasks.containsKey(taskId)) return@swipe
            if (completed) {
                taskRetries[taskId] = 0
                runningIndexes[taskId] = index + 1
                scheduleTaskStep(taskId, task.intervalMs)
            } else retryTaskStep(taskId, "Android could not complete the scroll action.")
        } else service.tap(x, y) { completed ->
            if (!runningTasks.containsKey(taskId)) return@tap
            if (completed) {
                taskRetries[taskId] = 0
                runningIndexes[taskId] = index + 1
                scheduleTaskStep(taskId, action.delayMs.coerceIn(100L, 60000L))
            } else retryTaskStep(taskId, "Android could not complete the screen tap.")
        }
        if (!accepted) retryTaskStep(taskId, "Android did not accept the accessibility action.")
    }

    private fun retryTaskStep(taskId: Int, message: String) {
        val retries = (taskRetries[taskId] ?: 0) + 1
        taskRetries[taskId] = retries
        if (retries <= 5) scheduleTaskStep(taskId, 500L)
        else {
            stopTask(taskId)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun scheduleTaskStep(tabId: Int, delay: Long) {
        taskCallbacks.remove(tabId)?.let { taskHandler.removeCallbacks(it) }
        val callback = Runnable { runTaskStep(tabId) }
        taskCallbacks[tabId] = callback
        taskHandler.postDelayed(callback, delay)
    }

    private fun stopTask(tabId: Int) {
        runningTasks.remove(tabId)
        runningIndexes.remove(tabId)
        taskRetries.remove(tabId)
        taskCallbacks.remove(tabId)?.let { taskHandler.removeCallbacks(it) }
        Toast.makeText(this, "Automation stopped", Toast.LENGTH_SHORT).show()
    }

    private fun showGoAddressOptions() {
        val currentInput = address.text.toString().trim()
        val options = arrayOf("🌐  Set this address for ALL tabs", "📌  Set this address for THIS tab", "⚙️  Manage default address")
        AlertDialog.Builder(this).setTitle("GO  ·  ADDRESS OPTIONS")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> if (currentInput.isBlank()) Toast.makeText(this, "Enter an address first.", Toast.LENGTH_SHORT).show() else {
                        val target = normalizeAddress(currentInput)
                        saveDefaultAddress(target)
                        tabs.forEach { tab -> tab.url = target; tab.web?.loadUrl(target) }
                        saveTabs()
                        Toast.makeText(this, "Default address applied to all tabs.", Toast.LENGTH_SHORT).show()
                    }
                    1 -> if (currentInput.isBlank()) Toast.makeText(this, "Enter an address first.", Toast.LENGTH_SHORT).show() else {
                        val target = normalizeAddress(currentInput)
                        tabs.firstOrNull { it.id == activeId }?.let { tab -> tab.url = target; tab.web?.loadUrl(target); saveTabs() }
                        Toast.makeText(this, "Address set for this tab.", Toast.LENGTH_SHORT).show()
                    }
                    2 -> showDefaultAddressManager()
                }
            }.setNegativeButton("CANCEL", null).show()
    }

    private fun savedDefaultUrls(): MutableList<String> {
        val prefs = getSharedPreferences("browser_settings", MODE_PRIVATE)
        val raw = prefs.getString("global_default_urls", null)
        val urls = mutableListOf<String>()
        if (!raw.isNullOrBlank()) {
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotBlank() && !urls.contains(value)) urls.add(value)
                }
            } catch (_: Exception) {}
        }
        val legacy = getDefaultAddress()
        if (urls.isEmpty() && !legacy.isNullOrBlank()) urls.add(legacy)
        if (urls.isEmpty()) urls.add("https://www.instagram.com/accounts/login/?mtn")
        return urls
    }

    private fun getDefaultAddress(): String? {
        val prefs = getSharedPreferences("browser_settings", MODE_PRIVATE)
        val urls = prefs.getString("global_default_urls", null)
        if (!urls.isNullOrBlank()) {
            try {
                val array = JSONArray(urls)
                val selected = prefs.getInt("global_default_url_index", 0).coerceIn(0, (array.length() - 1).coerceAtLeast(0))
                if (array.length() > 0) return array.optString(selected).takeIf { it.isNotBlank() }
            } catch (_: Exception) {}
        }
        val saved = prefs.getString("global_default_address", null)
        if (!saved.isNullOrBlank()) return saved
        val legacy = getSharedPreferences("browser", MODE_PRIVATE).getString("global_default_address", null)
        if (!legacy.isNullOrBlank()) {
            prefs.edit().putString("global_default_address", legacy).commit()
            return legacy
        }
        return null
    }

    private fun saveDefaultUrls(urls: List<String>, selectedIndex: Int): Boolean {
        val clean = urls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return false
        val array = JSONArray()
        clean.forEach { array.put(it) }
        val selected = selectedIndex.coerceIn(0, clean.lastIndex)
        val prefs = getSharedPreferences("browser_settings", MODE_PRIVATE)
        val saved = prefs.edit()
            .putString("global_default_urls", array.toString())
            .putInt("global_default_url_index", selected)
            .putString("global_default_address", clean[selected])
            .commit()
        getSharedPreferences("browser", MODE_PRIVATE).edit()
            .putString("global_default_address", clean[selected]).commit()
        return saved && prefs.getString("global_default_urls", null) == array.toString()
    }

    private fun saveDefaultAddress(value: String): Boolean {
        val urls = savedDefaultUrls()
        if (!urls.contains(value)) urls.add(value)
        return saveDefaultUrls(urls, urls.indexOf(value))
    }

    private fun showDefaultAddressManager() {
        val urls = savedDefaultUrls()
        var selectedIndex = getSharedPreferences("browser_settings", MODE_PRIVATE)
            .getInt("global_default_url_index", 0).coerceIn(0, urls.lastIndex)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(list) }
        fun refresh() {
            list.removeAllViews()
            urls.forEachIndexed { index, url ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    background = rounded(if (index == selectedIndex) Color.rgb(226, 239, 255) else pale, 12)
                }
                val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                details.addView(label(if (index == selectedIndex) "✓ DEFAULT  ·  URL ${index + 1}" else "URL ${index + 1}", 11, if (index == selectedIndex) accent else ink, true))
                details.addView(label(url, 12, ink).apply { maxLines = 2; setTextIsSelectable(true) })
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(button("USE", index == selectedIndex) {
                    selectedIndex = index
                    saveDefaultUrls(urls, selectedIndex)
                    refresh()
                    Toast.makeText(this, "Default URL switched.", Toast.LENGTH_SHORT).show()
                }, LinearLayout.LayoutParams(dp(48), dp(38)).apply { leftMargin = dp(3) })
                row.addView(button("EDIT", false) { editDefaultUrl(index, urls, selectedIndex) },
                    LinearLayout.LayoutParams(dp(52), dp(38)).apply { leftMargin = dp(3) })
                row.addView(button("DEL", false) {
                    if (urls.size == 1) {
                        Toast.makeText(this, "Keep at least one default URL.", Toast.LENGTH_SHORT).show()
                    } else {
                        urls.removeAt(index)
                        if (selectedIndex >= urls.size) selectedIndex = urls.lastIndex
                        else if (index < selectedIndex) selectedIndex--
                        saveDefaultUrls(urls, selectedIndex)
                        refresh()
                    }
                }, LinearLayout.LayoutParams(dp(48), dp(38)).apply { leftMargin = dp(3) })
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }
        refresh()
        AlertDialog.Builder(this).setTitle("SAVED DEFAULT URLS")
            .setView(scroll)
            .setPositiveButton("+ ADD URL") { _, _ -> editDefaultUrl(null, urls, selectedIndex) }
            .setNegativeButton("CLOSE", null)
            .setNeutralButton("APPLY TO ALL TABS") { _, _ ->
                val target = urls[selectedIndex]
                saveDefaultUrls(urls, selectedIndex)
                tabs.forEach { tab -> tab.url = target; tab.web?.loadUrl(target) }
                saveTabs()
                Toast.makeText(this, "Selected default URL applied to all tabs.", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun editDefaultUrl(index: Int?, urls: MutableList<String>, selectedIndex: Int) {
        val input = EditText(this).apply {
            setSingleLine(true); hint = "https://example.com"
            if (index != null) setText(urls[index])
            setSelection(text.length); setPadding(dp(14), dp(12), dp(14), dp(12))
            setTextColor(ink)
        }
        AlertDialog.Builder(this).setTitle(if (index == null) "ADD DEFAULT URL" else "EDIT DEFAULT URL")
            .setView(input).setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isBlank()) {
                    Toast.makeText(this, "Enter a URL.", Toast.LENGTH_SHORT).show()
                } else {
                    val value = normalizeAddress(raw)
                    if (index == null) {
                        if (!urls.contains(value)) urls.add(value)
                        saveDefaultUrls(urls, urls.indexOf(value).coerceAtLeast(0))
                    } else {
                        urls[index] = value
                        saveDefaultUrls(urls, selectedIndex)
                    }
                    showDefaultAddressManager()
                }
            }.show()
    }

    private fun normalizeAddress(raw: String): String = when {
        raw.startsWith("https://", true) || raw.startsWith("http://", true) -> raw
        raw.contains(" ") || !raw.contains(".") -> "https://www.google.com/search?q=" + URLEncoder.encode(raw, "UTF-8")
        else -> "https://" + raw
    }
    private fun navigate() {
        val raw = address.text.toString().trim()
        if (raw.isEmpty()) return
        val target = normalizeAddress(raw)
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
            p.putBoolean("js_auto_" + t.id, t.jsAutoRun)
        }
        p.apply()
    }


    // Public community presence and chat. Each installation receives an anonymous Firebase UID.
    private fun initializeLiveCommunity() {
        val local = getSharedPreferences("browser", MODE_PRIVATE)
        liveName = local.getString("community_display_name", "") ?: ""
        deviceId = local.getString("goru_device_id", null) ?: UUID.randomUUID().toString().also { generated ->
            local.edit().putString("goru_device_id", generated).apply()
        }
        val tabLimitRef = liveDatabase.getReference("deviceAccess").child(deviceId).child("tabLimit")
        tabLimitRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                userTabLimit = (snapshot.getValue(Int::class.java) ?: 60).coerceIn(1, 60)
                if (::countLabel.isInitialized) renderTabs()
                if (tabs.size > userTabLimit) Toast.makeText(this@MainActivity, "Administrator changed your tab limit to " + userTabLimit + ". Existing tabs remain open.", Toast.LENGTH_LONG).show()
            }
            override fun onCancelled(error: DatabaseError) {}
        })
        val deviceAccessRef = liveDatabase.getReference("deviceAccess").child(deviceId).child("blocked")
        deviceAccessListener?.let { deviceAccessRef.removeEventListener(it) }
        deviceAccessListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) == true && !accessBlockedDialogShown && !isFinishing) {
                    accessBlockedDialogShown = true
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Access restricted")
                        .setMessage("The administrator has blocked this device from using GORU WEB.")
                        .setCancelable(false)
                        .setPositiveButton("EXIT APP") { _, _ -> finish() }
                        .show()
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        deviceAccessRef.addValueEventListener(deviceAccessListener!!)
        val registryRef = liveDatabase.getReference("deviceRegistry").child(deviceId)
        deviceRegistryListener?.let { registryRef.removeEventListener(it) }
        deviceRegistryListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val remoteName = snapshot.child("displayName").getValue(String::class.java) ?: return
                if (remoteName.isNotBlank() && remoteName != liveName) {
                    liveName = remoteName
                    getSharedPreferences("browser", MODE_PRIVATE).edit()
                        .putString("community_display_name", remoteName).apply()
                    liveUid?.let { uid ->
                        liveDatabase.getReference("users").child(uid).child("displayName").setValue(remoteName)
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        registryRef.addValueEventListener(deviceRegistryListener!!)
        val existingUser = firebaseAuth.currentUser
        if (existingUser != null) {
            liveUid = existingUser.uid
            if (liveName.isBlank()) promptForCommunityName() else {
                attachAnnouncementListener()
                publishCommunityName()
                attachCommunityListeners()
                attachChatNotifications()
                setPresenceOnline()
            }
            listenForConnection()
            return
        }
        firebaseAuth.signInAnonymously()
            .addOnSuccessListener { result ->
                liveUid = result.user?.uid
                if (liveUid.isNullOrBlank()) return@addOnSuccessListener
                if (liveName.isBlank()) promptForCommunityName()
                else {
                    attachAnnouncementListener()
                    publishCommunityName()
                    attachCommunityListeners()
                    attachChatNotifications()
                    setPresenceOnline()
                }
                listenForConnection()
            }
            .addOnFailureListener {
                Toast.makeText(this, "Live Users unavailable. Check your internet and Firebase setup.", Toast.LENGTH_LONG).show()
            }
    }

    private fun promptForCommunityName() {
        val field = EditText(this).apply {
            hint = "Your display name"
            setSingleLine(true)
            setText(liveName)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to GORU WEB")
            .setMessage("Choose a name visible to everyone in Live Users and Live Chat.")
            .setView(field)
            .setCancelable(false)
            .setPositiveButton("CONTINUE", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val chosen = field.text.toString().trim()
                if (chosen.length !in 2..24) {
                    field.error = "Enter 2 to 24 characters"
                    return@setOnClickListener
                }
                liveName = chosen
                getSharedPreferences("browser", MODE_PRIVATE).edit()
                    .putString("community_display_name", chosen).apply()
                dialog.dismiss()
                attachAnnouncementListener()
                publishCommunityName()
                attachCommunityListeners()
                attachChatNotifications()
                setPresenceOnline()
            }
        }
        dialog.show()
    }

    private fun publishCommunityName() {
        val uid = liveUid ?: return
        val registryRef = liveDatabase.getReference("deviceRegistry").child(deviceId)
        registryRef.get().addOnSuccessListener { registered ->
            val adminName = registered.child("displayName").getValue(String::class.java)
            if (!adminName.isNullOrBlank() && adminName != liveName) {
                liveName = adminName
                getSharedPreferences("browser", MODE_PRIVATE).edit()
                    .putString("community_display_name", adminName).apply()
            }
            registryRef.updateChildren(
                mapOf(
                    "displayName" to liveName,
                    "authUid" to uid,
                    "updatedAt" to ServerValue.TIMESTAMP
                )
            ).addOnSuccessListener {
                liveDatabase.getReference("users").child(uid).child("displayName").setValue(liveName)
            }
        }
    }

    private fun listenForConnection() {
        val ref = liveDatabase.getReference(".info/connected")
        connectedListener?.let { ref.removeEventListener(it) }
        connectedListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) == true && liveUid != null && liveName.isNotBlank()) {
                    val userRef = liveDatabase.getReference("users").child(liveUid!!)
                    userRef.onDisconnect().updateChildren(
                        mapOf("online" to false, "lastOnline" to ServerValue.TIMESTAMP)
                    )
                    setPresenceOnline()
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(connectedListener!!)
    }

    private fun setPresenceOnline() {
        val uid = liveUid ?: return
        if (liveName.isBlank()) return
        val userRef = liveDatabase.getReference("users").child(uid)
        liveDatabase.getReference("deviceAccess").child(deviceId).child("blocked").get()
            .addOnSuccessListener { accessSnapshot ->
                if (accessSnapshot.getValue(Boolean::class.java) == true) {
                    userRef.removeValue()
                    if (!accessBlockedDialogShown && !isFinishing) {
                        accessBlockedDialogShown = true
                        AlertDialog.Builder(this)
                            .setTitle("Access restricted")
                            .setMessage("The administrator has blocked this device from using GORU WEB.")
                            .setCancelable(false)
                            .setPositiveButton("EXIT APP") { _, _ -> finish() }
                            .show()
                    }
                    return@addOnSuccessListener
                }
                liveDatabase.getReference("deviceRegistry").child(deviceId).updateChildren(
                    mapOf("displayName" to liveName, "authUid" to uid, "updatedAt" to ServerValue.TIMESTAMP)
                )
                liveDatabase.getReference("bannedUsers").child(uid).get()
                    .addOnSuccessListener { banSnapshot ->
                        if (banSnapshot.getValue(Boolean::class.java) == true) {
                            userRef.removeValue()
                            return@addOnSuccessListener
                        }
                        userRef.updateChildren(
                            mapOf(
                                "displayName" to liveName,
                                "online" to true,
                                "onlineSince" to ServerValue.TIMESTAMP
                            )
                        )
                    }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Could not verify device access. Check Firebase rules and internet.", Toast.LENGTH_LONG).show()
            }
    }

    private fun setPresenceOffline() {
        val uid = liveUid ?: return
        liveDatabase.getReference("users").child(uid).updateChildren(
            mapOf("online" to false, "lastOnline" to ServerValue.TIMESTAMP)
        )
    }

    private fun attachCommunityListeners() {
        if (liveUsersListener == null) {
            liveUsersListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (liveChatDialog?.isShowing == true) refreshLiveUsersDialog()
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            liveDatabase.getReference("users").addValueEventListener(liveUsersListener!!)
        }
    }

    private var chatCleanupInProgress = false

    // Keep Firebase chat storage bounded to the newest 80 messages.
    // Runs when the community initializes and after a message is sent.
    private fun trimChatToLatest80() {
        if (chatCleanupInProgress || liveUid == null) return
        chatCleanupInProgress = true
        val chatRef = liveDatabase.getReference("chat")
        chatRef.orderByChild("createdAt").limitToLast(81).get()
            .addOnSuccessListener { recent ->
                if (recent.childrenCount <= 80L) {
                    chatCleanupInProgress = false
                    return@addOnSuccessListener
                }
                val oldestKeptBoundary = recent.children.firstOrNull()
                    ?.child("createdAt")?.getValue(Long::class.java)
                if (oldestKeptBoundary == null) {
                    chatCleanupInProgress = false
                    return@addOnSuccessListener
                }
                // Remove every message at or before the oldest item in the
                // 81-message window. Normally this removes all excess history
                // in one batch rather than repeatedly downloading the chat.
                chatRef.orderByChild("createdAt").endAt(oldestKeptBoundary.toDouble()).get()
                    .addOnSuccessListener { oldMessages ->
                        val removals = HashMap<String, Any?>()
                        oldMessages.children.forEach { message ->
                            message.key?.let { removals[it] = null }
                        }
                        if (removals.isEmpty()) {
                            chatCleanupInProgress = false
                        } else {
                            chatRef.updateChildren(removals)
                                .addOnCompleteListener { chatCleanupInProgress = false }
                        }
                    }
                    .addOnFailureListener { chatCleanupInProgress = false }
            }
            .addOnFailureListener { chatCleanupInProgress = false }
    }

    private fun attachChatNotifications() {
        trimChatToLatest80()
        if (notificationChatListener != null) return
        val query = liveDatabase.getReference("chat").limitToLast(1)
        query.get().addOnSuccessListener { initial ->
            val previousKey = initial.children.lastOrNull()?.key
            notificationChatListener = object : ChildEventListener {
                override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                    if (snapshot.key == previousKey) return
                    if (snapshot.child("senderUid").getValue(String::class.java) == liveUid) return
                    val sender = snapshot.child("senderName").getValue(String::class.java) ?: "User"
                    val message = snapshot.child("text").getValue(String::class.java) ?: return
                    showIncomingChatPopup(sender, message)
                }
                override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
                override fun onChildRemoved(snapshot: DataSnapshot) {}
                override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
                override fun onCancelled(error: DatabaseError) {}
            }
            query.addChildEventListener(notificationChatListener!!)
        }
    }

    private fun showLiveUsers() {
        if (liveUid == null) {
            Toast.makeText(this, "Connecting to Live Users…", Toast.LENGTH_SHORT).show()
            initializeLiveCommunity()
            return
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Live Users")
            .setView(ScrollView(this).apply { addView(content) })
            .setNeutralButton("OPEN CHAT", null)
            .setPositiveButton("CLOSE", null)
            .create()
        liveChatMessages = list
        liveChatDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { showPublicChat() }
            refreshLiveUsersDialog()
        }
        dialog.show()
        refreshLiveUsersDialog()
    }

    private fun refreshLiveUsersDialog() {
        val list = liveChatMessages ?: return
        if (liveChatDialog?.isShowing != true) return
        liveDatabase.getReference("users").get()
            .addOnSuccessListener { snapshot ->
                if (liveChatDialog?.isShowing != true) return@addOnSuccessListener
                list.removeAllViews()
                val users = snapshot.children.mapNotNull { child ->
                    val name = child.child("displayName").getValue(String::class.java) ?: return@mapNotNull null
                    val online = child.child("online").getValue(Boolean::class.java) ?: false
                    val since = child.child("onlineSince").getValue(Long::class.java) ?: 0L
                    val last = child.child("lastOnline").getValue(Long::class.java) ?: 0L
                    Triple(name, online, if (online) since else last)
                }.sortedWith(compareByDescending<Triple<String, Boolean, Long>> { it.second }.thenBy { it.first.lowercase() })
                if (users.isEmpty()) list.addView(label("No users yet.", 14, muted))
                users.forEach { (name, online, stamp) ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                    }
                    val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                    top.addView(label(name, 15, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
                    top.addView(label(if (online) "● ONLINE" else "● OFFLINE", 11, if (online) Color.rgb(28, 150, 85) else muted, true))
                    row.addView(top)
                    val timeText = if (online) "Online since" else "Last online"
                    val time = if (stamp > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(stamp)) else "just now"
                    row.addView(label("$timeText: $time", 11, muted))
                    list.addView(row)
                    list.addView(View(this).apply { setBackgroundColor(Color.rgb(232, 235, 243)) }, LinearLayout.LayoutParams(-1, dp(1)))
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Could not load users. Check database rules.", Toast.LENGTH_LONG).show()
            }
    }


    // Shared-password Admin Panel. This is a client-side convenience gate only.
    private fun showAdminPasswordPrompt() {
        val emailField = EditText(this).apply {
            hint = "Admin email"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText("gp0501304@gmail.com")
        }
        val passwordField = EditText(this).apply {
            hint = "Admin password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(emailField)
            addView(passwordField)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("GORU WEB Admin Login")
            .setMessage("Sign in with the verified administrator Firebase account.")
            .setView(fields)
            .setNegativeButton("CANCEL", null)
            .setNeutralButton("RESEND VERIFICATION", null)
            .setPositiveButton("LOGIN", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val email = emailField.text.toString().trim()
                val password = passwordField.text.toString()
                if (!email.equals("gp0501304@gmail.com", ignoreCase = true)) {
                    emailField.error = "This email is not authorised"
                    return@setOnClickListener
                }
                if (password.isBlank()) {
                    passwordField.error = "Enter your password to resend verification"
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
                firebaseAuth.signInWithEmailAndPassword(email, password)
                    .addOnSuccessListener { result ->
                        val user = result.user
                        if (user == null || !user.email.equals("gp0501304@gmail.com", ignoreCase = true)) {
                            firebaseAuth.signOut()
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                            Toast.makeText(this, "This Firebase account is not authorised.", Toast.LENGTH_LONG).show()
                            return@addOnSuccessListener
                        }
                        user.reload().addOnSuccessListener {
                            val current = firebaseAuth.currentUser
                            if (current?.isEmailVerified == true) {
                                firebaseAuth.signOut()
                                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                                Toast.makeText(this, "Admin email is already verified. Tap LOGIN.", Toast.LENGTH_LONG).show()
                            } else {
                                current?.sendEmailVerification()
                                    ?.addOnSuccessListener {
                                        firebaseAuth.signOut()
                                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                                        Toast.makeText(this, "Verification email sent. Check Inbox and Spam.", Toast.LENGTH_LONG).show()
                                    }
                                    ?.addOnFailureListener { error ->
                                        firebaseAuth.signOut()
                                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                                        Toast.makeText(this, "Could not send verification email: ${error.localizedMessage ?: "Try again."}", Toast.LENGTH_LONG).show()
                                    } ?: run {
                                        firebaseAuth.signOut()
                                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                                        Toast.makeText(this, "Could not access the admin account. Try again.", Toast.LENGTH_LONG).show()
                                    }
                            }
                        }.addOnFailureListener { error ->
                            firebaseAuth.signOut()
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                            Toast.makeText(this, "Could not refresh account: ${error.localizedMessage ?: "Try again."}", Toast.LENGTH_LONG).show()
                        }
                    }
                    .addOnFailureListener { error ->
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                        passwordField.error = error.localizedMessage ?: "Admin login failed"
                    }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val email = emailField.text.toString().trim()
                val password = passwordField.text.toString()
                if (!email.equals("gp0501304@gmail.com", ignoreCase = true)) {
                    emailField.error = "This email is not authorised"
                    return@setOnClickListener
                }
                if (password.isBlank()) {
                    passwordField.error = "Enter your password"
                    return@setOnClickListener
                }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                firebaseAuth.signInWithEmailAndPassword(email, password)
                    .addOnSuccessListener { result ->
                        val signedInUser = result.user
                        if (signedInUser == null) {
                            firebaseAuth.signOut()
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            Toast.makeText(this, "Could not verify the administrator account. Please try again.", Toast.LENGTH_LONG).show()
                            return@addOnSuccessListener
                        }
                        // Refresh the Firebase profile so a recently verified email is not rejected
                        // because the local FirebaseUser object still has stale verification state.
                        signedInUser.reload()
                            .addOnSuccessListener {
                                val refreshedUser = firebaseAuth.currentUser
                                val authorised = refreshedUser?.email.equals("gp0501304@gmail.com", ignoreCase = true)
                                val verified = refreshedUser?.isEmailVerified == true
                                if (authorised && verified) {
                                    dialog.dismiss()
                                    showAdminPanel()
                                } else {
                                    firebaseAuth.signOut()
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    val message = if (!authorised) {
                                        "This Firebase account is not authorised for admin access."
                                    } else {
                                        "Admin email is not verified yet. Verify it in Firebase Authentication, then sign in again."
                                    }
                                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                                }
                            }
                            .addOnFailureListener { error ->
                                firebaseAuth.signOut()
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                Toast.makeText(this, "Could not refresh admin verification: ${error.localizedMessage ?: "Please try again."}", Toast.LENGTH_LONG).show()
                            }
                    }
                    .addOnFailureListener { error ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        passwordField.error = error.localizedMessage ?: "Admin login failed"
                    }
            }
        }
        dialog.show()
    }

    private fun showAdminPanel() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            setBackgroundColor(pale)
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(28, 39, 76), Color.rgb(103, 78, 230), Color.rgb(31, 155, 190))
            ).apply { cornerRadius = dp(20).toFloat() }
        }
        hero.addView(label("GORU WEB  •  CONTROL CENTRE", 11, Color.WHITE, true))
        hero.addView(label("Welcome, Administrator", 21, Color.WHITE, true).apply { setPadding(0, dp(6), 0, dp(4)) })
        hero.addView(label("Manage client access, community and app announcements.", 12, Color.rgb(235, 239, 255)))
        content.addView(hero)
        val status = label("Loading admin controls…", 12, muted).apply {
            setPadding(dp(4), dp(10), dp(4), dp(8))
        }
        content.addView(status)
        val announcementCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = rounded(Color.WHITE, 18)
        }
        announcementCard.addView(label("📢  APP ANNOUNCEMENT", 14, ink, true))
        announcementCard.addView(label("Publish an update banner that clients can close or copy.", 11, muted).apply {
            setPadding(0, dp(4), 0, dp(10))
        })
        val announcementStatus = label("Loading announcement…", 12, muted)
        announcementCard.addView(announcementStatus)
        val announcementActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        announcementCard.addView(announcementActions)
        content.addView(announcementCard)
        content.addView(label("CLIENT DEVICES", 14, ink, true).apply {
            setPadding(0, dp(16), 0, dp(6))
        })
        content.addView(label("Choose a client to send a private popup. Locked popups stay on screen until you unlock them.", 11, muted).apply {
            setPadding(0, 0, 0, dp(8))
        })
        val devicesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(devicesBox)
        val usersHeading = label("CHAT USERS", 14, ink, true)
        content.addView(usersHeading)
        val usersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(usersBox)
        content.addView(label("BANNED USERS", 14, ink, true).apply {
            setPadding(0, dp(12), 0, dp(4))
        })
        val bannedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(bannedBox)
        content.addView(label("CHAT MESSAGES", 14, ink, true).apply {
            setPadding(0, dp(12), 0, dp(4))
        })
        val messagesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(messagesBox)
        val scroll = ScrollView(this).apply { addView(content) }
        val dialog = AlertDialog.Builder(this)
            .setView(scroll)
            .setPositiveButton("LOG OUT", null)
            .setNeutralButton("REFRESH", null)
            .create()
        fun loadAnnouncementAdmin() {
            val ref = liveDatabase.getReference("announcements/current")
            ref.get().addOnSuccessListener { snapshot ->
                if (!dialog.isShowing) return@addOnSuccessListener
                val title = snapshot.child("title").getValue(String::class.java).orEmpty()
                val message = snapshot.child("message").getValue(String::class.java).orEmpty()
                val enabled = snapshot.child("enabled").getValue(Boolean::class.java) == true
                announcementStatus.text = if (title.isBlank()) {
                    "No announcement has been published yet."
                } else {
                    "${if (enabled) "● LIVE" else "○ LOCKED"}  $title\n${message.take(150)}${if (message.length > 150) "…" else ""}"
                }
                announcementActions.removeAllViews()
                announcementActions.addView(button("EDIT / PUBLISH", true) {
                    val editor = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(8), dp(4), dp(8), 0)
                    }
                    val titleInput = EditText(this@MainActivity).apply { hint = "Announcement title"; setSingleLine(true); setText(title) }
                    val messageInput = EditText(this@MainActivity).apply {
                        hint = "Write update details or new features…"
                        minLines = 4
                        gravity = Gravity.TOP
                        setText(message)
                    }
                    editor.addView(titleInput)
                    editor.addView(messageInput)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Create app announcement")
                        .setMessage("This message appears when clients open GORU WEB.")
                        .setView(editor)
                        .setNegativeButton("CANCEL", null)
                        .setPositiveButton("PUBLISH") { _, _ ->
                            val newTitle = titleInput.text.toString().trim()
                            val newMessage = messageInput.text.toString().trim()
                            if (newTitle.isBlank() || newTitle.length > 80 || newMessage.isBlank() || newMessage.length > 2000) {
                                Toast.makeText(this@MainActivity, "Enter a title (max 80) and details (max 2000 characters).", Toast.LENGTH_LONG).show()
                            } else {
                                ref.updateChildren(mapOf(
                                    "title" to newTitle,
                                    "message" to newMessage,
                                    "enabled" to (if (snapshot.exists()) enabled else true),
                                    "updatedAt" to ServerValue.TIMESTAMP
                                )).addOnSuccessListener {
                                    Toast.makeText(this@MainActivity, "Announcement saved.", Toast.LENGTH_SHORT).show()
                                    loadAnnouncementAdmin()
                                }.addOnFailureListener {
                                    Toast.makeText(this@MainActivity, "Could not save announcement. Check Firebase database rules.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }.show()
                }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) })
                announcementActions.addView(button(if (enabled) "ANNOUNCEMENT ON" else "ANNOUNCEMENT OFF", enabled) {
                    if (title.isBlank() || message.isBlank()) {
                        Toast.makeText(this@MainActivity, "Publish an announcement first.", Toast.LENGTH_SHORT).show()
                    } else {
                        ref.child("enabled").setValue(!enabled)
                            .addOnSuccessListener { Toast.makeText(this@MainActivity, if (enabled) "Announcements turned off." else "Announcements turned on.", Toast.LENGTH_SHORT).show(); loadAnnouncementAdmin() }
                            .addOnFailureListener { Toast.makeText(this@MainActivity, "Could not change announcement status. Check Firebase rules.", Toast.LENGTH_LONG).show() }
                    }
                }, LinearLayout.LayoutParams(0, dp(40), 1f))
            }.addOnFailureListener {
                announcementStatus.text = "Could not load announcement. Check Firebase rules."
            }
        }

        fun loadAdminData() {
            status.text = "Refreshing…"
            loadAnnouncementAdmin()
            devicesBox.removeAllViews()
            usersBox.removeAllViews()
            messagesBox.removeAllViews()
            liveDatabase.getReference("deviceRegistry").get()
                .addOnSuccessListener { devices ->
                    if (!dialog.isShowing) return@addOnSuccessListener
                    devicesBox.removeAllViews()
                    if (!devices.hasChildren()) devicesBox.addView(label("No registered devices yet.", 12, muted))
                    devices.children.forEach { device ->
                        val id = device.key ?: return@forEach
                        val currentName = device.child("displayName").getValue(String::class.java) ?: "Unnamed"
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(6), dp(7), dp(6), dp(7))
                        }
                        row.addView(label("$currentName  ·  $id", 12, ink, true))
                        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                        actions.addView(button("TAB LIMIT", true) {
                            val limitRef = liveDatabase.getReference("deviceAccess").child(id).child("tabLimit")
                            limitRef.get().addOnSuccessListener { snap ->
                                val input = EditText(this@MainActivity).apply {
                                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                                    setText(((snap.getValue(Int::class.java) ?: 60).coerceIn(1, 60)).toString())
                                }
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("TAB LIMIT · " + currentName)
                                    .setMessage("Set this device's tab limit from 1 to 60.")
                                    .setView(input)
                                    .setNegativeButton("CANCEL", null)
                                    .setPositiveButton("SAVE") { _, _ ->
                                        val limit = input.text.toString().toIntOrNull()
                                        if (limit == null || limit !in 1..60) {
                                            Toast.makeText(this@MainActivity, "Enter a number from 1 to 60.", Toast.LENGTH_LONG).show()
                                        } else {
                                            limitRef.setValue(limit)
                                                .addOnSuccessListener { Toast.makeText(this@MainActivity, "Tab limit saved: " + limit, Toast.LENGTH_SHORT).show(); loadAdminData() }
                                                .addOnFailureListener { Toast.makeText(this@MainActivity, "Could not save tab limit. Check Firebase rules.", Toast.LENGTH_LONG).show() }
                                        }
                                    }.show()
                            }.addOnFailureListener { Toast.makeText(this@MainActivity, "Could not read tab limit.", Toast.LENGTH_LONG).show() }
                        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(5) })
                        actions.addView(button("SEND POPUP", true) {
                            showClientPopupEditor(id, currentName) { loadAdminData() }
                        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(5) })
                        val clientPopupRef = liveDatabase.getReference("announcements/clients").child(id)
                        clientPopupRef.get().addOnSuccessListener { popupSnapshot ->
                            if (!dialog.isShowing) return@addOnSuccessListener
                            val popupEnabled = popupSnapshot.child("enabled").getValue(Boolean::class.java) == true
                            val popupLocked = popupSnapshot.child("locked").getValue(Boolean::class.java) == true
                            if (popupEnabled) actions.addView(button(if (popupLocked) "UNLOCK POPUP" else "LOCK POPUP", !popupLocked) {
                                clientPopupRef.child("locked").setValue(!popupLocked)
                                    .addOnSuccessListener { Toast.makeText(this@MainActivity, if (popupLocked) "Client popup unlocked." else "Client popup locked.", Toast.LENGTH_SHORT).show(); loadAdminData() }
                                    .addOnFailureListener { Toast.makeText(this@MainActivity, "Popup update failed. Check Firebase rules.", Toast.LENGTH_LONG).show() }
                            }, LinearLayout.LayoutParams(0, dp(38), 1f))
                        }
                        actions.addView(button("RENAME", false) {
                            val input = EditText(this@MainActivity).apply { setSingleLine(true); setText(currentName) }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Change client name")
                                .setView(input)
                                .setNegativeButton("CANCEL", null)
                                .setPositiveButton("SAVE") { _, _ ->
                                    val newName = input.text.toString().trim()
                                    if (newName.length !in 2..24) {
                                        Toast.makeText(this@MainActivity, "Name must be 2–24 characters.", Toast.LENGTH_LONG).show()
                                    } else {
                                        liveDatabase.getReference("deviceRegistry").child(id).child("displayName").setValue(newName)
                                            .addOnSuccessListener { Toast.makeText(this@MainActivity, "Client name updated.", Toast.LENGTH_SHORT).show(); loadAdminData() }
                                            .addOnFailureListener { Toast.makeText(this@MainActivity, "Rename failed. Check admin database rules.", Toast.LENGTH_LONG).show() }
                                    }
                                }.show()
                        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(5) })
                        val accessRef = liveDatabase.getReference("deviceAccess").child(id).child("blocked")
                        accessRef.get().addOnSuccessListener { blockedSnapshot ->
                            if (!dialog.isShowing) return@addOnSuccessListener
                            val blocked = blockedSnapshot.getValue(Boolean::class.java) == true
                            actions.addView(button(if (blocked) "UNBLOCK" else "BLOCK", !blocked) {
                                accessRef.setValue(!blocked)
                                    .addOnSuccessListener { Toast.makeText(this@MainActivity, if (blocked) "Device unblocked." else "Device blocked.", Toast.LENGTH_SHORT).show(); loadAdminData() }
                                    .addOnFailureListener { Toast.makeText(this@MainActivity, "Access update failed. Check admin database rules.", Toast.LENGTH_LONG).show() }
                            }, LinearLayout.LayoutParams(0, dp(38), 1f))
                        }
                        row.addView(actions)
                        devicesBox.addView(row)
                        devicesBox.addView(View(this).apply { setBackgroundColor(Color.LTGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
                    }
                }
                .addOnFailureListener { status.text = "Could not load device registry. Check Firebase rules." }
            liveDatabase.getReference("users").get().addOnSuccessListener { users ->
                if (!dialog.isShowing) return@addOnSuccessListener
                usersBox.removeAllViews()
                if (!users.hasChildren()) usersBox.addView(label("No chat users found.", 12, muted))
                users.children.forEach { user ->
                    val uid = user.key ?: return@forEach
                    val name = user.child("displayName").getValue(String::class.java) ?: "Unknown"
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(6), dp(7), dp(6), dp(7))
                    }
                    row.addView(label("$name  ·  $uid", 12, ink, true))
                    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    val banRef = liveDatabase.getReference("bannedUsers").child(uid)
                    banRef.get().addOnSuccessListener { banned ->
                        if (!dialog.isShowing) return@addOnSuccessListener
                        val isBanned = banned.getValue(Boolean::class.java) == true
                        actions.addView(button(if (isBanned) "UNBAN" else "BAN", !isBanned) {
                            if (isBanned) banRef.removeValue()
                            else banRef.setValue(true)
                            Toast.makeText(this, if (isBanned) "User unbanned" else "User banned from chat", Toast.LENGTH_SHORT).show()
                            loadAdminData()
                        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(5) })
                        actions.addView(button("REMOVE USER", false) {
                            AlertDialog.Builder(this@MainActivity)
                                .setMessage("Remove $name from the Live Users list and block chat messages from this account?")
                                .setNegativeButton("CANCEL", null)
                                .setPositiveButton("REMOVE") { _, _ ->
                                    status.text = "Removing user…"
                                    banRef.setValue(true)
                                        .addOnSuccessListener {
                                            liveDatabase.getReference("users").child(uid).removeValue()
                                                .addOnSuccessListener {
                                                    Toast.makeText(this@MainActivity, "User removed and blocked", Toast.LENGTH_SHORT).show()
                                                    loadAdminData()
                                                }
                                                .addOnFailureListener {
                                                    status.text = "Ban saved, but presence removal failed. Check Firebase rules."
                                                }
                                        }
                                        .addOnFailureListener {
                                            status.text = "Could not block user. Check bannedUsers database rules."
                                        }
                                }.show()
                        }, LinearLayout.LayoutParams(0, dp(38), 1f))
                    }
                    row.addView(actions)
                    usersBox.addView(row)
                    usersBox.addView(View(this).apply { setBackgroundColor(Color.LTGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
                }
                status.text = "Admin controls loaded. Destructive actions are enabled."
            }.addOnFailureListener {
                status.text = "Could not load users. Check Firebase database rules."
            }
            liveDatabase.getReference("bannedUsers").get()
                .addOnSuccessListener { bannedSnapshot ->
                    if (!dialog.isShowing) return@addOnSuccessListener
                    bannedBox.removeAllViews()
                    val bannedEntries = bannedSnapshot.children.filter {
                        it.getValue(Boolean::class.java) == true
                    }
                    if (bannedEntries.isEmpty()) {
                        bannedBox.addView(label("No banned users.", 12, muted))
                    } else {
                        bannedEntries.forEach { bannedUser ->
                            val bannedUid = bannedUser.key ?: return@forEach
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(6), dp(6), dp(6), dp(6))
                            }
                            row.addView(label(bannedUid, 11, ink), LinearLayout.LayoutParams(0, -2, 1f))
                            row.addView(button("UNBAN", true) {
                                AlertDialog.Builder(this@MainActivity)
                                    .setMessage("Unban this user? They will be allowed to send chat messages again.")
                                    .setNegativeButton("CANCEL", null)
                                    .setPositiveButton("UNBAN") { _, _ ->
                                        liveDatabase.getReference("bannedUsers").child(bannedUid).removeValue()
                                            .addOnSuccessListener {
                                                Toast.makeText(this@MainActivity, "User unbanned", Toast.LENGTH_SHORT).show()
                                                loadAdminData()
                                            }
                                            .addOnFailureListener {
                                                Toast.makeText(this@MainActivity, "Unban failed. Check Firebase rules.", Toast.LENGTH_LONG).show()
                                            }
                                    }.show()
                            }, LinearLayout.LayoutParams(dp(84), dp(36)))
                            bannedBox.addView(row)
                        }
                    }
                }
                .addOnFailureListener {
                    bannedBox.addView(label("Could not load banned users. Check Firebase rules.", 12, muted))
                }
            liveDatabase.getReference("chat").orderByChild("createdAt").limitToLast(100).get()
                .addOnSuccessListener { messages ->
                    if (!dialog.isShowing) return@addOnSuccessListener
                    messagesBox.removeAllViews()
                    if (!messages.hasChildren()) messagesBox.addView(label("No messages found.", 12, muted))
                    messages.children.toList().asReversed().forEach { message ->
                        val messageId = message.key ?: return@forEach
                        val sender = message.child("senderName").getValue(String::class.java) ?: "User"
                        val body = message.child("text").getValue(String::class.java) ?: ""
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(4), dp(6), dp(4), dp(6))
                        }
                        row.addView(label("$sender: $body", 12, ink), LinearLayout.LayoutParams(0, -2, 1f))
                        row.addView(button("DELETE", false) {
                            AlertDialog.Builder(this@MainActivity)
                                .setMessage("Permanently delete this chat message?")
                                .setNegativeButton("CANCEL", null)
                                .setPositiveButton("DELETE") { _, _ ->
                                    liveDatabase.getReference("chat").child(messageId).removeValue()
                                        .addOnSuccessListener { Toast.makeText(this@MainActivity, "Message deleted", Toast.LENGTH_SHORT).show(); loadAdminData() }
                                        .addOnFailureListener { Toast.makeText(this@MainActivity, "Delete failed. Check database rules.", Toast.LENGTH_LONG).show() }
                                }.show()
                        }, LinearLayout.LayoutParams(dp(76), dp(36)))
                        messagesBox.addView(row)
                    }
                }.addOnFailureListener {
                    messagesBox.addView(label("Could not load chat messages. Check database rules.", 12, muted))
                }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { loadAdminData() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                firebaseAuth.signOut()
                firebaseAuth.signInAnonymously()
                    .addOnSuccessListener { result ->
                        liveUid = result.user?.uid
                        if (liveUid != null) {
                            publishCommunityName()
                            attachCommunityListeners()
                            attachChatNotifications()
                            setPresenceOnline()
                            listenForConnection()
                        }
                    }
                    .addOnFailureListener {
                        Toast.makeText(this, "Could not restore client session. Reopen the app.", Toast.LENGTH_LONG).show()
                    }
            }
            loadAdminData()
        }
        dialog.show()
    }


    // Admin-managed announcement shown once per app launch to every client.
    private fun attachAnnouncementListener() {
        val ref = liveDatabase.getReference("announcements/current")
        announcementListener?.let { ref.removeEventListener(it) }
        announcementListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (announcementDialogShownThisLaunch || isFinishing || liveName.isBlank()) return
                val enabled = snapshot.child("enabled").getValue(Boolean::class.java) == true
                val title = snapshot.child("title").getValue(String::class.java)?.trim().orEmpty()
                val message = snapshot.child("message").getValue(String::class.java)?.trim().orEmpty()
                if (enabled && title.isNotBlank() && message.isNotBlank()) showAnnouncementBanner(title, message)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(announcementListener!!)

        val personalRef = liveDatabase.getReference("announcements/clients").child(deviceId)
        clientPopupListener?.let { personalRef.removeEventListener(it) }
        clientPopupListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (isFinishing || liveName.isBlank()) return
                val enabled = snapshot.child("enabled").getValue(Boolean::class.java) == true
                val title = snapshot.child("title").getValue(String::class.java)?.trim().orEmpty()
                val message = snapshot.child("message").getValue(String::class.java)?.trim().orEmpty()
                val locked = snapshot.child("locked").getValue(Boolean::class.java) == true
                val stamp = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
                if (!enabled || title.isBlank() || message.isBlank()) {
                    clientPopupDialog?.dismiss()
                    clientPopupDialog = null
                    clientPopupUpdatedAt = 0L
                    return
                }
                if (stamp != clientPopupUpdatedAt || locked != clientPopupLocked || clientPopupDialog?.isShowing != true) {
                    clientPopupUpdatedAt = stamp
                    showRemoteClientPopup(title, message, locked)
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        personalRef.addValueEventListener(clientPopupListener!!)
    }

    private fun showClientPopupEditor(deviceKey: String, clientName: String, onSaved: () -> Unit) {
        val editor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), 0)
        }
        val titleInput = EditText(this).apply { hint = "Popup title"; setSingleLine(true) }
        val messageInput = EditText(this).apply {
            hint = "Message for $clientName"
            minLines = 4
            gravity = Gravity.TOP
        }
        editor.addView(titleInput)
        editor.addView(messageInput)
        AlertDialog.Builder(this)
            .setTitle("Send private popup")
            .setMessage("This message will appear on $clientName's screen. It starts locked and cannot be closed until you unlock it.")
            .setView(editor)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SEND POPUP") { _, _ ->
                val title = titleInput.text.toString().trim()
                val message = messageInput.text.toString().trim()
                if (title.isBlank() || title.length > 80 || message.isBlank() || message.length > 2000) {
                    Toast.makeText(this, "Enter a title (max 80) and message (max 2000 characters).", Toast.LENGTH_LONG).show()
                } else {
                    liveDatabase.getReference("announcements/clients").child(deviceKey).setValue(
                        mapOf(
                            "title" to title,
                            "message" to message,
                            "enabled" to true,
                            "locked" to true,
                            "updatedAt" to ServerValue.TIMESTAMP
                        )
                    ).addOnSuccessListener {
                        Toast.makeText(this, "Popup sent to $clientName.", Toast.LENGTH_SHORT).show()
                        onSaved()
                    }.addOnFailureListener {
                        Toast.makeText(this, "Could not send popup. Check Firebase database rules.", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun showRemoteClientPopup(titleText: String, messageText: String, locked: Boolean) {
        clientPopupDialog?.dismiss()
        clientPopupLocked = locked
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = rounded(Color.WHITE, 22)
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(84, 57, 210), Color.rgb(20, 153, 190))
            ).apply { cornerRadius = dp(17).toFloat() }
        }
        hero.addView(label("🔔  MESSAGE FROM GORU WEB ADMIN", 10, Color.WHITE, true))
        hero.addView(label(titleText, 20, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) })
        panel.addView(hero)
        panel.addView(label(messageText, 15, ink).apply {
            setPadding(dp(4), dp(16), dp(4), dp(12))
            setTextIsSelectable(true)
        })
        if (locked) panel.addView(label("🔒  Locked by administrator. Waiting for unlock.", 11, Color.rgb(190, 65, 65), true))
        val builder = AlertDialog.Builder(this).setView(panel).setCancelable(!locked)
        if (!locked) builder.setPositiveButton("CLOSE", null)
        builder.setNeutralButton("COPY DETAILS", null)
        val popup = builder.create()
        popup.setCancelable(!locked)
        popup.setCanceledOnTouchOutside(!locked)
        popup.setOnShowListener {
            popup.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
                setTextColor(accent)
                setOnClickListener {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(titleText, "$titleText\n\n$messageText"))
                    Toast.makeText(this@MainActivity, "Popup details copied.", Toast.LENGTH_SHORT).show()
                }
            }
            popup.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(muted)
            popup.window?.setBackgroundDrawableResource(android.R.color.transparent)
            popup.window?.setLayout((resources.displayMetrics.widthPixels - dp(28)).toInt(), -2)
        }
        clientPopupDialog = popup
        popup.show()
        popup.window?.setBackgroundDrawableResource(android.R.color.transparent)
        popup.window?.setLayout((resources.displayMetrics.widthPixels - dp(28)).toInt(), -2)
    }

    private fun showAnnouncementBanner(titleText: String, messageText: String) {
        if (announcementDialogShownThisLaunch || isFinishing) return
        announcementDialogShownThisLaunch = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = rounded(Color.WHITE, 22)
        }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(91, 76, 235), Color.rgb(25, 151, 204))
            ).apply { cornerRadius = dp(17).toFloat() }
        }
        hero.addView(label("📢  GORU WEB UPDATE", 11, Color.WHITE, true))
        hero.addView(label(titleText, 20, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) })
        panel.addView(hero)
        panel.addView(label(messageText, 15, ink).apply {
            setPadding(dp(4), dp(16), dp(4), dp(16))
            setTextIsSelectable(true)
        })
        panel.addView(label("Stay updated with the latest news and features.", 11, muted).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val dialog = AlertDialog.Builder(this)
            .setView(panel)
            .setNegativeButton("CLOSE", null)
            .setPositiveButton("COPY DETAILS", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(titleText, "$titleText\n\n$messageText"))
                Toast.makeText(this, "Announcement copied.", Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted)
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.window?.setLayout((resources.displayMetrics.widthPixels - dp(28)).toInt(), -2)
        }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels - dp(28)).toInt(), -2)
    }

    private fun showPublicChat() {
        liveChatDialog?.dismiss()
        liveChatOpen = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(messages)
            isFillViewport = true
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(this).apply {
            hint = "Write a message…"
            maxLines = 3
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = gradient(intArrayOf(Color.rgb(247, 246, 255), Color.rgb(231, 235, 255)), 16)
        }
        composer.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(button("SEND", true) {
            val text = input.text.toString().trim()
            if (text.isNotEmpty()) {
                if (text.length > 500) {
                    Toast.makeText(this, "Message limit is 500 characters.", Toast.LENGTH_SHORT).show()
                } else {
                    val uid = liveUid
                    if (uid != null) {
                        liveDatabase.getReference("bannedUsers").child(uid).get()
                            .addOnSuccessListener { banSnapshot ->
                                if (banSnapshot.getValue(Boolean::class.java) == true) {
                                    Toast.makeText(this, "You are blocked from sending chat messages.", Toast.LENGTH_LONG).show()
                                } else {
                                    liveDatabase.getReference("chat").push().setValue(
                                        mapOf(
                                            "senderUid" to uid,
                                            "senderName" to liveName,
                                            "text" to text,
                                            "createdAt" to ServerValue.TIMESTAMP
                                        )
                                    ).addOnSuccessListener {
                                        trimChatToLatest80()
                                    }.addOnFailureListener {
                                        Toast.makeText(this, "Message not sent. Check database rules.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.addOnFailureListener {
                                Toast.makeText(this, "Could not verify chat access.", Toast.LENGTH_LONG).show()
                            }
                        input.setText("")
                    }
                }
            }
        }, LinearLayout.LayoutParams(dp(68), dp(44)).apply { leftMargin = dp(6) })
        root.addView(composer)
        liveChatMessages = messages
        liveChatScroll = scroll
        val dialog = AlertDialog.Builder(this)
            .setTitle("GORU Live Chat")
            .setView(root)
            .setPositiveButton("CLOSE", null)
            .create()
        liveChatDialog = dialog
        dialog.setOnDismissListener {
            liveChatOpen = false
            liveChatListener?.let { listener -> liveChatQuery?.removeEventListener(listener) }
            liveChatListener = null
            liveChatQuery = null
        }
        dialog.show()
        val query = liveDatabase.getReference("chat").orderByChild("createdAt").limitToLast(80)
        liveChatQuery = query
        liveChatListener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val sender = snapshot.child("senderName").getValue(String::class.java) ?: "User"
                val text = snapshot.child("text").getValue(String::class.java) ?: return
                val stamp = snapshot.child("createdAt").getValue(Long::class.java) ?: 0L
                val time = if (stamp > 0) java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stamp)) else ""
                val bubble = TextView(this@MainActivity).apply {
                    this.text = "$sender  ·  $time\n$text"
                    textSize = 14f
                    setTextColor(ink)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = rounded(if (snapshot.child("senderUid").getValue(String::class.java) == liveUid) Color.rgb(232, 229, 255) else pale, 12)
                }
                messages.addView(bubble, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Toast.makeText(this@MainActivity, "Chat unavailable. Check database rules.", Toast.LENGTH_LONG).show()
            }
        }
        query.addChildEventListener(liveChatListener!!)
    }

    private fun showIncomingChatPopup(sender: String, message: String) {
        if (liveChatOpen || isFinishing || !::webHost.isInitialized) return

        // Keep a centered stack so each new message appears below the previous one.
        var stack = chatPopupStack
        if (stack == null || stack.parent !== webHost) {
            stack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = false
                isFocusable = false
            }
            chatPopupStack = stack
            webHost.addView(
                stack,
                FrameLayout.LayoutParams(
                    -1,
                    -2,
                    Gravity.CENTER
                ).apply {
                    leftMargin = dp(24).toInt()
                    rightMargin = dp(24).toInt()
                }
            )
        }

        val popup = TextView(this).apply {
            text = "$sender: $message"
            textSize = 14f
            setTextColor(ink)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = gradient(intArrayOf(Color.rgb(238, 242, 255), Color.rgb(255, 240, 249), Color.rgb(235, 250, 255)), 16)
            maxLines = 3
            elevation = dp(8).toFloat()
            alpha = 0f
            translationY = -dp(12).toFloat()
            isClickable = false
            isFocusable = false
        }
        stack.addView(
            popup,
            LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8).toInt()
            }
        )

        // Fade and slide in, hold briefly, then fade and slide out.
        popup.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .start()

        val dismissPopup = Runnable {
            if (popup.parent === stack) {
                popup.animate()
                    .alpha(0f)
                    .translationY(-dp(10).toFloat())
                    .setDuration(280L)
                    .withEndAction {
                        if (popup.parent === stack) stack.removeView(popup)
                        if (stack.childCount == 0 && stack.parent === webHost) {
                            webHost.removeView(stack)
                            if (chatPopupStack === stack) chatPopupStack = null
                        }
                    }
                    .start()
            }
        }
        // Total popup lifetime is 2 seconds: 1.72s hold + 0.28s exit animation.
        presenceHandler.postDelayed(dismissPopup, 1720L)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val w = currentWeb()
        if (w?.canGoBack() == true) w.goBack()
        else super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        // Resume each independent WebView without stopping or restarting its navigation.
        tabs.forEach { it.web?.onResume() }
        updateLoadingButton()
    }

    override fun onStart() {
        super.onStart()
        if (liveUid != null && liveName.isNotBlank()) setPresenceOnline()
    }

    override fun onStop() {
        setPresenceOffline()
        super.onStop()
    }

    override fun onPause() {
        // Persist full WebView navigation state before Android can reclaim the process.
        persistWebStates()
        saveTabs()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Keep both Activity and on-disk snapshots for process-death recovery.
        persistWebStates()
        tabs.forEach { tab ->
            val state = Bundle()
            try {
                if (tab.web?.saveState(state) != null) {
                    outState.putBundle("goru_web_state_" + tab.id, state)
                }
            } catch (_: Exception) {
                // Fall back to the saved URL for tabs whose WebView state cannot be serialized.
            }
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        // Do not pauseTimers() on tab switches; Android may still throttle background pages.
        tabs.forEach { it.web?.destroy() }
        super.onDestroy()
    }
}