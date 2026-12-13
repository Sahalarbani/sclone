package com.arbdevai.webclone

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Penghapusan data WebView satu slot, best-effort.
 *
 * Direktori data WebView untuk suffix `slot<N>` adalah
 * `<data-dir>/app_webview_slot<N>`. Fungsi ini mencoba mematikan dulu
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

    /** Kontrak sama dengan flavor gecko (kode bersama MainActivity). */
    enum class ClearOutcome { CLEARED, PENDING, FAILED }

    /** Flavor webview dibekukan: tidak ada pembersihan async. */
    fun isClearing(slot: Int): Boolean = false

    fun deleteSlotData(
        context: Context,
        slot: Int,
        onDone: (ClearOutcome) -> Unit,
    ) {
        onDone(
            if (deleteSlotDataBlocking(context, slot)) {
                ClearOutcome.CLEARED
            } else {
                ClearOutcome.FAILED
            },
        )
    }

    private fun deleteSlotDataBlocking(context: Context, slot: Int): Boolean {
        // Best-effort: matikan proses slot kalau sedang di background.
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses("${context.packageName}:web$slot")
        } catch (_: Exception) {
            // Izin / keadaan proses tidak memungkinkan — lanjut hapus file.
        }
        val dir = File(context.applicationInfo.dataDir, "app_webview_slot$slot")
        return try {
            if (!dir.exists()) true else dir.deleteRecursively()
        } catch (_: Exception) {
            false
        }
    }
}
