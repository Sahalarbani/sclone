package com.arbdevai.webclone

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/**
 * Proses main. TIDAK PERNAH membuat WebView — hanya daftar profil,
 * buat/hapus profil, dan me-launch subclass Activity slot profil itu.
 * Semua data web tinggal di proses `:web<N>` masing-masing.
 */
class MainActivity : Activity() {

    private lateinit var store: ProfileStore
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private var profiles: List<Profile> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProfileStore(this)
        listView = findViewById(R.id.profile_list)
        emptyView = findViewById(R.id.empty_view)
        findViewById<Button>(R.id.add_button).setOnClickListener { showServicePicker() }
        listView.setOnItemClickListener { _, _, position, _ -> openProfile(profiles[position]) }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            confirmDelete(profiles[position])
            true
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        profiles = store.list()
        listView.adapter = ProfileAdapter(profiles)
        emptyView.visibility = if (profiles.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (profiles.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showServicePicker() {
        val names = Services.ALL.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih layanan")
            .setItems(names) { _, which -> showAddDialog(Services.ALL[which]) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAddDialog(service: Service) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_profile, null)
        val nameInput = view.findViewById<EditText>(R.id.profile_name_input)
        val urlInput = view.findViewById<EditText>(R.id.profile_url_input)
        nameInput.setText(service.name)
        urlInput.setText(service.url)
        AlertDialog.Builder(this)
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
        // sedangkan class slot tetap com.arbdevai.webclone.WebSlot<N>Activity.
        // Memakai "$packageName.WebSlot..." membuat Gecko mencari class
        // yang tidak ada (bug 0.2.0-gecko, toast Unable to find explicit
        // activity class). Argumen pertama ComponentName tetap packageName
        // (applicationId flavor yang terinstall).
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

    private inner class ProfileAdapter(items: List<Profile>) :
        ArrayAdapter<Profile>(this, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_profile, parent, false)
            val profile = getItem(position) ?: return view
            val service = Services.byKey(profile.serviceKey)
            val tile = view.findViewById<TextView>(R.id.tile_letter)
            tile.text = service?.letter ?: "?"
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(service?.colorHex ?: "#64748B"))
            }
            tile.background = bg
            view.findViewById<TextView>(R.id.profile_name).text = profile.name
            view.findViewById<TextView>(R.id.profile_url).text = profile.url
            view.findViewById<TextView>(R.id.profile_slot).text = "Slot ${profile.slot}"
            return view
        }
    }
}
