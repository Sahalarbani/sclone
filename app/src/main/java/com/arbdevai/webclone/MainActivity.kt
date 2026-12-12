package com.arbdevai.webclone

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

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
    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private lateinit var searchInput: EditText
    private lateinit var searchClear: ImageButton
    private lateinit var serviceSearchInput: EditText
    private lateinit var serviceSearchClear: ImageButton
    private var profiles: List<Profile> = emptyList()
    private var visibleProfiles: List<Profile> = emptyList()
    private var currentTab = Tab.PROFILES
    private var logFilter = LogFilter.ALL
    private var visibleLogs: List<AppLog.Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProfileStore(this)
        listView = findViewById(R.id.profile_list)
        emptyView = findViewById(R.id.empty_view)
        searchInput = findViewById(R.id.search_input)
        searchClear = findViewById(R.id.search_clear)
        serviceSearchInput = findViewById(R.id.service_search_input)
        serviceSearchClear = findViewById(R.id.service_search_clear)

        findViewById<Button>(R.id.add_button).setOnClickListener { showServicePicker() }
        listView.setOnItemClickListener { _, _, position, _ ->
            openProfile(visibleProfiles[position])
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            confirmDelete(visibleProfiles[position])
            true
        }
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

        findViewById<View>(R.id.tab_profiles).setOnClickListener { selectTab(Tab.PROFILES) }
        findViewById<View>(R.id.tab_services).setOnClickListener { selectTab(Tab.SERVICES) }
        findViewById<View>(R.id.tab_debug).setOnClickListener { selectTab(Tab.DEBUG) }

        findViewById<Button>(R.id.filter_all).setOnClickListener { setLogFilter(LogFilter.ALL) }
        findViewById<Button>(R.id.filter_slot).setOnClickListener { setLogFilter(LogFilter.SLOT) }
        findViewById<Button>(R.id.filter_nav).setOnClickListener { setLogFilter(LogFilter.NAV) }
        findViewById<Button>(R.id.filter_error).setOnClickListener { setLogFilter(LogFilter.ERROR) }
        findViewById<ImageButton>(R.id.debug_refresh).setOnClickListener { refreshDebug() }
        findViewById<Button>(R.id.debug_copy).setOnClickListener { copyLogs() }
        findViewById<Button>(R.id.debug_clear).setOnClickListener { confirmClearLogs() }

        renderServices()
        selectTab(Tab.PROFILES)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (currentTab == Tab.DEBUG) refreshDebug()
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
            "${profiles.size}/${ProfileStore.MAX_SLOTS} slot terpakai"
        applyFilter()
    }

    private fun applyFilter() {
        val query = searchInput.text.toString().trim().lowercase()
        visibleProfiles = if (query.isEmpty()) {
            profiles
        } else {
            profiles.filter { profile ->
                val service = Services.byKey(profile.serviceKey)
                profile.name.lowercase().contains(query) ||
                    (service?.name?.lowercase()?.contains(query) == true) ||
                    domainOf(profile.url).lowercase().contains(query)
            }
        }
        listView.adapter = ProfileAdapter(visibleProfiles)
        val empty = visibleProfiles.isEmpty()
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        listView.visibility = if (empty) View.GONE else View.VISIBLE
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

    private fun showAddDialog(service: Service) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_profile, null)
        ServiceTile.apply(
            view.findViewById(R.id.add_tile),
            view.findViewById(R.id.add_tile_icon),
            service,
        )
        view.findViewById<TextView>(R.id.add_title).text =
            "Profil baru — ${service.name}"
        view.findViewById<TextView>(R.id.add_domain).text = domainOf(service.url)
        val nameInput = view.findViewById<EditText>(R.id.profile_name_input)
        val urlInput = view.findViewById<EditText>(R.id.profile_url_input)
        nameInput.setText(service.name)
        urlInput.setText(service.url)
        val dialog = AlertDialog.Builder(this).setView(view).create()
        view.findViewById<Button>(R.id.add_cancel)
            .setOnClickListener { dialog.dismiss() }
        view.findViewById<Button>(R.id.add_create).setOnClickListener {
            dialog.dismiss()
            val name = nameInput.text.toString().trim()
            val url = normalizeUrl(urlInput.text.toString())
            val profile = store.add(service.key, name, url)
            if (profile == null) {
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Buat profil ${service.name} ditolak: slot penuh " +
                        "(${ProfileStore.MAX_SLOTS}/${ProfileStore.MAX_SLOTS})",
                )
                Toast.makeText(
                    this,
                    "Slot penuh: maksimal ${ProfileStore.MAX_SLOTS} profil. " +
                        "Hapus satu profil dulu.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                AppLog.log(
                    this, AppLog.Category.PROFIL,
                    "Profil dibuat: ${profile.name} (${service.name}) " +
                        "slot ${profile.slot} host ${AppLog.hostOnly(profile.url)}",
                )
                Toast.makeText(
                    this, "Profil dibuat (slot ${profile.slot})", Toast.LENGTH_SHORT,
                ).show()
                refresh()
            }
        }
        dialog.show()
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "https://"
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun openProfile(profile: Profile) {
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
            putExtra(WebViewActivity.EXTRA_PROFILE_ID, profile.id)
            putExtra(WebViewActivity.EXTRA_PROFILE_NAME, profile.name)
            putExtra(WebViewActivity.EXTRA_URL, profile.url)
            putExtra(WebViewActivity.EXTRA_SLOT, profile.slot)
            putExtra(WebViewActivity.EXTRA_SERVICE_KEY, profile.serviceKey)
        }
        try {
            startActivity(intent)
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
                "beserta datanya sebisanya. Kalau profilnya masih terbuka, " +
                "tutup dulu.",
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
            val cleaned = SlotData.deleteSlotData(this, slot)
            AppLog.log(
                this, AppLog.Category.PROFIL,
                "Profil dihapus: ${profile.name} slot $slot " +
                    if (cleaned) "(data slot dibersihkan)"
                    else "(data slot mungkin belum bersih)",
            )
            Toast.makeText(
                this,
                if (cleaned) {
                    "Profil dihapus, data slot $slot dibersihkan."
                } else {
                    "Profil dihapus, tapi data slot $slot mungkin belum bersih " +
                        "(prosesnya masih hidup). Slot tetap bisa dipakai ulang."
                },
                Toast.LENGTH_LONG,
            ).show()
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
            ).apply { topMargin = dp(20); bottomMargin = dp(12) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(getColor(R.color.accent))
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.ink))
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
                ).apply { marginStart = dp(10) }
            })
            addView(TextView(this@MainActivity).apply {
                text = count.toString()
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.accent))
                background = getDrawable(R.drawable.bg_pill)
                setPadding(dp(10), dp(4), dp(10), dp(4))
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
        findViewById<TextView>(R.id.debug_info).text =
            "Engine: ${EngineInfo.label(this)}\n" +
                "Aplikasi: ${getString(R.string.app_name)} $version\n" +
                "Package: $packageName\n" +
                "Slot terpakai: ${profiles.size}/${ProfileStore.MAX_SLOTS}"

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

    private fun styleFilterChip(buttonId: Int, active: Boolean) {
        val button = findViewById<Button>(buttonId)
        button.background = getDrawable(
            if (active) R.drawable.bg_chip_active else R.drawable.bg_chip,
        )
        val color = getColor(if (active) R.color.white else R.color.ink_secondary)
        button.setTextColor(color)
        button.compoundDrawableTintList =
            android.content.res.ColorStateList.valueOf(color)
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

    private fun domainOf(url: String): String =
        try {
            Uri.parse(url).host ?: url
        } catch (_: Exception) {
            url
        }

    private inner class ProfileAdapter(items: List<Profile>) :
        ArrayAdapter<Profile>(this, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_profile, parent, false)
            val profile = getItem(position) ?: return view
            val service = Services.byKey(profile.serviceKey)
            ServiceTile.apply(
                view.findViewById(R.id.tile),
                view.findViewById(R.id.tile_icon),
                service,
            )
            view.findViewById<TextView>(R.id.profile_name).text = profile.name
            view.findViewById<TextView>(R.id.profile_domain).text = domainOf(profile.url)
            view.findViewById<TextView>(R.id.profile_slot).text = "Slot ${profile.slot}"
            return view
        }
    }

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
            val circle = view.findViewById<FrameLayout>(R.id.log_icon_circle)
            val categoryView = view.findViewById<TextView>(R.id.log_category)
            val (iconRes, colorRes) = when (entry.category) {
                AppLog.Category.SLOT -> R.drawable.ic_layers to R.color.accent
                AppLog.Category.NAV -> R.drawable.ic_explore to R.color.accent
                AppLog.Category.ERROR -> R.drawable.ic_error to R.color.danger
                AppLog.Category.IZIN -> R.drawable.ic_lock to R.color.accent
                AppLog.Category.DOWNLOAD -> R.drawable.ic_download to R.color.accent
                AppLog.Category.PROFIL -> R.drawable.ic_person to R.color.accent
                AppLog.Category.SISTEM -> R.drawable.ic_info to R.color.accent
            }
            icon.setImageResource(iconRes)
            icon.setColorFilter(getColor(colorRes))
            circle.background = getDrawable(
                if (entry.category == AppLog.Category.ERROR) {
                    R.drawable.bg_icon_circle_danger
                } else {
                    R.drawable.bg_icon_circle
                },
            )
            categoryView.text = entry.category.label
            categoryView.setTextColor(getColor(colorRes))
            view.findViewById<TextView>(R.id.log_time).text = entry.timeText()
            view.findViewById<TextView>(R.id.log_message).text = entry.message
            return view
        }
    }
}
