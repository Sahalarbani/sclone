package com.arbdevai.webclone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.URLDecoder
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * Layar profil varian Gecko. Nama kelas + extra sama persis dengan
 * varian WebView supaya MainActivity bersama tidak berubah; UI juga
 * sama, hanya view web-nya GeckoView.
 *
 * Isolasi: satu GeckoRuntime bersama di proses utama, tiap slot memakai
 * GeckoSessionSettings.contextId("slot<N>") sehingga cookie jar dan
 * penyimpanan web (localStorage/IndexedDB/cache) terpartisi per slot
 * dan persisten. Popup (window.open / OAuth) dibuka sebagai sesi kedua
 * dengan contextId yang sama, jadi session login tetap di slot ini.
 *
 * UI Bagian 2: top bar modern yang sama dengan flavor webview (tile
 * layanan, nama profil, badge slot/contextId, host, menu berikon),
 * halaman error berikon, log AppLog.
 *
 * WebAuthn/passkey memakai jalur bawaan GeckoView (GMS FIDO2) apa
 * adanya — statusnya "siap dites" di HP, bukan janji pasti jalan.
 */
open class WebViewActivity : Activity() {

    private lateinit var geckoView: GeckoView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorContainer: View
    private lateinit var errorText: TextView
    private lateinit var titleView: TextView
    private lateinit var hostView: TextView
    private var lastLoggedNav: String? = null

    private var session: GeckoSession? = null
    private var popupSession: GeckoSession? = null
    private var popupDialog: AlertDialog? = null
    private var popupTitleView: TextView? = null
    private var popupUrl: String? = null

    // Gerbang pembersihan slot (audit T2): sesi tidak dibuat sebelum
    // data lama slot terverifikasi bersih.
    private var awaitingClear: Boolean = false
    private var clearFailed: Boolean = false
    private var restoredState: GeckoSession.SessionState? = null
    private var unregisterLiveSession: (() -> Unit)? = null

    private var profileName: String = "Profil"
    private var homeUrl: String = "about:blank"
    private var slot: Int = 1
    private var currentUrl: String? = null
    private var canGoBack: Boolean = false
    private var lastSessionState: GeckoSession.SessionState? = null

    // Prompt file yang menunggu hasil file chooser Android.
    private var pendingFilePrompt: GeckoSession.PromptDelegate.FilePrompt? = null
    private var pendingFileResult: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? = null

    // Callback izin Android yang menunggu hasil requestPermissions.
    private var pendingAndroidPermCallback: GeckoSession.PermissionDelegate.Callback? = null
    private var pendingMediaCallback: GeckoSession.PermissionDelegate.MediaCallback? = null
    private var pendingMediaVideo: Array<GeckoSession.PermissionDelegate.MediaSource>? = null
    private var pendingMediaAudio: Array<GeckoSession.PermissionDelegate.MediaSource>? = null
    private var pendingContentPermResult: GeckoResult<Int>? = null
    // Origin peminta izin yang menunggu izin Android (audit S2).
    private var pendingOriginLabel: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webview)

        profileName = intent.getStringExtra(EXTRA_PROFILE_NAME) ?: "Profil"
        homeUrl = intent.getStringExtra(EXTRA_URL) ?: "about:blank"
        slot = intent.getIntExtra(EXTRA_SLOT, 1).coerceIn(1, ProfileStore.MAX_SLOTS)

        geckoView = findViewById(R.id.gecko_view)
        progressBar = findViewById(R.id.webview_progress)
        errorContainer = findViewById(R.id.error_container)
        errorText = findViewById(R.id.error_text)
        titleView = findViewById(R.id.web_title)
        hostView = findViewById(R.id.web_host)
        // Indikator tes isolasi: badge menampilkan slot + contextId,
        // logcat menampilkan proses + contextId sesi Gecko slot ini.
        val service = Services.byKey(
            intent.getStringExtra(EXTRA_SERVICE_KEY) ?: ""
        ) ?: Services.ALL.firstOrNull {
            AppLog.hostOnly(it.url) == AppLog.hostOnly(homeUrl)
        }
        // Top bar: logo asli berwarna; profil custom memakai ikon
        // cache situsnya bila sudah termuat.
        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID)
        ServiceTile.applyProfile(
            findViewById<FrameLayout>(R.id.web_tile),
            findViewById<ImageView>(R.id.web_tile_icon),
            service,
            if (service?.key == Services.CUSTOM_KEY && profileId != null) {
                CustomIcons.load(this, profileId)
            } else {
                null
            },
            cornerDp = 14f,
        )
        titleView.text = profileName
        findViewById<TextView>(R.id.web_badge).text =
            "Slot $slot • contextId ${SlotData.contextIdFor(slot)}"
        hostView.text = AppLog.hostOnly(homeUrl)
        Log.i(
            "ScloneSlot",
            "gecko slot=$slot process=${AppLog.processName()} " +
                "contextId=${SlotData.contextIdFor(slot)}"
        )
        AppLog.log(
            this, AppLog.Category.SLOT,
            "Profil dibuka: $profileName slot $slot proses " +
                "${AppLog.processName()} contextId " +
                "${SlotData.contextIdFor(slot)} host ${AppLog.hostOnly(homeUrl)}",
        )

        findViewById<ImageButton>(R.id.web_back).setOnClickListener {
            goBackOrFinish()
        }
        findViewById<ImageButton>(R.id.web_refresh).setOnClickListener {
            if (awaitingClear) {
                Toast.makeText(
                    this,
                    "Data slot sedang dibersihkan, tunggu sampai selesai.",
                    Toast.LENGTH_SHORT,
                ).show()
                return@setOnClickListener
            }
            errorContainer.visibility = View.GONE
            session?.reload()
        }
        findViewById<ImageButton>(R.id.web_menu).setOnClickListener {
            showWebMenu()
        }
        findViewById<View>(R.id.retry_button).setOnClickListener {
            if (awaitingClear) return@setOnClickListener
            if (clearFailed) {
                // Coba lagi pembersihan slot; sesi tetap belum dibuat.
                startClearGate()
                return@setOnClickListener
            }
            errorContainer.visibility = View.GONE
            session?.loadUri(currentUrl ?: homeUrl)
        }

        restoredState = savedInstanceState
            ?.getParcelable<GeckoSession.SessionState>(STATE_SESSION)
        // Daftarkan penutup sesi hidup: pembersihan slot dari layar
        // daftar menutup sesi + activity ini dulu supaya cookie tidak
        // ditulis ulang sesudah dibersihkan (audit T2).
        unregisterLiveSession = SlotData.registerLiveSession(slot) {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    AppLog.log(
                        this, AppLog.Category.SLOT,
                        "Sesi slot $slot ditutup untuk pembersihan data",
                    )
                    dismissPopup()
                    try {
                        geckoView.releaseSession()
                    } catch (_: Exception) {
                    }
                    session?.close()
                    session = null
                    finish()
                }
            }
        }
        if (SlotData.isPending(this, slot) || SlotData.isClearing(slot)) {
            // Data lama belum terbukti bersih: JANGAN buat sesi dulu.
            startClearGate()
        } else {
            openSession()
        }
    }

    /**
     * Tunggu pembersihan data lama slot ini; sesi hanya dibuka
     * sesudah CLEARED. Gagal -> overlay error + tombol coba lagi,
     * profil tidak dibuka dengan data lama.
     */
    private fun startClearGate() {
        awaitingClear = true
        clearFailed = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        errorText.text = "Membersihkan data lama slot $slot…\n" +
            "Profil dibuka sesudah data lama benar-benar bersih."
        errorContainer.visibility = View.VISIBLE
        hostView.text = "Membersihkan data slot…"
        SlotData.clearPendingAsync(this, slot) { outcome ->
            if (isFinishing || isDestroyed) return@clearPendingAsync
            when (outcome) {
                SlotData.ClearOutcome.CLEARED -> {
                    awaitingClear = false
                    progressBar.visibility = View.GONE
                    errorContainer.visibility = View.GONE
                    hostView.text = AppLog.hostOnly(homeUrl)
                    openSession()
                }
                else -> {
                    awaitingClear = false
                    clearFailed = true
                    progressBar.visibility = View.GONE
                    errorText.text = "Gagal membersihkan data lama " +
                        "slot $slot. Profil tidak dibuka supaya data " +
                        "lama tidak tercampur. Ketuk Coba lagi, atau " +
                        "kembali dan hapus data slot dari menu profil."
                    errorContainer.visibility = View.VISIBLE
                    AppLog.log(
                        this, AppLog.Category.ERROR,
                        "Profil $profileName slot $slot tidak dibuka: " +
                            "pembersihan data lama $outcome",
                    )
                }
            }
        }
    }

    private fun openSession() {
        if (session != null || isFinishing || isDestroyed) return
        val runtime = GeckoRuntimeHolder.getOrCreate(this)
        val geckoSession = GeckoSession(sessionSettings())
        attachDelegates(geckoSession, isPopup = false)
        geckoSession.open(runtime)
        session = geckoSession
        geckoView.setSession(geckoSession)
        val restored = restoredState
        restoredState = null
        if (restored != null) {
            geckoSession.restoreState(restored)
        } else {
            geckoSession.loadUri(homeUrl)
        }
    }

    private fun sessionSettings(): GeckoSessionSettings =
        GeckoSessionSettings.Builder()
            .contextId(SlotData.contextIdFor(slot))
            .usePrivateMode(false)
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .allowJavascript(true)
            .build()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        lastSessionState?.let { outState.putParcelable(STATE_SESSION, it) }
    }

    override fun onDestroy() {
        if (isFinishing) {
            AppLog.log(
                this, AppLog.Category.SLOT,
                "Profil ditutup: $profileName slot $slot contextId " +
                    SlotData.contextIdFor(slot),
            )
        }
        unregisterLiveSession?.invoke()
        unregisterLiveSession = null
        dismissPopup()
        pendingFileResult?.complete(pendingFilePrompt?.dismiss())
        pendingFileResult = null
        pendingFilePrompt = null
        try {
            geckoView.releaseSession()
        } catch (e: Exception) {
            // Sesi mungkin sudah tertutup karena crash proses konten.
        }
        session?.close()
        session = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val popup = popupSession
        if (popup != null) {
            dismissPopup()
            return
        }
        val current = session
        if (current != null && canGoBack) {
            current.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun goBackOrFinish() {
        val popup = popupSession
        if (popup != null) {
            dismissPopup()
            return
        }
        val current = session
        if (current != null && canGoBack) current.goBack() else finish()
    }

    private fun showWebMenu() {
        IconDialogs.showMenu(
            context = this,
            title = profileName,
            items = listOf(
                IconDialogs.MenuItem(
                    R.drawable.ic_open_in_browser,
                    getString(R.string.menu_open_browser),
                ) { openInBrowser() },
                IconDialogs.MenuItem(
                    R.drawable.ic_content_copy,
                    getString(R.string.menu_copy_url),
                ) { copyCurrentUrl() },
                IconDialogs.MenuItem(
                    R.drawable.ic_refresh,
                    getString(R.string.menu_reload),
                ) {
                    errorContainer.visibility = View.GONE
                    session?.reload()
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
        val clean = AppLog.cleanUrl(currentUrl ?: homeUrl)
        if (clean == null) {
            Toast.makeText(
                this, "Tidak ada URL web untuk disalin", Toast.LENGTH_SHORT
            ).show()
            return
        }
        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("URL", clean))
        Toast.makeText(this, R.string.url_copied, Toast.LENGTH_SHORT).show()
    }

    private fun openInBrowser() {
        val url = currentUrl ?: homeUrl
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Tidak ada halaman web untuk dibuka", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada browser untuk membuka link", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------
    // Delegate sesi (dipakai sesi utama dan popup OAuth)
    // ---------------------------------------------------------------

    private fun attachDelegates(target: GeckoSession, isPopup: Boolean) {
        target.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (isPopup && url != null) {
                    popupUrl = url
                    runOnUiThread {
                        popupTitleView?.text =
                            "Popup — ${originLabel(url)}"
                    }
                }
                if (!isPopup && url != null) {
                    currentUrl = url
                    val hostPath = AppLog.hostPath(url)
                    if (hostPath != lastLoggedNav) {
                        lastLoggedNav = hostPath
                        AppLog.log(
                            this@WebViewActivity, AppLog.Category.NAV,
                            "Navigasi slot $slot: $hostPath",
                        )
                    }
                    runOnUiThread { hostView.text = AppLog.hostOnly(url) }
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                if (!isPopup) this@WebViewActivity.canGoBack = canGoBack
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? = handleLoadRequest(session, request.uri)

            override fun onSubframeLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                // Subframe (iframe) hanya boleh http/https/data/blob/about.
                val scheme = Uri.parse(request.uri).scheme?.lowercase()
                return if (scheme in ALLOWED_SCHEMES) null else GeckoResult.deny()
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                val scheme = Uri.parse(uri).scheme?.lowercase()
                if (scheme !in ALLOWED_SCHEMES) {
                    AppLog.log(
                        this@WebViewActivity, AppLog.Category.NAV,
                        "Scheme diblokir slot $slot: ${scheme ?: "?"}",
                    )
                    Toast.makeText(
                        this@WebViewActivity,
                        "Link aplikasi diblokir demi isolasi slot",
                        Toast.LENGTH_SHORT
                    ).show()
                    return null
                }
                return GeckoResult.fromValue(openPopupSession())
            }

            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError
            ): GeckoResult<String>? {
                if (!isPopup) {
                    AppLog.log(
                        this@WebViewActivity, AppLog.Category.ERROR,
                        "Halaman gagal dimuat slot $slot: " +
                            "${AppLog.hostPath(uri)} (kode ${error.code})",
                    )
                    runOnUiThread {
                        progressBar.visibility = View.GONE
                        errorText.text = "Halaman gagal dimuat.\n" +
                            "Periksa koneksi lalu coba lagi."
                        errorContainer.visibility = View.VISIBLE
                    }
                }
                return null
            }
        }

        target.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (isPopup) return
                runOnUiThread {
                    errorContainer.visibility = View.GONE
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = 0
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (isPopup) return
                runOnUiThread {
                    progressBar.progress = progress
                    progressBar.visibility =
                        if (progress >= 100) View.GONE else View.VISIBLE
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (isPopup) return
                runOnUiThread { progressBar.visibility = View.GONE }
            }

            override fun onSessionStateChange(
                session: GeckoSession,
                sessionState: GeckoSession.SessionState
            ) {
                if (!isPopup) lastSessionState = sessionState
            }
        }

        target.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                // Judul halaman tidak menimpa nama profil di top bar;
                // host halaman tampil di bawah badge slot.
            }

            override fun onCloseRequest(session: GeckoSession) {
                if (isPopup) dismissPopup() else finish()
            }

            override fun onCrash(session: GeckoSession) {
                showCrashError()
            }

            override fun onKill(session: GeckoSession) {
                showCrashError()
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                saveDownload(response)
            }
        }

        target.permissionDelegate = permissionDelegate(isPopup)
        target.promptDelegate = promptDelegate(isPopup)
    }

    private fun showCrashError() {
        AppLog.log(
            this, AppLog.Category.ERROR,
            "Proses halaman berhenti slot $slot: ${AppLog.hostPath(currentUrl)}",
        )
        runOnUiThread {
            progressBar.visibility = View.GONE
            errorText.text = "Proses halaman berhenti.\nKetuk Coba lagi untuk memuat ulang."
            errorContainer.visibility = View.VISIBLE
        }
    }

    /**
     * Sama seperti varian WebView: http/https selalu tetap di slot,
     * host apa pun. Scheme aplikasi tidak pernah membuka aplikasi
     * native; intent:// diurai ke fallback http/https bila ada.
     * Return null = Gecko melanjutkan load sendiri.
     */
    private fun handleLoadRequest(
        session: GeckoSession,
        uri: String
    ): GeckoResult<AllowOrDeny>? {
        val scheme = Uri.parse(uri).scheme?.lowercase()
        if (scheme in ALLOWED_SCHEMES) return null
        if (scheme == "intent") {
            val fallback = extractIntentFallback(uri)
            if (fallback != null) {
                AppLog.log(
                    this, AppLog.Category.NAV,
                    "intent:// dialihkan ke fallback slot $slot: " +
                        AppLog.hostPath(fallback),
                )
                session.loadUri(fallback)
                return GeckoResult.deny()
            }
        }
        AppLog.log(
            this, AppLog.Category.NAV,
            "Scheme diblokir slot $slot: ${scheme ?: "?"}",
        )
        Toast.makeText(
            this,
            "Link aplikasi diblokir demi isolasi slot",
            Toast.LENGTH_SHORT
        ).show()
        return GeckoResult.deny()
    }

    private fun extractIntentFallback(uri: String): String? {
        // intent://host/path#Intent;scheme=https;S.browser_fallback_url=...;end
        val fragment = uri.substringAfter("#Intent;", "")
        if (fragment.isEmpty()) return null
        var scheme: String? = null
        for (part in fragment.split(";")) {
            when {
                part.startsWith("S.browser_fallback_url=") -> {
                    val raw = part.removePrefix("S.browser_fallback_url=")
                    val decoded = try {
                        URLDecoder.decode(raw, "UTF-8")
                    } catch (e: Exception) {
                        raw
                    }
                    if (decoded.startsWith("http://") || decoded.startsWith("https://")) {
                        return decoded
                    }
                }
                part.startsWith("scheme=") -> scheme = part.removePrefix("scheme=")
            }
        }
        if (scheme == "http" || scheme == "https") {
            val rest = uri.removePrefix("intent://").substringBefore("#Intent;")
            if (rest.isNotEmpty()) return "$scheme://$rest"
        }
        return null
    }

    // ---------------------------------------------------------------
    // Origin peminta (audit S2): popup, izin, dan prompt WAJIB
    // menunjukkan host/origin sebenarnya, bukan hanya nama profil
    // atau "situs ini". Password auth tidak pernah dicatat log.
    // ---------------------------------------------------------------

    /** "https://host[:port]" dari URL, atau penanda tak dikenal. */
    private fun originLabel(url: String?): String {
        if (url.isNullOrBlank()) return "host tidak dikenal"
        return try {
            val uri = Uri.parse(url)
            val host = uri.host
            if (host.isNullOrBlank()) {
                "host tidak dikenal"
            } else {
                val scheme = uri.scheme?.lowercase() ?: "https"
                val port = if (uri.port > 0) ":${uri.port}" else ""
                "$scheme://$host$port"
            }
        } catch (_: Exception) {
            "host tidak dikenal"
        }
    }

    /** Origin halaman sesi ini (utama/popup) sebagai fallback prompt
     *  yang API-nya tidak membawa URI peminta. */
    private fun pageOriginLabel(isPopup: Boolean): String =
        originLabel(if (isPopup) popupUrl ?: currentUrl else currentUrl)

    private fun withOrigin(origin: String, message: String?): String =
        if (message.isNullOrBlank()) {
            "Dari: $origin"
        } else {
            "Dari: $origin\n\n$message"
        }

    // ---------------------------------------------------------------
    // Popup OAuth: sesi kedua, contextId sama, dialog layar penuh
    // ---------------------------------------------------------------

    private fun openPopupSession(): GeckoSession {
        dismissPopup()
        val popup = GeckoSession(sessionSettings())
        attachDelegates(popup, isPopup = true)
        popup.open(GeckoRuntimeHolder.getOrCreate(this))
        popupSession = popup

        val popupView = GeckoView(this)
        popupView.setSession(popup)
        popupView.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        )
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(getColor(R.color.surface))
            setPadding(dp(16), dp(4), dp(4), dp(4))
            addView(TextView(this@WebViewActivity).apply {
                // Header popup menunjukkan origin halaman popup
                // (diperbarui tiap navigasi), bukan hanya nama profil.
                text = "Popup — memuat…"
                popupTitleView = this
                textSize = 16f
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
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setOnClickListener { dismissPopup() }
            })
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(popupView)
        }
        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .create()
        dialog.setOnDismissListener {
            if (popupSession === popup) {
                popupSession = null
                popupUrl = null
                popupTitleView = null
                try {
                    popupView.releaseSession()
                } catch (e: Exception) {
                    // Sudah tertutup.
                }
                popup.close()
            }
        }
        popupDialog = dialog
        dialog.show()
        return popup
    }

    private fun dismissPopup() {
        val dialog = popupDialog
        popupDialog = null
        popupUrl = null
        popupTitleView = null
        if (dialog != null) {
            // popupSession ditutup oleh OnDismissListener dialog.
            dialog.dismiss()
        } else {
            popupSession?.close()
            popupSession = null
        }
    }

    // ---------------------------------------------------------------
    // Izin: kamera / mic / lokasi
    // ---------------------------------------------------------------

    private fun permissionDelegate(
        isPopup: Boolean,
    ): GeckoSession.PermissionDelegate =
        object : GeckoSession.PermissionDelegate {

            override fun onAndroidPermissionsRequest(
                session: GeckoSession,
                permissions: Array<String>?,
                callback: GeckoSession.PermissionDelegate.Callback
            ) {
                val wanted = permissions?.filter {
                    checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                }?.toTypedArray() ?: emptyArray()
                if (wanted.isEmpty()) {
                    callback.grant()
                    return
                }
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.IZIN,
                    "Izin Android diminta slot $slot oleh " +
                        pageOriginLabel(isPopup) + ": " +
                        wanted.joinToString(", ") {
                            it.substringAfterLast('.')
                        },
                )
                pendingAndroidPermCallback = callback
                requestPermissions(wanted, REQ_ANDROID_PERMS)
            }

            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                val result = GeckoResult<Int>()
                // Origin peminta dari API Gecko (perm.uri), bukan
                // tebakan URL halaman: iframe/popup bisa beda host.
                val origin = originLabel(perm.uri)
                val thirdParty = perm.thirdPartyOrigin
                    ?.takeIf { it.isNotBlank() }
                    ?.let { originLabel(it) }
                val originText = if (thirdParty != null &&
                    thirdParty != origin
                ) {
                    "$origin (lewat $thirdParty)"
                } else {
                    origin
                }
                when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> {
                        AppLog.log(
                            this@WebViewActivity, AppLog.Category.IZIN,
                            "Izin lokasi diminta slot $slot oleh $origin",
                        )
                        if (hasLocationPermission()) {
                            askContentPermission(
                                "Izinkan $originText memakai lokasi?",
                                origin,
                                result
                            )
                        } else {
                            pendingContentPermResult = result
                            pendingOriginLabel = originText
                            requestPermissions(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                ),
                                REQ_LOCATION
                            )
                        }
                    }
                    GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                    GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
                        result.complete(
                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                        )
                    else -> askContentPermission(
                        "Izinkan permintaan izin dari $originText?",
                        origin,
                        result
                    )
                }
                return result
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback
            ) {
                val needed = mutableListOf<String>()
                if (!video.isNullOrEmpty() &&
                    checkSelfPermission(Manifest.permission.CAMERA) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    needed += Manifest.permission.CAMERA
                }
                if (!audio.isNullOrEmpty() &&
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    needed += Manifest.permission.RECORD_AUDIO
                }
                val mediaWhat = when {
                    !video.isNullOrEmpty() && !audio.isNullOrEmpty() ->
                        "kamera dan mikrofon"
                    !video.isNullOrEmpty() -> "kamera"
                    else -> "mikrofon"
                }
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.IZIN,
                    "Izin $mediaWhat diminta slot $slot oleh " +
                        AppLog.hostOnly(uri),
                )
                if (needed.isNotEmpty()) {
                    pendingMediaCallback = callback
                    pendingMediaVideo = video
                    pendingMediaAudio = audio
                    pendingOriginLabel = originLabel(uri)
                    requestPermissions(needed.toTypedArray(), REQ_MEDIA)
                    return
                }
                askMediaPermission(video, audio, originLabel(uri), callback)
            }
        }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun askContentPermission(
        message: String,
        origin: String,
        result: GeckoResult<Int>,
    ) {
        val isLocation = message.contains("lokasi")
        IconDialogs.showConfirm(
            context = this,
            iconRes = if (isLocation) R.drawable.ic_location_on
            else R.drawable.ic_lock,
            title = "Izin situs",
            message = message,
            positiveLabel = getString(R.string.allow),
            positiveIconRes = R.drawable.ic_check,
            onCancel = {
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin ${if (isLocation) "lokasi" else "situs"} ditolak " +
                        "slot $slot untuk $origin",
                )
                result.complete(
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                )
            },
        ) {
            AppLog.log(
                this, AppLog.Category.IZIN,
                "Izin ${if (isLocation) "lokasi" else "situs"} diberikan " +
                    "slot $slot ke $origin",
            )
            result.complete(
                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            )
        }
    }

    private fun askMediaPermission(
        video: Array<GeckoSession.PermissionDelegate.MediaSource>?,
        audio: Array<GeckoSession.PermissionDelegate.MediaSource>?,
        origin: String,
        callback: GeckoSession.PermissionDelegate.MediaCallback
    ) {
        val what = when {
            !video.isNullOrEmpty() && !audio.isNullOrEmpty() -> "kamera dan mikrofon"
            !video.isNullOrEmpty() -> "kamera"
            else -> "mikrofon"
        }
        IconDialogs.showConfirm(
            context = this,
            iconRes = if (!video.isNullOrEmpty()) R.drawable.ic_videocam
            else R.drawable.ic_mic,
            title = "Izin situs",
            message = "Izinkan $origin memakai $what?",
            positiveLabel = getString(R.string.allow),
            positiveIconRes = R.drawable.ic_check,
            onCancel = {
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin $what ditolak slot $slot untuk $origin",
                )
                callback.reject()
            },
        ) {
            AppLog.log(
                this, AppLog.Category.IZIN,
                "Izin $what diberikan slot $slot ke $origin",
            )
            callback.grant(video?.firstOrNull(), audio?.firstOrNull())
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val allGranted = grantResults.isNotEmpty() &&
            grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            REQ_ANDROID_PERMS -> {
                val callback = pendingAndroidPermCallback
                pendingAndroidPermCallback = null
                AppLog.log(
                    this, AppLog.Category.IZIN,
                    "Izin Android ${if (allGranted) "diberikan" else "ditolak"} " +
                        "slot $slot: " +
                        permissions.joinToString(", ") {
                            it.substringAfterLast('.')
                        },
                )
                if (allGranted) callback?.grant() else callback?.reject()
            }
            REQ_MEDIA -> {
                val callback = pendingMediaCallback
                val video = pendingMediaVideo
                val audio = pendingMediaAudio
                val origin = pendingOriginLabel ?: pageOriginLabel(false)
                pendingMediaCallback = null
                pendingMediaVideo = null
                pendingMediaAudio = null
                pendingOriginLabel = null
                if (callback != null) {
                    if (allGranted) {
                        askMediaPermission(video, audio, origin, callback)
                    } else {
                        AppLog.log(
                            this, AppLog.Category.IZIN,
                            "Izin kamera/mikrofon ditolak (izin Android) " +
                                "slot $slot",
                        )
                        callback.reject()
                    }
                }
            }
            REQ_LOCATION -> {
                val result = pendingContentPermResult
                val origin = pendingOriginLabel ?: pageOriginLabel(false)
                pendingContentPermResult = null
                pendingOriginLabel = null
                if (result != null) {
                    if (hasLocationPermission()) {
                        askContentPermission(
                            "Izinkan $origin memakai lokasi?",
                            origin,
                            result
                        )
                    } else {
                        AppLog.log(
                            this, AppLog.Category.IZIN,
                            "Izin lokasi ditolak (izin Android) slot $slot",
                        )
                        result.complete(
                            GeckoSession.PermissionDelegate
                                .ContentPermission.VALUE_DENY
                        )
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------
    // Prompt: file, alert, confirm, teks, auth, pilihan, share.
    // Semua dialog prompt menampilkan origin peminta (audit S2):
    // auth dari authOptions.uri, popup dari targetUri, sisanya
    // origin halaman sesi (API prompt itu tidak membawa URI).
    // ---------------------------------------------------------------

    private fun promptDelegate(
        isPopup: Boolean,
    ): GeckoSession.PromptDelegate =
        object : GeckoSession.PromptDelegate {

            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val origin = pageOriginLabel(isPopup)
                AlertDialog.Builder(this@WebViewActivity)
                    .setTitle(prompt.title ?: origin)
                    .setMessage(withOrigin(origin, prompt.message))
                    .setPositiveButton("OK") { _, _ -> result.complete(prompt.dismiss()) }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val origin = pageOriginLabel(isPopup)
                AlertDialog.Builder(this@WebViewActivity)
                    .setTitle(prompt.title ?: origin)
                    .setMessage(withOrigin(origin, prompt.message))
                    .setPositiveButton("OK") { _, _ ->
                        result.complete(
                            prompt.confirm(
                                GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE
                            )
                        )
                    }
                    .setNegativeButton("Batal") { _, _ ->
                        result.complete(
                            prompt.confirm(
                                GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE
                            )
                        )
                    }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onTextPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.TextPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val input = EditText(this@WebViewActivity)
                input.setText(prompt.defaultValue ?: "")
                val origin = pageOriginLabel(isPopup)
                AlertDialog.Builder(this@WebViewActivity)
                    .setTitle(prompt.title ?: origin)
                    .setMessage(withOrigin(origin, prompt.message))
                    .setView(input)
                    .setPositiveButton("OK") { _, _ ->
                        result.complete(prompt.confirm(input.text.toString()))
                    }
                    .setNegativeButton("Batal") { _, _ ->
                        result.complete(prompt.dismiss())
                    }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onAuthPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AuthPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                // Origin auth dari API Gecko; fallback origin halaman.
                // Kredensial TIDAK pernah dicatat log (hanya origin).
                val origin = prompt.authOptions.uri
                    ?.takeIf { it.isNotBlank() }
                    ?.let { originLabel(it) }
                    ?: pageOriginLabel(isPopup)
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.IZIN,
                    "Prompt masuk (HTTP auth) slot $slot dari $origin",
                )
                val container = LinearLayout(this@WebViewActivity)
                container.orientation = LinearLayout.VERTICAL
                val userInput = EditText(this@WebViewActivity)
                userInput.hint = "Nama pengguna"
                userInput.inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_NORMAL
                userInput.setText(prompt.authOptions.username ?: "")
                val passInput = EditText(this@WebViewActivity)
                passInput.hint = "Kata sandi"
                // Password WAJIB dimasking (audit S2).
                passInput.inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
                container.addView(userInput)
                container.addView(passInput)
                AlertDialog.Builder(this@WebViewActivity)
                    .setTitle(prompt.title ?: "Masuk")
                    .setMessage(withOrigin(origin, prompt.message))
                    .setView(container)
                    .setPositiveButton("Masuk") { _, _ ->
                        result.complete(
                            prompt.confirm(
                                userInput.text.toString(),
                                passInput.text.toString()
                            )
                        )
                    }
                    .setNegativeButton("Batal") { _, _ ->
                        result.complete(prompt.dismiss())
                    }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val choices = prompt.choices.filter { !it.separator }
                val labels = choices.map { it.label }.toTypedArray()
                val multiple = prompt.type ==
                    GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE
                val origin = pageOriginLabel(isPopup)
                val title = listOfNotNull(prompt.title, origin)
                    .joinToString("\n")
                if (multiple) {
                    val checked = choices.map { it.selected }.toBooleanArray()
                    AlertDialog.Builder(this@WebViewActivity)
                        .setTitle(title)
                        .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                            checked[which] = isChecked
                        }
                        .setPositiveButton("OK") { _, _ ->
                            val ids = choices.filterIndexed { i, _ -> checked[i] }
                                .map { it.id }.toTypedArray()
                            result.complete(prompt.confirm(ids))
                        }
                        .setNegativeButton("Batal") { _, _ ->
                            result.complete(prompt.dismiss())
                        }
                        .setOnCancelListener { result.complete(prompt.dismiss()) }
                        .show()
                } else {
                    AlertDialog.Builder(this@WebViewActivity)
                        .setTitle(title)
                        .setItems(labels) { _, which ->
                            result.complete(prompt.confirm(choices[which].id))
                        }
                        .setOnCancelListener { result.complete(prompt.dismiss()) }
                        .show()
                }
                return result
            }

            override fun onFilePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.FilePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                pendingFilePrompt?.dismiss()
                pendingFilePrompt = prompt
                pendingFileResult = result
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    val mimes = prompt.mimeTypes?.filter { it.contains("/") }
                    type = when {
                        mimes.isNullOrEmpty() -> "*/*"
                        mimes.size == 1 -> mimes[0]
                        else -> "*/*"
                    }
                    if (!mimes.isNullOrEmpty() && mimes.size > 1) {
                        putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
                    }
                    if (prompt.type ==
                        GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE
                    ) {
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                try {
                    startActivityForResult(
                        Intent.createChooser(
                            intent,
                            "Pilih berkas untuk " +
                                pageOriginLabel(isPopup),
                        ),
                        REQ_FILE
                    )
                } catch (e: Exception) {
                    pendingFilePrompt = null
                    pendingFileResult = null
                    result.complete(prompt.dismiss())
                }
                return result
            }

            override fun onPopupPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.PopupPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                // Popup diizinkan (alur OAuth/login), tetapi origin
                // peminta + host tujuan dicatat dan header jendela
                // popup menampilkan origin halamannya (audit S2),
                // jadi user selalu tahu popup ini milik host apa.
                AppLog.log(
                    this@WebViewActivity, AppLog.Category.NAV,
                    "Popup slot $slot dari " +
                        pageOriginLabel(isPopup) + " ke " +
                        originLabel(prompt.targetUri),
                )
                return GeckoResult.fromValue(
                    prompt.confirm(AllowOrDeny.ALLOW)
                )
            }

            override fun onSharePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.SharePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val text = listOfNotNull(prompt.text, prompt.uri)
                    .joinToString("\n")
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                    prompt.title?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
                }
                try {
                    startActivity(
                        Intent.createChooser(
                            send,
                            "Bagikan dari " + pageOriginLabel(isPopup),
                        )
                    )
                    result.complete(
                        prompt.confirm(
                            GeckoSession.PromptDelegate.SharePrompt.Result.SUCCESS
                        )
                    )
                } catch (e: Exception) {
                    result.complete(
                        prompt.confirm(
                            GeckoSession.PromptDelegate.SharePrompt.Result.FAILURE
                        )
                    )
                }
                return result
            }
        }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_FILE) return
        val prompt = pendingFilePrompt
        val result = pendingFileResult
        pendingFilePrompt = null
        pendingFileResult = null
        if (prompt == null || result == null) return
        if (resultCode != RESULT_OK || data == null) {
            result.complete(prompt.dismiss())
            return
        }
        val uris = mutableListOf<Uri>()
        data.data?.let { uris += it }
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { if (it !in uris) uris += it }
            }
        }
        if (uris.isEmpty()) {
            result.complete(prompt.dismiss())
            return
        }
        // FilePrompt.confirm hanya menerima file URI, jadi salin dulu
        // berkas pilihan ke cache aplikasi (content:// tidak cukup).
        Thread {
            val files = uris.mapNotNull { copyToCache(it) }
            runOnUiThread {
                if (files.isEmpty()) {
                    Toast.makeText(
                        this,
                        "Berkas tidak bisa dibaca",
                        Toast.LENGTH_SHORT
                    ).show()
                    result.complete(prompt.dismiss())
                } else {
                    val chosen = if (prompt.type ==
                        GeckoSession.PromptDelegate.FilePrompt.Type.SINGLE
                    ) {
                        arrayOf(files.first())
                    } else {
                        files.toTypedArray()
                    }
                    result.complete(prompt.confirm(this, chosen))
                }
            }
        }.start()
    }

    private fun copyToCache(uri: Uri): Uri? {
        return try {
            val name = queryDisplayName(uri) ?: "upload-${System.currentTimeMillis()}"
            val dir = File(cacheDir, "uploads").apply { mkdirs() }
            val out = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            } ?: return null
            Uri.fromFile(out)
        } catch (e: Exception) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index)
                else null
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------
    // Download: tulis stream respons Gecko ke folder Download.
    // Tidak membuka ulang URL (session/cookie slot tetap dipakai).
    // ---------------------------------------------------------------

    private fun saveDownload(response: WebResponse) {
        val body = response.body
        if (body == null) {
            AppLog.log(
                this, AppLog.Category.DOWNLOAD,
                "Download gagal slot $slot (respons tanpa isi) dari " +
                    AppLog.hostOnly(response.uri),
            )
            Toast.makeText(this, "Unduhan tidak punya isi", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = downloadFileName(response)
        val mime = response.headers["Content-Type"]
            ?.substringBefore(";")?.trim()
            ?.takeIf { it.contains("/") } ?: "application/octet-stream"
        AppLog.log(
            this, AppLog.Category.DOWNLOAD,
            "Download mulai slot $slot: $fileName dari " +
                AppLog.hostOnly(response.uri),
        )
        Toast.makeText(this, "Mengunduh $fileName…", Toast.LENGTH_SHORT).show()
        Thread {
            val ok = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS
                        )
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: throw IllegalStateException("MediaStore menolak")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        body.use { it.copyTo(out) }
                    } ?: throw IllegalStateException("Stream tujuan kosong")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS
                    )
                    dir.mkdirs()
                    File(dir, fileName).outputStream().use { out ->
                        body.use { it.copyTo(out) }
                    }
                }
                true
            } catch (e: Exception) {
                false
            }
            AppLog.log(
                this@WebViewActivity, AppLog.Category.DOWNLOAD,
                if (ok) "Download selesai slot $slot: $fileName"
                else "Download gagal slot $slot: $fileName",
            )
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) "Unduhan selesai: $fileName"
                    else "Unduhan gagal: $fileName",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun downloadFileName(response: WebResponse): String {
        val disposition = response.headers["Content-Disposition"]
        if (disposition != null) {
            val match = Regex("""filename\*?=(?:UTF-8''|")?([^";]+)""")
                .find(disposition)
            val raw = match?.groupValues?.getOrNull(1)?.trim()?.trim('"')
            if (!raw.isNullOrBlank()) {
                val decoded = try {
                    URLDecoder.decode(raw, "UTF-8")
                } catch (e: Exception) {
                    raw
                }
                return decoded.replace(Regex("[^A-Za-z0-9._-]"), "_")
            }
        }
        val last = Uri.parse(response.uri).lastPathSegment
        if (!last.isNullOrBlank()) {
            return last.replace(Regex("[^A-Za-z0-9._-]"), "_")
        }
        return "unduhan-${System.currentTimeMillis()}"
    }

    companion object {
        const val EXTRA_PROFILE_ID = "profile_id"
        const val EXTRA_PROFILE_NAME = "profile_name"
        const val EXTRA_URL = "url"
        const val EXTRA_SLOT = "slot"
        const val EXTRA_SERVICE_KEY = "service_key"

        private const val STATE_SESSION = "gecko_session_state"
        private const val REQ_FILE = 4101
        private const val REQ_ANDROID_PERMS = 4102
        private const val REQ_MEDIA = 4103
        private const val REQ_LOCATION = 4104

        private val ALLOWED_SCHEMES = setOf(
            "http", "https", "about", "data", "blob", "file"
        )
    }
}
