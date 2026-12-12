package com.arbdevai.webclone

import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Satu GeckoRuntime untuk seluruh proses aplikasi (batas API GeckoView:
 * satu runtime per proses, terikat umur proses, bukan umur activity).
 *
 * Isolasi per profil BUKAN dari runtime terpisah, melainkan dari
 * GeckoSessionSettings.contextId("slot<N>") pada tiap sesi: Mozilla
 * mempartisi cookie jar dan penyimpanan web (localStorage, IndexedDB,
 * cache) per contextId, persisten antar restart. Sesi dengan contextId
 * berbeda tidak berbagi penyimpanan, dan aplikasi tidak pernah membaca
 * atau menyalin cookie antar slot.
 */
object GeckoRuntimeHolder {

    @Volatile
    private var runtime: GeckoRuntime? = null

    fun peek(): GeckoRuntime? = runtime

    fun getOrCreate(context: Context): GeckoRuntime {
        runtime?.let { return it }
        return synchronized(this) {
            runtime ?: create(context.applicationContext).also { runtime = it }
        }
    }

    private fun create(appContext: Context): GeckoRuntime {
        val settings = GeckoRuntimeSettings.Builder()
            // Samakan perilaku login dengan varian WebView (cookie pihak
            // ketiga diterima) supaya alur Google/OAuth tidak patah oleh
            // pemblokiran tracker bawaan. Ini tetap per contextId: cookie
            // slot A tidak pernah terlihat oleh slot B.
            .contentBlocking(
                ContentBlocking.Settings.Builder()
                    .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                    .build()
            )
            .javaScriptEnabled(true)
            .build()
        val runtime = GeckoRuntime.create(appContext, settings)
        AppLog.log(
            appContext, AppLog.Category.SISTEM,
            "Runtime Gecko siap (proses ${AppLog.processName()})",
        )
        return runtime
    }
}
