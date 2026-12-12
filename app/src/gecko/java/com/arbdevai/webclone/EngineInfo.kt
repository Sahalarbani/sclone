package com.arbdevai.webclone

import android.content.Context

/** Info engine flavor gecko untuk layar Debug (kontrak sama di webview). */
object EngineInfo {

    // Versi GeckoView yang dibundel (lihat dependency di app/build.gradle.kts).
    private const val GECKOVIEW_VERSION = "128.0.20240704121409"

    fun label(context: Context): String {
        val runtimeState = if (GeckoRuntimeHolder.peek() != null) {
            "runtime siap"
        } else {
            "runtime belum dibuat (dibuat saat profil pertama dibuka)"
        }
        return "GeckoView $GECKOVIEW_VERSION • $runtimeState"
    }
}
