package com.arbdevai.webclone

import android.app.Application

/**
 * Varian Gecko: tidak ada setDataDirectorySuffix dan tidak ada proses
 * per slot. Satu GeckoRuntime dipakai bersama di proses utama dan
 * dibuat malas (lazy) saat profil pertama dibuka, supaya layar daftar
 * profil tetap ringan. Isolasi antar slot lewat contextId sesi.
 */
class WebCloneApp : Application()
