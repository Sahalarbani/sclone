package com.arbdevai.webclone

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.mozilla.geckoview.GeckoRuntime

/**
 * Penghapusan data slot varian Gecko (audit v0.5.3 T2).
 *
 * Data web slot hidup di penyimpanan Gecko per contextId, dihapus lewat
 * StorageController.clearDataForSessionContext("slot<N>").
 *
 * Batasan API yang terbukti dari dex GeckoView 128 yang dibundel:
 * clearDataForSessionContext mengembalikan void dan handler JS-nya
 * (GeckoViewStorageController.clearSessionContextData) tidak mengirim
 * callback selesai — tidak ada GeckoResult yang bisa ditunggu untuk
 * pembersihan per-context di versi engine ini. Pengganti terkuat yang
 * tersedia, dipakai di sini:
 * 1. Sesi hidup slot itu (utama + popup, semua activity slot yang
 *    terdaftar) ditutup dulu supaya tidak menulis ulang cookie.
 * 2. Slot dikunci ([isClearing]) dan flag pending persisten ditulis
 *    (commit) SEBELUM pembersihan dimulai; flag hanya dihapus setelah
 *    verifikasi di bawah lolos. Slot tidak bisa dibuka/dialokasikan
 *    ulang selama pembersihan berjalan, dan profil tidak dibuka
 *    sebelum pending bersih (WebViewActivity menunggu
 *    [clearPendingAsync]).
 * 3. Barrier antrean Gecko: sesudah dispatch pembersihan, minta
 *    StorageController.getAllPermissions() (GeckoResult) dan tunggu
 *    hasilnya — pesan Gecko diproses berurutan, jadi hasil barrier
 *    membuktikan dispatch pembersihan sudah diproses engine.
 * 4. Verifikasi: tidak boleh ada izin tersimpan tersisa untuk
 *    contextId slot ini. Masih ada -> dispatch ulang + barrier lagi
 *    (maks [MAX_ATTEMPTS]); tetap ada / barrier gagal / timeout ->
 *    FAILED, flag pending TETAP, kegagalan tampil ke user + log.
 *    Cookie/storage sendiri tidak punya API baca untuk diverifikasi
 *    dari luar engine; batas ini dicatat jujur, bukan diklaim bukti
 *    mutlak. Engine yang lebih baru (proyek K1 audit) diharapkan
 *    membawa API pembersihan yang bisa ditunggu langsung.
 *
 * Runtime belum hidup: runtime berat tidak dibuat hanya untuk
 * menghapus dari layar daftar; slot ditandai pending (PENDING) dan
 * dibersihkan + ditunggu sebelum sesi slot itu dibuka lagi.
 */
object SlotData {

    enum class ClearOutcome { CLEARED, PENDING, FAILED }

    private const val PREFS = "gecko_pending_clear"
    private const val RESUME_PREFS = "gecko_resume_url"
    // Jendela pemulihan verifikasi: cukup untuk pindah aplikasi /
    // proses dibunuh sistem di tengah verifikasi, tidak mengubah
    // perilaku buka profil biasa sesudah lama tidak dipakai.
    private const val RESUME_TTL_MS = 30L * 60 * 1000
    private const val MAX_ATTEMPTS = 3
    private const val RETRY_DELAY_MS = 700L
    private const val TIMEOUT_MS = 60_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    // Slot yang pembersihannya sedang berjalan + callback penunggu.
    private val clearing = mutableSetOf<Int>()
    private val waiters = mutableMapOf<Int, MutableList<(ClearOutcome) -> Unit>>()

    // Penutup sesi hidup per slot, didaftarkan WebViewActivity.
    private val liveClosers = mutableMapOf<Int, MutableList<() -> Unit>>()

    fun contextIdFor(slot: Int): String = "slot$slot"

    @Synchronized
    fun isClearing(slot: Int): Boolean = slot in clearing

    fun isPending(context: Context, slot: Int): Boolean =
        prefs(context).getBoolean(contextIdFor(slot), false)

    /**
     * Simpan URL terakhir slot untuk pemulihan sesudah proses mati
     * (kontinuitas verifikasi). Hanya bentuk aman
     * [PureLogic.safeResumeUrl]: tanpa query/fragment/token path.
     * State navigasi lengkap tetap hanya di state Gecko.
     */
    fun saveResumeUrl(context: Context, slot: Int, url: String?) {
        val safe = PureLogic.safeResumeUrl(url) ?: return
        try {
            context.applicationContext
                .getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(contextIdFor(slot), safe)
                .putLong(
                    contextIdFor(slot) + "_at",
                    System.currentTimeMillis(),
                )
                .apply()
        } catch (_: Exception) {
        }
    }

    /**
     * URL pemulihan slot ini bila masih dalam jendela verifikasi
     * (30 menit) dan slot tidak menunggu pembersihan data.
     */
    fun resumeUrl(context: Context, slot: Int): String? {
        if (isPending(context, slot) || isClearing(slot)) return null
        return try {
            val prefs = context.applicationContext
                .getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
            val at = prefs.getLong(contextIdFor(slot) + "_at", 0L)
            if (System.currentTimeMillis() - at > RESUME_TTL_MS) {
                null
            } else {
                prefs.getString(contextIdFor(slot), null)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun clearResumeUrl(context: Context, slot: Int) {
        try {
            context.applicationContext
                .getSharedPreferences(RESUME_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(contextIdFor(slot))
                .remove(contextIdFor(slot) + "_at")
                .apply()
        } catch (_: Exception) {
        }
    }

    /**
     * Daftarkan penutup sesi hidup slot ini (dipanggil saat pembersihan
     * dimulai, dari thread mana pun — penutup wajib aman lintas
     * thread, mis. post ke UI thread). Return fungsi unregister.
     */
    @Synchronized
    fun registerLiveSession(slot: Int, closer: () -> Unit): () -> Unit {
        liveClosers.getOrPut(slot) { mutableListOf() } += closer
        return {
            synchronized(this) {
                liveClosers[slot]?.remove(closer)
            }
        }
    }

    /**
     * Hapus data slot. [onDone] dipanggil di main thread dengan:
     * CLEARED = pembersihan terverifikasi selesai, PENDING = runtime
     * belum hidup, ditandai dan dibersihkan sebelum slot dibuka lagi,
     * FAILED = pembersihan gagal, flag pending tetap dan slot belum
     * bersih. Bila pembersihan slot ini sedang berjalan, callback
     * ikut menunggu hasil yang sama.
     */
    fun deleteSlotData(
        context: Context,
        slot: Int,
        onDone: (ClearOutcome) -> Unit,
    ) {
        // Data slot dihapus: halaman terakhir tidak boleh dipulihkan.
        clearResumeUrl(context, slot)
        val runtime = GeckoRuntimeHolder.peek()
        if (runtime == null && !isClearing(slot)) {
            markPending(context, slot)
            AppLog.log(
                context, AppLog.Category.SLOT,
                "Data slot $slot ditandai menunggu dibersihkan " +
                    "(runtime Gecko belum hidup, contextId " +
                    "${contextIdFor(slot)})",
            )
            mainHandler.post { onDone(ClearOutcome.PENDING) }
            return
        }
        startClear(context, slot, runtime, onDone)
    }

    /**
     * Dipanggil WebViewActivity sebelum sesi slot dibuka: bila slot
     * pending/sedang dibersihkan, tunggu sampai bersih; sesi TIDAK
     * boleh dibuka sebelum callback CLEARED. FAILED = jangan buka
     * sesi, tampilkan kegagalan + tombol coba lagi.
     */
    fun clearPendingAsync(
        context: Context,
        slot: Int,
        onDone: (ClearOutcome) -> Unit,
    ) {
        if (!isPending(context, slot) && !isClearing(slot)) {
            mainHandler.post { onDone(ClearOutcome.CLEARED) }
            return
        }
        // Runtime dibuat di sini memang perlu: profil akan dibuka,
        // jadi runtime toh akan hidup untuk sesi slot ini.
        startClear(context, slot, GeckoRuntimeHolder.getOrCreate(context), onDone)
    }

    private fun startClear(
        context: Context,
        slot: Int,
        runtime: GeckoRuntime?,
        onDone: (ClearOutcome) -> Unit,
    ) {
        val appContext = context.applicationContext
        synchronized(this) {
            waiters.getOrPut(slot) { mutableListOf() } += onDone
            if (slot in clearing) return // ikut menunggu attempt berjalan
            clearing += slot
        }
        // Flag pending persisten ditulis sebelum mulai: proses mati di
        // tengah pembersihan -> slot tetap ditandai belum bersih.
        markPending(appContext, slot)
        AppLog.log(
            appContext, AppLog.Category.SLOT,
            "Pembersihan data slot $slot dimulai " +
                "(contextId ${contextIdFor(slot)})",
        )
        // Tutup sesi hidup slot ini dulu agar tidak menulis ulang
        // cookie sesudah pembersihan.
        val closers = synchronized(this) {
            liveClosers[slot]?.toList() ?: emptyList()
        }
        for (closer in closers) {
            try {
                closer()
            } catch (_: Exception) {
                // Penutup gagal tidak boleh menghentikan pembersihan.
            }
        }
        val activeRuntime = runtime ?: GeckoRuntimeHolder.peek()
        if (activeRuntime == null) {
            // Runtime hilang di tengah jalan (seharusnya tidak bisa):
            // perlakukan sebagai pending, jangan klaim bersih.
            finish(appContext, slot, ClearOutcome.PENDING)
            return
        }
        val attempt = Attempt(appContext, slot, activeRuntime)
        mainHandler.postDelayed({ attempt.onTimeout() }, TIMEOUT_MS)
        attempt.dispatchClear(1)
    }

    /** Satu rangkaian pembersihan + barrier + verifikasi satu slot. */
    private class Attempt(
        private val context: Context,
        private val slot: Int,
        private val runtime: GeckoRuntime,
    ) {
        // Keadaan slot sudah dilepas (kunci + flag pending diurus).
        private var released = false

        fun dispatchClear(number: Int) {
            try {
                runtime.storageController
                    .clearDataForSessionContext(SlotData.contextIdFor(slot))
            } catch (e: Exception) {
                AppLog.log(
                    context, AppLog.Category.ERROR,
                    "Pembersihan data slot $slot gagal dispatch: " +
                        e.javaClass.simpleName,
                )
                answer(ClearOutcome.FAILED)
                return
            }
            // Barrier: hasil getAllPermissions membuktikan antrean
            // pesan Gecko sudah memproses dispatch pembersihan di
            // atas, sekaligus bahan verifikasi izin context ini.
            try {
                runtime.storageController.getAllPermissions().accept(
                    { permissions -> onBarrier(number, permissions) },
                    { error: Throwable? ->
                        AppLog.log(
                            context, AppLog.Category.ERROR,
                            "Pembersihan data slot $slot gagal barrier: " +
                                (error?.javaClass?.simpleName ?: "?"),
                        )
                        answer(ClearOutcome.FAILED)
                    },
                )
            } catch (e: Exception) {
                AppLog.log(
                    context, AppLog.Category.ERROR,
                    "Pembersihan data slot $slot gagal barrier: " +
                        e.javaClass.simpleName,
                )
                answer(ClearOutcome.FAILED)
            }
        }

        private fun onBarrier(
            number: Int,
            permissions: List<org.mozilla.geckoview.GeckoSession
                .PermissionDelegate.ContentPermission>?,
        ) {
            val remaining = permissions.orEmpty()
                .count { it.contextId == SlotData.contextIdFor(slot) }
            if (remaining == 0) {
                AppLog.log(
                    context, AppLog.Category.SLOT,
                    "Pembersihan data slot $slot terverifikasi " +
                        "(percobaan $number, tidak ada izin tersisa " +
                        "untuk contextId ${SlotData.contextIdFor(slot)})",
                )
                answer(ClearOutcome.CLEARED)
                return
            }
            if (number >= SlotData.MAX_ATTEMPTS) {
                AppLog.log(
                    context, AppLog.Category.ERROR,
                    "Pembersihan data slot $slot GAGAL: $remaining izin " +
                        "masih tersisa untuk contextId " +
                        "${SlotData.contextIdFor(slot)} sesudah $number percobaan",
                )
                answer(ClearOutcome.FAILED)
                return
            }
            AppLog.log(
                context, AppLog.Category.SLOT,
                "Pembersihan data slot $slot belum tuntas " +
                    "($remaining izin tersisa), ulangi percobaan " +
                    "${number + 1}",
            )
            SlotData.mainHandler.postDelayed(
                { if (!released) dispatchClear(number + 1) },
                SlotData.RETRY_DELAY_MS,
            )
        }

        fun onTimeout() {
            if (released) return
            AppLog.log(
                context, AppLog.Category.ERROR,
                "Pembersihan data slot $slot timeout " +
                    "(${SlotData.TIMEOUT_MS / 1000} detik), flag pending tetap; " +
                    "hasil terlambat tetap diproses bila datang",
            )
            // Jawab FAILED ke penunggu, tapi kunci slot + flag pending
            // TIDAK dilepas: attempt ini masih bisa selesai terlambat
            // dan barulah slot dinyatakan bersih. Pembukaan profil
            // berikutnya ikut menunggu attempt yang sama.
            answer(ClearOutcome.FAILED, release = false)
        }

        private fun answer(outcome: ClearOutcome, release: Boolean = true) {
            val callbacks: List<(ClearOutcome) -> Unit>
            synchronized(SlotData) {
                if (released) return
                if (release) {
                    released = true
                    SlotData.clearing -= slot
                    if (outcome == ClearOutcome.CLEARED) {
                        SlotData.clearPendingFlag(context, slot)
                    }
                }
                // Penunggu saat ini dijawab outcome ini. Sesudah
                // timeout (release=false) penunggu lama terhapus
                // sesudah dijawab FAILED; penunggu baru selama
                // attempt terlambat dijawab outcome akhir saat
                // attempt selesai. Tidak ada callback hilang/dobel.
                callbacks = SlotData.waiters.remove(slot) ?: emptyList()
            }
            for (callback in callbacks) {
                SlotData.mainHandler.post { callback(outcome) }
            }
        }
    }

    private fun finish(context: Context, slot: Int, outcome: ClearOutcome) {
        val callbacks: List<(ClearOutcome) -> Unit>
        synchronized(this) {
            SlotData.clearing -= slot
            callbacks = SlotData.waiters.remove(slot) ?: emptyList()
        }
        for (callback in callbacks) {
            SlotData.mainHandler.post { callback(outcome) }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun markPending(context: Context, slot: Int) {
        // commit(), bukan apply(): flag harus persisten sebelum
        // pembersihan dimulai / proses bisa mati.
        prefs(context).edit().putBoolean(SlotData.contextIdFor(slot), true).commit()
    }

    private fun clearPendingFlag(context: Context, slot: Int) {
        prefs(context).edit().remove(SlotData.contextIdFor(slot)).commit()
    }
}
