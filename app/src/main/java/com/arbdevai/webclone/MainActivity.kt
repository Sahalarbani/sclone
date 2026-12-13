package com.arbdevai.webclone

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Proses main. TIDAK PERNAH membuat WebView — hanya daftar profil,
 * katalog layanan, log debug, buat/hapus profil, dan me-launch subclass
 * Activity slot profil itu. Semua data web tinggal di proses
 * `:web<N>` masing-masing (webview) / contextId slot (gecko).
 *
 * UI: design system light, ikon brand/simbol dibundel offline, navbar
 * floating 3 tab (Profil/Layanan/Debug) dalam satu activity. Semua
 * tombol berikon; dialog memakai dialog custom berikon (IconDialogs).
 */
class MainActivity : Activity() {

    private enum class Tab { PROFILES, SERVICES, DEBUG }

    private enum class LogFilter { ALL, SLOT, NAV, ERROR }

    private lateinit var store: ProfileStore
    private lateinit var emptyView: View
    private lateinit var searchInput: EditText
    private lateinit var searchClear: ImageButton
    private lateinit var serviceSearchInput: EditText
    private lateinit var serviceSearchClear: ImageButton
    private var profiles: List<Profile> = emptyList()
    private var visibleProfiles: List<Profile> = emptyList()
    // Folder layanan yang sedang dibuka di tab Profil (null = home).
    // Kunci folder: "svc:<serviceKey>" layanan bawaan,
    // "custom:<host>" situs custom per domain (lihat folderKeyOf).
    // Toggle grid/daftar lama dihapus di 0.5.2: home folder dan isi
    // folder sama-sama grid 2 kolom sesuai desain yang disetujui;
    // mode daftar akan merusak konsep folder dan membingungkan.
    private var openFolderKey: String? = null
    private var currentTab = Tab.PROFILES
    private var logFilter = LogFilter.ALL
    // Keadaan kartu Pembaruan (tab Info & Log, flavor gecko saja).
    private var updateHandle: UpdateManager.DownloadHandle? = null
    private var updateChecking = false
    private var updateStatusOverride: String? = null
    private var visibleLogs: List<AppLog.Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProfileStore(this)
        emptyView = findViewById(R.id.empty_view)
        findViewById<ImageButton>(R.id.folder_back)
            .setOnClickListener { closeFolder() }
        searchInput = findViewById(R.id.search_input)
        searchClear = findViewById(R.id.search_clear)
        serviceSearchInput = findViewById(R.id.service_search_input)
        serviceSearchClear = findViewById(R.id.service_search_clear)

        findViewById<View>(R.id.add_button).setOnClickListener { showServicePicker() }
        // Ketuk kartu profil membuka profil; tekan lama membuka menu
        // bawah profil — TIDAK langsung hapus (berbahaya: salah tekan
        // = profil hilang). Hapus hanya lewat menu + konfirmasi.
        // Listener dipasang per kartu di bindProfileCard().
        searchInput.addTextChangedListener(simpleWatcher { text ->
            searchClear.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            applyFilter()
        })
        searchClear.setOnClickListener { searchInput.setText("") }
        serviceSearchInput.addTextChangedListener(simpleWatcher { text ->
            serviceSearchClear.visibility =
                if (text.isEmpty()) View.GONE else View.VISIBLE
            renderServices()
        })
        serviceSearchClear.setOnClickListener { serviceSearchInput.setText("") }

        findViewById<View>(R.id.tab_profiles).setOnClickListener {
            // Ketuk tab Profil saat sudah di dalam folder = kembali
            // ke home folder; dari tab lain, keadaan folder dipertahankan.
            if (currentTab == Tab.PROFILES && openFolderKey != null) {
                closeFolder()
            } else {
                selectTab(Tab.PROFILES)
            }
        }
        findViewById<View>(R.id.tab_services).setOnClickListener { selectTab(Tab.SERVICES) }
        findViewById<View>(R.id.tab_debug).setOnClickListener { selectTab(Tab.DEBUG) }

        findViewById<View>(R.id.filter_all).setOnClickListener { setLogFilter(LogFilter.ALL) }
        findViewById<View>(R.id.filter_slot).setOnClickListener { setLogFilter(LogFilter.SLOT) }
        findViewById<View>(R.id.filter_nav).setOnClickListener { setLogFilter(LogFilter.NAV) }
        findViewById<View>(R.id.filter_error).setOnClickListener { setLogFilter(LogFilter.ERROR) }
        findViewById<ImageButton>(R.id.debug_refresh).setOnClickListener { refreshDebug() }
        findViewById<View>(R.id.debug_copy).setOnClickListener { copyLogs() }
        findViewById<View>(R.id.debug_clear).setOnClickListener { confirmClearLogs() }
        setupUpdateCard()

        // Pulihkan keadaan UI sesudah rekreasi/proses mati (audit
        // T5): tab, folder terbuka, pencarian, filter log. Rotasi
        // biasa tidak me-recreate (configChanges flavor gecko).
        if (savedInstanceState != null) {
            openFolderKey = savedInstanceState.getString(STATE_FOLDER)
            logFilter = try {
                LogFilter.valueOf(
                    savedInstanceState.getString(STATE_LOG_FILTER) ?: "ALL"
                )
            } catch (_: Exception) {
                LogFilter.ALL
            }
            savedInstanceState.getString(STATE_SEARCH)?.let {
                if (it.isNotEmpty()) searchInput.setText(it)
            }
            savedInstanceState.getString(STATE_SERVICE_SEARCH)?.let {
                if (it.isNotEmpty()) serviceSearchInput.setText(it)
            }
        }
        findViewById<View>(R.id.licenses_button).setOnClickListener {
            showLicenses()
        }
        renderServices()
        val restoredTab = try {
            Tab.valueOf(savedInstanceState?.getString(STATE_TAB) ?: "PROFILES")
        } catch (_: Exception) {
            Tab.PROFILES
        }
        selectTab(restoredTab)
        maybeAutoCheckUpdate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, currentTab.name)
        outState.putString(STATE_FOLDER, openFolderKey)
        outState.putString(STATE_LOG_FILTER, logFilter.name)
        outState.putString(STATE_SEARCH, searchInput.text.toString())
        outState.putString(
            STATE_SERVICE_SEARCH, serviceSearchInput.text.toString(),
        )
    }

    private fun isAlive(): Boolean = !isFinishing && !isDestroyed

    private fun showLicenses() {
        AlertDialog.Builder(this)
            .setTitle(R.string.licenses_title)
            .setMessage(R.string.licenses_summary)
            .setPositiveButton("OK", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (currentTab == Tab.DEBUG) refreshDebug()
        // Izin install / file pending bisa berubah selagi di Settings.
        refreshUpdateCard()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back dari folder kembali ke home, tidak keluar aplikasi.
        // Back dari home (atau tab lain) perilaku normal.
        if (currentTab == Tab.PROFILES && openFolderKey != null) {
            closeFolder()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun simpleWatcher(onChange: (String) -> Unit): TextWatcher =
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                onChange(s?.toString() ?: "")
            }
        }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        findViewById<View>(R.id.section_profiles).visibility =
            if (tab == Tab.PROFILES) View.VISIBLE else View.GONE
        findViewById<View>(R.id.section_services).visibility =
            if (tab == Tab.SERVICES) View.VISIBLE else View.GONE
        findViewById<View>(R.id.section_debug).visibility =
            if (tab == Tab.DEBUG) View.VISIBLE else View.GONE
        styleTab(R.id.tab_profiles_pill, R.id.tab_profiles_icon, R.id.tab_profiles_label,
            tab == Tab.PROFILES)
        styleTab(R.id.tab_services_pill, R.id.tab_services_icon, R.id.tab_services_label,
            tab == Tab.SERVICES)
        styleTab(R.id.tab_debug_pill, R.id.tab_debug_icon, R.id.tab_debug_label,
            tab == Tab.DEBUG)
        // Keadaan terpilih untuk TalkBack (audit S11).
        findViewById<View>(R.id.tab_profiles).isSelected =
            tab == Tab.PROFILES
        findViewById<View>(R.id.tab_services).isSelected =
            tab == Tab.SERVICES
        findViewById<View>(R.id.tab_debug).isSelected = tab == Tab.DEBUG
        if (tab == Tab.DEBUG) refreshDebug()
    }

    private fun styleTab(pillId: Int, iconId: Int, labelId: Int, active: Boolean) {
        findViewById<View>(pillId).background =
            if (active) getDrawable(R.drawable.bg_tab_active) else null
        val color = getColor(if (active) R.color.accent else R.color.ink_secondary)
        findViewById<ImageView>(iconId).setColorFilter(color)
        findViewById<TextView>(labelId).setTextColor(color)
    }

    // ---------------------------------------------------------------
    // Tab Profil
    // ---------------------------------------------------------------

    private fun refresh() {
        profiles = store.list()
        findViewById<TextView>(R.id.slot_chip_text).text =
            "${profiles.size}/${ProfileStore.MAX_SLOTS} profil"
        applyFilter()
    }

    /**
     * Satu-satunya jalur render tab Profil, tiga keadaan:
     * 1. Folder terbuka (pencarian kosong): header folder + grid akun
     *    2 kolom + kartu "+ Akun baru". Folder yang akun terakhirnya
     *    dihapus/edit pindah domain tidak ditemukan lagi -> otomatis
     *    kembali home dan foldernya hilang.
     * 2. Pencarian terisi: hasil akun grid 2 kolom (nama layanan
     *    terlihat di kartu), ketuk langsung membuka profil tanpa
     *    masuk folder. Mengosongkan pencarian kembali ke folder home.
     * 3. Home: satu kartu folder per layanan/domain, dikelompokkan
     *    AI / Sosial / Custom, kategori kosong disembunyikan.
     */
    private fun applyFilter() {
        val query = searchInput.text.toString().trim().lowercase()
        visibleProfiles = if (query.isEmpty()) {
            profiles
        } else {
            profiles.filter { profile ->
                val service = Services.byKey(profile.serviceKey)
                profile.name.lowercase().contains(query) ||
                    (service?.name?.lowercase()?.contains(query) == true) ||
                    folderDisplayNameOf(profile).lowercase().contains(query) ||
                    domainOf(profile.url).lowercase().contains(query)
            }
        }
        val folder = if (query.isEmpty() && openFolderKey != null) {
            foldersOf(profiles).firstOrNull { it.key == openFolderKey }
        } else {
            null
        }
        if (query.isEmpty() && openFolderKey != null && folder == null) {
            openFolderKey = null
        }
        val inFolder = folder != null
        findViewById<View>(R.id.home_header).visibility =
            if (inFolder) View.GONE else View.VISIBLE
        findViewById<View>(R.id.chip_row).visibility =
            if (inFolder) View.GONE else View.VISIBLE
        findViewById<View>(R.id.search_row).visibility =
            if (inFolder) View.GONE else View.VISIBLE
        findViewById<View>(R.id.add_container).visibility =
            if (inFolder) View.GONE else View.VISIBLE
        val folderHeader = findViewById<View>(R.id.folder_header)
        folderHeader.visibility = if (inFolder) View.VISIBLE else View.GONE
        if (folder != null) {
            applyFolderTile(
                folderHeader.findViewById(R.id.folder_header_tile),
                folderHeader.findViewById(R.id.folder_header_tile_icon),
                folder,
            )
            folderHeader.findViewById<TextView>(R.id.folder_title).text =
                folder.displayName
            folderHeader.findViewById<TextView>(R.id.folder_subtitle).text =
                "${folder.accounts.size} akun • ${folder.domain}"
        }
        val container = findViewById<LinearLayout>(R.id.profiles_container)
        container.removeAllViews()
        val empty = when {
            folder != null -> {
                renderFolder(container, folder)
                false
            }
            query.isNotEmpty() -> {
                if (visibleProfiles.isNotEmpty()) {
                    renderSearchResults(container)
                }
                visibleProfiles.isEmpty()
            }
            else -> {
                if (profiles.isNotEmpty()) renderHomeFolders(container)
                profiles.isEmpty()
            }
        }
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        findViewById<View>(R.id.profile_scroll).visibility =
            if (empty) View.GONE else View.VISIBLE
        if (empty) {
            val searching = query.isNotEmpty()
            findViewById<ImageView>(R.id.empty_icon).setImageResource(
                if (searching) R.drawable.ic_search else R.drawable.ic_person_add,
            )
            findViewById<TextView>(R.id.empty_title).setText(
                if (searching) R.string.main_no_result_title else R.string.main_empty_title,
            )
            findViewById<TextView>(R.id.empty_desc).setText(
                if (searching) R.string.main_no_result else R.string.main_empty,
            )
        }
    }

    private fun openFolder(key: String) {
        openFolderKey = key
        val folder = foldersOf(profiles).firstOrNull { it.key == key }
        if (folder != null) {
            AppLog.log(
                this, AppLog.Category.SISTEM,
                "Folder layanan dibuka: ${folder.displayName} " +
                    "(${folder.accounts.size} akun)",
            )
        }
        if (searchInput.text.isNotEmpty()) {
            // Watcher pencarian yang me-render keadaan folder.
            searchInput.setText("")
        } else {
            applyFilter()
        }
        findViewById<View>(R.id.profile_scroll).scrollTo(0, 0)
    }

    private fun closeFolder() {
        openFolderKey = null
        applyFilter()
        findViewById<View>(R.id.profile_scroll).scrollTo(0, 0)
    }

    // Logika folder murni di PureLogic (ter-unit-test, audit S9);
    // di sini hanya delegasi supaya pemanggil tidak berubah.
    private fun sortedAccounts(accounts: List<Profile>): List<Profile> =
        PureLogic.sortedAccounts(accounts)

    private fun foldersOf(all: List<Profile>): List<ServiceFolder> =
        PureLogic.foldersOf(all, getString(R.string.category_custom))

    private fun folderKeyOf(profile: Profile): String =
        PureLogic.folderKeyOf(profile)

    private fun folderDisplayNameOf(profile: Profile): String =
        PureLogic.folderDisplayNameOf(profile)

    private fun hostOf(url: String): String = PureLogic.hostOf(url)

    /** Ikon cache custom pertama yang punya di folder ini, atau null. */
    private fun customIconForFolder(folder: ServiceFolder): Bitmap? {
        if (folder.category != ServiceCategory.CUSTOM) return null
        for (account in folder.accounts) {
            val icon = CustomIcons.load(this, account.id)
            if (icon != null) return icon
        }
        return null
    }

    private fun applyFolderTile(
        tile: FrameLayout,
        icon: ImageView,
        folder: ServiceFolder,
    ) {
        ServiceTile.applyProfile(
            tile, icon, folder.service, customIconForFolder(folder),
        )
    }

    /**
     * Home: folder per kategori AI / Sosial / Custom (header berikon
     * + jumlah LAYANAN), grid 2 kolom. Urutan folder bawaan mengikuti
     * katalog layanan (stabil, tidak lompat-lompat), custom per nama.
     */
    private fun renderHomeFolders(container: LinearLayout) {
        val folders = foldersOf(profiles)
        val sections = listOf(
            Triple(
                ServiceCategory.AI, getString(R.string.category_ai),
                R.drawable.ic_smart_toy,
            ),
            Triple(
                ServiceCategory.SOCIAL, getString(R.string.category_social),
                R.drawable.ic_group,
            ),
            Triple(
                ServiceCategory.CUSTOM, getString(R.string.category_custom),
                R.drawable.ic_language,
            ),
        )
        for ((category, label, iconRes) in sections) {
            val items = folders.filter { it.category == category }
                .sortedWith(
                    compareBy<ServiceFolder> { folder ->
                        val index = Services.ALL.indexOfFirst {
                            it.key == folder.service?.key &&
                                folder.category != ServiceCategory.CUSTOM
                        }
                        if (index >= 0) index else Int.MAX_VALUE
                    }.thenBy { it.displayName.lowercase() }
                        .thenBy { it.domain.lowercase() },
                )
            if (items.isEmpty()) continue
            container.addView(categoryHeader(label, iconRes, items.size))
            twoColumnRows(
                container,
                items.map { folder ->
                    { parent: LinearLayout -> folderCard(parent, folder) }
                },
            )
        }
    }

    /** Isi folder: grid akun 2 kolom + kartu tambah akun di akhir. */
    private fun renderFolder(container: LinearLayout, folder: ServiceFolder) {
        val builders = folder.accounts.map { profile ->
            { parent: LinearLayout ->
                profileCard(parent, profile, showService = false)
            }
        } + listOf<(LinearLayout) -> View>(
            { parent -> addAccountCard(parent, folder) },
        )
        twoColumnRows(container, builders)
    }

    /** Hasil pencarian: grid akun 2 kolom, nama layanan terlihat. */
    private fun renderSearchResults(container: LinearLayout) {
        val items = sortedAccounts(visibleProfiles)
        container.addView(
            categoryHeader(
                getString(R.string.search_results_title),
                R.drawable.ic_search,
                items.size,
            ),
        )
        twoColumnRows(
            container,
            items.map { profile ->
                { parent: LinearLayout ->
                    profileCard(parent, profile, showService = true)
                }
            },
        )
    }

    /**
     * Baris grid 2 kolom, gap 12, sel kosong penyeimbang di akhir.
     * Tinggi baris wrap_content di dalam ScrollView, jadi root kartu
     * WAJIB wrap_content (match_parent kolaps tidak terlihat, bug
     * 0.5.2; dijaga scripts/verify_grid_layouts.py). Tinggi kartu
     * sebaris disamakan setelah layout ke kartu tertinggi supaya
     * folder/akun/tambah-akun seragam di semua skala font.
     */
    private fun twoColumnRows(
        container: LinearLayout,
        builders: List<(LinearLayout) -> View>,
    ) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        for (row in builders.chunked(2)) {
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(12) }
            }
            val cards = mutableListOf<View>()
            for (index in 0 until 2) {
                if (index > 0) {
                    layout.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(12), 1)
                    })
                }
                val builder = row.getOrNull(index)
                if (builder == null) {
                    layout.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                        )
                    })
                } else {
                    val card = builder(layout)
                    cards.add(card)
                    layout.addView(card)
                }
            }
            if (cards.size > 1) {
                layout.post {
                    val tallest = cards.maxOf { it.height }
                    if (tallest > 0) {
                        for (card in cards) {
                            if (card.height != tallest) {
                                card.layoutParams.height = tallest
                                card.requestLayout()
                            }
                        }
                    }
                }
            }
            container.addView(layout)
        }
    }

    private fun folderCard(parent: LinearLayout, folder: ServiceFolder): View {
        val card = LayoutInflater.from(this)
            .inflate(R.layout.item_folder_grid, parent, false)
        applyFolderTile(
            card.findViewById(R.id.folder_tile),
            card.findViewById(R.id.folder_tile_icon),
            folder,
        )
        card.findViewById<TextView>(R.id.folder_name).text = folder.displayName
        card.findViewById<TextView>(R.id.folder_domain).text = folder.domain
        card.findViewById<TextView>(R.id.folder_count).text =
            "${folder.accounts.size} akun"
        card.contentDescription =
            "Buka folder ${folder.displayName}, " +
                "${folder.accounts.size} akun, ${folder.domain}"
        card.setOnClickListener { openFolder(folder.key) }
        return card
    }

    /** Kartu "+ Akun baru" bergaris putus-putus di dalam folder. */
    private fun addAccountCard(
        parent: LinearLayout,
        folder: ServiceFolder,
    ): View {
        val card = LayoutInflater.from(this)
            .inflate(R.layout.item_add_account_grid, parent, false)
        card.contentDescription =
            getString(R.string.cd_add_account, folder.displayName)
        card.setOnClickListener {
            val service = folder.service ?: Services.CUSTOM
            if (folder.category == ServiceCategory.CUSTOM) {
                // Custom: domain folder terisi awal di dialog.
                val host = folder.key.removePrefix("custom:")
                showAddDialog(
                    service = Services.CUSTOM,
                    displayName = folder.displayName,
                    initialName = folder.displayName,
                    initialUrl = if (host.isBlank()) "https://" else "https://$host",
                    tileIcon = customIconForFolder(folder),
                    followFolder = true,
                )
            } else {
                showAddDialog(
                    service = service,
                    displayName = folder.displayName,
                    followFolder = true,
                )
            }
        }
        return card
    }

    private fun profileCard(
        parent: LinearLayout,
        profile: Profile,
        showService: Boolean,
    ): View {
        val card = LayoutInflater.from(this)
            .inflate(R.layout.item_profile_grid, parent, false)
        bindProfileCard(card, profile, showService)
        return card
    }

    /**
     * Isi kartu akun grid: ketuk membuka profil, tekan lama dan titik
     * tiga membuka menu yang sama. Nama layanan hanya tampil di hasil
     * pencarian (di folder sudah jelas dari header folder).
     */
    private fun bindProfileCard(
        card: View,
        profile: Profile,
        showService: Boolean,
    ) {
        ServiceTile.applyProfile(
            card.findViewById(R.id.grid_profile_tile),
            card.findViewById(R.id.grid_profile_tile_icon),
            Services.byKey(profile.serviceKey),
            customIconFor(profile),
        )
        card.findViewById<TextView>(R.id.grid_profile_name).text = profile.name
        val serviceView =
            card.findViewById<TextView>(R.id.grid_profile_service)
        serviceView.visibility = if (showService) View.VISIBLE else View.GONE
        if (showService) serviceView.text = folderDisplayNameOf(profile)
        card.findViewById<TextView>(R.id.grid_profile_domain).text =
            domainOf(profile.url)
        card.findViewById<TextView>(R.id.grid_profile_slot).text =
            "Slot ${profile.slot}"
        // Deskripsi kartu utuh + menu menyebut nama profil (S11).
        card.contentDescription =
            "Buka profil ${profile.name}, " +
                "${folderDisplayNameOf(profile)}, " +
                "${domainOf(profile.url)}, slot ${profile.slot}. " +
                "Tekan lama untuk menu."
        card.findViewById<ImageButton>(R.id.grid_profile_menu).apply {
            contentDescription = "Menu profil ${profile.name}"
            setOnClickListener { showProfileMenu(profile) }
        }
        card.setOnClickListener { openProfile(profile) }
        card.setOnLongClickListener {
            showProfileMenu(profile)
            true
        }
    }

    /** Ikon cache situs profil custom, atau null (fallback simbol). */
    private fun customIconFor(profile: Profile) =
        if (profile.serviceKey == Services.CUSTOM_KEY) {
            CustomIcons.load(this, profile.id)
        } else {
            null
        }

    private fun showServicePicker() {
        val view = LayoutInflater.from(this)
            .inflate(R.layout.dialog_service_picker, null)
        val list = view.findViewById<ListView>(R.id.picker_list)
        list.adapter = ServiceAdapter(Services.ALL)
        val dialog = AlertDialog.Builder(this).setView(view).create()
        view.findViewById<View>(R.id.picker_close)
            .setOnClickListener { dialog.dismiss() }
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            showAddDialog(Services.ALL[position])
        }
        dialog.show()
    }

    /**
     * Dialog buat profil. Dari picker/tab Layanan: bawaan layanan itu.
     * Dari kartu "+ Akun baru" di folder ([followFolder]): langsung
     * layanan folder itu (custom: domain folder terisi awal), dan
     * sesudah dibuat tampilan mengikuti folder profil baru itu.
     */
    private fun showAddDialog(
        service: Service,
        displayName: String = service.name,
        initialName: String = service.name,
        initialUrl: String = service.url,
        tileIcon: Bitmap? = null,
        followFolder: Boolean = false,
    ) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_profile, null)
        if (tileIcon != null) {
            ServiceTile.applyProfile(
                view.findViewById(R.id.add_tile),
                view.findViewById(R.id.add_tile_icon),
                service,
                tileIcon,
            )
        } else {
            ServiceTile.apply(
                view.findViewById(R.id.add_tile),
                view.findViewById(R.id.add_tile_icon),
                service,
            )
        }
        view.findViewById<TextView>(R.id.add_title).text =
            "Profil baru — $displayName"
        view.findViewById<TextView>(R.id.add_domain).text =
            domainOf(initialUrl).ifBlank { displayName }
        val nameInput = view.findViewById<EditText>(R.id.profile_name_input)
        val urlInput = view.findViewById<EditText>(R.id.profile_url_input)
        nameInput.setText(initialName)
        urlInput.setText(initialUrl)
        val dialog = AlertDialog.Builder(this).setView(view).create()
        view.findViewById<View>(R.id.add_cancel)
            .setOnClickListener { dialog.dismiss() }
        val errorView = view.findViewById<TextView>(R.id.add_error)
        view.findViewById<View>(R.id.add_create).setOnClickListener {
            // Validasi SEBELUM dialog ditutup (audit S14): nama/URL
            // invalid menampilkan error inline dan isian tidak
            // hilang; tidak ada yang tersimpan.
            val input = PureLogic.validateProfileInput(
                nameInput.text.toString(),
                urlInput.text.toString(),
            )
            if (input is PureLogic.ProfileInput.Invalid) {
                errorView.text = input.message
                errorView.visibility = View.VISIBLE
                return@setOnClickListener
            }
            val valid = input as PureLogic.ProfileInput.Valid
            val profile = store.add(service.key, valid.name, valid.url)
            if (profile == null) {
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Buat profil ${service.name} ditolak: slot penuh " +
                        "(${ProfileStore.MAX_SLOTS}/${ProfileStore.MAX_SLOTS})",
                )
                // Dialog tetap terbuka: isian user tidak hilang.
                errorView.text =
                    "Profil penuh: maksimal ${ProfileStore.MAX_SLOTS} " +
                        "profil. Hapus satu profil dulu, lalu ketuk " +
                        "Buat lagi."
                errorView.visibility = View.VISIBLE
            } else {
                dialog.dismiss()
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Profil dibuat: ${profile.name} (${service.name}) " +
                        "slot ${profile.slot} host ${AppLog.hostOnly(profile.url)}",
                )
                Toast.makeText(
                    this, "Profil dibuat (slot ${profile.slot})", Toast.LENGTH_SHORT,
                ).show()
                if (followFolder) {
                    // Tetap di folder layanan itu (atau ikuti domain
                    // baru bila URL custom diubah di dialog).
                    openFolderKey = folderKeyOf(profile)
                }
                refresh()
                // Profil custom: ambil ikon dari situsnya sendiri di
                // background; kartu diperbarui sesudah ikon siap.
                // Gagal ambil ikon tidak menggagalkan profil.
                if (service.key == Services.CUSTOM_KEY) {
                    CustomIcons.fetchAsync(this, profile) { if (isAlive()) refresh() }
                }
            }
        }
        dialog.show()
    }

    private fun normalizeUrl(raw: String): String =
        PureLogic.normalizeUrl(raw)

    /** Menu bawah profil (tekan lama / tombol titik tiga di kartu). */
    private fun showProfileMenu(profile: Profile) {
        val service = Services.byKey(profile.serviceKey)
        val subtitle = listOfNotNull(
            service?.name,
            "Slot ${profile.slot}",
            domainOf(profile.url).takeIf { it.isNotBlank() },
        ).joinToString(" • ")
        IconDialogs.showMenu(
            context = this,
            title = profile.name,
            subtitle = subtitle,
            items = listOf(
                IconDialogs.MenuItem(
                    R.drawable.ic_open_in_browser,
                    getString(R.string.menu_open_profile),
                ) { openProfile(profile, fromMenu = true) },
                IconDialogs.MenuItem(
                    R.drawable.ic_edit,
                    getString(R.string.edit_profile),
                ) { showEditDialog(profile) },
                IconDialogs.MenuItem(
                    R.drawable.ic_content_copy,
                    getString(R.string.menu_duplicate_profile),
                ) { confirmDuplicate(profile) },
                IconDialogs.MenuItem(
                    R.drawable.ic_lock,
                    getString(R.string.menu_clear_slot_data),
                    destructive = true,
                ) { confirmClearSlotData(profile) },
                IconDialogs.MenuItem(
                    R.drawable.ic_delete,
                    getString(R.string.menu_delete_profile),
                    destructive = true,
                ) { confirmDelete(profile) },
            ),
        )
    }

    private fun categoryLabel(category: ServiceCategory?): String = when (category) {
        ServiceCategory.AI -> getString(R.string.category_ai)
        ServiceCategory.SOCIAL -> getString(R.string.category_social)
        ServiceCategory.CUSTOM -> getString(R.string.category_custom)
        null -> "-"
    }

    /**
     * Edit nama + URL. Layanan/kategori/slot terkunci (info saja).
     * Mengubah URL menampilkan peringatan di dialog dan butuh
     * konfirmasi lanjut, karena session login tetap di slot itu.
     */
    private fun showEditDialog(profile: Profile) {
        val service = Services.byKey(profile.serviceKey)
        val view = LayoutInflater.from(this)
            .inflate(R.layout.dialog_edit_profile, null)
        ServiceTile.applyProfile(
            view.findViewById(R.id.edit_tile),
            view.findViewById(R.id.edit_tile_icon),
            service,
            customIconFor(profile),
        )
        // Muat ulang ikon hanya untuk profil custom, memakai URL
        // tersimpan (URL yang sedang diedit baru berlaku sesudah
        // disimpan, dan saat itu ikon dimuat ulang otomatis).
        val reloadIcon = view.findViewById<View>(R.id.edit_reload_icon)
        if (profile.serviceKey == Services.CUSTOM_KEY) {
            reloadIcon.visibility = View.VISIBLE
            reloadIcon.setOnClickListener {
                Toast.makeText(
                    this, R.string.icon_reloading, Toast.LENGTH_SHORT,
                ).show()
                CustomIcons.fetchAsync(this, profile) { ok ->
                    ServiceTile.applyProfile(
                        view.findViewById(R.id.edit_tile),
                        view.findViewById(R.id.edit_tile_icon),
                        service,
                        customIconFor(profile),
                    )
                    Toast.makeText(
                        this,
                        if (ok) R.string.icon_reloaded
                        else R.string.icon_reload_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                    refresh()
                }
            }
        }
        view.findViewById<TextView>(R.id.edit_domain).text = domainOf(profile.url)
        view.findViewById<TextView>(R.id.edit_locked_info).text =
            "Layanan terkunci: ${service?.name ?: profile.serviceKey} " +
                "(${categoryLabel(service?.category)}) • Slot ${profile.slot}. " +
                "Layanan, kategori, dan slot tidak bisa diganti."
        val nameInput = view.findViewById<EditText>(R.id.edit_name_input)
        val urlInput = view.findViewById<EditText>(R.id.edit_url_input)
        val warning = view.findViewById<View>(R.id.edit_url_warning)
        nameInput.setText(profile.name)
        urlInput.setText(profile.url)
        urlInput.addTextChangedListener(simpleWatcher { text ->
            warning.visibility =
                if (normalizeUrl(text) != profile.url) View.VISIBLE else View.GONE
        })
        val dialog = AlertDialog.Builder(this).setView(view).create()
        view.findViewById<View>(R.id.edit_cancel)
            .setOnClickListener { dialog.dismiss() }
        val editError = view.findViewById<TextView>(R.id.edit_error)
        view.findViewById<View>(R.id.edit_save).setOnClickListener {
            // Validasi nama + URL sebelum dialog ditutup (audit
            // S14): error inline, tidak ada yang tersimpan.
            val input = PureLogic.validateProfileInput(
                nameInput.text.toString(),
                urlInput.text.toString(),
            )
            if (input is PureLogic.ProfileInput.Invalid) {
                editError.text = input.message
                editError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            val valid = input as PureLogic.ProfileInput.Valid
            val name = valid.name
            val url = valid.url
            val urlChanged = url != profile.url
            val save = {
                val updated = store.update(profile.id, name, url)
                dialog.dismiss()
                if (updated == null) {
                    AppLog.log(
                        this, AppLog.Category.PROFIL,
                        "Edit profil gagal: ${profile.name} slot ${profile.slot} " +
                            "sudah tidak ada",
                    )
                    Toast.makeText(
                        this, "Profil sudah tidak ada.", Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    AppLog.log(
                        this, AppLog.Category.PROFIL,
                        "Profil diedit: ${updated.name} slot ${updated.slot} " +
                            "host ${AppLog.hostOnly(updated.url)} " +
                            if (urlChanged) "(URL diubah)" else "(URL tidak berubah)",
                    )
                    Toast.makeText(
                        this, "Profil disimpan.", Toast.LENGTH_SHORT,
                    ).show()
                    if (openFolderKey != null) {
                        // Edit dari dalam folder: ikuti akunnya bila
                        // URL custom pindah domain/folder.
                        openFolderKey = folderKeyOf(updated)
                    }
                    refresh()
                    // URL custom berubah: ikon lama dibuang supaya
                    // tidak menyesatkan, lalu ikon URL baru dimuat;
                    // sampai berhasil tampil fallback ikon bahasa.
                    if (urlChanged &&
                        updated.serviceKey == Services.CUSTOM_KEY
                    ) {
                        CustomIcons.delete(this, updated.id)
                        refresh()
                        CustomIcons.fetchAsync(this, updated) { if (isAlive()) refresh() }
                    }
                }
            }
            if (urlChanged) {
                // Konfirmasi lanjut di atas dialog edit; Batal kembali
                // ke dialog edit (belum tersimpan).
                IconDialogs.showConfirm(
                    context = this,
                    iconRes = R.drawable.ic_warning,
                    title = "URL diubah, lanjut?",
                    message = getString(R.string.edit_url_warning),
                    positiveLabel = "Tetap simpan",
                    positiveIconRes = R.drawable.ic_check,
                    destructive = true,
                ) { save() }
            } else {
                save()
            }
        }
        dialog.show()
    }

    /**
     * Duplikat ke slot bebas terendah. Data/session TIDAK disalin:
     * slot baru kosong dan harus login sendiri (dijelaskan di
     * konfirmasi + toast sesudahnya).
     */
    private fun confirmDuplicate(profile: Profile) {
        if (profiles.size >= ProfileStore.MAX_SLOTS) {
            AppLog.log(
                this, AppLog.Category.PROFIL,
                "Duplikat profil ${profile.name} ditolak: slot penuh " +
                    "(${ProfileStore.MAX_SLOTS}/${ProfileStore.MAX_SLOTS})",
            )
            Toast.makeText(
                this,
                "Slot penuh: maksimal ${ProfileStore.MAX_SLOTS} profil. " +
                    "Hapus satu profil dulu untuk menduplikat.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        IconDialogs.showConfirm(
            context = this,
            iconRes = R.drawable.ic_content_copy,
            title = "Duplikat profil?",
            message = "${profile.name} akan disalin ke slot bebas terendah " +
                "sebagai \"${profile.name} (salinan)\" dengan URL dan layanan " +
                "yang sama. Data dan session login TIDAK disalin: slot baru " +
                "kosong dan harus login sendiri.",
            positiveLabel = "Duplikat",
            positiveIconRes = R.drawable.ic_content_copy,
        ) {
            val copy = store.add(
                profile.serviceKey,
                "${profile.name} (salinan)",
                profile.url,
            )
            if (copy == null) {
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Duplikat profil ${profile.name} ditolak: slot penuh " +
                        "(${ProfileStore.MAX_SLOTS}/${ProfileStore.MAX_SLOTS})",
                )
                Toast.makeText(
                    this,
                    "Slot penuh: maksimal ${ProfileStore.MAX_SLOTS} profil. " +
                        "Hapus satu profil dulu untuk menduplikat.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Profil diduplikat: ${profile.name} slot ${profile.slot} -> " +
                        "${copy.name} slot ${copy.slot} " +
                        "host ${AppLog.hostOnly(copy.url)} " +
                        "(data/session tidak disalin)",
                )
                Toast.makeText(
                    this,
                    "Salinan dibuat di slot ${copy.slot}. Data/session tidak " +
                        "disalin, silakan login sendiri di profil salinan.",
                    Toast.LENGTH_LONG,
                ).show()
                // Duplikat custom: file cache ikon disalin (URL sama
                // persis); bila belum ada cache, ambil dari situsnya.
                if (copy.serviceKey == Services.CUSTOM_KEY &&
                    !CustomIcons.copy(this, profile.id, copy.id)
                ) {
                    CustomIcons.fetchAsync(this, copy) { if (isAlive()) refresh() }
                }
                refresh()
            }
        }
    }

    /**
     * Hapus data container slot ini saja lewat jalur SlotData yang
     * sudah ada (Gecko: StorageController.clearDataForSessionContext,
     * atau ditandai pending bila runtime belum hidup dan dibersihkan
     * sebelum slot dibuka lagi). Profil tetap ada; user logout dari
     * profil itu.
     */
    private fun confirmClearSlotData(profile: Profile) {
        IconDialogs.showConfirm(
            context = this,
            iconRes = R.drawable.ic_warning,
            title = "Hapus data slot?",
            message = "Data ${profile.name} di slot ${profile.slot} akan " +
                "dibersihkan dan kamu akan logout dari profil ini. " +
                "Profilnya tetap ada, tapi harus login lagi saat dibuka. " +
                "Kalau profilnya masih terbuka, sesinya akan ditutup " +
                "otomatis.",
            positiveLabel = getString(R.string.menu_clear_slot_data),
            positiveIconRes = R.drawable.ic_delete,
            destructive = true,
        ) {
            if (SlotData.isClearing(profile.slot)) {
                Toast.makeText(
                    this,
                    "Data slot ${profile.slot} sedang dibersihkan, " +
                        "tunggu sampai selesai.",
                    Toast.LENGTH_LONG,
                ).show()
                return@showConfirm
            }
            Toast.makeText(
                this,
                "Membersihkan data slot ${profile.slot}… profil ini " +
                    "tidak bisa dibuka sampai selesai.",
                Toast.LENGTH_LONG,
            ).show()
            // Hasil ditunggu (audit T2): toast sukses hanya sesudah
            // pembersihan terverifikasi, kegagalan tampil jelas.
            SlotData.deleteSlotData(this, profile.slot) { outcome ->
                AppLog.log(
                    this, AppLog.Category.SLOT,
                    "Hapus data slot ${profile.slot} profil " +
                        "${profile.name}: $outcome",
                )
                Toast.makeText(
                    this,
                    when (outcome) {
                        SlotData.ClearOutcome.CLEARED ->
                            "Data slot ${profile.slot} dibersihkan. " +
                                "Profil tetap ada, kamu sudah logout " +
                                "dari profil ini."
                        SlotData.ClearOutcome.PENDING ->
                            "Data slot ${profile.slot} ditandai untuk " +
                                "dibersihkan sebelum profil dibuka lagi. " +
                                "Profil tetap ada dan kamu akan logout " +
                                "dari profil ini."
                        SlotData.ClearOutcome.FAILED ->
                            "GAGAL membersihkan data slot " +
                                "${profile.slot}. Data lama mungkin " +
                                "masih ada; coba hapus lagi. Rincian " +
                                "di tab Info & Log."
                    },
                    Toast.LENGTH_LONG,
                ).show()
                refresh()
            }
            refresh()
        }
    }

    private fun openProfile(profile: Profile, fromMenu: Boolean = false) {
        // Slot yang sedang dibersihkan tidak boleh dibuka/dipakai
        // ulang sampai pembersihan terverifikasi selesai (audit T2).
        // Slot pending yang belum berjalan tetap boleh dibuka:
        // WebViewActivity menunggu pembersihannya sebelum sesi dibuat.
        if (SlotData.isClearing(profile.slot)) {
            AppLog.log(
                this, AppLog.Category.SLOT,
                "Buka profil ${profile.name} slot ${profile.slot} " +
                    "ditolak: data slot sedang dibersihkan",
            )
            Toast.makeText(
                this,
                "Data slot ${profile.slot} sedang dibersihkan, " +
                    "tunggu sampai selesai lalu buka lagi.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (fromMenu) {
            AppLog.log(
                this, AppLog.Category.PROFIL,
                "Profil dibuka dari menu: ${profile.name} slot ${profile.slot} " +
                    "host ${AppLog.hostOnly(profile.url)}",
            )
        }
        // Launch subclass Activity nyata milik slot ini (bukan alias:
        // android:process di alias diabaikan Android — bug v0.2.0).
        // Nama class HARUS package class eksplisit, bukan packageName:
        // flavor gecko applicationId-nya com.arbdevai.webclone.gecko,
        // sedangkan class slot tetap di package class yang sama dengan
        // MainActivity ini. Memakai nama class dari packageName membuat
        // Gecko mencari class yang tidak ada (bug 0.2.0-gecko, toast
        // Unable to find explicit activity class). Argumen pertama
        // ComponentName tetap packageName (applicationId flavor).
        val component = ComponentName(
            packageName,
            "com.arbdevai.webclone.WebSlot${profile.slot}Activity",
        )
        val intent = Intent().setComponent(component).apply {
            // Satu sesi profil hidup (audit T4): slot yang sama yang
            // sudah terbuka dibawa ke depan (onNewIntent, sesi yang
            // sama dipakai lagi), bukan ditumpuk sesi kedua.
            addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(WebViewActivity.EXTRA_PROFILE_ID, profile.id)
            putExtra(WebViewActivity.EXTRA_PROFILE_NAME, profile.name)
            putExtra(WebViewActivity.EXTRA_URL, profile.url)
            putExtra(WebViewActivity.EXTRA_SLOT, profile.slot)
            putExtra(WebViewActivity.EXTRA_SERVICE_KEY, profile.serviceKey)
        }
        try {
            startActivity(intent)
            // Catat waktu buka untuk urutan tampil (terbaru dulu);
            // hanya sesudah launch berhasil. onResume me-refresh
            // daftar sehingga urutan baru terlihat saat kembali.
            store.markOpened(profile.id)
        } catch (e: Exception) {
            AppLog.log(
                this, AppLog.Category.ERROR,
                "Gagal membuka profil ${profile.name} slot ${profile.slot}: " +
                    (e.message ?: e.javaClass.simpleName),
            )
            Toast.makeText(
                this, "Gagal membuka profil: ${e.message}", Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun confirmDelete(profile: Profile) {
        IconDialogs.showConfirm(
            context = this,
            iconRes = R.drawable.ic_delete,
            title = "Hapus profil?",
            message = "${profile.name} (slot ${profile.slot}) akan dihapus " +
                "beserta datanya. Kalau profilnya masih terbuka, sesinya " +
                "akan ditutup otomatis.",
            positiveLabel = getString(R.string.delete),
            positiveIconRes = R.drawable.ic_delete,
            destructive = true,
        ) {
            val slot = store.delete(profile.id)
            if (slot < 0) {
                Toast.makeText(this, "Profil sudah tidak ada.", Toast.LENGTH_SHORT)
                    .show()
                return@showConfirm
            }
            CustomIcons.delete(this, profile.id)
            AppLog.log(
                this, AppLog.Category.PROFIL,
                "Profil dihapus: ${profile.name} slot $slot, " +
                    "pembersihan data slot dimulai",
            )
            Toast.makeText(
                this,
                "Profil dihapus, membersihkan data slot $slot…",
                Toast.LENGTH_LONG,
            ).show()
            // Slot bebas ini tidak dialokasikan ke profil baru selama
            // pembersihan berjalan (ProfileStore.add melewatinya) dan
            // hasil akhir dilaporkan apa adanya, bukan sukses palsu.
            SlotData.deleteSlotData(this, slot) { outcome ->
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Hapus profil ${profile.name} slot $slot: " +
                        "data slot $outcome",
                )
                Toast.makeText(
                    this,
                    when (outcome) {
                        SlotData.ClearOutcome.CLEARED ->
                            "Data slot $slot dibersihkan."
                        SlotData.ClearOutcome.PENDING ->
                            "Data slot $slot ditandai untuk " +
                                "dibersihkan sebelum slot dipakai lagi."
                        SlotData.ClearOutcome.FAILED ->
                            "GAGAL membersihkan data slot $slot. " +
                                "Slot ditandai belum bersih dan akan " +
                                "dibersihkan sebelum dipakai lagi. " +
                                "Rincian di tab Info & Log."
                    },
                    Toast.LENGTH_LONG,
                ).show()
                refresh()
            }
            refresh()
        }
    }

    // ---------------------------------------------------------------
    // Tab Layanan: grid berkategori AI / Sosial / Custom + search
    // ---------------------------------------------------------------

    private fun renderServices() {
        val container = findViewById<LinearLayout>(R.id.services_container)
        container.removeAllViews()
        val query = serviceSearchInput.text.toString().trim().lowercase()
        fun matches(service: Service): Boolean =
            query.isEmpty() ||
                service.name.lowercase().contains(query) ||
                domainOf(service.url).lowercase().contains(query)

        val sections = listOf(
            Triple(
                ServiceCategory.AI, getString(R.string.category_ai),
                R.drawable.ic_smart_toy,
            ),
            Triple(
                ServiceCategory.SOCIAL, getString(R.string.category_social),
                R.drawable.ic_group,
            ),
            Triple(
                ServiceCategory.CUSTOM, getString(R.string.category_custom),
                R.drawable.ic_language,
            ),
        )
        var anyVisible = false
        for ((category, label, iconRes) in sections) {
            val items = Services.ALL.filter { it.category == category && matches(it) }
            if (items.isEmpty()) continue
            anyVisible = true
            container.addView(categoryHeader(label, iconRes, items.size))
            for (row in items.chunked(3)) {
                container.addView(serviceRow(row))
            }
        }
        findViewById<View>(R.id.services_empty).visibility =
            if (anyVisible) View.GONE else View.VISIBLE
        findViewById<View>(R.id.services_scroll).visibility =
            if (anyVisible) View.VISIBLE else View.GONE
    }

    private fun categoryHeader(label: String, iconRes: Int, count: Int): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16); bottomMargin = dp(12) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(getColor(R.color.accent))
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.ink))
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                ).apply { marginStart = dp(8) }
            })
            addView(TextView(this@MainActivity).apply {
                text = count.toString()
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.accent))
                background = getDrawable(R.drawable.bg_pill)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            })
        }
    }

    private fun serviceRow(row: List<Service>): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        for (index in 0 until 3) {
            if (index > 0) {
                layout.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(12), 1)
                })
            }
            val service = row.getOrNull(index)
            if (service == null) {
                layout.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                    )
                })
            } else {
                val cell = LayoutInflater.from(this)
                    .inflate(R.layout.item_service_grid, layout, false)
                ServiceTile.apply(
                    cell.findViewById(R.id.grid_tile),
                    cell.findViewById(R.id.grid_tile_icon),
                    service,
                )
                cell.findViewById<TextView>(R.id.grid_service_name).text =
                    service.name
                cell.findViewById<TextView>(R.id.grid_service_domain).text =
                    domainOf(service.url)
                cell.contentDescription =
                    "Buat profil ${service.name}, ${domainOf(service.url)}"
                cell.setOnClickListener { showAddDialog(service) }
                layout.addView(cell)
            }
        }
        return layout
    }

    // ---------------------------------------------------------------
    // Tab Debug: info engine + log lintas proses
    // ---------------------------------------------------------------

    private fun setLogFilter(filter: LogFilter) {
        logFilter = filter
        refreshDebug()
    }

    private fun refreshDebug() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        findViewById<TextView>(R.id.debug_info_engine).text = EngineInfo.label(this)
        findViewById<TextView>(R.id.debug_info_app).text =
            "${getString(R.string.app_name)} $version"
        findViewById<TextView>(R.id.debug_info_package).text = packageName
        findViewById<TextView>(R.id.debug_info_slots).text =
            "${profiles.size}/${ProfileStore.MAX_SLOTS}"

        styleFilterChip(R.id.filter_all, logFilter == LogFilter.ALL)
        styleFilterChip(R.id.filter_slot, logFilter == LogFilter.SLOT)
        styleFilterChip(R.id.filter_nav, logFilter == LogFilter.NAV)
        styleFilterChip(R.id.filter_error, logFilter == LogFilter.ERROR)

        val all = AppLog.readAll(this)
        visibleLogs = when (logFilter) {
            LogFilter.ALL -> all
            LogFilter.SLOT -> all.filter {
                it.category == AppLog.Category.SLOT ||
                    it.category == AppLog.Category.PROFIL ||
                    it.category == AppLog.Category.SISTEM
            }
            LogFilter.NAV -> all.filter { it.category == AppLog.Category.NAV }
            LogFilter.ERROR -> all.filter { it.category == AppLog.Category.ERROR }
        }
        findViewById<TextView>(R.id.debug_log_count).text =
            "${visibleLogs.size} entri"
        val list = findViewById<ListView>(R.id.log_list)
        list.adapter = LogAdapter(visibleLogs)
        val empty = visibleLogs.isEmpty()
        findViewById<View>(R.id.log_empty).visibility =
            if (empty) View.VISIBLE else View.GONE
        list.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun styleFilterChip(chipId: Int, active: Boolean) {
        // Chip = grup ikon+label terpusat; warnai kedua anaknya.
        val chip = findViewById<LinearLayout>(chipId)
        chip.isSelected = active
        chip.background = getDrawable(
            if (active) R.drawable.bg_chip_active else R.drawable.bg_chip,
        )
        val color = getColor(if (active) R.color.white else R.color.ink_secondary)
        (chip.getChildAt(0) as ImageView).setColorFilter(color)
        (chip.getChildAt(1) as TextView).setTextColor(color)
    }

    private fun copyLogs() {
        // Salin yang sedang tampil (sesuai filter), lama -> baru.
        val text = visibleLogs.asReversed().joinToString("\n") { it.line() }
        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Sclone log", text))
        Toast.makeText(this, R.string.debug_copied, Toast.LENGTH_SHORT).show()
    }

    private fun confirmClearLogs() {
        IconDialogs.showConfirm(
            context = this,
            iconRes = R.drawable.ic_delete,
            title = getString(R.string.debug_clear_title),
            message = getString(R.string.debug_clear_message),
            positiveLabel = getString(R.string.debug_clear_log),
            positiveIconRes = R.drawable.ic_delete,
            destructive = true,
        ) {
            AppLog.clear(this)
            Toast.makeText(this, R.string.debug_cleared, Toast.LENGTH_SHORT).show()
            refreshDebug()
        }
    }


    // ---------------------------------------------------------------
    // Pembaruan in-app (Gecko, GitHub Releases)
    // ---------------------------------------------------------------

    private fun setupUpdateCard() {
        if (!UpdateManager.isGeckoFlavor(this)) {
            // Flavor webview dibekukan: tidak ada jalur update Gecko.
            findViewById<View>(R.id.update_card).visibility = View.GONE
            return
        }
        // Bersihkan sisa unduhan lama (.part terputus / APK versi
        // sebelumnya), pertahankan file pending yang siap dipasang.
        UpdateManager.cleanupOldDownloads(
            this, UpdateManager.pendingFile(this),
        )
        findViewById<View>(R.id.update_check)
            .setOnClickListener { checkUpdate(manual = true) }
        findViewById<View>(R.id.update_cancel).setOnClickListener {
            updateHandle?.cancel()
        }
        findViewById<View>(R.id.update_install)
            .setOnClickListener { installPendingUpdate() }
        refreshUpdateCard()
    }

    private fun refreshUpdateCard() {
        if (!UpdateManager.isGeckoFlavor(this)) return
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        findViewById<TextView>(R.id.update_installed).text =
            "Versi terinstall: $versionName " +
                "(${UpdateManager.installedVersionCode(this)})"
        val pending = UpdateManager.pendingFile(this)
        val pendingVersion = UpdateManager.pendingVersion(this)
        findViewById<View>(R.id.update_install).visibility =
            if (pending != null && updateHandle == null) {
                View.VISIBLE
            } else {
                View.GONE
            }
        val status = updateStatusOverride ?: when {
            pending != null ->
                "Pembaruan ${pendingVersion ?: ""} sudah diunduh dan " +
                    "terverifikasi, siap dipasang. " +
                    UpdateManager.lastCheckText(this) + "."
            else -> UpdateManager.lastCheckText(this) + "."
        }
        findViewById<TextView>(R.id.update_status).text = status
    }

    /** Cek otomatis saat app dibuka, maks sekali per 24 jam, diam. */
    private fun maybeAutoCheckUpdate() {
        if (!UpdateManager.isGeckoFlavor(this)) return
        val elapsed = System.currentTimeMillis() -
            UpdateManager.lastCheckMs(this)
        if (elapsed < UpdateManager.AUTO_CHECK_INTERVAL_MS) return
        checkUpdate(manual = false)
    }

    private fun checkUpdate(manual: Boolean) {
        if (updateChecking || updateHandle != null) return
        updateChecking = true
        updateStatusOverride = "Mengecek pembaruan…"
        refreshUpdateCard()
        UpdateManager.checkAsync(this) { result ->
            updateChecking = false
            if (!isAlive()) return@checkAsync
            when (result) {
                is UpdateManager.CheckResult.UpToDate -> {
                    updateStatusOverride = null
                    refreshUpdateCard()
                    if (manual) {
                        Toast.makeText(
                            this,
                            "Sudah versi terbaru " +
                                "(${result.installedVersion}-gecko).",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                is UpdateManager.CheckResult.UpdateAvailable -> {
                    updateStatusOverride =
                        "Pembaruan ${result.info.version}-gecko tersedia " +
                            "(${UpdateManager.formatSize(result.info.sizeBytes)})."
                    refreshUpdateCard()
                    showUpdateDialog(result.info)
                }
                is UpdateManager.CheckResult.Error -> {
                    // Cek otomatis gagal: diam di UI (tetap tercatat
                    // di log Debug), status kembali ke terakhir dicek.
                    updateStatusOverride =
                        if (manual) result.message else null
                    refreshUpdateCard()
                    if (manual) {
                        Toast.makeText(
                            this, result.message, Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }

    private fun showUpdateDialog(info: UpdateManager.ReleaseInfo) {
        val view = LayoutInflater.from(this)
            .inflate(R.layout.dialog_update, null)
        view.findViewById<TextView>(R.id.update_dialog_version).text =
            "Versi baru ${info.version}-gecko " +
                "(terinstall ${UpdateManager.installedVersionName(this)}-gecko)"
        view.findViewById<TextView>(R.id.update_dialog_size).text =
            "Ukuran unduhan: ${UpdateManager.formatSize(info.sizeBytes)}"
        val notes = info.notes.ifBlank { "Tidak ada catatan rilis." }
        view.findViewById<TextView>(R.id.update_dialog_notes).text =
            if (notes.length > 800) notes.take(800) + "…" else notes
        val dialog = AlertDialog.Builder(this).setView(view).create()
        view.findViewById<View>(R.id.update_dialog_later)
            .setOnClickListener {
                AppLog.log(
                    this, AppLog.Category.UPDATE,
                    "Pembaruan ${info.version} ditunda user",
                )
                dialog.dismiss()
            }
        view.findViewById<View>(R.id.update_dialog_download)
            .setOnClickListener {
                dialog.dismiss()
                startUpdateDownload(info)
            }
        dialog.show()
    }

    private fun startUpdateDownload(info: UpdateManager.ReleaseInfo) {
        val progressContainer =
            findViewById<View>(R.id.update_progress_container)
        val progressBar = findViewById<ProgressBar>(R.id.update_progress_bar)
        val progressText =
            findViewById<TextView>(R.id.update_progress_text)
        progressContainer.visibility = View.VISIBLE
        progressBar.progress = 0
        progressText.text = "Mengunduh pembaruan ${info.version}…"
        findViewById<View>(R.id.update_cancel).visibility = View.VISIBLE
        findViewById<View>(R.id.update_install).visibility = View.GONE
        updateStatusOverride =
            "Mengunduh pembaruan ${info.version}-gecko…"
        refreshUpdateCard()
        updateHandle = UpdateManager.downloadAsync(
            context = this,
            info = info,
            onProgress = { downloaded, total ->
                val percent = if (total > 0) {
                    (downloaded * 100 / total).toInt()
                } else {
                    0
                }
                progressBar.progress = percent
                progressText.text =
                    "Mengunduh… $percent% • " +
                        "${UpdateManager.formatSize(downloaded)} dari " +
                        UpdateManager.formatSize(total)
            },
            onDone = { _ ->
                updateHandle = null
                if (!isAlive()) return@downloadAsync
                progressContainer.visibility = View.GONE
                findViewById<View>(R.id.update_cancel).visibility =
                    View.GONE
                updateStatusOverride = null
                refreshUpdateCard()
                if (currentTab == Tab.DEBUG) refreshDebug()
                IconDialogs.showConfirm(
                    context = this,
                    iconRes = R.drawable.ic_download,
                    title = "Pembaruan siap dipasang",
                    message = "Sclone Gecko ${info.version}-gecko sudah " +
                        "diunduh dan terverifikasi. Pasang sekarang? " +
                        "Data profil dan login tetap tersimpan.",
                    positiveLabel = getString(R.string.update_install),
                    positiveIconRes = R.drawable.ic_check,
                ) { installPendingUpdate() }
            },
            onCancelled = {
                updateHandle = null
                progressContainer.visibility = View.GONE
                findViewById<View>(R.id.update_cancel).visibility =
                    View.GONE
                updateStatusOverride = "Unduhan pembaruan dibatalkan."
                refreshUpdateCard()
                if (currentTab == Tab.DEBUG) refreshDebug()
            },
            onError = { message ->
                updateHandle = null
                if (!isAlive()) return@downloadAsync
                progressContainer.visibility = View.GONE
                findViewById<View>(R.id.update_cancel).visibility =
                    View.GONE
                updateStatusOverride = message
                refreshUpdateCard()
                if (currentTab == Tab.DEBUG) refreshDebug()
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            },
        )
    }

    private fun installPendingUpdate() {
        val file: File = UpdateManager.pendingFile(this) ?: run {
            Toast.makeText(
                this,
                "File pembaruan tidak ada, cek pembaruan dulu.",
                Toast.LENGTH_SHORT,
            ).show()
            refreshUpdateCard()
            return
        }
        // Verifikasi ulang tepat sebelum installer dibuka.
        val verifyError = UpdateManager.verifyArchive(this, file)
        if (verifyError != null) {
            AppLog.log(
                this, AppLog.Category.UPDATE,
                "Pasang dibatalkan, verifikasi ulang gagal: $verifyError",
            )
            UpdateManager.clearPending(this)
            updateStatusOverride = verifyError
            refreshUpdateCard()
            Toast.makeText(this, verifyError, Toast.LENGTH_LONG).show()
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            AppLog.log(
                this, AppLog.Category.UPDATE,
                "Izin install unknown apps belum diberikan, " +
                    "mengarahkan ke Settings",
            )
            IconDialogs.showConfirm(
                context = this,
                iconRes = R.drawable.ic_warning,
                title = "Izin pasang aplikasi",
                message = "Android butuh izin khusus supaya Sclone " +
                    "boleh memasang pembaruannya sendiri. Buka " +
                    "Settings, izinkan \"Install unknown apps\" " +
                    "untuk Sclone, lalu kembali dan ketuk Pasang.",
                positiveLabel = "Buka Settings",
                positiveIconRes = R.drawable.ic_open_in_browser,
            ) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                } catch (e: Exception) {
                    AppLog.log(
                        this, AppLog.Category.UPDATE,
                        "Gagal membuka Settings izin install: " +
                            (e.message ?: e.javaClass.simpleName),
                    )
                    Toast.makeText(
                        this,
                        "Tidak bisa membuka Settings izin install.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
            return
        }
        val uri = Uri.Builder()
            .scheme("content")
            .authority("$packageName.updatefileprovider")
            .appendPath("updates")
            .appendPath(file.name)
            .build()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // Beri akses baca eksplisit ke installer sistem (selain flag
        // di intent) supaya OEM installer tidak gagal membaca file.
        for (installer in listOf(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
        )) {
            try {
                grantUriPermission(
                    installer, uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
        }
        try {
            startActivity(intent)
            AppLog.log(
                this, AppLog.Category.UPDATE,
                "Installer dibuka untuk pembaruan " +
                    (UpdateManager.pendingVersion(this) ?: "?"),
            )
        } catch (e: Exception) {
            AppLog.log(
                this, AppLog.Category.UPDATE,
                "Gagal membuka installer: " +
                    (e.message ?: e.javaClass.simpleName),
            )
            Toast.makeText(
                this,
                "Tidak bisa membuka installer Android.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun domainOf(url: String): String = PureLogic.domainOf(url)

    private inner class ServiceAdapter(items: List<Service>) :
        ArrayAdapter<Service>(this, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_service, parent, false)
            val service = getItem(position) ?: return view
            ServiceTile.apply(
                view.findViewById(R.id.service_tile),
                view.findViewById(R.id.service_icon),
                service,
            )
            view.findViewById<TextView>(R.id.service_name).text = service.name
            view.findViewById<TextView>(R.id.service_domain).text = domainOf(service.url)
            view.contentDescription =
                "Buat profil ${service.name}, ${domainOf(service.url)}"
            return view
        }
    }

    private inner class LogAdapter(items: List<AppLog.Entry>) :
        ArrayAdapter<AppLog.Entry>(this, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_log, parent, false)
            val entry = getItem(position) ?: return view
            val icon = view.findViewById<ImageView>(R.id.log_icon)
            val categoryView = view.findViewById<TextView>(R.id.log_category)
            val (iconRes, colorRes) = when (entry.category) {
                AppLog.Category.SLOT -> R.drawable.ic_layers to R.color.accent
                AppLog.Category.NAV -> R.drawable.ic_explore to R.color.accent
                AppLog.Category.ERROR -> R.drawable.ic_error to R.color.danger
                AppLog.Category.IZIN -> R.drawable.ic_lock to R.color.accent
                AppLog.Category.DOWNLOAD -> R.drawable.ic_download to R.color.accent
                AppLog.Category.PROFIL -> R.drawable.ic_person to R.color.accent
                AppLog.Category.SISTEM -> R.drawable.ic_info to R.color.accent
                AppLog.Category.UPDATE -> R.drawable.ic_download to R.color.accent
            }
            icon.setImageResource(iconRes)
            icon.setColorFilter(getColor(colorRes))
            categoryView.text = entry.category.label
            categoryView.setTextColor(getColor(colorRes))
            view.findViewById<TextView>(R.id.log_time).text = entry.timeText()
            view.findViewById<TextView>(R.id.log_message).text = entry.message
            return view
        }
    }

    companion object {
        private const val STATE_TAB = "main_tab"
        private const val STATE_FOLDER = "main_folder"
        private const val STATE_LOG_FILTER = "main_log_filter"
        private const val STATE_SEARCH = "main_search"
        private const val STATE_SERVICE_SEARCH = "main_service_search"
    }
}
