package com.arbdevai.webclone

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.URLDecoder

/**
 * Satu-satunya Activity yang memakai WebView. Selalu berjalan di proses
 * `:web<N>` (subclass WebSlot<N>Activity), jadi di proses ini
 * [WebCloneApp] sudah memasang `setDataDirectorySuffix("slot<N>")`
 * sebelum WebView pertama dibuat.
 *
 * Navigasi & login:
 * - http/https SELALU tetap di WebView slot ini, host apa pun. Domain
 *   auth (accounts.google.com, auth.openai.com, m.facebook.com, ...)
 *   tidak boleh dilempar ke browser/aplikasi luar, kalau tidak session
 *   login nyangkut di luar dan slot ini tetap belum login.
 * - Scheme non-http/https tidak pernah membuka aplikasi terinstall.
 *   intent:// diurai: S.browser_fallback_url (atau scheme https di
 *   fragment Intent) dimuat di WebView ini; sisanya diblokir.
 * - Cookie pihak ketiga diaktifkan PER SLOT. Ini bukan cookie-swap:
 *   tiap proses slot punya CookieManager + direktori datanya sendiri.
 *   Aplikasi tetap TIDAK membaca/menyalin cookie antar profil
 *   (tidak ada getCookie/setCookie/removeAllCookies di kode ini).
 * - User-agent diturunkan dari UA bawaan WebView, token "; wv" dan
 *   "Version/4.0" dibuang supaya tidak ditolak Google sebagai
 *   WebView tertanam (disallowed_useragent). Versi Chrome tetap
 *   mengikuti WebView HP, bukan hardcode.
 *
 * UI Bagian 2: top bar modern (kembali, tile layanan, nama profil,
 * badge slot/proses, host, refresh, menu berikon), progress tipis
 * aksen biru, halaman error berikon, log AppLog (file per proses).
 */
open class WebViewActivity : Activity() {

    companion object {
        const val EXTRA_PROFILE_ID = "profile_id"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_URL = "url"
        const val EXTRA_SLOT = "slot"
        const val EXTRA_SERVICE_KEY = "service_key"
        private const val FILE_CHOOSER_REQUEST_CODE = 2001
        private const val PERMISSION_REQUEST_CODE = 2002
        private const val GEOLOCATION_REQUEST_CODE = 2003
        private const val KEY_WEBVIEW_STATE = "webview_state"
    }

    private var webView: WebView? = null
    private var popupWebView: WebView? = null
    private var popupDialog: Dialog? = null
    private var uploadCallback: ValueCallback<Array<Uri>>? = null
    private var failedUrl: String? = null
    private var startUrl: String = "https://"
    private var profileName: String = "Sclone"
    private var slot: Int = -1
    private var lastLoggedNav: String? = null

    // Izin situs yang menunggu hasil requestPermissions Android.
    private var pendingPermissionRequest: PermissionRequest? = null
    private var pendingPermissionResources: Array<String> = emptyArray()
    private var pendingGeolocationOrigin: String? = null
    private var pendingGeolocationCallback: GeolocationPermissions.Callback? = null

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id < 0) return
            val manager =
                getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            try {
                manager.query(DownloadManager.Query().setFilterById(id))
                    ?.use { cursor ->
                        if (!cursor.moveToFirst()) return
                        val status = cursor.getInt(
                            cursor.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_STATUS,
                            ),
                        )
                        val title = cursor.getString(
                            cursor.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_TITLE,
                            ),
                        ) ?: "file"
                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                AppLog.log(
                                    this@WebViewActivity,
                                    AppLog.Category.DOWNLOAD,
                                    "Download selesai: $title (slot $slot)",
                                )
                                Toast.makeText(
                                    this@WebViewActivity,
                                    "Unduhan selesai: $title",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            DownloadManager.STATUS_FAILED -> {
                                AppLog.log(
                                    this@WebViewActivity,
                                    AppLog.Category.DOWNLOAD,
                                    "Download gagal: $title (slot $slot)",
                                )
                                Toast.makeText(
                                    this@WebViewActivity,
                                    "Unduhan gagal: $title",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
            } catch (_: Exception) {
                // Query DownloadManager gagal; abaikan.
            }
        }
    }
    private var downloadReceiverRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webview)

        profileName = intent.getStringExtra(EXTRA_PROFILE_NAME) ?: "Sclone"
        startUrl = intent.getStringExtra(EXTRA_URL) ?: "https://"
        slot = intent.getIntExtra(EXTRA_SLOT, -1)
        val service = Services.byKey(
            intent.getStringExtra(EXTRA_SERVICE_KEY) ?: "",
        ) ?: Services.ALL.firstOrNull {
            AppLog.hostOnly(it.url) == AppLog.hostOnly(startUrl)
        }
        val processName = AppLog.processName()
        // Indikator tes isolasi: badge menampilkan slot + proses, logcat
        // menampilkan proses. Slot benar = proses ":web<slot>".
        Log.i("ScloneSlot", "webview slot=$slot process=$processName")
        AppLog.log(
            this, AppLog.Category.SLOT,
            "Profil dibuka: $profileName slot $slot proses $processName " +
                "host ${AppLog.hostOnly(startUrl)}",
        )
        ServiceTile.apply(
            findViewById(R.id.web_tile),
            findViewById(R.id.web_tile_icon),
            service,
            cornerDp = 14f,
        )
        findViewById<TextView>(R.id.web_title).text = profileName
        findViewById<TextView>(R.id.web_badge).text =
            if (slot > 0) "Slot $slot • :web$slot" else "Slot ?"
        updateHost(startUrl)

        findViewById<ImageButton>(R.id.web_back).setOnClickListener { goBackOrFinish() }
        findViewById<ImageButton>(R.id.web_refresh).setOnClickListener {
            hideError()
            webView?.reload()
        }
        findViewById<ImageButton>(R.id.web_menu).setOnClickListener { showWebMenu() }
        findViewById<View>(R.id.retry_button).setOnClickListener {
            hideError()
            val target = failedUrl
            if (target != null) webView?.loadUrl(target) else webView?.reload()
        }
        val progressBar = findViewById<ProgressBar>(R.id.webview_progress)

        val wv = findViewById<WebView>(R.id.webview)
        webView = wv
        configureWebView(wv, progressBar, isPopup = false)
        registerDownloadReceiver()

        val restored = savedInstanceState?.getBundle(KEY_WEBVIEW_STATE)?.let { state ->
            wv.restoreState(state) != null
        } ?: false
        if (!restored) {
            wv.loadUrl(startUrl)
        }
    }

    private fun updateHost(url: String?) {
        findViewById<TextView>(R.id.web_host).text = AppLog.hostOnly(url)
    }

    private fun showWebMenu() {
        IconDialogs.showMenu(
            context = this,
            title = profileName,
            items = listOf(
                IconDialogs.MenuItem(
                    R.drawable.ic_open_in_browser,
                    getString(R.string.menu_open_browser),
                ) {
                    // Satu-satunya jalan keluar ke browser: aksi eksplisit user.
                    openInBrowser(Uri.parse(webView?.url ?: startUrl))
                },
                IconDialogs.MenuItem(
                    R.drawable.ic_content_copy,
                    getString(R.string.menu_copy_url),
                ) { copyCurrentUrl() },
                IconDialogs.MenuItem(
                    R.drawable.ic_refresh,
                    getString(R.string.menu_reload),
                ) {
                    hideError()
                    webView?.reload()
                },
                IconDialogs.MenuItem(
                    R.drawable.ic_close,
                    getString(R.string.menu_close_profile),
                    destructive = true,
                ) { finish() },
            ),
        )
    }

    private fun copyCurrentUrl() {
        val clean = AppLog.cleanUrl(webView?.url ?: startUrl)
        if (clean == null) {
            Toast.makeText(this, "Tidak ada URL web untuk disalin", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", clean))
        Toast.makeText(this, R.string.url_copied, Toast.LENGTH_SHORT).show()
    }

    private fun registerDownloadReceiver() {
        try {
            val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(downloadReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(downloadReceiver, filter)
            }
            downloadReceiverRegistered = true
        } catch (_: Exception) {
            downloadReceiverRegistered = false
        }
    }

    private fun configureWebView(wv: WebView, progressBar: ProgressBar?, isPopup: Boolean) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            // Popup OAuth ("Continue with Google" memakai window.open).
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = cleanUserAgent(userAgentString)
        }
        // Cookie pihak ketiga per slot (proses ini = direktori data slot ini).
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.webViewClient = SlotWebViewClient()
        wv.webChromeClient = SlotWebChromeClient(progressBar)
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
        if (isPopup) {
            // Popup hidup di proses slot yang sama, jadi suffix datanya sama.
            wv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
    }

    /** Buang penanda WebView tertanam, pertahankan versi Chrome aslinya. */
    private fun cleanUserAgent(defaultUa: String?): String? {
        if (defaultUa.isNullOrBlank()) return defaultUa
        return defaultUa
            .replace("; wv)", ")")
            .replace("; wv", "")
            .replace("Version/4.0 ", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private inner class SlotWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            return handleNavigation(view, request.url)
        }

        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean {
            if (url == null) return false
            return handleNavigation(view, Uri.parse(url))
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (view === webView) {
                hideError()
                updateHost(url)
                val hostPath = AppLog.hostPath(url)
                if (hostPath != lastLoggedNav) {
                    lastLoggedNav = hostPath
                    AppLog.log(
                        this@WebViewActivity, AppLog.Category.NAV,
                        "Navigasi slot $slot: $hostPath",
                    )
                }
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame && view === webView) {
                failedUrl = request.url.toString()
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.ERROR,
                    "Halaman gagal dimuat slot $slot: " +
                        "${AppLog.hostPath(request.url.toString())} " +
                        "(kode ${error.errorCode})",
                )
                showError("Halaman gagal dimuat. Periksa koneksi, lalu coba lagi.")
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            if (view === webView) {
                failedUrl = view.url
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.ERROR,
                    "SSL diblokir slot $slot: ${AppLog.hostPath(view.url)}",
                )
                showError("Koneksi tidak aman (sertifikat bermasalah), halaman diblokir.")
            }
        }
    }

    /**
     * true = navigasi sudah ditangani di sini (diblokir / dimuat manual),
     * false = WebView lanjut memuat sendiri.
     */
    private fun handleNavigation(view: WebView, target: Uri): Boolean {
        return when (target.scheme?.lowercase()) {
            // Semua http/https tetap di slot ini, host apa pun.
            "http", "https", "about", "data", "blob" -> false
            "intent" -> {
                val fallback = intentFallbackUrl(target)
                if (fallback != null) {
                    AppLog.log(
                        this, AppLog.Category.NAV,
                        "intent:// dialihkan ke fallback slot $slot: " +
                            AppLog.hostPath(fallback),
                    )
                    view.loadUrl(fallback)
                } else {
                    toastBlocked(target.scheme)
                }
                true
            }
            else -> {
                // market://, youtube://, instagram://, tel:, mailto:, dst:
                // jangan pernah membuka aplikasi terinstall dari sini.
                toastBlocked(target.scheme)
                true
            }
        }
    }

    /**
     * Urai intent://...#Intent;scheme=https;...;S.browser_fallback_url=...;end
     * Prioritas: S.browser_fallback_url, lalu rekonstruksi scheme+host+path.
     */
    private fun intentFallbackUrl(uri: Uri): String? {
        val fragment = uri.fragment ?: return null
        var fallback: String? = null
        var scheme: String? = null
        for (part in fragment.split(";")) {
            when {
                part.startsWith("S.browser_fallback_url=") ->
                    fallback = part.removePrefix("S.browser_fallback_url=")
                part.startsWith("scheme=") ->
                    scheme = part.removePrefix("scheme=")
            }
        }
        if (!fallback.isNullOrBlank()) {
            val decoded = try {
                URLDecoder.decode(fallback, "UTF-8")
            } catch (_: Exception) {
                fallback
            }
            if (decoded.startsWith("https://") || decoded.startsWith("http://")) return decoded
        }
        if ((scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()) {
            val rebuilt = Uri.Builder()
                .scheme(scheme)
                .encodedAuthority(uri.encodedAuthority)
                .encodedPath(uri.encodedPath)
                .encodedQuery(uri.encodedQuery)
                .build()
            return rebuilt.toString()
        }
        return null
    }

    private fun toastBlocked(scheme: String?) {
        AppLog.log(
            this, AppLog.Category.NAV,
            "Scheme diblokir slot $slot: ${scheme?.lowercase() ?: "?"}",
        )
        Toast.makeText(
            this,
            "Link aplikasi luar diblokir agar tetap di profil ini",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private inner class SlotWebChromeClient(
        private val progressBar: ProgressBar?,
    ) : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            val bar = progressBar ?: return
            bar.progress = newProgress
            bar.visibility = if (newProgress == 100) View.GONE else View.VISIBLE
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread { handlePermissionRequest(request) }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            if (pendingPermissionRequest === request) {
                pendingPermissionRequest = null
                pendingPermissionResources = emptyArray()
            }
            AppLog.log(
                this@WebViewActivity, AppLog.Category.IZIN,
                "Permintaan izin situs dibatalkan slot $slot: " +
                    AppLog.hostOnly(request.origin?.toString()),
            )
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: GeolocationPermissions.Callback,
        ) {
            runOnUiThread { handleGeolocationPrompt(origin, callback) }
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            closePopup()
            val popup = WebView(this@WebViewActivity)
            popupWebView = popup
            configureWebView(popup, null, isPopup = true)

            val density = resources.displayMetrics.density
            fun dp(value: Int) = (value * density).toInt()
            val header = LinearLayout(this@WebViewActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(getColor(R.color.surface))
                setPadding(dp(16), dp(8), dp(8), dp(8))
                addView(TextView(this@WebViewActivity).apply {
                    text = "Popup — $profileName"
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(getColor(R.color.ink))
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                })
                addView(ImageButton(this@WebViewActivity).apply {
                    setImageResource(R.drawable.ic_close)
                    setColorFilter(getColor(R.color.ink))
                    contentDescription = getString(R.string.close)
                    background = getDrawable(
                        android.R.drawable.list_selector_background,
                    )
                    setPadding(dp(11), dp(11), dp(11), dp(11))
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    setOnClickListener { closePopup() }
                })
            }
            val container = LinearLayout(this@WebViewActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(header)
                addView(popup)
            }
            val dialog = Dialog(this@WebViewActivity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(container)
            dialog.setOnDismissListener {
                if (popupDialog === dialog) {
                    popupDialog = null
                    destroyPopupWebView()
                }
            }
            popupDialog = dialog
            dialog.show()
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )

            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            if (window === popupWebView) {
                closePopup()
            } else {
                super.onCloseWindow(window)
            }
        }

        override fun onShowFileChooser(
            view: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            uploadCallback?.onReceiveValue(null)
            uploadCallback = filePathCallback
            val intent = try {
                fileChooserParams.createIntent()
            } catch (_: Exception) {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
            }
            return try {
                startActivityForResult(
                    Intent.createChooser(intent, "Pilih file"),
                    FILE_CHOOSER_REQUEST_CODE,
                )
                true
            } catch (_: ActivityNotFoundException) {
                uploadCallback = null
                filePathCallback.onReceiveValue(null)
                false
            }
        }
    }

    // ---------------------------------------------------------------
    // Izin situs: kamera / mikrofon / lokasi (dialog berikon + log)
    // ---------------------------------------------------------------

    private fun handlePermissionRequest(request: PermissionRequest) {
        val wanted = request.resources.filter {
            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
        }.toTypedArray()
        val host = AppLog.hostOnly(request.origin?.toString())
        val what = permissionLabel(wanted)
        AppLog.log(
            this, AppLog.Category.IZIN,
            "Izin $what diminta slot $slot oleh $host",
        )
        if (wanted.isEmpty()) {
            request.deny()
            AppLog.log(
                this, AppLog.Category.IZIN,
                "Izin ditolak slot $slot (jenis tidak didukung) $host",
            )
            return
        }
        val androidPerms = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in wanted &&
            checkSelfPermission(Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            androidPerms += Manifest.permission.CAMERA
        }
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in wanted &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            androidPerms += Manifest.permission.RECORD_AUDIO
        }
        if (androidPerms.isNotEmpty()) {
            pendingPermissionRequest = request
            pendingPermissionResources = wanted
            requestPermissions(androidPerms.toTypedArray(), PERMISSION_REQUEST_CODE)
            return
        }
        askSitePermission(
            iconRes = if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in wanted) {
                R.drawable.ic_videocam
            } else {
                R.drawable.ic_mic
            },
            message = "Izinkan $host memakai $what di profil ini?",
            onAllow = {
                request.grant(wanted)
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin $what diberikan slot $slot ke $host",
                )
            },
            onDeny = {
                request.deny()
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin $what ditolak slot $slot untuk $host",
                )
            },
        )
    }

    private fun permissionLabel(resources: Array<String>): String {
        val video = PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources
        val audio = PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources
        return when {
            video && audio -> "kamera dan mikrofon"
            video -> "kamera"
            audio -> "mikrofon"
            else -> "situs"
        }
    }

    private fun handleGeolocationPrompt(
        origin: String,
        callback: GeolocationPermissions.Callback,
    ) {
        val host = AppLog.hostOnly(origin)
        AppLog.log(
            this, AppLog.Category.IZIN,
            "Izin lokasi diminta slot $slot oleh $host",
        )
        if (!hasLocationPermission()) {
            pendingGeolocationOrigin = origin
            pendingGeolocationCallback = callback
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
                GEOLOCATION_REQUEST_CODE,
            )
            return
        }
        askGeolocation(origin, callback)
    }

    private fun askGeolocation(
        origin: String,
        callback: GeolocationPermissions.Callback,
    ) {
        val host = AppLog.hostOnly(origin)
        askSitePermission(
            iconRes = R.drawable.ic_location_on,
            message = "Izinkan $host memakai lokasi di profil ini?",
            onAllow = {
                callback.invoke(origin, true, false)
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin lokasi diberikan slot $slot ke $host",
                )
            },
            onDeny = {
                callback.invoke(origin, false, false)
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin lokasi ditolak slot $slot untuk $host",
                )
            },
        )
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun askSitePermission(
        iconRes: Int,
        message: String,
        onAllow: () -> Unit,
        onDeny: () -> Unit,
    ) {
        IconDialogs.showConfirm(
            context = this,
            iconRes = iconRes,
            title = "Izin situs",
            message = message,
            positiveLabel = getString(R.string.allow),
            positiveIconRes = R.drawable.ic_check,
            onCancel = onDeny,
            onPositive = onAllow,
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val allGranted = grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            PERMISSION_REQUEST_CODE -> {
                val request = pendingPermissionRequest
                val wanted = pendingPermissionResources
                pendingPermissionRequest = null
                pendingPermissionResources = emptyArray()
                if (request == null) return
                val host = AppLog.hostOnly(request.origin?.toString())
                val what = permissionLabel(wanted)
                if (allGranted) {
                    // Izin Android diberi; tetap tanya izin situsnya.
                    askSitePermission(
                        iconRes = if (
                            PermissionRequest.RESOURCE_VIDEO_CAPTURE in wanted
                        ) {
                            R.drawable.ic_videocam
                        } else {
                            R.drawable.ic_mic
                        },
                        message = "Izinkan $host memakai $what di profil ini?",
                        onAllow = {
                            request.grant(wanted)
                            AppLog.log(
                                this, AppLog.Category.IZIN,
                                "Izin $what diberikan slot $slot ke $host",
                            )
                        },
                        onDeny = {
                            request.deny()
                            AppLog.log(
                                this, AppLog.Category.IZIN,
                                "Izin $what ditolak slot $slot untuk $host",
                            )
                        },
                    )
                } else {
                    request.deny()
                    AppLog.log(
                        this, AppLog.Category.IZIN,
                        "Izin $what ditolak (izin Android) slot $slot untuk $host",
                    )
                }
            }
            GEOLOCATION_REQUEST_CODE -> {
                val origin = pendingGeolocationOrigin
                val callback = pendingGeolocationCallback
                pendingGeolocationOrigin = null
                pendingGeolocationCallback = null
                if (origin == null || callback == null) return
                if (hasLocationPermission()) {
                    askGeolocation(origin, callback)
                } else {
                    callback.invoke(origin, false, false)
                    AppLog.log(
                        this, AppLog.Category.IZIN,
                        "Izin lokasi ditolak (izin Android) slot $slot untuk " +
                            AppLog.hostOnly(origin),
                    )
                }
            }
        }
    }

    private fun closePopup() {
        val dialog = popupDialog
        popupDialog = null
        if (dialog != null && dialog.isShowing) {
            dialog.dismiss() // listener-nya menghancurkan WebView popup
        } else {
            destroyPopupWebView()
        }
    }

    private fun destroyPopupWebView() {
        popupWebView?.let { popup ->
            (popup.parent as? ViewGroup)?.removeView(popup)
            popup.destroy()
        }
        popupWebView = null
    }

    private fun showError(message: String) {
        findViewById<TextView>(R.id.error_text).text = message
        findViewById<View>(R.id.error_container).visibility = View.VISIBLE
    }

    private fun hideError() {
        findViewById<View>(R.id.error_container).visibility = View.GONE
    }

    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            AppLog.log(
                this, AppLog.Category.DOWNLOAD,
                "Download ditolak slot $slot (scheme bukan http/https)",
            )
            Toast.makeText(this, "Unduhan jenis ini belum didukung", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent ?: "")
                setTitle(fileName)
                setDescription("Mengunduh file")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            AppLog.log(
                this, AppLog.Category.DOWNLOAD,
                "Download mulai slot $slot: $fileName dari ${AppLog.hostOnly(url)}",
            )
            Toast.makeText(this, "Mengunduh $fileName", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            AppLog.log(
                this, AppLog.Category.DOWNLOAD,
                "Download gagal dimulai slot $slot dari ${AppLog.hostOnly(url)}",
            )
            Toast.makeText(this, "Unduhan gagal dimulai", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openInBrowser(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada browser untuk membuka link ini", Toast.LENGTH_SHORT).show()
        }
    }

    private fun goBackOrFinish() {
        val popup = popupWebView
        if (popupDialog != null && popup != null) {
            if (popup.canGoBack()) popup.goBack() else closePopup()
            return
        }
        val w = webView
        if (w != null && w.canGoBack()) w.goBack() else finish()
    }

    // Sengaja override lawas (bukan OnBackPressedDispatcher framework yang
    // baru ada di API 33) supaya tetap jalan di seluruh minSdk 28+.
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val popup = popupWebView
        if (popupDialog != null && popup != null) {
            if (popup.canGoBack()) popup.goBack() else closePopup()
            return
        }
        val w = webView
        if (w != null && w.canGoBack()) {
            w.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.let { wv ->
            val state = Bundle()
            wv.saveState(state)
            outState.putBundle(KEY_WEBVIEW_STATE, state)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_CHOOSER_REQUEST_CODE) return
        val callback = uploadCallback
        uploadCallback = null
        callback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
    }

    override fun onPause() {
        super.onPause()
        webView?.onPause()
        popupWebView?.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        popupWebView?.onResume()
    }

    override fun onDestroy() {
        if (isFinishing) {
            AppLog.log(
                this, AppLog.Category.SLOT,
                "Profil ditutup: $profileName slot $slot proses " +
                    AppLog.processName(),
            )
        }
        pendingPermissionRequest?.deny()
        pendingPermissionRequest = null
        if (downloadReceiverRegistered) {
            try {
                unregisterReceiver(downloadReceiver)
            } catch (_: Exception) {
            }
            downloadReceiverRegistered = false
        }
        uploadCallback?.onReceiveValue(null)
        uploadCallback = null
        closePopup()
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }
}

