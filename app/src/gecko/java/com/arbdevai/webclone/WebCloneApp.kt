package com.arbdevai.webclone

import android.app.Application

/**
 * Varian Gecko: tidak ada setDataDirectorySuffix dan tidak ada proses
 * per slot. Satu GeckoRuntime dipakai bersama di proses utama dan
 * dibuat malas (lazy) saat profil pertama dibuka, supaya layar daftar
 * profil tetap ringan. Isolasi antar slot lewat contextId sesi.
 *
 * onCreate hanya memasang pencatatan crash (0.5.1): handler uncaught
 * exception + laporan ApplicationExitInfo proses sebelumnya ke log
 * Debug, supaya crash native tidak lagi hilang tanpa jejak.
 */
class WebCloneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }
}
