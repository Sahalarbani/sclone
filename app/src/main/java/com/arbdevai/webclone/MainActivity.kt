package com.arbdevai.webclone

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/**
 * Proses main. TIDAK PERNAH membuat WebView — hanya daftar profil,
 * buat/hapus profil, dan me-launch subclass Activity slot profil itu.
 * Semua data web tinggal di proses `:web<N>` masing-masing.
 *
 * UI Bagian 1: design system light, ikon brand/simbol dibundel offline,
 * navbar floating 3 tab (Profil/Layanan/Debug) dengan tab switching nyata
 * dalam satu activity. Tab Layanan & Debug masih placeholder berikon
 * (diisi tahap berikutnya).
 */
class MainActivity : Activity() {

    private enum class Tab { PROFILES, SERVICES, DEBUG }

    private lateinit var store: ProfileStore
    private lateinit var listView: ListView
    private lateinit var emptyView: View
    private lateinit var searchInput: EditText
    private lateinit var searchClear: ImageButton
    private var profiles: List<Profile> = emptyList()
    private var visibleProfiles: List<Profile> = emptyList()
    private var currentTab = Tab.PROFILES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProfileStore(this)
        listView = findViewById(R.id.profile_list)
        emptyView = findViewById(R.id.empty_view)
        searchInput = findViewById(R.id.search_input)
        searchClear = findViewById(R.id.search_clear)

        findViewById<Button>(R.id.add_button).setOnClickListener { showServicePicker() }
        listView.setOnItemClickListener { _, _, position, _ ->
            openProfile(visibleProfiles[position])
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            confirmDelete(visibleProfiles[position])
            true
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchClear.visibility =
                    if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                applyFilter()
            }
        })
        searchClear.setOnClickListener { searchInput.setText("") }

        findViewById<View>(R.id.tab_profiles).setOnClickListener { selectTab(Tab.PROFILES) }
        findViewById<View>(R.id.tab_services).setOnClickListener { selectTab(Tab.SERVICES) }
        findViewById<View>(R.id.tab_debug).setOnClickListener { selectTab(Tab.DEBUG) }
        selectTab(Tab.PROFILES)
    }

    override fun onResume() {
        super.onResume()
        refresh()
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
        if (tab == Tab.DEBUG) refreshDebugInfo()
    }

    private fun styleTab(pillId: Int, iconId: Int, labelId: Int, active: Boolean) {
        findViewById<View>(pillId).background =
            if (active) getDrawable(R.drawable.bg_tab_active) else null
        val color = getColor(if (active) R.color.accent else R.color.ink_secondary)
        findViewById<ImageView>(iconId).setColorFilter(color)
        findViewById<TextView>(labelId).setTextColor(color)
    }

    private fun refreshDebugInfo() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        findViewById<TextView>(R.id.debug_info).text =
            "Aplikasi: ${getString(R.string.app_name)} $version\n" +
                "Package: $packageName\n" +
                "Profil: ${profiles.size} dari ${ProfileStore.MAX_SLOTS} slot"
    }

    private fun refresh() {
        profiles = store.list()
        findViewById<TextView>(R.id.slot_chip_text).text =
            "${profiles.size}/${ProfileStore.MAX_SLOTS} slot terpakai"
        applyFilter()
        if (currentTab == Tab.DEBUG) refreshDebugInfo()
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
        val list = ListView(this).apply {
            divider = null
            adapter = ServiceAdapter(Services.ALL)
        }
        val dialog = AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_apps)
            .setTitle("Pilih layanan")
            .setView(list)
            .setNegativeButton("Batal", null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            showAddDialog(Services.ALL[position])
        }
        dialog.show()
    }

    private fun showAddDialog(service: Service) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_profile, null)
        val nameInput = view.findViewById<EditText>(R.id.profile_name_input)
        val urlInput = view.findViewById<EditText>(R.id.profile_url_input)
        nameInput.setText(service.name)
        urlInput.setText(service.url)
        AlertDialog.Builder(this)
            .setIcon(service.iconRes)
            .setTitle("Profil baru — ${service.name}")
            .setView(view)
            .setPositiveButton("Buat") { _, _ ->
                val name = nameInput.text.toString().trim()
                val url = normalizeUrl(urlInput.text.toString())
                val profile = store.add(service.key, name, url)
                if (profile == null) {
                    Toast.makeText(
                        this,
                        "Slot penuh: maksimal ${ProfileStore.MAX_SLOTS} profil. Hapus satu profil dulu.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(this, "Profil dibuat (slot ${profile.slot})", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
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
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka profil: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDelete(profile: Profile) {
        AlertDialog.Builder(this)
            .setIcon(R.drawable.ic_delete)
            .setTitle("Hapus profil?")
            .setMessage(
                "${profile.name} (slot ${profile.slot}) akan dihapus beserta datanya sebisanya. " +
                    "Kalau profilnya masih terbuka, tutup dulu.",
            )
            .setPositiveButton("Hapus") { _, _ ->
                val slot = store.delete(profile.id)
                if (slot < 0) {
                    Toast.makeText(this, "Profil sudah tidak ada.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val cleaned = SlotData.deleteSlotData(this, slot)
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
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun domainOf(url: String): String =
        try {
            Uri.parse(url).host ?: url
        } catch (_: Exception) {
            url
        }

    /**
     * Tile ikon layanan: logo brand asli di atas tile warna brand sangat
     * muda; ikon simbol putih di atas tile warna brand solid.
     */
    private fun applyServiceTile(tile: FrameLayout, icon: ImageView, service: Service?) {
        val brand = Color.parseColor(service?.colorHex ?: "#64748B")
        val isBrand = service?.isBrandIcon == true
        tile.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * resources.displayMetrics.density
            setColor(if (isBrand) lighten(brand) else brand)
        }
        icon.setImageResource(service?.iconRes ?: R.drawable.ic_language)
        if (isBrand) {
            icon.clearColorFilter()
        } else {
            icon.setColorFilter(Color.WHITE)
        }
        icon.contentDescription = service?.name
    }

    /** Campur warna brand dengan putih (tile muda untuk logo asli). */
    private fun lighten(color: Int): Int {
        val ratio = 0.88f
        fun mix(channel: Int) = (channel + (255 - channel) * ratio).toInt()
        return Color.rgb(
            mix(Color.red(color)),
            mix(Color.green(color)),
            mix(Color.blue(color)),
        )
    }

    private inner class ProfileAdapter(items: List<Profile>) :
        ArrayAdapter<Profile>(this, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_profile, parent, false)
            val profile = getItem(position) ?: return view
            val service = Services.byKey(profile.serviceKey)
            applyServiceTile(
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
            applyServiceTile(
                view.findViewById(R.id.service_tile),
                view.findViewById(R.id.service_icon),
                service,
            )
            view.findViewById<TextView>(R.id.service_name).text = service.name
            view.findViewById<TextView>(R.id.service_domain).text = domainOf(service.url)
            return view
        }
    }
}
