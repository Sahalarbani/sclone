package com.arbdevai.webclone

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Penghapusan data WebView satu slot, best-effort.
 *
 * Direktori data WebView untuk suffix `slot<N>` adalah
 * `<data-dir>/app_webview_slot<N>` (pola nama Chromium:
 * `app_webview` + `_` + suffix); cache-nya bisa berada di bawah
 * cacheDir dengan nama serupa. Fungsi ini menghapus kandidat nama
 * persis itu di kedua tempat, dan mencoba mematikan dulu
 * proses `:web<N>` (hanya bisa kalau proses itu sedang di background —
 * [ActivityManager.killBackgroundProcesses] tidak bisa membunuh proses
 * foreground), lalu menghapus direktori itu.
 *
 * Batasan yang didokumentasikan (jangan dianggap jaminan):
 * - Kalau proses slot masih hidup, file-nya terkunci / dibuat ulang
 *   dan penghapusan gagal. Pemanggil harus menyampaikan ini ke user.
 * - Slot yang datanya gagal terhapus tetap bisa dipakai ulang oleh
 *   profil baru; data lama di slot itu akan dipakai profil baru —
 *   karena itu hapus profil sebaiknya dilakukan saat profilnya tidak
 *   sedang dibuka.
 *
 * @return true kalau direktori sudah tidak ada sesudah percobaan.
 */
object SlotData {

    fun deleteSlotData(context: Context, slot: Int): Boolean {
        // Best-effort: matikan proses slot kalau sedang di background.
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses("${context.packageName}:web$slot")
        } catch (_: Exception) {
            // Izin / keadaan proses tidak memungkinkan — lanjut hapus file.
        }
        // Nama persis saja (bukan prefix) supaya slot 1 tidak ikut
        // menghapus slot 10-19.
        val candidates = listOf(
            File(context.applicationInfo.dataDir, "app_webview_slot$slot"),
            File(context.cacheDir, "app_webview_slot$slot"),
            File(context.cacheDir, "WebView_slot$slot"),
        )
        return try {
            candidates.all { dir -> !dir.exists() || dir.deleteRecursively() }
        } catch (_: Exception) {
            false
        }
    }
}
