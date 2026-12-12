package com.arbdevai.webclone

import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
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
 * Part 2a — navigasi & login:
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
 */
open class WebViewActivity : Activity() {

    companion object {
        const val EXTRA_PROFILE_ID = "profile_id"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_URL = "url"
        const val EXTRA_SLOT = "slot"
        private const val FILE_CHOOSER_REQUEST_CODE = 2001
        private const val KEY_WEBVIEW_STATE = "webview_state"
    }

    private var webView: WebView? = null
    private var popupWebView: WebView? = null
    private var popupDialog: Dialog? = null
    private var uploadCallback: ValueCallback<Array<Uri>>? = null
    private var failedUrl: String? = null
    private var startUrl: String = "https://"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webview)

        val profileName = intent.getStringExtra(EXTRA_PROFILE_NAME) ?: "Sclone"
        startUrl = intent.getStringExtra(EXTRA_URL) ?: "https://"

        // Bukti runtime isolasi: slot + nama proses tampil di bar atas.
        // Kalau prosesnya bukan :web<N>, isolasi TIDAK aktif dan itu
        // ditulis apa adanya supaya ketahuan saat tes di perangkat.
        val processName = android.app.Application.getProcessName() ?: "?"
        val slotFromProcess = processName.substringAfterLast(":web", "").toIntOrNull()
        val slot = intent.getIntExtra(EXTRA_SLOT, slotFromProcess ?: 0)
        findViewById<TextView>(R.id.webview_title).text =
            if (slot > 0) "$profileName · Slot $slot" else profileName
        findViewById<TextView>(R.id.webview_process).text =
            if (slotFromProcess != null) "proses $processName"
            else "PERINGATAN: proses $processName — isolasi tidak aktif"
        findViewById<Button>(R.id.close_button).setOnClickListener { finish() }
        // Satu-satunya jalan keluar ke browser: aksi eksplisit user.
        findViewById<Button>(R.id.browser_button).setOnClickListener {
            val current = webView?.url ?: startUrl
            openInBrowser(Uri.parse(current))
        }
        findViewById<Button>(R.id.retry_button).setOnClickListener {
            hideError()
            val target = failedUrl
            if (target != null) webView?.loadUrl(target) else webView?.reload()
        }
        val progressBar = findViewById<ProgressBar>(R.id.webview_progress)

        val wv = findViewById<WebView>(R.id.webview)
        webView = wv
        configureWebView(wv, progressBar, isPopup = false)

        val restored = savedInstanceState?.getBundle(KEY_WEBVIEW_STATE)?.let { state ->
            wv.restoreState(state) != null
        } ?: false
        if (!restored) {
            wv.loadUrl(startUrl)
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
            wv.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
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
            if (view === webView) hideError()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame && view === webView) {
                failedUrl = request.url.toString()
                showError("Halaman gagal dimuat. Periksa koneksi, lalu coba lagi.")
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            if (view === webView) {
                failedUrl = view.url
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
                    view.loadUrl(fallback)
                } else {
                    toastBlocked()
                }
                true
            }
            else -> {
                // market://, youtube://, instagram://, tel:, mailto:, dst:
                // jangan pernah membuka aplikasi terinstall dari sini.
                toastBlocked()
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

    private fun toastBlocked() {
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

            val container = LinearLayout(this@WebViewActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(Button(this@WebViewActivity).apply {
                    text = "Tutup popup"
                    setOnClickListener { closePopup() }
                })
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
            Toast.makeText(this, "Mengunduh $fileName", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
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
