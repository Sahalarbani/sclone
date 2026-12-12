package com.arbdevai.webclone

import android.content.Context

/**
 * Penghapusan data slot varian Gecko.
 *
 * Data web slot hidup di penyimpanan Gecko per contextId, dihapus lewat
 * StorageController.clearDataForSessionContext("slot<N>"). Runtime Gecko
 * berat dan tidak dibuat hanya untuk menghapus dari layar daftar, jadi:
 * - kalau runtime sudah hidup, bersihkan sekarang;
 * - kalau belum, tandai slot sebagai "menunggu dibersihkan" dan
 *   WebViewActivity membersihkannya sebelum sesi slot itu dimuat lagi.
 * Dengan begitu profil baru yang memakai ulang slot tidak mewarisi
 * session akun lama.
 */
object SlotData {

    private const val PREFS = "gecko_pending_clear"

    fun contextIdFor(slot: Int): String = "slot$slot"

    /**
     * Kontrak sama dengan flavor webview: true bila data sudah
     * dibersihkan sekarang, false bila baru ditandai menunggu
     * (dibersihkan sebelum slot dipakai lagi).
     */
    fun deleteSlotData(context: Context, slot: Int): Boolean {
        val runtime = GeckoRuntimeHolder.peek()
        return if (runtime != null) {
            runtime.storageController.clearDataForSessionContext(contextIdFor(slot))
            clearPending(context, slot)
            true
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(contextIdFor(slot), true).apply()
            false
        }
    }

    /** Dipanggil sebelum sesi slot dibuka; membersihkan sisa data lama. */
    fun clearIfPending(context: Context, slot: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(contextIdFor(slot), false)) return
        GeckoRuntimeHolder.getOrCreate(context).storageController
            .clearDataForSessionContext(contextIdFor(slot))
        clearPending(context, slot)
    }

    private fun clearPending(context: Context, slot: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(contextIdFor(slot)).apply()
    }
}
