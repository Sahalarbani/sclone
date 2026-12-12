package com.arbdevai.webclone

import android.app.Application
import android.os.Build
import android.webkit.WebView

/**
 * Inti isolasi WebClone.
 *
 * Setiap profil berjalan di prosesnya sendiri (`:web1` .. `:web20`).
 * Di proses itu — dan hanya di situ — Application.onCreate ini memasang
 * suffix direktori data WebView SEBELUM WebView pertama dibuat, sehingga
 * Chromium memakai profil terpisah per slot: cookie, localStorage,
 * IndexedDB, cache, dan service worker tidak bercampur antar profil.
 *
 * Proses main TIDAK PERNAH membuat WebView / CookieManager: MainActivity
 * hanya menampilkan daftar profil dan me-launch subclass Activity slot.
 * Kalau proses main sampai membuat WebView, suffix di proses itu tidak
 * diset dan datanya akan jatuh ke direktori WebView default — karena
 * itu WebView hanya dipakai di WebViewActivity yang selalu jalan di
 * proses `:web<N>`.
 *
 * setDataDirectorySuffix butuh API 28+, sesuai minSdk 28.
 */
class WebCloneApp : Application() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val processName = Application.getProcessName() ?: return
        // Nama proses: com.arbdevai.webclone:web<N>
        val slot = processName.substringAfterLast(":web", "").toIntOrNull() ?: return
        if (slot in 1..ProfileStore.MAX_SLOTS) {
            WebView.setDataDirectorySuffix("slot$slot")
            AppLog.log(
                this, AppLog.Category.SISTEM,
                "Suffix WebView terpasang: slot$slot proses $processName",
            )
        }
    }
}
