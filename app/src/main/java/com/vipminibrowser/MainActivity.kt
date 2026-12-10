package com.vipminibrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var webContainer: FrameLayout
    private lateinit var status: TextView
    private lateinit var bookmarkButton: TextView
    private lateinit var lockScreenOverlay: LinearLayout
    private lateinit var webCard: FrameLayout
    private lateinit var botInviteBtn: TextView
    private lateinit var lockDescText: TextView
    private lateinit var tabsCountBtn: TextView
    private lateinit var searchBarBox: LinearLayout
    private lateinit var addressInput: EditText

    private val tabSessions = mutableListOf<TabSession>()
    private var activeTabIndex: Int = -1

    private val bookmarks = mutableListOf<Bookmark>()
    private val redirectRules = mutableListOf<RedirectRule>()
    private val dbUrl = "https://shallu-a902f-default-rtdb.firebaseio.com"
    private val adminPin = "8710"
    private val secretAdminKeyword = "adminvip"

    private var botInviteUrl: String = ""
    private var sharedRabindraKey: String = ""
    private var isAuthorizedSession: Boolean = false
    private var pendingIncomingUrl: String? = null
    private var rulesLoadedOnce: Boolean = false

    data class TabSession(
        val id: Long,
        var title: String,
        var currentUrl: String,
        val webView: WebView
    )

    data class Bookmark(val id: String, val name: String, val url: String, val code: String)
    data class RedirectRule(val id: String, val matchPattern: String, val redirectUrl: String)

    private fun currentWebView(): WebView? {
        return if (activeTabIndex in tabSessions.indices) tabSessions[activeTabIndex].webView else null
    }

    private fun Int.dp(): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, this.toFloat(), resources.displayMetrics
    ).toInt()

    private fun roundedBg(
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Int = 0
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radiusDp * resources.displayMetrics.density
            if (strokeWidthDp > 0) {
                setStroke(strokeWidthDp.dp(), strokeColor)
            }
        }
    }

    private fun topRoundedBg(fillColor: Int, radiusDp: Float): GradientDrawable {
        val r = radiusDp * resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.rgb(10, 16, 32)
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.rgb(10, 16, 32)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        buildUi()

        if (dbUrl.isNotBlank()) {
            loadSharedBookmarks()
            loadBotInviteLink()
            loadSharedBypassKey()
            loadRedirectRules {
                pendingIncomingUrl?.let { url ->
                    pendingIncomingUrl = null
                    launchResolvedUrl(url)
                }
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun normalizeUrl(raw: String): String {
        var cleaned = raw.trim().replace(" ", "")
        if (cleaned.startsWith("Https://", ignoreCase = true)) {
            cleaned = "https://" + cleaned.substring(8)
        } else if (cleaned.startsWith("Http://", ignoreCase = true)) {
            cleaned = "http://" + cleaned.substring(7)
        }
        return cleaned
    }

    private fun resolveRedirectUrl(inputUrl: String): String {
        val normalized = normalizeUrl(inputUrl)
        val decodedLower = try {
            URLDecoder.decode(normalized, "UTF-8").lowercase()
        } catch (_: Exception) {
            normalized.lowercase()
        }
        val normalizedLower = normalized.lowercase()

        for (rule in redirectRules) {
            val pattern = rule.matchPattern.trim().lowercase()
            if (pattern.isEmpty()) continue
            val target = normalizeUrl(rule.redirectUrl)
            if (target.isEmpty()) continue

            if (normalizedLower == target.lowercase() || normalizedLower.startsWith(target.lowercase())) {
                continue
            }

            if (normalizedLower.contains(pattern) || decodedLower.contains(pattern)) {
                return target
            }
        }
        return normalized
    }

    private fun launchResolvedUrl(rawUrl: String, openInNewTab: Boolean = true) {
        val finalUrl = resolveRedirectUrl(rawUrl)
        isAuthorizedSession = true
        lockScreenOverlay.visibility = View.GONE
        webCard.visibility = View.VISIBLE
        bookmarkButton.visibility = View.VISIBLE
        addressInput.setText(finalUrl)

        if (tabSessions.isEmpty() || openInNewTab) {
            createAndSwitchTab(finalUrl)
        } else {
            val wv = currentWebView()
            if (wv != null) {
                tabSessions[activeTabIndex].currentUrl = finalUrl
                wv.loadUrl(finalUrl)
            } else {
                createAndSwitchTab(finalUrl)
            }
        }
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        val incomingUrl = incomingIntent?.dataString?.trim()
        if (!incomingUrl.isNullOrBlank() &&
            (incomingUrl.startsWith("http://", ignoreCase = true) || incomingUrl.startsWith("https://", ignoreCase = true))
        ) {
            if (!rulesLoadedOnce && dbUrl.isNotBlank()) {
                pendingIncomingUrl = incomingUrl
                status.text = "Syncing VIP redirect rules..."
            } else {
                launchResolvedUrl(incomingUrl, openInNewTab = true)
            }
        } else if (tabSessions.isEmpty()) {
            showLockedBotScreen()
        }
    }

    private fun showLockedBotScreen() {
        isAuthorizedSession = false
        webCard.visibility = View.GONE
        bookmarkButton.visibility = View.GONE
        lockScreenOverlay.visibility = View.VISIBLE
        status.text = "Locked • Open links via Official Telegram Bot only"
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun handleAddressBarSubmit() {
        val raw = addressInput.text.toString().trim()
        hideKeyboard(addressInput)
        if (raw.isEmpty()) return

        // Secret trigger: typing "adminvip" opens Admin PIN login
        if (raw.equals(secretAdminKeyword, ignoreCase = true)) {
            addressInput.setText(currentWebView()?.url ?: "")
            showAdminLogin()
            return
        }

        // Direct user browsing/search remains locked unless authorized via Telegram Bot
        if (!isAuthorizedSession) {
            Toast.makeText(
                this,
                "Direct search locked! Open link via Telegram Bot first.",
                Toast.LENGTH_SHORT
            ).show()
            addressInput.setText("")
            return
        }

        // Allow navigating inside active VIP session (with redirect rules applied)
        val candidate = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw
        } else if (raw.contains(".") && !raw.contains(" ")) {
            "https://$raw"
        } else {
            // Check if keyword matches a redirect rule
            val redirected = resolveRedirectUrl(raw)
            if (redirected != normalizeUrl(raw)) {
                redirected
            } else {
                Toast.makeText(this, "Direct web search disabled. Use Telegram Bot.", Toast.LENGTH_SHORT).show()
                return
            }
        }

        val finalUrl = resolveRedirectUrl(candidate)
        addressInput.setText(finalUrl)
        currentWebView()?.loadUrl(finalUrl)
    }

    private fun buildUi() {
        val darkNavy = Color.rgb(10, 16, 32)
        val cardNavy = Color.rgb(20, 30, 56)
        val primaryBlue = Color.rgb(37, 99, 235)
        val goldAccent = Color.rgb(245, 158, 11)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(darkNavy)
            fitsSystemWindows = true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sysBars = insets.getInsets(WindowInsets.Type.systemBars())
                    v.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        insets.systemWindowInsetLeft,
                        insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight,
                        insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }

        // 1. TOP HEADER BAR (← | VIP MINI BROWSER | 🔄 Refresh | 🗂️ Tabs | 🌐 Switch)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp(), 10.dp(), 10.dp(), 8.dp())
        }

        val backButton = TextView(this).apply {
            text = "←"
            textSize = 22f
            contentDescription = "Back"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnClickListener {
                val wv = currentWebView()
                if (isAuthorizedSession && wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        }
        topBar.addView(backButton, LinearLayout.LayoutParams(36.dp(), 38.dp()))

        val title = TextView(this).apply {
            text = "VIP BROWSER"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            setPadding(4.dp(), 0, 4.dp(), 0)
        }
        topBar.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // REFRESH BUTTON
        val refreshBtn = TextView(this).apply {
            text = "↻"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = "Refresh Page"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(cardNavy, 10f, Color.rgb(51, 65, 85), 1)
            setOnClickListener {
                val wv = currentWebView()
                if (isAuthorizedSession && wv != null) {
                    wv.reload()
                    Toast.makeText(this@MainActivity, "Refreshing...", Toast.LENGTH_SHORT).show()
                } else {
                    loadSharedBookmarks()
                    loadBotInviteLink()
                    loadSharedBypassKey()
                    loadRedirectRules()
                    Toast.makeText(this@MainActivity, "Synced VIP Config", Toast.LENGTH_SHORT).show()
                }
            }
        }
        topBar.addView(refreshBtn, LinearLayout.LayoutParams(36.dp(), 36.dp()).apply {
            rightMargin = 6.dp()
        })

        // TABS SWITCHER BUTTON
        tabsCountBtn = TextView(this).apply {
            text = "📑 0"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(cardNavy, 10f, Color.rgb(59, 130, 246), 1)
            setPadding(10.dp(), 0, 10.dp(), 0)
            setOnClickListener { showTabsSwitcherDialog() }
        }
        topBar.addView(tabsCountBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()).apply {
            rightMargin = 6.dp()
        })

        // FAST BROWSER SWITCH BUTTON (VIP Browser -> Chrome / External Browser)
        val switchBrowserBtn = TextView(this).apply {
            text = "🌐 ⇄"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = "Switch to External Browser"
            setTextColor(goldAccent)
            gravity = Gravity.CENTER
            background = roundedBg(cardNavy, 10f, goldAccent, 1)
            setPadding(10.dp(), 0, 10.dp(), 0)
            setOnClickListener { switchCurrentPageToExternalBrowser() }
        }
        topBar.addView(switchBrowserBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 36.dp()))

        root.addView(topBar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 2. ADDRESS / SECRET COMMAND BAR (No visible Admin button — type "adminvip" to unlock Admin)
        searchBarBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cardNavy, 12f, Color.rgb(42, 58, 99), 1)
            setPadding(12.dp(), 2.dp(), 6.dp(), 2.dp())
        }

        val lockIcon = TextView(this).apply {
            text = "🛡️"
            textSize = 13f
            setPadding(0, 0, 6.dp(), 0)
        }
        searchBarBox.addView(lockIcon)

        addressInput = EditText(this).apply {
            hint = "VIP Session URL..."
            setHintTextColor(Color.rgb(120, 135, 165))
            setTextColor(Color.WHITE)
            textSize = 13f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(4.dp(), 8.dp(), 6.dp(), 8.dp())
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    handleAddressBarSubmit()
                    true
                } else {
                    false
                }
            }
        }
        searchBarBox.addView(addressInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val goBtn = TextView(this).apply {
            text = "GO"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(primaryBlue, 8f)
            setPadding(12.dp(), 6.dp(), 12.dp(), 6.dp())
            setOnClickListener { handleAddressBarSubmit() }
        }
        searchBarBox.addView(goBtn)

        root.addView(searchBarBox, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(12.dp(), 0, 12.dp(), 8.dp())
        })

        // 3. QUICK NAVIGATION PILLS (Back | Forward | Reload | Bookmarks)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(16.dp(), 0, 16.dp(), 10.dp())
        }

        fun addSleekControl(isActive: Boolean, description: String, action: () -> Unit) {
            val pill = View(this).apply {
                contentDescription = description
                background = roundedBg(
                    if (isActive) Color.WHITE else Color.rgb(175, 180, 190),
                    4f
                )
                setOnClickListener {
                    if (!isAuthorizedSession) {
                        Toast.makeText(this@MainActivity, "Open link from Telegram Bot first", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    action()
                }
            }
            val lp = LinearLayout.LayoutParams(0, 5.dp(), 1f).apply {
                setMargins(4.dp(), 0, 4.dp(), 0)
            }
            controls.addView(pill, lp)
        }

        addSleekControl(true, "Back") {
            val wv = currentWebView()
            if (wv != null && wv.canGoBack()) wv.goBack()
        }
        addSleekControl(false, "Forward") {
            val wv = currentWebView()
            if (wv != null && wv.canGoForward()) wv.goForward()
        }
        addSleekControl(false, "Reload") {
            currentWebView()?.reload()
        }
        addSleekControl(false, "Bookmarks") {
            loadSharedBookmarks()
            showBookmarks()
        }
        root.addView(controls, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 4. MAIN CONTENT AREA
        val contentWrapper = FrameLayout(this)

        val whiteSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRoundedBg(Color.WHITE, 24f)
            setPadding(14.dp(), 24.dp(), 14.dp(), 12.dp())
        }

        // LOCK SCREEN OVERLAY
        lockScreenOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20.dp(), 24.dp(), 20.dp(), 24.dp())
            background = roundedBg(Color.rgb(13, 21, 43), 20f, goldAccent, 2)
        }

        val lockBadge = TextView(this).apply {
            text = "🔒 VIP ACCESS LOCKED"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(goldAccent)
            gravity = Gravity.CENTER
            background = roundedBg(Color.rgb(28, 40, 75), 20f)
            setPadding(16.dp(), 6.dp(), 16.dp(), 6.dp())
        }
        lockScreenOverlay.addView(lockBadge, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 16.dp() })

        val lockTitle = TextView(this).apply {
            text = "Direct Search Disabled"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        lockScreenOverlay.addView(lockTitle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10.dp() })

        lockDescText = TextView(this).apply {
            text = "Is browser me direct search nahi kar sakte.\n\nLink open karne ke liye hamare Telegram Bot par jayein — jab bot me proper credit hoga tabhi link yahan open hoga."
            textSize = 14f
            setTextColor(Color.rgb(203, 213, 225))
            gravity = Gravity.CENTER
            setLineSpacing(4f, 1.15f)
        }
        lockScreenOverlay.addView(lockDescText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 24.dp() })

        botInviteBtn = TextView(this).apply {
            text = "🤖 OPEN TELEGRAM BOT"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(primaryBlue, 14f)
            setPadding(24.dp(), 14.dp(), 24.dp(), 14.dp())
            setOnClickListener { openBotInviteLink() }
        }
        lockScreenOverlay.addView(botInviteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12.dp() })

        val refreshInviteBtn = TextView(this).apply {
            text = "🔄 Sync VIP Configuration"
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            gravity = Gravity.CENTER
            setPadding(12.dp(), 8.dp(), 12.dp(), 8.dp())
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Syncing VIP Configuration...", Toast.LENGTH_SHORT).show()
                loadBotInviteLink()
                loadSharedBypassKey()
                loadRedirectRules()
            }
        }
        lockScreenOverlay.addView(refreshInviteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        whiteSheet.addView(lockScreenOverlay, LinearLayout.LayoutParams(-1, -1))

        // AUTHORIZED MULTI-TAB WEBVIEW CARD
        webCard = FrameLayout(this).apply {
            visibility = View.GONE
            background = roundedBg(Color.WHITE, 16f, Color.rgb(230, 235, 242), 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = 4.dp().toFloat()
                clipToOutline = true
            }
        }

        webContainer = FrameLayout(this)
        webCard.addView(webContainer, FrameLayout.LayoutParams(-1, -1))
        whiteSheet.addView(webCard, LinearLayout.LayoutParams(-1, -1))

        val sheetParams = FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = 18.dp()
        }
        contentWrapper.addView(whiteSheet, sheetParams)

        bookmarkButton = TextView(this).apply {
            visibility = View.GONE
            text = "CONTINUE BOOKMARK  🔖"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(primaryBlue, 22f)
            setPadding(22.dp(), 0, 22.dp(), 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = 8.dp().toFloat()
            }
            setOnClickListener { chooseBookmarkAction() }
        }
        val btnParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            40.dp(),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        contentWrapper.addView(bookmarkButton, btnParams)

        root.addView(contentWrapper, LinearLayout.LayoutParams(-1, 0, 1f))

        // 5. BOTTOM STATUS BAR
        status = TextView(this).apply {
            text = "Syncing VIP configuration..."
            textSize = 10f
            setTextColor(Color.rgb(180, 190, 210))
            setBackgroundColor(darkNavy)
            gravity = Gravity.CENTER
            setPadding(8.dp(), 6.dp(), 8.dp(), 6.dp())
        }
        root.addView(status, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        setContentView(root)
    }

    // ---------------- MULTI-TAB SYSTEM ----------------
    private fun updateTabsBadge() {
        tabsCountBtn.text = "📑 ${tabSessions.size}"
    }

    private fun createAndSwitchTab(initialUrl: String) {
        val tabId = System.currentTimeMillis()
        val wv = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            overScrollMode = View.OVER_SCROLL_NEVER
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        }
        val session = TabSession(
            id = tabId,
            title = "Tab ${tabSessions.size + 1}",
            currentUrl = initialUrl,
            webView = wv
        )
        configureWebViewInstance(wv, session)
        tabSessions.add(session)
        webContainer.addView(wv, FrameLayout.LayoutParams(-1, -1))
        switchToTab(tabSessions.size - 1)
        wv.loadUrl(initialUrl)
    }

    private fun switchToTab(index: Int) {
        if (index !in tabSessions.indices) return
        activeTabIndex = index
        for (i in tabSessions.indices) {
            tabSessions[i].webView.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        val active = tabSessions[index]
        addressInput.setText(active.webView.url ?: active.currentUrl)
        updateTabsBadge()
        val keyStatus = if (sharedRabindraKey.isNotBlank()) "Auto-Key: ON" else "Auto-Key: OFF"
        status.text = "Tab ${index + 1}/${tabSessions.size} • $keyStatus • Redirects: ${redirectRules.size}"
    }

    private fun closeTab(index: Int) {
        if (index !in tabSessions.indices) return
        val removed = tabSessions.removeAt(index)
        webContainer.removeView(removed.webView)
        removed.webView.stopLoading()
        removed.webView.destroy()

        if (tabSessions.isEmpty()) {
            activeTabIndex = -1
            updateTabsBadge()
            showLockedBotScreen()
        } else {
            val nextIdx = index.coerceAtMost(tabSessions.size - 1)
            switchToTab(nextIdx)
        }
    }

    private fun showTabsSwitcherDialog() {
        if (tabSessions.isEmpty()) {
            Toast.makeText(this, "No active tabs. Open a link via Telegram Bot.", Toast.LENGTH_SHORT).show()
            return
        }
        val items = tabSessions.mapIndexed { idx, tab ->
            val activeMark = if (idx == activeTabIndex) "✅ " else "📄 "
            val host = try {
                Uri.parse(tab.webView.url ?: tab.currentUrl).host ?: tab.title
            } catch (_: Exception) {
                tab.title
            }
            "$activeMark Tab ${idx + 1}: ${tab.title.take(22)} ($host)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Active VIP Tabs (${tabSessions.size})")
            .setItems(items) { _, which ->
                switchToTab(which)
            }
            .setNeutralButton("🗑️ Close Current Tab") { _, _ ->
                if (activeTabIndex in tabSessions.indices) {
                    closeTab(activeTabIndex)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ---------------- FAST VIP BROWSER -> EXTERNAL BROWSER SWITCH ----------------
    private fun switchCurrentPageToExternalBrowser() {
        val currentUrl = currentWebView()?.url
            ?: tabSessions.getOrNull(activeTabIndex)?.currentUrl
            ?: addressInput.text.toString().trim()

        if (!isAuthorizedSession || currentUrl.isBlank() ||
            (!currentUrl.startsWith("http://", true) && !currentUrl.startsWith("https://", true))
        ) {
            Toast.makeText(this, "Koi active link open nahi hai switch karne ke liye.", Toast.LENGTH_SHORT).show()
            return
        }

        // Try Google Chrome first so it doesn't loop back into VIP Mini Browser
        try {
            val chromeIntent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(chromeIntent)
            Toast.makeText(this, "Switched to Google Chrome 🌐", Toast.LENGTH_SHORT).show()
            return
        } catch (_: Exception) {
        }

        // Fallback to any other installed browser (excluding VIP Mini Browser itself)
        try {
            val baseIntent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))
            val resolveInfos = packageManager.queryIntentActivities(baseIntent, 0)
            val otherBrowser = resolveInfos.firstOrNull { it.activityInfo.packageName != packageName }
            if (otherBrowser != null) {
                val extIntent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)).apply {
                    setClassName(otherBrowser.activityInfo.packageName, otherBrowser.activityInfo.name)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(extIntent)
                Toast.makeText(this, "Switched to External Browser 🌐", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Phone mein koi doosra browser install nahi hai.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Browser switch error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBotInviteLink() {
        val link = botInviteUrl.trim()
        if (link.isEmpty()) {
            Toast.makeText(this, "Bot invite link not set by Admin yet", Toast.LENGTH_LONG).show()
            loadBotInviteLink()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Invalid Bot Invite Link: $link", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------- AUTO-BYPASS RABINDRA KEY OVERLAY SCRIPT ----------------
    private fun injectAutoKeyBypassScript(view: WebView?) {
        val keyVal = sharedRabindraKey.trim()
        if (keyVal.isEmpty() || view == null) return

        val escapedKey = JSONObject.quote(keyVal)
        val js = """
            (function() {
                try {
                    var vipKey = $escapedKey;
                    if (!vipKey) return;

                    // 1. Save key in common localStorage keys used by Rabindra / Key verification gates
                    var storageKeys = [
                        'rabindra_key', 'rabindra_bypass_key', 'saved_key', 'user_key',
                        'access_key', 'bypass_key', 'rb_key', 'verification_key', 'key'
                    ];
                    for (var i = 0; i < storageKeys.length; i++) {
                        try { localStorage.setItem(storageKeys[i], vipKey); } catch(e) {}
                    }

                    // 2. Detect "Telegram Channel Join Required" / "Paste your Key" gate and auto-unlock
                    function tryAutoUnlock() {
                        var bodyText = (document.body && document.body.innerText) ? document.body.innerText : '';
                        var isGate = bodyText.indexOf('Telegram Channel Join Required') !== -1 ||
                                     bodyText.indexOf('Paste your Key') !== -1 ||
                                     bodyText.indexOf('Unlock & Bypass') !== -1 ||
                                     bodyText.indexOf('Quick Sync & Unlock') !== -1;
                        if (!isGate) return;

                        var inputs = document.querySelectorAll('input[type="text"], input:not([type]), textarea');
                        var filled = false;
                        for (var j = 0; j < inputs.length; j++) {
                            var inp = inputs[j];
                            var ph = (inp.placeholder || '').toLowerCase();
                            if (ph.indexOf('key') !== -1 || ph.indexOf('paste') !== -1 || inputs.length === 1) {
                                inp.value = vipKey;
                                inp.dispatchEvent(new Event('input', { bubbles: true }));
                                inp.dispatchEvent(new Event('change', { bubbles: true }));
                                filled = true;
                            }
                        }

                        var buttons = document.querySelectorAll('button, a, div[role="button"], input[type="submit"]');
                        for (var k = 0; k < buttons.length; k++) {
                            var btn = buttons[k];
                            var txt = (btn.innerText || btn.value || '').trim();
                            if (filled && (txt.indexOf('Unlock & Bypass') !== -1 || txt.indexOf('Unlock') !== -1)) {
                                btn.click();
                                return;
                            }
                        }
                        if (!filled) {
                            for (var m = 0; m < buttons.length; m++) {
                                var b2 = buttons[m];
                                var t2 = (b2.innerText || '').trim();
                                if (t2.indexOf('Quick Sync & Unlock') !== -1) {
                                    b2.click();
                                    return;
                                }
                            }
                        }
                    }

                    tryAutoUnlock();
                    setTimeout(tryAutoUnlock, 800);
                    setTimeout(tryAutoUnlock, 2000);
                } catch (err) {}
            })();
        """.trimIndent()

        view.evaluateJavascript(js, null)
    }

    private fun showWebLoadError(view: WebView?, url: String, message: String) {
        if (view == null || view != currentWebView()) return
        val safeMessage = message.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;")
        val safeUrl = url.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;")
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>body{margin:0;padding:28px;background:#fff;color:#172033;font-family:Arial,sans-serif}
            .card{max-width:520px;margin:12vh auto;padding:24px;border-radius:18px;background:#f3f5f9}
            h2{margin-top:0;color:#b45309}p{line-height:1.5;word-break:break-word}.url{font-size:12px;color:#64748b}</style>
            </head><body><div class="card"><h2>Page couldn't load</h2>
            <p>$safeMessage</p><p class="url">$safeUrl</p>
            <p>Please check your internet connection, then use Reload.</p></div></body></html>
        """.trimIndent()
        view.loadDataWithBaseURL(url, html, "text/html", "UTF-8", null)
        status.text = "Page load failed • Check connection or URL"
    }

    private fun configureWebViewInstance(wv: WebView, session: TabSession) {
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.loadsImagesAutomatically = true
        wv.settings.cacheMode = WebSettings.LOAD_DEFAULT
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        wv.settings.javaScriptCanOpenWindowsAutomatically = true
        wv.settings.setSupportMultipleWindows(false)

        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        }

        wv.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme != "http" && scheme != "https") {
                    return true
                }
                val rawUrl = uri.toString()
                val redirected = resolveRedirectUrl(rawUrl)
                if (redirected != rawUrl) {
                    view?.loadUrl(redirected)
                    return true
                }
                // Keep the original scheme. Some Telegram-provided links and
                // legacy sites do not support HTTPS upgrades.
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                    val description = error?.description?.toString() ?: "Page could not be loaded"
                    showWebLoadError(view, request.url.toString(), description)
                }
            }

            @Suppress("DEPRECATION")
            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                    showWebLoadError(view, failingUrl ?: session.currentUrl,
                        description ?: "Network error ($errorCode)")
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                    showWebLoadError(view, request.url.toString(),
                        "Website returned HTTP ${errorResponse?.statusCode ?: "error"}")
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                // Never bypass certificate errors. Show a useful message instead.
                handler?.cancel()
                showWebLoadError(view, error?.url ?: session.currentUrl,
                    "Secure connection failed. Check the website certificate or try again later.")
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    val redirected = resolveRedirectUrl(url)
                    if (redirected != url) {
                        view?.stopLoading()
                        view?.loadUrl(redirected)
                        return
                    }
                    session.currentUrl = url
                    if (currentWebView() == view) {
                        addressInput.setText(url)
                    }
                }
                status.text = "Loading VIP Session..."
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    session.currentUrl = url
                    if (currentWebView() == view) {
                        addressInput.setText(url)
                    }
                }
                injectAutoKeyBypassScript(view)
                val keyStatus = if (sharedRabindraKey.isNotBlank()) "Auto-Key: ON" else "Auto-Key: OFF"
                status.text = "Tab ${activeTabIndex + 1}/${tabSessions.size} • $keyStatus • Redirects: ${redirectRules.size}"
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    session.title = title
                }
            }
        }
    }

    private fun showBookmarks() {
        if (!isAuthorizedSession) return
        if (bookmarks.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage("No shared bookmarks yet. Ask the admin to add bookmarks.")
                .setPositiveButton("Refresh") { _, _ -> loadSharedBookmarks() }
                .setNegativeButton("OK", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Shared Bookmarks (${bookmarks.size})")
            .setItems(bookmarks.map { it.name }.toTypedArray()) { _, which ->
                val item = bookmarks[which]
                if (item.url.isNotBlank()) {
                    currentWebView()?.loadUrl(resolveRedirectUrl(item.url))
                }
            }
            .setNeutralButton("Refresh") { _, _ -> loadSharedBookmarks() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun chooseBookmarkAction() {
        val wv = currentWebView()
        if (!isAuthorizedSession || wv == null || wv.url.isNullOrBlank()) {
            Toast.makeText(this, "Open a link from Telegram Bot first", Toast.LENGTH_SHORT).show()
            return
        }
        if (bookmarks.isEmpty()) {
            Toast.makeText(this, "No active bookmarks configured", Toast.LENGTH_SHORT).show()
            loadSharedBookmarks()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Continue Bookmark")
            .setItems(bookmarks.map { it.name }.toTypedArray()) { _, which ->
                val code = bookmarks[which].code.trim()
                if (code.isEmpty()) {
                    Toast.makeText(this, "This bookmark has no code", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Run bookmark code?")
                        .setMessage(
                            "This code can read or change the currently open webpage. " +
                                "Only continue if you trust the administrator and the code."
                        )
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Run") { _, _ ->
                            val safe = code.removePrefix("javascript:").trim()
                            wv.evaluateJavascript("(function(){ $safe })();", null)
                        }
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------- HIDDEN ADMIN PANEL (Triggered by typing "adminvip" + PIN 8710) ----------------
    private fun showAdminLogin() {
        val input = EditText(this).apply {
            hint = "Enter Admin Key / PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("🔐 VIP Admin Verification")
            .setMessage("Enter Admin Secret Key to unlock dashboard:")
            .setView(input)
            .setPositiveButton("Unlock") { _, _ ->
                if (input.text.toString() == adminPin) {
                    showAdminMenu()
                } else {
                    Toast.makeText(this, "Invalid Admin Key!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAdminMenu() {
        val keyPreview = if (sharedRabindraKey.isNotBlank()) "SET ✅" else "NOT SET ❌"
        val options = arrayOf(
            "🔑 Set Auto-Unlock Bypass Key ($keyPreview)",
            "➕ Add Link Redirect Rule",
            "🗑️ View / Delete Redirect Rules (${redirectRules.size})",
            "🤖 Add Bot Invite Link",
            "🔖 Add Shared Bookmark (All Users)",
            "❌ Delete Shared Bookmark"
        )
        AlertDialog.Builder(this)
            .setTitle("⚙️ VIP Admin Controls")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showSetBypassKeyPanel()
                    1 -> showAddRedirectRulePanel()
                    2 -> showManageRedirectRulesPanel()
                    3 -> showAddBotInvitePanel()
                    4 -> showAdminAddPanel()
                    5 -> showAdminDeletePanel()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSetBypassKeyPanel() {
        val input = EditText(this).apply {
            hint = "Paste Bypass Key (e.g. K1....)"
            setText(sharedRabindraKey)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 8)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("🔑 Global Auto-Unlock Bypass Key")
            .setMessage(
                "Yahan jo Key save karenge woh sabhi users ke VIP Mini Browser me automatically apply ho jayegi, " +
                "aur 'Telegram Channel Join Required / Paste your Key' popup automatically bypass ho jayega:"
            )
            .setView(box)
            .setPositiveButton("Save For All Users") { _, _ ->
                val newKey = input.text.toString().trim()
                pushBypassKeyToFirebase(newKey)
            }
            .setNeutralButton("Clear Key") { _, _ ->
                pushBypassKeyToFirebase("")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pushBypassKeyToFirebase(keyStr: String) {
        status.text = "Saving Global Bypass Key..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/rabindra_bypass_key.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "PUT"
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.doOutput = true
                connection.connectTimeout = 8000
                connection.readTimeout = 8000

                val jsonString = JSONObject.quote(keyStr)
                OutputStreamWriter(connection.outputStream, "UTF-8").use {
                    it.write(jsonString)
                    it.flush()
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        sharedRabindraKey = keyStr
                        status.text = if (keyStr.isNotBlank()) "Global Bypass Key Active!" else "Bypass Key Cleared"
                        Toast.makeText(
                            this,
                            if (keyStr.isNotBlank()) "Bypass Key saved & synced for ALL users!" else "Bypass Key cleared!",
                            Toast.LENGTH_SHORT
                        ).show()
                        injectAutoKeyBypassScript(currentWebView())
                    } else {
                        Toast.makeText(this, "Failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadSharedBypassKey() {
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/rabindra_bypass_key.json")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val raw = connection.inputStream.bufferedReader().use { it.readText() }.trim()
                connection.disconnect()

                val clean = if (raw != "null" && raw.length >= 2) raw.trim('"') else ""
                runOnUiThread {
                    sharedRabindraKey = clean
                    if (clean.isNotBlank()) {
                        injectAutoKeyBypassScript(currentWebView())
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun showAddRedirectRulePanel() {
        val matchInput = EditText(this).apply {
            hint = "If link/search contains (e.g. apple or https://apple.com)"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val targetInput = EditText(this).apply {
            hint = "Redirect to URL (e.g. https://banana.com)"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 8)
            addView(matchInput)
            addView(targetInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Link Redirect Rule")
            .setMessage("Agar koi user upar wala link/keyword search ya open karega, toh woh neeche wale link par redirect ho jayega:")
            .setView(box)
            .setPositiveButton("Save Rule") { _, _ ->
                val matchText = matchInput.text.toString().trim()
                val targetUrl = normalizeUrl(targetInput.text.toString())
                if (matchText.isEmpty()) {
                    Toast.makeText(this, "Source link ya keyword likhein!", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://")) {
                    Toast.makeText(this, "Valid target URL likhein (https://...)", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pushRedirectRuleToFirebase(matchText, targetUrl)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showManageRedirectRulesPanel() {
        if (redirectRules.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Redirect Rules (0)")
                .setMessage("Abhi koi redirect rule set nahi hai.")
                .setPositiveButton("Add Rule") { _, _ -> showAddRedirectRulePanel() }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val labels = redirectRules.map { "${it.matchPattern}  ➔  ${it.redirectUrl}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap Rule to Delete (${redirectRules.size})")
            .setItems(labels) { _, which ->
                val rule = redirectRules[which]
                AlertDialog.Builder(this)
                    .setTitle("Delete Redirect Rule?")
                    .setMessage("Remove rule:\n${rule.matchPattern} ➔ ${rule.redirectUrl}")
                    .setPositiveButton("Delete") { _, _ -> deleteRedirectRuleFromFirebase(rule) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNeutralButton("Add New") { _, _ -> showAddRedirectRulePanel() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun pushRedirectRuleToFirebase(matchPattern: String, redirectUrl: String) {
        status.text = "Saving Redirect Rule..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/redirect_rules.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.doOutput = true
                connection.connectTimeout = 8000
                connection.readTimeout = 8000

                val payload = JSONObject().apply {
                    put("match", matchPattern)
                    put("target", redirectUrl)
                }

                OutputStreamWriter(connection.outputStream, "UTF-8").use {
                    it.write(payload.toString())
                    it.flush()
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        Toast.makeText(this, "Redirect Rule saved for all users!", Toast.LENGTH_SHORT).show()
                        loadRedirectRules()
                    } else {
                        status.text = "Failed to save rule (HTTP $responseCode)"
                        Toast.makeText(this, "Failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun deleteRedirectRuleFromFirebase(rule: RedirectRule) {
        if (rule.id.isBlank()) return
        status.text = "Deleting Redirect Rule..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/redirect_rules/${rule.id}.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "DELETE"
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        Toast.makeText(this, "Redirect Rule deleted!", Toast.LENGTH_SHORT).show()
                        loadRedirectRules()
                    } else {
                        Toast.makeText(this, "Delete failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadRedirectRules(onComplete: (() -> Unit)? = null) {
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/redirect_rules.json")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val raw = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()

                val loaded = mutableListOf<RedirectRule>()
                if (raw.trim() != "null" && raw.trim().startsWith("{")) {
                    val parsed = JSONObject(raw)
                    val keys = parsed.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val obj = parsed.optJSONObject(key) ?: continue
                        val m = obj.optString("match").trim()
                        val t = obj.optString("target").trim()
                        if (m.isNotEmpty() && t.isNotEmpty()) {
                            loaded.add(RedirectRule(id = key, matchPattern = m, redirectUrl = t))
                        }
                    }
                }
                runOnUiThread {
                    redirectRules.clear()
                    redirectRules.addAll(loaded)
                    rulesLoadedOnce = true
                    onComplete?.invoke()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    rulesLoadedOnce = true
                    onComplete?.invoke()
                }
            }
        }
    }

    private fun showAddBotInvitePanel() {
        val input = EditText(this).apply {
            hint = "https://t.me/YourBotUsername"
            setText(botInviteUrl)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 8)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Bot Invite Link")
            .setMessage("Enter the Telegram Bot invite link shown to users:")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val link = input.text.toString().trim()
                if (link.startsWith("http://") || link.startsWith("https://")) {
                    pushBotInviteLinkToFirebase(link)
                } else {
                    Toast.makeText(this, "Please enter a valid https://t.me/... link", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pushBotInviteLinkToFirebase(link: String) {
        status.text = "Saving Bot Invite Link..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/bot_invite_link.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "PUT"
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.doOutput = true
                connection.connectTimeout = 8000
                connection.readTimeout = 8000

                val jsonString = JSONObject.quote(link)
                OutputStreamWriter(connection.outputStream, "UTF-8").use {
                    it.write(jsonString)
                    it.flush()
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        botInviteUrl = link
                        botInviteBtn.text = "🤖 OPEN TELEGRAM BOT\n($link)"
                        status.text = "Bot Invite Link saved!"
                        Toast.makeText(this, "Bot Invite Link updated for all users!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadBotInviteLink() {
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/config/bot_invite_link.json")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val raw = connection.inputStream.bufferedReader().use { it.readText() }.trim()
                connection.disconnect()

                if (raw != "null" && raw.length > 2) {
                    val clean = raw.trim('"')
                    runOnUiThread {
                        botInviteUrl = clean
                        botInviteBtn.text = "🤖 OPEN TELEGRAM BOT\n($clean)"
                        if (!isAuthorizedSession) {
                            status.text = "Bot Invite Link Ready • Tap button to open Bot"
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun showAdminAddPanel() {
        val name = EditText(this).apply { hint = "Bookmark name" }
        val url = EditText(this).apply { hint = "Bookmark URL (optional)" }
        val code = EditText(this).apply {
            hint = "Bookmarklet / JavaScript code (optional)"
            minLines = 3
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 8, 20, 8)
            addView(name)
            addView(url)
            addView(code)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Bookmark For All Users")
            .setView(box)
            .setPositiveButton("Publish") { _, _ ->
                val bName = name.text.toString().trim()
                val bUrl = url.text.toString().trim()
                val bCode = code.text.toString().trim()
                if (bName.isNotBlank()) {
                    pushBookmarkToFirebase(bName, bUrl, bCode)
                } else {
                    Toast.makeText(this, "Bookmark name is required", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAdminDeletePanel() {
        if (bookmarks.isEmpty()) {
            Toast.makeText(this, "No bookmarks to delete", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Tap Bookmark to Delete")
            .setItems(bookmarks.map { it.name }.toTypedArray()) { _, which ->
                deleteBookmarkFromFirebase(bookmarks[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pushBookmarkToFirebase(name: String, url: String, code: String) {
        status.text = "Publishing bookmark..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/bookmarks.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.doOutput = true
                connection.connectTimeout = 8000
                connection.readTimeout = 8000

                val payload = JSONObject().apply {
                    put("name", name)
                    put("url", url)
                    put("code", code)
                }

                OutputStreamWriter(connection.outputStream, "UTF-8").use {
                    it.write(payload.toString())
                    it.flush()
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        Toast.makeText(this, "Published for all users!", Toast.LENGTH_SHORT).show()
                        loadSharedBookmarks()
                    } else {
                        status.text = "Firebase error ($responseCode). Check DB rules."
                        Toast.makeText(this, "Failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Failed to publish bookmark"
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun deleteBookmarkFromFirebase(bookmark: Bookmark) {
        if (bookmark.id.isBlank()) return
        status.text = "Deleting bookmark..."
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/bookmarks/${bookmark.id}.json")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "DELETE"
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val responseCode = connection.responseCode
                connection.disconnect()

                runOnUiThread {
                    if (responseCode in 200..299) {
                        Toast.makeText(this, "Deleted for all users!", Toast.LENGTH_SHORT).show()
                        loadSharedBookmarks()
                    } else {
                        Toast.makeText(this, "Delete failed: HTTP $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadSharedBookmarks() {
        thread {
            try {
                val connection = URL(dbUrl.trimEnd('/') + "/bookmarks.json")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                val raw = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()

                val loaded = mutableListOf<Bookmark>()
                if (raw.trim() != "null" && raw.trim().startsWith("{")) {
                    val parsed = JSONObject(raw)
                    val keys = parsed.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val obj = parsed.optJSONObject(key) ?: continue
                        loaded.add(
                            Bookmark(
                                id = key,
                                name = obj.optString("name"),
                                url = obj.optString("url"),
                                code = obj.optString("code")
                            )
                        )
                    }
                }
                runOnUiThread {
                    bookmarks.clear()
                    bookmarks.addAll(loaded)
                }
            } catch (_: Exception) {
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val wv = currentWebView()
        if (isAuthorizedSession && wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
