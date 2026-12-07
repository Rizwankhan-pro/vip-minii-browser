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
import android.webkit.*
import android.widget.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var bookmarkButton: TextView
    private lateinit var lockScreenOverlay: LinearLayout
    private lateinit var webCard: FrameLayout
    private lateinit var botInviteBtn: TextView
    private lateinit var lockDescText: TextView

    private val bookmarks = mutableListOf<Bookmark>()
    private val redirectRules = mutableListOf<RedirectRule>()
    private val dbUrl = "https://shallu-a902f-default-rtdb.firebaseio.com"
    private val adminPin = "8710"
    private var botInviteUrl: String = ""
    private var isAuthorizedSession: Boolean = false
    private var pendingIncomingUrl: String? = null
    private var rulesLoadedOnce: Boolean = false

    data class Bookmark(val id: String, val name: String, val url: String, val code: String)
    data class RedirectRule(val id: String, val matchPattern: String, val redirectUrl: String)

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
        configureWebView()

        if (dbUrl.isNotBlank()) {
            loadSharedBookmarks()
            loadBotInviteLink()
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

            // Avoid infinite loop if already on target URL
            if (normalizedLower == target.lowercase() || normalizedLower.startsWith(target.lowercase())) {
                continue
            }

            if (normalizedLower.contains(pattern) || decodedLower.contains(pattern)) {
                return target
            }
        }
        return normalized
    }

    private fun launchResolvedUrl(rawUrl: String) {
        val finalUrl = resolveRedirectUrl(rawUrl)
        isAuthorizedSession = true
        lockScreenOverlay.visibility = View.GONE
        webCard.visibility = View.VISIBLE
        bookmarkButton.visibility = View.VISIBLE
        web.loadUrl(finalUrl)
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
                launchResolvedUrl(incomingUrl)
            }
        } else {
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

    private fun buildUi() {
        val darkNavy = Color.rgb(10, 16, 32)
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

        // 1. TOP HEADER BAR (← | VIP MINI BROWSER | ADMIN)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
        }

        val backButton = TextView(this).apply {
            text = "←"
            textSize = 24f
            contentDescription = "Back"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnClickListener {
                if (isAuthorizedSession && ::web.isInitialized && web.canGoBack()) {
                    web.goBack()
                } else {
                    finish()
                }
            }
        }
        topBar.addView(backButton, LinearLayout.LayoutParams(42.dp(), 42.dp()))

        val title = TextView(this).apply {
            text = "VIP MINI BROWSER"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        topBar.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val adminButton = TextView(this).apply {
            text = "ADMIN"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(goldAccent)
            gravity = Gravity.CENTER
            background = roundedBg(Color.rgb(22, 33, 62), 12f, goldAccent, 1)
            setPadding(12.dp(), 8.dp(), 12.dp(), 8.dp())
            setOnClickListener { showAdminLogin() }
        }
        topBar.addView(adminButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 38.dp()))
        root.addView(topBar, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 2. NAVIGATION PILL CONTROLS
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(16.dp(), 2.dp(), 16.dp(), 12.dp())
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

        addSleekControl(true, "Back") { if (web.canGoBack()) web.goBack() }
        addSleekControl(false, "Forward") { if (web.canGoForward()) web.goForward() }
        addSleekControl(false, "Reload") { web.reload() }
        addSleekControl(false, "Bookmarks") {
            loadSharedBookmarks()
            showBookmarks()
        }
        root.addView(controls, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 3. MAIN CONTENT AREA
        val contentWrapper = FrameLayout(this)

        val whiteSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRoundedBg(Color.WHITE, 24f)
            setPadding(16.dp(), 26.dp(), 16.dp(), 16.dp())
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
            text = "🔄 Refresh Bot Link"
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            gravity = Gravity.CENTER
            setPadding(12.dp(), 8.dp(), 12.dp(), 8.dp())
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Syncing VIP Configuration...", Toast.LENGTH_SHORT).show()
                loadBotInviteLink()
                loadRedirectRules()
            }
        }
        lockScreenOverlay.addView(refreshInviteBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        whiteSheet.addView(lockScreenOverlay, LinearLayout.LayoutParams(-1, -1))

        // AUTHORIZED WEBVIEW CARD
        webCard = FrameLayout(this).apply {
            visibility = View.GONE
            background = roundedBg(Color.WHITE, 16f, Color.rgb(230, 235, 242), 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = 4.dp().toFloat()
                clipToOutline = true
            }
        }

        web = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            overScrollMode = View.OVER_SCROLL_NEVER
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        }
        webCard.addView(web, FrameLayout.LayoutParams(-1, -1))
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

        // 4. BOTTOM STATUS BAR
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

    private fun configureWebView() {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.loadsImagesAutomatically = true
        web.settings.cacheMode = WebSettings.LOAD_DEFAULT
        web.settings.useWideViewPort = true
        web.settings.loadWithOverviewMode = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        web.settings.javaScriptCanOpenWindowsAutomatically = true
        web.settings.setSupportMultipleWindows(false)

        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        }

        web.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        web.webViewClient = object : WebViewClient() {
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
                if (scheme == "http") {
                    val httpsUrl = rawUrl.replaceFirst("http://", "https://")
                    view?.loadUrl(httpsUrl)
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                    val failedUrl = request.url.toString()
                    if (failedUrl.startsWith("http://")) {
                        view?.loadUrl(failedUrl.replaceFirst("http://", "https://"))
                    }
                }
            }

            @Suppress("DEPRECATION")
            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.proceed()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    val redirected = resolveRedirectUrl(url)
                    if (redirected != url) {
                        view?.stopLoading()
                        view?.loadUrl(redirected)
                        return
                    }
                }
                status.text = "Loading VIP Session..."
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                status.text = "VIP Session Active • Redirects: ${redirectRules.size} • Bookmarks: ${bookmarks.size}"
            }
        }
        web.webChromeClient = WebChromeClient()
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
                    web.loadUrl(resolveRedirectUrl(item.url))
                }
            }
            .setNeutralButton("Refresh") { _, _ -> loadSharedBookmarks() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun chooseBookmarkAction() {
        if (!isAuthorizedSession || web.url.isNullOrBlank()) {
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
                            web.evaluateJavascript("(function(){ $safe })();", null)
                        }
                        .show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------- ADMIN PANEL ----------------
    private fun showAdminLogin() {
        val input = EditText(this).apply {
            hint = "Admin PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Admin Login")
            .setView(input)
            .setPositiveButton("Continue") { _, _ ->
                if (input.text.toString() == adminPin) {
                    showAdminMenu()
                } else {
                    Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAdminMenu() {
        val options = arrayOf(
            "➕ Add Link Redirect Rule",
            "🗑️ View / Delete Redirect Rules (${redirectRules.size})",
            "🤖 Add Bot Invite Link",
            "🔖 Add Shared Bookmark (All Users)",
            "❌ Delete Shared Bookmark"
        )
        AlertDialog.Builder(this)
            .setTitle("Admin Controls")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddRedirectRulePanel()
                    1 -> showManageRedirectRulesPanel()
                    2 -> showAddBotInvitePanel()
                    3 -> showAdminAddPanel()
                    4 -> showAdminDeletePanel()
                }
            }
            .setNegativeButton("Close", null)
            .show()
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
        if (isAuthorizedSession && ::web.isInitialized && web.canGoBack()) {
            web.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
