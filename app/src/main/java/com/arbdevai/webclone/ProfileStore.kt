package com.arbdevai.webclone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Satu profil = satu akun di satu layanan, terikat ke satu slot isolasi.
 * Slot 1..20 dipetakan 1:1 ke proses `:web<N>` dan ke suffix data
 * WebView `slot<N>`. Profil baru mengambil slot bebas terendah; kalau
 * 20 slot sudah terpakai, pembuatan profil ditolak (lihat [add]).
 *
 * Disimpan sebagai JSON di SharedPreferences — hanya metadata profil
 * (nama, layanan, URL, nomor slot). TIDAK ADA cookie di sini: cookie
 * tinggal di direktori data WebView slot-nya masing-masing.
 */
data class Profile(
    val id: String,
    val name: String,
    val serviceKey: String,
    val url: String,
    val slot: Int,
    /**
     * Epoch millis terakhir profil dibuka; 0 = belum pernah dibuka
     * (termasuk profil lama dari JSON sebelum field ini ada).
     * Dipakai urutan tampil dalam kategori: terbaru dulu.
     */
    val lastOpenedAt: Long = 0L,
)

class ProfileStore(context: Context) {

    companion object {
        const val MAX_SLOTS = 20
        private const val PREFS = "webclone_profiles"
        private const val KEY_PROFILES = "profiles_json"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(): List<Profile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        val out = mutableListOf<Profile>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val slot = o.optInt("slot", -1)
                if (slot !in 1..MAX_SLOTS) continue
                out.add(
                    Profile(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        serviceKey = o.optString("serviceKey"),
                        url = o.optString("url"),
                        slot = slot,
                        // JSON lama tanpa field ini -> 0 (migrasi aman,
                        // profil lama tetap terbaca apa adanya).
                        lastOpenedAt = o.optLong("lastOpenedAt", 0L)
                            .coerceAtLeast(0L),
                    ),
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out.sortedBy { it.slot }
    }

    fun get(id: String): Profile? = list().firstOrNull { it.id == id }

    /**
     * Buat profil baru di slot bebas terendah.
     * @return profil baru, atau null kalau 20 slot sudah penuh.
     */
    fun add(serviceKey: String, name: String, url: String): Profile? {
        val existing = list()
        val usedSlots = existing.map { it.slot }.toSet()
        // Slot yang datanya sedang dibersihkan tidak dialokasikan
        // ulang sampai pembersihan terverifikasi selesai (audit T2).
        val freeSlot = (1..MAX_SLOTS).firstOrNull {
            it !in usedSlots && !SlotData.isClearing(it)
        } ?: return null
        val profile = Profile(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { Services.byKey(serviceKey)?.name ?: "Profil" },
            serviceKey = serviceKey,
            url = url.trim(),
            slot = freeSlot,
            // Profil baru / duplikat mulai 0: belum pernah dibuka,
            // tidak mewarisi lastOpenedAt profil asal duplikat.
            lastOpenedAt = 0L,
        )
        save(existing + profile)
        return profile
    }

    /**
     * Ubah nama + URL profil yang sudah ada. Slot dan serviceKey TIDAK
     * berubah (session login tetap di slot yang sama), format JSON sama
     * persis dengan [add] sehingga profil lama tetap terbaca.
     * Nama kosong mempertahankan nama lama. lastOpenedAt TIDAK
     * direset (copy() mempertahankannya): edit bukan membuka profil.
     * @return profil sesudah diubah, atau null kalau profil tidak ada.
     */
    fun update(id: String, name: String, url: String): Profile? {
        val existing = list()
        val target = existing.firstOrNull { it.id == id } ?: return null
        val updated = target.copy(
            name = name.trim().ifBlank { target.name },
            url = url.trim(),
        )
        save(existing.map { if (it.id == id) updated else it })
        return updated
    }

    /**
     * Catat profil baru saja dibuka (untuk urutan tampil terbaru
     * dulu). Hanya field itu yang berubah; field lain dipertahankan.
     * @return true kalau profil ada dan tercatat.
     */
    fun markOpened(id: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val existing = list()
        if (existing.none { it.id == id }) return false
        save(existing.map {
            if (it.id == id) it.copy(lastOpenedAt = nowMillis.coerceAtLeast(0L)) else it
        })
        return true
    }

    /**
     * Hapus profil dan lepaskan slot-nya.
     * @return nomor slot yang dilepas, atau -1 kalau profil tidak ada.
     * Data WebView slot itu TIDAK dihapus di sini — lihat [SlotData].
     */
    fun delete(id: String): Int {
        val existing = list()
        val target = existing.firstOrNull { it.id == id } ?: return -1
        save(existing.filter { it.id != id })
        return target.slot
    }

    private fun save(profiles: List<Profile>) {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("serviceKey", p.serviceKey)
                    put("url", p.url)
                    put("slot", p.slot)
                    put("lastOpenedAt", p.lastOpenedAt)
                },
            )
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }
}
